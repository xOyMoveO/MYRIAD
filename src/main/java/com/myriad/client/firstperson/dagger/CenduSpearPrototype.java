package com.myriad.client.firstperson.dagger;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pure camera-space kinematics for Cendu's Tide Spear ({@code liangchao_spear}).
 * <p>
 * Camera coordinates: {@code +X} right, {@code +Y} up, {@code -Z} forward.
 * All poses are authored for a right main hand and mirrored across the sagittal
 * plane in {@link #item(double, boolean, double)}. Model origin {@code (8,8,8)}
 * maps to {@code (0,0,0)} under {@code ItemDisplayContext.NONE}.
 */
public final class CenduSpearPrototype {
    public enum Move {
        BASIC_0(false),
        BASIC_1(false),
        BASIC_2(false),
        BASIC_3(false),
        SHORT(false),
        CHARGE_Q(true),
        CHARGE_SWEEP(true),
        CHARGE_RUSH(true),
        SKILL_THRUST(false),
        BREAK_THRUST(false),
        STEP_RETREAT(false),
        STEP_SIDE(false),
        STEP_RUSH(false),
        BRACE(true),
        INTERCEPT(false),
        SWEEP(false),
        RELEASE_HOLD(false),
        INSPECT(false);

        final boolean hold;

        Move(boolean hold) {
            this.hold = hold;
        }

        public boolean isHold() {
            return hold;
        }
    }

    private record Pose(Vector3f grip, Quaternionf rotation) {
        Pose toward(Pose other, double amount) {
            float t = (float) Math.clamp(amount, 0, 1);
            var blend = new Quaternionf(rotation).slerp(other.rotation, t);
            // Explicitly interpolate the long spear shaft axis so low recoveries never
            // roll the tip across the crosshair.
            var axis = rotation.transformPositiveY(new Vector3f())
                    .lerp(other.rotation.transformPositiveY(new Vector3f()), t).normalize();
            var adjust = new Quaternionf().rotationTo(blend.transformPositiveY(new Vector3f()), axis);
            return new Pose(new Vector3f(grip).lerp(other.grip, t), adjust.mul(blend));
        }

        Pose copy() {
            return new Pose(new Vector3f(grip), new Quaternionf(rotation));
        }
    }

    private record ThrustDef(
            Pose ready,
            Pose apex,
            Pose follow,
            Pose recovery,
            double windupTicks,
            double strikeTicks,
            double followTicks,
            double recoverTicks,
            double split,
            double overshootAmp
    ) {}

    private record SweepDef(
            float slopeDeg,
            float tiltDeg,
            float fromDeg,
            float toDeg,
            Vector3f initial,
            Vector3f control,
            Vector3f finish,
            double windupTicks,
            double strikeTicks,
            double guardTicks,
            double recoverTicks
    ) {
        Pose at(double phase) {
            float t = (float) phase;
            double slope = Math.toRadians(slopeDeg);
            double tilt = Math.toRadians(tiltDeg);
            var across = v((float) Math.cos(slope), (float) Math.sin(slope), 0);
            var up = v(-across.y, across.x, 0).mul((float) Math.cos(tilt)).fma((float) Math.sin(tilt), FORWARD);
            float theta = (float) Math.toRadians(fromDeg + (toDeg - fromDeg) * t);
            var shaft = new Vector3f(up).mul((float) Math.cos(theta)).fma((float) Math.sin(theta), across);
            var tangent = new Vector3f(across).mul((float) Math.cos(theta)).fma(-(float) Math.sin(theta), up)
                    .mul(Math.signum(toDeg - fromDeg));
            float a = (1 - t) * (1 - t);
            float b = 2 * t * (1 - t);
            float c = t * t;
            var r0 = new Vector3f(initial).sub(SHOULDER);
            var r1 = new Vector3f(control).sub(SHOULDER);
            var r2 = new Vector3f(finish).sub(SHOULDER);
            float radius = a * r0.length() + b * r1.length() + c * r2.length();
            var grip = r0.normalize().mul(a).fma(b, r1.normalize()).fma(c, r2.normalize())
                    .normalize(radius).add(SHOULDER);
            return new Pose(grip, orientation(shaft, tangent));
        }
    }

    public static final float SCALE = 0.47f;
    public static final float POMMEL_Y = (-14.5f - 8f) / 16f;
    public static final float CROWN_Y = (18.2f - 8f) / 16f;
    public static final float TIP_Y = (31.625f - 8f) / 16f;
    public static final double INSPECT_DURATION = 66.0;

    private record InspectKey(double t, Pose pose) {}

    private static final Vector3f SHOULDER = v(0.72f, -0.88f, -0.24f);
    private static final Vector3f FORWARD = v(0f, 0f, -1f);

    // 3/4 resting silhouette: sea-glass inlay and bronze wave hooks legible in lower-right, crosshair open.
    static final Pose REST = guard(v(0.52f, -0.36f, -0.86f), v(-0.42f, 0.36f, -0.84f), v(0.88f, 0.16f, -0.44f));

    // Low-arc recovery waypoints matching Tianxing's below-crosshair path.
    private static final Pose LEFT_GUARD = guard(v(-0.54f, -0.52f, -1.05f), v(-0.78f, 0.18f, -0.60f), v(-0.22f, -0.95f, 0.22f));
    private static final Pose LOW_CENTRE = guard(v(-0.04f, -0.72f, -1.08f), v(0.18f, -0.10f, -0.98f), v(0.08f, -0.96f, 0.26f));
    private static final Pose LOW_RIGHT = guard(v(0.58f, -0.60f, -0.96f), v(0.44f, 0.14f, -0.89f), v(-0.08f, -0.78f, -0.62f));

    // 「量潮 · 观锋」: elevated lower-screen horizontal display clearing hotbar -> shaft-axis rotation reveal -> upright balance check -> low-right return.
    private static final InspectKey[] INSPECT_KEYS = {
            new InspectKey(0.16, guard(v(0.36f, -0.26f, -0.94f), v(-0.76f, 0.36f, -0.54f), v(0.36f, 0.90f, 0.24f))),
            new InspectKey(0.34, guard(v(0.29f, -0.24f, -0.98f), v(-0.82f, 0.28f, -0.50f), v(-0.26f, -0.88f, -0.38f))),
            new InspectKey(0.52, guard(v(0.33f, -0.23f, -0.96f), v(-0.72f, 0.44f, -0.53f), v(0.50f, 0.84f, 0.20f))),
            new InspectKey(0.70, guard(v(0.46f, -0.34f, -0.90f), v(-0.32f, 0.72f, -0.61f), v(0.84f, 0.42f, -0.34f))),
            new InspectKey(0.86, LOW_RIGHT)
    };

    private static final Pose HOLD_Q_POSE = guard(v(0.58f, -0.40f, -0.78f), v(-0.34f, 0.54f, -0.77f), v(0.88f, 0.16f, -0.45f));
    private static final Pose HOLD_SWEEP_POSE = guard(v(0.64f, -0.34f, -0.84f), v(0.42f, 0.34f, -0.84f), v(-0.42f, 0.84f, -0.34f));
    private static final Pose HOLD_RUSH_POSE = guard(v(0.48f, -0.37f, -0.90f), v(-0.28f, 0.18f, -0.94f), v(0.92f, 0.18f, -0.34f));
    private static final Pose BRACE_POSE = guard(v(0.40f, -0.34f, -0.90f), v(-0.82f, 0.24f, -0.52f), v(0.20f, 0.96f, 0.18f));

    private static final ThrustDef DEF_BASIC_0 = new ThrustDef(
            guard(v(0.55f, -0.35f, -0.78f), v(-0.36f, 0.38f, -0.85f), v(0.90f, 0.14f, -0.41f)),
            guard(v(0.29f, -0.24f, -1.12f), v(-0.25f, 0.23f, -0.94f), v(0.94f, 0.12f, -0.32f)),
            guard(v(0.44f, -0.42f, -0.94f), v(-0.26f, 0.20f, -0.94f), v(0.90f, 0.10f, -0.42f)),
            LOW_RIGHT,
            1.4, 2.2, 2.8, 7.5, 0.52, 0.035);

    private static final ThrustDef DEF_BASIC_1 = new ThrustDef(
            guard(v(0.57f, -0.44f, -0.82f), v(-0.32f, 0.26f, -0.91f), v(0.74f, 0.56f, -0.37f)),
            guard(v(0.25f, -0.22f, -1.14f), v(-0.22f, 0.27f, -0.94f), v(0.84f, 0.44f, -0.31f)),
            guard(v(0.42f, -0.45f, -0.94f), v(-0.24f, 0.22f, -0.94f), v(0.82f, 0.36f, -0.44f)),
            LOW_RIGHT,
            1.5, 2.3, 2.8, 7.5, 0.54, 0.036);

    private static final ThrustDef DEF_BASIC_2 = new ThrustDef(
            guard(v(.72f,-.31f,-.88f), v(-.65f,.18f,-.74f), v(.27f,.92f,-.3f)),
            guard(v(.36f,-.18f,-1.09f), v(-.51f,.17f,-.84f), v(.28f,.91f,-.23f)),
            guard(v(.29f,-.27f,-.99f), v(-.43f,.12f,-.89f), v(.58f,.72f,-.4f)),
            LOW_RIGHT, 1.6,2,2.4,7,.55,.034);
    private static final ThrustDef DEF_BASIC_3 = new ThrustDef(
            guard(v(.49f,-.55f,-.86f), v(-.35f,.48f,-.8f), v(.91f,.3f,-.24f)),
            guard(v(.18f,-.32f,-1.32f), v(-.21f,.38f,-.9f), v(.97f,.12f,-.21f)),
            guard(v(.32f,-.49f,-1.09f), v(-.22f,.29f,-.91f), v(.8f,.44f,-.32f)),
            LOW_RIGHT, 2.2,2.1,3.4,8,.6,.065);
    private static final ThrustDef DEF_SHORT = new ThrustDef(
            BRACE_POSE,
            guard(v(.27f,-.14f,-1.19f), v(-.95f,.19f,-.21f), v(.2f,.96f,.1f)),
            guard(v(.41f,-.34f,-.8f), v(-.9f,.26f,-.34f), v(.24f,.92f,-.2f)),
            LOW_RIGHT, 1.2,1.7,2,5,.48,.018);
    private static final ThrustDef[] CUTS = {DEF_BASIC_0, DEF_BASIC_1, DEF_BASIC_2, DEF_BASIC_3};
    private static final Move[] CHAIN = {Move.BASIC_0, Move.BASIC_1, Move.BASIC_2, Move.BASIC_3};

    private static final ThrustDef DEF_SKILL_THRUST = new ThrustDef(
            HOLD_Q_POSE,
            guard(v(0.24f, -0.22f, -1.22f), v(-0.21f, 0.21f, -0.95f), v(0.95f, 0.10f, -0.29f)),
            guard(v(0.40f, -0.42f, -0.98f), v(-0.24f, 0.20f, -0.95f), v(0.90f, 0.12f, -0.42f)),
            LOW_RIGHT,
            0.65, 2.1, 3.5, 7.0, 0.48, 0.045);

    private static final ThrustDef DEF_BREAK_THRUST = new ThrustDef(
            HOLD_RUSH_POSE,
            guard(v(0.20f, -0.20f, -1.28f), v(-0.18f, 0.18f, -0.97f), v(0.96f, 0.10f, -0.26f)),
            guard(v(0.38f, -0.44f, -1.00f), v(-0.23f, 0.18f, -0.96f), v(0.90f, 0.12f, -0.42f)),
            LOW_RIGHT,
            0.65, 2.4, 3.8, 7.5, 0.46, 0.052);

    private static final ThrustDef DEF_INTERCEPT = new ThrustDef(
            BRACE_POSE,
            guard(v(0.22f, -0.21f, -1.10f), v(-0.66f, 0.36f, -0.66f), v(0.16f, 0.96f, 0.22f)),
            guard(v(0.38f, -0.34f, -0.94f), v(-0.62f, 0.30f, -0.72f), v(0.44f, 0.80f, -0.40f)),
            LOW_RIGHT,
            0.5, 1.6, 3.0, 6.0, 0.50, 0.032);

    private static final Pose STEP_RETREAT_POSE = guard(v(0.56f, -0.44f, -0.78f), v(-0.34f, 0.50f, -0.80f), v(0.86f, 0.22f, -0.46f));
    private static final Pose STEP_SIDE_POSE = guard(v(0.59f, -0.36f, -0.86f), v(-0.54f, 0.30f, -0.79f), v(0.76f, 0.44f, -0.48f));
    private static final Pose STEP_RUSH_POSE = guard(v(0.43f, -0.39f, -0.96f), v(-0.26f, 0.16f, -0.95f), v(0.92f, 0.18f, -0.35f));

    private static final SweepDef DEF_SWEEP = new SweepDef(
            -6f, 64f, 64f, -62f,
            v(0.64f, -0.34f, -0.84f),
            v(0.08f, -0.48f, -1.24f),
            v(-0.50f, -0.48f, -1.06f),
            0.9, 4.2, 3.2, 9.5);

    private Move move;
    private int variant;
    private int basicCombo;
    private double start;
    private double windup;
    private double strike;
    private double follow;
    private double recover;
    private double chainEnd;
    private double releaseDuration = 4.5;
    private double equippedAt = Double.NEGATIVE_INFINITY;
    private float initialEquipDrop;

    private Pose entry = REST;
    private Vector3f entryVelocity = new Vector3f();
    private Vector3f spin = new Vector3f();

    public void reset() {
        move = null;
        variant = 0;
        basicCombo = 0;
        initialEquipDrop = 0;
        sprintBlend = 0f;
        sprintPhase = 0f;
        stance = entry = REST;
        entryVelocity.zero();
        spin.zero();
    }

    public Move move() {
        return move;
    }

    public int variant() {
        return variant;
    }

    /**
     * Inherits vanilla's equip-drop height once when switching to the spear so its
     * slower native recovery never fights subsequent authored strokes.
     */
    public void equip(double now, float vanillaDrop) {
        equippedAt = Double.isFinite(now) ? now : 0;
        initialEquipDrop = Float.isFinite(vanillaDrop) ? Math.clamp(vanillaDrop, 0f, 1f) : 0f;
    }

    public double contactOpen() {
        if (move == null) return Double.POSITIVE_INFINITY;
        return switch (move) {
            case BASIC_0, BASIC_1, BASIC_2, BASIC_3, SHORT -> start + windup + strike * 0.25;
            case SKILL_THRUST, BREAK_THRUST, INTERCEPT -> start + windup + strike * 0.20;
            case SWEEP -> start + windup + strike * 0.30;
            default -> Double.POSITIVE_INFINITY;
        };
    }

    public double contactClose() {
        if (move == null) return Double.NEGATIVE_INFINITY;
        return switch (move) {
            case BASIC_0, BASIC_1, BASIC_2, BASIC_3, SHORT -> start + windup + strike + 1.2;
            case SKILL_THRUST, BREAK_THRUST, INTERCEPT -> start + windup + strike + 1.5;
            case SWEEP -> start + windup + strike + 1.8;
            default -> Double.NEGATIVE_INFINITY;
        };
    }

    public double settledAt() {
        if (move == null) return Double.NEGATIVE_INFINITY;
        if (move.hold) return Double.POSITIVE_INFINITY;
        return start + windup + strike + follow + recover;
    }

    public boolean active(double now) {
        if (move == null || !Double.isFinite(now) || now < start) return false;
        return move.hold || now < settledAt();
    }

    public double holdAge(double now) {
        return active(now) && move.hold ? now - start : -1;
    }

    public boolean inspect(double now) {
        if (!Double.isFinite(now) || active(now)) return false;
        captureEntry(now);
        move = Move.INSPECT;
        variant = 0;
        start = now;
        windup = INSPECT_DURATION * INSPECT_KEYS[0].t;
        strike = INSPECT_DURATION * (INSPECT_KEYS[INSPECT_KEYS.length - 1].t - INSPECT_KEYS[0].t);
        follow = 0;
        recover = INSPECT_DURATION * (1.0 - INSPECT_KEYS[INSPECT_KEYS.length - 1].t);
        return true;
    }

    public boolean inspecting(double now) {
        return move == Move.INSPECT && active(now);
    }

    public double inspectProgress(double now) {
        if (!inspecting(now)) return 0.0;
        return Math.clamp((now - start) / INSPECT_DURATION, 0.0, 1.0);
    }

    public void cancelInspect(double now) {
        if (!inspecting(now)) return;
        captureEntry(now);
        move = Move.RELEASE_HOLD;
        variant = 0;
        start = now;
        windup = 0;
        strike = 0;
        follow = 0;
        recover = 4.0;
    }

    public void attack(double now, double cadence) {
        attack(now, cadence, now);
    }

    public void attack(double now, double cadence, double oldWeaponTime) {
        attack(now, cadence, oldWeaponTime, false);
    }

    public void attack(double now, double cadence, double oldWeaponTime, boolean close) {
        if (!Double.isFinite(now) || (move == CHAIN[basicCombo] || move == Move.SHORT) && now == start) return;
        boolean chained = move == CHAIN[basicCombo] && now >= start && now <= chainEnd;
        basicCombo = chained ? (basicCombo + 1) % CHAIN.length : 0;
        double interval = Double.isFinite(cadence) ? Math.clamp(cadence, 1, 72) : 20;
        double compression = Math.min(1, interval / 10.0);
        ThrustDef def = close ? DEF_SHORT : CUTS[basicCombo];
        captureEntry(oldWeaponTime);
        move = close ? Move.SHORT : CHAIN[basicCombo];
        variant = 0;
        start = now;
        windup = def.windupTicks * compression;
        strike = def.strikeTicks * compression;
        follow = def.followTicks;
        recover = def.recoverTicks;
        chainEnd = now + Math.max(22, interval + 10);
    }

    public void startMove(Move next, int moveVariant, double now, double oldWeaponTime) {
        if (next == null || !Double.isFinite(now)) return;
        if (next == Move.SHORT || java.util.Arrays.asList(CHAIN).contains(next)) {
            attack(now, 20, oldWeaponTime, next == Move.SHORT);
            return;
        }
        if (next == Move.RELEASE_HOLD) {
            releaseHold(now, oldWeaponTime);
            return;
        }
        if (move == next && variant == moveVariant && active(now) && next.hold) return;
        captureEntry(oldWeaponTime);
        move = next;
        variant = moveVariant;
        start = now;
        switch (next) {
            case CHARGE_Q, CHARGE_SWEEP, CHARGE_RUSH, BRACE -> {
                windup = 3.2;
                strike = 0;
                follow = 0;
                recover = 0;
            }
            case SKILL_THRUST -> {
                windup = DEF_SKILL_THRUST.windupTicks;
                strike = DEF_SKILL_THRUST.strikeTicks;
                follow = DEF_SKILL_THRUST.followTicks;
                recover = DEF_SKILL_THRUST.recoverTicks;
            }
            case BREAK_THRUST -> {
                windup = DEF_BREAK_THRUST.windupTicks;
                strike = DEF_BREAK_THRUST.strikeTicks;
                follow = DEF_BREAK_THRUST.followTicks;
                recover = DEF_BREAK_THRUST.recoverTicks;
            }
            case INTERCEPT -> {
                windup = DEF_INTERCEPT.windupTicks;
                strike = DEF_INTERCEPT.strikeTicks;
                follow = DEF_INTERCEPT.followTicks;
                recover = DEF_INTERCEPT.recoverTicks;
            }
            case STEP_RETREAT, STEP_SIDE, STEP_RUSH -> {
                windup = 1.4;
                strike = 3.2;
                follow = 0;
                recover = 5.0;
            }
            case SWEEP -> {
                windup = DEF_SWEEP.windupTicks;
                strike = DEF_SWEEP.strikeTicks;
                follow = DEF_SWEEP.guardTicks;
                recover = DEF_SWEEP.recoverTicks;
            }
            default -> {}
        }
    }

    public boolean extendStep(Move stepMove, int moveVariant, double now, double extraTicks) {
        if (stepMove == null || !Double.isFinite(now) || move != stepMove || variant != moveVariant || !active(now))
            return false;
        double age = now - start;
        if (age < windup + strike) {
            strike = Math.max(strike, age - windup + Math.max(0.8, extraTicks));
        }
        return true;
    }

    public void releaseHold(double now, double oldWeaponTime) {
        if (move == null || !move.hold || !Double.isFinite(now)) return;
        captureEntry(oldWeaponTime);
        move = Move.RELEASE_HOLD;
        variant = 0;
        start = now;
        windup = 0;
        strike = 0;
        follow = 0;
        recover = releaseDuration;
    }

    private void captureEntry(double sampleTime) {
        initialEquipDrop = 0;
        double delta = 0.04;
        var current = pose(sampleTime);
        Pose prior;
        if (move != null && Double.isFinite(start) && sampleTime >= start && sampleTime - delta < start) {
            double dt = start - (sampleTime - delta);
            var turn = new Quaternionf(entry.rotation);
            float w = spin.length();
            if (w > 1e-6f) {
                turn.rotateAxis((float) (-w * dt), spin.x / w, spin.y / w, spin.z / w);
            }
            prior = new Pose(new Vector3f(entry.grip).fma((float) -dt, entryVelocity), turn);
        } else {
            prior = pose(sampleTime - delta);
        }
        entry = current.copy();
        entryVelocity = new Vector3f(current.grip).sub(prior.grip).div((float) delta);
        var turn = prior.rotation.difference(current.rotation, new Quaternionf()).normalize();
        if (turn.w < 0) turn.set(-turn.x, -turn.y, -turn.z, -turn.w);
        spin = v(turn.x, turn.y, turn.z);
        float sine = spin.length();
        if (sine > 1e-6f) spin.mul((float) (2.0 * Math.atan2(sine, turn.w) / (sine * delta)));
    }

    private Pose hermiteInto(Pose target, double age, double duration) {
        if (duration <= 1e-6) return target.copy();
        double t = Math.clamp(age / duration, 0, 1);
        double carry = age * (1 - t) * (1 - t);
        var turn = new Quaternionf(entry.rotation);
        float w = spin.length();
        if (w > 1e-6f) {
            turn.rotateAxis((float) (w * carry), spin.x / w, spin.y / w, spin.z / w);
        }
        var carried = new Pose(new Vector3f(entry.grip).fma((float) carry, entryVelocity), turn);
        return carried.toward(target, ease(t));
    }

    private Pose sampleThrust(ThrustDef def, double age) {
        if (age < windup) return hermiteInto(def.ready, age, windup);
        double thrustAge = age - windup;
        if (thrustAge <= strike) {
            double u = strike <= 1e-6 ? 1 : thrustAge / strike;
            double phase = u < def.split
                    ? (u * u) / def.split
                    : 1.0 - ((1.0 - u) * (1.0 - u)) / (1.0 - def.split);
            return def.ready.toward(def.apex, phase);
        }
        double after = thrustAge - strike;
        if (after < follow) {
            double extra = def.overshootAmp * Math.exp(-0.62 * after) * Math.sin(1.15 * after);
            var shaft = def.apex.rotation.transformPositiveY(new Vector3f());
            var over = new Pose(new Vector3f(def.apex.grip).fma((float) extra, shaft), new Quaternionf(def.apex.rotation));
            return over.toward(def.follow, ease(after / follow));
        }
        double back = (after - follow) / Math.max(1e-6, recover);
        return quad(def.follow, def.recovery, stance, ease(back));
    }

    private Pose sampleStep(Pose holdPose, double age) {
        if (age < windup) return hermiteInto(holdPose, age, windup);
        double after = age - windup;
        if (after < strike) {
            double env = Math.min(1.0, Math.min(after / 0.8, (strike - after) / 0.8));
            float sway = (float) (Math.sin(after * 0.98) * env);
            var shift = new Pose(new Vector3f(holdPose.grip).add(0, -0.015f * sway, 0.012f * sway),
                    new Quaternionf(holdPose.rotation));
            return shift;
        }
        return quad(holdPose, LOW_RIGHT, stance, ease((after - strike) / Math.max(1e-6, recover)));
    }

    private Pose sampleSweep(double age) {
        if (age < windup) return hermiteInto(DEF_SWEEP.at(0), age, windup);
        double sweepAge = age - windup;
        if (sweepAge <= strike) {
            double u = strike <= 1e-6 ? 1 : sweepAge / strike;
            double split = 0.55;
            double phase = u < split ? (u * u) / split : 1.0 - ((1.0 - u) * (1.0 - u)) / (1.0 - split);
            return DEF_SWEEP.at(phase);
        }
        double release = sweepAge - strike;
        if (release < follow) {
            double overshoot = 0.045 * Math.exp(-0.56 * release) * Math.sin(1.10 * release);
            return DEF_SWEEP.at(1.0 + overshoot).toward(LEFT_GUARD, ease(release / follow));
        }
        double back = (release - follow) / Math.max(1e-6, recover);
        return cubic(LEFT_GUARD, LOW_CENTRE, LOW_RIGHT, stance, ease(back));
    }

    private Pose sampleHold(Pose target, double age, boolean allowTremor) {
        if (age < windup) return hermiteInto(target, age, windup);
        if (!allowTremor) return target.copy();
        double holdAge = age - windup;
        float tx = (float) (0.0020 * Math.sin(holdAge * 2.1));
        float ty = (float) (0.0022 * Math.cos(holdAge * 1.7));
        return new Pose(new Vector3f(target.grip).add(tx, ty, 0), new Quaternionf(target.rotation));
    }

    // Smooth low diagonal sprint carry: drops spear along lower-right flank angled forward-upward,
    // keeping crosshair and hotbar completely clear and enabling instant Hermite blend into any thrust/skill.
    private static final Pose SPRINT_CARRY = guard(
            v(0.55f, -0.45f, -0.84f), v(-0.62f, 0.28f, -0.73f), v(0.76f, 0.42f, -0.50f));

    private Pose stance = REST;
    private float sprintBlend;
    private float sprintPhase;
    private static final Pose POINT = guard(v(.45f,-.28f,-.95f),v(-.43f,.31f,-.86f),v(.88f,.23f,-.42f));
    private static final Pose WATCH = guard(v(.17f,-.24f,-.92f),v(-.96f,.18f,-.2f),v(.19f,.95f,-.1f));

    public void stance(float ready, float point, float close, float crest, float watch, float roll) {
        stance(ready, point, close, crest, watch, roll, 0f, 0f);
    }

    public void stance(float ready, float point, float close, float crest, float watch, float roll,
                       float sprintWeight, float walkPhase) {
        var raised = REST.toward(HOLD_Q_POSE, .54 * ready + .34 * crest);
        var normal = raised.toward(POINT, point).toward(BRACE_POSE, close * .82);
        var display = new Pose(WATCH.grip, new Quaternionf(WATCH.rotation).rotateY(roll));
        var base = normal.toward(display, watch);
        float sw = Float.isFinite(sprintWeight) ? Math.clamp(sprintWeight, 0f, 1f) : 0f;
        float ph = Float.isFinite(walkPhase) ? walkPhase : 0f;
        sprintBlend = sw;
        sprintPhase = ph;
        if (sw > 1e-4f) {
            float sway = (float) Math.sin(ph) * sw;
            float bob = (float) Math.abs(Math.cos(ph)) * sw;
            var runGrip = new Vector3f(SPRINT_CARRY.grip)
                    .add(0.022f * sway, -0.024f * bob, 0.016f * sway);
            var runRot = new Quaternionf(SPRINT_CARRY.rotation)
                    .rotateZ(-0.045f * sway)
                    .rotateX(0.025f * bob);
            var runPose = new Pose(runGrip, runRot);
            stance = base.toward(runPose, sw * (1f - watch * 0.85f));
        } else {
            stance = base;
        }
    }

    public float sprintWeight() {
        return sprintBlend;
    }

    private Pose sampleInspect(double age) {
        double u = Math.clamp(age / INSPECT_DURATION, 0.0, 1.0);
        if (u <= INSPECT_KEYS[0].t) {
            return hermiteInto(INSPECT_KEYS[0].pose, age, windup);
        }
        for (int i = 1; i < INSPECT_KEYS.length; i++) {
            if (u <= INSPECT_KEYS[i].t) {
                double frac = (u - INSPECT_KEYS[i - 1].t) / (INSPECT_KEYS[i].t - INSPECT_KEYS[i - 1].t);
                return INSPECT_KEYS[i - 1].pose.toward(INSPECT_KEYS[i].pose, ease(frac));
            }
        }
        double lastT = INSPECT_KEYS[INSPECT_KEYS.length - 1].t;
        double back = (u - lastT) / Math.max(1e-6, 1.0 - lastT);
        return INSPECT_KEYS[INSPECT_KEYS.length - 1].pose.toward(stance, ease(back));
    }

    private Pose pose(double now) {
        if (!active(now)) return stance;
        double age = now - start;
        return switch (move) {
            case BASIC_0 -> sampleThrust(DEF_BASIC_0, age);
            case BASIC_1 -> sampleThrust(DEF_BASIC_1, age);
            case BASIC_2 -> sampleThrust(DEF_BASIC_2, age);
            case BASIC_3 -> sampleThrust(DEF_BASIC_3, age);
            case SHORT -> sampleThrust(DEF_SHORT, age);
            case SKILL_THRUST -> sampleThrust(DEF_SKILL_THRUST, age);
            case BREAK_THRUST -> sampleThrust(DEF_BREAK_THRUST, age);
            case INTERCEPT -> sampleThrust(DEF_INTERCEPT, age);
            case STEP_RETREAT -> sampleStep(STEP_RETREAT_POSE, age);
            case STEP_SIDE -> sampleStep(STEP_SIDE_POSE, age);
            case STEP_RUSH -> sampleStep(STEP_RUSH_POSE, age);
            case CHARGE_Q -> sampleHold(HOLD_Q_POSE, age, true);
            case CHARGE_SWEEP -> sampleHold(HOLD_SWEEP_POSE, age, true);
            case CHARGE_RUSH -> sampleHold(HOLD_RUSH_POSE, age, true);
            case BRACE -> sampleHold(BRACE_POSE, age, false);
            case SWEEP -> sampleSweep(age);
            case RELEASE_HOLD -> hermiteInto(stance, age, recover);
            case INSPECT -> sampleInspect(age);
        };
    }

    double microWeight(double now) {
        if (!active(now)) return 1.0;
        if (move == Move.INSPECT) {
            double u = Math.clamp((now - start) / INSPECT_DURATION, 0.0, 1.0);
            if (u < 0.14) return 1.0 - 0.72 * ease(u / 0.14);
            if (u > 0.84) return 0.28 + 0.72 * ease((u - 0.84) / 0.16);
            return 0.28;
        }
        if (move.hold) {
            double age = now - start;
            return Math.max(0.19, 1.0 - 0.81 * ease(age / Math.max(1e-6, windup)));
        }
        if (move == Move.RELEASE_HOLD) {
            return ease((now - start) / Math.max(1e-6, recover));
        }
        double age = now - start;
        if (age < windup + strike) {
            return Math.max(0.19, 1.0 - 0.81 * ease(age / Math.max(1e-6, windup)));
        }
        double tailStart = windup + strike;
        double tailLen = Math.max(1.0, follow + recover);
        return 0.19 + 0.81 * ease((age - tailStart) / tailLen);
    }

    public Matrix4f item(double tick, boolean left) {
        return item(tick, left, 0);
    }

    public Matrix4f item(double tick, boolean left, double vibration) {
        Pose p = pose(tick);
        var grip = new Vector3f(p.grip);
        var q = new Quaternionf(p.rotation);
        if (vibration != 0 && Double.isFinite(vibration)) {
            q.rotateZ((float) vibration).rotateX((float) (0.35 * vibration));
        }
        if (left) {
            grip.x = -grip.x;
            // Preserve positive determinant and inward-facing tide_tab across the sagittal plane.
            q.set(q.x, -q.y, -q.z, q.w).rotateY((float) Math.PI);
        }
        double drop = Math.max(0, initialEquipDrop - 0.4 * Math.max(0, tick - equippedAt));
        grip.y -= (float) (0.36 * drop);
        return new Matrix4f().translation(grip).rotate(q).scale(SCALE);
    }

    public static Vector3f spearTip(Matrix4f item) {
        return item.transformPosition(new Vector3f(0, TIP_Y, 0));
    }

    public static Vector3f spearCrown(Matrix4f item) {
        return item.transformPosition(new Vector3f(0, CROWN_Y, 0));
    }

    public static Vector3f spearPommel(Matrix4f item) {
        return item.transformPosition(new Vector3f(0, POMMEL_Y, 0));
    }

    private static Pose quad(Pose a, Pose b, Pose c, double s) {
        return a.toward(b, s).toward(b.toward(c, s), s);
    }

    private static Pose cubic(Pose a, Pose b, Pose c, Pose d, double s) {
        var ab = a.toward(b, s);
        var bc = b.toward(c, s);
        var cd = c.toward(d, s);
        return ab.toward(bc, s).toward(bc.toward(cd, s), s);
    }

    private static double ease(double u) {
        double t = Math.clamp(u, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static Pose guard(Vector3f grip, Vector3f shaft, Vector3f edge) {
        return new Pose(grip, orientation(shaft, edge));
    }

    private static Quaternionf orientation(Vector3f shaft, Vector3f edge) {
        var y = new Vector3f(shaft).normalize();
        var x = new Vector3f(edge).fma(-edge.dot(y), y).normalize();
        var z = new Vector3f(x).cross(y);
        return new Matrix3f().setColumn(0, x).setColumn(1, y).setColumn(2, z)
                .getNormalizedRotation(new Quaternionf());
    }

    private static Vector3f v(float x, float y, float z) {
        return new Vector3f(x, y, z);
    }
}
