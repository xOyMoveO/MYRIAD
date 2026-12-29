package com.myriad.client.firstperson.hand;

import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

/**
 * Unified per-entity pose & combat-motion state tracker for Yunsheng (灵契·云笙) holding
 * {@code yunsheng_bell} (提梁灵铃). Drives first-person ({@link SpiritBellView}),
 * third-person ({@link SpiritBellHeldView}), and dynamic garb ({@code HeroGarbRenderer})
 * from a single read-only frame snapshot.
 */
public final class SpiritBellPoseTracker {
    public enum Action {
        NONE(0.0, false, false, 0.0, 0.0),
        BASIC_1(8.2, false, true, 0.14, 0.56),
        BASIC_2(8.2, false, true, 0.14, 0.56),
        BASIC_3(9.4, false, true, 0.16, 0.60),
        Q_ENEMY(9.2, false, false, 0.18, 0.60),
        Q_ALLY(9.6, false, false, 0.18, 0.60),
        W_CAST(9.6, false, false, 0.16, 0.58),
        W_TUG(9.0, false, false, 0.16, 0.62),
        EA_AIM(12.0, true, false, 0.0, 0.0),
        EA_CAST(10.0, false, false, 0.18, 0.62),
        EB_AIM(12.0, true, false, 0.0, 0.0),
        EB_DASH(12.0, true, false, 0.0, 0.0),
        EB_LAND(8.6, false, false, 0.12, 0.56),
        RA_AIM(12.0, true, false, 0.0, 0.0),
        RA_CHORUS(18.0, true, false, 0.0, 0.0),
        RA_BURST(12.0, false, false, 0.14, 0.64),
        RB_CAST(11.4, false, false, 0.14, 0.62),
        RB_RECAST(9.8, false, false, 0.14, 0.60);

        public final double duration;
        public final boolean sustained;
        public final boolean basic;
        public final double contactOpen;
        public final double contactClose;

        Action(double duration, boolean sustained, boolean basic, double contactOpen, double contactClose) {
            this.duration = duration;
            this.sustained = sustained;
            this.basic = basic;
            this.contactOpen = contactOpen;
            this.contactClose = contactClose;
        }
    }

    /** Immutable per-frame presentation snapshot shared across FP, TP, and garb. */
    public record Snapshot(
            Action action,
            double actionProgress,
            double actionAge,
            Action previousAction,
            double previousProgress,
            double blendAlpha,
            double sprintWeight,
            double microWeight,
            double inspectProgress,
            double hitStopWeight,
            double resonancePulse,
            double resonanceAge,
            int covenantState,
            boolean beaconActive,
            boolean tempBellActive,
            boolean rescueReady) {
        public boolean active() {
            return action != Action.NONE || inspectProgress >= 0.0;
        }
    }

    /** Read-only garb modulation consumed by {@code HeroGarbRenderer.renderYunsheng}. */
    public record GarbDirective(
            float chimeEnergy,
            float craneSpread,
            float sashFlare,
            float haloScale,
            float inspectBlend) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f);
    }

    /** Hit-stop duration <= 150 ms (1.20 ticks = 60 ms). */
    public static final double HITSTOP_TICKS = 1.20;
    public static final double INSPECT_TICKS = 72.0;
    public static final double ACTION_BLEND_TICKS = 1.75;
    public static final double MICRO_ACTIVE_FLOOR = 0.19;

    public static final class Track {
        Action action = Action.NONE;
        double actionStart = Double.NEGATIVE_INFINITY;
        double actionDuration = 8.0;
        double actionExpires = Double.NEGATIVE_INFINITY;
        double sustainedProgress = 0.0;

        Action prevAction = Action.NONE;
        double prevProgress = 0.0;
        double blendStart = Double.NEGATIVE_INFINITY;

        int basicCombo = -1;
        double lastBasicTime = Double.NEGATIVE_INFINITY;
        double lastCueWall = Double.NEGATIVE_INFINITY;
        Action lastCueAction = Action.NONE;
        double lastPayloadWall = Double.NEGATIVE_INFINITY;
        long lastPoseStamp = Long.MIN_VALUE;

        // Stale-receipt fence for hit-stop & resonance contact feedback.
        long previousLatestStamp = Long.MIN_VALUE;
        long pendingContactStamp = Long.MIN_VALUE;
        double hitStopStart = Double.NEGATIVE_INFINITY;
        double hitStopFrozenOffset = 0.0;
        double resonanceStart = Double.NEGATIVE_INFINITY;

        double inspectStart = Double.NEGATIVE_INFINITY;
        double sprintWeight = 0.0;
        double microWeight = 1.0;
        double lastClock = Double.NEGATIVE_INFINITY;

        int covenantState = CovenantLink.STATE_NONE;
        boolean beaconActive = false;
        boolean tempBellActive = false;
        boolean rescueReady = false;

        /** Reset all transient combat/inspect/spring state immediately. */
        public void clear() {
            action = Action.NONE;
            actionStart = Double.NEGATIVE_INFINITY;
            actionExpires = Double.NEGATIVE_INFINITY;
            sustainedProgress = 0.0;
            prevAction = Action.NONE;
            prevProgress = 0.0;
            blendStart = Double.NEGATIVE_INFINITY;
            basicCombo = -1;
            lastBasicTime = Double.NEGATIVE_INFINITY;
            lastCueWall = Double.NEGATIVE_INFINITY;
            lastCueAction = Action.NONE;
            lastPayloadWall = Double.NEGATIVE_INFINITY;
            lastPoseStamp = Long.MIN_VALUE;
            pendingContactStamp = Long.MIN_VALUE;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopFrozenOffset = 0.0;
            resonanceStart = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
            sprintWeight = 0.0;
            microWeight = 1.0;
            lastClock = Double.NEGATIVE_INFINITY;
        }

        public void beginAction(Action next, double now, double duration, double expires, double sustainedProg) {
            if (!Double.isFinite(now)) return;
            // Deduplicate identical dual-source cues arriving within 1.5 ticks.
            if (next == lastCueAction && !next.sustained && Math.abs(now - lastCueWall) < 1.5) {
                return;
            }
            if (next == Action.NONE) {
                releaseAction(now);
                return;
            }
            // Low-priority W_TUG must never preempt an active higher-priority skill cast.
            if (next == Action.W_TUG && action != Action.NONE && action != Action.W_CAST && !action.basic
                    && isActionLive(now)) {
                return;
            }
            double curProg = rawProgress(now);
            boolean wasLive = action != Action.NONE && isActionLive(now);
            if (wasLive && action != next) {
                prevAction = action;
                prevProgress = curProg;
                blendStart = now;
                // Advance stale receipt fence when transitioning away from previous swing/cast.
                if (pendingContactStamp > previousLatestStamp) {
                    previousLatestStamp = pendingContactStamp;
                }
                pendingContactStamp = Long.MIN_VALUE;
            } else if (!wasLive && sprintWeight > 0.01) {
                // Smoothly blend out of sprint pose into the incoming attack/cast instead of snapping.
                prevAction = Action.NONE;
                prevProgress = 0.0;
                blendStart = now;
            }
            inspectStart = Double.NEGATIVE_INFINITY;
            boolean sameSustained = next.sustained && action == next && wasLive;
            action = next;
            if (!sameSustained) {
                actionStart = now;
                hitStopStart = Double.NEGATIVE_INFINITY;
                hitStopFrozenOffset = 0.0;
            }
            actionDuration = Math.max(2.0, duration > 0.0 ? duration : next.duration);
            actionExpires = next.sustained ? (expires > now ? expires : now + actionDuration) : (actionStart + actionDuration);
            sustainedProgress = Math.clamp(sustainedProg, 0.0, 1.0);
            lastCueAction = next;
            lastCueWall = now;
        }

        public void updateSustained(Action target, double now, double expires, double progress) {
            if (!Double.isFinite(now)) return;
            if (action == target && isActionLive(now)) {
                actionExpires = Math.max(actionExpires, expires);
                sustainedProgress = Math.clamp(progress, 0.0, 1.0);
                inspectStart = Double.NEGATIVE_INFINITY;
            } else {
                beginAction(target, now, target.duration, expires, progress);
            }
        }

        public void releaseAction(double now) {
            if (!Double.isFinite(now)) return;
            if (action != Action.NONE) {
                prevAction = action;
                prevProgress = rawProgress(now);
                blendStart = now;
            }
            action = Action.NONE;
            actionExpires = Double.NEGATIVE_INFINITY;
            if (pendingContactStamp > previousLatestStamp) {
                previousLatestStamp = pendingContactStamp;
            }
            pendingContactStamp = Long.MIN_VALUE;
        }

        public void triggerBasic(double now, double cadenceTicks) {
            if (!Double.isFinite(now)) return;
            if (Math.abs(now - lastBasicTime) < 1.2) return;
            double comboWindow = Math.max(15.0, Math.min(36.0, cadenceTicks + 10.0));
            basicCombo = (now - lastBasicTime > comboWindow) ? 0 : (basicCombo + 1) % 3;
            lastBasicTime = now;
            Action a = switch (basicCombo) {
                case 0 -> Action.BASIC_1;
                case 1 -> Action.BASIC_2;
                default -> Action.BASIC_3;
            };
            double scale = Math.clamp(cadenceTicks / 10.0, 0.72, 1.15);
            beginAction(a, now, a.duration * scale, now + a.duration * scale, 0.0);
        }

        /**
         * Receive a contact/resonance receipt with strict stale-receipt fence.
         * Returns true if accepted (applied now or staged for current window).
         */
        public boolean onContactReceipt(long serverStamp, double now, boolean resonance) {
            if (!Double.isFinite(now) || serverStamp <= previousLatestStamp) {
                return false;
            }
            if (resonance) {
                resonanceStart = now;
            }
            if (action == Action.NONE || !isActionLive(now) || action.contactClose <= action.contactOpen) {
                previousLatestStamp = Math.max(previousLatestStamp, serverStamp);
                return false;
            }
            double p = rawProgress(now);
            if (p > action.contactClose) {
                previousLatestStamp = Math.max(previousLatestStamp, serverStamp);
                return false;
            }
            if (p < action.contactOpen) {
                pendingContactStamp = Math.max(pendingContactStamp, serverStamp);
                return true;
            }
            applyHitStop(serverStamp, now);
            return true;
        }

        private void applyHitStop(long stamp, double now) {
            previousLatestStamp = Math.max(previousLatestStamp, stamp);
            pendingContactStamp = Long.MIN_VALUE;
            if (!Double.isFinite(hitStopStart) || now >= hitStopStart + HITSTOP_TICKS) {
                hitStopStart = now;
            }
        }

        public boolean startInspect(double now) {
            if (!Double.isFinite(now) || isActionLive(now) || sprintWeight > 0.25) return false;
            inspectStart = now;
            return true;
        }

        public void cancelInspect(double now) {
            inspectStart = Double.NEGATIVE_INFINITY;
        }

        public boolean isInspecting(double now) {
            return Double.isFinite(now) && Double.isFinite(inspectStart)
                    && now >= inspectStart && now < inspectStart + INSPECT_TICKS;
        }

        public double inspectProgress(double now) {
            if (!isInspecting(now)) return -1.0;
            return Math.clamp((now - inspectStart) / INSPECT_TICKS, 0.0, 1.0);
        }

        public boolean isActionLive(double now) {
            if (action == Action.NONE || !Double.isFinite(now)) return false;
            if (action.sustained) {
                return now <= actionExpires;
            }
            double effectiveAge = effectiveAge(now);
            return effectiveAge >= 0.0 && effectiveAge < actionDuration;
        }

        private double effectiveAge(double now) {
            if (!Double.isFinite(actionStart)) return Double.POSITIVE_INFINITY;
            double rawAge = Math.max(0.0, now - actionStart);
            if (!Double.isFinite(hitStopStart) || now < hitStopStart) {
                return Math.max(0.0, rawAge - hitStopFrozenOffset);
            }
            double inStop = Math.min(HITSTOP_TICKS, now - hitStopStart);
            // Visual time warps to 0.14x during hit-stop, never blocking input or server logic.
            double slowedLoss = inStop * 0.86;
            return Math.max(0.0, rawAge - hitStopFrozenOffset - slowedLoss);
        }

        public double rawProgress(double now) {
            if (action == Action.NONE || !Double.isFinite(now)) return 0.0;
            if (action.sustained) {
                if (action == Action.RA_CHORUS) {
                    double elapsed = Math.max(0.0, now - actionStart);
                    return Math.clamp(Math.max(sustainedProgress, elapsed / 16.0), 0.0, 1.0);
                }
                return Math.clamp(sustainedProgress, 0.0, 1.0);
            }
            return Math.clamp(effectiveAge(now) / Math.max(1.0, actionDuration), 0.0, 1.0);
        }

        /** Single-frame idempotent advance & read-only snapshot synthesis. */
        public Snapshot sample(double now, boolean sprinting, boolean stunned) {
            if (!Double.isFinite(now)) now = 0.0;
            if (stunned) {
                clear();
            }
            if (sprinting) {
                inspectStart = Double.NEGATIVE_INFINITY;
            }
            double dt = Double.isFinite(lastClock) ? Math.clamp(now - lastClock, 0.0, 2.5) : 0.0;
            if (dt > 1e-6 || !Double.isFinite(lastClock)) {
                lastClock = now;
                if (dt > 0.0) {
                    if (Double.isFinite(hitStopStart) && now >= hitStopStart + HITSTOP_TICKS) {
                        hitStopFrozenOffset += HITSTOP_TICKS * 0.86;
                        hitStopStart = Double.NEGATIVE_INFINITY;
                    }
                    double sprintTarget = (sprinting && !isActionLive(now)) ? 1.0 : 0.0;
                    double sprintRate = sprintTarget > sprintWeight ? 0.36 : (isActionLive(now) ? 0.78 : 0.28);
                    sprintWeight += (sprintTarget - sprintWeight) * (1.0 - Math.exp(-dt * sprintRate));
                    if (sprintWeight < 1e-3 && sprintTarget == 0.0) sprintWeight = 0.0;

                    boolean busy = isActionLive(now) || isInspecting(now);
                    double microTarget = busy ? MICRO_ACTIVE_FLOOR : 1.0;
                    microWeight += (microTarget - microWeight) * (1.0 - Math.exp(-dt * 0.42));
                }
            }

            // Expire completed actions and flush stale receipt fence.
            if (action != Action.NONE && !isActionLive(now)) {
                prevAction = action;
                prevProgress = 1.0;
                blendStart = now;
                action = Action.NONE;
                if (pendingContactStamp > previousLatestStamp) {
                    previousLatestStamp = pendingContactStamp;
                }
                pendingContactStamp = Long.MIN_VALUE;
            }

            // Trigger staged contact receipt once swing enters [contactOpen, contactClose].
            if (action != Action.NONE && pendingContactStamp > previousLatestStamp) {
                double p = rawProgress(now);
                if (p >= action.contactOpen && p <= action.contactClose) {
                    applyHitStop(pendingContactStamp, now);
                } else if (p > action.contactClose) {
                    previousLatestStamp = pendingContactStamp;
                    pendingContactStamp = Long.MIN_VALUE;
                }
            }

            double p = action == Action.NONE ? 0.0 : rawProgress(now);
            double age = action == Action.NONE ? Double.POSITIVE_INFINITY : Math.max(0.0, now - actionStart);
            double blend = Double.isFinite(blendStart)
                    ? Math.clamp((now - blendStart) / ACTION_BLEND_TICKS, 0.0, 1.0)
                    : 1.0;
            double stopW = (Double.isFinite(hitStopStart) && now >= hitStopStart && now < hitStopStart + HITSTOP_TICKS)
                    ? (1.0 - (now - hitStopStart) / HITSTOP_TICKS)
                            * (0.45 + 0.55 * Math.sin(Math.PI * (now - hitStopStart) / HITSTOP_TICKS))
                    : 0.0;
            double resAge = Double.isFinite(resonanceStart) ? (now - resonanceStart) : Double.POSITIVE_INFINITY;
            double resPulse = (resAge >= 0.0 && resAge < 10.0)
                    ? Math.sin(Math.PI * Math.min(1.0, resAge / 2.2)) * Math.exp(-resAge * 0.28)
                    : 0.0;

            return new Snapshot(
                    action, p, age,
                    prevAction, prevProgress, blend,
                    sprintWeight, microWeight,
                    inspectProgress(now),
                    stopW, resPulse, resAge,
                    covenantState, beaconActive, tempBellActive, rescueReady);
        }

        /** Compute garb linkage directive from a sampled snapshot. */
        public static GarbDirective garb(Snapshot s) {
            if (s == null) return GarbDirective.NEUTRAL;
            float chime = 0f;
            float spread = 0f;
            float sash = 0f;
            float halo = 0f;
            float inspect = 0f;
            if (s.inspectProgress() >= 0.0) {
                double u = s.inspectProgress();
                inspect = (float) Math.sin(Math.PI * Math.clamp(u, 0.0, 1.0));
                chime = 0.45f * inspect;
                halo = 0.35f * inspect;
            }
            if (s.action() != Action.NONE) {
                double env = s.action().sustained
                        ? 0.65 + 0.35 * s.actionProgress()
                        : Math.sin(Math.PI * Math.clamp(s.actionProgress(), 0.0, 1.0));
                switch (s.action()) {
                    case BASIC_1, BASIC_2, BASIC_3 -> {
                        chime = Math.max(chime, (float) (0.48 * env));
                        sash = (float) (0.28 * env);
                    }
                    case Q_ENEMY, Q_ALLY -> {
                        chime = Math.max(chime, (float) (0.72 * env));
                        spread = (float) (0.78 * env);
                        sash = (float) (0.46 * env);
                    }
                    case W_CAST, W_TUG -> {
                        chime = Math.max(chime, (float) (0.68 * env));
                        spread = (float) (0.45 * env);
                        halo = Math.max(halo, (float) (0.50 * env));
                    }
                    case EA_AIM, EA_CAST -> {
                        chime = Math.max(chime, (float) (0.64 * env));
                        halo = Math.max(halo, (float) (0.72 * env));
                    }
                    case EB_AIM, EB_DASH, EB_LAND -> {
                        chime = Math.max(chime, (float) (0.76 * env));
                        spread = (float) (0.55 * env);
                        sash = (float) (0.95 * env);
                        halo = Math.max(halo, (float) (0.62 * env));
                    }
                    case RA_AIM, RA_CHORUS -> {
                        chime = Math.max(chime, (float) (0.55 + 0.45 * s.actionProgress()));
                        spread = (float) (0.60 + 0.40 * s.actionProgress());
                        halo = Math.max(halo, (float) (0.65 + 0.35 * s.actionProgress()));
                        sash = (float) (0.50 + 0.35 * s.actionProgress());
                    }
                    case RA_BURST, RB_CAST, RB_RECAST -> {
                        chime = Math.max(chime, (float) (1.0 * env));
                        spread = (float) (1.0 * env);
                        sash = (float) (0.85 * env);
                        halo = Math.max(halo, (float) (1.0 * env));
                    }
                    default -> {}
                }
            }
            if (s.resonancePulse() > 0.02) {
                chime = Math.min(1f, chime + (float) s.resonancePulse() * 0.65f);
                halo = Math.min(1f, halo + (float) s.resonancePulse() * 0.55f);
            }
            sash = Math.min(1f, sash + (float) s.sprintWeight() * 0.52f);
            return new GarbDirective(chime, spread, sash, halo, inspect);
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private SpiritBellPoseTracker() {}

    public static Track getOrCreate(int entityId) {
        return TRACKS.computeIfAbsent(entityId, id -> new Track());
    }

    public static Track peek(int entityId) {
        return TRACKS.get(entityId);
    }

    public static void clearOwner(int entityId) {
        Track t = TRACKS.remove(entityId);
        if (t != null) t.clear();
    }

    public static void reset() {
        TRACKS.values().forEach(Track::clear);
        TRACKS.clear();
    }

    public static void prune(Minecraft mc) {
        if (mc == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            if (!TRACKS.isEmpty()) reset();
            return;
        }
        TRACKS.entrySet().removeIf(e -> {
            var ent = mc.level.getEntity(e.getKey());
            return !(ent instanceof LivingEntity live)
                    || !live.isAlive()
                    || live.isRemoved()
                    || live.isSpectator()
                    || !live.getMainHandItem().is(ModItems.YUNSHENG_BELL.get());
        });
    }

    /** Sync local client HUD counters into the local player's track for inspect & garb responsiveness. */
    public static void syncLocal(LivingEntity player) {
        if (player == null) return;
        Track t = getOrCreate(player.getId());
        t.covenantState = ClientDataHolder.syncedCounter(CovenantLink.BUFF_STATE);
        t.beaconActive = ClientDataHolder.buffTicks(CovenantLink.BUFF_BEACON) > 0;
        t.tempBellActive = ClientDataHolder.buffTicks(CovenantLink.BUFF_TEMP) > 0;
        t.rescueReady = ClientDataHolder.buffTicks(CovenantLink.BUFF_UB_RECAST) > 0;
    }

    /** Receive read-only server WeaponPosePayload (broadcast to self + remote observers). */
    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        if (p == null || actor == null || !actor.getMainHandItem().is(ModItems.YUNSHENG_BELL.get())) return;
        Track t = getOrCreate(actor.getId());
        double now = actor.tickCount;
        if (p.move() == Move.MARK_TICK) {
            t.onContactReceipt(p.started(), now, true);
            return;
        }
        if (p.move() == Move.ECHO) {
            t.onContactReceipt(p.started(), now, false);
            return;
        }
        if (p.started() < t.lastPoseStamp && p.move() != Move.RELAX) return;
        t.lastPoseStamp = p.started();
        t.lastPayloadWall = now;

        switch (p.move()) {
            case FIRST -> {
                t.basicCombo = 0;
                t.lastBasicTime = now;
                t.beginAction(Action.BASIC_1, now, p.duration(), now + p.duration(), 0.0);
            }
            case SECOND -> {
                t.basicCombo = 1;
                t.lastBasicTime = now;
                t.beginAction(Action.BASIC_2, now, p.duration(), now + p.duration(), 0.0);
            }
            case THIRD -> {
                t.basicCombo = 2;
                t.lastBasicTime = now;
                t.beginAction(Action.BASIC_3, now, p.duration(), now + p.duration(), 0.0);
            }
            case NEEDLE -> t.beginAction(Action.Q_ENEMY, now, p.duration(), now + p.duration(), 0.0);
            case BOUNDARY -> t.beginAction(Action.Q_ALLY, now, p.duration(), now + p.duration(), 0.0);
            case PURSUE -> t.beginAction(Action.W_CAST, now, p.duration(), now + p.duration(), 0.0);
            case IAI_BACK -> t.beginAction(Action.W_TUG, now, p.duration(), now + p.duration(), 0.0);
            case LINE_READY -> t.updateSustained(Action.EA_AIM, now, now + Math.max(8, p.duration()), p.progress());
            case IAI_RISE -> t.beginAction(Action.EA_CAST, now, p.duration(), now + p.duration(), 0.0);
            case FOLLOW_READY -> t.updateSustained(Action.EB_AIM, now, now + Math.max(8, p.duration()), p.progress());
            case IAI_DASH -> t.updateSustained(Action.EB_DASH, now, now + Math.max(6, p.duration()), p.progress());
            case IAI_FINISH -> t.beginAction(Action.EB_LAND, now, p.duration(), now + p.duration(), 0.0);
            case MOON_READY -> t.updateSustained(Action.RA_AIM, now, now + Math.max(8, p.duration()), p.progress());
            case IAI_READY -> t.updateSustained(Action.RA_CHORUS, now, now + Math.max(8, p.duration()), p.progress());
            case FINAL -> t.beginAction(Action.RA_BURST, now, p.duration(), now + p.duration(), 0.0);
            case DOME -> t.beginAction(Action.RB_CAST, now, p.duration(), now + p.duration(), 0.0);
            case RECAST_LIFT -> t.beginAction(Action.RB_RECAST, now, p.duration(), now + p.duration(), 0.0);
            case RELAX -> t.releaseAction(now);
            default -> {}
        }
    }

    /** Fallback bridge for owner-only WarSpiritHandCues.SPIRIT packets (keeps backward compatibility). */
    public static void receiveLegacyCue(AbilityVfxPayload cue, LivingEntity actor) {
        if (cue == null || actor == null || cue.theme() != WarSpiritHandCues.SPIRIT) return;
        Track t = getOrCreate(actor.getId());
        double now = actor.tickCount;
        // Authoritative WeaponPosePayload covers all 17 Yunsheng actions; ignore duplicate legacy cues
        // arriving around the same cast so they never overwrite Q_ALLY -> Q_ENEMY or double-restart basics.
        if (Double.isFinite(t.lastPayloadWall) && Math.abs(now - t.lastPayloadWall) < 2.5) {
            return;
        }
        int phase = (int) cue.angle();
        int v = cue.variant();
        switch (phase) {
            case WarSpiritHandCues.BASIC -> t.triggerBasic(now, cue.radius());
            case WarSpiritHandCues.STOP -> t.releaseAction(now);
            case WarSpiritHandCues.AIM -> {
                Action aim = v == 5 ? Action.EB_AIM : (v == 6 ? Action.RA_AIM : Action.EA_AIM);
                t.updateSustained(aim, now, now + Math.max(7, cue.life()), 0.0);
            }
            case WarSpiritHandCues.HOLD -> t.updateSustained(Action.RA_CHORUS, now, now + Math.max(7, cue.life()), cue.radius());
            case WarSpiritHandCues.MOVE -> t.updateSustained(Action.EB_DASH, now, now + Math.max(7, cue.life()), cue.radius());
            case WarSpiritHandCues.FINISH -> t.beginAction(Action.EB_LAND, now, Action.EB_LAND.duration, now + Action.EB_LAND.duration, 0.0);
            case WarSpiritHandCues.FOLLOW -> {
                Action act = v == 7 ? Action.RB_RECAST : Action.W_TUG;
                t.beginAction(act, now, act.duration, now + act.duration, 0.0);
            }
            case WarSpiritHandCues.CAST -> {
                Action act = switch (v) {
                    case 2 -> Action.Q_ENEMY;
                    case 3 -> Action.W_CAST;
                    case 4 -> Action.EA_CAST;
                    case 6 -> Action.RA_BURST;
                    case 7 -> Action.RB_CAST;
                    default -> Action.NONE;
                };
                if (act != Action.NONE) {
                    t.beginAction(act, now, act.duration, now + act.duration, 0.0);
                }
            }
            default -> {}
        }
    }

    public static void cancelSkill(int entityId, int variant, double now) {
        Track t = TRACKS.get(entityId);
        if (t == null) return;
        boolean match = switch (variant) {
            case 4 -> t.action == Action.EA_AIM;
            case 5 -> t.action == Action.EB_AIM || t.action == Action.EB_DASH;
            case 6 -> t.action == Action.RA_AIM || t.action == Action.RA_CHORUS;
            default -> false;
        };
        if (match) t.releaseAction(now);
    }

    public static GarbDirective garbFor(LivingEntity actor, float partial) {
        if (actor == null) return GarbDirective.NEUTRAL;
        Track t = TRACKS.get(actor.getId());
        if (t == null) return GarbDirective.NEUTRAL;
        boolean stunned = actor == Minecraft.getInstance().player && ClientDataHolder.buffTicks("g1_stun") > 0;
        return Track.garb(t.sample(actor.tickCount + partial, actor.isSprinting(), stunned));
    }
}
