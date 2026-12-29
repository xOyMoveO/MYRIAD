package com.myriad.client.firstperson.blade;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;

/**
 * Real-time wall-clock decaying world-camera feedback for Chixiao (破军·赤霄 / chixiao_blade).
 *
 * <p>Strictly capped at {@code <= 0.70 deg} per axis, completely decoupled from hit-stop time warp,
 * obeys {@link LobbyClient#reducedMotion()}, and can be tuned or disabled via
 * {@code -Dmyriad.chixiaoCameraStrength=0..1}.
 */
public final class WarBladeCamera {
    public static final float MAX_DEG = 0.70f;
    private static final float DECAY_PER_SEC = 13.5f;

    private static float pitchDeg;
    private static float yawDeg;
    private static float rollDeg;
    private static long lastNanos;

    private WarBladeCamera() {}

    public static float configuredStrength() {
        String prop = System.getProperty("myriad.chixiaoCameraStrength", "1.0");
        try {
            return Math.clamp(Float.parseFloat(prop), 0f, 1f);
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }

    public static void reset() {
        pitchDeg = 0f;
        yawDeg = 0f;
        rollDeg = 0f;
        lastNanos = 0L;
    }

    /** Adds a graded, real-time decaying rotational kick (degrees, right-hand authored; mirrored for left hand). */
    public static void kick(float pitch, float yaw, float roll, boolean left, boolean reduced) {
        if (reduced) return;
        float strength = configuredStrength();
        if (strength <= 1e-4f) return;
        float mirror = left ? -1f : 1f;
        pitchDeg = Math.clamp(pitchDeg + pitch * strength, -MAX_DEG, MAX_DEG);
        yawDeg = Math.clamp(yawDeg + yaw * mirror * strength, -MAX_DEG, MAX_DEG);
        rollDeg = Math.clamp(rollDeg + roll * mirror * strength, -MAX_DEG, MAX_DEG);
    }

    /** Pure-math advance helper for both rendering and deterministic checks. */
    public static float[] sampleDecayed(float curPitch, float curYaw, float curRoll, double dtSec) {
        double dt = Math.clamp(dtSec, 0.0, 0.25);
        float decay = (float) Math.exp(-DECAY_PER_SEC * dt);
        float p = curPitch * decay;
        float y = curYaw * decay;
        float r = curRoll * decay;
        if (Math.abs(p) < 1e-4f) p = 0f;
        if (Math.abs(y) < 1e-4f) y = 0f;
        if (Math.abs(r) < 1e-4f) r = 0f;
        return new float[]{p, y, r};
    }

    public static void applyToWorld(PoseStack stack) {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null || !ClientDataHolder.modEnabled()
                || !"chixiao".equalsIgnoreCase(ClientDataHolder.characterId())
                || !mc.player.getMainHandItem().is(ModItems.CHIXIAO_BLADE.get())
                || !mc.options.getCameraType().isFirstPerson()
                || LobbyClient.reducedMotion()
                || configuredStrength() <= 1e-4f) {
            if (pitchDeg != 0f || yawDeg != 0f || rollDeg != 0f) reset();
            return;
        }

        long now = System.nanoTime();
        if (lastNanos == 0L) {
            lastNanos = now;
        } else if (!mc.isPaused()) {
            double dt = (now - lastNanos) * 1e-9;
            lastNanos = now;
            float[] next = sampleDecayed(pitchDeg, yawDeg, rollDeg, dt);
            pitchDeg = next[0];
            yawDeg = next[1];
            rollDeg = next[2];
        } else {
            lastNanos = now;
        }

        if (pitchDeg == 0f && yawDeg == 0f && rollDeg == 0f) return;
        float r = (float) Math.toRadians(Math.clamp(rollDeg, -MAX_DEG, MAX_DEG));
        float p = (float) Math.toRadians(Math.clamp(pitchDeg, -MAX_DEG, MAX_DEG));
        float y = (float) Math.toRadians(Math.clamp(yawDeg, -MAX_DEG, MAX_DEG));
        stack.mulPose(new Matrix4f().rotateZ(r).rotateX(p).rotateY(y));
    }
}
