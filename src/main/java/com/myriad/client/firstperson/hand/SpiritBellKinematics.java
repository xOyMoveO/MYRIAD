package com.myriad.client.firstperson.hand;

import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Action;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Snapshot;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Pure render-free camera-space 6-DOF kinematics for Yunsheng's {@code yunsheng_bell}
 * (青釉鎏金提梁灵铃, ADR 0009).
 *
 * <p>Camera space: +X right, +Y up, -Z forward. Right-hand authored; left-hand output applies
 * an exact positive-determinant sagittal mirror (x -> -x, axis.x -> -axis.x, roll -> -roll).
 * The bell hangs from its top jade bail ring {@code (RING_PIVOT_X, RING_PIVOT_Y, 0)}, so
 * grip coordinates represent the raised suspension ring while the glazed flared bell hangs below.
 */
public final class SpiritBellKinematics {
    public static final float BELL_SCALE = 0.62f;
    // Top center of jade_loop_joint_2 in yunsheng_bell.json (model origin 8,8,8 -> 16 units = 1 block).
    public static final float RING_PIVOT_X = (7.8025f - 8.0f) / 16.0f;
    public static final float RING_PIVOT_Y = (30.12f - 8.0f) / 16.0f;
    // Glazed bell rim and crystal clapper anchors along the bell's symmetry axis in raw model space.
    public static final Vector3f RIM_LOCAL = new Vector3f(RING_PIVOT_X, (15.70f - 8.0f) / 16.0f, 0.0f);
    public static final Vector3f CLAPPER_LOCAL = new Vector3f(RING_PIVOT_X, (14.40f - 8.0f) / 16.0f, (6.0f - 8.0f) / 16.0f);
    public static final Vector3f SHELL_MID_LOCAL = new Vector3f(RING_PIVOT_X, (18.80f - 8.0f) / 16.0f, 0.0f);
    public static final Vector3f FOOT_LOCAL = new Vector3f(RING_PIVOT_X, (2.47f - 8.0f) / 16.0f, 0.0f);

    private static final Vec3 RIGHT = new Vec3(1.0, 0.0, 0.0);
    private static final Vec3 UP = new Vec3(0.0, 1.0, 0.0);

    public record Pose(Vec3 grip, Vec3 axis, double roll) {
        public Pose toward(Pose to, double u) {
            double k = Math.clamp(u, 0.0, 1.0);
            Vec3 g = grip.lerp(to.grip, k);
            Vec3 a = axis.lerp(to.axis, k);
            if (a.lengthSqr() < 1e-8) a = UP;
            else a = a.normalize();
            return new Pose(g, a, roll + (to.roll - roll) * k);
        }
    }

    /** Camera-space subtle world kick (degrees), real-time decaying & strictly capped <= 0.44 deg. */
    public record CameraFeedback(float pitchDeg, float yawDeg, float rollDeg) {
        public static final CameraFeedback ZERO = new CameraFeedback(0f, 0f, 0f);
    }

    // Core poses (grip = top jade ring position in camera space; bell hangs down ~1.07m along -axis).
    public static final Pose IDLE = pose(0.56, 0.28, -1.52, 0.08, 0.99, -0.08, 0.16);
    public static final Pose SPRINT = pose(0.68, 0.18, -1.46, 0.34, 0.86, 0.38, 0.56);

    // 3-hit basic combo: crisp chime flick -> reverse sweep chime -> lifted high resonant peal
    private static final Pose BASIC_1_PREP = pose(0.62, 0.38, -1.48, 0.24, 0.94, 0.22, -0.18);
    private static final Pose BASIC_1_PEAK = pose(0.46, 0.24, -1.66, -0.16, 0.84, -0.52, 0.52);
    private static final Pose BASIC_1_FOLLOW = pose(0.54, 0.21, -1.58, 0.14, 0.94, 0.31, -0.24);

    private static final Pose BASIC_2_PREP = pose(0.42, 0.26, -1.56, -0.28, 0.93, -0.24, -0.44);
    private static final Pose BASIC_2_PEAK = pose(0.66, 0.32, -1.62, 0.36, 0.85, -0.38, 0.62);
    private static final Pose BASIC_2_FOLLOW = pose(0.62, 0.24, -1.54, 0.22, 0.95, 0.22, 0.12);

    private static final Pose BASIC_3_PREP = pose(0.66, 0.46, -1.44, 0.32, 0.91, 0.26, -0.32);
    private static final Pose BASIC_3_PEAK = pose(0.42, 0.34, -1.68, -0.24, 0.80, -0.55, 0.72);
    private static final Pose BASIC_3_FOLLOW = pose(0.58, 0.22, -1.56, 0.26, 0.92, 0.29, -0.16);

    // Q Enemy (sharp forward crane dispatch) vs Q Ally/Self (warm lifted inward cradle & blessing)
    private static final Pose Q_ENEMY_PREP = pose(0.68, 0.42, -1.42, 0.34, 0.91, 0.25, -0.30);
    private static final Pose Q_ENEMY_PEAK = pose(0.42, 0.30, -1.72, -0.12, 0.76, -0.64, 0.58);
    private static final Pose Q_ENEMY_FOLLOW = pose(0.56, 0.26, -1.60, 0.18, 0.92, 0.34, -0.22);

    private static final Pose Q_ALLY_PREP = pose(0.44, 0.22, -1.46, -0.18, 0.97, -0.16, 0.36);
    private static final Pose Q_ALLY_PEAK = pose(0.36, 0.44, -1.58, 0.16, 0.95, -0.26, 0.94);
    private static final Pose Q_ALLY_FOLLOW = pose(0.50, 0.34, -1.54, 0.14, 0.98, 0.14, 0.42);

    // W Tether Cast (forward locking ring) & W Tug (decisive snap pullback)
    private static final Pose W_CAST_PREP = pose(0.60, 0.36, -1.44, 0.18, 0.96, 0.20, -0.18);
    private static final Pose W_CAST_PEAK = pose(0.44, 0.30, -1.70, -0.18, 0.84, -0.51, 0.44);
    private static final Pose W_CAST_FOLLOW = pose(0.52, 0.26, -1.60, 0.08, 0.96, -0.24, 0.12);

    private static final Pose W_TUG_PREP = pose(0.46, 0.28, -1.66, -0.12, 0.90, -0.42, 0.28);
    private static final Pose W_TUG_PEAK = pose(0.66, 0.36, -1.36, 0.34, 0.87, 0.36, -0.46);
    private static final Pose W_TUG_FOLLOW = pose(0.60, 0.26, -1.46, 0.16, 0.96, 0.22, 0.08);

    // E-A Echo Beacon (aim survey -> resonant downward seal plant)
    private static final Pose EA_AIM_POSE = pose(0.50, 0.38, -1.60, 0.14, 0.98, -0.14, 0.30);
    private static final Pose EA_CAST_PREP = pose(0.52, 0.50, -1.54, 0.22, 0.95, 0.20, -0.22);
    private static final Pose EA_CAST_PEAK = pose(0.48, 0.16, -1.68, 0.04, 0.80, -0.60, 0.52);
    private static final Pose EA_CAST_FOLLOW = pose(0.54, 0.26, -1.58, 0.18, 0.96, -0.18, 0.16);

    // E-B Cloud Escort (forward poise -> aerodynamic trailing glide -> landing bloom)
    private static final Pose EB_AIM_POSE = pose(0.58, 0.34, -1.58, 0.24, 0.94, -0.24, 0.26);
    private static final Pose EB_DASH_POSE = pose(0.70, 0.22, -1.40, 0.42, 0.78, 0.46, 0.68);
    private static final Pose EB_LAND_PEAK = pose(0.44, 0.40, -1.64, -0.14, 0.92, -0.36, 0.64);
    private static final Pose EB_LAND_FOLLOW = pose(0.60, 0.30, -1.54, 0.24, 0.94, 0.24, -0.18);

    // R-A Converging Chorus (aim -> 16t oscillating bell chime windup -> wide dual-domain eruption)
    private static final Pose RA_AIM_POSE = pose(0.54, 0.40, -1.58, 0.16, 0.97, -0.18, 0.28);
    private static final Pose RA_CHORUS_BASE = pose(0.50, 0.48, -1.54, 0.12, 0.97, -0.20, 0.42);
    private static final Pose RA_BURST_PREP = pose(0.42, 0.56, -1.48, -0.14, 0.96, -0.24, 0.84);
    private static final Pose RA_BURST_PEAK = pose(0.64, 0.44, -1.66, 0.32, 0.84, -0.44, -0.54);
    private static final Pose RA_BURST_FOLLOW = pose(0.62, 0.32, -1.56, 0.26, 0.92, 0.28, -0.12);

    // R-B Covenant Shelter (elevated protective sanctuary lift -> sweeping rescue pull recast)
    private static final Pose RB_CAST_PREP = pose(0.40, 0.30, -1.46, -0.18, 0.97, -0.16, 0.34);
    private static final Pose RB_CAST_PEAK = pose(0.46, 0.52, -1.58, 0.14, 0.96, -0.24, 1.08);
    private static final Pose RB_CAST_FOLLOW = pose(0.60, 0.38, -1.54, 0.26, 0.94, 0.22, 0.24);

    private static final Pose RB_RECAST_PREP = pose(0.42, 0.36, -1.66, -0.14, 0.88, -0.45, 0.42);
    private static final Pose RB_RECAST_PEAK = pose(0.66, 0.44, -1.36, 0.34, 0.88, 0.32, -0.58);
    private static final Pose RB_RECAST_FOLLOW = pose(0.60, 0.30, -1.48, 0.20, 0.96, 0.20, 0.10);

    // 4-beat「听铃 · 唤鹤」inspect (72 ticks):
    // Beat 1: graceful lift showing celadon-gold glaze & side tassel knot
    // Beat 2: twin gentle chime tilts rotating ribs & flashing crystal clapper
    // Beat 3: serene listening poise as twin/triple origami glints orbit the rim
    // Beat 4: gentle pendulum settle back to idle
    private record InspectKey(double t, Pose pose) {}
    private static final InspectKey[] INSPECT_KEYS = {
            new InspectKey(0.00, IDLE),
            new InspectKey(0.14, pose(0.44, 0.38, -1.38, 0.18, 0.95, -0.24, 0.56)),
            new InspectKey(0.28, pose(0.36, 0.42, -1.42, -0.22, 0.94, -0.26, 1.56)),
            new InspectKey(0.44, pose(0.50, 0.44, -1.38, 0.28, 0.92, -0.28, 2.74)),
            new InspectKey(0.58, pose(0.40, 0.45, -1.44, 0.04, 0.98, -0.20, 1.72)),
            new InspectKey(0.74, pose(0.48, 0.38, -1.46, 0.16, 0.97, -0.18, 0.62)),
            new InspectKey(0.88, pose(0.58, 0.26, -1.54, 0.12, 0.98, 0.12, 0.22)),
            new InspectKey(1.00, IDLE)
    };

    private SpiritBellKinematics() {}

    public static Pose pose(double gx, double gy, double gz, double ax, double ay, double az, double roll) {
        Vec3 a = new Vec3(ax, ay, az);
        return new Pose(new Vec3(gx, gy, gz), a.lengthSqr() < 1e-8 ? UP : a.normalize(), roll);
    }

    /** Sample camera-space right-hand-authored pose for the given snapshot and continuous clock. */
    public static Pose samplePose(Snapshot snap, double now, boolean reduced) {
        Pose base = IDLE.toward(SPRINT, smoother(snap.sprintWeight()));
        // Subtle living pendulum breath on idle/sprint (damped by microWeight & reducedMotion).
        if (!reduced && snap.action() == Action.NONE && snap.inspectProgress() < 0.0) {
            double w = snap.microWeight();
            double swayX = Math.sin(now * 0.105) * 0.018 * w;
            double swayY = Math.sin(now * 0.210) * 0.008 * w;
            double pendX = Math.sin(now * 0.105 - 0.65) * 0.042 * w;
            double pendZ = Math.cos(now * 0.085) * 0.025 * w;
            base = new Pose(
                    base.grip().add(swayX, swayY, 0.0),
                    base.axis().add(pendX, 0.0, pendZ).normalize(),
                    base.roll() + Math.sin(now * 0.105 - 0.4) * 0.05 * w);
        }

        if (snap.inspectProgress() >= 0.0) {
            Pose p = sampleInspect(snap.inspectProgress());
            if (!reduced) {
                double chimeWave = Math.sin(snap.inspectProgress() * Math.PI * 6.0) * 0.045
                        * Math.sin(Math.PI * snap.inspectProgress());
                p = new Pose(p.grip(), p.axis().add(chimeWave, 0.0, 0.0).normalize(), p.roll());
            }
            return p;
        }

        if (snap.action() != Action.NONE) {
            Pose cur = sampleAction(snap.action(), snap.actionProgress(), now, reduced);
            if (snap.blendAlpha() < 0.999) {
                Pose prev = snap.previousAction() == Action.NONE
                        ? base
                        : sampleAction(snap.previousAction(), snap.previousProgress(), now, reduced);
                cur = prev.toward(cur, smoother(snap.blendAlpha()));
            }
            // Subtle high-frequency crystal chime shudder during hit-stop or dual resonance.
            double vib = Math.max(snap.hitStopWeight() * 0.75, snap.resonancePulse());
            if (!reduced && vib > 0.01) {
                double sh = Math.sin(now * 2.65) * 0.022 * vib;
                cur = new Pose(cur.grip().add(sh * 0.35, Math.abs(sh) * 0.2, 0.0),
                        cur.axis().add(sh, 0.0, sh * 0.4).normalize(),
                        cur.roll() + sh * 1.4);
            }
            return cur;
        }

        // Smooth release tail from previous action back into base.
        if (snap.previousAction() != Action.NONE && snap.blendAlpha() < 0.999) {
            Pose prev = sampleAction(snap.previousAction(), snap.previousProgress(), now, reduced);
            return prev.toward(base, smoother(snap.blendAlpha()));
        }
        return base;
    }

    public static Pose sampleAction(Action action, double u, double now, boolean reduced) {
        double t = Math.clamp(u, 0.0, 1.0);
        return switch (action) {
            case BASIC_1 -> threeBeat(IDLE, BASIC_1_PREP, BASIC_1_PEAK, BASIC_1_FOLLOW, t, 0.16, 0.42, 0.72);
            case BASIC_2 -> threeBeat(IDLE, BASIC_2_PREP, BASIC_2_PEAK, BASIC_2_FOLLOW, t, 0.16, 0.42, 0.72);
            case BASIC_3 -> threeBeat(IDLE, BASIC_3_PREP, BASIC_3_PEAK, BASIC_3_FOLLOW, t, 0.18, 0.44, 0.74);
            case Q_ENEMY -> threeBeat(IDLE, Q_ENEMY_PREP, Q_ENEMY_PEAK, Q_ENEMY_FOLLOW, t, 0.18, 0.44, 0.74);
            case Q_ALLY -> threeBeat(IDLE, Q_ALLY_PREP, Q_ALLY_PEAK, Q_ALLY_FOLLOW, t, 0.18, 0.48, 0.76);
            case W_CAST -> threeBeat(IDLE, W_CAST_PREP, W_CAST_PEAK, W_CAST_FOLLOW, t, 0.16, 0.44, 0.74);
            case W_TUG -> threeBeat(IDLE, W_TUG_PREP, W_TUG_PEAK, W_TUG_FOLLOW, t, 0.14, 0.42, 0.72);
            case EA_AIM -> {
                double bob = reduced ? 0.0 : Math.sin(now * 0.18) * 0.014;
                yield new Pose(EA_AIM_POSE.grip().add(0.0, bob, 0.0), EA_AIM_POSE.axis(), EA_AIM_POSE.roll());
            }
            case EA_CAST -> threeBeat(EA_AIM_POSE, EA_CAST_PREP, EA_CAST_PEAK, EA_CAST_FOLLOW, t, 0.16, 0.46, 0.74);
            case EB_AIM -> {
                double bob = reduced ? 0.0 : Math.sin(now * 0.22) * 0.015;
                yield new Pose(EB_AIM_POSE.grip().add(0.0, bob, 0.0), EB_AIM_POSE.axis(), EB_AIM_POSE.roll());
            }
            case EB_DASH -> {
                double flutter = reduced ? 0.0 : Math.sin(now * 0.55) * 0.032;
                yield new Pose(EB_DASH_POSE.grip().add(0.0, flutter * 0.4, 0.0),
                        EB_DASH_POSE.axis().add(flutter, 0.0, flutter * 0.5).normalize(),
                        EB_DASH_POSE.roll() + flutter * 1.2);
            }
            case EB_LAND -> twoBeat(EB_DASH_POSE, EB_LAND_PEAK, EB_LAND_FOLLOW, IDLE, t, 0.28, 0.64);
            case RA_AIM -> {
                double bob = reduced ? 0.0 : Math.sin(now * 0.18) * 0.016;
                yield new Pose(RA_AIM_POSE.grip().add(0.0, bob, 0.0), RA_AIM_POSE.axis(), RA_AIM_POSE.roll());
            }
            case RA_CHORUS -> {
                // Accelerating 4-beat bell chime oscillation as the 16t chorus windup builds!
                double lift = smoother(t);
                double amp = (reduced ? 0.04 : 0.16) * (0.45 + 0.55 * lift);
                double osc = Math.sin(t * Math.PI * 5.0);
                Vec3 g = RA_CHORUS_BASE.grip().add(osc * amp * 0.52, lift * 0.06 + Math.abs(osc) * 0.018, -lift * 0.06);
                Vec3 a = RA_CHORUS_BASE.axis().add(-osc * amp * 1.45, 0.0, -0.14 * lift).normalize();
                yield new Pose(g, a, RA_CHORUS_BASE.roll() + osc * amp * 2.8);
            }
            case RA_BURST -> threeBeat(RA_CHORUS_BASE, RA_BURST_PREP, RA_BURST_PEAK, RA_BURST_FOLLOW, t, 0.14, 0.44, 0.74);
            case RB_CAST -> threeBeat(IDLE, RB_CAST_PREP, RB_CAST_PEAK, RB_CAST_FOLLOW, t, 0.16, 0.48, 0.76);
            case RB_RECAST -> threeBeat(IDLE, RB_RECAST_PREP, RB_RECAST_PEAK, RB_RECAST_FOLLOW, t, 0.14, 0.44, 0.74);
            case NONE -> IDLE;
        };
    }

    private static Pose sampleInspect(double u) {
        double t = Math.clamp(u, 0.0, 1.0);
        for (int i = 1; i < INSPECT_KEYS.length; i++) {
            if (t <= INSPECT_KEYS[i].t) {
                double frac = (t - INSPECT_KEYS[i - 1].t) / (INSPECT_KEYS[i].t - INSPECT_KEYS[i - 1].t);
                return INSPECT_KEYS[i - 1].pose.toward(INSPECT_KEYS[i].pose, smoother(frac));
            }
        }
        return IDLE;
    }

    /**
     * Build the exact camera-space model matrix for {@code yunsheng_bell} from a pose.
     * Applies exact positive-determinant sagittal mirroring for left-hand users, locks
     * vanilla equip drop during active motions, and pivots around the top jade ring.
     */
    public static Matrix4f modelMatrix(Pose pose, boolean left, float equipProgress, boolean holdEquipped) {
        float equip = holdEquipped ? 0.0f : Math.clamp(equipProgress, 0.0f, 1.0f);
        Vec3 gR = new Vec3(pose.grip().x, pose.grip().y - equip * 0.52, pose.grip().z);
        Vec3 yR = pose.axis().normalize();
        Vec3 sideR = perpendicular(RIGHT, yR);
        Vec3 faceR = sideR.cross(yR);
        Vec3 xR = sideR.scale(Math.cos(pose.roll())).subtract(faceR.scale(Math.sin(pose.roll())));
        Vec3 zR = xR.cross(yR);

        Vec3 g = left ? new Vec3(-gR.x, gR.y, gR.z) : gR;
        // Exact positive-determinant sagittal mirror: yL = Mx(yR), zL = Mx(zR), xL = -Mx(xR) => det = +1.
        Vec3 xAxis = left ? new Vec3(xR.x, -xR.y, -xR.z) : xR;
        Vec3 yAxis = left ? new Vec3(-yR.x, yR.y, yR.z) : yR;
        Vec3 zAxis = left ? new Vec3(-zR.x, zR.y, zR.z) : zR;

        Matrix4f m = new Matrix4f()
                .setColumn(0, new Vector4f((float) xAxis.x, (float) xAxis.y, (float) xAxis.z, 0f))
                .setColumn(1, new Vector4f((float) yAxis.x, (float) yAxis.y, (float) yAxis.z, 0f))
                .setColumn(2, new Vector4f((float) zAxis.x, (float) zAxis.y, (float) zAxis.z, 0f))
                .setColumn(3, new Vector4f((float) g.x, (float) g.y, (float) g.z, 1f));
        m.scale(BELL_SCALE);
        m.translate(-RING_PIVOT_X, -RING_PIVOT_Y, 0.0f);
        return m;
    }

    /** Subtle, strictly capped (<= 0.44 deg) world camera chime feedback. */
    public static CameraFeedback cameraFeedback(Snapshot snap, boolean left, boolean reduced) {
        if (snap == null) return CameraFeedback.ZERO;
        float side = left ? -1f : 1f;
        float scale = reduced ? 0.35f : 1.0f;
        float pitch = 0f;
        float yaw = 0f;
        float roll = 0f;

        if (snap.action() != Action.NONE) {
            double u = snap.actionProgress();
            double peak = pulse(u, 0.14, 0.56);
            switch (snap.action()) {
                case BASIC_1 -> {
                    pitch = (float) (-0.16 * peak);
                    roll = (float) (-0.18 * side * peak);
                }
                case BASIC_2 -> {
                    pitch = (float) (-0.14 * peak);
                    roll = (float) (0.20 * side * peak);
                }
                case BASIC_3 -> {
                    pitch = (float) (-0.24 * peak);
                    roll = (float) (-0.22 * side * peak);
                }
                case Q_ENEMY -> {
                    pitch = (float) (-0.26 * peak);
                    yaw = (float) (-0.16 * side * peak);
                }
                case Q_ALLY -> {
                    pitch = (float) (0.18 * peak);
                    roll = (float) (0.16 * side * peak);
                }
                case W_CAST -> {
                    pitch = (float) (-0.22 * peak);
                    roll = (float) (-0.18 * side * peak);
                }
                case W_TUG -> {
                    pitch = (float) (0.26 * peak);
                    roll = (float) (0.24 * side * peak);
                }
                case EA_CAST -> {
                    pitch = (float) (-0.30 * peak);
                    roll = (float) (0.16 * side * peak);
                }
                case EB_LAND -> {
                    pitch = (float) (-0.28 * peak);
                    roll = (float) (-0.20 * side * peak);
                }
                case RA_CHORUS -> {
                    double osc = Math.sin(u * Math.PI * 5.0) * (0.4 + 0.6 * u);
                    roll = (float) (0.22 * side * osc);
                    pitch = (float) (0.12 * u);
                }
                case RA_BURST -> {
                    pitch = (float) (0.38 * peak);
                    roll = (float) (0.30 * side * peak);
                }
                case RB_CAST -> {
                    pitch = (float) (0.32 * peak);
                    roll = (float) (-0.24 * side * peak);
                }
                case RB_RECAST -> {
                    pitch = (float) (0.28 * peak);
                    roll = (float) (0.28 * side * peak);
                }
                default -> {}
            }
        }
        if (snap.resonancePulse() > 0.01) {
            float r = (float) snap.resonancePulse();
            pitch += 0.14f * r;
            roll += 0.16f * side * r;
        }
        return new CameraFeedback(
                Math.clamp(pitch * scale, -0.44f, 0.44f),
                Math.clamp(yaw * scale, -0.44f, 0.44f),
                Math.clamp(roll * scale, -0.44f, 0.44f));
    }

    private static Pose threeBeat(Pose start, Pose prep, Pose peak, Pose follow,
                                  double t, double tPrep, double tPeak, double tFollow) {
        if (t < tPrep) return start.toward(prep, smoother(t / tPrep));
        if (t < tPeak) return prep.toward(peak, easeOutQuad((t - tPrep) / (tPeak - tPrep)));
        if (t < tFollow) return peak.toward(follow, smoother((t - tPeak) / (tFollow - tPeak)));
        return follow.toward(IDLE, smoother((t - tFollow) / (1.0 - tFollow)));
    }

    private static Pose twoBeat(Pose start, Pose peak, Pose follow, Pose end,
                                double t, double tPeak, double tFollow) {
        if (t < tPeak) return start.toward(peak, easeOutQuad(t / tPeak));
        if (t < tFollow) return peak.toward(follow, smoother((t - tPeak) / (tFollow - tPeak)));
        return follow.toward(end, smoother((t - tFollow) / (1.0 - tFollow)));
    }

    private static Vec3 perpendicular(Vec3 hint, Vec3 axis) {
        Vec3 p = hint.subtract(axis.scale(hint.dot(axis)));
        return (p.lengthSqr() < 1e-6 ? UP.subtract(axis.scale(axis.y)) : p).normalize();
    }

    public static double smoother(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    public static double easeOutQuad(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        return 1.0 - (1.0 - t) * (1.0 - t);
    }

    public static double pulse(double u, double riseEnd, double fallEnd) {
        if (u <= 0.0 || u >= 1.0) return 0.0;
        if (u < riseEnd) return smoother(u / riseEnd);
        if (u < fallEnd) return 1.0;
        return 1.0 - smoother((u - fallEnd) / (1.0 - fallEnd));
    }
}
