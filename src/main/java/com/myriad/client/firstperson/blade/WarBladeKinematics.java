package com.myriad.client.firstperson.blade;

import com.myriad.client.firstperson.blade.WarBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.WarBladePoseTracker.Snapshot;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * ADR 0009 armless 6-DOF first-person kinematics for Chixiao (破军·赤霄 / {@code chixiao_blade}).
 *
 * <p>Model geometry (origin 8,8,8): wrapped grip centred at {@code (0, 0, 0)}, pommel ring down to
 * {@code y = -0.464}, crossguard at {@code y ≈ +0.30}, broad silver cutting edge on {@code +X},
 * copper-locked valor spine on {@code -X}, tip at {@code y = +1.474}.
 *
 * <p>All poses are authored in right-hand camera space (+X right, +Y up, -Z forward) and mirrored
 * bilaterally across the sagittal plane with strictly positive determinant for left main hand.
 * Low recoveries explicitly interpolate the blade shaft axis to keep the blade clear of the
 * central crosshair and near clipping plane.
 */
public final class WarBladeKinematics {
    public static final float DAO_SCALE = 0.77f * 1.18f;
    public static final float BLADE_TIP_Y = 1.474f;
    public static final float BLADE_BASE_Y = 0.30f;

    private static final Vec3 RIGHT = new Vec3(1, 0, 0);
    private static final Vec3 UP = new Vec3(0, 1, 0);

    public record Pose(Vec3 grip, Vec3 axis, double roll, double edgeLead, double trailIntensity) {
        public Pose toward(Pose to, double u) {
            double t = Math.clamp(u, 0.0, 1.0);
            Vec3 lerpedAxis = axis.lerp(to.axis, t);
            if (lerpedAxis.lengthSqr() < 1e-8) {
                lerpedAxis = new Vec3(0, 1, -0.2);
            }
            return new Pose(
                    grip.lerp(to.grip, t),
                    lerpedAxis.normalize(),
                    roll + (to.roll - roll) * t,
                    edgeLead + (to.edgeLead - edgeLead) * t,
                    trailIntensity + (to.trailIntensity - trailIntensity) * t);
        }
    }

    // Authoritative ready stance: heavy war-dao held upright-right, silver edge & spine locks crisp, crosshair wide open.
    public static final Pose IDLE = p(0.495, -0.525, -1.035, 0.16, 0.92, -0.36, -0.14, 0.0, 0.0);

    // Distinct low-drag battle sprint: heavy blade dropped and swept outward-down with aggressive vanguard carry.
    public static final Pose SPRINT = p(0.645, -0.785, -1.045, 0.50, 0.28, -0.82, -0.74, 0.0, 0.0);

    // Inspect 「点兵 · 逐格燃势」: cant blade to showcase spine copper_lock_0..3 -> lock-by-lock hold -> heavy downward heft test -> crisp settle.
    private record InspectKey(double t, Pose pose) {}

    private static final InspectKey[] INSPECT_KEYS = {
            new InspectKey(0.00, IDLE),
            new InspectKey(0.11, p(0.54, -0.58, -0.99, 0.24, 0.88, -0.41, -0.22, 0.0, 0.0)),
            new InspectKey(0.22, p(0.60, -0.46, -1.07, -0.12, 0.70, -0.70, 2.34, 0.0, 0.0)),
            new InspectKey(0.46, p(0.58, -0.44, -1.10, -0.16, 0.64, -0.75, 2.50, 0.0, 0.0)),
            new InspectKey(0.60, p(0.60, -0.46, -1.08, -0.08, 0.72, -0.69, 2.32, 0.0, 0.0)),
            new InspectKey(0.71, p(0.56, -0.74, -1.10, 0.16, 0.36, -0.92, -0.44, 0.0, 0.0)),
            new InspectKey(0.78, p(0.54, -0.79, -1.07, 0.18, 0.44, -0.88, -0.36, 0.0, 0.0)),
            new InspectKey(0.88, p(0.50, -0.45, -1.05, 0.18, 0.94, -0.29, -0.08, 0.0, 0.0)),
            new InspectKey(1.00, IDLE)
    };

    private WarBladeKinematics() {}

    /** Pure-math pose sampler shared by renderer, trail swept-sampler, and 30/60/120 fps checks. */
    public static Pose samplePose(Snapshot snap, boolean reduced) {
        double t = reduced ? 0.0 : snap.clockTicks();
        double unscaled = reduced ? 0.0 : snap.unscaledTicks();
        double breath = reduced ? 0.0 : Math.sin(t * 0.092);
        double warGod = snap.warGodWeight();

        // Idle + subtle heavy war-god readiness lift
        Pose ready = p(
                IDLE.grip.x + 0.014 * warGod + 0.004 * breath,
                IDLE.grip.y - 0.018 * warGod + 0.007 * breath,
                IDLE.grip.z - 0.016 * warGod,
                IDLE.axis.x + 0.04 * warGod,
                IDLE.axis.y - 0.04 * warGod,
                IDLE.axis.z - 0.04 * warGod,
                IDLE.roll - 0.06 * warGod + 0.015 * breath,
                0.0, 0.0);

        // Sprint with grounded heavy stride bob
        double stridePhase = reduced ? 0.0 : snap.walkPos() * 0.6662;
        double strideS = reduced ? 0.0 : Math.min(1.0, snap.walkSpeed());
        double bobX = Math.sin(stridePhase) * 0.036 * strideS;
        double bobY = -Math.abs(Math.cos(stridePhase)) * 0.042 * strideS;
        Pose sprint = p(
                SPRINT.grip.x + bobX,
                SPRINT.grip.y + bobY,
                SPRINT.grip.z + Math.cos(stridePhase) * 0.025 * strideS,
                SPRINT.axis.x + Math.sin(stridePhase) * 0.04 * strideS,
                SPRINT.axis.y + Math.cos(stridePhase * 2.0) * 0.03 * strideS,
                SPRINT.axis.z,
                SPRINT.roll + Math.sin(stridePhase) * 0.05 * strideS,
                0.0, 0.0);

        Pose base = ready.toward(sprint, smooth(snap.sprintWeight()));

        Pose out;
        if (snap.active()) {
            Pose cur = sampleAction(base, snap.action(), snap.actionProgress(), snap.leapProgress(), warGod, t, reduced);
            if (snap.blendAlpha() < 0.999) {
                Pose from = snap.previousAction() != Action.NONE
                        ? sampleAction(base, snap.previousAction(), snap.previousProgress(), snap.leapProgress(), warGod, t, reduced)
                        : base;
                cur = from.toward(cur, snap.blendAlpha());
            }
            out = cur;
        } else if (snap.inspectProgress() >= 0.0) {
            out = sampleInspect(snap.inspectProgress());
        } else if (snap.inspectCancelAlpha() < 0.999) {
            out = sampleInspect(snap.inspectCancelFromProgress()).toward(base, snap.inspectCancelAlpha());
        } else if (snap.previousAction() != Action.NONE && snap.blendAlpha() < 0.999) {
            Pose from = sampleAction(base, snap.previousAction(), snap.previousProgress(), snap.leapProgress(), warGod, t, reduced);
            out = from.toward(base, snap.blendAlpha());
        } else {
            out = base;
        }

        // Tactile high-frequency steel impact vibration during hit-stop (unscaled real time).
        if (!reduced && snap.hitStopWeight() > 0.01) {
            double vib = Math.sin(unscaled * 18.5) * 0.011 * snap.hitStopWeight();
            double kick = 0.024 * snap.hitStopWeight();
            out = new Pose(
                    out.grip.add(vib, -0.008 * snap.hitStopWeight(), kick),
                    out.axis,
                    out.roll + vib * 2.4,
                    out.edgeLead,
                    Math.min(1.0, out.trailIntensity + 0.35 * snap.hitStopWeight()));
        }
        return out;
    }

    private static Pose sampleAction(Pose base, Action action, double u, double leapProg,
                                     double warGod, double t, boolean reduced) {
        double wg = 1.0 + 0.14 * warGod;
        return switch (action) {
            case BASIC_1 -> {
                // Heavy high-right diagonal chop -> deep low-left follow-through -> low sweeping recovery (clears crosshair)
                Pose wind = p(0.68, -0.26, -1.16, 0.54, 0.74, -0.40, -0.20, 0.0, 0.15);
                Pose contact = p(0.42, -0.49, -1.07, -0.38, 0.50, -0.78, -0.68, 1.0, 1.0);
                Pose follow = p(-0.32 * wg, -0.79, -1.09, -0.88, 0.00, -0.48, -0.80, 0.80, 0.85);
                Pose low = p(-0.18, -0.87, -1.26, -0.64, -0.20, -0.74, -0.64, 0.0, 0.0);
                yield heavySlash(base, wind, contact, follow, low, u, 0.14, 0.32, 0.56);
            }
            case BASIC_2 -> {
                // Coiled low-left backhand draw -> rising diagonal counter-cleave -> outward high-right settle
                Pose wind = p(-0.30, -0.78, -1.10, -0.86, 0.02, -0.50, -0.78, 0.0, 0.15);
                Pose contact = p(0.08, -0.66, -1.12, -0.30, 0.16, -0.94, -0.66, 1.0, 1.0);
                Pose follow = p(0.68 * wg, -0.41, -1.07, 0.52, 0.72, -0.46, -0.74, 0.78, 0.85);
                Pose low = p(0.72, -0.74, -1.24, 0.54, 0.26, -0.80, -0.54, 0.0, 0.0);
                yield heavySlash(base, wind, contact, follow, low, u, 0.14, 0.32, 0.56);
            }
            case BASIC_3 -> {
                // Broad war-dao horizontal sweep across full arc (extra authority in War God form)
                Pose wind = p(0.72, -0.58, -1.20, 0.82, 0.14, -0.55, -0.44, 0.0, 0.20);
                Pose contact = p(0.34, -0.63, -1.17, -0.48, 0.08, -0.87, -0.62, 1.0, 1.0);
                Pose follow = p(-0.40 * wg, -0.68, -1.07, -0.91, 0.06, -0.41, -0.76, 0.82, 0.92);
                Pose low = p(-0.16, -0.86, -1.28, -0.60, -0.18, -0.78, -0.62, 0.0, 0.0);
                yield heavySlash(base, wind, contact, follow, low, u, 0.16, 0.34, 0.58);
            }
            case Q_WINDUP -> {
                // Mountain Cleave windup: lift blade high right-overhead with taut martial tremor
                double trem = reduced ? 0.0 : Math.sin(t * 2.4) * 0.012;
                Pose brace = p(0.60 + trem, -0.34, -0.92, 0.62, 0.72, -0.31, -0.78, 0.0, 0.25);
                yield base.toward(brace, smooth(Math.min(1.0, u / 0.35)));
            }
            case Q_CLEAVE -> {
                // Mountain Cleave release: ferocious diagonal-horizontal mountain-splitting slash
                Pose high = p(0.60, -0.34, -0.92, 0.62, 0.72, -0.31, -0.78, 0.0, 0.40);
                Pose contact = p(0.38, -0.44, -1.06, -0.30, 0.54, -0.79, -0.72, 1.0, 1.0);
                Pose follow = p(-0.34, -0.84, -1.14, -0.90, -0.02, -0.44, -0.74, 0.82, 0.90);
                Pose low = p(-0.14, -0.88, -1.26, -0.58, -0.22, -0.78, -0.64, 0.0, 0.0);
                yield releaseArc(high, contact, follow, low, base, u, 0.22, 0.48);
            }
            case W_DASH -> {
                // Soul Pursuit vanguard dash: lower heavy blade forward-canted so blade spine & silver edge stay dramatically visible
                double rush = reduced ? 0.0 : Math.sin(t * 1.9) * 0.016;
                Pose dash = p(0.56, -0.68 + rush, -1.04, -0.34, 0.26, -0.90, -0.86, 0.0, 0.55);
                yield base.toward(dash, smooth(Math.min(1.0, u / 0.24)));
            }
            case W_STOMP -> {
                // Soul Pursuit stomp finish: plant heavy downward-outward shock check -> crisp recovery
                Pose dash = p(0.56, -0.68, -1.04, -0.34, 0.26, -0.90, -0.86, 0.0, 0.45);
                Pose slam = p(0.58, -0.78, -1.08, 0.36, 0.44, -0.82, -0.54, 0.0, 0.70);
                Pose rebound = p(0.52, -0.56, -1.04, 0.26, 0.84, -0.48, -0.24, 0.0, 0.15);
                if (u < 0.32) yield dash.toward(slam, easeOutCubic(u / 0.32));
                if (u < 0.64) yield slam.toward(rebound, smooth((u - 0.32) / 0.32));
                yield rebound.toward(base, smooth((u - 0.64) / 0.36));
            }
            case EA_BRACE -> {
                // Crimson Parry 16t iron-wall horizontal guard: blade braced squarely across lower-mid chest, crosshair clear
                double pulse = reduced ? 0.0 : Math.sin(t * 1.6) * 0.008;
                Pose guard = p(0.49, -0.57 + pulse, -1.01, -0.94, 0.17, -0.28, -0.94, 0.0, 0.35);
                yield base.toward(guard, smooth(Math.min(1.0, u / 0.16)));
            }
            case EA_COUNTER -> {
                // Crimson Parry counterwave: coil inward -> explosive left-to-right counter sweep
                Pose guard = p(0.49, -0.57, -1.01, -0.94, 0.17, -0.28, -0.94, 0.0, 0.45);
                Pose contact = p(0.16, -0.61, -1.10, -0.86, 0.22, -0.46, -0.86, 1.0, 1.0);
                Pose follow = p(0.68, -0.41, -1.07, 0.58, 0.69, -0.43, -0.62, 0.80, 0.90);
                Pose low = p(0.66, -0.70, -1.20, 0.48, 0.32, -0.82, -0.50, 0.0, 0.0);
                yield releaseArc(guard, contact, follow, low, base, u, 0.22, 0.52);
            }
            case EB_WAVE -> {
                // Rending Wave: taut low-right draw -> sweeping crescent slash launching piercing blade wave
                Pose wind = p(0.68, -0.66, -1.16, 0.66, 0.30, -0.69, -0.58, 0.0, 0.25);
                Pose contact = p(0.40, -0.58, -1.16, -0.52, 0.38, -0.76, -0.56, 1.0, 1.0);
                Pose follow = p(-0.24, -0.52, -1.08, -0.76, 0.62, -0.19, -0.74, 0.80, 0.90);
                Pose low = p(0.08, -0.82, -1.24, -0.34, 0.10, -0.93, -0.58, 0.0, 0.0);
                yield heavySlash(base, wind, contact, follow, low, u, 0.16, 0.34, 0.56);
            }
            case RA_AIM -> {
                // Unreturning Leap target selection: crouched ready-heft on right flank
                Pose aim = p(0.64, -0.68, -0.88, 0.46, 0.62, -0.64, -0.62, 0.0, 0.15);
                yield base.toward(aim, smooth(Math.min(1.0, u / 0.25)));
            }
            case RA_LEAP -> {
                // Unreturning Leap airborne: high towering overhead raise framed cleanly in view -> fierce downward cock on descent
                Pose ascend = p(0.58, -0.46, -1.02, 0.26, 0.84, -0.48, -0.88, 0.0, 0.55);
                Pose descend = p(0.50, -0.42, -1.10, 0.14, 0.54, -0.83, -0.64, 0.0, 0.85);
                Pose air = ascend.toward(descend, smooth((leapProg - 0.22) / 0.68));
                yield base.toward(air, smooth(Math.min(1.0, u / 0.22)));
            }
            case RA_LAND -> {
                // Unreturning Leap impact: crushing vertical-diagonal earthbreaker slam -> heavy shock hold -> heave up
                Pose high = p(0.62, -0.40, -1.04, 0.24, 0.58, -0.78, -0.64, 0.0, 0.75);
                Pose contact = p(0.42, -0.46, -1.12, 0.16, 0.52, -0.84, -0.62, 1.0, 1.0);
                Pose slam = p(0.28, -0.76, -1.22, 0.12, -0.22, -0.97, -0.70, 0.75, 0.95);
                Pose low = p(0.44, -0.78, -1.16, 0.26, 0.22, -0.94, -0.46, 0.0, 0.0);
                yield releaseArc(high, contact, slam, low, base, u, 0.18, 0.48);
            }
            case RB_ROAR -> {
                // War Blade (横刀镇岳): martial cross-chest brace -> triumphant war-god flare lift -> empowered idle
                Pose brace = p(0.36, -0.58, -0.94, -0.88, 0.26, -0.40, -0.84, 0.0, 0.55);
                Pose roar = p(0.56, -0.46, -1.00, -0.36, 0.80, -0.48, -0.68, 0.0, 0.90);
                if (u < 0.26) yield base.toward(brace, smooth(u / 0.26));
                if (u < 0.58) yield brace.toward(roar, easeOutCubic((u - 0.26) / 0.32));
                yield roar.toward(base, smooth((u - 0.58) / 0.42));
            }
            case NONE -> base;
        };
    }

    private static Pose heavySlash(Pose base, Pose wind, Pose contact, Pose follow, Pose low,
                                   double u, double tWind, double tContact, double tFollow) {
        if (u < tWind) {
            return base.toward(wind, smooth(u / Math.max(1e-4, tWind)));
        }
        if (u < tContact) {
            return wind.toward(contact, easeOutCubic((u - tWind) / Math.max(1e-4, tContact - tWind)));
        }
        if (u < tFollow) {
            return contact.toward(follow, smooth((u - tContact) / Math.max(1e-4, tFollow - tContact)));
        }
        double ret = (u - tFollow) / Math.max(1e-4, 1.0 - tFollow);
        if (ret < 0.46) {
            return follow.toward(low, smooth(ret / 0.46));
        }
        return low.toward(base, smooth((ret - 0.46) / 0.54));
    }

    private static Pose releaseArc(Pose start, Pose contact, Pose follow, Pose low, Pose base,
                                   double u, double tContact, double tFollow) {
        if (u < tContact) {
            return start.toward(contact, easeOutCubic(u / Math.max(1e-4, tContact)));
        }
        if (u < tFollow) {
            return contact.toward(follow, smooth((u - tContact) / Math.max(1e-4, tFollow - tContact)));
        }
        double ret = (u - tFollow) / Math.max(1e-4, 1.0 - tFollow);
        if (ret < 0.44) {
            return follow.toward(low, smooth(ret / 0.44));
        }
        return low.toward(base, smooth((ret - 0.44) / 0.56));
    }

    public static Pose sampleInspect(double u) {
        double clamped = Math.clamp(u, 0.0, 1.0);
        for (int i = 1; i < INSPECT_KEYS.length; i++) {
            if (clamped <= INSPECT_KEYS[i].t) {
                double frac = (clamped - INSPECT_KEYS[i - 1].t)
                        / Math.max(1e-5, INSPECT_KEYS[i].t - INSPECT_KEYS[i - 1].t);
                return INSPECT_KEYS[i - 1].pose.toward(INSPECT_KEYS[i].pose, smooth(frac));
            }
        }
        return IDLE;
    }

    /** Builds the camera-space model matrix with positive-determinant sagittal left-hand mirroring. */
    public static Matrix4f modelMatrix(Pose pose, Vec3 strikeTravel, boolean left, float equip, boolean active) {
        Vec3 axis = mirror(pose.axis, left).normalize();
        Vec3 side = perpendicular(RIGHT, axis);
        Vec3 face = side.cross(axis);
        double roll = left ? -pose.roll : pose.roll;

        // Single-edged dao must lead with silver edge (+X) along strike travel even on reversed strokes.
        if (pose.edgeLead > 0.01 && strikeTravel != null && strikeTravel.lengthSqr() > 1e-8) {
            Vec3 travel = mirror(strikeTravel, left);
            double x = travel.dot(side);
            double z = travel.dot(face);
            if (x * x + z * z > 1e-9) {
                double lead = Math.atan2(-z, x);
                roll += Math.IEEEremainder(lead - roll, 2.0 * Math.PI) * pose.edgeLead;
            }
        }

        Vec3 grip = mirror(pose.grip, left);
        float drop = active ? 0f : equip * 0.6f;
        Vec3 at = new Vec3(grip.x, grip.y - drop, grip.z);

        Vec3 xCol = side.scale(Math.cos(roll)).subtract(face.scale(Math.sin(roll)));
        Vec3 zCol = xCol.cross(axis);

        return new Matrix4f()
                .setColumn(0, col(xCol, 0f))
                .setColumn(1, col(axis, 0f))
                .setColumn(2, col(zCol, 0f))
                .setColumn(3, col(at, 1f))
                .scale(DAO_SCALE);
    }

    /** Convenience overload computing local strike travel by finite difference on the active action. */
    public static Matrix4f modelMatrix(Snapshot snap, boolean left, float equip, boolean reduced) {
        Pose cur = samplePose(snap, reduced);
        Vec3 travel = Vec3.ZERO;
        if (snap.active() && cur.edgeLead > 0.01) {
            double step = 0.06;
            double p0 = Math.clamp(snap.actionProgress() - step * 0.5, 0.0, 1.0);
            double p1 = Math.clamp(snap.actionProgress() + step * 0.5, 0.0, 1.0);
            Pose a = sampleAction(IDLE, snap.action(), p0, snap.leapProgress(), snap.warGodWeight(), snap.clockTicks(), reduced);
            Pose b = sampleAction(IDLE, snap.action(), p1, snap.leapProgress(), snap.warGodWeight(), snap.clockTicks(), reduced);
            double tipDist = BLADE_TIP_Y * DAO_SCALE;
            travel = b.grip.subtract(a.grip).add(b.axis.subtract(a.axis).scale(tipDist));
        }
        return modelMatrix(cur, travel, left, equip, snap.active());
    }

    public static Vector3f tipPosition(Matrix4f model) {
        return model.transformPosition(new Vector3f(0f, BLADE_TIP_Y, 0f));
    }

    private static Pose p(double gx, double gy, double gz,
                          double ax, double ay, double az,
                          double roll, double edgeLead, double trailIntensity) {
        return new Pose(new Vec3(gx, gy, gz), new Vec3(ax, ay, az).normalize(), roll, edgeLead, trailIntensity);
    }

    private static Vec3 mirror(Vec3 v, boolean left) {
        return left ? new Vec3(-v.x, v.y, v.z) : v;
    }

    private static Vec3 perpendicular(Vec3 hint, Vec3 axis) {
        Vec3 p = hint.subtract(axis.scale(hint.dot(axis)));
        return (p.lengthSqr() < 1e-6 ? UP.subtract(axis.scale(axis.y)) : p).normalize();
    }

    private static Vector4f col(Vec3 v, float w) {
        return new Vector4f((float) v.x, (float) v.y, (float) v.z, w);
    }

    public static double smooth(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double easeOutCubic(double x) {
        double t = Math.clamp(x, 0.0, 1.0);
        double inv = 1.0 - t;
        return 1.0 - inv * inv * inv;
    }
}
