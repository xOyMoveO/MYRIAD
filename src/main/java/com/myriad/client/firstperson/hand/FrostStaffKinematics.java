package com.myriad.client.firstperson.hand;

import com.myriad.client.firstperson.hand.FrostStaffPoseTracker.Snapshot;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pure render-free camera-space 6-DOF kinematics for Hanze's Shuangbing frost staff
 * ({@code shuangbing}, model y = [-8.56..30.77], grip origin at y=0, crystal crown y=+0.88..+1.42).
 *
 * <p>All poses are authored for right-hand wield (+X right, +Y up, -Z forward) with an exact
 * positive-determinant sagittal left-hand mirror ({@code x -> -x}, {@code q -> (x, -y, -z, w)}).
 */
public final class FrostStaffKinematics {
    public static final float STAFF_SCALE = 0.72f;
    /** Local staff-model coordinates of the glacial crown center and tip (in block units before scale). */
    public static final float CROWN_LOCAL_Y = 1.06f;
    public static final float TIP_LOCAL_Y = 1.38f;
    public static final float BUTT_LOCAL_Y = -0.96f;

    public record StaffPose(
            Vec3 grip,
            Vec3 axis,
            double roll,
            float crownGlow,
            float trailIntensity,
            int trailColor) {

        StaffPose lerp(StaffPose to, double w) {
            double t = Math.clamp(w, 0.0, 1.0);
            Vec3 a0 = axis.normalize();
            Vec3 a1 = to.axis.normalize();
            // Explicit shaft-axis interpolation (never raw slerp) so low transitions stay below crosshair.
            Vec3 a = a0.lerp(a1, t);
            if (a.lengthSqr() < 1e-8) a = a1;
            return new StaffPose(
                    grip.lerp(to.grip, t),
                    a.normalize(),
                    roll + (to.roll - roll) * t,
                    (float) (crownGlow + (to.crownGlow - crownGlow) * t),
                    (float) (trailIntensity + (to.trailIntensity - trailIntensity) * t),
                    t < 0.5 ? trailColor : to.trailColor);
        }
    }

    public record SolvedFrame(
            Matrix4f staffMatrix,
            Vec3 crownCameraPos,
            Vec3 tipCameraPos,
            Vec3 gripCameraPos,
            float crownGlow,
            float trailIntensity,
            int trailColor,
            double inspectProgress) {}

    private static final int COL_FROST = 0x9DE4FF;
    private static final int COL_DEEP = 0x5EC4FF;
    private static final int COL_LANCE = 0xD8F8FF;
    private static final int COL_AURORA = 0x8CAEFF;

    // 1. Regal poised idle: gently angled outward-forward to show the twin crystal crown facets cleanly off-center.
    public static final StaffPose IDLE = pose(0.57, -0.58, -1.06, 0.24, 0.90, -0.36, -0.26, 0.18f, 0f, COL_FROST);

    // 2. Swept-back brisk sprint: staff slanted diagonally down-back along outer right hip, wide open sightline.
    public static final StaffPose SPRINT = pose(0.72, -0.78, -0.92, 0.58, 0.42, 0.70, -0.66, 0.10f, 0f, COL_FROST);

    private FrostStaffKinematics() {}

    private static StaffPose pose(double gx, double gy, double gz,
                                  double ax, double ay, double az,
                                  double roll, float glow, float trail, int col) {
        return new StaffPose(new Vec3(gx, gy, gz), new Vec3(ax, ay, az).normalize(), roll, glow, trail, col);
    }

    public static double smooth(double u) {
        double t = Math.clamp(u, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    public static double snapOut(double u) {
        double t = Math.clamp(u, 0.0, 1.0);
        double inv = 1.0 - t;
        return 1.0 - inv * inv * inv;
    }

    public static double bell(double u, double peak) {
        double t = Math.clamp(u, 0.0, 1.0);
        if (t <= peak) return smooth(t / Math.max(1e-4, peak));
        return 1.0 - smooth((t - peak) / Math.max(1e-4, 1.0 - peak));
    }

    /** Evaluates the right-hand authored staff pose from a read-only tracker snapshot. */
    public static StaffPose evaluatePose(Snapshot snap, boolean reducedMotion) {
        double t = snap.clockTicks();
        double breathe = reducedMotion ? 0.0 : Math.sin(t * 0.075) * 0.011 * snap.microWeight();
        double sway = reducedMotion ? 0.0 : Math.cos(t * 0.048) * 0.008 * snap.microWeight();

        StaffPose idleBreath = new StaffPose(
                IDLE.grip().add(sway, breathe, 0.0),
                IDLE.axis().add(sway * 0.4, 0.0, -breathe * 0.4).normalize(),
                IDLE.roll() + sway * 0.6,
                IDLE.crownGlow(), 0f, COL_FROST);

        float sprintBob = reducedMotion ? 0f : (float) Math.sin(snap.walkPos() * 0.6662) * 0.028f * snap.sprintBlend();
        StaffPose sprintPose = new StaffPose(
                SPRINT.grip().add(sprintBob * 0.45, Math.abs(sprintBob) * 0.55, sprintBob * 0.35),
                SPRINT.axis().add(sprintBob * 0.25, 0.0, -sprintBob * 0.20).normalize(),
                SPRINT.roll() + sprintBob * 1.4,
                SPRINT.crownGlow(), 0f, COL_FROST);

        StaffPose base = idleBreath.lerp(sprintPose, snap.sprintBlend());

        if (snap.move() != null && snap.actionProgress() >= 0.0 && snap.actionProgress() < 1.0) {
            StaffPose active = evaluateMove(base, snap.move(), snap.actionProgress(),
                    snap.chargeProgress(), snap.clockTicks(), reducedMotion);
            if (snap.hitStopPulse() > 1e-4 && !reducedMotion) {
                double vib = Math.sin(snap.clockTicks() * 11.5) * 0.014 * snap.hitStopPulse();
                double kick = 0.032 * snap.hitStopPulse();
                active = new StaffPose(
                        active.grip().add(vib, -kick * 0.45, kick),
                        active.axis(),
                        active.roll() + vib * 2.2,
                        Math.min(1.0f, active.crownGlow() + 0.35f * (float) snap.hitStopPulse()),
                        Math.min(1.0f, active.trailIntensity() + 0.25f * (float) snap.hitStopPulse()),
                        active.trailColor());
            }
            return active;
        }

        if (snap.inspectProgress() >= 0.0 && snap.inspectProgress() < 1.0) {
            return evaluateInspect(base, snap.inspectProgress());
        }

        return base;
    }

    private static StaffPose evaluateMove(
            StaffPose base, Move move, double p, double chargeProg, double clock, boolean reduced) {
        return switch (move) {
            // Basic 1: crisp forward frost-point jab.
            case FIRST -> threeBeat(base,
                    pose(0.64, -0.62, -0.94, 0.30, 0.88, -0.37, -0.34, 0.45f, 0.25f, COL_FROST),
                    pose(0.42, -0.56, -1.44, -0.06, 0.36, -0.93, 0.18, 0.88f, 0.75f, COL_FROST),
                    pose(0.48, -0.58, -1.24, 0.08, 0.60, -0.80, -0.02, 0.42f, 0.28f, COL_FROST),
                    p, 0.13, 0.30, 0.62);

            // Basic 2: graceful diagonal frost sweep from outer-right across lower-front.
            case SECOND -> threeBeat(base,
                    pose(0.78, -0.52, -0.98, 0.58, 0.68, -0.45, -0.72, 0.48f, 0.32f, COL_FROST),
                    pose(0.36, -0.66, -1.36, -0.34, 0.50, -0.80, 0.52, 0.90f, 0.82f, COL_DEEP),
                    pose(0.46, -0.62, -1.20, -0.10, 0.70, -0.71, 0.18, 0.40f, 0.25f, COL_FROST),
                    p, 0.15, 0.34, 0.64);

            // Basic 3: stately high-lift downward frost pulse.
            case THIRD -> threeBeat(base,
                    pose(0.56, -0.38, -1.04, 0.14, 0.97, -0.20, -0.20, 0.62f, 0.38f, COL_LANCE),
                    pose(0.42, -0.76, -1.38, -0.02, 0.28, -0.96, 0.28, 0.96f, 0.86f, COL_LANCE),
                    pose(0.48, -0.68, -1.22, 0.10, 0.56, -0.82, 0.06, 0.46f, 0.30f, COL_FROST),
                    p, 0.16, 0.34, 0.66);

            // Q Shot 1: quick right-angle icicle snap.
            case NEEDLE -> threeBeat(base,
                    pose(0.64, -0.55, -0.98, 0.32, 0.82, -0.48, -0.34, 0.62f, 0.35f, COL_FROST),
                    pose(0.54, -0.52, -1.40, 0.18, 0.56, -0.81, -0.16, 0.92f, 0.80f, COL_FROST),
                    pose(0.56, -0.55, -1.22, 0.20, 0.70, -0.68, -0.20, 0.45f, 0.24f, COL_FROST),
                    p, 0.14, 0.32, 0.62);

            // Q Shot 2: crisp inward-left counter-snap.
            case BOUNDARY -> threeBeat(base,
                    pose(0.50, -0.54, -1.02, 0.04, 0.84, -0.54, 0.10, 0.65f, 0.38f, COL_DEEP),
                    pose(0.42, -0.56, -1.42, -0.14, 0.50, -0.85, 0.34, 0.94f, 0.84f, COL_DEEP),
                    pose(0.48, -0.58, -1.22, -0.02, 0.68, -0.73, 0.14, 0.45f, 0.24f, COL_FROST),
                    p, 0.14, 0.32, 0.62);

            // Q Heavy 3rd Icicle: deep drawback anticipation -> low-slung horizontal spear thrust.
            case CLEAVE -> threeBeat(base,
                    pose(0.72, -0.60, -0.82, 0.30, 0.54, -0.79, -0.52, 0.75f, 0.42f, COL_LANCE),
                    pose(0.38, -0.64, -1.54, -0.04, 0.18, -0.98, 0.54, 1.00f, 1.00f, COL_LANCE),
                    pose(0.44, -0.66, -1.32, 0.04, 0.36, -0.93, 0.30, 0.55f, 0.35f, COL_DEEP),
                    p, 0.20, 0.36, 0.68);

            // W Aim (Frost Wall selection): calm upright boundary measure.
            case LINE_READY -> {
                double enter = smooth(p / 0.22);
                double hover = reduced ? 0.0 : Math.sin(clock * 0.14) * 0.014;
                StaffPose target = pose(0.52, -0.52 + hover, -1.16, -0.06, 0.94, -0.34, 0.12, 0.62f, 0.18f, COL_FROST);
                yield base.lerp(target, enter);
            }

            // W Wall Raise: dip low then surge cleanly upright to raise the 5x3 geometric frost wall.
            case IAI_RISE -> threeBeat(base,
                    pose(0.48, -0.74, -1.04, -0.10, 0.74, -0.66, 0.16, 0.72f, 0.45f, COL_FROST),
                    pose(0.58, -0.38, -1.24, -0.22, 0.96, -0.16, 0.46, 1.00f, 0.95f, COL_LANCE),
                    pose(0.56, -0.44, -1.18, -0.16, 0.95, -0.26, 0.30, 0.62f, 0.38f, COL_FROST),
                    p, 0.18, 0.38, 0.70);

            // E-A Aim (Absolute Zero point selection): focused glacial lock.
            case MOON_READY -> {
                double enter = smooth(p / 0.22);
                double hover = reduced ? 0.0 : Math.sin(clock * 0.18) * 0.012;
                StaffPose target = pose(0.50, -0.58 + hover, -1.14, 0.08, 0.74, -0.67, -0.06, 0.68f, 0.22f, COL_DEEP);
                yield base.lerp(target, enter);
            }

            // E-A Absolute Zero 17t windup hold: progressive inward compression + crystalline tremor.
            case IAI_GUARD -> {
                double enter = smooth(p / 0.22);
                double c = smooth(chargeProg);
                double tremor = reduced ? 0.0 : Math.sin(clock * 2.4) * (0.005 + 0.013 * c);
                StaffPose start = pose(0.52, -0.56, -1.12, 0.06, 0.80, -0.60, -0.04, 0.68f, 0.24f, COL_DEEP);
                StaffPose peak = pose(0.36 + tremor, -0.66 - 0.03 * c, -1.22,
                        -0.24 + tremor * 2.0, 0.58, -0.78, 0.42, 1.00f, 0.72f, COL_LANCE);
                yield base.lerp(start.lerp(peak, c), enter);
            }

            // E-A Absolute Zero release: instant sovereign drop -> heavy vertical ground-slam plant!
            case FINAL -> threeBeat(base,
                    pose(0.42, -0.40, -1.16, -0.08, 0.96, -0.27, 0.24, 0.96f, 0.74f, COL_LANCE),
                    pose(0.42, -0.88, -1.44, -0.04, 0.92, -0.39, -0.18, 1.00f, 1.00f, COL_LANCE),
                    pose(0.44, -0.78, -1.34, -0.02, 0.93, -0.36, -0.10, 0.68f, 0.42f, COL_DEEP),
                    p, 0.09, 0.22, 0.68);

            // E-B Glacier Lance: deep shoulder draw -> full horizontal piercing spear thrust!
            case PURSUE -> threeBeat(base,
                    pose(0.74, -0.62, -0.78, 0.18, 0.22, -0.96, -0.34, 0.78f, 0.45f, COL_LANCE),
                    pose(0.34, -0.56, -1.62, -0.02, 0.14, -0.99, -0.52, 1.00f, 1.00f, COL_LANCE),
                    pose(0.44, -0.58, -1.32, 0.06, 0.34, -0.94, -0.24, 0.56f, 0.36f, COL_DEEP),
                    p, 0.20, 0.34, 0.68);

            // U-A Aim (Frozen Expanse blizzard selection): elevated panoramic command.
            case FOLLOW_READY -> {
                double enter = smooth(p / 0.24);
                double hover = reduced ? 0.0 : Math.sin(clock * 0.15) * 0.015;
                StaffPose target = pose(0.62, -0.56 + hover, -1.08, 0.36, 0.70, -0.62, -0.24, 0.74f, 0.28f, COL_AURORA);
                yield base.lerp(target, enter);
            }

            // U-A Frozen Expanse cast: grand sweeping arc carving the 7b blizzard ring.
            case IAI_SWEEP -> threeBeat(base,
                    pose(0.36, -0.52, -1.16, -0.34, 0.70, -0.62, 0.52, 0.88f, 0.65f, COL_AURORA),
                    pose(0.76, -0.56, -1.28, 0.56, 0.54, -0.63, -0.62, 1.00f, 1.00f, COL_AURORA),
                    pose(0.70, -0.58, -1.16, 0.44, 0.68, -0.58, -0.38, 0.64f, 0.42f, COL_FROST),
                    p, 0.18, 0.44, 0.72);

            // U-A Frozen Expanse recast detonation: sharp upward-inward snap-shatter!
            case RECAST_LIFT -> threeBeat(base,
                    pose(0.46, -0.76, -1.30, 0.02, 0.48, -0.88, 0.26, 0.88f, 0.58f, COL_LANCE),
                    pose(0.66, -0.30, -1.04, 0.34, 0.92, -0.18, -0.58, 1.00f, 1.00f, COL_AURORA),
                    pose(0.62, -0.40, -1.08, 0.26, 0.91, -0.31, -0.36, 0.62f, 0.36f, COL_FROST),
                    p, 0.14, 0.30, 0.68);

            // U-B Winter Bastion: sovereign high lift then broad anchoring sweep raising the curved crystal fortress.
            case DOME -> threeBeat(base,
                    pose(0.38, -0.40, -1.14, -0.18, 0.95, -0.26, 0.32, 0.92f, 0.65f, COL_LANCE),
                    pose(0.78, -0.40, -1.28, 0.40, 0.84, -0.36, -0.52, 1.00f, 1.00f, COL_LANCE),
                    pose(0.70, -0.48, -1.22, 0.30, 0.87, -0.38, -0.34, 0.68f, 0.42f, COL_FROST),
                    p, 0.18, 0.38, 0.72);

            default -> base;
        };
    }

    /**
     * 4-beat 「凝霜 · 倾杖落雪」 weapon inspect (72 ticks):
     *   Beat 1 (0.00..0.18): Bring the sculpted twin-wing crystal crown closer into the lower-right
     *                        hero frame at a graceful diagonal tilt (clear of crosshair!).
     *   Beat 2 (0.18..0.54): Slow crystalline rotation inspecting both facets while live-linked
     *                        hexagonal frost petals & drifting snow orbit the crown.
     *   Beat 3 (0.54..0.72): Crisp 360-deg axial baton flourish.
     *   Beat 4 (0.72..1.00): Crisp double frost-floor tap-plant and smooth return to idle.
     */
    private static StaffPose evaluateInspect(StaffPose base, double u) {
        StaffPose k1 = pose(0.58, -0.60, -0.84, -0.14, 0.82, -0.55, 0.36, 0.68f, 0.18f, COL_FROST);
        StaffPose k2 = pose(0.56, -0.58, -0.82, -0.20, 0.78, -0.59, 1.80, 0.98f, 0.38f, COL_LANCE);
        StaffPose k3 = pose(0.58, -0.56, -0.92, 0.04, 0.88, -0.47, 4.98, 0.84f, 0.54f, COL_FROST);
        StaffPose tap1 = pose(0.54, -0.72, -1.04, 0.14, 0.96, -0.24, 6.02, 0.74f, 0.22f, COL_LANCE);
        StaffPose lift = pose(0.55, -0.56, -1.05, 0.18, 0.93, -0.31, 6.02, 0.42f, 0.10f, COL_FROST);
        StaffPose tap2 = pose(0.55, -0.69, -1.05, 0.16, 0.95, -0.26, 6.02, 0.62f, 0.16f, COL_FROST);
        StaffPose end = new StaffPose(base.grip(), base.axis(), base.roll() + Math.PI * 2.0,
                base.crownGlow(), 0f, COL_FROST);

        if (u < 0.18) return base.lerp(k1, smooth(u / 0.18));
        if (u < 0.54) return k1.lerp(k2, smooth((u - 0.18) / 0.36));
        if (u < 0.72) return k2.lerp(k3, smooth((u - 0.54) / 0.18));
        if (u < 0.79) return k3.lerp(tap1, snapOut((u - 0.72) / 0.07));
        if (u < 0.85) return tap1.lerp(lift, smooth((u - 0.79) / 0.06));
        if (u < 0.91) return lift.lerp(tap2, snapOut((u - 0.85) / 0.06));
        return tap2.lerp(end, smooth((u - 0.91) / 0.09));
    }

    private static StaffPose threeBeat(StaffPose base, StaffPose ready, StaffPose beat, StaffPose follow,
                                       double p, double tReady, double tBeat, double tFollow) {
        if (p <= tReady) {
            return base.lerp(ready, smooth(p / Math.max(1e-4, tReady)));
        }
        if (p <= tBeat) {
            return ready.lerp(beat, snapOut((p - tReady) / Math.max(1e-4, tBeat - tReady)));
        }
        if (p <= tFollow) {
            return beat.lerp(follow, smooth((p - tBeat) / Math.max(1e-4, tFollow - tBeat)));
        }
        return follow.lerp(base, smooth((p - tFollow) / Math.max(1e-4, 1.0 - tFollow)));
    }

    /**
     * Solves camera-space transform matrix and key landmarks for right or left main hand.
     * Left-hand mirror preserves positive determinant ({@code det > 0}) and exact sagittal symmetry.
     */
    public static SolvedFrame solve(Snapshot snap, boolean leftHand, float equipProgress, boolean reducedMotion) {
        StaffPose p = evaluatePose(snap, reducedMotion);
        float equipDrop = snap.active() ? 0f : -0.48f * Math.clamp(equipProgress, 0f, 1f);

        Vec3 gripR = new Vec3(p.grip().x, p.grip().y + equipDrop, p.grip().z);
        Vec3 axisR = p.axis().normalize();

        // Build right-hand orientation rotating model +Y onto axisR, then axial roll.
        Quaternionf qR = new Quaternionf()
                .rotationTo(0f, 1f, 0f, (float) axisR.x, (float) axisR.y, (float) axisR.z)
                .rotateY((float) p.roll());

        Vector3f pos = leftHand
                ? new Vector3f((float) -gripR.x, (float) gripR.y, (float) gripR.z)
                : new Vector3f((float) gripR.x, (float) gripR.y, (float) gripR.z);

        // Exact positive-scale sagittal mirror: (x, y, z, w) -> (x, -y, -z, w).
        Quaternionf rot = leftHand
                ? new Quaternionf(qR.x, -qR.y, -qR.z, qR.w).normalize()
                : qR.normalize();

        Matrix4f mat = new Matrix4f()
                .translation(pos)
                .rotate(rot)
                .scale(STAFF_SCALE);

        Vector3f crownF = mat.transformPosition(new Vector3f(0f, CROWN_LOCAL_Y, 0f));
        Vector3f tipF = mat.transformPosition(new Vector3f(0f, TIP_LOCAL_Y, 0f));
        Vector3f gripF = mat.getTranslation(new Vector3f());

        return new SolvedFrame(
                mat,
                new Vec3(crownF.x, crownF.y, crownF.z),
                new Vec3(tipF.x, tipF.y, tipF.z),
                new Vec3(gripF.x, gripF.y, gripF.z),
                p.crownGlow(),
                p.trailIntensity(),
                p.trailColor(),
                snap.inspectProgress());
    }
}
