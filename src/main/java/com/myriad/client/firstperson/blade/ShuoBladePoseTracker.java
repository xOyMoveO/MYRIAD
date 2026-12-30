package com.myriad.client.firstperson.blade;

import com.myriad.character.skills.shuo.ShuoWeaponState;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.ShuoViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Per-entity, frame-idempotent pose tracker for Shuo (居合·朔 / {@code shuo_sword} + {@code shuo_scabbard}).
 *
 * <p>Unifies local owner signals (first-person + F5 third-person via {@link ShuoViewPayload}, local
 * basic prediction, and weapon inspect) with broadcast {@link WeaponPosePayload} cues for remote
 * observers, smoothly filtering sprint/drawn weights and emitting {@link GarbDirective} for
 * {@code HeroGarbRenderer}.
 */
public final class ShuoBladePoseTracker {
    public static final double INSPECT_TICKS = 48.0;

    public enum Action {
        NONE,
        DRAW_CUT,
        BASIC_RISE,
        BASIC_SWEEP,
        BASIC_RETURN,
        SHEATHE,
        CHARGE,
        GUARD,
        RIPOSTE,
        DASH,
        MOON_FIRST,
        MOON_SECOND,
        MOON_THIRD,
        RETURNING_MOON,
        PURSUE,
        SPAWN,
        SHOWCASE,
        INSPECT
    }

    public record Snapshot(
            Action action,
            double progress,
            Action prevAction,
            double prevProgress,
            float actionBlend,
            boolean drawn,
            float drawnWeight,
            float sprintWeight,
            float walkPos,
            float walkSpeed,
            boolean onGround,
            double clockTicks,
            float unsheathed,
            float gaugeFrac,
            boolean counterReady,
            boolean eclipseActive,
            boolean fromDrawn) {}

    public record GarbDirective(
            float crestLift,
            float crestRoll,
            float haoriBoost,
            float ribbonSweep,
            float bladeGlow,
            float inspectGlow) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f);
    }

    private static final class Track {
        LivingEntity entity;
        Action action = Action.NONE;
        double startTick = -1000.0;
        double duration = 1.0;
        double initialProgress = 0.0;
        double rate = 1.0;
        boolean fromDrawn = false;
        long lastPoseStamp = Long.MIN_VALUE;

        Action prevAction = Action.NONE;
        double prevProgress = 1.0;
        double blendStartTick = -1000.0;
        double blendDuration = 2.4;

        float sprintWeight = 0f;
        float drawnWeight = 0f;
        double lastSmoothTick = -1000.0;

        boolean inspectActive = false;
        boolean inspectDrawn = false;
        double inspectStartTick = -1000.0;

        boolean fallbackSwinging = false;
        int fallbackCombo = 0;

        Track(LivingEntity e) {
            this.entity = e;
            boolean d = ShuoWeaponState.drawn(e.getMainHandItem());
            this.drawnWeight = d ? 1f : 0f;
        }
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private ShuoBladePoseTracker() {}

    public static void reset() {
        TRACKS.clear();
    }

    public static void tick() {
        prune(Minecraft.getInstance());
    }

    public static void prune(Minecraft mc) {
        if (mc == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        TRACKS.values().removeIf(t -> !isValid(t, mc));
    }

    private static boolean isValid(Track t, Minecraft mc) {
        LivingEntity e = t.entity;
        if (e == null || e.isRemoved() || !e.isAlive() || e.isSpectator()) return false;
        if (e.level() != mc.level) return false;
        if (!e.getMainHandItem().is(ModItems.SHUO_SWORD.get())) return false;
        return mc.player != null && (e == mc.player || FogOfWarClient.canTrack(e, mc.player));
    }

    public static double smooth(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static Track trackFor(LivingEntity actor) {
        Track t = TRACKS.get(actor.getId());
        if (t == null || t.entity != actor) {
            t = new Track(actor);
            TRACKS.put(actor.getId(), t);
        }
        return t;
    }

    private static double nowFor(LivingEntity actor, float partial) {
        return actor.tickCount + Math.clamp(partial, 0f, 1f);
    }

    private static boolean isLocalPlayer(LivingEntity actor) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && actor == mc.player;
    }

    private static boolean resolveDrawn(LivingEntity actor) {
        ItemStack stack = actor.getMainHandItem();
        boolean itemDrawn = ShuoWeaponState.drawn(stack);
        if (isLocalPlayer(actor)) {
            return itemDrawn || ClientDataHolder.syncedCounter("g1_shuo_drawn") > 0;
        }
        return itemDrawn;
    }

    /** Receives broadcast WeaponPosePayload for both self and remote observers. */
    public static void receivePose(WeaponPosePayload p, LivingEntity actor) {
        if (p == null || actor == null || actor.level() == null) return;
        if (!actor.getMainHandItem().is(ModItems.SHUO_SWORD.get())) return;
        Track t = trackFor(actor);
        if (p.move() != Move.RELAX && p.started() < t.lastPoseStamp) return;
        t.lastPoseStamp = Math.max(t.lastPoseStamp, p.started());

        double now = nowFor(actor, 0f);
        double elapsed = Math.max(0.0, actor.level().getGameTime() - p.started());
        Action mapped = mapWeaponMove(p.move());
        if (mapped == Action.NONE) {
            if (p.move() != Move.IAI_READY) {
                transitionTo(t, Action.NONE, now, 1.0, 0.0, 1.0, resolveDrawn(actor), 2.5);
            }
            return;
        }
        double dur = Math.max(3.0, p.duration());
        double rate = Math.max(0.1, p.rate());
        if (elapsed >= dur / rate) return;

        // Ambient spawn/watch showcase never overrides an active sprint or player-triggered inspect.
        if ((mapped == Action.SPAWN || mapped == Action.SHOWCASE)
                && (actor.isSprinting() || t.inspectActive)) {
            return;
        }
        t.inspectActive = false;
        boolean drawnNow = resolveDrawn(actor);
        boolean startsDrawn = switch (mapped) {
            case SHEATHE -> true;
            case CHARGE, GUARD, RIPOSTE, MOON_FIRST -> false;
            case DRAW_CUT -> drawnNow && p.move() != Move.IAI_LOW;
            default -> drawnNow;
        };
        // Avoid double-triggering local owner if owner already started the same action cleanly.
        if (isLocalPlayer(actor) && t.action == mapped && Math.abs((now - elapsed) - t.startTick) < 3.0) {
            t.duration = dur;
            t.rate = rate;
            return;
        }
        transitionTo(t, mapped, now - elapsed, dur, p.progress(), rate, startsDrawn,
                mapped == Action.CHARGE || mapped == Action.GUARD ? 2.2 : 1.8);
    }

    /** Receives owner-only confirmed ShuoViewPayload so F5 third-person stays 1:1 synced with FP. */
    public static void receiveOwnerCue(ShuoViewPayload p, LivingEntity actor, boolean wasDrawn) {
        if (p == null || actor == null || actor.level() == null || !p.valid()) return;
        Track t = trackFor(actor);
        double now = nowFor(actor, 0f);
        double elapsed = Math.max(0.0, actor.level().getGameTime() - p.started());
        Action mapped = mapOwnerAction(p.action());
        if (mapped == Action.NONE) {
            transitionTo(t, Action.NONE, now, 1.0, 0.0, 1.0, wasDrawn, 2.5);
            return;
        }
        double dur = Math.max(4.0, p.ticks());
        if (p.action() == ShuoViewPayload.MOON_FIRST || p.action() == ShuoViewPayload.MOON_SECOND) {
            dur = Math.max(dur, 18.0);
        }
        if (elapsed >= dur) return;
        t.inspectActive = false;
        boolean startsDrawn = wasDrawn && p.action() != ShuoViewPayload.MOON_FIRST;
        if (p.action() == ShuoViewPayload.SHEATHE) startsDrawn = true;
        if (isBasicAction(mapped) && isBasicAction(t.action) && Math.abs((now - elapsed) - t.startTick) < 3.0) {
            t.action = mapped;
            t.duration = Math.max(t.duration, dur);
            return;
        }
        transitionTo(t, mapped, now - elapsed, dur, 0.0, 1.0, startsDrawn, 1.6);
    }

    /** Local basic-attack prediction for immediate FP + F5 third-person swing responsiveness. */
    public static void onLocalBasic(LivingEntity actor, int shuoAction, double startTick, double duration, boolean fromDrawn) {
        if (actor == null) return;
        Track t = trackFor(actor);
        t.inspectActive = false;
        Action mapped = mapOwnerAction(shuoAction);
        if (mapped == Action.NONE) mapped = fromDrawn ? Action.BASIC_RISE : Action.DRAW_CUT;
        transitionTo(t, mapped, startTick, Math.max(8.0, duration), 0.0, 1.0, fromDrawn, 1.4);
    }

    /** Starts mechanism-linked weapon inspect for both FP and F5 third-person. */
    public static boolean startInspect(LivingEntity actor, boolean drawn) {
        if (actor == null) return false;
        Track t = trackFor(actor);
        double now = nowFor(actor, 0f);
        Action cur = activeAction(t, now);
        if (cur != Action.NONE && cur != Action.SPAWN && cur != Action.SHOWCASE) return false;
        t.action = Action.NONE;
        t.prevAction = Action.NONE;
        t.prevProgress = 1.0;
        t.inspectActive = true;
        t.inspectDrawn = drawn;
        t.inspectStartTick = now;
        return true;
    }

    public static void cancelInspect(LivingEntity actor) {
        if (actor == null) return;
        Track t = TRACKS.get(actor.getId());
        if (t != null) t.inspectActive = false;
    }

    public static boolean isInspecting(LivingEntity actor, double now) {
        if (actor == null) return false;
        Track t = TRACKS.get(actor.getId());
        if (t == null || !t.inspectActive) return false;
        double elapsed = now - t.inspectStartTick;
        return elapsed >= 0.0 && elapsed < INSPECT_TICKS;
    }

    public static double inspectProgress(LivingEntity actor, double now) {
        if (actor == null) return -1.0;
        Track t = TRACKS.get(actor.getId());
        if (t == null || !t.inspectActive) return -1.0;
        double elapsed = now - t.inspectStartTick;
        if (elapsed < 0.0 || elapsed >= INSPECT_TICKS) return -1.0;
        return elapsed / INSPECT_TICKS;
    }

    public static boolean inspectDrawn(LivingEntity actor) {
        if (actor == null) return false;
        Track t = TRACKS.get(actor.getId());
        return t != null && t.inspectDrawn;
    }

    private static void transitionTo(Track t, Action next, double startTick, double duration,
                                     double initialProgress, double rate, boolean fromDrawn, double blendTicks) {
        double sampleNow = Math.max(startTick, t.lastSmoothTick > -500.0 ? t.lastSmoothTick : startTick);
        Action cur = activeAction(t, sampleNow);
        t.prevAction = cur;
        t.prevProgress = cur == Action.NONE ? 1.0 : rawProgress(t, sampleNow);
        t.blendStartTick = sampleNow;
        t.blendDuration = Math.max(1.0, blendTicks);
        t.action = next;
        t.startTick = startTick;
        t.duration = Math.max(1.0, duration);
        t.initialProgress = Math.clamp(initialProgress, 0.0, 0.95);
        t.rate = Math.max(0.1, rate);
        t.fromDrawn = fromDrawn;
    }

    private static boolean isBasicAction(Action a) {
        return a == Action.DRAW_CUT || a == Action.BASIC_RISE
                || a == Action.BASIC_SWEEP || a == Action.BASIC_RETURN;
    }

    private static Action activeAction(Track t, double now) {
        if (t.action == Action.NONE) return Action.NONE;
        double p = rawProgress(t, now);
        return (p >= 0.0 && p < 1.0) ? t.action : Action.NONE;
    }

    private static double rawProgress(Track t, double now) {
        if (t.action == Action.NONE) return 1.0;
        double elapsed = Math.max(0.0, now - t.startTick);
        return t.initialProgress + (elapsed * t.rate) / t.duration;
    }

    /** Frame-idempotent read-only snapshot for third-person skeletal rig, held weapon, and garb. */
    public static Snapshot sample(LivingEntity actor, float partial, float walkPos, float walkSpeed) {
        Track t = trackFor(actor);
        double now = nowFor(actor, partial);
        boolean local = isLocalPlayer(actor);
        boolean drawn = resolveDrawn(actor);

        // Remote swing fallback when no WeaponPosePayload arrived for a plain basic attack.
        boolean swinging = actor.isSwinging();
        if (swinging && !t.fallbackSwinging && activeAction(t, now) == Action.NONE && !local) {
            t.inspectActive = false;
            Action fb = !drawn ? Action.DRAW_CUT
                    : switch (t.fallbackCombo % 3) {
                        case 0 -> Action.BASIC_RISE;
                        case 1 -> Action.BASIC_SWEEP;
                        default -> Action.BASIC_RETURN;
                    };
            t.fallbackCombo++;
            transitionTo(t, fb, now, 11.0, 0.0, 1.0, drawn, 1.5);
        }
        t.fallbackSwinging = swinging;

        Action act = activeAction(t, now);
        if ((act == Action.SPAWN || act == Action.SHOWCASE) && actor.isSprinting()) {
            t.action = Action.NONE;
            act = Action.NONE;
        }
        double prog = act == Action.NONE ? 0.0 : Math.clamp(rawProgress(t, now), 0.0, 1.0);

        if (act == Action.NONE && t.inspectActive) {
            double elapsed = now - t.inspectStartTick;
            if (elapsed >= 0.0 && elapsed < INSPECT_TICKS && !actor.isSprinting()) {
                act = Action.INSPECT;
                prog = elapsed / INSPECT_TICKS;
            } else if (elapsed >= INSPECT_TICKS || actor.isSprinting()) {
                t.inspectActive = false;
            }
        }

        // Frame-idempotent exponential smoothing for sprint and drawn transitions (no step jumps).
        boolean wantSprint = actor.isSprinting() && act == Action.NONE;
        if (t.lastSmoothTick < -500.0 || now < t.lastSmoothTick - 2.0) {
            t.sprintWeight = wantSprint ? 1f : 0f;
            t.drawnWeight = drawn ? 1f : 0f;
            t.lastSmoothTick = now;
        } else if (now > t.lastSmoothTick) {
            double dt = Math.min(2.0, now - t.lastSmoothTick);
            float sprintRate = wantSprint ? 0.34f : 0.42f;
            float sAlpha = (float) (1.0 - Math.exp(-sprintRate * dt));
            t.sprintWeight += ((wantSprint ? 1f : 0f) - t.sprintWeight) * sAlpha;
            if (t.sprintWeight < 1e-3f && !wantSprint) t.sprintWeight = 0f;

            float dAlpha = (float) (1.0 - Math.exp(-0.48 * dt));
            t.drawnWeight += ((drawn ? 1f : 0f) - t.drawnWeight) * dAlpha;
            if (t.drawnWeight < 1e-3f && !drawn) t.drawnWeight = 0f;
            if (t.drawnWeight > 0.999f && drawn) t.drawnWeight = 1f;
            t.lastSmoothTick = now;
        }

        float actionBlend = act == Action.NONE ? 1f
                : (float) smooth((now - t.blendStartTick) / t.blendDuration);

        float gaugeFrac;
        boolean counterReady;
        boolean eclipseActive;
        if (local) {
            gaugeFrac = Math.clamp(ClientDataHolder.syncedCounter("g1_shuo_gauge") / 100f, 0f, 1f);
            counterReady = ClientDataHolder.syncedCounter("g1_shuo_ready") > 0
                    || ClientDataHolder.buffTicks("g1_shuo_followup") > 0;
            eclipseActive = ClientDataHolder.buffTicks("g1_shuo_eclipse") > 0;
        } else {
            gaugeFrac = act == Action.CHARGE ? 0.85f : (drawn ? 0.55f : 0.25f);
            counterReady = act == Action.GUARD || act == Action.RIPOSTE;
            eclipseActive = act == Action.DASH || act == Action.SHOWCASE;
        }

        float unsheathed = computeUnsheathed(act, prog, drawn, t.fromDrawn, t.inspectDrawn);
        return new Snapshot(
                act, prog, t.prevAction, t.prevProgress, actionBlend,
                drawn, t.drawnWeight, t.sprintWeight,
                walkPos, walkSpeed, actor.onGround(), now,
                unsheathed, gaugeFrac, counterReady, eclipseActive, t.fromDrawn);
    }

    /** Pure-math helper computing smooth [0..1] blade extraction fraction for hip/hand continuity. */
    public static float computeUnsheathed(Action act, double p, boolean drawn, boolean fromDrawn, boolean inspectDrawn) {
        return switch (act) {
            case SHEATHE -> (float) (1.0 - smooth((p - 0.34) / 0.48));
            case GUARD -> drawn ? 1f : (float) (0.34 * smooth(p / 0.20) * (1.0 - smooth((p - 0.78) / 0.22)));
            case RIPOSTE -> (float) ((0.34 + 0.66 * smooth(p / 0.18)) * (1.0 - smooth((p - 0.56) / 0.42)));
            case CHARGE -> drawn ? 1f : (float) (0.14 * smooth(p / 0.45));
            case DRAW_CUT, MOON_FIRST -> fromDrawn ? 1f : (float) smooth(p / 0.28);
            case INSPECT -> {
                if (inspectDrawn || drawn) yield 1f;
                // Koi-guchi-kiri: thumb pushes 38% of curved blade clear of the throat, pauses, then locks shut.
                double out = smooth(p / 0.28);
                double in = 1.0 - smooth((p - 0.70) / 0.24);
                yield (float) (0.38 * out * in);
            }
            case SPAWN -> drawn ? 1f : 0f;
            case SHOWCASE -> (float) (smooth(p / 0.24) * (1.0 - smooth((p - 0.68) / 0.32)));
            default -> drawn ? 1f : 0f;
        };
    }

    /** Returns smooth [0..1] unsheathed amount for compatibility with legacy callers. */
    public static float unsheathed(LivingEntity actor, float partial) {
        if (actor == null) return -1f;
        Track t = TRACKS.get(actor.getId());
        if (t == null) return -1f;
        double now = nowFor(actor, partial);
        Action act = activeAction(t, now);
        if (act == Action.NONE && t.inspectActive) {
            double elapsed = now - t.inspectStartTick;
            if (elapsed >= 0.0 && elapsed < INSPECT_TICKS) {
                return computeUnsheathed(Action.INSPECT, elapsed / INSPECT_TICKS,
                        resolveDrawn(actor), t.fromDrawn, t.inspectDrawn);
            }
        }
        if (act == Action.NONE) return -1f;
        return computeUnsheathed(act, Math.clamp(rawProgress(t, now), 0.0, 1.0),
                resolveDrawn(actor), t.fromDrawn, t.inspectDrawn);
    }

    /** Read-only cosmetic linkage directive consumed by {@code HeroGarbRenderer.renderShuo}. */
    public static GarbDirective garbDirective(LivingEntity actor, float partial) {
        if (actor == null) return GarbDirective.NEUTRAL;
        Track t = TRACKS.get(actor.getId());
        if (t == null) return GarbDirective.NEUTRAL;
        double now = nowFor(actor, partial);
        Action act = activeAction(t, now);
        if ((act == Action.SPAWN || act == Action.SHOWCASE) && actor.isSprinting()) {
            t.action = Action.NONE;
            act = Action.NONE;
        }
        double prog = act == Action.NONE ? 0.0 : Math.clamp(rawProgress(t, now), 0.0, 1.0);
        if (act == Action.NONE && t.inspectActive) {
            double elapsed = now - t.inspectStartTick;
            if (elapsed >= 0.0 && elapsed < INSPECT_TICKS) {
                act = Action.INSPECT;
                prog = elapsed / INSPECT_TICKS;
            }
        }
        return sampleGarbDirective(act, prog, t.sprintWeight);
    }

    /** Pure-math GarbDirective sampler shared by rendering and quantitative MotionChecks. */
    public static GarbDirective sampleGarbDirective(Action act, double p, float sprintWeight) {
        float pulse = (float) Math.sin(Math.PI * Math.clamp(p, 0.0, 1.0));
        float burst = (float) (smooth(p / 0.22) * (1.0 - smooth((p - 0.52) / 0.48)));
        return switch (act) {
            case CHARGE -> new GarbDirective(-1.35f * (float) smooth(p), 0.28f * (float) smooth(p),
                    0.18f * (float) smooth(p), -0.22f * (float) smooth(p), 0.55f * (float) smooth(p), 0f);
            case DRAW_CUT, RIPOSTE -> new GarbDirective(-1.10f * burst, 0.62f * burst,
                    0.34f * burst, 0.52f * burst, 0.90f * burst, 0f);
            case BASIC_RISE -> new GarbDirective(-0.45f * burst, 0.30f * burst,
                    0.16f * burst, 0.32f * burst, 0.42f * burst, 0f);
            case BASIC_SWEEP -> new GarbDirective(-0.55f * burst, -0.38f * burst,
                    0.20f * burst, -0.45f * burst, 0.50f * burst, 0f);
            case BASIC_RETURN -> new GarbDirective(-0.40f * burst, 0.34f * burst,
                    0.16f * burst, 0.36f * burst, 0.45f * burst, 0f);
            case GUARD -> new GarbDirective(-0.70f * pulse, -0.22f * pulse,
                    0.14f * pulse, -0.18f * pulse, 0.65f * pulse, 0f);
            case DASH, PURSUE -> new GarbDirective(-0.95f * burst, 0.48f * burst,
                    0.42f * burst, 0.46f * burst, 0.72f * burst, 0f);
            case MOON_FIRST, MOON_SECOND, MOON_THIRD, RETURNING_MOON -> new GarbDirective(
                    -1.45f * burst, (act == Action.MOON_SECOND ? -0.68f : 0.68f) * burst,
                    0.36f * burst, (act == Action.MOON_SECOND ? -0.58f : 0.58f) * burst, 1.0f * burst, 0f);
            case SHEATHE -> new GarbDirective(0.35f * pulse, -0.18f * pulse,
                    0.10f * pulse, -0.14f * pulse, 0.25f * (1f - (float) p), 0f);
            case INSPECT -> new GarbDirective(-0.75f * pulse, 0.26f * pulse,
                    0.06f * pulse, 0.16f * pulse, 0.35f * pulse, pulse);
            case SPAWN -> new GarbDirective(-0.35f * pulse, 0.14f * pulse,
                    0.08f * pulse, 0.10f * pulse, 0.20f * pulse, 0f);
            case SHOWCASE -> new GarbDirective(-1.15f * pulse, 0.45f * pulse,
                    0.26f * pulse, 0.35f * pulse, 0.85f * pulse, 0f);
            case NONE -> new GarbDirective(0f, 0f, 0.08f * sprintWeight, 0f, 0f, 0f);
        };
    }

    private static Action mapWeaponMove(Move m) {
        if (m == null) return Action.NONE;
        return switch (m) {
            case IAI_LOW -> Action.DRAW_CUT;
            case IAI_RISE -> Action.BASIC_RISE;
            case IAI_SWEEP -> Action.BASIC_SWEEP;
            case IAI_BACK -> Action.BASIC_RETURN;
            case SHEATHE -> Action.SHEATHE;
            case MOON_READY -> Action.CHARGE;
            case IAI_READY -> Action.NONE;
            case IAI_GUARD -> Action.GUARD;
            case IAI_RIPOSTE -> Action.RIPOSTE;
            case IAI_DASH -> Action.DASH;
            case FIRST -> Action.MOON_FIRST;
            case SECOND -> Action.MOON_SECOND;
            case THIRD -> Action.MOON_THIRD;
            case FINAL -> Action.RETURNING_MOON;
            case PURSUE -> Action.PURSUE;
            case IAI_SPAWN -> Action.SPAWN;
            case IAI_PICK, IAI_WIN, IAI_FINISH, IAI_WATCH -> Action.SHOWCASE;
            default -> Action.NONE;
        };
    }

    private static Action mapOwnerAction(int action) {
        return switch (action) {
            case ShuoViewPayload.DRAW, ShuoViewPayload.CUT_DOWN -> Action.DRAW_CUT;
            case ShuoViewPayload.BASIC_RISE -> Action.BASIC_RISE;
            case ShuoViewPayload.BASIC_SWEEP, ShuoViewPayload.CUT_RIGHT -> Action.BASIC_SWEEP;
            case ShuoViewPayload.BASIC_RETURN, ShuoViewPayload.CUT_LEFT -> Action.BASIC_RETURN;
            case ShuoViewPayload.SHEATHE -> Action.SHEATHE;
            case ShuoViewPayload.CHARGE -> Action.CHARGE;
            case ShuoViewPayload.GUARD, ShuoViewPayload.COUNTER -> Action.GUARD;
            case ShuoViewPayload.RIPOSTE -> Action.RIPOSTE;
            case ShuoViewPayload.FLASH, ShuoViewPayload.RETREAT -> Action.DASH;
            case ShuoViewPayload.MOON_FIRST -> Action.MOON_FIRST;
            case ShuoViewPayload.MOON_SECOND -> Action.MOON_SECOND;
            case ShuoViewPayload.MOON_THIRD -> Action.MOON_THIRD;
            case ShuoViewPayload.RETURNING_MOON -> Action.RETURNING_MOON;
            case ShuoViewPayload.PURSUIT -> Action.PURSUE;
            default -> Action.NONE;
        };
    }
}
