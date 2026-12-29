package com.myriad.client.firstperson.heavy;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;

/**
 * Real-time wall-clock decaying world camera feedback for Fenjue (火部·焚诀 / {@code lieyanjian}).
 *
 * <p>Clamped strictly to {@code <= 0.70°} across roll/pitch/yaw, decays smoothly via real wall-clock
 * nanoseconds (never stalled by melee hit-stop), obeys {@code LobbyClient.reducedMotion()}, and
 * exposes {@code -Dmyriad.fenjueCameraStrength=0..1} for client-side tuning or disabling.
 */
public final class FlameDaoCamera {
    public static final float MAX_DEG = 0.70f;
    private static final float DECAY_RATE = 13.0f;
    private static final double MIN_EPS = 1e-4;

    private static float rollDeg;
    private static float pitchDeg;
    private static float yawDeg;
    private static long lastNanos = -1L;

    private FlameDaoCamera() {}

    public static float strength() {
        String raw = System.getProperty("myriad.fenjueCameraStrength");
        if (raw == null || raw.isBlank()) return 1.0f;
        try {
            float v = Float.parseFloat(raw.trim());
            return Float.isFinite(v) ? Math.clamp(v, 0f, 1f) : 1.0f;
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }

    public static void kick(float roll, float pitch, float yaw, boolean left, boolean reduced) {
        if (reduced) return;
        float s = strength();
        if (s <= 0f) return;
        advance(System.nanoTime());
        float mirror = left ? -1f : 1f;
        rollDeg = Math.clamp(rollDeg + roll * mirror * s, -MAX_DEG, MAX_DEG);
        pitchDeg = Math.clamp(pitchDeg + pitch * s, -MAX_DEG, MAX_DEG);
        yawDeg = Math.clamp(yawDeg + yaw * mirror * s, -MAX_DEG, MAX_DEG);
        clampMagnitude();
    }

    public static void reset() {
        rollDeg = 0f;
        pitchDeg = 0f;
        yawDeg = 0f;
        lastNanos = -1L;
    }

    public static float[] sample(long nowNanos) {
        advance(nowNanos);
        return new float[]{rollDeg, pitchDeg, yawDeg};
    }

    public static void applyToWorld(PoseStack stack) {
        if (stack == null) return;
        float[] deg = sample(System.nanoTime());
        if (Math.abs(deg[0]) < MIN_EPS && Math.abs(deg[1]) < MIN_EPS && Math.abs(deg[2]) < MIN_EPS) {
            return;
        }
        float r = (float) Math.toRadians(deg[0]);
        float p = (float) Math.toRadians(deg[1]);
        float y = (float) Math.toRadians(deg[2]);
        stack.mulPose(new Matrix4f().rotateZ(r).rotateX(p).rotateY(y));
    }

    private static void advance(long nowNanos) {
        if (lastNanos < 0L) {
            lastNanos = nowNanos;
            return;
        }
        long diff = nowNanos - lastNanos;
        lastNanos = nowNanos;
        if (diff <= 0L) return;
        double dt = Math.min(0.12, diff * 1e-9);
        float decay = (float) Math.exp(-DECAY_RATE * dt);
        rollDeg *= decay;
        pitchDeg *= decay;
        yawDeg *= decay;
        if (Math.abs(rollDeg) < MIN_EPS) rollDeg = 0f;
        if (Math.abs(pitchDeg) < MIN_EPS) pitchDeg = 0f;
        if (Math.abs(yawDeg) < MIN_EPS) yawDeg = 0f;
    }

    private static void clampMagnitude() {
        double mag = Math.sqrt(rollDeg * rollDeg + pitchDeg * pitchDeg + yawDeg * yawDeg);
        if (mag > MAX_DEG && mag > 1e-6) {
            float scale = (float) (MAX_DEG / mag);
            rollDeg *= scale;
            pitchDeg *= scale;
            yawDeg *= scale;
        }
    }
}
