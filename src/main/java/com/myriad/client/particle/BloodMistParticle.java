package com.myriad.client.particle;

import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;

/**
 * 击中血雾粒子：极短寿命、低透明度 Alpha 混合，提供命中瞬间的体量轮廓与二次动势（低特效档位自动跳过）。
 */
public final class BloodMistParticle extends SingleQuadParticle {
    private static final int MAX_ACTIVE = 64;
    private static final AtomicInteger ACTIVE_COUNT = new AtomicInteger();
    private static SpriteSet cachedSprites;

    private final float startSize;
    private final float endSize;
    private final float peakAlpha;
    private final float spinSpeed;
    private boolean counted;

    private BloodMistParticle(ClientLevel level, double x, double y, double z,
                              double vx, double vy, double vz,
                              float startSize, float endSize, int maxLifetime, float peakAlpha,
                              SpriteSet sprites, RandomSource random) {
        super(level, x, y, z, sprites.get(random));
        this.startSize = startSize;
        this.endSize = endSize;
        this.peakAlpha = peakAlpha;
        this.quadSize = startSize;
        this.lifetime = Math.max(5, maxLifetime);
        this.gravity = 0.04F;
        this.friction = 0.84F;
        this.hasPhysics = false;
        this.xd = vx;
        this.yd = vy;
        this.zd = vz;
        this.roll = random.nextFloat() * Mth.TWO_PI;
        this.oRoll = this.roll;
        this.spinSpeed = (random.nextFloat() - 0.5F) * 0.14F;
        float shade = 0.85F + random.nextFloat() * 0.18F;
        this.setColor(0.64F * shade, 0.05F * shade, 0.08F * shade);
        this.setAlpha(peakAlpha * 0.65F);
        this.counted = true;
        ACTIVE_COUNT.incrementAndGet();
    }

    public static void resetBudget() {
        ACTIVE_COUNT.set(0);
    }

    public static void spawn(ClientLevel level, double x, double y, double z,
                             double vx, double vy, double vz,
                             float startSize, float endSize, int lifetime, float peakAlpha,
                             RandomSource random) {
        SpriteSet sprites = cachedSprites;
        if (sprites == null || ACTIVE_COUNT.get() >= MAX_ACTIVE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.particleEngine == null) {
            return;
        }
        mc.particleEngine.add(new BloodMistParticle(level, x, y, z, vx, vy, vz,
                startSize, endSize, lifetime, peakAlpha, sprites, random));
    }

    @Override
    public void tick() {
        this.oRoll = this.roll;
        super.tick();
        if (this.removed) {
            return;
        }
        this.roll += this.spinSpeed;
        float t = Math.clamp(this.age / (float) Math.max(1, this.lifetime), 0.0F, 1.0F);
        float easeOut = 1.0F - (1.0F - t) * (1.0F - t);
        this.quadSize = Mth.lerp(easeOut, startSize, endSize);
        float alphaCurve = t < 0.2F ? Mth.lerp(t / 0.2F, 0.65F, 1.0F) : (1.0F - (t - 0.2F) / 0.8F);
        this.setAlpha(peakAlpha * Math.max(0.0F, alphaCurve * alphaCurve));
    }

    @Override
    public void remove() {
        if (this.counted) {
            this.counted = false;
            ACTIVE_COUNT.updateAndGet(v -> Math.max(0, v - 1));
        }
        super.remove();
    }

    @Override
    protected int getLightCoords(float partialTick) {
        int packed = super.getLightCoords(partialTick);
        int block = Math.max(6, (packed >> 4) & 0xF);
        int sky = (packed >> 20) & 0xF;
        return (sky << 20) | (block << 4);
    }

    @Override
    protected Layer getLayer() {
        return Layer.TRANSLUCENT;
    }

    public static final class Provider implements ParticleProvider<SimpleParticleType> {
        private final SpriteSet sprites;

        public Provider(SpriteSet sprites) {
            this.sprites = sprites;
            cachedSprites = sprites;
        }

        @Override
        public Particle createParticle(SimpleParticleType options, ClientLevel level,
                                       double x, double y, double z,
                                       double vx, double vy, double vz, RandomSource random) {
            if (ACTIVE_COUNT.get() >= MAX_ACTIVE) {
                return null;
            }
            return new BloodMistParticle(level, x, y, z, vx, vy, vz,
                    0.12F, 0.34F, 7 + random.nextInt(4), 0.44F, sprites, random);
        }
    }
}
