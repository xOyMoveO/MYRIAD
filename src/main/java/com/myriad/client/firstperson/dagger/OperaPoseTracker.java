package com.myriad.client.firstperson.dagger;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.state.TwinClient;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

/**
 * Shared client pose & state tracker for Huzuo & Huwei (诡戏双生·胡作、胡为), driving both
 * first-person kinematics ({@link OperaView}) and third-person rig / garb linkage
 * ({@link OperaHeldView}, {@link com.myriad.client.render.HeroGarbRenderer}) from the same
 * authoritative {@link WeaponPosePayload} and {@link com.myriad.network.payload.TwinPosePayload} cues.
 *
 * <p>Implements ADR 0009 hit-stop (<= 150 ms, visual time warp only), stale-receipt fence,
 * monotonic inspect playback, smooth sprint/veil/solo/form blends, and immediate lifecycle cleanup.
 */
public final class OperaPoseTracker {
    private OperaPoseTracker() {}

    public static final double INSPECT_TICKS = 78.0;
    public static final double HITSTOP_TICKS = 1.45; // ~72.5 ms, strictly <= 150 ms (ADR 0009)
    public static final double HITSTOP_MAX_TICKS = 3.0; // 150 ms ceiling

    public enum Action {
        BASIC_1(10.0, 0.14, 0.56),
        BASIC_2(10.0, 0.14, 0.56),
        BASIC_3(13.0, 0.16, 0.62),
        Q_CAST(12.0, 0.16, 0.62),
        Q_RECAST(11.0, 0.12, 0.55),
        W_CAST(11.0, 0.18, 0.55),
        W_LAND(10.0, 0.10, 0.48),
        W_SWAP(10.0, 0.10, 0.48),
        E1_DASH(12.0, 0.12, 0.58),
        E2_MASK(13.0, 0.14, 0.58),
        R1_OPEN(10.0, 0.20, 0.65),
        R1_PHASE_1(11.0, 0.12, 0.56),
        R1_PHASE_2(11.0, 0.12, 0.56),
        R1_FINALE(14.0, 0.14, 0.62),
        R2_TOSS(7.0, 0.18, 0.58),
        R2_SCATTER(13.0, 0.12, 0.58),
        SOLO_HUNT(12.0, 0.12, 0.55),
        SOLO_CURTAIN(13.0, 0.14, 0.58),
        SWAP_ARRIVE(10.0, 0.10, 0.45);

        public final double defaultTicks;
        public final double contactOpen;
        public final double contactClose;

        Action(double defaultTicks, double contactOpen, double contactClose) {
            this.defaultTicks = defaultTicks;
            this.contactOpen = contactOpen;
            this.contactClose = contactClose;
        }

        public boolean acceptsHitStop() {
            return this == BASIC_1 || this == BASIC_2 || this == BASIC_3
                    || this == Q_CAST || this == Q_RECAST
                    || this == R1_PHASE_1 || this == R1_PHASE_2 || this == R1_FINALE;
        }
    }

    public record Snapshot(
            boolean wei,
            boolean solo,
            Action action,
            double actionProgress,
            double actionIntensity,
            double inspectProgress,
            double sprintWeight,
            double veilWeight,
            double swapWeight,
            double hitStopPulse,
            double microWeight,
            double age) {
        public boolean isCombatActive() {
            return action != null && actionProgress < 0.999;
        }

        public boolean isInspecting() {
            return inspectProgress >= 0.0 && inspectProgress < 1.0 && !isCombatActive();
        }
    }

    public record RibbonDirective(
            float sweepBack,
            float flareOut,
            float flutterAmp,
            float flutterSpeed,
            float veilTuck,
            float maskPulse) {}

    public static final class Track {
        Action action;
        double startTime = -1000.0;
        double duration = 10.0;
        double rate = 1.0;

        double inspectStart = -1000.0;

        // Stale-receipt fence & hit-stop (visual time warp only; never blocks input or gameplay).
        long previousLatestStamp = -1L;
        long pendingContactStamp = -1L;
        double hitStopStart = -1000.0;
        double hitStopDuration = 0.0;
        double accumulatedFreeze = 0.0;

        // Smooth blends (idempotent per frame timestamp).
        double lastSampleTime = Double.NEGATIVE_INFINITY;
        double sprintWeight = 0.0;
        double veilWeight = 0.0;
        double swapWeight = 0.0;
        double microWeight = 1.0;
        boolean lastWei = false;

        public void trigger(Action next, double now, double durationTicks, double actionRate) {
            if (next == null) return;
            // Advance fence when transitioning away from previous swing so stale receipts cannot leak.
            closeCurrentWindow();
            this.action = next;
            this.startTime = now;
            this.duration = Math.max(4.0, durationTicks > 0 ? durationTicks : next.defaultTicks);
            this.rate = Math.clamp(actionRate > 0 ? actionRate : 1.0, 0.25, 3.0);
            this.accumulatedFreeze = 0.0;
            this.hitStopStart = -1000.0;
            this.hitStopDuration = 0.0;
            this.inspectStart = -1000.0;
        }

        public void startInspect(double now) {
            if (isActionLive(now) && action != Action.SWAP_ARRIVE) return;
            if (action == Action.SWAP_ARRIVE) {
                clearAction();
            }
            this.inspectStart = now;
        }

        public void interruptInspect() {
            this.inspectStart = -1000.0;
        }

        public void clearAction() {
            closeCurrentWindow();
            this.action = null;
            this.startTime = -1000.0;
            this.inspectStart = -1000.0;
            this.hitStopStart = -1000.0;
            this.hitStopDuration = 0.0;
            this.accumulatedFreeze = 0.0;
        }

        private void closeCurrentWindow() {
            if (pendingContactStamp > previousLatestStamp) {
                previousLatestStamp = pendingContactStamp;
            }
            pendingContactStamp = -1L;
        }

        /**
         * Receives an authoritative hit receipt (e.g. {@link Move#MARK_TICK}) with stale-receipt fence.
         * Returns true if hit-stop was triggered or staged for the current swing window.
         */
        public boolean receiveContact(long serverStamp, double now, boolean reduced) {
            if (serverStamp <= previousLatestStamp) return false;
            if (action == null || !action.acceptsHitStop()) {
                previousLatestStamp = Math.max(previousLatestStamp, serverStamp);
                return false;
            }
            double rawP = rawProgress(now);
            if (rawP < 0.0 || rawP > action.contactClose) {
                // Late receipt after contact window closed -> fence & discard.
                previousLatestStamp = Math.max(previousLatestStamp, serverStamp);
                return false;
            }
            if (rawP < action.contactOpen) {
                // Early receipt -> hold until contactOpen.
                pendingContactStamp = Math.max(pendingContactStamp, serverStamp);
                return true;
            }
            previousLatestStamp = serverStamp;
            pendingContactStamp = -1L;
            activateHitStop(now, reduced);
            return true;
        }

        private void activateHitStop(double now, boolean reduced) {
            if (reduced) return;
            double dur = (action == Action.BASIC_3 || action == Action.R1_FINALE)
                    ? Math.min(HITSTOP_MAX_TICKS, HITSTOP_TICKS * 1.25)
                    : HITSTOP_TICKS;
            this.hitStopStart = now;
            this.hitStopDuration = dur;
        }

        private double rawProgress(double now) {
            if (action == null) return -1.0;
            return (now - startTime) * rate / duration;
        }

        private boolean isActionLive(double now) {
            if (action == null) return false;
            double warpedElapsed = Math.max(0.0, (now - startTime) - currentFreezeOffset(now));
            return (warpedElapsed * rate / duration) < 1.0;
        }

        private double currentFreezeOffset(double now) {
            if (hitStopDuration <= 0.0 || now <= hitStopStart) return accumulatedFreeze;
            double inFreeze = Math.min(hitStopDuration, now - hitStopStart);
            return accumulatedFreeze + inFreeze * 0.88;
        }

        public Snapshot sample(double now, boolean wei, boolean solo, boolean sprinting,
                               boolean veiled, double swapPulse, boolean reduced) {
            double dt = Double.isFinite(lastSampleTime) ? Math.clamp(now - lastSampleTime, 0.0, 2.0) : 0.0;
            if (dt > 1e-6) {
                // Release held early contact if we entered the contact window.
                if (action != null && pendingContactStamp > previousLatestStamp) {
                    double rawP = rawProgress(now);
                    if (rawP >= action.contactOpen && rawP <= action.contactClose) {
                        previousLatestStamp = pendingContactStamp;
                        pendingContactStamp = -1L;
                        activateHitStop(now, reduced);
                    } else if (rawP > action.contactClose) {
                        previousLatestStamp = Math.max(previousLatestStamp, pendingContactStamp);
                        pendingContactStamp = -1L;
                    }
                }
                if (hitStopDuration > 0.0 && now >= hitStopStart + hitStopDuration) {
                    accumulatedFreeze += hitStopDuration * 0.88;
                    hitStopDuration = 0.0;
                }
                boolean combatOrInspect = isActionLive(now) || (inspectStart > -500.0 && now >= inspectStart && now < inspectStart + INSPECT_TICKS);
                double targetSprint = (sprinting && !combatOrInspect) ? 1.0 : 0.0;
                double sprintRate = targetSprint > sprintWeight ? 0.34 : (combatOrInspect ? 0.85 : 0.38);
                double kSprint = 1.0 - Math.exp(-dt * sprintRate);
                sprintWeight += (targetSprint - sprintWeight) * kSprint;
                if (sprintWeight < 1e-4 && targetSprint == 0.0) sprintWeight = 0.0;
                double kVeil = 1.0 - Math.exp(-dt * 0.38);
                veilWeight += ((veiled ? 1.0 : 0.0) - veilWeight) * kVeil;
                double kSwap = 1.0 - Math.exp(-dt * 0.55);
                swapWeight += (Math.clamp(swapPulse, 0.0, 1.0) - swapWeight) * kSwap;
                lastWei = wei;
                lastSampleTime = now;
            } else if (!Double.isFinite(lastSampleTime)) {
                boolean combatOrInspect = isActionLive(now) || (inspectStart > -500.0 && now >= inspectStart && now < inspectStart + INSPECT_TICKS);
                sprintWeight = (sprinting && !combatOrInspect) ? 1.0 : 0.0;
                veilWeight = veiled ? 1.0 : 0.0;
                swapWeight = Math.clamp(swapPulse, 0.0, 1.0);
                lastWei = wei;
                lastSampleTime = now;
            }

            Action active = null;
            double progress = 0.0;
            double intensity = 0.0;
            if (action != null) {
                double freeze = currentFreezeOffset(now);
                double elapsed = Math.max(0.0, (now - startTime) - freeze);
                double p = elapsed * rate / duration;
                if (p < 1.0) {
                    active = action;
                    progress = Math.clamp(p, 0.0, 1.0);
                    intensity = Math.sin(Math.PI * progress);
                } else {
                    closeCurrentWindow();
                    action = null;
                }
            }

            double hitStopPulse = 0.0;
            if (hitStopDuration > 0.0 && now >= hitStopStart && now < hitStopStart + hitStopDuration) {
                double hu = (now - hitStopStart) / hitStopDuration;
                hitStopPulse = Math.sin(Math.PI * (0.12 + 0.88 * hu));
            }

            double inspectP = -1.0;
            if (active == null && inspectStart > -500.0) {
                double p = (now - inspectStart) / INSPECT_TICKS;
                if (p >= 0.0 && p < 1.0) {
                    inspectP = p;
                } else if (p >= 1.0) {
                    inspectStart = -1000.0;
                }
            }

            boolean busy = active != null || inspectP >= 0.0 || swapWeight > 0.05;
            double targetMicro = busy ? 0.19 : 1.0;
            if (dt > 1e-6) {
                double kMicro = 1.0 - Math.exp(-dt * 0.45);
                microWeight += (targetMicro - microWeight) * kMicro;
            } else if (microWeight == 1.0 && busy) {
                microWeight = 0.19;
            }

            return new Snapshot(wei, solo, active, progress, intensity, inspectP,
                    sprintWeight, veilWeight, swapWeight, hitStopPulse, microWeight, now);
        }
    }

    private static final Map<LivingEntity, Track> TRACKS = new WeakHashMap<>();

    public static Action mapMove(Move move) {
        if (move == null) return null;
        return switch (move) {
            case FIRST -> Action.BASIC_1;
            case SECOND -> Action.BASIC_2;
            case FINAL -> Action.BASIC_3;
            case NEEDLE -> Action.Q_CAST;
            case CLOSE_FIELD -> Action.Q_RECAST;
            case IAI_SPAWN -> Action.W_CAST;
            case STEP -> Action.W_SWAP;
            case DROP_FIELD -> Action.W_LAND;
            case PURSUE -> Action.E1_DASH;
            case IAI_WATCH -> Action.E2_MASK;
            case LINE_READY -> Action.R1_OPEN;
            case THIRD -> Action.R1_PHASE_1;
            case CLEAVE -> Action.R1_PHASE_2;
            case IAI_WIN -> Action.R1_FINALE;
            case RECAST_LIFT -> Action.R2_TOSS;
            case DOME -> Action.R2_SCATTER;
            case IAI_DASH -> Action.SOLO_HUNT;
            case SHEATHE -> Action.SOLO_CURTAIN;
            case IAI_PICK -> Action.SWAP_ARRIVE;
            default -> null;
        };
    }

    public static Track track(LivingEntity actor) {
        return TRACKS.computeIfAbsent(actor, ignored -> new Track());
    }

    public static Track peek(LivingEntity actor) {
        return actor == null ? null : TRACKS.get(actor);
    }

    public static void receive(WeaponPosePayload packet, LivingEntity actor) {
        if (packet == null || actor == null) return;
        double now = actor.tickCount;
        var t = track(actor);
        if (packet.move() == Move.MARK_TICK) {
            t.receiveContact(packet.started(), now, LobbyClient.reducedMotion());
            return;
        }
        if (packet.move() == Move.RELAX) {
            t.clearAction();
            return;
        }
        Action action = mapMove(packet.move());
        if (action != null) {
            t.trigger(action, now, packet.duration(), packet.rate());
        }
    }

    public static void startInspect(LivingEntity actor) {
        if (actor == null) return;
        track(actor).startInspect(actor.tickCount);
    }

    public static void interrupt(LivingEntity actor) {
        if (actor == null) return;
        var t = TRACKS.get(actor);
        if (t != null) t.interruptInspect();
    }

    public static void clearActor(LivingEntity actor) {
        if (actor != null) TRACKS.remove(actor);
    }

    public static void reset() {
        TRACKS.clear();
    }

    public static void tick(Minecraft mc) {
        if (mc.level == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        if (mc.player != null) {
            if (!mc.player.isAlive() || mc.player.isSpectator()
                    || !"huzuo".equals(ClientDataHolder.characterId())
                    || ClientDataHolder.buffTicks("g1_stun") > 0) {
                var t = TRACKS.get(mc.player);
                if (t != null) t.clearAction();
            }
        }
        TRACKS.keySet().removeIf(e -> e.level() != mc.level || e.isRemoved() || !e.isAlive()
                || !e.getMainHandItem().is(ModItems.RED_THREAD.get()));
    }

    public static Snapshot sampleActor(LivingEntity actor, float partial) {
        if (actor == null) {
            return new Snapshot(false, false, null, 0, 0, -1, 0, 0, 0, 0, 1, 0);
        }
        var mc = Minecraft.getInstance();
        boolean local = actor == mc.player;
        var costume = TwinClient.pose(actor.getId());
        var view = local ? TwinClient.view() : null;
        boolean wei = view != null ? view.body() == 1 : (costume != null && costume.wei());
        boolean solo = view != null ? view.solo() > 0 : (costume != null && costume.solo());
        boolean veiled = actor.isInvisible();
        double swapPulse = 0.0;
        if (view != null && view.duration() > 0 && view.progress() > 0
                && com.myriad.client.state.ClientPreferences.Option.TWIN_TRANSITION.on()) {
            double u = Math.clamp((view.progress() - partial) / (double) view.duration(), 0.0, 1.0);
            swapPulse = Math.sin(Math.PI * u);
        }
        boolean sprinting = actor.isSprinting();
        return track(actor).sample(actor.tickCount + partial, wei, solo, sprinting, veiled,
                swapPulse, LobbyClient.reducedMotion());
    }

    /** Dynamic directive for Hu Zuo / Hu Wei shoulder ribbons and floating solo mask. */
    public static RibbonDirective ribbonDirective(LivingEntity actor, float partial) {
        Snapshot s = sampleActor(actor, partial);
        float sprint = (float) s.sprintWeight();
        float act = (float) s.actionIntensity();
        float veil = (float) s.veilWeight();
        float swap = (float) s.swapWeight();
        float sweepBack = 0.24f + sprint * 0.78f + act * 0.36f + swap * 0.25f - veil * 0.14f;
        float flareOut = (s.wei() ? 0.40f : 0.52f) + act * 0.40f + swap * 0.28f - sprint * 0.14f - veil * 0.24f;
        float flutterAmp = 0.11f + sprint * 0.14f + act * 0.12f - veil * 0.05f;
        float flutterSpeed = 0.16f + sprint * 0.19f + act * 0.14f;
        float maskPulse = (float) Math.max(swap, s.isInspecting() ? Math.sin(Math.PI * s.inspectProgress()) : 0.0);
        return new RibbonDirective(sweepBack, flareOut, flutterAmp, flutterSpeed, veil, maskPulse);
    }
}
