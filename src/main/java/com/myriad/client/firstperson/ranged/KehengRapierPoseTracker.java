package com.myriad.client.firstperson.ranged;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;

/**
 * Per-entity frame-idempotent pose &amp; garb tracker for Keheng (时律·刻衡 / {@code hengke}).
 *
 * <p>Consumes public {@link WeaponPosePayload} cues for both local player (FP + F5) and remote
 * observers, tracks sustained E-B follow field separately from active combat actions, manages
 * smooth action-to-action blending, sprint ramping, local F5 inspect synchronization, and
 * emits read-only {@link GarbDirective} cues for {@code HeroGarbRenderer}.
 */
public final class KehengRapierPoseTracker {
    public enum Action {
        NONE,
        BASIC_THRUST,
        Q_WINDUP,
        Q_THRUST,
        Q_CALIBRATE,
        W_STEP,
        W_RELAX,
        EA_AIM,
        EA_BOUNDARY,
        EB_WINDUP,
        EB_CLOSE,
        RA_AIM,
        RA_DOME,
        RB_WINDUP,
        RB_LINE,
        ACCENT_ECHO,
        ACCENT_SHIELD
    }

    public record Snapshot(
            double clockTicks,
            Action action,
            double actionProgress,
            Action previousAction,
            double previousProgress,
            double blendAlpha,
            double sprintWeight,
            float walkPos,
            float walkSpeed,
            float aimTurnRad,
            float stepRelYawRad,
            boolean followField,
            double inspectProgress,
            double inspectCancelFrom,
            double inspectCancelAlpha) {

        public boolean active() {
            return action != Action.NONE && actionProgress >= 0.0 && actionProgress < 1.0;
        }
    }

    public record GarbDirective(
            float chronoPulse,
            float chargeLock,
            float dashBias,
            float ultWeight,
            float coatLift,
            boolean inspectActive) {
        public static final GarbDirective NEUTRAL = new GarbDirective(0f, 0f, 0f, 0f, 0f, false);
    }

    private static final double SPRINT_RAMP_IN = 3.5;
    private static final double SPRINT_RAMP_OUT = 4.5;
    private static final double ACTION_BLEND_TICKS = 2.4;
    private static final double INSPECT_CANCEL_TICKS = 3.5;

    private static final class Track {
        LivingEntity entity;
        Action action = Action.NONE;
        double actionStart = Double.NEGATIVE_INFINITY;
        double actionDuration = 1.0;
        float actionRate = 1.0f;
        float actionInitialProgress = 0f;
        float actionYaw = 0f;
        boolean hasYaw = false;
        int basicPhase=2;
        long lastBasic=Long.MIN_VALUE;
        long hiddenUntil=Long.MIN_VALUE;
        long latestCueTick = Long.MIN_VALUE;

        Action previousAction = Action.NONE;
        double previousProgress = 1.0;
        double blendStart = Double.NEGATIVE_INFINITY;

        double followEndTick = Double.NEGATIVE_INFINITY;

        double sprintWeight = 0.0;
        double lastSampleClock = Double.NEGATIVE_INFINITY;

        double inspectStart = Double.NEGATIVE_INFINITY;
        double inspectCancelStart = Double.NEGATIVE_INFINITY;
        double inspectCancelFrom = 0.0;

        boolean lastSwinging;
    }

    private static final Map<Integer, Track> TRACKS = new HashMap<>();

    private KehengRapierPoseTracker() {}

    public static void reset() {
        TRACKS.clear();
    }

    public static void clearEntity(int entityId) {
        TRACKS.remove(entityId);
    }

    public static void tick() {
        prune(Minecraft.getInstance());
    }

    public static void prune(Minecraft mc) {
        if (mc == null || mc.level == null || !ClientDataHolder.modEnabled()) {
            TRACKS.clear();
            return;
        }
        TRACKS.values().removeIf(t -> t.entity == null
                || t.entity.level() != mc.level
                || t.entity.isRemoved()
                || !t.entity.isAlive()
                || t.entity.isSpectator()
                || !t.entity.getMainHandItem().is(ModItems.HENGKE.get())
                || (mc.player != null && !FogOfWarClient.canTrack(t.entity, mc.player)));
    }

    /** Receives a public server {@link WeaponPosePayload} for any visible Keheng player. */
    public static boolean vanished(net.minecraft.world.entity.Entity actor){
        var t=TRACKS.get(actor.getId());
        return t!=null && t.entity==actor && actor.level().getGameTime()<t.hiddenUntil;
    }
    static int phase(LivingEntity actor){
        var t=TRACKS.get(actor.getId());
        return t==null?2:t.basicPhase;
    }

    public static void receive(WeaponPosePayload p, LivingEntity actor) {
        if (p == null || actor == null || actor.level() == null) return;
        double now = actor.level().getGameTime();
        Track t = TRACKS.computeIfAbsent(actor.getId(), ignored -> new Track());
        if (t.entity != actor) {
            resetTrack(t, actor);
        }
        if (p.started() < t.latestCueTick) return;
        t.latestCueTick = p.started();

        Move move = p.move();
        if(actor.getMainHandItem().is(com.myriad.registry.ModItems.HENGKE.get())
                && (move==Move.STEP || move==Move.PURSUE || move==Move.FIELD_SHIELD))
            t.hiddenUntil=p.started()+(move==Move.FIELD_SHIELD?7:3);
        if(move==Move.RAPIER && p.started()>t.lastBasic){
            t.basicPhase=(t.basicPhase+1)%3;
            t.lastBasic=p.started();
        }
        if (move == Move.FOLLOW) {
            double dur = Math.max(1.0, p.duration() / Math.max(0.1, p.rate()));
            t.followEndTick = Math.max(t.followEndTick, p.started() + dur);
        }
        if (move == Move.CLOSE_FIELD || move == Move.DROP_FIELD) {
            t.followEndTick = Double.NEGATIVE_INFINITY;
        }

        Action mapped = mapMove(move);
        if (mapped == Action.NONE) return;

        // Accents (ECHO / FIELD_SHIELD) do not overwrite an active primary skill or rapier lunge.
        if ((mapped == Action.ACCENT_ECHO || mapped == Action.ACCENT_SHIELD) && isActionActive(t, now)) {
            return;
        }
        // Cancel inspect gracefully on any real combat action.
        cancelInspectInternal(t, now);

        // If local basic prediction already started a fresh thrust within 2 ticks, keep smooth continuity.
        if (mapped == Action.BASIC_THRUST
                && t.action == Action.BASIC_THRUST
                && now - t.actionStart >= -0.5
                && now - t.actionStart <= 2.5) {
            return;
        }

        transitionTo(t, mapped, p.started(), Math.max(2.0, p.duration()),
                Math.max(0.1f, p.rate()), p.progress(), p.yaw(), hasDirectionalYaw(move), now);
    }

    /** Local low-latency basic attack prediction (both FP and F5 third-person). */
    public static void startLocalBasic(int entityId, double worldNow, float attackDelayTicks) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(entityId) instanceof LivingEntity actor)) return;
        Track t = TRACKS.computeIfAbsent(entityId, ignored -> new Track());
        if (t.entity != actor) resetTrack(t, actor);
        cancelInspectInternal(t, worldNow);
        double dur = Math.clamp(attackDelayTicks * 0.85, 7.5, 11.5);
        transitionTo(t, Action.BASIC_THRUST, worldNow, dur, 1.0f, 0f, actor.getYRot(), false, worldNow);
    }

    public static void startLocalInspect(int entityId, double worldNow) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(entityId) instanceof LivingEntity actor)) return;
        Track t = TRACKS.computeIfAbsent(entityId, ignored -> new Track());
        if (t.entity != actor) resetTrack(t, actor);
        t.inspectStart = worldNow;
        t.inspectCancelStart = Double.NEGATIVE_INFINITY;
    }

    public static void cancelLocalInspect(int entityId, double worldNow) {
        Track t = TRACKS.get(entityId);
        if (t != null) cancelInspectInternal(t, worldNow);
    }

    public static void abortLocal(int entityId, double worldNow) {
        Track t = TRACKS.get(entityId);
        if (t == null) return;
        cancelInspectInternal(t, worldNow);
        if (isActionActive(t, worldNow)) {
            t.previousAction = t.action;
            t.previousProgress = actionProgress(t, worldNow);
            t.blendStart = worldNow;
            t.action = Action.NONE;
            t.actionStart = Double.NEGATIVE_INFINITY;
        }
    }

    public static Snapshot sample(LivingEntity actor, float partial) {
        if (actor == null || actor.level() == null) {
            return new Snapshot(0.0, Action.NONE, -1.0, Action.NONE, 1.0, 1.0,
                    0.0, 0f, 0f, 0f, 0f, false, -1.0, 0.0, 1.0);
        }
        Track t = TRACKS.computeIfAbsent(actor.getId(), ignored -> new Track());
        if (t.entity != actor) resetTrack(t, actor);

        double worldNow = actor.level().getGameTime() + partial;
        double clock = actor.tickCount + partial;
        boolean local = actor == Minecraft.getInstance().player;

        // Frame-idempotent sprint weight advance.
        if (!Double.isFinite(t.lastSampleClock) || clock < t.lastSampleClock - 2.0) {
            t.sprintWeight = actor.isSprinting() ? 1.0 : 0.0;
            t.lastSampleClock = clock;
        } else if (clock > t.lastSampleClock + 1e-5) {
            double dt = Math.min(2.0, clock - t.lastSampleClock);
            double rate = actor.isSprinting() ? (1.0 / SPRINT_RAMP_IN) : (-1.0 / SPRINT_RAMP_OUT);
            t.sprintWeight = Math.clamp(t.sprintWeight + rate * dt, 0.0, 1.0);
            t.lastSampleClock = clock;
        }

        // Local placement aim state (E-A / R-A ground placement reticle).
        int placement = local ? ClientDataHolder.placementType() : 0;
        if (placement != 0 && !isActionActive(t, worldNow)) {
            Action aimAction = placement == 2 ? Action.RA_AIM : Action.EA_AIM;
            if (t.action != aimAction) {
                cancelInspectInternal(t, worldNow);
                transitionTo(t, aimAction, worldNow, 120.0, 1.0f, 0f, actor.getYRot(), false, worldNow);
            }
        } else if (placement == 0 && (t.action == Action.EA_AIM || t.action == Action.RA_AIM)) {
            t.previousAction = t.action;
            t.previousProgress = Math.min(1.0, actionProgress(t, worldNow));
            t.blendStart = worldNow;
            t.action = Action.NONE;
            t.actionStart = Double.NEGATIVE_INFINITY;
        }

        // Remote fallback: if a remote Keheng swings without a recent payload, drive basic lunge.
        boolean swinging = actor.isSwinging();
        if (!local && swinging && !t.lastSwinging && !isActionActive(t, worldNow)) {
            transitionTo(t, Action.BASIC_THRUST, worldNow, 9.0, 1.0f, 0f, actor.getYRot(), false, worldNow);
        }
        t.lastSwinging = swinging;

        // Expire finished action into blend-out tail.
        double curProg = actionProgress(t, worldNow);
        if (t.action != Action.NONE && curProg >= 1.0) {
            t.previousAction = t.action;
            t.previousProgress = 1.0;
            t.blendStart = worldNow;
            t.action = Action.NONE;
            t.actionStart = Double.NEGATIVE_INFINITY;
            curProg = -1.0;
        }

        if (actor.isSprinting()) {
            cancelInspectInternal(t, worldNow);
        }

        double inspectProg = -1.0;
        if (Double.isFinite(t.inspectStart)) {
            double p = (worldNow - t.inspectStart) / KehengView.INSPECT_DURATION;
            if (p >= 0.0 && p < 1.0) {
                inspectProg = p;
            } else if (p >= 1.0) {
                t.inspectStart = Double.NEGATIVE_INFINITY;
            }
        }

        double inspectCancelAlpha = 1.0;
        if (Double.isFinite(t.inspectCancelStart)) {
            double u = (worldNow - t.inspectCancelStart) / INSPECT_CANCEL_TICKS;
            if (u >= 1.0) {
                t.inspectCancelStart = Double.NEGATIVE_INFINITY;
            } else {
                inspectCancelAlpha = smooth(Math.max(0.0, u));
            }
        }

        double blendAlpha = 1.0;
        if (Double.isFinite(t.blendStart)) {
            double u = (worldNow - t.blendStart) / ACTION_BLEND_TICKS;
            if (u >= 1.0) {
                t.previousAction = Action.NONE;
                t.blendStart = Double.NEGATIVE_INFINITY;
            } else {
                blendAlpha = smooth(Math.max(0.0, u));
            }
        }

        boolean followField = Double.isFinite(t.followEndTick) && worldNow < t.followEndTick;
        if (local && ClientDataHolder.buffTicks("g1_keheng_echo") > 0) {
            followField = true;
        }

        float aimTurnRad = 0f;
        float stepRelYawRad = 0f;
        if (t.hasYaw && t.action != Action.NONE) {
            if (t.action == Action.RB_WINDUP || t.action == Action.RB_LINE) {
                aimTurnRad = (float) Math.toRadians(Math.clamp(Mth.wrapDegrees(t.actionYaw - actor.getYRot()), -75f, 75f));
            } else if (t.action == Action.W_STEP) {
                stepRelYawRad = (float) Math.toRadians(Mth.wrapDegrees(t.actionYaw - actor.yBodyRot));
            }
        }

        float walkPos = actor.walkAnimation.position(partial);
        float walkSpeed = actor.walkAnimation.speed(partial);
        return new Snapshot(clock, t.action, curProg, t.previousAction, t.previousProgress,
                blendAlpha, t.sprintWeight, walkPos, walkSpeed, aimTurnRad, stepRelYawRad,
                followField, inspectProg, t.inspectCancelFrom, inspectCancelAlpha);
    }

    /** Returns read-only garb modulation cues for {@code HeroGarbRenderer.renderKeheng}. */
    public static GarbDirective sampleGarb(LivingEntity actor, float partial) {
        if (actor == null || actor.level() == null) return GarbDirective.NEUTRAL;
        Snapshot s = sample(actor, partial);
        float pulse = 0f;
        float chargeLock = 0f;
        float dashBias = 0f;
        float ultWeight = 0f;
        float coatLift = (float) (0.16 * s.sprintWeight());
        if (s.active()) {
            double u = s.actionProgress();
            float env = (float) (smooth(u / 0.18) * (1.0 - smooth((u - 0.65) / 0.35)));
            switch (s.action()) {
                case BASIC_THRUST -> { pulse = 0.24f * env; coatLift += 0.10f * env; }
                case Q_WINDUP -> { chargeLock = 0.45f * (float) smooth(u); coatLift += 0.08f; }
                case Q_THRUST, Q_CALIBRATE -> { pulse = 0.52f * env; coatLift += 0.16f * env; }
                case W_STEP -> { dashBias = 0.85f * env; pulse = 0.42f * env; coatLift += 0.28f * env; }
                case EA_BOUNDARY -> { pulse = 0.60f * env; coatLift += 0.16f * env; }
                case EB_WINDUP, EB_CLOSE -> { pulse = 0.55f * env; coatLift += 0.14f * env; }
                case RA_DOME -> { ultWeight = 0.95f * env; pulse = 0.78f * env; coatLift += 0.24f * env; }
                case RB_WINDUP -> { chargeLock = (float) smooth(u / 0.30); ultWeight = 0.55f; coatLift += 0.14f; }
                case RB_LINE -> { ultWeight = 1.0f * env; dashBias = 0.55f * env; pulse = 0.90f * env; coatLift += 0.30f * env; }
                case ACCENT_ECHO, ACCENT_SHIELD -> pulse = 0.35f * env;
                default -> {}
            }
        }
        if (s.followField()) {
            pulse = Math.max(pulse, 0.38f);
            coatLift += 0.06f;
        }
        boolean insp = s.inspectProgress() >= 0.0;
        if (insp) {
            pulse = Math.max(pulse, 0.45f);
        }
        return new GarbDirective(pulse, chargeLock, dashBias, ultWeight, coatLift, insp);
    }

    public static double smooth(double v) {
        double t = Math.clamp(v, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static void resetTrack(Track t, LivingEntity actor) {
        t.entity = actor;
        t.action = Action.NONE;
        t.actionStart = Double.NEGATIVE_INFINITY;
        t.actionDuration = 1.0;
        t.actionRate = 1.0f;
        t.actionInitialProgress = 0f;
        t.actionYaw = 0f;
        t.hasYaw = false;
        t.hiddenUntil = Long.MIN_VALUE;
        t.basicPhase = 2;
        t.lastBasic = Long.MIN_VALUE;
        t.latestCueTick = Long.MIN_VALUE;
        t.previousAction = Action.NONE;
        t.previousProgress = 1.0;
        t.blendStart = Double.NEGATIVE_INFINITY;
        t.followEndTick = Double.NEGATIVE_INFINITY;
        t.sprintWeight = actor.isSprinting() ? 1.0 : 0.0;
        t.lastSampleClock = Double.NEGATIVE_INFINITY;
        t.inspectStart = Double.NEGATIVE_INFINITY;
        t.inspectCancelStart = Double.NEGATIVE_INFINITY;
        t.inspectCancelFrom = 0.0;
        t.lastSwinging = actor.isSwinging();
    }

    private static void transitionTo(Track t, Action next, double started, double duration,
                                     float rate, float initialProgress, float yaw, boolean hasYaw, double now) {
        if (isActionActive(t, now)) {
            t.previousAction = t.action;
            t.previousProgress = actionProgress(t, now);
            t.blendStart = now;
        } else {
            t.previousAction = Action.NONE;
            t.previousProgress = 1.0;
            t.blendStart = now;
        }
        t.action = next;
        t.actionStart = started;
        t.actionDuration = duration;
        t.actionRate = rate;
        t.actionInitialProgress = initialProgress;
        t.actionYaw = yaw;
        t.hasYaw = hasYaw;
    }

    private static void cancelInspectInternal(Track t, double now) {
        if (!Double.isFinite(t.inspectStart)) return;
        double p = (now - t.inspectStart) / KehengView.INSPECT_DURATION;
        t.inspectStart = Double.NEGATIVE_INFINITY;
        if (p > 0.01 && p < 0.99) {
            t.inspectCancelFrom = p;
            t.inspectCancelStart = now;
        }
    }

    private static boolean isActionActive(Track t, double now) {
        if (t.action == Action.NONE || !Double.isFinite(t.actionStart)) return false;
        double p = actionProgress(t, now);
        return p >= 0.0 && p < 1.0;
    }

    private static double actionProgress(Track t, double now) {
        if (t.action == Action.NONE || !Double.isFinite(t.actionStart)) return -1.0;
        double elapsed = Math.max(0.0, now - t.actionStart);
        return t.actionInitialProgress + (elapsed * t.actionRate) / Math.max(0.5, t.actionDuration);
    }

    private static boolean hasDirectionalYaw(Move move) {
        return move == Move.STEP || move == Move.LINE_READY || move == Move.LINE;
    }

    private static Action mapMove(Move move) {
        return switch (move) {
            case RAPIER -> Action.BASIC_THRUST;
            case NEEDLE_READY -> Action.Q_WINDUP;
            case NEEDLE -> Action.Q_THRUST;
            case CALIBRATE -> Action.Q_CALIBRATE;
            case STEP, PURSUE -> Action.W_STEP;
            case RELAX -> Action.W_RELAX;
            case FOLLOW, BOUNDARY, DENIAL -> Action.EA_BOUNDARY;
            case FOLLOW_READY -> Action.EB_WINDUP;
            case CLOSE_FIELD, DROP_FIELD -> Action.EB_CLOSE;
            case DOME -> Action.RA_DOME;
            case LINE_READY -> Action.RB_WINDUP;
            case LINE -> Action.RB_LINE;
            case ECHO, MARK_TICK -> Action.ACCENT_ECHO;
            case FIELD_SHIELD, BARRIER -> Action.ACCENT_SHIELD;
            default -> Action.NONE;
        };
    }
}
