package com.myriad.client.firstperson;

import com.myriad.client.firstperson.JieScythePrototype.Action;
import net.minecraft.util.Mth;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Pure third-person two-handed crescent scythe kinematics (client-render-class-free so GameTests can verify it).
 * <p>
 * Authored in Minecraft player model space ({@code -X} right, {@code +X} left, {@code -Y} up,
 * {@code +Y} down, {@code -Z} forward) for a right-handed wielder: dominant hand grips the upper
 * collar ({@code Y = 9.8 px}), support hand grips the lower haft ring ({@code Y = 2.0 px}) when the
 * offhand is empty. Left-handed avatars mirror cleanly across {@code X = 0} with {@code det = +1}.
 */
public final class JieThirdPersonPose {
    public static final float SCALE = 0.86f;
    public static final float MAIN_GRIP_PX = 9.8f;
    public static final float SUPPORT_GRIP_PX = 2.0f;
    public static final float MAIN_GRIP_Y = (MAIN_GRIP_PX - 8.0f) / 16.0f;
    public static final float SUPPORT_OFFSET = (SUPPORT_GRIP_PX - MAIN_GRIP_PX) / 16.0f * SCALE; // -0.41925
    public static final float PALM_TILT = (float) Math.atan2(1.0, 10.0);
    public static final float ARM_LEN = (float) Math.hypot(1.0 / 16.0, 10.0 / 16.0);

    public record KeyPose(
            Vector3f grip,
            Vector3f shaft,
            Vector3f blade,
            float bodyYaw,
            float bodyPitch,
            float bodyRoll,
            float stride,
            boolean twoHanded,
            Vector3f freeHandTarget) {

        public KeyPose mirror() {
            return new KeyPose(
                    v(-grip.x, grip.y, grip.z),
                    v(-shaft.x, shaft.y, shaft.z),
                    v(-blade.x, blade.y, blade.z),
                    -bodyYaw, bodyPitch, -bodyRoll, -stride,
                    twoHanded,
                    freeHandTarget == null ? null : v(-freeHandTarget.x, freeHandTarget.y, freeHandTarget.z));
        }

        public KeyPose lerp(KeyPose to, float t) {
            float u = Math.clamp(t, 0f, 1f);
            Vector3f free = null;
            if (freeHandTarget != null && to.freeHandTarget != null) {
                free = new Vector3f(freeHandTarget).lerp(to.freeHandTarget, u);
            } else if (u > 0.5f ? to.freeHandTarget != null : freeHandTarget != null) {
                free = u > 0.5f ? new Vector3f(to.freeHandTarget) : new Vector3f(freeHandTarget);
            }
            // Singularity-free orientation blend: slerp orthogonal basis then align shaft explicitly.
            Quaternionf q0 = basisRotation(shaft, blade);
            Quaternionf q1 = basisRotation(to.shaft, to.blade);
            Quaternionf qBlend = new Quaternionf(q0).slerp(q1, u);
            Vector3f nextShaft = lerpDir(shaft, to.shaft, u);
            Vector3f blendShaft = qBlend.transformPositiveY(new Vector3f());
            Quaternionf adjust = new Quaternionf().rotationTo(blendShaft, nextShaft);
            Quaternionf finalRot = adjust.mul(qBlend).normalize();
            Vector3f nextBlade = finalRot.transform(new Vector3f(-1f, 0f, 0f)).normalize();
            return new KeyPose(
                    new Vector3f(grip).lerp(to.grip, u),
                    nextShaft,
                    nextBlade,
                    Mth.lerp(u, bodyYaw, to.bodyYaw),
                    Mth.lerp(u, bodyPitch, to.bodyPitch),
                    Mth.lerp(u, bodyRoll, to.bodyRoll),
                    Mth.lerp(u, stride, to.stride),
                    u < 0.5f ? twoHanded : to.twoHanded,
                    free);
        }

        public static KeyPose arc(KeyPose a, KeyPose b, KeyPose c, float t) {
            float u = Math.clamp(t, 0f, 1f);
            // De Casteljau quadratic Bezier over singularity-free KeyPose.lerp.
            return a.lerp(b, u).lerp(b.lerp(c, u), u);
        }
    }

    private record Keyframe(float u, KeyPose pose) {}

    private static Vector3f v(float x, float y, float z) { return new Vector3f(x, y, z); }
    public static Vector3f dir(Vector3f d) { return d.lengthSquared() > 1e-8f ? d.normalize() : v(0f, -1f, 0f); }

    private static Vector3f lerpDir(Vector3f a, Vector3f b, float u) {
        var out = new Vector3f(a).mul(1f - u).fma(u, b);
        if (out.lengthSquared() < 1e-6f) out.set(0f, -0.5f, -0.86f);
        return out.normalize();
    }

    private static KeyPose two(float gx, float gy, float gz, float sx, float sy, float sz,
                               float bx, float by, float bz, float yaw, float pitch, float roll, float stride) {
        return new KeyPose(v(gx, gy, gz), dir(v(sx, sy, sz)), dir(v(bx, by, bz)),
                yaw, pitch, roll, stride, true, null);
    }

    private static KeyPose one(float gx, float gy, float gz, float sx, float sy, float sz,
                               float bx, float by, float bz, float yaw, float pitch, float roll, float stride,
                               float fx, float fy, float fz) {
        return new KeyPose(v(gx, gy, gz), dir(v(sx, sy, sz)), dir(v(bx, by, bz)),
                yaw, pitch, roll, stride, false, v(fx, fy, fz));
    }

    private static Keyframe kf(float u, KeyPose p) { return new Keyframe(u, p); }

    // =========================================================================
    // Canonical right-hand third-person landmarks (-X right, +X left, -Y up, +Y down, -Z forward)
    // =========================================================================
    // Assassin listening poise: scythe held diagonally across body, crescent poised high-right, pommel clear of floor.
    public static final KeyPose REST = two(
            -0.20f, 0.44f, -0.44f,
            -0.58f, -0.74f, -0.34f,
             0.30f,  0.46f, -0.84f,
             0.18f,  0.04f,  0.00f,  0.12f);

    // Primed guard (after Rift Return / during Hengguan): crouched slightly lower, blade angled forward to strike.
    public static final KeyPose PRIMED_REST = two(
            -0.24f, 0.42f, -0.48f,
            -0.66f, -0.60f, -0.45f,
             0.40f,  0.34f, -0.85f,
             0.24f,  0.10f, -0.02f,  0.22f);

    // Aerodynamic assassin sprint: torso leaned forward, scythe swept outside right flank with crescent trailing back.
    public static final KeyPose SPRINT = two(
            -0.36f, 0.48f, -0.14f,
            -0.46f, -0.50f,  0.73f,
            -0.55f,  0.44f,  0.71f,
             0.24f,  0.145f, -0.05f,  0.00f);

    // Basic 1: high-right coil -> sweeping diagonal cut to low-left -> natural follow-through guard (no wrist flip).
    private static final KeyPose B1_WIND = two(
            -0.52f, 0.24f, -0.16f,
            -0.78f, -0.58f,  0.22f,
             0.38f,  0.32f, -0.87f,
             0.56f,  0.08f, -0.06f, -0.36f);
    private static final KeyPose B1_MID = two(
            -0.06f, 0.36f, -0.62f,
            -0.12f, -0.26f, -0.96f,
             0.92f,  0.34f, -0.20f,
            -0.04f,  0.16f,  0.02f,  0.24f);
    private static final KeyPose B1_END = two(
             0.22f, 0.40f, -0.46f,
             0.80f,  0.12f, -0.59f,
             0.50f,  0.36f,  0.79f,
            -0.54f,  0.15f,  0.07f,  0.54f);
    private static final KeyPose LEFT_GUARD = two(
             0.18f, 0.42f, -0.46f,
             0.76f,  0.06f, -0.64f,
             0.44f,  0.56f,  0.70f,
            -0.38f,  0.08f,  0.04f,  0.32f);
    // Natural low-front arc waypoint carrying LEFT_GUARD back to REST with continuous blade orientation.
    private static final KeyPose LOW_RETURN = two(
            -0.06f, 0.48f, -0.54f,
             0.04f, -0.36f, -0.93f,
             0.40f,  0.84f, -0.36f,
            -0.04f,  0.06f,  0.00f,  0.08f);

    // Basic 2: low-left coil -> reverse upward slash to high-right.
    private static final KeyPose B2_WIND = two(
             0.18f, 0.48f, -0.46f,
             0.72f,  0.18f, -0.67f,
             0.16f,  0.76f, -0.63f,
            -0.48f,  0.14f,  0.06f,  0.42f);
    private static final KeyPose B2_MID = two(
            -0.04f, 0.32f, -0.62f,
             0.08f, -0.22f, -0.97f,
            -0.88f, -0.42f, -0.22f,
             0.04f,  0.12f, -0.02f, -0.18f);
    private static final KeyPose B2_END = two(
            -0.50f, 0.24f, -0.26f,
            -0.78f, -0.52f, -0.35f,
            -0.44f,  0.32f,  0.84f,
             0.54f,  0.06f, -0.06f, -0.48f);
    private static final KeyPose RIGHT_GUARD = two(
            -0.42f, 0.30f, -0.34f,
            -0.74f, -0.52f, -0.42f,
            -0.28f,  0.54f,  0.79f,
             0.38f,  0.06f, -0.04f, -0.28f);
    private static final KeyPose RIGHT_RETURN = two(
            -0.32f, 0.38f, -0.42f,
            -0.66f, -0.64f, -0.39f,
             0.08f,  0.74f, -0.66f,
             0.26f,  0.05f, -0.02f,  0.04f);

    // Basic 3: overhead high-right poise -> steep reaping cleave down-left with deep lunge.
    private static final KeyPose B3_WIND = two(
            -0.30f, -0.22f, -0.16f,
            -0.38f, -0.88f,  0.28f,
             0.18f, -0.24f, -0.95f,
             0.38f, -0.16f, -0.04f, -0.38f);
    private static final KeyPose B3_MID = two(
            -0.12f, 0.14f, -0.60f,
            -0.10f, -0.44f, -0.89f,
             0.34f,  0.86f, -0.38f,
            -0.06f,  0.16f,  0.02f,  0.30f);
    private static final KeyPose B3_END = two(
             0.14f, 0.48f, -0.50f,
             0.44f,  0.36f, -0.82f,
             0.46f,  0.66f,  0.59f,
            -0.42f,  0.28f,  0.06f,  0.68f);

    // Empowered / Wide Rift Cleave: deep wind -> extreme full-body horizontal sweep (blade follows cutting tangent continuously).
    private static final KeyPose EMP_WIND = two(
            -0.58f, 0.28f, -0.12f,
            -0.86f, -0.34f,  0.38f,
             0.32f,  0.18f, -0.93f,
             0.68f,  0.12f, -0.08f, -0.52f);
    private static final KeyPose EMP_MID = two(
            -0.06f, 0.34f, -0.66f,
            -0.06f, -0.12f, -0.99f,
             0.96f,  0.22f, -0.18f,
            -0.02f,  0.18f,  0.02f,  0.36f);
    private static final KeyPose EMP_END = two(
             0.28f, 0.38f, -0.42f,
             0.86f,  0.02f, -0.51f,
             0.48f,  0.32f,  0.82f,
            -0.68f,  0.15f,  0.09f,  0.70f);

    // Q1 Moon Hook: coil back -> long single-handed forward hurl -> crisp inward hook yank.
    private static final Keyframe[] TRACK_HOOK = {
            kf(0.18f, two(-0.46f, 0.36f, -0.14f, -0.54f, -0.56f, 0.63f, 0.28f, 0.26f, -0.92f, 0.48f, 0.08f, -0.06f, -0.32f)),
            kf(0.42f, one(-0.18f, 0.28f, -0.66f, -0.08f, -0.12f, -0.99f, 0.94f, 0.22f, -0.26f, -0.34f, 0.28f, 0.04f, 0.64f, 0.42f, 0.56f, 0.14f)),
            kf(0.66f, two(-0.34f, 0.44f, -0.30f, -0.44f, -0.46f, -0.77f, 0.78f, 0.38f, -0.50f, 0.34f, -0.04f, -0.05f, -0.22f)),
            kf(0.86f, REST)
    };

    // Q2 Backstab: crouched shadow arrival -> lightning reverse rising slash -> smooth right return.
    private static final Keyframe[] TRACK_BACKSTAB = {
            kf(0.18f, two( 0.18f, 0.48f, -0.44f,  0.72f,  0.20f, -0.66f,  0.14f,  0.74f, -0.66f, -0.54f, 0.24f, 0.08f, 0.52f)),
            kf(0.40f, two(-0.04f, 0.28f, -0.64f,  0.04f, -0.30f, -0.95f, -0.84f, -0.46f, -0.28f,  0.06f, 0.14f, -0.02f, -0.16f)),
            kf(0.60f, two(-0.50f, 0.20f, -0.26f, -0.74f, -0.58f, -0.34f, -0.42f,  0.32f,  0.85f,  0.60f, 0.04f, -0.07f, -0.48f)),
            kf(0.80f, RIGHT_RETURN)
    };

    // W1 Rift Enter: erect blade guard before slicing open the seam.
    private static final Keyframe[] TRACK_RIFT_ENTER = {
            kf(0.28f, two(-0.18f, 0.26f, -0.52f, -0.10f, -0.96f, -0.26f,  0.66f,  0.18f, -0.73f,  0.22f, 0.10f, -0.04f, 0.18f)),
            kf(0.62f, two(-0.14f, 0.54f, -0.56f,  0.18f,  0.26f, -0.95f,  0.54f,  0.76f, -0.36f, -0.24f, 0.26f,  0.04f, 0.44f)),
            kf(0.86f, REST)
    };

    // W2 Rift Return: emerge crouched -> explosive flourish opening into empowered poise.
    private static final Keyframe[] TRACK_RIFT_RETURN = {
            kf(0.18f, two( 0.12f, 0.52f, -0.46f,  0.64f,  0.28f, -0.71f,  0.34f,  0.66f, -0.67f, -0.44f, 0.24f,  0.06f, 0.40f)),
            kf(0.50f, one(-0.46f, 0.24f, -0.36f, -0.72f, -0.62f, -0.32f,  0.34f,  0.36f, -0.87f,  0.42f, 0.02f, -0.06f, -0.26f, 0.46f, 0.34f, -0.22f)),
            kf(0.80f, PRIMED_REST)
    };

    // E1-1 Moon Hunt Probe: low agile lunging sweep.
    private static final Keyframe[] TRACK_HUNT_PROBE = {
            kf(0.18f, two(-0.44f, 0.38f, -0.24f, -0.74f, -0.36f, -0.57f, 0.32f, 0.24f, -0.92f,  0.42f, 0.16f, -0.05f, -0.24f)),
            kf(0.46f, two( 0.14f, 0.44f, -0.58f,  0.58f,  0.10f, -0.81f, 0.72f, 0.32f,  0.62f, -0.44f, 0.22f,  0.06f,  0.56f)),
            kf(0.76f, LOW_RETURN)
    };

    // E1-2 Moon Hunt Dash: ultra-low horizontal slip-step reverse sweep.
    private static final Keyframe[] TRACK_HUNT_DASH = {
            kf(0.18f, two( 0.18f, 0.48f, -0.46f,  0.74f,  0.14f, -0.66f,  0.16f, 0.72f, -0.67f, -0.50f, 0.30f,  0.08f,  0.54f)),
            kf(0.52f, two(-0.48f, 0.34f, -0.34f, -0.84f, -0.18f, -0.51f, -0.40f, 0.40f,  0.82f,  0.56f, 0.26f, -0.08f, -0.46f)),
            kf(0.80f, RIGHT_RETURN)
    };

    // E1-3 Moon Hunt Reap: massive 180-deg execution circle slash with natural low-arc return.
    private static final Keyframe[] TRACK_HUNT_REAP = {
            kf(0.22f, two(-0.60f, 0.24f, -0.10f, -0.88f, -0.32f,  0.35f,  0.32f, 0.14f, -0.94f,  0.72f, 0.10f, -0.09f, -0.56f)),
            kf(0.42f, two(-0.04f, 0.34f, -0.68f, -0.04f, -0.10f, -0.99f,  0.96f, 0.22f, -0.16f, -0.06f, 0.20f,  0.02f,  0.42f)),
            kf(0.62f, two( 0.28f, 0.40f, -0.40f,  0.86f,  0.04f, -0.51f,  0.46f, 0.34f,  0.82f, -0.72f, 0.16f,  0.10f,  0.74f)),
            kf(0.82f, LOW_RETURN)
    };

    // E2 Barrier Open & Burst: erect barrier cross-brace -> horizontal space-rend cast.
    private static final Keyframe[] TRACK_BARRIER_OPEN = {
            kf(0.30f, two(-0.14f, 0.34f, -0.54f, -0.92f, -0.32f, -0.22f, 0.16f, 0.30f, -0.94f,  0.14f, 0.10f, -0.03f, 0.24f)),
            kf(0.75f, two(-0.18f, 0.30f, -0.56f, -0.88f, -0.40f, -0.26f, 0.22f, 0.28f, -0.93f,  0.22f, 0.08f, -0.04f, 0.28f))
    };
    private static final Keyframe[] TRACK_BARRIER_BURST = {
            kf(0.20f, two( 0.18f, 0.44f, -0.48f,  0.74f,  0.16f, -0.65f,  0.16f, 0.72f, -0.67f, -0.48f, 0.12f,  0.06f,  0.40f)),
            kf(0.48f, two(-0.54f, 0.28f, -0.28f, -0.88f, -0.26f, -0.40f, -0.40f, 0.42f,  0.81f,  0.60f, 0.10f, -0.08f, -0.44f)),
            kf(0.78f, RIGHT_RETURN)
    };

    // R1 Solitary Sky (DOME -> FIELD_SHIELD): commanding high overhead raise -> resonant downward plant.
    private static final Keyframe[] TRACK_DUEL_OPEN = {
            kf(0.24f, two(-0.22f, -0.14f, -0.38f, -0.18f, -0.97f, -0.16f,  0.52f, 0.14f, -0.84f, 0.20f, -0.12f, -0.03f, 0.22f)),
            kf(0.78f, two(-0.18f, -0.22f, -0.40f, -0.10f, -0.99f, -0.10f,  0.64f, 0.10f, -0.76f, 0.14f, -0.16f, -0.02f, 0.26f)),
            kf(0.95f, PRIMED_REST)
    };
    private static final Keyframe[] TRACK_DUEL_SETTLE = {
            kf(0.24f, two(-0.22f,  0.52f, -0.48f, -0.16f, -0.92f, -0.36f,  0.56f, 0.22f, -0.80f, 0.16f,  0.16f, -0.02f, 0.42f)),
            kf(0.70f, PRIMED_REST)
    };

    // R2 Fold Heavens Ready (LINE_READY): deep crouched low-right tension coil; 0.86..1.00 gracefully eases to REST if interrupted/expired.
    private static final Keyframe[] TRACK_FOLD_READY = {
            kf(0.22f, two(-0.54f, 0.42f, -0.12f, -0.84f, -0.28f,  0.47f,  0.34f, 0.24f, -0.91f, 0.68f, 0.22f, -0.08f, -0.48f)),
            kf(0.84f, two(-0.60f, 0.40f, -0.06f, -0.88f, -0.20f,  0.43f,  0.30f, 0.22f, -0.93f, 0.78f, 0.26f, -0.10f, -0.58f))
    };

    // R2 Fold Heavens Collapse (LINE): 0..12t closing coil -> 12..17t explosive centerline cleave -> settle.
    private static final KeyPose FOLD_COIL_END = two(
            -0.62f, 0.34f, -0.06f,
            -0.90f, -0.16f,  0.41f,
             0.28f,  0.20f, -0.94f,
             0.84f,  0.26f, -0.10f, -0.62f);

    // Third-person Inspect: side poise presenting the crescent horizontally across chest while shards bloom outward (blade never flips upside-down).
    private static final Keyframe[] TRACK_INSPECT = {
            kf(0.16f, two(-0.16f, 0.34f, -0.50f, -0.86f, -0.44f, -0.26f,  0.22f,  0.42f, -0.88f, 0.26f, 0.04f, -0.03f, 0.16f)),
            kf(0.42f, two(-0.10f, 0.32f, -0.52f, -0.94f, -0.26f, -0.22f,  0.14f,  0.60f, -0.79f, 0.22f, 0.02f, -0.02f, 0.14f)),
            kf(0.66f, two(-0.14f, 0.30f, -0.54f, -0.90f, -0.34f, -0.27f,  0.32f,  0.24f, -0.92f, 0.28f, 0.02f, -0.03f, 0.16f)),
            kf(0.84f, two(-0.22f, 0.36f, -0.48f, -0.66f, -0.68f, -0.32f,  0.34f,  0.44f, -0.83f, 0.20f, 0.04f, -0.01f, 0.14f))
    };

    // =========================================================================
    // Per-entity third-person state track (supports local & remote players uniformly)
    // =========================================================================
    public static final class Track {
        public double lastAge = Double.NEGATIVE_INFINITY;
        private Action action = null;
        private double start = Double.NEGATIVE_INFINITY;
        private double duration = 1.0;
        private double rate = 1.0;
        private KeyPose entry = REST;
        private double inspectStart = Double.NEGATIVE_INFINITY;
        private float sprintBlend = 0f;
        private float primedBlend = 0f;
        public KeyPose lastEvaluated = REST;
        public float lastShardSpread = 0f;
        public float lastShardGlow = 0f;

        public Action action() { return action; }

        public boolean active(double now) {
            if (!Double.isFinite(now) || action == null || action == Action.INSPECT) return false;
            double age = (now - start) * rate;
            return age >= 0.0 && age < totalTicks(action, duration);
        }

        public boolean inspecting(double now) {
            return Double.isFinite(now) && !active(now)
                    && Double.isFinite(inspectStart)
                    && now >= inspectStart
                    && now < inspectStart + JieScythePrototype.INSPECT_DURATION;
        }

        public void trigger(Action next, double now, int durationTicks, double actionRate) {
            if (!Double.isFinite(now) || next == null) return;
            if (next == Action.INSPECT) {
                if (!active(now)) inspectStart = now;
                return;
            }
            entry = lastEvaluated;
            inspectStart = Double.NEGATIVE_INFINITY;
            action = next;
            start = now;
            duration = Math.max(4.0, durationTicks);
            rate = Math.clamp(Double.isFinite(actionRate) ? actionRate : 1.0, 0.15, 2.5);
        }

        public void startInspect(double now) {
            if (!Double.isFinite(now) || active(now)) return;
            inspectStart = now;
        }

        public void cancel() {
            action = null;
            start = Double.NEGATIVE_INFINITY;
            inspectStart = Double.NEGATIVE_INFINITY;
        }

        public KeyPose sampleAt(double now, boolean sprinting, float walkPos, float walkSpeed, boolean primedStance) {
            if (!Double.isFinite(now)) now = 0.0;
            boolean inCombat = active(now);
            boolean inInspect = inspecting(now);
            float runWeight = (inCombat || inInspect) ? 0f
                    : (sprinting ? 1f : Math.clamp((walkSpeed - 0.22f) / 0.65f, 0f, 0.48f));
            if (Double.isFinite(lastAge) && now > lastAge) {
                float dt = (float) Math.min(2.0, now - lastAge);
                float targetPrimed = (primedStance && !inCombat && !inInspect) ? 1f : 0f;
                sprintBlend += (runWeight - sprintBlend) * Math.min(1f, dt * 0.32f);
                primedBlend += (targetPrimed - primedBlend) * Math.min(1f, dt * 0.25f);
            } else if (!Double.isFinite(lastAge) || now < lastAge - 5.0) {
                sprintBlend = runWeight;
                primedBlend = (primedStance && !inCombat && !inInspect) ? 1f : 0f;
            }
            lastAge = now;

            KeyPose base = restWithLocomotion(now, walkPos, walkSpeed, sprintBlend, primedBlend);
            KeyPose out = base;
            float spread = 0f;
            float glow = primedStance ? 0.45f : 0f;

            if (inCombat) {
                double age = (now - start) * rate;
                out = evaluateAction(action, age, duration, entry, base);
                if (action == Action.DUEL_OPEN || action == Action.FOLD_READY) {
                    float u = (float) Math.clamp(age / Math.max(1.0, duration), 0.0, 1.0);
                    spread = 0.14f * (float) Math.sin(Math.PI * Math.min(1f, u * 1.1f));
                    glow = Math.max(glow, 0.85f * u);
                } else if (action == Action.FOLD_SLASH) {
                    float u = age < 12.0 ? (float) (age / 12.0) : (float) Math.max(0.0, 1.0 - (age - 12.0) / 8.0);
                    spread = 0.16f * u;
                    glow = Math.max(glow, 0.95f * u);
                } else {
                    float u = (float) Math.clamp(age / Math.max(1.0, totalTicks(action, duration)), 0.0, 1.0);
                    spread = 0.05f * (float) Math.sin(Math.PI * u);
                    glow = Math.max(glow, (action == Action.EMPOWERED || action == Action.HUNT_REAP || action == Action.WAVE_3 ? 0.78f : 0.42f)
                            * (float) Math.sin(Math.PI * u));
                }
            } else if (inInspect) {
                double u = Math.clamp((now - inspectStart) / JieScythePrototype.INSPECT_DURATION, 0.0, 1.0);
                out = sampleTrack(base, TRACK_INSPECT, (float) u);
                float open = smooth((u - 0.14) / 0.18) * (1f - smooth((u - 0.68) / 0.08));
                spread = 0.24f * open;
                glow = Math.max(glow, 0.85f * open);
            }

            lastEvaluated = out;
            lastShardSpread = spread;
            lastShardGlow = glow;
            return out;
        }
    }

    private JieThirdPersonPose() {}

    public static double totalTicks(Action action, double requestedDuration) {
        return switch (action) {
            case BASIC_1, BASIC_2, WAVE_1, WAVE_2 -> 18.0;
            case BASIC_3, EMPOWERED, HUNT_REAP, WAVE_3 -> 21.0;
            case BACKSTAB, HUNT_PROBE, HUNT_DASH, BARRIER_BURST -> 16.0;
            case FOLD_SLASH -> 26.0;
            case INSPECT -> JieScythePrototype.INSPECT_DURATION;
            default -> Math.max(10.0, requestedDuration + 2.0);
        };
    }

    private static KeyPose evaluateAction(Action action, double age, double duration, KeyPose entry, KeyPose rest) {
        return switch (action) {
            case BASIC_1, WAVE_1 -> evalThreeBeat(age, entry, B1_WIND, B1_MID, B1_END, LEFT_GUARD, rest, 2.2, 4.4, 4.4, 7.0, 0.56);
            case BASIC_2, WAVE_2 -> evalThreeBeat(age, entry, B2_WIND, B2_MID, B2_END, RIGHT_GUARD, rest, 2.5, 4.5, 4.2, 6.8, 0.54);
            case BASIC_3, WAVE_3 -> evalThreeBeat(age, entry, B3_WIND, B3_MID, B3_END, LEFT_GUARD, rest, 3.0, 4.8, 5.2, 8.0, 0.64);
            case EMPOWERED -> evalThreeBeat(age, entry, EMP_WIND, EMP_MID, EMP_END, LEFT_GUARD, rest, 2.4, 4.6, 5.5, 8.5, 0.58);
            case FOLD_SLASH -> evalFoldSlash(age, entry, rest);
            default -> {
                Keyframe[] track = trackFor(action);
                if (track == null) yield rest;
                double total = totalTicks(action, duration);
                float u = (float) Math.clamp(age / Math.max(1.0, total), 0.0, 1.0);
                KeyPose pose = sampleTrack(rest, track, u);
                float blend = smooth(age / 2.2);
                yield blend < 1f ? entry.lerp(pose, blend) : pose;
            }
        };
    }

    private static KeyPose evalThreeBeat(
            double age, KeyPose entry, KeyPose wind, KeyPose mid, KeyPose end, KeyPose guard, KeyPose rest,
            double tWind, double tSweep, double tGuard, double tRecover, double split) {
        if (age < tWind) {
            return entry.lerp(wind, smooth(age / Math.max(0.01, tWind)));
        }
        double swAge = age - tWind;
        if (swAge <= tSweep) {
            double u = Math.clamp(swAge / Math.max(0.01, tSweep), 0.0, 1.0);
            double shaped = u < split
                    ? (u * u) / split
                    : 1.0 - ((1.0 - u) * (1.0 - u)) / (1.0 - split);
            return KeyPose.arc(wind, mid, end, (float) shaped);
        }
        double gdAge = swAge - tSweep;
        if (gdAge < tGuard) {
            return end.lerp(guard, smooth(gdAge / Math.max(0.01, tGuard)));
        }
        float back = smooth((gdAge - tGuard) / Math.max(0.01, tRecover));
        KeyPose waypoint = guard == RIGHT_GUARD ? RIGHT_RETURN : LOW_RETURN;
        return KeyPose.arc(guard, waypoint, rest, back);
    }

    private static KeyPose evalFoldSlash(double age, KeyPose entry, KeyPose rest) {
        if (age < 12.0) {
            float u = smooth(age / 12.0);
            KeyPose coil = TRACK_FOLD_READY[1].pose.lerp(FOLD_COIL_END, u);
            float blend = smooth(age / 2.5);
            return blend < 1f ? entry.lerp(coil, blend) : coil;
        }
        double strikeAge = age - 12.0;
        if (strikeAge <= 4.6) {
            double u = Math.clamp(strikeAge / 4.6, 0.0, 1.0);
            double shaped = u < 0.55 ? (u * u) / 0.55 : 1.0 - ((1.0 - u) * (1.0 - u)) / 0.45;
            return KeyPose.arc(FOLD_COIL_END, EMP_MID, EMP_END, (float) shaped);
        }
        double post = strikeAge - 4.6;
        if (post < 4.4) {
            return EMP_END.lerp(LEFT_GUARD, smooth(post / 4.4));
        }
        return KeyPose.arc(LEFT_GUARD, LOW_RETURN, rest, smooth((post - 4.4) / 5.0));
    }

    private static Keyframe[] trackFor(Action action) {
        return switch (action) {
            case HOOK_THROW -> TRACK_HOOK;
            case BACKSTAB -> TRACK_BACKSTAB;
            case RIFT_ENTER -> TRACK_RIFT_ENTER;
            case RIFT_RETURN -> TRACK_RIFT_RETURN;
            case HUNT_PROBE -> TRACK_HUNT_PROBE;
            case HUNT_DASH -> TRACK_HUNT_DASH;
            case HUNT_REAP -> TRACK_HUNT_REAP;
            case BARRIER_OPEN -> TRACK_BARRIER_OPEN;
            case BARRIER_BURST -> TRACK_BARRIER_BURST;
            case DUEL_OPEN -> TRACK_DUEL_OPEN;
            case DUEL_SETTLE -> TRACK_DUEL_SETTLE;
            case FOLD_READY -> TRACK_FOLD_READY;
            default -> null;
        };
    }

    private static KeyPose sampleTrack(KeyPose base, Keyframe[] track, float progress) {
        float u = Math.clamp(progress, 0f, 1f);
        float prevU = 0f;
        KeyPose prevPose = base;
        for (Keyframe k : track) {
            if (u <= k.u) {
                float span = Math.max(1e-4f, k.u - prevU);
                return prevPose.lerp(k.pose, smooth((u - prevU) / span));
            }
            prevU = k.u;
            prevPose = k.pose;
        }
        float tail = Math.max(1e-4f, 1f - prevU);
        return prevPose.lerp(base, smooth((u - prevU) / tail));
    }

    private static KeyPose restWithLocomotion(
            double now, float walkPos, float walkSpeed, float sprint, float primed) {
        KeyPose base = REST.lerp(PRIMED_REST, smooth(primed)).lerp(SPRINT, smooth(sprint));
        float breath = (float) Math.sin(now * 0.11);
        float move = Math.clamp(walkSpeed, 0f, 1f);
        float step = (float) Math.sin(walkPos * 0.6662f);
        float bob = (float) Math.abs(Math.cos(walkPos * 0.6662f));
        float dy = 0.012f * breath + (0.024f + 0.022f * sprint) * move * (bob - 0.5f);
        float dx = (0.022f + 0.020f * sprint) * move * step;
        float dyaw = (0.042f + 0.050f * sprint) * move * step;
        float dpitch = 0.010f * breath + 0.026f * move * (bob - 0.5f);
        return new KeyPose(
                new Vector3f(base.grip).add(dx, dy, 0f),
                dir(new Vector3f(base.shaft).add(0.03f * move * step, 0.025f * breath + 0.04f * move * (bob - 0.5f), 0f)),
                base.blade,
                base.bodyYaw + dyaw,
                base.bodyPitch + dpitch,
                base.bodyRoll + 0.022f * move * step,
                base.stride,
                base.twoHanded,
                base.freeHandTarget);
    }

    public static float smooth(double v) {
        float t = (float) Math.clamp(v, 0.0, 1.0);
        return t * t * (3f - 2f * t);
    }

    public static Vector3f shoulderWorld(float armPxX, float armPxY, float armPxZ, boolean isRight, boolean slim) {
        float slimShift = slim ? (isRight ? 0.5f : -0.5f) : 0f;
        return new Vector3f((armPxX + slimShift) / 16f, armPxY / 16f, armPxZ / 16f);
    }

    /** Returns ZYX Euler angles (xRot, yRot, zRot) aiming a Minecraft arm's local palm (±1/16, +10/16, 0) at target. */
    public static Vector3f aimArmAngles(Vector3f shoulder, Vector3f target, boolean isRight, float bodyYaw) {
        Vector3f u = dir(new Vector3f(target).sub(shoulder));
        Vector3f hintX = new Vector3f(Mth.cos(bodyYaw), 0f, -Mth.sin(bodyYaw));
        if (Math.abs(hintX.dot(u)) > 0.90f) {
            hintX.set(0f, 0f, isRight ? 1f : -1f);
        }
        Vector3f colZ = new Vector3f(hintX).cross(u);
        if (colZ.lengthSquared() < 1e-6f) colZ.set(0f, 1f, 0f).cross(u);
        colZ.normalize();
        Vector3f colX = new Vector3f(u).cross(colZ).normalize();
        Matrix3f rot = new Matrix3f()
                .setColumn(0, colX)
                .setColumn(1, u)
                .setColumn(2, colZ)
                .rotateZ(isRight ? -PALM_TILT : PALM_TILT);
        return rot.getEulerAnglesZYX(new Vector3f());
    }

    /** Constructs right-handed orthogonal rotation aligning model +Y to shaft and model -X to blade. */
    public static Quaternionf basisRotation(Vector3f shaft, Vector3f blade) {
        Vector3f y = dir(new Vector3f(shaft));
        Vector3f x = new Vector3f(blade).negate();
        x.fma(-x.dot(y), y);
        if (x.lengthSquared() < 1e-6f) x.set(0f, 0f, 1f).cross(y);
        x.normalize();
        Vector3f z = new Vector3f(x).cross(y).normalize();
        return new Matrix3f().setColumn(0, x).setColumn(1, y).setColumn(2, z)
                .getNormalizedRotation(new Quaternionf()).normalize();
    }

    /**
     * Builds the third-person scythe transform matrix welded to {@code mainPalm} with positive determinant
     * ({@code det = +1}), aligning model {@code +Y} to {@code pose.shaft} and model {@code -X} (crescent edge)
     * to {@code pose.blade}.
     */
    public static Matrix4f scytheMatrix(Vector3f mainPalm, KeyPose pose) {
        Vector3f y = dir(new Vector3f(pose.shaft));
        Vector3f x = new Vector3f(pose.blade).negate();
        x.fma(-x.dot(y), y);
        if (x.lengthSquared() < 1e-6f) x.set(0f, 0f, 1f).cross(y);
        x.normalize();
        Vector3f z = new Vector3f(x).cross(y).normalize();
        return new Matrix4f()
                .setColumn(0, new Vector4f(x, 0f))
                .setColumn(1, new Vector4f(y, 0f))
                .setColumn(2, new Vector4f(z, 0f))
                .setTranslation(mainPalm)
                .scale(SCALE)
                .translate(0f, -MAIN_GRIP_Y, 0f);
    }
}
