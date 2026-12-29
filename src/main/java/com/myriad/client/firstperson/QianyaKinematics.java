package com.myriad.client.firstperson;

import com.myriad.network.payload.WeaponPosePayload.Move;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pure camera-space first-person kinematics for Yinzhe's living chitin jaws Qianya (千牙),
 * free of client render classes so 30/60/120 fps GameTests can assert invariants directly.
 * Right-hand authored in camera space (+X right, +Y up, -Z forward); left-hand uses exact
 * positive-scale sagittal mirroring (x -> -x, q -> (x, -y, -z, w)).
 */
public final class QianyaKinematics {
    public record Pose(double tx, double ty, double tz, double yaw, double roll, double pitch) {
        public static final Pose ZERO = new Pose(0, 0, 0, 0, 0, 0);

        public Pose lerp(Pose to, double k) {
            return new Pose(
                    tx + (to.tx - tx) * k,
                    ty + (to.ty - ty) * k,
                    tz + (to.tz - tz) * k,
                    yaw + (to.yaw - yaw) * k,
                    roll + (to.roll - roll) * k,
                    pitch + (to.pitch - pitch) * k);
        }

        public Pose add(Pose other, double weight) {
            return new Pose(
                    tx + other.tx * weight,
                    ty + other.ty * weight,
                    tz + other.tz * weight,
                    yaw + other.yaw * weight,
                    roll + other.roll * weight,
                    pitch + other.pitch * weight);
        }
    }

    public record Sample(Vector3f grip, Quaternionf rotation, float scale) {}

    public record InspectBug(Vector3f localOffset, float yawRad, float pitchRad, float rollRad, float scale, boolean visible) {}

    // Right-hand chitin claw-arm ready anchor: extends organically out of the lower-right forearm corner
    // (cuff seated toward camera edge, serrated jaws reaching forward-inward) while keeping crosshair clear.
    public static final double IDLE_X = 0.44;
    public static final double IDLE_Y = -0.48;
    public static final double IDLE_Z = -0.76;
    public static final double IDLE_YAW = -0.34;
    public static final double IDLE_ROLL = 0.18;
    public static final double IDLE_PITCH = -1.04;

    // Transformed (yz_form / R2 Hive) crouched aggressive ready delta.
    public static final Pose FORM_IDLE_DELTA = new Pose(0.025, -0.025, -0.045, -0.09, -0.10, -0.09);

    // Sprint low-sweep carry: weapon tucked low and swept backward-right outside peripheral view.
    public static final Pose SPRINT_DELTA = new Pose(0.11, -0.12, -0.05, -0.48, -0.46, -0.34);

    private QianyaKinematics() {}

    public static double smooth(double v) {
        v = Math.clamp(v, 0.0, 1.0);
        return v * v * (3.0 - 2.0 * v);
    }

    public static double bell(double t, double peak) {
        if (t <= 0.0 || t >= 1.0) return 0.0;
        return t < peak ? smooth(t / peak) : 1.0 - smooth((t - peak) / (1.0 - peak));
    }

    public static double snapOut(double v) {
        v = Math.clamp(v, 0.0, 1.0);
        double inv = 1.0 - v;
        return 1.0 - inv * inv * inv;
    }

    /**
     * Evaluates the 6-DOF delta for any Qianya attack or skill move at normalized progress {@code t in [0,1]}.
     */
    public static Pose sampleMove(Move move, double t) {
        if (move == null || t <= 0.0 || t >= 1.0) return Pose.ZERO;
        double contact = switch (move) {
            case THIRD, NEEDLE -> 0.24;
            case FINAL, CLEAVE, LINE, BOUNDARY -> 0.30;
            case CLEAVE_READY, LINE_READY, FOLLOW_READY, RECAST_LIFT, DOME -> 0.55;
            default -> 0.26;
        };
        double wind = bell(Math.clamp(t / (contact * 1.05), 0.0, 1.0), 0.48);
        double slashRise = snapOut((t - contact * 0.34) / (contact * 0.66));
        double slashHold = 1.0 - smooth((t - 0.64) / 0.36);
        double strike = slashRise * slashHold;

        return switch (move) {
            // 1st hit: right-high shoulder draw -> diagonal down-left chitin cleave
            case FIRST -> new Pose(
                    0.18 * wind - 0.50 * strike,
                    0.10 * wind - 0.14 * strike,
                    0.08 * wind - 0.22 * strike,
                    -0.54 * wind + 1.48 * strike,
                    -0.44 * wind + 1.12 * strike,
                    0.16 * wind - 0.24 * strike);
            // 2nd hit: low-left backhand drop -> sweeping upper-right cross-upcut
            case SECOND -> new Pose(
                    -0.36 * wind + 0.24 * strike,
                    -0.20 * wind + 0.26 * strike,
                    0.05 * wind - 0.20 * strike,
                    0.86 * wind - 0.94 * strike,
                    0.84 * wind - 1.06 * strike,
                    -0.16 * wind + 0.28 * strike);
            // 3rd hit: coiled pull-back -> deep forward fang drilling thrust
            case THIRD -> new Pose(
                    0.06 * wind - 0.18 * strike,
                    -0.05 * wind + 0.03 * strike,
                    0.18 * wind - 0.54 * strike,
                    -0.20 * wind + 0.42 * strike,
                    -0.14 * wind + 0.48 * strike,
                    0.12 * wind - 0.66 * strike);
            // 4th hit: high raised open jaws -> heavy snapping predator bite down-forward
            case FINAL -> new Pose(
                    0.12 * wind - 0.28 * strike,
                    0.28 * wind - 0.26 * strike,
                    0.10 * wind - 0.42 * strike,
                    -0.28 * wind + 0.84 * strike,
                    -0.32 * wind + 0.78 * strike,
                    0.46 * wind - 1.02 * strike);
            // Q1 Rend windup: wide outer-right draw
            case CLEAVE_READY -> new Pose(
                    0.26 * wind, 0.14 * wind, 0.14 * wind,
                    -0.74 * wind, -0.58 * wind, 0.22 * wind);
            // Q1 Rend wide horizontal chitin sweep
            case CLEAVE -> new Pose(
                    0.22 * wind - 0.60 * strike,
                    0.10 * wind - 0.14 * strike,
                    0.12 * wind - 0.26 * strike,
                    -0.68 * wind + 1.82 * strike,
                    -0.54 * wind + 1.32 * strike,
                    0.18 * wind - 0.26 * strike);
            // Q2 Rend lunge thrust: deep piercing skewer
            case NEEDLE -> new Pose(
                    0.08 * wind - 0.20 * strike,
                    -0.06 * wind + 0.04 * strike,
                    0.18 * wind - 0.56 * strike,
                    -0.22 * wind + 0.48 * strike,
                    -0.18 * wind + 0.54 * strike,
                    0.12 * wind - 0.74 * strike);
            // W Command hold charge: tight inward coil with silk tension
            case FOLLOW_READY -> {
                double hold = smooth(Math.min(1.0, t * 2.4)) * (1.0 - 0.25 * smooth((t - 0.82) / 0.18));
                yield new Pose(
                        -0.12 * hold, 0.14 * hold, 0.06 * hold,
                        0.40 * hold, 0.44 * hold, 0.26 * hold);
            }
            // W Command hold-hook: whip cast forward -> forceful inward yank back
            case PURSUE -> {
                double cast = bell(Math.clamp(t / 0.46, 0.0, 1.0), 0.45);
                double yank = bell(Math.clamp((t - 0.34) / 0.66, 0.0, 1.0), 0.34);
                yield new Pose(
                        -0.16 * cast + 0.22 * yank,
                        0.04 * cast + 0.18 * yank,
                        -0.44 * cast + 0.24 * yank,
                        0.36 * cast - 0.58 * yank,
                        0.32 * cast - 0.54 * yank,
                        -0.54 * cast + 0.42 * yank);
            }
            // W Command quick drain / Mother-Gu transfer: crisp wrist spiral draw-in
            case ECHO -> new Pose(
                    -0.22 * wind + 0.18 * strike,
                    -0.10 * wind + 0.20 * strike,
                    -0.16 * wind + 0.20 * strike,
                    0.62 * wind - 0.70 * strike,
                    0.56 * wind - 0.74 * strike,
                    -0.12 * wind + 0.32 * strike);
            // E1 Pounce: crouched predatory lunge slash
            case STEP -> new Pose(
                    0.16 * wind - 0.32 * strike,
                    -0.15 * wind - 0.15 * strike,
                    0.10 * wind - 0.42 * strike,
                    -0.36 * wind + 0.72 * strike,
                    -0.28 * wind + 0.64 * strike,
                    -0.18 * wind - 0.46 * strike);
            // E2 Molt: horizontal cross-chest carapace guard brace
            case DOME -> new Pose(
                    -0.26 * strike, 0.16 * strike, -0.06 * strike,
                    0.80 * strike, 0.92 * strike, 0.24 * strike);
            // E2 Molt shatter/cleanse: burst outward flick
            case CLOSE_FIELD -> new Pose(
                    -0.20 * wind + 0.26 * strike,
                    0.10 * wind - 0.06 * strike,
                    -0.06 * wind - 0.20 * strike,
                    0.58 * wind - 0.92 * strike,
                    0.64 * wind - 0.88 * strike,
                    0.18 * wind - 0.30 * strike);
            // R1 Devour windup: clenched vertical ritual gather
            case LINE_READY -> new Pose(
                    -0.14 * wind, 0.22 * wind, -0.08 * wind,
                    0.42 * wind, 0.36 * wind, 0.38 * wind);
            // R1 Devour rupture: explosive forward jaw rend
            case LINE -> new Pose(
                    -0.14 * wind + 0.14 * strike,
                    0.24 * wind - 0.30 * strike,
                    -0.08 * wind - 0.38 * strike,
                    0.40 * wind + 0.88 * strike,
                    0.34 * wind - 0.84 * strike,
                    0.36 * wind - 0.92 * strike);
            // R2 Sovereign Hive windup: high ceremonial invocation raise
            case RECAST_LIFT -> new Pose(
                    -0.08 * wind, 0.26 * wind, -0.04 * wind,
                    0.32 * wind, -0.22 * wind, 0.50 * wind);
            // R2 Sovereign Hive eruption: roaring open-jaw slam down into full metamorphosis
            case BOUNDARY -> new Pose(
                    0.10 * wind - 0.22 * strike,
                    0.26 * wind - 0.28 * strike,
                    0.06 * wind - 0.34 * strike,
                    -0.24 * wind + 0.70 * strike,
                    -0.30 * wind + 0.64 * strike,
                    0.46 * wind - 0.84 * strike);
            default -> Pose.ZERO;
        };
    }

    /**
     * 4-beat living-chitin inspect choreography (76 ticks) kept cleanly below crosshair:
     * 1) Tilt blade inward-low to showcase violet-gold carapace ridges.
     * 2) Snap jaws open (qianya_open) facing camera with subtle jaw-click tremor.
     * 3) Emerald-violet baby Gu beetle crawls cleanly out of the open maw and flutters in front.
     * 4) Beetle hops back inside, jaws snap closed, smooth return to predator ready.
     */
    public static Pose sampleInspect(double u, boolean reduced) {
        if (u <= 0.0 || u >= 1.0) return Pose.ZERO;
        double lift = smooth(Math.min(1.0, u / 0.16)) * (1.0 - smooth((u - 0.82) / 0.18));
        // Present the open maw & emerald eye nearly face-on in lower-right foreground, well clear of crosshair.
        double turn = Math.sin(Math.PI * Math.clamp((u - 0.14) / 0.70, 0.0, 1.0));
        double jawClick = reduced ? 0.0 : (bell((u - 0.16) / 0.10, 0.5) - bell((u - 0.78) / 0.10, 0.5)) * 0.06;
        return new Pose(
                -0.21 * lift,
                0.08 * lift + 0.02 * turn,
                -0.12 * lift,
                0.38 * lift + 0.10 * turn,
                -0.34 * lift - 0.10 * turn + jawClick,
                0.56 * lift + 0.12 * turn);
    }

    /**
     * Evaluates the inspecting baby Gu beetle's local transform in Qianya item space so it emerges
     * unmistakably from the open jaw channel (+Y centered between jaws, +Z toward camera).
     */
    public static InspectBug sampleInspectBug(double u, boolean reduced) {
        if (u <= 0.22 || u >= 0.82) {
            return new InspectBug(new Vector3f(), 0f, 0f, 0f, 0f, false);
        }
        double crawlU = (u - 0.22) / 0.60;
        double emerge = smooth(Math.min(1.0, crawlU / 0.22)) * (1.0 - smooth((crawlU - 0.78) / 0.22));
        // Climb into the heart of the open jaw cradle (local Y: 0.30 -> 0.68) and hover proudly out front (+Z: 0.16 -> 0.28).
        double climb = Math.sin(Math.PI * Math.clamp(crawlU, 0.0, 1.0));
        double flutter = reduced ? 0.0 : Math.sin(crawlU * Math.PI * 14.0);
        float x = (float) (flutter * 0.028 * emerge);
        float y = (float) (0.30 + 0.38 * climb + (reduced ? 0.0 : Math.cos(crawlU * Math.PI * 7.0) * 0.018 * emerge));
        float z = (float) (0.16 + 0.12 * emerge);
        float yaw = (float) (flutter * 0.22);
        float pitch = (float) (-0.20 * emerge);
        float roll = (float) (flutter * 0.18);
        float scale = (float) (1.06 * Math.min(1.0, emerge * 1.65));
        return new InspectBug(new Vector3f(x, y, z), yaw, pitch, roll, scale, scale > 0.02f);
    }

    /**
     * Composes a complete right- or left-handed camera-space sample for rendering or objective tests.
     */
    public static Sample compose(Pose delta, double sprintWeight, double formWeight,
                                 double walkPhase, double inspectU, double vibe,
                                 double breath, double quiver, float motionScale, boolean leftHand) {
        Pose base = Pose.ZERO
                .add(FORM_IDLE_DELTA, formWeight * (1.0 - Math.min(1.0, sprintWeight * 0.5)))
                .add(SPRINT_DELTA, sprintWeight);
        double sprintBobX = sprintWeight * Math.cos(walkPhase) * 0.026 * motionScale;
        double sprintBobY = sprintWeight * Math.abs(Math.sin(walkPhase)) * 0.028 * motionScale;

        float tx = (float) (IDLE_X + base.tx + delta.tx * motionScale + sprintBobX + quiver);
        float ty = (float) (IDLE_Y + base.ty + delta.ty * motionScale - sprintBobY + breath);
        float tz = (float) (IDLE_Z + base.tz + delta.tz * motionScale);
        Quaternionf rot = new Quaternionf()
                .rotateY((float) (IDLE_YAW + base.yaw + delta.yaw * motionScale))
                .rotateZ((float) (IDLE_ROLL + base.roll + delta.roll * motionScale + vibe))
                .rotateX((float) (IDLE_PITCH + base.pitch + delta.pitch * motionScale));
        if (leftHand) {
            tx = -tx;
            rot.set(rot.x, -rot.y, -rot.z, rot.w);
        }
        double inspEnv = (inspectU > 0.0 && inspectU < 1.0) ? bell(inspectU, 0.50) : 0.0;
        float scale = (float) ((0.68 + 0.07 * formWeight) - 0.06 * inspEnv);
        return new Sample(new Vector3f(tx, ty, tz), rot, scale);
    }

    /** Deterministic single-move pose sampler for 30/60/120 fps gate assertions. */
    public static Sample sampleMovePose(Move move, double t, boolean leftHand) {
        return compose(sampleMove(move, t), 0.0, 0.0, 0.0, -1.0, 0.0, 0.0, 0.0, 1.0f, leftHand);
    }

    /** Deterministic sprint pose sampler for quantitative tests. */
    public static Sample sampleSprintPose(double walkPhase, boolean leftHand) {
        return compose(Pose.ZERO, 1.0, 0.0, walkPhase, -1.0, 0.0, 0.0, 0.0, 1.0f, leftHand);
    }

    /** Deterministic inspect pose sampler for quantitative tests. */
    public static Sample sampleInspectPose(double u, boolean leftHand) {
        return compose(sampleInspect(u, false), 0.0, 0.0, 0.0, u, 0.0, 0.0, 0.0, 1.0f, leftHand);
    }
}
