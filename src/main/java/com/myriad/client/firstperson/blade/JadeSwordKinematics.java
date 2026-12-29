package com.myriad.client.firstperson.blade;

import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Action;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Snapshot;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * ADR 0009 armless 6-DOF first-person weapon kinematics for Lingyuan (御剑宗师·凌渊)
 * wielding {@code lingyuan_sword} (归元玉剑).
 *
 * <p>Geometry (relative to grip anchor {@code (8,8,8)} in blocks):
 * <ul>
 *   <li>Pommel: {@code (0, -0.2335, 0)}</li>
 *   <li>Cloud guard &amp; jade core: {@code (0, +0.227, 0)}, guard span {@code X in [-0.28, +0.28]}</li>
 *   <li>Double-edged blade tip: {@code (0, +1.2063, 0)}, cutting edges along {@code +/-X}</li>
 * </ul>
 *
 * <p>All poses are authored in right-handed camera space (+X right, +Y up, -Z forward) and mirrored
 * across the sagittal plane in the output matrix with positive determinant ({@code det > 0}).
 */
public final class JadeSwordKinematics {
    public static final float MODEL_SCALE = 0.96f;
    public static final Vector3f POMMEL_LOCAL = new Vector3f(0f, -0.2335f, 0f);
    public static final Vector3f GUARD_JADE_LOCAL = new Vector3f(0f, 0.227f, 0f);
    public static final Vector3f BLADE_ROOT_LOCAL = new Vector3f(0f, 0.30f, 0f);
    public static final Vector3f BLADE_MID_LOCAL = new Vector3f(0f, 0.72f, 0f);
    public static final Vector3f BLADE_TIP_LOCAL = new Vector3f(0f, 1.2063f, 0f);

    /**
     * Authored camera-space weapon pose (right main arm).
     * {@code grip} is the world-space location of model anchor (8,8,8);
     * {@code axis} is the unit direction of model +Y (blade tip);
     * {@code roll} rotates the +/-X cutting edges around {@code axis}.
     */
    public record Pose(Vec3 grip, Vec3 axis, double roll) {
        public Pose normalized() {
            Vec3 a = axis.lengthSqr() > 1e-8 ? axis.normalize() : new Vec3(0, 1, 0);
            return new Pose(grip, a, roll);
        }

        public Pose lerp(Pose to, double t) {
            double u = Math.clamp(t, 0.0, 1.0);
            Vec3 g = grip.lerp(to.grip, u);
            Vec3 a = slerpDir(axis, to.axis, u);
            double r = roll + (to.roll - roll) * u;
            return new Pose(g, a, r);
        }
    }

    /** Real-time decaying world camera feedback (degrees, capped <= 0.70 deg). */
    public record CameraFeedback(float pitchDeg, float yawDeg, float rollDeg) {
        public static final CameraFeedback ZERO = new CameraFeedback(0f, 0f, 0f);
    }

    // =========================================================================
    // Core Authored Poses (Right Main Hand, Camera Space: +X right, +Y up, -Z forward)
    // =========================================================================
    /** Composed swordmaster idle: cloud guard & jade core framed cleanly in lower-right quadrant. */
    public static final Pose IDLE = pose(0.54, -0.54, -1.00, 0.14, 0.80, -0.58, -0.24);

    /** Brisk swordmaster sprint: blade angled back-outward low right, keeping reticle & horizon wide open. */
    public static final Pose SPRINT = pose(0.66, -0.68, -0.96, 0.62, 0.24, -0.75, 0.34);

    // Basic 1 — 点云刺 (Point-led thrust under reticle, crisp extension then low return)
    private static final Pose B1_WIND = pose(0.60, -0.58, -0.86, 0.02, 0.26, -0.96, -0.10);
    private static final Pose B1_HIT = pose(0.32, -0.50, -1.56, -0.14, 0.08, -0.98, 0.12);
    private static final Pose B1_FOLLOW = pose(0.28, -0.54, -1.62, -0.16, 0.04, -0.98, 0.16);
    private static final Pose B1_LOW = pose(0.56, -0.66, -1.16, 0.24, 0.44, -0.86, -0.18);

    // Basic 2 — 拂云撩 (Compact low-left draw -> diagonal rising slash to upper-right)
    private static final Pose B2_WIND = pose(0.18, -0.76, -1.16, -0.44, 0.04, -0.89, 0.72);
    private static final Pose B2_HIT = pose(0.44, -0.52, -1.46, 0.32, 0.56, -0.76, -0.54);
    private static final Pose B2_FOLLOW = pose(0.68, -0.44, -1.36, 0.48, 0.64, -0.60, -0.62);
    private static final Pose B2_LOW = pose(0.66, -0.64, -1.18, 0.36, 0.42, -0.83, -0.34);

    // Basic 3 — 断浪劈 (High swordmaster raise -> sweeping diagonal cleave matching Sword Heart wave!)
    private static final Pose B3_WIND = pose(0.76, -0.34, -1.10, 0.54, 0.66, -0.52, -0.58);
    private static final Pose B3_HIT = pose(0.18, -0.58, -1.48, -0.30, 0.08, -0.95, 0.56);
    private static final Pose B3_FOLLOW = pose(-0.18, -0.78, -1.38, -0.56, -0.14, -0.81, 0.78);
    private static final Pose B3_LOW = pose(0.36, -0.78, -1.18, 0.18, 0.26, -0.95, 0.10);

    // Q — 破云式 (Cloud Break: piercing lunge forward, crisp stop flick)
    private static final Pose Q_DASH_POSE = pose(0.44, -0.58, -1.58, -0.02, 0.10, -0.99, 0.08);
    private static final Pose Q_STOP_FLICK = pose(0.62, -0.54, -1.18, 0.34, 0.64, -0.69, -0.34);

    // W — 归剑化甲 (Sword Mantle: draw sword vertical-oblique to summon orbiting blades, spin seal)
    private static final Pose W_RAISE = pose(0.56, -0.62, -1.24, -0.52, 0.32, -0.79, 0.42);
    private static final Pose W_LOCK = pose(0.46, -0.52, -1.38, -0.44, 0.44, -0.78, -0.22);
    private static final Pose W_SETTLE = pose(0.62, -0.56, -1.14, 0.16, 0.68, -0.71, -0.28);

    // E-A — 万剑诀 (Sword Volley: 3 rapid telekinetic sword-finger flicks)
    private static final Pose EA_READY = pose(0.62, -0.54, -1.12, 0.28, 0.66, -0.69, -0.26);
    private static final Pose EA_FLICK_0 = pose(0.46, -0.52, -1.44, 0.08, 0.26, -0.96, 0.04);
    private static final Pose EA_FLICK_1 = pose(0.54, -0.42, -1.48, 0.16, 0.42, -0.89, -0.34);
    private static final Pose EA_FLICK_2 = pose(0.42, -0.58, -1.50, 0.02, 0.18, -0.98, 0.28);

    // E-B — 定岳剑阵 (Sword Array: measured survey aim -> decisive downward anchor stamp)
    private static final Pose EB_AIM_POSE = pose(0.60, -0.58, -1.12, 0.26, 0.56, -0.79, -0.16);
    private static final Pose EB_STAMP = pose(0.52, -0.74, -1.38, 0.14, 0.14, -0.98, 0.22);

    // R-A — 三千归宗 (Thousand Swords: aim -> wide radial unfurl -> crisp inward converge pull!)
    private static final Pose RA_AIM_POSE = pose(0.62, -0.54, -1.10, 0.34, 0.64, -0.69, -0.22);
    private static final Pose RA_LIFT = pose(0.70, -0.42, -1.24, 0.46, 0.72, -0.52, -0.48);
    private static final Pose RA_UNFURL = pose(0.64, -0.56, -1.40, 0.34, 0.42, -0.84, 0.30);
    private static final Pose RA_CONV_REACH = pose(0.48, -0.48, -1.48, 0.06, 0.34, -0.94, 0.10);
    private static final Pose RA_CONV_PULL = pose(0.62, -0.62, -1.00, 0.28, 0.74, -0.61, -0.44);

    // R-B — 一剑开天 (Heaven-Cleaving Sword: 24t sky-lift gather -> 6t thunderous chop -> heavy impact)
    private static final Pose RB_SKY_LOW = pose(0.62, -0.44, -1.08, 0.26, 0.88, -0.40, -0.28);
    private static final Pose RB_SKY_PEAK = pose(0.66, -0.20, -1.04, 0.34, 0.93, -0.16, -0.48);
    private static final Pose RB_CHOP_END = pose(0.24, -0.78, -1.56, -0.08, -0.52, -0.85, 0.32);
    private static final Pose RB_IMPACT_LOW = pose(0.30, -0.84, -1.48, -0.02, -0.42, -0.90, 0.24);

    // Inspect — 「脱手 · 御剑巡游」: comfortably framed inside viewport, mechanism-linked jade core & 360° qi orbit
    private record InspectKey(double t, Pose pose) {}
    private static final InspectKey[] INSPECT_KEYS = {
            new InspectKey(0.00, IDLE),
            new InspectKey(0.14, pose(0.58, -0.44, -1.08, 0.30, 0.70, -0.64, -0.18)),
            new InspectKey(0.28, pose(0.66, -0.32, -1.28, -0.18, 0.30, -0.94, 1.35)),
            new InspectKey(0.44, pose(0.62, -0.24, -1.36, -0.46, -0.06, -0.88, Math.PI)),
            new InspectKey(0.60, pose(0.56, -0.36, -1.42, 0.08, 0.16, -0.98, 1.68 * Math.PI)),
            new InspectKey(0.72, pose(0.64, -0.46, -1.34, 0.38, 0.36, -0.85, 2.0 * Math.PI)),
            new InspectKey(0.82, pose(0.48, -0.48, -1.58, 0.02, 0.18, -0.98, 2.0 * Math.PI)),
            new InspectKey(0.92, pose(0.55, -0.56, -1.02, 0.16, 0.82, -0.55, 2.0 * Math.PI + 0.08)),
            new InspectKey(1.00, pose(IDLE.grip.x, IDLE.grip.y, IDLE.grip.z,
                    IDLE.axis.x, IDLE.axis.y, IDLE.axis.z, 2.0 * Math.PI + IDLE.roll))
    };

    private JadeSwordKinematics() {}

    private static Pose pose(double x, double y, double z, double ax, double ay, double az, double roll) {
        return new Pose(new Vec3(x, y, z), new Vec3(ax, ay, az).normalize(), roll);
    }

    /** Single read-only pose evaluation for the current frame. */
    public static Pose samplePose(Snapshot snap, double now, boolean reduced) {
        double t = reduced ? 0.0 : now;
        double breath = reduced ? 0.0 : Math.sin(t * 0.085);
        double sway = reduced ? 0.0 : Math.cos(t * 0.0425);

        // Passive resonance tremor when P-B primed or P-A at 2 stacks (subtle, never dizzying).
        double qiTremor = (!reduced && (snap.pbReady() || snap.swordQi() >= 2)) ? 0.0055 : 0.0;
        double tremorX = qiTremor * Math.sin(t * 1.45);
        double tremorY = qiTremor * Math.cos(t * 1.15);

        Pose idle = new Pose(
                IDLE.grip.add(sway * 0.007 + tremorX, breath * 0.009 + tremorY, 0.0),
                IDLE.axis.add(sway * 0.008, breath * 0.012, 0.0).normalize(),
                IDLE.roll + sway * 0.014);

        double sw = Math.clamp(snap.sprintWeight(), 0.0, 1.0);
        Pose sprint = SPRINT;
        if (!reduced && sw > 0.01) {
            double stride = Math.sin(snap.walkPos() * 0.6662) * Math.min(1.0, snap.walkSpeed());
            sprint = new Pose(
                    SPRINT.grip.add(stride * 0.022, Math.abs(stride) * 0.014 - 0.008, -stride * 0.014),
                    SPRINT.axis.add(stride * 0.024, stride * 0.014, 0.0).normalize(),
                    SPRINT.roll + stride * 0.045);
        }

        Pose base = idle.lerp(sprint, smooth(sw));

        if (snap.action() != Action.NONE) {
            Pose current = sampleAction(base, snap.action(), snap.actionProgress(), t, reduced, snap.hitStopWeight());
            if (snap.blendAlpha() < 0.999) {
                Pose from = snap.previousAction() != Action.NONE
                        ? sampleAction(base, snap.previousAction(), snap.previousProgress(), t, reduced, 0.0)
                        : base;
                current = from.lerp(current, snap.blendAlpha());
            }
            return current;
        }

        if (snap.inspectProgress() >= 0.0) {
            return sampleInspect(base, snap.inspectProgress(), snap.fieldSwords(), snap.pbReady(), snap.uaCap(), reduced);
        }

        return base;
    }

    private static Pose sampleAction(Pose base, Action action, double p, double t, boolean reduced, double hitStop) {
        double u = Math.clamp(p, 0.0, 1.0);
        Pose out = switch (action) {
            case BASIC_1 -> fourBeat(base, B1_WIND, B1_HIT, B1_FOLLOW, B1_LOW, u, 0.14, 0.34, 0.56);
            case BASIC_2 -> fourBeat(base, B2_WIND, B2_HIT, B2_FOLLOW, B2_LOW, u, 0.16, 0.38, 0.62);
            case BASIC_3 -> fourBeat(base, B3_WIND, B3_HIT, B3_FOLLOW, B3_LOW, u, 0.18, 0.40, 0.64);
            case Q_DASH -> {
                Pose target = base.lerp(Q_DASH_POSE, snapOut(Math.min(1.0, u * 3.0)));
                double vib = reduced ? 0.0 : 0.008 * Math.sin(t * 2.1);
                yield new Pose(target.grip.add(vib, -vib * 0.5, 0), target.axis, target.roll);
            }
            case Q_FINISH -> threeBeat(base, Q_DASH_POSE, Q_STOP_FLICK, u, 0.18, 0.50);
            case W_RECALL -> {
                Pose p0 = fourBeat(base, W_RAISE, W_LOCK, W_SETTLE, IDLE, u, 0.22, 0.52, 0.78);
                // Crisp half-turn flourish as returning swords lock into orbit.
                double flourish = (u > 0.24 && u < 0.74)
                        ? Math.sin(((u - 0.24) / 0.50) * Math.PI) * 0.55 : 0.0;
                yield new Pose(p0.grip, p0.axis, p0.roll + flourish);
            }
            case EA_VOLLEY_0 -> threeBeat(base, EA_READY, EA_FLICK_0, u, 0.18, 0.46);
            case EA_VOLLEY_1 -> threeBeat(base, EA_READY, EA_FLICK_1, u, 0.18, 0.46);
            case EA_VOLLEY_2 -> threeBeat(base, EA_READY, EA_FLICK_2, u, 0.18, 0.48);
            case EB_AIM -> {
                Pose aim = base.lerp(EB_AIM_POSE, smooth(Math.min(1.0, u * 3.5)));
                double floatY = reduced ? 0.0 : 0.010 * Math.sin(t * 0.24);
                yield new Pose(aim.grip.add(0, floatY, 0), aim.axis, aim.roll);
            }
            case EB_CAST -> threeBeat(base, EB_AIM_POSE, EB_STAMP, u, 0.18, 0.50);
            case RA_AIM -> {
                Pose aim = base.lerp(RA_AIM_POSE, smooth(Math.min(1.0, u * 3.5)));
                double floatY = reduced ? 0.0 : 0.012 * Math.sin(t * 0.26);
                yield new Pose(aim.grip.add(0, floatY, 0), aim.axis, aim.roll);
            }
            case RA_OPEN -> fourBeat(base, RA_LIFT, RA_UNFURL, RA_UNFURL, IDLE, u, 0.24, 0.54, 0.74);
            case RA_CONVERGE -> threeBeat(base, RA_CONV_REACH, RA_CONV_PULL, u, 0.22, 0.54);
            case RB_GATHER -> {
                double lift = smooth(u);
                Pose g = RB_SKY_LOW.lerp(RB_SKY_PEAK, lift);
                g = base.lerp(g, smooth(Math.min(1.0, u * 5.0 + 0.35)));
                double chargeShake = reduced ? 0.0 : (0.004 + 0.014 * lift) * Math.sin(t * 2.4);
                yield new Pose(g.grip.add(chargeShake, Math.abs(chargeShake) * 0.5, 0.0), g.axis, g.roll + chargeShake * 1.6);
            }
            case RB_CHOP -> {
                double drop = u * u;
                yield RB_SKY_PEAK.lerp(RB_CHOP_END, drop);
            }
            case RB_IMPACT -> {
                if (u < 0.28) {
                    yield RB_CHOP_END.lerp(RB_IMPACT_LOW, snapOut(u / 0.28));
                }
                if (u < 0.55) {
                    yield RB_IMPACT_LOW.lerp(B1_LOW, smooth((u - 0.28) / 0.27));
                }
                yield B1_LOW.lerp(base, smooth((u - 0.55) / 0.45));
            }
            default -> base;
        };

        // Crisp tactile micro-bite during active hit-stop window (bounded, never clips near plane).
        if (!reduced && hitStop > 0.01) {
            double j = Math.sin(t * 4.5) * 0.012 * hitStop;
            out = new Pose(out.grip.add(j, -0.008 * hitStop, 0.012 * hitStop), out.axis, out.roll + j * 1.8);
        }
        return out;
    }

    private static Pose sampleInspect(Pose base, double u, int fieldSwords, boolean pbReady, boolean uaCap, boolean reduced) {
        double clamped = Math.clamp(u, 0.0, 1.0);
        Pose result = INSPECT_KEYS[INSPECT_KEYS.length - 1].pose;
        for (int i = 1; i < INSPECT_KEYS.length; i++) {
            if (clamped <= INSPECT_KEYS[i].t) {
                double span = INSPECT_KEYS[i].t - INSPECT_KEYS[i - 1].t;
                double frac = smooth((clamped - INSPECT_KEYS[i - 1].t) / Math.max(1e-4, span));
                Pose a = i == 1 ? base : INSPECT_KEYS[i - 1].pose;
                Pose b = i == INSPECT_KEYS.length - 1
                        ? new Pose(base.grip, base.axis, base.roll + 2.0 * Math.PI)
                        : INSPECT_KEYS[i].pose;
                result = a.lerp(b, frac);
                break;
            }
        }
        // Subtle telekinetic levitation resonance proportional to embedded swords / domain / P-B.
        if (!reduced && clamped > 0.14 && clamped < 0.86) {
            double resonance = 0.35 + 0.08 * Math.min(8, fieldSwords) + (pbReady ? 0.25 : 0.0) + (uaCap ? 0.25 : 0.0);
            double env = Math.sin(((clamped - 0.14) / 0.72) * Math.PI);
            double hover = 0.014 * resonance * env * Math.sin(clamped * Math.PI * 6.0);
            result = new Pose(result.grip.add(0.0, hover, 0.0), result.axis, result.roll);
        }
        return result;
    }

    private static Pose threeBeat(Pose base, Pose windup, Pose strike, double u, double tWind, double tHold) {
        if (u <= tWind) {
            return base.lerp(windup, smooth(u / Math.max(1e-4, tWind)));
        }
        if (u <= tHold) {
            return windup.lerp(strike, snapOut((u - tWind) / Math.max(1e-4, tHold - tWind)));
        }
        return strike.lerp(base, smooth((u - tHold) / Math.max(1e-4, 1.0 - tHold)));
    }

    private static Pose fourBeat(Pose base, Pose windup, Pose hit, Pose follow, Pose low,
                                 double u, double tWind, double tHit, double tFollow) {
        if (u <= tWind) {
            return base.lerp(windup, smooth(u / Math.max(1e-4, tWind)));
        }
        if (u <= tHit) {
            return windup.lerp(hit, snapOut((u - tWind) / Math.max(1e-4, tHit - tWind)));
        }
        if (u <= tFollow) {
            return hit.lerp(follow, smooth((u - tHit) / Math.max(1e-4, tFollow - tHit)));
        }
        double ret = (u - tFollow) / Math.max(1e-4, 1.0 - tFollow);
        // Explicit low-arc return via shaft-direction slerp so blade never sweeps across the crosshair!
        if (ret < 0.45) {
            return follow.lerp(low, smooth(ret / 0.45));
        }
        return low.lerp(base, smooth((ret - 0.45) / 0.55));
    }

    /**
     * Converts an authored right-hand {@link Pose} into a positive-determinant camera-space matrix,
     * applying exact sagittal-plane mirroring for left main hand ({@code pos.x -> -pos.x},
     * quaternion {@code (w, x, y, z) -> (w, x, -y, -z)}).
     */
    public static Matrix4f modelMatrix(Pose pose, boolean left, float equipProgress, boolean active) {
        Vec3 axis = pose.axis.lengthSqr() > 1e-8 ? pose.axis.normalize() : new Vec3(0, 1, 0);
        Vec3 across = perpendicular(new Vec3(1, 0, 0), axis);
        Vec3 face = across.cross(axis).normalize();
        double c = Math.cos(pose.roll);
        double s = Math.sin(pose.roll);
        Vec3 rx = across.scale(c).subtract(face.scale(s)).normalize();
        Vec3 ry = axis;
        Vec3 rz = rx.cross(ry).normalize();

        // Build right-handed orthonormal rotation matrix -> quaternion -> sagittal mirror.
        Matrix4f rotMat = new Matrix4f(
                (float) rx.x, (float) rx.y, (float) rx.z, 0f,
                (float) ry.x, (float) ry.y, (float) ry.z, 0f,
                (float) rz.x, (float) rz.y, (float) rz.z, 0f,
                0f, 0f, 0f, 1f);
        Quaternionf q = new Quaternionf().setFromNormalized(rotMat);
        if (left) {
            // Exact sagittal-plane mirror preserving det(M) > 0 for symmetric double-edged sword.
            q.set(q.x, -q.y, -q.z, q.w);
        }

        double equipDrop = active ? 0.0 : Math.clamp(equipProgress, 0f, 1f) * 0.60;
        float tx = (float) (left ? -pose.grip.x : pose.grip.x);
        float ty = (float) (pose.grip.y - equipDrop);
        float tz = (float) pose.grip.z;

        return new Matrix4f()
                .translation(tx, ty, tz)
                .rotate(q)
                .scale(MODEL_SCALE);
    }

    /** Computes bounded, graded world-space camera feedback (<= 0.70 deg). */
    public static CameraFeedback cameraFeedback(Snapshot snap, boolean left, boolean reduced) {
        if (reduced || snap == null) return CameraFeedback.ZERO;
        float m = left ? -1f : 1f;
        float pitch = 0f;
        float yaw = 0f;
        float roll = 0f;

        if (snap.action() != Action.NONE) {
            double p = snap.actionProgress();
            switch (snap.action()) {
                case BASIC_1 -> {
                    float f = (float) pulse(p, 0.14, 0.44);
                    pitch += 0.20f * f;
                    roll += -0.14f * f * m;
                }
                case BASIC_2 -> {
                    float f = (float) pulse(p, 0.16, 0.48);
                    pitch += -0.22f * f;
                    yaw += 0.18f * f * m;
                    roll += 0.24f * f * m;
                }
                case BASIC_3 -> {
                    float f = (float) pulse(p, 0.18, 0.52);
                    pitch += 0.34f * f;
                    yaw += -0.24f * f * m;
                    roll += -0.32f * f * m;
                }
                case Q_DASH -> {
                    pitch += 0.22f;
                    roll += -0.20f * m;
                }
                case Q_FINISH -> {
                    float f = (float) pulse(p, 0.05, 0.45);
                    pitch += -0.18f * f;
                }
                case W_RECALL -> {
                    float f = (float) pulse(p, 0.20, 0.58);
                    roll += 0.24f * f * m;
                }
                case EA_VOLLEY_0, EA_VOLLEY_1, EA_VOLLEY_2 -> {
                    float f = (float) pulse(p, 0.14, 0.44);
                    pitch += -0.14f * f;
                    roll += -0.12f * f * m;
                }
                case EB_CAST -> {
                    float f = (float) pulse(p, 0.18, 0.52);
                    pitch += 0.32f * f;
                }
                case RA_OPEN -> {
                    float f = (float) pulse(p, 0.20, 0.58);
                    pitch += -0.26f * f;
                    roll += 0.22f * f * m;
                }
                case RA_CONVERGE -> {
                    float f = (float) pulse(p, 0.16, 0.54);
                    pitch += 0.36f * f;
                    roll += -0.28f * f * m;
                }
                case RB_GATHER -> {
                    pitch += -0.24f * (float) smooth(p);
                }
                case RB_CHOP -> {
                    pitch += 0.48f * (float) (p * p);
                    roll += -0.26f * (float) p * m;
                }
                case RB_IMPACT -> {
                    float f = (float) pulse(p, 0.0, 0.48);
                    pitch += 0.62f * f;
                    roll += -0.34f * f * m;
                }
                default -> {}
            }
        }

        if (snap.contactPulse() > 0.01) {
            float cp = (float) snap.contactPulse();
            pitch += 0.14f * cp;
            roll += -0.12f * cp * m;
        }

        return new CameraFeedback(
                Math.clamp(pitch, -0.70f, 0.70f),
                Math.clamp(yaw, -0.55f, 0.55f),
                Math.clamp(roll, -0.68f, 0.68f));
    }

    public static double smooth(double t) {
        double u = Math.clamp(t, 0.0, 1.0);
        return u * u * (3.0 - 2.0 * u);
    }

    public static double snapOut(double t) {
        double u = Math.clamp(t, 0.0, 1.0);
        return 1.0 - Math.pow(1.0 - u, 3.0);
    }

    public static double pulse(double u, double start, double end) {
        if (u <= start || u >= end || end <= start) return 0.0;
        double f = (u - start) / (end - start);
        return Math.sin(f * Math.PI);
    }

    private static Vec3 slerpDir(Vec3 a, Vec3 b, double t) {
        Vec3 na = a.lengthSqr() > 1e-8 ? a.normalize() : new Vec3(0, 1, 0);
        Vec3 nb = b.lengthSqr() > 1e-8 ? b.normalize() : new Vec3(0, 1, 0);
        double dot = Math.clamp(na.dot(nb), -1.0, 1.0);
        if (dot > 0.9995) {
            return na.lerp(nb, t).normalize();
        }
        if (dot < -0.9995) {
            Vec3 ortho = perpendicular(new Vec3(1, 0, 0), na);
            double ang = Math.PI * t;
            return na.scale(Math.cos(ang)).add(ortho.scale(Math.sin(ang))).normalize();
        }
        double theta = Math.acos(dot);
        double sinT = Math.sin(theta);
        double w0 = Math.sin((1.0 - t) * theta) / sinT;
        double w1 = Math.sin(t * theta) / sinT;
        return na.scale(w0).add(nb.scale(w1)).normalize();
    }

    private static Vec3 perpendicular(Vec3 hint, Vec3 axis) {
        Vec3 n = hint.subtract(axis.scale(hint.dot(axis)));
        if (n.lengthSqr() < 1e-7) {
            n = new Vec3(0, 1, 0).subtract(axis.scale(axis.y));
        }
        if (n.lengthSqr() < 1e-7) {
            n = new Vec3(0, 0, 1).subtract(axis.scale(axis.z));
        }
        return n.normalize();
    }
}
