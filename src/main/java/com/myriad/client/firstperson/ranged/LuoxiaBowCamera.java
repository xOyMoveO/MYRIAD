package com.myriad.client.firstperson.ranged;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;

/**
 * Real-time decaying first-person world camera feedback for Luoxia (落霞, {@code guixia_bow}).
 *
 * <p>Strictly bounded within {@code <= 0.70 deg}, driven by real wall-clock delta time
 * (never frozen by pause/hit-stop), respects {@link LobbyClient#reducedMotion()}, and can be
 * scaled or disabled via {@code -Dmyriad.luoxiaCameraStrength=0..1}.
 */
public final class LuoxiaBowCamera {
    public static final float MAX_DEGREES = 0.70f;
    private static final float STRENGTH = parseStrength();

    private static float pitchDeg;
    private static float rollDeg;
    private static long lastNanos;

    private LuoxiaBowCamera() {}

    private static float parseStrength() {
        String raw = System.getProperty("myriad.luoxiaCameraStrength");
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

    /** Triggers graded release feedback by skill, sweet-spot, and main-hand side. */
    public static void onRelease(int skill, boolean sweetSpot, boolean left) {
        float side = left ? -1f : 1f;
        switch (skill) {
            case 7 -> impulse(0.66f, 0.42f * side); // R-B: Sunset Line heavy lance
            case 5 -> impulse(0.56f, 0.36f * side); // E-B: Last Sun heavy pierce
            case 6 -> impulse(0.28f, 0.22f * side); // R-A: Thousand Feathers volley round
            case 4 -> impulse(0.22f, 0.18f * side); // E-A: Feather Burst rapid shot
            case 2 -> impulse(0.26f, 0.24f * side); // Q: Dusk Mark flat snap
            case 1 -> impulse(sweetSpot ? 0.46f : 0.38f, (sweetSpot ? 0.30f : 0.24f) * side); // P-B full draw
            default -> impulse(sweetSpot ? 0.34f : 0.20f, (sweetSpot ? 0.24f : 0.14f) * side); // P-A / basic
        }
    }

    /** Triggers directional banking impulse on W: Slant Step entry. */
    public static void onStep(float stepDirDeg) {
        double rad = Math.toRadians(stepDirDeg);
        float roll = (float) (-Math.sin(rad) * 0.44);
        float pitch = (float) (Math.cos(rad) * 0.14);
        impulse(pitch, roll);
    }

    /** Advances exponential decay using real wall-clock nanoseconds and applies to the world stack. */
    public static void apply(PoseStack stack) {
        long now = System.nanoTime();
        if (lastNanos != 0L) {
            double dtSec = Math.clamp((now - lastNanos) * 1e-9, 0.0, 0.10);
            float decay = (float) Math.exp(-13.5 * dtSec);
            pitchDeg *= decay;
            rollDeg *= decay;
            if (Math.abs(pitchDeg) < 1e-4f) pitchDeg = 0f;
            if (Math.abs(rollDeg) < 1e-4f) rollDeg = 0f;
        }
        lastNanos = now;
        if (pitchDeg == 0f && rollDeg == 0f) return;

        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !ClientDataHolder.modEnabled()
                || !"luoxia".equals(ClientDataHolder.characterId())
                || !mc.options.getCameraType().isFirstPerson()
                || mc.gui.screen() != null
                || !mc.player.getMainHandItem().is(ModItems.GUIXIA_BOW.get())) {
            reset();
            return;
        }
        if (pitchDeg != 0f) stack.rotate(Axis.XP.rotationDegrees(-pitchDeg));
        if (rollDeg != 0f) stack.rotate(Axis.ZP.rotationDegrees(rollDeg));
    }

    /** Pure-math helper for quantitative verification of bounds and real-time decay. */
    public static float currentPitchDeg() { return pitchDeg; }

    public static float currentRollDeg() { return rollDeg; }
}
