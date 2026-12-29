package com.myriad.client.firstperson.hand;

import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Action;
import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Snapshot;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Pure, render-free camera-space 6-DOF first-person kinematics for Qingluo (丹心·青萝 /
 * {@code qingluo_staff}), aligned with ADR 0009:
 * - Right-hand authored in camera space (+X right, +Y up, -Z forward).
 * - Explicit (grip, axis, roll) interpolation via {@link Pose#toward} so low recoveries
 *   never slerp-arc the 2.48-block staff crown across the crosshair or into the near plane.
 * - Exact positive-determinant sagittal left-hand mirror: x -> -x, q -> (x, -y, -z, w).
 */
public final class HerbStaffKinematics {
    public static final float STAFF_SCALE = 0.72f;
    /** Model-space Y of the leaf dew cup (model y=22.5 -> (22.5-8)/16 = +0.91). */
    public static final float DEW_CUP_Y = 0.91f;
    /** Model-space Y of the upper canopy crown tip (model y=31.8 -> +1.49). */
    public static final float CANOPY_TIP_Y = 1.49f;

    public record Pose(Vec3 grip, Vec3 axis, double roll) {
        public Pose toward(Pose to, double w) {
            double t = Math.clamp(w, 0.0, 1.0);
            Vec3 g = grip.lerp(to.grip, t);
            Vec3 a = axis.normalize().lerp(to.axis.normalize(), t);
            if (a.lengthSqr() < 1e-6) a = to.axis;
            return new Pose(g, a.normalize(), roll + (to.roll - roll) * t);
        }
    }

    private record Key(double t, Pose pose) {}

    private static Pose p(double gx, double gy, double gz, double ax, double ay, double az, double roll) {
        return new Pose(new Vec3(gx, gy, gz), new Vec3(ax, ay, az).normalize(), roll);
    }

    // Serene herbalist ready stance: staff angled gracefully on the right so the ornate leaf dew-cup
    // sits visibly in the lower-right foreground while keeping the central crosshair completely clear.
    public static final Pose IDLE = p(0.56, -0.58, -1.04, 0.34, 0.86, -0.38, -0.26);

    // Light swept-back sprint carry: staff tilted smoothly back along the right flank.
    public static final Pose SPRINT = p(0.64, -0.66, -0.96, 0.42, 0.56, -0.71, -0.46);

    // -------------------------------------------------------------------------
    // Basic 3-hit combo: breezy right-to-left dew flick -> backhand arc -> graceful uplift
    // -------------------------------------------------------------------------
    private static final Key[] BASIC_1 = {
            new Key(0.00, IDLE),
            new Key(0.12, p(0.68, -0.64, -0.96, 0.52, 0.70, -0.49, -0.48)),
            new Key(0.30, p(0.42, -0.53, -1.28, 0.08, 0.58, -0.81, 0.18)),
            new Key(0.58, p(0.48, -0.54, -1.20, 0.22, 0.74, -0.64, -0.04)),
            new Key(1.00, IDLE)
    };
    private static final Key[] BASIC_2 = {
            new Key(0.00, IDLE),
            new Key(0.12, p(0.44, -0.64, -1.06, 0.18, 0.66, -0.73, 0.14)),
            new Key(0.32, p(0.72, -0.54, -1.24, 0.62, 0.56, -0.55, -0.66)),
            new Key(0.60, p(0.67, -0.58, -1.14, 0.52, 0.72, -0.46, -0.50)),
            new Key(1.00, IDLE)
    };
    private static final Key[] BASIC_3 = {
            new Key(0.00, IDLE),
            new Key(0.14, p(0.58, -0.70, -1.02, 0.36, 0.54, -0.76, -0.36)),
            new Key(0.36, p(0.48, -0.42, -1.24, 0.18, 0.92, -0.35, 0.34)),
            new Key(0.64, p(0.52, -0.46, -1.16, 0.26, 0.91, -0.32, 0.18)),
            new Key(1.00, IDLE)
    };

    // -------------------------------------------------------------------------
    // Q (Verdant Dew): 3 distinct intentions (Bud Bloom / Ally Pour / Self Embrace)
    // -------------------------------------------------------------------------
    // Q-Bud: crisp forward point to catalyze a spirit bud into instant bloom.
    private static final Key[] Q_BUD = {
            new Key(0.00, IDLE),
            new Key(0.15, p(0.62, -0.56, -0.96, 0.28, 0.82, -0.50, -0.32)),
            new Key(0.36, p(0.48, -0.54, -1.34, 0.08, 0.34, -0.94, 0.22)),
            new Key(0.62, p(0.51, -0.55, -1.24, 0.15, 0.48, -0.86, 0.08)),
            new Key(1.00, IDLE)
    };
    // Q-Ally: graceful raised pour tipping the leaf dew-cup forward-high toward an ally.
    private static final Key[] Q_ALLY = {
            new Key(0.00, IDLE),
            new Key(0.18, p(0.63, -0.48, -1.00, 0.40, 0.86, -0.32, -0.36)),
            new Key(0.42, p(0.52, -0.46, -1.28, 0.12, 0.46, -0.88, 0.48)),
            new Key(0.68, p(0.55, -0.50, -1.18, 0.22, 0.66, -0.72, 0.22)),
            new Key(1.00, IDLE)
    };
    // Q-Self: draw the leaf crown gently inward across the right chest to bathe self in dew.
    private static final Key[] Q_SELF = {
            new Key(0.00, IDLE),
            new Key(0.18, p(0.60, -0.56, -1.00, 0.28, 0.86, -0.42, -0.32)),
            new Key(0.44, p(0.43, -0.52, -0.98, -0.14, 0.94, -0.31, -0.56)),
            new Key(0.70, p(0.48, -0.54, -1.01, 0.06, 0.92, -0.38, -0.42)),
            new Key(1.00, IDLE)
    };

    // -------------------------------------------------------------------------
    // W (Briar Seed): coil back right-high -> whip-sling vine seed low forward
    // -------------------------------------------------------------------------
    private static final Key[] W_SEED = {
            new Key(0.00, IDLE),
            new Key(0.18, p(0.70, -0.48, -0.96, 0.54, 0.78, -0.32, -0.54)),
            new Key(0.40, p(0.44, -0.72, -1.32, 0.22, -0.22, -0.95, 0.42)),
            new Key(0.66, p(0.50, -0.66, -1.22, 0.30, 0.22, -0.93, 0.16)),
            new Key(1.00, IDLE)
    };

    // -------------------------------------------------------------------------
    // E-A (Heart Pill Array): serene scouting hold -> twirl & vertical ground plant
    // -------------------------------------------------------------------------
    private static final Pose EA_AIM_POSE = p(0.62, -0.58, -1.08, 0.28, 0.74, -0.61, -0.38);
    private static final Key[] EA_CAST = {
            new Key(0.00, EA_AIM_POSE),
            new Key(0.16, p(0.60, -0.44, -1.10, 0.22, 0.92, -0.32, 0.52)),
            new Key(0.36, p(0.54, -0.72, -1.16, 0.14, 0.96, -0.24, 0.10)),
            new Key(0.52, p(0.54, -0.62, -1.14, 0.16, 0.95, -0.26, 0.04)),
            new Key(0.72, p(0.56, -0.60, -1.10, 0.24, 0.91, -0.34, -0.10)),
            new Key(1.00, IDLE)
    };

    // -------------------------------------------------------------------------
    // E-B (Life Thread): cast ally / self + serene sustained tether hold
    // -------------------------------------------------------------------------
    private static final Pose EB_TETHER_POSE = p(0.66, -0.50, -1.12, 0.44, 0.84, -0.32, -0.16);
    private static final Key[] EB_ALLY = {
            new Key(0.00, IDLE),
            new Key(0.16, p(0.72, -0.50, -1.04, 0.54, 0.80, -0.26, -0.38)),
            new Key(0.42, p(0.64, -0.46, -1.26, 0.36, 0.74, -0.56, 0.24)),
            new Key(0.68, EB_TETHER_POSE),
            new Key(1.00, IDLE)
    };
    private static final Key[] EB_SELF = {
            new Key(0.00, IDLE),
            new Key(0.16, p(0.66, -0.52, -1.06, 0.44, 0.82, -0.36, -0.30)),
            new Key(0.44, p(0.48, -0.54, -1.06, 0.08, 0.84, -0.54, 0.42)),
            new Key(0.70, p(0.54, -0.56, -1.06, 0.24, 0.84, -0.48, 0.06)),
            new Key(1.00, IDLE)
    };

    // -------------------------------------------------------------------------
    // R-A (Spring Grove): elevated aim -> grand spiral plant (phase 1) -> skyward burst lift (recast)
    // -------------------------------------------------------------------------
    private static final Pose RA_AIM_POSE = p(0.64, -0.50, -1.06, 0.34, 0.84, -0.42, -0.40);
    private static final Key[] RA_CAST = {
            new Key(0.00, RA_AIM_POSE),
            new Key(0.18, p(0.68, -0.40, -1.10, 0.36, 0.90, -0.24, 0.85)),
            new Key(0.38, p(0.52, -0.76, -1.24, 0.12, 0.94, -0.32, -0.12)),
            new Key(0.56, p(0.54, -0.64, -1.22, 0.16, 0.92, -0.36, -0.18)),
            new Key(0.78, p(0.58, -0.56, -1.14, 0.26, 0.88, -0.40, -0.22)),
            new Key(1.00, IDLE)
    };
    private static final Key[] RA_RECAST = {
            new Key(0.00, IDLE),
            new Key(0.12, p(0.56, -0.72, -1.08, 0.26, 0.70, -0.66, -0.40)),
            new Key(0.30, p(0.68, -0.34, -1.22, 0.44, 0.88, -0.18, 1.15)),
            new Key(0.60, p(0.64, -0.42, -1.18, 0.40, 0.88, -0.26, 0.52)),
            new Key(1.00, IDLE)
    };

    // -------------------------------------------------------------------------
    // R-B (Jade Canopy / Borrowed Life): heart-gather -> triumphant canopy uplift
    // -------------------------------------------------------------------------
    private static final Key[] RB_CAST = {
            new Key(0.00, IDLE),
            new Key(0.15, p(0.44, -0.64, -1.08, -0.06, 0.76, -0.65, -0.56)),
            new Key(0.38, p(0.72, -0.34, -1.20, 0.46, 0.86, -0.22, 0.78)),
            new Key(0.66, p(0.72, -0.42, -1.18, 0.46, 0.84, -0.26, 0.50)),
            new Key(1.00, IDLE)
    };

    // -------------------------------------------------------------------------
    // Inspect (72t): 「丹心 · 倾叶承露」
    // Beat 1 (0.00..0.22): cradle leaf dew-cup closer in lower-right foreground
    // Beat 2 (0.22..0.46): gently tilt dew-cup to levitate spirit dew & orbiting buds
    // Beat 3 (0.46..0.72): graceful botanical baton twirl shedding canopy leaves
    // Beat 4 (0.72..1.00): soft rooted tap-plant sending a sprout ripple up the shaft -> settle
    // -------------------------------------------------------------------------
    private static final Key[] INSPECT = {
            new Key(0.00, IDLE),
            new Key(0.12, p(0.50, -0.48, -0.96, 0.22, 0.74, -0.64, -0.36)),
            new Key(0.24, p(0.47, -0.44, -0.94, 0.14, 0.56, -0.82, 0.26)),
            new Key(0.42, p(0.48, -0.43, -0.95, 0.18, 0.60, -0.78, 1.12)),
            new Key(0.62, p(0.54, -0.48, -1.02, 0.28, 0.82, -0.50, 4.92)),
            new Key(0.73, p(0.54, -0.65, -1.06, 0.22, 0.94, -0.26, -0.14)),
            new Key(0.81, p(0.55, -0.55, -1.06, 0.30, 0.90, -0.31, -0.20)),
            new Key(0.90, p(0.56, -0.59, -1.05, 0.33, 0.88, -0.35, -0.24)),
            new Key(1.00, IDLE)
    };

    private HerbStaffKinematics() {}

    public static Pose samplePose(Snapshot snap) {
        if (snap == null) return IDLE;
        Pose base = IDLE;
        if (snap.sprintBlend() > 1e-4) {
            double s = snap.sprintBlend();
            double bob = Math.sin(snap.time() * 0.52) * 0.018 * s;
            Pose sp = new Pose(SPRINT.grip().add(0.010 * Math.cos(snap.time() * 0.26) * s, bob, 0.0),
                    SPRINT.axis(), SPRINT.roll());
            base = base.toward(sp, s);
        }

        if (snap.inspectProgress() > 0.0) {
            return evalKeys(INSPECT, snap.inspectProgress());
        }

        Pose current = base;
        if (snap.action() != null) {
            current = evalAction(snap.action(), snap.progress(), snap.time());
            if (snap.hitStopPulse() > 1e-4) {
                double hp = snap.hitStopPulse();
                double vib = Math.sin(snap.time() * 14.0) * 0.008 * hp;
                current = new Pose(current.grip().add(vib, -0.012 * hp, -0.014 * hp),
                        current.axis(), current.roll() + 0.04 * hp);
            }
        }

        if (snap.blend() < 0.999) {
            Pose prev = snap.prevAction() != null
                    ? evalAction(snap.prevAction(), snap.prevProgress(), snap.time())
                    : base;
            current = prev.toward(current, snap.blend());
        }
        return current;
    }

    private static Pose evalAction(Action action, double progress, double time) {
        return switch (action) {
            case BASIC_1 -> evalKeys(BASIC_1, progress);
            case BASIC_2 -> evalKeys(BASIC_2, progress);
            case BASIC_3 -> evalKeys(BASIC_3, progress);
            case Q_BUD -> evalKeys(Q_BUD, progress);
            case Q_ALLY -> evalKeys(Q_ALLY, progress);
            case Q_SELF -> evalKeys(Q_SELF, progress);
            case W_SEED -> evalKeys(W_SEED, progress);
            case EA_AIM -> {
                double sway = Math.sin(time * 0.20) * 0.012;
                Pose target = new Pose(EA_AIM_POSE.grip().add(0, sway, 0), EA_AIM_POSE.axis(), EA_AIM_POSE.roll() + sway * 1.5);
                yield IDLE.toward(target, progress);
            }
            case EA_CAST -> evalKeys(EA_CAST, progress);
            case EB_ALLY -> evalKeys(EB_ALLY, progress);
            case EB_SELF -> evalKeys(EB_SELF, progress);
            case EB_TETHER -> {
                double drift = Math.sin(time * 0.18) * 0.014;
                Pose target = new Pose(EB_TETHER_POSE.grip().add(drift * 0.6, drift, 0),
                        EB_TETHER_POSE.axis(), EB_TETHER_POSE.roll() + drift * 2.0);
                yield IDLE.toward(target, progress);
            }
            case RA_AIM -> {
                double lift = Math.sin(time * 0.24) * 0.016;
                Pose target = new Pose(RA_AIM_POSE.grip().add(0, lift, 0), RA_AIM_POSE.axis(), RA_AIM_POSE.roll() + lift * 2.0);
                yield IDLE.toward(target, progress);
            }
            case RA_CAST -> evalKeys(RA_CAST, progress);
            case RA_RECAST -> evalKeys(RA_RECAST, progress);
            case RB_CAST -> evalKeys(RB_CAST, progress);
        };
    }

    private static Pose evalKeys(Key[] keys, double progress) {
        double u = Math.clamp(progress, 0.0, 1.0);
        for (int i = 1; i < keys.length; i++) {
            if (u <= keys[i].t) {
                double span = Math.max(1e-6, keys[i].t - keys[i - 1].t);
                double f = (u - keys[i - 1].t) / span;
                double smooth = f * f * (3.0 - 2.0 * f);
                return keys[i - 1].pose.toward(keys[i].pose, smooth);
            }
        }
        return keys[keys.length - 1].pose;
    }

    /**
     * Converts a right-hand authored pose into a positive-determinant camera-space matrix.
     * Left-hand mirroring reflects translation X and conjugates rotation across the sagittal plane:
     * {@code (x, y, z, w) -> (x, -y, -z, w)}, preserving det(M) > 0 and exact bilateral symmetry.
     */
    public static Matrix4f toMatrix(Pose pose, boolean leftHand, float equipProgress) {
        double drop = -0.44 * Math.clamp(equipProgress, 0.0f, 1.0f);
        Vec3 g = pose.grip();
        Vec3 dir = pose.axis().normalize();
        Quaternionf q = new Quaternionf().rotationTo(0f, 1f, 0f, (float) dir.x, (float) dir.y, (float) dir.z)
                .rotateY((float) pose.roll());
        float gx = (float) g.x;
        float gy = (float) (g.y + drop);
        float gz = (float) g.z;
        if (leftHand) {
            gx = -gx;
            q.set(q.x, -q.y, -q.z, q.w);
        }
        return new Matrix4f()
                .translation(gx, gy, gz)
                .rotate(q)
                .scale(STAFF_SCALE);
    }
}
