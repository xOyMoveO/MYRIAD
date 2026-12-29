package com.myriad.client.firstperson.blade;

import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Snapshot;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pure-math ADR 0009 armless 6-DOF first-person kinematics for Tianxing's Thunder Sword
 * ({@code leitingjian}, grip at model (8,8,8), shaft along +Y to tip +1.40625, blade width +/-X, thickness +/-Z).
 *
 * <p>Design invariants:
 * <ul>
 *   <li>All poses authored right-handed in camera space (+X right, +Y up, -Z forward).</li>
 *   <li>Every idle, sprint, skill, and inspect pose exposes the broad +/-X sword face at a
 *       readable 35°-65° obliquity — never collapsing into a 1-pixel vertical sliver.</li>
 *   <li>Low-arc recovery uses explicit shaft interpolation ({@code toward}) so roll never sweeps
 *       the blade across the crosshair or into the near plane.</li>
 *   <li>Left main-hand uses exact positive-determinant sagittal mirroring:
 *       {@code x -> -x}, {@code (x, y, z, w) -> (x, -y, -z, w)}.</li>
 * </ul>
 */
public final class ThunderBladeKinematics {
    public static final float SCALE = 0.88f;
    public static final float TIP_Y = 1.40625f;
    public static final float GUARD_Y = 0.16f;
    public static final float MAX_CAMERA_DEGREES = 0.70f;

    public record Pose(Vector3f grip, Quaternionf rotation) {
        public Pose toward(Pose other, double amount) {
            float t = (float) Math.clamp(amount, 0.0, 1.0);
            var blend = new Quaternionf(rotation).slerp(other.rotation, t);
            var y0 = rotation.transformPositiveY(new Vector3f());
            var y1 = other.rotation.transformPositiveY(new Vector3f());
            var axis = slerpDir(y0, y1, t);
            var adjust = new Quaternionf().rotationTo(blend.transformPositiveY(new Vector3f()), axis);
            return new Pose(new Vector3f(grip).lerp(other.grip, t), adjust.mul(blend).normalize());
        }
    }

    public record CameraFeedback(float pitchDeg, float yawDeg, float rollDeg) {
        public static final CameraFeedback ZERO = new CameraFeedback(0f, 0f, 0f);
    }

    private static final Vector3f SHOULDER = new Vector3f(0.66f, -0.86f, -0.22f);
    private static final Vector3f FORWARD = new Vector3f(0f, 0f, -1f);

    private static Vector3f v(float x, float y, float z) {
        return new Vector3f(x, y, z);
    }

    private static Quaternionf orientation(Vector3f shaft, Vector3f edge) {
        var y = new Vector3f(shaft).normalize();
        var x = new Vector3f(edge).fma(-edge.dot(y), y);
        if (x.lengthSquared() < 1e-6f) {
            x = Math.abs(y.y) < 0.9f ? new Vector3f(0f, 1f, 0f).cross(y) : new Vector3f(1f, 0f, 0f).cross(y);
        }
        x.normalize();
        var z = new Vector3f(x).cross(y).normalize();
        return new Matrix3f().setColumn(0, x).setColumn(1, y).setColumn(2, z)
                .getNormalizedRotation(new Quaternionf()).normalize();
    }

    private static Pose pose(Vector3f grip, Vector3f shaft, Vector3f edge) {
        return new Pose(grip, orientation(shaft, edge));
    }

    // =========================================================================
    // CORE STANCES (IDLE & SPRINT)
    // =========================================================================
    // Poised thunder-judge stance: broad engraved blade angled cleanly into the scene (~28° depth,
    // edge turned ~42° toward camera so the golden crossguard & blue fuller read crisply).
    public static final Pose REST = pose(
            v(0.64f, -0.50f, -1.04f),
            v(0.08f, 0.875f, -0.478f),
            v(-0.56f, 0.10f, -0.82f));

    // Fleet thunder-knight sprint: hilt tucked lower-inward and swept strongly forward-left
    // cutting into the wind so sprint clearly contrasts with upright REST while staying above HUD.
    public static final Pose SPRINT = pose(
            v(0.50f, -0.44f, -0.90f),
            v(-0.62f, 0.36f, -0.70f),
            v(-0.42f, -0.82f, -0.39f));

    // Low recovery & side guards
    private static final Pose LEFT_GUARD = pose(
            v(-0.56f, -0.56f, -1.36f),
            v(-0.74f, 0.14f, -0.66f),
            v(-0.34f, -0.92f, 0.18f));
    private static final Pose RIGHT_GUARD = pose(
            v(0.54f, -0.50f, -1.28f),
            v(0.76f, -0.14f, -0.63f),
            v(0.24f, -0.95f, 0.20f));
    private static final Pose LOW_LEFT = pose(
            v(-0.46f, -0.58f, -1.36f),
            v(-0.68f, -0.06f, -0.73f),
            v(-0.28f, -0.88f, 0.38f));
    private static final Pose LOW_CENTER = pose(
            v(-0.02f, -0.74f, -1.32f),
            v(0.22f, -0.04f, -0.97f),
            v(0.10f, -0.96f, 0.26f));
    private static final Pose LOW_RIGHT = pose(
            v(0.66f, -0.62f, -1.20f),
            v(0.46f, 0.22f, -0.86f),
            v(-0.26f, -0.74f, -0.62f));

    // =========================================================================
    // 3-HIT BASIC COMBO CUTS (curved shoulder orbit + cutting-edge alignment)
    // =========================================================================
    private record Cut(
            float slopeDegrees, float depthDegrees, float fromDegrees, float toDegrees,
            Vector3f initial, Vector3f control, Vector3f finish) {
        Pose sample(double fraction) {
            float t = (float) Math.clamp(fraction, -0.10, 1.10);
            double slope = Math.toRadians(slopeDegrees);
            double depth = Math.toRadians(depthDegrees);
            var across = v((float) Math.cos(slope), (float) Math.sin(slope), 0f);
            var up = v(-across.y, across.x, 0f).mul((float) Math.cos(depth))
                    .fma((float) Math.sin(depth), FORWARD);
            float theta = (float) Math.toRadians(fromDegrees + (toDegrees - fromDegrees) * t);
            var shaft = new Vector3f(up).mul((float) Math.cos(theta)).fma((float) Math.sin(theta), across);
            var tangent = new Vector3f(across).mul((float) Math.cos(theta))
                    .fma(-(float) Math.sin(theta), up)
                    .mul(Math.signum(toDegrees - fromDegrees));
            float a = (1f - t) * (1f - t);
            float b = 2f * t * (1f - t);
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

    private static final Cut CUT_1 = new Cut(
            30f, 62f, 62f, -64f,
            v(0.54f, -0.36f, -1.24f), v(0.12f, -0.30f, -1.60f), v(-0.48f, -0.56f, -1.44f));
    private static final Cut CUT_2 = new Cut(
            -32f, 52f, -64f, 64f,
            v(-0.70f, -0.64f, -1.42f), v(0.04f, -0.32f, -1.60f), v(0.46f, -0.46f, -1.34f));
    private static final Cut CUT_3 = new Cut(
            12f, 44f, 62f, -58f,
            v(0.58f, -0.38f, -1.28f), v(0.06f, -0.96f, -1.74f), v(-0.36f, -0.60f, -1.32f));

    // E-B Thunder Slash: elevated diagonal storm cleave
    private static final Cut CUT_EB_SLASH = new Cut(
            36f, 56f, -68f, 68f,
            v(-0.56f, -0.18f, -1.34f), v(0.06f, -0.34f, -1.68f), v(0.54f, -0.58f, -1.38f));

    // R-B Thunder Judgment: sweeping 120° full-horizon execution cleave across viewport
    private static final Cut CUT_RB_JUDGMENT = new Cut(
            8f, 48f, -72f, 70f,
            v(-0.62f, -0.34f, -1.36f), v(0.04f, -0.44f, -1.74f), v(0.56f, -0.48f, -1.32f));

    // =========================================================================
    // SKILL KEYFRAMES (broad blade face readable in every single skill)
    // =========================================================================
    // Q: Thunder Blink (闪雷) — elevated dynamic angled plunge keeping hilt & guard cleanly above HUD
    private static final Pose Q_RAISE = pose(
            v(0.42f, -0.10f, -1.12f),
            v(-0.36f, 0.72f, -0.59f),
            v(-0.74f, -0.48f, -0.47f));
    private static final Pose Q_PLUNGE = pose(
            v(0.26f, -0.26f, -1.18f),
            v(-0.32f, -0.74f, -0.59f),
            v(-0.80f, 0.36f, -0.48f));
    private static final Pose Q_PULL = pose(
            v(0.46f, -0.42f, -1.10f),
            v(-0.14f, 0.56f, -0.82f),
            v(-0.78f, 0.22f, -0.58f));

    // W: Thunder Arc (雷电劫) — broad-face conductive ready coil -> crisp forward-inward thrust release
    private static final Pose W_CHARGE_START = pose(
            v(0.54f, -0.42f, -1.04f),
            v(-0.34f, 0.58f, -0.74f),
            v(-0.64f, -0.54f, -0.54f));
    private static final Pose W_CHARGE_PEAK = pose(
            v(0.46f, -0.36f, -0.94f),
            v(-0.44f, 0.46f, -0.77f),
            v(-0.62f, -0.60f, -0.50f));
    private static final Pose W_THRUST = pose(
            v(0.30f, -0.36f, -1.42f),
            v(-0.26f, 0.22f, -0.94f),
            v(-0.68f, -0.58f, -0.44f));
    private static final Pose W_RECOIL = pose(
            v(0.52f, -0.44f, -1.14f),
            v(0.10f, 0.72f, -0.68f),
            v(-0.72f, -0.18f, -0.67f));

    // E-A: Thunder Guard (天雷护体) — sweeping chest-diagonal shield invocation showing ornate crossguard
    private static final Pose EA_DRAW = pose(
            v(0.32f, -0.46f, -1.10f),
            v(-0.56f, 0.68f, -0.47f),
            v(-0.52f, -0.58f, -0.63f));
    private static final Pose EA_SURGE = pose(
            v(0.24f, -0.38f, -1.18f),
            v(-0.48f, 0.78f, -0.40f),
            v(-0.42f, -0.46f, -0.78f));
    private static final Pose EA_SETTLE = pose(
            v(0.48f, -0.48f, -1.10f),
            v(-0.08f, 0.84f, -0.54f),
            v(-0.58f, 0.14f, -0.80f));

    // E-B: Thunder Slash (斩雷) — high upper-left over-shoulder storm charge -> diagonal cleave
    private static final Pose EB_CHARGE_START = pose(
            v(-0.36f, -0.24f, -1.24f),
            v(-0.56f, 0.64f, -0.52f),
            v(0.54f, 0.66f, -0.52f));
    private static final Pose EB_CHARGE_PEAK = pose(
            v(-0.50f, -0.14f, -1.30f),
            v(-0.68f, 0.56f, -0.48f),
            v(0.48f, 0.74f, -0.46f));

    // R-A: Nine Thunder (九天神雷) — angled sky-beckon aim -> decisive downward decree
    private static final Pose RA_AIM_POSE = pose(
            v(0.56f, -0.44f, -1.08f),
            v(-0.30f, 0.76f, -0.58f),
            v(-0.74f, 0.08f, -0.66f));
    private static final Pose RA_SKY_LIFT = pose(
            v(0.48f, -0.24f, -1.16f),
            v(-0.20f, 0.90f, -0.38f),
            v(-0.68f, 0.12f, -0.72f));
    private static final Pose RA_DECREE = pose(
            v(0.44f, -0.52f, -1.32f),
            v(-0.28f, 0.34f, -0.90f),
            v(-0.78f, 0.22f, -0.58f));

    // R-B: Thunder Judgment (雷霆裁决) — dramatic cross-body horizontal draw charge -> massive 120° cleave
    private static final Pose RB_CHARGE_START = pose(
            v(-0.44f, -0.42f, -1.22f),
            v(-0.74f, 0.42f, -0.52f),
            v(0.28f, 0.84f, -0.46f));
    private static final Pose RB_CHARGE_PEAK = pose(
            v(-0.62f, -0.34f, -1.34f),
            v(-0.84f, 0.24f, -0.48f),
            v(0.18f, 0.90f, -0.40f));

    // =========================================================================
    // MECHANISM-LINKED INSPECT: 「引律 · 试雷缠锋」 (68t)
    // =========================================================================
    private record Key(double t, Pose pose) {}

    private static final Key[] INSPECT_KEYS = {
            new Key(0.00, REST),
            // 1. Lift & present broad crossguard and engraved fuller close to camera
            new Key(0.14, pose(v(0.36f, -0.38f, -0.90f), v(-0.46f, 0.66f, -0.59f), v(-0.56f, -0.58f, -0.59f))),
            // 2. Sweep across lower-right foreground exposing full broad blue-gold fuller & twin quillons
            new Key(0.30, pose(v(0.20f, -0.32f, -0.88f), v(0.56f, 0.64f, -0.52f), v(0.46f, -0.62f, -0.64f))),
            // 3. Hold broad face while lightning spiral climbs and mechanism wedge crystals orbit
            new Key(0.50, pose(v(0.18f, -0.30f, -0.90f), v(0.48f, 0.72f, -0.50f), v(0.56f, -0.54f, -0.62f))),
            // 4. Turn opposite broad face gently into view before discharge
            new Key(0.64, pose(v(0.32f, -0.34f, -0.94f), v(0.24f, 0.84f, -0.49f), v(-0.66f, -0.26f, -0.70f))),
            // 5. Crisp upward thunder discharge flick (corona pop at tip)
            new Key(0.76, pose(v(0.54f, -0.28f, -1.12f), v(-0.08f, 0.94f, -0.33f), v(-0.78f, 0.10f, -0.62f))),
            // 6. Disciplined judge's stop
            new Key(0.88, pose(v(0.60f, -0.46f, -1.08f), v(0.06f, 0.88f, -0.47f), v(-0.52f, 0.12f, -0.84f))),
            new Key(1.00, REST)
    };

    private ThunderBladeKinematics() {}

    /** Sample camera-space 4x4 sword transform for the given snapshot, hand, and one-shot draw lift. */
    public static Matrix4f sampleMatrix(Snapshot snap, boolean left, float drawLiftFraction, boolean reduced) {
        Pose pose = samplePose(snap, reduced);
        var p = new Vector3f(pose.grip);
        var q = new Quaternionf(pose.rotation);

        // Micro hit-stop vibration strictly during confirmed basic contact
        if (!reduced && snap.hitStopWeight() > 0.01) {
            float vib = (float) (snap.hitStopWeight() * 0.011 * Math.sin(snap.unscaledTicks() * 19.0));
            p.x += vib;
            p.y += vib * 0.6f;
        }

        // Exact positive-determinant sagittal L/R mirroring
        if (left) {
            p.x = -p.x;
            q.set(q.x, -q.y, -q.z, q.w);
        }

        // One-shot genuine equip/slot-switch draw lift (0 during actions/inspect)
        float drop = Math.clamp(drawLiftFraction, 0f, 1f);
        if (drop > 1e-4f && !snap.active() && !snap.inspecting()) {
            p.y -= 0.42f * drop;
            p.z += 0.08f * drop;
        }

        return new Matrix4f().translation(p).rotate(q).scale(SCALE);
    }

    /** Sample right-handed camera-space Pose before sagittal mirroring. */
    public static Pose samplePose(Snapshot snap, boolean reduced) {
        Pose base = sampleBase(snap, reduced);
        if (snap.active()) {
            Pose active = sampleAction(base, snap.action(), snap.actionProgress(), snap.clockTicks(), reduced);
            if (snap.blendAlpha() < 0.999) {
                Pose from = snap.previousAction() != Action.NONE
                        ? sampleAction(base, snap.previousAction(), snap.previousProgress(), snap.clockTicks(), reduced)
                        : base;
                return from.toward(active, snap.blendAlpha());
            }
            return active;
        }
        if (snap.inspectProgress() >= 0.0) {
            return sampleInspect(snap.inspectProgress(), snap.clockTicks(), reduced);
        }
        if (snap.inspectCancelAlpha() < 0.999) {
            Pose from = sampleInspect(snap.inspectCancelFromProgress(), snap.clockTicks(), reduced);
            return from.toward(base, snap.inspectCancelAlpha());
        }
        if (snap.previousAction() != Action.NONE && snap.blendAlpha() < 0.999) {
            Pose from = sampleAction(base, snap.previousAction(), snap.previousProgress(), snap.clockTicks(), reduced);
            return from.toward(base, snap.blendAlpha());
        }
        return base;
    }

    private static Pose sampleBase(Snapshot snap, boolean reduced) {
        double s = smooth(snap.sprintWeight());
        if (s < 1e-4) return REST;
        Pose blended = REST.toward(SPRINT, s);
        if (reduced) return blended;
        // Subtle rhythmic sprint carry sway
        float step = snap.walkPos() * 0.72f;
        float w = (float) (s * Math.min(1.0, snap.walkSpeed()));
        var p = new Vector3f(blended.grip);
        p.x += 0.022f * w * (float) Math.sin(step);
        p.y += 0.018f * w * (float) Math.abs(Math.cos(step));
        var q = new Quaternionf(blended.rotation)
                .rotateZ(0.045f * w * (float) Math.sin(step));
        return new Pose(p, q.normalize());
    }

    private static Pose sampleAction(Pose base, Action action, double p, double clock, boolean reduced) {
        double u = Math.clamp(p, 0.0, 1.0);
        return switch (action) {
            case BASIC_1 -> sampleBasicCut(base, CUT_1, LEFT_GUARD, false, u);
            case BASIC_2 -> sampleBasicCut(base, CUT_2, RIGHT_GUARD, true, u);
            case BASIC_3 -> sampleBasicCut(base, CUT_3, LOW_LEFT, false, u);
            case Q_BLINK -> sampleQBlink(base, u);
            case W_READY -> sampleCharge(W_CHARGE_START, W_CHARGE_PEAK, u, clock, 0.012f, reduced);
            case W_FIRE -> sampleWFire(base, u);
            case EA_GUARD -> sampleEAGuard(base, u, clock, reduced);
            case EB_READY -> sampleCharge(EB_CHARGE_START, EB_CHARGE_PEAK, u, clock, 0.015f, reduced);
            case EB_FIRE -> sampleCutSkill(EB_CHARGE_PEAK, CUT_EB_SLASH, RIGHT_GUARD, base, u);
            case RA_AIM -> base.toward(RA_AIM_POSE, smooth(u));
            case RA_FIRE -> sampleRAFire(base, u);
            case RB_READY -> sampleCharge(RB_CHARGE_START, RB_CHARGE_PEAK, u, clock, 0.018f, reduced);
            case RB_FIRE -> sampleJudgmentCleave(base, u);
            case NONE -> base;
        };
    }

    private static Pose sampleBasicCut(Pose base, Cut cut, Pose sideGuard, boolean shortReturn, double u) {
        if (u < 0.14) {
            return base.toward(cut.sample(0.0), smooth(u / 0.14));
        }
        if (u < 0.46) {
            double f = (u - 0.14) / 0.32;
            double split = 0.56;
            double phase = f < split ? (f * f) / split : 1.0 - ((1.0 - f) * (1.0 - f)) / (1.0 - split);
            return cut.sample(phase);
        }
        if (u < 0.64) {
            double r = (u - 0.46) / 0.18;
            double overshoot = 0.032 * Math.exp(-3.4 * r) * Math.sin(Math.PI * 1.4 * r);
            return cut.sample(1.0 + overshoot).toward(sideGuard, smooth(r));
        }
        double s = smooth((u - 0.64) / 0.36);
        if (shortReturn) {
            return quad(RIGHT_GUARD, LOW_RIGHT, base, s);
        }
        return cubic(sideGuard, LOW_CENTER, LOW_RIGHT, base, s);
    }

    private static Pose sampleQBlink(Pose base, double u) {
        if (u < 0.18) return base.toward(Q_RAISE, smooth(u / 0.18));
        if (u < 0.44) return Q_RAISE.toward(Q_PLUNGE, easeOutQuad((u - 0.18) / 0.26));
        if (u < 0.66) return Q_PLUNGE.toward(Q_PULL, smooth((u - 0.44) / 0.22));
        return Q_PULL.toward(base, smooth((u - 0.66) / 0.34));
    }

    private static Pose sampleCharge(Pose start, Pose peak, double u, double clock, float tremorAmp, boolean reduced) {
        Pose pose = start.toward(peak, smooth(Math.min(1.0, u / 0.65)));
        if (reduced) return pose;
        float surge = (float) Math.clamp(u, 0.2, 1.0);
        var p = new Vector3f(pose.grip);
        p.x += tremorAmp * surge * (float) Math.sin(clock * 2.6);
        p.y += tremorAmp * 0.7f * surge * (float) Math.cos(clock * 3.1);
        return new Pose(p, pose.rotation);
    }

    private static Pose sampleWFire(Pose base, double u) {
        if (u < 0.24) return W_CHARGE_PEAK.toward(W_THRUST, easeOutQuad(u / 0.24));
        if (u < 0.56) return W_THRUST.toward(W_RECOIL, smooth((u - 0.24) / 0.32));
        return W_RECOIL.toward(base, smooth((u - 0.56) / 0.44));
    }

    private static Pose sampleEAGuard(Pose base, double u, double clock, boolean reduced) {
        if (u < 0.24) return base.toward(EA_DRAW, smooth(u / 0.24));
        if (u < 0.62) {
            Pose p = EA_DRAW.toward(EA_SURGE, smooth((u - 0.24) / 0.38));
            if (!reduced) {
                var pos = new Vector3f(p.grip);
                pos.y += 0.012f * (float) Math.sin(clock * 2.4);
                return new Pose(pos, p.rotation);
            }
            return p;
        }
        if (u < 0.80) return EA_SURGE.toward(EA_SETTLE, smooth((u - 0.62) / 0.18));
        return EA_SETTLE.toward(base, smooth((u - 0.80) / 0.20));
    }

    private static Pose sampleCutSkill(Pose windup, Cut cut, Pose guard, Pose base, double u) {
        if (u < 0.14) return windup.toward(cut.sample(0.0), smooth(u / 0.14));
        if (u < 0.48) {
            double f = (u - 0.14) / 0.34;
            double phase = f < 0.55 ? (f * f) / 0.55 : 1.0 - ((1.0 - f) * (1.0 - f)) / 0.45;
            return cut.sample(phase);
        }
        if (u < 0.68) return cut.sample(1.0).toward(guard, smooth((u - 0.48) / 0.20));
        return quad(guard, LOW_RIGHT, base, smooth((u - 0.68) / 0.32));
    }

    private static Pose sampleRAFire(Pose base, double u) {
        if (u < 0.26) return RA_AIM_POSE.toward(RA_SKY_LIFT, smooth(u / 0.26));
        if (u < 0.54) return RA_SKY_LIFT.toward(RA_DECREE, easeOutQuad((u - 0.26) / 0.28));
        if (u < 0.72) return RA_DECREE;
        return RA_DECREE.toward(base, smooth((u - 0.72) / 0.28));
    }

    private static Pose sampleJudgmentCleave(Pose base, double u) {
        if (u < 0.12) return RB_CHARGE_PEAK.toward(CUT_RB_JUDGMENT.sample(0.0), smooth(u / 0.12));
        if (u < 0.48) {
            double f = (u - 0.12) / 0.36;
            double phase = f < 0.52 ? (f * f) / 0.52 : 1.0 - ((1.0 - f) * (1.0 - f)) / 0.48;
            return CUT_RB_JUDGMENT.sample(phase);
        }
        if (u < 0.70) {
            double r = (u - 0.48) / 0.22;
            double over = 0.04 * Math.exp(-3.0 * r) * Math.sin(Math.PI * 1.3 * r);
            return CUT_RB_JUDGMENT.sample(1.0 + over).toward(RIGHT_GUARD, smooth(r));
        }
        return quad(RIGHT_GUARD, LOW_RIGHT, base, smooth((u - 0.70) / 0.30));
    }

    private static Pose sampleInspect(double u, double clock, boolean reduced) {
        double t = Math.clamp(u, 0.0, 1.0);
        Pose out = REST;
        for (int i = 1; i < INSPECT_KEYS.length; i++) {
            if (t <= INSPECT_KEYS[i].t) {
                double frac = (t - INSPECT_KEYS[i - 1].t) / (INSPECT_KEYS[i].t - INSPECT_KEYS[i - 1].t);
                out = INSPECT_KEYS[i - 1].pose.toward(INSPECT_KEYS[i].pose, smooth(frac));
                break;
            }
        }
        if (!reduced && t > 0.24 && t < 0.66) {
            float hum = (float) Math.sin((t - 0.24) / 0.42 * Math.PI);
            var p = new Vector3f(out.grip);
            p.y += 0.008f * hum * (float) Math.sin(clock * 0.9);
            return new Pose(p, out.rotation);
        }
        return out;
    }

    /** Micro-motion attenuation weight (0.19 during active swings, smooth ramp during inspect). */
    public static double microWeight(Snapshot snap) {
        if (snap.active()) {
            if (snap.isCharge()) return 0.24;
            double u = snap.actionProgress();
            if (u < 0.65) return 0.19;
            return 0.19 + 0.81 * smooth((u - 0.65) / 0.35);
        }
        if (snap.inspectProgress() >= 0.0) {
            double u = snap.inspectProgress();
            double enter = smooth(u / 0.10);
            double exit = smooth((u - 0.88) / 0.12);
            return 1.0 - 0.78 * enter * (1.0 - exit);
        }
        if (snap.inspectCancelAlpha() < 1.0) {
            return 0.22 + 0.78 * snap.inspectCancelAlpha();
        }
        return 1.0;
    }

    /** Real-time decaying world camera feedback, strictly capped <= 0.70°. */
    public static CameraFeedback cameraFeedback(Snapshot snap, boolean left, float strengthScale, boolean reduced) {
        if (reduced || strengthScale <= 0f || snap.impactImpulse() <= 1e-4) {
            return CameraFeedback.ZERO;
        }
        float scale = Math.clamp(strengthScale, 0f, 1f);
        float side = left ? -1f : 1f;
        float imp = (float) snap.impactImpulse() * scale;
        float pitch = 0f;
        float yaw = 0f;
        float roll = 0f;
        switch (snap.action()) {
            case BASIC_1 -> { pitch = -0.28f * imp; yaw = -0.24f * side * imp; roll = 0.36f * side * imp; }
            case BASIC_2 -> { pitch = -0.26f * imp; yaw = 0.24f * side * imp; roll = -0.36f * side * imp; }
            case BASIC_3 -> { pitch = -0.34f * imp; yaw = -0.32f * side * imp; roll = 0.48f * side * imp; }
            case Q_BLINK -> { pitch = 0.44f * imp; yaw = 0.08f * side * imp; roll = 0.34f * side * imp; }
            case W_FIRE -> { pitch = -0.30f * imp; yaw = 0.16f * side * imp; roll = -0.22f * side * imp; }
            case EA_GUARD -> { pitch = -0.24f * imp; yaw = 0f; roll = 0.30f * side * imp; }
            case EB_FIRE -> { pitch = -0.46f * imp; yaw = 0.38f * side * imp; roll = -0.58f * side * imp; }
            case RA_FIRE -> { pitch = 0.42f * imp; yaw = 0f; roll = 0.26f * side * imp; }
            case RB_FIRE -> { pitch = -0.42f * imp; yaw = 0.48f * side * imp; roll = -0.68f * side * imp; }
            default -> { pitch = -0.24f * imp; roll = 0.26f * side * imp; }
        }
        return new CameraFeedback(
                Math.clamp(pitch, -MAX_CAMERA_DEGREES, MAX_CAMERA_DEGREES),
                Math.clamp(yaw, -MAX_CAMERA_DEGREES, MAX_CAMERA_DEGREES),
                Math.clamp(roll, -MAX_CAMERA_DEGREES, MAX_CAMERA_DEGREES));
    }

    /** True if the active action should emit a swept blade-edge lightning trail. */
    public static boolean trailWindow(Action action, double p) {
        return switch (action) {
            case BASIC_1, BASIC_2, BASIC_3 -> p >= 0.14 && p <= 0.56;
            case EB_FIRE -> p >= 0.14 && p <= 0.58;
            case RB_FIRE -> p >= 0.12 && p <= 0.60;
            case Q_BLINK -> p >= 0.16 && p <= 0.50;
            default -> false;
        };
    }

    public static Vector3f bladeTip(Matrix4f sword) {
        return sword.transformPosition(new Vector3f(0f, TIP_Y, 0f));
    }

    public static Vector3f bladeGuard(Matrix4f sword) {
        return sword.transformPosition(new Vector3f(0f, GUARD_Y, 0f));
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

    private static Vector3f slerpDir(Vector3f a, Vector3f b, float t) {
        var u = new Vector3f(a).normalize();
        var v = new Vector3f(b).normalize();
        float dot = Math.clamp(u.dot(v), -1f, 1f);
        if (dot > 0.9995f) return u.lerp(v, t).normalize();
        if (dot < -0.9995f) {
            var ortho = Math.abs(u.y) < 0.9f ? new Vector3f(0f, 1f, 0f).cross(u) : new Vector3f(1f, 0f, 0f).cross(u);
            ortho.normalize();
            float ang = (float) Math.PI * t;
            return u.mul((float) Math.cos(ang)).fma((float) Math.sin(ang), ortho).normalize();
        }
        float theta = (float) Math.acos(dot);
        float sinT = (float) Math.sin(theta);
        float w0 = (float) Math.sin((1f - t) * theta) / sinT;
        float w1 = (float) Math.sin(t * theta) / sinT;
        return u.mul(w0).fma(w1, v).normalize();
    }

    public static double smooth(double t) {
        double u = Math.clamp(t, 0.0, 1.0);
        return u * u * (3.0 - 2.0 * u);
    }

    private static double easeOutQuad(double t) {
        double u = Math.clamp(t, 0.0, 1.0);
        return 1.0 - (1.0 - u) * (1.0 - u);
    }
}
