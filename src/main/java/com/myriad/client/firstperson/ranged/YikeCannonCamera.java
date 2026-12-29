package com.myriad.client.firstperson.ranged;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;

/**
 * Real-time decaying first-person world camera feedback for Yike (虹轨·伊珂, {@code hong_lie}).
 *
 * <p>Strictly bounded within {@code <= 0.70 deg}, driven by real wall-clock nanoseconds
 * (never frozen by pause or hit-stop), respects {@link LobbyClient#reducedMotion()}, and can be
 * scaled or disabled via {@code -Dmyriad.yikeCameraStrength=0..1}.
 */
public final class YikeCannonCamera {
    public static final float MAX_DEGREES = 0.70f;
    private static final float STRENGTH = parseStrength();

    private static float pitchDeg;
    private static float rollDeg;
    private static long lastNanos;

    private YikeCannonCamera() {}

    private static float parseStrength() {
        String raw = System.getProperty("myriad.yikeCameraStrength");
        if (raw == null || raw.isBlank()) return 1.0f;
        try {
            return Math.clamp(Float.parseFloat(raw.trim()), 0f, 1f);
        } catch (NumberFormatException ignored) {
            return 1.0f;
        }
    }

    public static void reset() {
        pitchDeg = 0f;
        rollDeg = 0f;
        lastNanos = 0L;
    }

    /** Adds a bounded camera impulse in degrees. */
    public static void impulse(float pitchDeltaDeg, float rollDeltaDeg) {
        if (STRENGTH <= 0f) return;
        float mult = LobbyClient.reducedMotion() ? 0.35f : 1.0f;
        pitchDeg = Math.clamp(pitchDeg + pitchDeltaDeg * mult * STRENGTH, -MAX_DEGREES, MAX_DEGREES);
        rollDeg = Math.clamp(rollDeg + rollDeltaDeg * mult * STRENGTH, -MAX_DEGREES, MAX_DEGREES);
    }

    /** Triggers graded feedback for confirmed cannon poses and skills. */
    public static void onMove(Move move, boolean left) {
        float side = left ? -1f : 1f;
        switch (move) {
            case CANNON_BASIC -> impulse(0.20f, 0.12f * side);
            case CANNON_SHOT -> impulse(0.36f, 0.22f * side);
            case FIXED_SHOT -> impulse(0.50f, 0.28f * side);
            case MOBILE_SHOT -> impulse(0.28f, 0.18f * side);
            case HEAVY_FIRE -> impulse(0.66f, 0.38f * side);
            case DENIAL -> impulse(-0.10f, -0.22f * side);
            case BARRIER -> impulse(0.10f, 0.14f * side);
            case CALIBRATE, MARK_TICK -> impulse(0.08f, 0.08f * side);
            default -> {}
        }
    }

    /** Subtle mechanical lock-in thump when entering Fixed/Mobile stance or Prismatic Beam. */
    public static void onStanceTransition(int newMode, boolean left) {
        float side = left ? -1f : 1f;
        switch (newMode) {
            case 1 -> impulse(-0.18f, 0.14f * side); // Fixed artillery grounded lock
            case 2 -> impulse(0.12f, -0.16f * side); // Mobile array agile ready
            case 3 -> impulse(0.42f, 0.24f * side);  // Prismatic beam ignition kick
            default -> {}
        }
    }

    /** Advances exponential decay using real wall-clock nanoseconds and applies to the world stack. */
    public static void apply(PoseStack stack) {
        long now = System.nanoTime();
        if (lastNanos != 0L) {
            double dtSec = Math.clamp((now - lastNanos) * 1e-9, 0.0, 0.10);
            float decay = (float) Math.exp(-13.0 * dtSec);
            pitchDeg *= decay;
            rollDeg *= decay;
            if (Math.abs(pitchDeg) < 1e-4f) pitchDeg = 0f;
            if (Math.abs(rollDeg) < 1e-4f) rollDeg = 0f;
        }
        lastNanos = now;
        if (pitchDeg == 0f && rollDeg == 0f) return;

        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()
                || !"yike".equals(ClientDataHolder.characterId())
                || !mc.options.getCameraType().isFirstPerson()
                || mc.gui.screen() != null
                || !mc.player.getMainHandItem().is(ModItems.HONG_LIE.get())) {
            reset();
            return;
        }
        if (pitchDeg != 0f) stack.rotate(Axis.XP.rotationDegrees(-pitchDeg));
        if (rollDeg != 0f) stack.rotate(Axis.ZP.rotationDegrees(rollDeg));
    }

    /** Pure-math inspection helpers for quantitative verification. */
    public static float currentPitchDeg() { return pitchDeg; }

    public static float currentRollDeg() { return rollDeg; }
}
