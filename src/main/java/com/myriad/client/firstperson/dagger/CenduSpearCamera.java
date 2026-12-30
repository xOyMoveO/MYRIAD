package com.myriad.client.firstperson.dagger;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;

/**
 * Restrained real-time wall-clock decaying world-camera feedback for Cendu (渡卫·岑渡 / {@code liangchao_spear}).
 *
 * <p>Follows ADR 0009 camera-comfort discipline: strictly capped at {@code <= 0.65°} total angle,
 * decays monotonically in real wall-clock seconds, mirrors yaw/roll cleanly for left main-arm,
 * respects {@code LobbyClient.reducedMotion()} and client camera preference, and exposes
 * {@code -Dmyriad.cenduCameraStrength=0..1} (default {@code 1.0}).
 */
public final class CenduSpearCamera {
    public static final float MAX_ANGLE_DEG = 0.65f;
    private static final double DECAY_RATE = 10.8;
    private static final double MIN_EPS = 1e-4;

    private static float pitchDeg;
    private static float yawDeg;
    private static float rollDeg;
    private static long lastNanos;

    private CenduSpearCamera() {}

    public static void reset() {
        pitchDeg = 0f;
        yawDeg = 0f;
        rollDeg = 0f;
        lastNanos = 0L;
    }

    public static float configuredStrength() {
        String raw = System.getProperty("myriad.cenduCameraStrength");
        if (raw == null || raw.isBlank()) return 1.0f;
        try {
            return Math.clamp(Float.parseFloat(raw.trim()), 0.0f, 1.0f);
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }

    /** Injects a bounded visual impulse; yaw/roll mirror across the sagittal plane on left main arm. */
    public static void kick(float pitch, float yaw, float roll, boolean leftHand, boolean reduced) {
        if (!com.myriad.client.state.ClientPreferences.Option.CAMERA.on()) return;
        float strength = configuredStrength() * (reduced ? 0.25f : 1.0f);
        if (strength <= 0f) return;
        advance(System.nanoTime());
        float mirror = leftHand ? -1f : 1f;
        pitchDeg = clampAxis(pitchDeg + pitch * strength);
        yawDeg = clampAxis(yawDeg + yaw * mirror * strength);
        rollDeg = clampAxis(rollDeg + roll * mirror * strength);
        clampMagnitude();
    }

    /** Applies the current decaying offset to the world render PoseStack in {@code RivetWorldRollMixin}. */
    public static void applyToWorld(PoseStack stack) {
        if (stack == null) return;
        advance(System.nanoTime());
        if (Math.abs(pitchDeg) < MIN_EPS && Math.abs(yawDeg) < MIN_EPS && Math.abs(rollDeg) < MIN_EPS) {
            return;
        }
        float r = (float) Math.toRadians(rollDeg);
        float p = (float) Math.toRadians(pitchDeg);
        float y = (float) Math.toRadians(yawDeg);
        stack.mulPose(new Matrix4f().rotateZ(r).rotateX(p).rotateY(y));
    }

    /** Pure-math deterministic step helper for quantitative MotionChecks. */
    public static float[] sampleDecayed(float initPitch, float initYaw, float initRoll,
                                        double elapsedSeconds, boolean leftHand, boolean reduced) {
        float strength = configuredStrength() * (reduced ? 0.25f : 1.0f);
        float mirror = leftHand ? -1f : 1f;
        float p = clampAxis(initPitch * strength);
        float y = clampAxis(initYaw * mirror * strength);
        float r = clampAxis(initRoll * mirror * strength);
        float mag = (float) Math.sqrt(p * p + y * y + r * r);
        if (mag > MAX_ANGLE_DEG) {
            float s = MAX_ANGLE_DEG / mag;
            p *= s;
            y *= s;
            r *= s;
        }
        double decay = Math.exp(-DECAY_RATE * Math.max(0.0, elapsedSeconds));
        return new float[]{(float) (p * decay), (float) (y * decay), (float) (r * decay)};
    }

    public static float currentMagnitudeDeg() {
        return (float) Math.sqrt(pitchDeg * pitchDeg + yawDeg * yawDeg + rollDeg * rollDeg);
    }

    private static void advance(long nowNanos) {
        if (lastNanos == 0L) {
            lastNanos = nowNanos;
            return;
        }
        double dt = Math.clamp((nowNanos - lastNanos) * 1e-9, 0.0, 0.25);
        lastNanos = nowNanos;
        if (dt <= 0.0) return;
        double decay = Math.exp(-DECAY_RATE * dt);
        pitchDeg = (float) (pitchDeg * decay);
        yawDeg = (float) (yawDeg * decay);
        rollDeg = (float) (rollDeg * decay);
        if (Math.abs(pitchDeg) < MIN_EPS) pitchDeg = 0f;
        if (Math.abs(yawDeg) < MIN_EPS) yawDeg = 0f;
        if (Math.abs(rollDeg) < MIN_EPS) rollDeg = 0f;
    }

    private static float clampAxis(float deg) {
        if (!Float.isFinite(deg)) return 0f;
        return Math.clamp(deg, -MAX_ANGLE_DEG, MAX_ANGLE_DEG);
    }

    private static void clampMagnitude() {
        float mag = currentMagnitudeDeg();
        if (mag > MAX_ANGLE_DEG && mag > 1e-6f) {
            float scale = MAX_ANGLE_DEG / mag;
            pitchDeg *= scale;
            yawDeg *= scale;
            rollDeg *= scale;
        }
    }
}
