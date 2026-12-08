package com.myriad.client;

import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.game.lobby.LobbyAstrolabeVisual;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.registry.ModItems;
import com.myriad.registry.ModParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display.ItemDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Owns client-side myriad:lobby visual motion policy, astrolabe spin/bob phase,
 * deep-space nebula dome drift phase, and lightweight rift + astrolabe particle curtains.
 *
 * All motion & particle rates honor LobbyClient.reducedMotion() / HudLayoutConfig.menuAnimations().
 */
public final class LobbyVisuals {
    public static final float NORMAL_ASTROLABE_SPIN_RAD_PER_TICK = 0.0085F;
    public static final float NORMAL_ASTROLABE_BOB_AMPLITUDE = 0.12F;
    public static final float NORMAL_ASTROLABE_BOB_RAD_PER_TICK = 0.045F;
    public static final float NORMAL_NEBULA_DRIFT_RAD_PER_TICK = 0.00038F;
    public static final float NORMAL_PARTICLE_DENSITY = 1.0F;
    public static final float REDUCED_PARTICLE_DENSITY = 0.15F;

    private static final double INV_SQRT2 = 1.0 / Math.sqrt(2.0);
    private static final RandomSource RANDOM = RandomSource.create();

    public record MotionPolicy(
            boolean reducedMotion,
            float astrolabeSpinRadPerTick,
            float astrolabeBobAmplitude,
            float nebulaDriftRadPerTick,
            float particleDensityScale) {
        public boolean animationsPaused() {
            return astrolabeSpinRadPerTick == 0.0F
                    && astrolabeBobAmplitude == 0.0F
                    && nebulaDriftRadPerTick == 0.0F;
        }
    }

    private static final MotionPolicy FULL_MOTION = new MotionPolicy(
            false,
            NORMAL_ASTROLABE_SPIN_RAD_PER_TICK,
            NORMAL_ASTROLABE_BOB_AMPLITUDE,
            NORMAL_NEBULA_DRIFT_RAD_PER_TICK,
            NORMAL_PARTICLE_DENSITY);

    private static final MotionPolicy REDUCED_MOTION = new MotionPolicy(
            true,
            0.0F,
            0.0F,
            0.0F,
            REDUCED_PARTICLE_DENSITY);

    private static float prevAstrolabeYawRad;
    private static float astrolabeYawRad;
    private static float prevAstrolabeBobPhase;
    private static float astrolabeBobPhase;
    private static float prevNebulaDriftRad;
    private static float nebulaDriftRad;
    private static float lastSkyPartialTick;
    private static int particleTickCounter;

    private LobbyVisuals() {}

    /** Pure-state policy lookup for deterministic client checks and render/tick gating. */
    public static MotionPolicy motionPolicy(boolean reducedMotion) {
        return reducedMotion ? REDUCED_MOTION : FULL_MOTION;
    }

    /** Current active motion policy derived from HudLayoutConfig.menuAnimations() / LobbyClient.reducedMotion(). */
    public static MotionPolicy motionPolicy() {
        return motionPolicy(LobbyClient.reducedMotion());
    }

    public static boolean isInLobby(Level level) {
        return LobbyMap.isLobby(level);
    }

    public static boolean isInLobby() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && isInLobby(mc.level);
    }

    public static boolean isLobbyAstrolabe(ItemDisplay display) {
        if (display == null || !isInLobby(display.level())) return false;
        var state = display.itemRenderState();
        return state != null && state.itemStack().is(ModItems.LOBBY_ASTROLABE.get());
    }

    /** Advances internal motion accumulators by one tick under the supplied policy (testable without a world). */
    public static void advanceMotion(MotionPolicy policy) {
        prevAstrolabeYawRad = astrolabeYawRad;
        prevAstrolabeBobPhase = astrolabeBobPhase;
        prevNebulaDriftRad = nebulaDriftRad;
        if (policy.astrolabeSpinRadPerTick() != 0.0F) {
            astrolabeYawRad = wrapRadians(astrolabeYawRad + policy.astrolabeSpinRadPerTick());
        }
        if (policy.astrolabeBobAmplitude() != 0.0F) {
            astrolabeBobPhase = wrapRadians(astrolabeBobPhase + NORMAL_ASTROLABE_BOB_RAD_PER_TICK);
        }
        if (policy.nebulaDriftRadPerTick() != 0.0F) {
            nebulaDriftRad = wrapRadians(nebulaDriftRad + policy.nebulaDriftRadPerTick());
        }
    }

    public static float astrolabeYawRadians(float partialTick) {
        return Mth.lerp(partialTick, prevAstrolabeYawRad, unwrapTarget(prevAstrolabeYawRad, astrolabeYawRad));
    }

    /** Vertical bobbing offset in local ItemDisplay space (pre-scaled by LobbyAstrolabeVisual.SCALE). */
    public static float astrolabeBobLocalOffset(float partialTick) {
        MotionPolicy policy = motionPolicy();
        if (policy.astrolabeBobAmplitude() == 0.0F) return 0.0F;
        float phase = Mth.lerp(partialTick, prevAstrolabeBobPhase, unwrapTarget(prevAstrolabeBobPhase, astrolabeBobPhase));
        return (Mth.sin(phase) * policy.astrolabeBobAmplitude()) / LobbyAstrolabeVisual.SCALE;
    }

    public static float nebulaDriftRadians(float partialTick) {
        return Mth.lerp(partialTick, prevNebulaDriftRad, unwrapTarget(prevNebulaDriftRad, nebulaDriftRad));
    }

    public static void setLastSkyPartialTick(float partialTick) {
        lastSkyPartialTick = partialTick;
    }

    public static float lastSkyPartialTick() {
        return lastSkyPartialTick;
    }

    public static void reset() {
        prevAstrolabeYawRad = 0.0F;
        astrolabeYawRad = 0.0F;
        prevAstrolabeBobPhase = 0.0F;
        astrolabeBobPhase = 0.0F;
        prevNebulaDriftRad = 0.0F;
        nebulaDriftRad = 0.0F;
        lastSkyPartialTick = 0.0F;
        particleTickCounter = 0;
    }

    public static void tick(Minecraft mc) {
        if (mc == null || mc.isPaused() || !isInLobby(mc.level)) {
            return;
        }
        MotionPolicy policy = motionPolicy();
        advanceMotion(policy);
        emitLobbyParticles(mc, mc.level, policy);
    }

    private static void emitLobbyParticles(Minecraft mc, ClientLevel level, MotionPolicy policy) {
        ParticleStatus status = mc.options.particles().get();
        if (status == ParticleStatus.MINIMAL && (particleTickCounter & 3) != 0) {
            particleTickCounter++;
            return;
        }
        particleTickCounter++;

        float scale = policy.particleDensityScale();
        if (status == ParticleStatus.DECREASED) {
            scale *= 0.55F;
        } else if (status == ParticleStatus.MINIMAL) {
            scale *= 0.25F;
        }

        // 1) Central Astrolabe stardust motes orbiting softly around ASTROLABE_VISUAL_POS
        int coreCount = scaledCount(2, scale);
        for (int i = 0; i < coreCount; i++) {
            emitAstrolabeStardust(mc, LobbyMap.ASTROLABE_VISUAL_POS);
        }

        // 2) West Xianxia Rift — warm gold / cream luminous veil along curved arc (X=-36..-34, Y=44..91, Z=-15..15)
        int xianxiaCount = scaledCount(4, scale);
        for (int i = 0; i < xianxiaCount; i++) {
            emitXianxiaArcParticle(mc);
        }

        // 3) NE Steampunk Rift — warm amber-orange sparks along diagonal curved arc (u=45..47, v=-13.8..13.8, Y=47..91)
        int steampunkCount = scaledCount(4, scale);
        for (int i = 0; i < steampunkCount; i++) {
            emitSteampunkArcParticle(mc);
        }

        // 4) East Sci-Fi Rift — vivid violet-purple & cyan-white shimmer along curved arc (X=34..36, Y=44..92, Z=-15..15)
        int scifiCount = scaledCount(4, scale);
        for (int i = 0; i < scifiCount; i++) {
            emitScifiArcParticle(mc);
        }
    }

    /** Deterministic expected-count sampling so fractional reduced-motion scales (~0.15) emit ~85% fewer particles. */
    public static int scaledCount(int baseCount, float densityScale) {
        if (baseCount <= 0 || densityScale <= 0.0F) return 0;
        float expected = baseCount * densityScale;
        int whole = Mth.floor(expected);
        float frac = expected - whole;
        return whole + (RANDOM.nextFloat() < frac ? 1 : 0);
    }

    private static void emitAstrolabeStardust(Minecraft mc, Vec3 center) {
        double angle = RANDOM.nextDouble() * Math.TAU;
        double radius = 1.6 + RANDOM.nextDouble() * 1.9;
        double x = center.x + Math.cos(angle) * radius;
        double y = center.y + (RANDOM.nextDouble() - 0.5) * 3.8;
        double z = center.z + Math.sin(angle) * radius;
        if (RANDOM.nextFloat() < 0.22F) {
            spawnParticle(mc, ParticleTypes.END_ROD, x, y, z, 0.0, 0.012, 0.0, 28);
        } else if (RANDOM.nextFloat() < 0.45F) {
            // Warm golden-amber heart shimmer
            spawnSpiritMote(mc, x, y, z, 1.0F, 0.85F, 0.45F, 26);
        } else {
            // Luminous pale-cyan cosmic dust
            spawnSpiritMote(mc, x, y, z, 0.64F, 0.92F, 1.0F, 28);
        }
    }

    private static void emitXianxiaArcParticle(Minecraft mc) {
        double wy = 44.0 + RANDOM.nextDouble() * 48.0;
        double ny = (wy - 68.0) / 26.0;
        double halfZ = 14.8 * Math.sqrt(Math.max(0.0, 1.0 - 0.72 * ny * ny));
        double arcBow = 2.6 * (1.0 - ny * ny);
        double sign = RANDOM.nextBoolean() ? 1.0 : -1.0;
        double z = sign * halfZ + (RANDOM.nextDouble() - 0.5) * 1.6;
        double x = Math.min(-33.5, -35.5 + arcBow - 0.015 * z * z) + (RANDOM.nextDouble() - 0.3) * 1.4;
        boolean cream = RANDOM.nextFloat() < 0.42F;
        spawnSpiritMote(mc, x, wy, z,
                1.0F,
                cream ? 0.96F : 0.84F,
                cream ? 0.76F : 0.40F,
                34);
    }

    private static void emitSteampunkArcParticle(Minecraft mc) {
        double wy = 47.0 + RANDOM.nextDouble() * 45.0;
        double ny = (wy - 69.0) / 24.0;
        double halfV = 13.8 * Math.sqrt(Math.max(0.0, 1.0 - 0.72 * ny * ny));
        double arcBow = 2.2 * (1.0 - ny * ny);
        double sign = RANDOM.nextBoolean() ? 1.0 : -1.0;
        double v = sign * halfV + (RANDOM.nextDouble() - 0.5) * 1.6;
        double u = Math.max(44.2, 46.5 - arcBow + 0.014 * v * v) + (RANDOM.nextDouble() - 0.5) * 1.2;
        double x = (u + v) * INV_SQRT2;
        double z = (-u + v) * INV_SQRT2;
        if (RANDOM.nextFloat() < 0.25F) {
            spawnParticle(mc, ParticleTypes.SMALL_FLAME, x, wy, z, 0.0, 0.025, 0.0, 26);
        } else {
            boolean brightAmber = RANDOM.nextFloat() < 0.45F;
            spawnSpiritMote(mc, x, wy, z,
                    1.0F,
                    brightAmber ? 0.72F : 0.48F,
                    brightAmber ? 0.28F : 0.14F,
                    32);
        }
    }

    private static void emitScifiArcParticle(Minecraft mc) {
        double wy = 44.0 + RANDOM.nextDouble() * 49.0;
        double ny = (wy - 68.0) / 26.5;
        double halfZ = 14.8 * Math.sqrt(Math.max(0.0, 1.0 - 0.72 * ny * ny));
        double arcBow = 2.6 * (1.0 - ny * ny);
        double sign = RANDOM.nextBoolean() ? 1.0 : -1.0;
        double z = sign * halfZ + (RANDOM.nextDouble() - 0.5) * 1.6;
        double x = Math.max(33.5, 35.5 - arcBow + 0.015 * z * z) + (RANDOM.nextDouble() - 0.7) * 1.4;
        boolean cyanWhite = RANDOM.nextFloat() < 0.38F;
        spawnSpiritMote(mc, x, wy, z,
                cyanWhite ? 0.72F : 0.74F,
                cyanWhite ? 0.94F : 0.36F,
                1.0F,
                34);
    }

    private static void spawnSpiritMote(Minecraft mc, double x, double y, double z,
            float r, float g, float b, int lifetime) {
        var particle = mc.particleEngine.createParticle(ModParticles.SPIRIT_MOTE.get(), x, y, z, r, g, b);
        if (particle != null) {
            particle.setLifetime(lifetime);
        }
    }

    private static void spawnParticle(Minecraft mc, ParticleOptions options,
            double x, double y, double z, double vx, double vy, double vz, int lifetime) {
        var particle = mc.particleEngine.createParticle(options, x, y, z, vx, vy, vz);
        if (particle != null) {
            particle.setLifetime(lifetime);
        }
    }

    private static float wrapRadians(float rad) {
        float twoPi = (float) Math.TAU;
        rad %= twoPi;
        return rad < 0.0F ? rad + twoPi : rad;
    }

    private static float unwrapTarget(float prev, float next) {
        float twoPi = (float) Math.TAU;
        float diff = next - prev;
        if (diff < -Math.PI) return next + twoPi;
        if (diff > Math.PI) return next - twoPi;
        return next;
    }
}
