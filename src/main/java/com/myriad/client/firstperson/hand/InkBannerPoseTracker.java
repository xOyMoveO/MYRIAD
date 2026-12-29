package com.myriad.client.firstperson.hand;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.xuanchen.InkCastAnimation;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * Per-entity frame-idempotent third-person pose, locomotion, F5 inspect, and garb-linkage tracker
 * for Xuanchen (玄阵·墨尘 / {@code zhenqi}).
 *
 * <p>Driven purely by received {@link AbilityVfxPayload} events (personal cues for the local player
 * and public theme-3 world VFX for remote observers), plus local F5 inspect progress. Never alters
 * gameplay state or authoritative timing.
 */
public final class InkBannerPoseTracker {
    public enum Action {
        NONE,
        BASIC_1,
        BASIC_2,
        BASIC_3,
        Q_BIND,
        W_AIM,
        W_GATE,
        EA_WINDUP,
        EA_VOLLEY,
        EA_SELF,
        EB_AIM,
        EB_GUARD,
        RA_WINDUP,
        RA_OPEN,
        RB_AIM,
        RB_LOCK
    }

    public record Snapshot(
            double clockTicks,
            Action action,
            double actionProgress,
            Action previousAction,
            double previousProgress,
            double blendAlpha,
            double channelProgress,
            double sprintWeight,
            float walkPos,
            float walkSpeed,
            double inspectProgress,
            double inspectCancelFrom,
            double inspectCancelAlpha,
            double activatePulse) {

        public boolean active() {
            return action != Action.NONE && actionProgress >= 0.0 && actionProgress < 1.0;
        }
    }

    public record GarbDirective(
            float castIntensity,
            float arrayIntensity,
            float ultIntensity,
            float inspectIntensity,
            float sprintWeight,
            float activatePulse) {
        public static final GarbDirective IDLE = new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f);
    }

    private static final double BLEND_TICKS = 3.2;
    private static final double INSPECT_CANCEL_TICKS = 4.2;
    private static final double SPRINT_IN_TICKS = 3.5;
    private static final double SPRINT_OUT_TICKS = 4.5;
    private static final double ACTIVATE_PULSE_TICKS = 7.5;

    private static final class Track {
        Action action = Action.NONE;
        double started = Double.NEGATIVE_INFINITY;
        double duration = 1.0;
        Action prevAction = Action.NONE;
        double prevProgress = 0.0;
        double blendStart = Double.NEGATIVE_INFINITY;
        double channelProgress = 0.0;
        double priorChannel = 0.0;
        double channelSampledAt = Double.NEGATIVE_INFINITY;
        double sprintWeight = 0.0;
        double lastSampleClock = Double.NEGATIVE_INFINITY;
        long lastStamp = Long.MIN_VALUE;
        int basicStep = -1;
        double inspectStart = Double.NEGATIVE_INFINITY;
        double inspectCancelFrom = 0.0;
        double inspectCancelStart = Double.NEGATIVE_INFINITY;
        double activateStart = Double.NEGATIVE_INFINITY;
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private InkBannerPoseTracker() {}

    public static void reset() {
        TRACKS.clear();
    }

    public static void clearEntity(int entityId) {
        TRACKS.remove(entityId);
    }

    public static void tick() {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        double now = mc.level.getGameTime();
        TRACKS.entrySet().removeIf(entry -> {
            var entity = mc.level.getEntity(entry.getKey());
            if (!(entity instanceof AbstractClientPlayer p) || !p.isAlive() || p.isSpectator()
                    || !p.getMainHandItem().is(ModItems.ZHENQI.get())) {
                return true;
            }
            Track tr = entry.getValue();
            boolean idleAction = tr.action == Action.NONE || now - tr.started > tr.duration + 24.0;
            boolean idleInspect = !Double.isFinite(tr.inspectStart)
                    || now - tr.inspectStart > InkHandMotion.INSPECT_DURATION + 12.0;
            return idleAction && idleInspect && tr.sprintWeight < 1e-3 && now - tr.lastSampleClock > 40.0;
        });
    }

    public static void startLocalInspect(int entityId, double now) {
        Track tr = TRACKS.computeIfAbsent(entityId, ignored -> new Track());
        tr.inspectStart = now;
        tr.inspectCancelStart = Double.NEGATIVE_INFINITY;
    }

    public static void cancelLocalInspect(int entityId, double now) {
        Track tr = TRACKS.get(entityId);
        if (tr == null || !Double.isFinite(tr.inspectStart)) return;
        double prog = (now - tr.inspectStart) / InkHandMotion.INSPECT_DURATION;
        if (prog > 0.0 && prog < 1.0) {
            tr.inspectCancelFrom = prog;
            tr.inspectCancelStart = now;
        }
        tr.inspectStart = Double.NEGATIVE_INFINITY;
    }

    public static void abortLocal(int entityId, double now) {
        Track tr = TRACKS.get(entityId);
        if (tr == null) return;
        cancelLocalInspect(entityId, now);
        if (tr.action != Action.NONE) {
            transitionTo(tr, Action.NONE, now, 1.0, 0.0);
        }
    }

    /** Routes both personal owner cues and public remote observer theme-3 VFX into third-person state. */
    public static void receive(AbilityVfxPayload p) {
        if (p == null || p.theme() != 3 || !p.valid()) return;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()) return;
        boolean isLocal = p.owner() == mc.player.getId();
        if (!isLocal && (p.personal() || !FogOfWarClient.shouldRenderPlayer(p.owner()))) return;

        Track tr = TRACKS.computeIfAbsent(p.owner(), ignored -> new Track());
        double now = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);

        if (InkCastAnimation.cue(p) || InkCastAnimation.firstPersonCue(p)) {
            int signal = (int) p.angle();
            if (signal == InkCastAnimation.ACTIVATE) {
                tr.activateStart = now;
                return;
            }
            if (signal == InkCastAnimation.STOP) {
                if (isHoldAction(tr.action)) {
                    transitionTo(tr, Action.NONE, now, 1.0, 0.0);
                }
                return;
            }
            if (signal == InkCastAnimation.BASIC) {
                cancelLocalInspect(p.owner(), now);
                if (tr.lastStamp != p.started()) {
                    tr.basicStep = (tr.basicStep + 1) % 3;
                    tr.lastStamp = p.started();
                }
                Action act = switch (Math.floorMod(tr.basicStep, 3)) {
                    case 1 -> Action.BASIC_2;
                    case 2 -> Action.BASIC_3;
                    default -> Action.BASIC_1;
                };
                transitionTo(tr, act, now, 9.2, 0.0);
                return;
            }
            if (signal == InkCastAnimation.AIM) {
                cancelLocalInspect(p.owner(), now);
                Action aim = switch (p.variant()) {
                    case 5 -> Action.EB_AIM;
                    case 7 -> Action.RB_AIM;
                    default -> Action.W_AIM;
                };
                refreshHold(tr, aim, now, Math.max(9.0, p.life()), 0.0);
                tr.lastStamp = p.started();
                return;
            }
            if (signal == InkCastAnimation.WINDUP) {
                cancelLocalInspect(p.owner(), now);
                Action wind = p.variant() == 4 ? Action.EA_WINDUP : Action.RA_WINDUP;
                refreshHold(tr, wind, now, Math.max(10.0, p.life()), Math.clamp(p.radius() / 16.0, 0.0, 1.0));
                tr.lastStamp = p.started();
                return;
            }
            if (signal == InkCastAnimation.RELEASE || signal == InkCastAnimation.SELF) {
                cancelLocalInspect(p.owner(), now);
                Action rel = actionForRelease(p.variant(), signal == InkCastAnimation.SELF);
                double dur = durationFor(rel);
                transitionTo(tr, rel, now, dur, 0.0);
                tr.lastStamp = p.started();
                return;
            }
            return;
        }

        // Public world VFX fallback for remote observers (never double-fires for local owner).
        if (isLocal) return;
        if (p.kind() == AbilityVfxGeometry.FLIGHT) {
            if (p.variant() == 0 && p.started() > tr.lastStamp) {
                tr.basicStep = (tr.basicStep + 1) % 3;
                tr.lastStamp = p.started();
                Action act = switch (Math.floorMod(tr.basicStep, 3)) {
                    case 1 -> Action.BASIC_2;
                    case 2 -> Action.BASIC_3;
                    default -> Action.BASIC_1;
                };
                transitionTo(tr, act, now, 9.2, 0.0);
            } else if (p.variant() == 2 && p.started() > tr.lastStamp) {
                tr.lastStamp = p.started();
                transitionTo(tr, Action.Q_BIND, now, durationFor(Action.Q_BIND), 0.0);
            } else if (p.variant() == 4 && p.started() > tr.lastStamp) {
                tr.lastStamp = p.started();
                transitionTo(tr, Action.EA_VOLLEY, now, durationFor(Action.EA_VOLLEY), 0.0);
            }
        } else if (p.kind() == AbilityVfxGeometry.SEAL) {
            if (p.variant() == 3 && p.angle() == 0 && p.started() > tr.lastStamp + 6) {
                tr.lastStamp = p.started();
                transitionTo(tr, Action.W_GATE, now, durationFor(Action.W_GATE), 0.0);
            } else if (p.variant() == 6 && p.angle() == 359) {
                refreshHold(tr, Action.RA_WINDUP, now, 12.0, Math.clamp(tr.channelProgress + 0.14, 0.0, 1.0));
                tr.lastStamp = p.started();
            } else if (p.variant() == 6 && p.angle() == 360 && p.started() > tr.lastStamp) {
                tr.lastStamp = p.started();
                transitionTo(tr, Action.RA_OPEN, now, durationFor(Action.RA_OPEN), 0.0);
            } else if (p.variant() == 5 && p.angle() == 359 && p.started() > tr.lastStamp) {
                tr.lastStamp = p.started();
                transitionTo(tr, Action.EB_GUARD, now, durationFor(Action.EB_GUARD), 0.0);
            } else if (p.variant() == 7 && p.angle() == 359 && p.started() > tr.lastStamp) {
                tr.lastStamp = p.started();
                transitionTo(tr, Action.RB_LOCK, now, durationFor(Action.RB_LOCK), 0.0);
            }
        }
    }

    /** Frame-idempotent sampler for any living Xuanchen entity (local or remote). */
    public static Snapshot sample(LivingEntity actor, float partial) {
        double now = actor.level().getGameTime() + partial;
        Track tr = TRACKS.computeIfAbsent(actor.getId(), ignored -> new Track());

        boolean sprinting = actor.isSprinting() && !actor.isCrouching() && !actor.isPassenger();
        float walkSpeed = actor.walkAnimation.speed(partial);
        float walkPos = actor.walkAnimation.position(partial);

        // Advance sprint weight monotonically; repeated queries in the same frame yield dt = 0.
        if (!Double.isFinite(tr.lastSampleClock)) {
            tr.lastSampleClock = now;
            tr.sprintWeight = sprinting ? 1.0 : 0.0;
        } else {
            double dt = Math.clamp(now - tr.lastSampleClock, 0.0, 4.0);
            if (dt > 1e-6) {
                tr.lastSampleClock = now;
                double rate = sprinting ? (1.0 / SPRINT_IN_TICKS) : (1.0 / SPRINT_OUT_TICKS);
                double target = sprinting ? 1.0 : 0.0;
                double step = rate * dt;
                if (tr.sprintWeight < target) tr.sprintWeight = Math.min(target, tr.sprintWeight + step);
                else tr.sprintWeight = Math.max(target, tr.sprintWeight - step);
            }
        }

        if (sprinting && Double.isFinite(tr.inspectStart)) {
            cancelLocalInspect(actor.getId(), now);
        }

        Action cur = tr.action;
        double prog = -1.0;
        if (cur != Action.NONE) {
            double age = now - tr.started;
            if (age >= 0.0 && age < tr.duration) {
                prog = age / Math.max(1e-4, tr.duration);
            } else if (age >= tr.duration) {
                // Smoothly hand off expired action into previousAction so settle never snaps.
                tr.prevAction = cur;
                tr.prevProgress = 1.0;
                tr.blendStart = tr.started + tr.duration;
                tr.action = Action.NONE;
                cur = Action.NONE;
            }
        }

        double blendAlpha = 1.0;
        if (Double.isFinite(tr.blendStart)) {
            double bAge = now - tr.blendStart;
            if (bAge >= 0.0 && bAge < BLEND_TICKS) {
                blendAlpha = smooth(bAge / BLEND_TICKS);
            } else if (bAge >= BLEND_TICKS) {
                tr.prevAction = Action.NONE;
                tr.blendStart = Double.NEGATIVE_INFINITY;
            }
        }

        double chanProg = tr.channelProgress;
        if (cur == Action.RA_WINDUP || cur == Action.EA_WINDUP) {
            double since = Math.max(0.0, now - tr.channelSampledAt);
            chanProg = tr.priorChannel + (tr.channelProgress - tr.priorChannel) * Math.clamp(since * 0.5, 0.0, 1.0);
        }

        double inspProg = -1.0;
        if (cur == Action.NONE && Double.isFinite(tr.inspectStart)) {
            double iAge = now - tr.inspectStart;
            if (iAge >= 0.0 && iAge < InkHandMotion.INSPECT_DURATION) {
                inspProg = iAge / InkHandMotion.INSPECT_DURATION;
            } else if (iAge >= InkHandMotion.INSPECT_DURATION) {
                tr.inspectStart = Double.NEGATIVE_INFINITY;
            }
        }

        double inspCancelAlpha = 1.0;
        if (Double.isFinite(tr.inspectCancelStart)) {
            double cAge = now - tr.inspectCancelStart;
            if (cAge >= 0.0 && cAge < INSPECT_CANCEL_TICKS) {
                inspCancelAlpha = smooth(cAge / INSPECT_CANCEL_TICKS);
            } else if (cAge >= INSPECT_CANCEL_TICKS) {
                tr.inspectCancelStart = Double.NEGATIVE_INFINITY;
            }
        }

        double actPulse = 0.0;
        if (Double.isFinite(tr.activateStart)) {
            double pAge = now - tr.activateStart;
            if (pAge >= 0.0 && pAge < ACTIVATE_PULSE_TICKS) {
                actPulse = Math.sin(Math.PI * (pAge / ACTIVATE_PULSE_TICKS));
            } else if (pAge >= ACTIVATE_PULSE_TICKS) {
                tr.activateStart = Double.NEGATIVE_INFINITY;
            }
        }

        return new Snapshot(
                now, cur, prog, tr.prevAction, tr.prevProgress, blendAlpha,
                chanProg, tr.sprintWeight, walkPos, walkSpeed,
                inspProg, tr.inspectCancelFrom, inspCancelAlpha, actPulse);
    }

    /** Pure-math garment linkage directive for {@code HeroGarbRenderer.renderXuanchen}. */
    public static GarbDirective garbDirective(Snapshot snap) {
        if (snap == null) return GarbDirective.IDLE;
        float cast = 0f;
        float array = 0f;
        float ult = 0f;
        if (snap.active()) {
            double env = Math.sin(Math.PI * Math.clamp(snap.actionProgress(), 0.0, 1.0));
            switch (snap.action()) {
                case BASIC_1, BASIC_2, BASIC_3 -> cast = (float) (0.55 * env);
                case Q_BIND, EA_WINDUP, EA_VOLLEY, EA_SELF -> cast = (float) (0.85 * env);
                case W_AIM, W_GATE, EB_AIM, EB_GUARD -> {
                    cast = (float) (0.50 * env);
                    array = (float) (snap.action() == Action.W_AIM || snap.action() == Action.EB_AIM ? 0.65 : 0.95 * env);
                }
                case RA_WINDUP -> {
                    array = (float) (0.55 + 0.45 * snap.channelProgress());
                    ult = (float) (0.45 + 0.55 * snap.channelProgress());
                }
                case RA_OPEN -> {
                    cast = (float) (0.75 * env);
                    array = (float) (0.95 * env);
                    ult = (float) Math.max(0.25, env);
                }
                case RB_AIM -> {
                    array = 0.72f;
                    ult = 0.55f;
                }
                case RB_LOCK -> {
                    cast = (float) (0.80 * env);
                    array = (float) (0.90 * env);
                    ult = (float) Math.max(0.22, env);
                }
                case NONE -> {}
            }
        }
        float inspect = snap.inspectProgress() >= 0.0
                ? (float) Math.sin(Math.PI * Math.clamp(snap.inspectProgress(), 0.0, 1.0))
                : 0f;
        return new GarbDirective(
                cast, array, ult, inspect,
                (float) smooth(snap.sprintWeight()),
                (float) snap.activatePulse());
    }

    /** Convenience lookup for {@code HeroGarbRenderer.renderXuanchen}. */
    public static GarbDirective sampleGarb(LivingEntity actor, float partial) {
        if (actor == null) return GarbDirective.IDLE;
        return garbDirective(sample(actor, partial));
    }

    private static void refreshHold(Track tr, Action hold, double now, double life, double progress) {
        boolean same = tr.action == hold && now < tr.started + tr.duration;
        if (!same) {
            capturePrevious(tr, now);
            tr.action = hold;
            tr.started = now;
            tr.priorChannel = 0.0;
        } else {
            tr.priorChannel = tr.channelProgress;
        }
        tr.duration = (now - tr.started) + life;
        tr.channelProgress = progress;
        tr.channelSampledAt = now;
    }

    private static void transitionTo(Track tr, Action next, double now, double duration, double channelProg) {
        capturePrevious(tr, now);
        tr.action = next;
        tr.started = now;
        tr.duration = Math.max(1.0, duration);
        tr.channelProgress = channelProg;
        tr.priorChannel = channelProg;
        tr.channelSampledAt = now;
    }

    private static void capturePrevious(Track tr, double now) {
        if (tr.action != Action.NONE && now >= tr.started && now < tr.started + tr.duration) {
            tr.prevAction = tr.action;
            tr.prevProgress = Math.clamp((now - tr.started) / Math.max(1e-4, tr.duration), 0.0, 1.0);
        } else {
            tr.prevAction = Action.NONE;
            tr.prevProgress = 0.0;
        }
        tr.blendStart = now;
    }

    private static boolean isHoldAction(Action a) {
        return a == Action.W_AIM || a == Action.EB_AIM || a == Action.RB_AIM
                || a == Action.EA_WINDUP || a == Action.RA_WINDUP;
    }

    private static Action actionForRelease(int variant, boolean self) {
        return switch (variant) {
            case 2 -> Action.Q_BIND;
            case 3 -> Action.W_GATE;
            case 4 -> self ? Action.EA_SELF : Action.EA_VOLLEY;
            case 5 -> Action.EB_GUARD;
            case 6 -> Action.RA_OPEN;
            case 7 -> Action.RB_LOCK;
            default -> Action.BASIC_1;
        };
    }

    private static double durationFor(Action a) {
        return switch (a) {
            case Q_BIND -> 11.5;
            case W_GATE -> 12.5;
            case EA_VOLLEY, EA_SELF -> 10.5;
            case EB_GUARD -> 13.0;
            case RA_OPEN -> 15.0;
            case RB_LOCK -> 14.0;
            default -> 9.2;
        };
    }

    public static double smooth(double t) {
        double c = Math.clamp(t, 0.0, 1.0);
        return c * c * (3.0 - 2.0 * c);
    }
}
