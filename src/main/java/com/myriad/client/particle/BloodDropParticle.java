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
 * 击中溅血液滴粒子：Alpha 混合（不发光遮挡背景）、受重力与空气阻力影响、落地短暂滞留并随生命周期由鲜红转暗红。
 */
public final class BloodDropParticle extends SingleQuadParticle {
    private static final int MAX_ACTIVE = 280;
    private static final AtomicInteger ACTIVE_COUNT = new AtomicInteger();
    private static SpriteSet cachedSprites;

    private final float baseSize;
    private final float spinSpeed;
    private final float startR, startG, startB;
    private final float endR, endG, endB;
    private int groundedTicks;
    private boolean counted;

    private BloodDropParticle(ClientLevel level, double x, double y, double z,
                              double vx, double vy, double vz,
                              float size, int maxLifetime, float gravityScale,
                              boolean arterialBright, SpriteSet sprites, RandomSource random) {
        super(level, x, y, z, sprites.get(random));
        this.baseSize = size;
        this.quadSize = size * 0.72F;
        this.lifetime = Math.max(6, maxLifetime);
        this.gravity = gravityScale;
        this.friction = 0.94F;
        this.hasPhysics = true;
        this.xd = vx;
        this.yd = vy;
        this.zd = vz;
        this.roll = random.nextFloat() * Mth.TWO_PI;
        this.oRoll = this.roll;
        this.spinSpeed = (random.nextFloat() - 0.5F) * 0.34F;

        float shade = 0.88F + random.nextFloat() * 0.18F;
        if (arterialBright) {
            this.startR = Math.min(1.0F, 0.86F * shade);
            this.startG = 0.09F * shade;
            this.startB = 0.13F * shade;
        } else {
            this.startR = Math.min(1.0F, 0.68F * shade);
            this.startG = 0.05F * shade;
            this.startB = 0.09F * shade;
        }
        this.endR = this.startR * 0.52F;
        this.endG = this.startG * 0.45F;
        this.endB = this.startB * 0.55F;
        this.setColor(startR, startG, startB);
        this.setAlpha(0.95F);
        this.counted = true;
        ACTIVE_COUNT.incrementAndGet();
    }

    public static boolean canSpawn() {
        return cachedSprites != null && ACTIVE_COUNT.get() < MAX_ACTIVE;
    }

    public static int activeCount() {
        return ACTIVE_COUNT.get();
    }

    public static void resetBudget() {
        ACTIVE_COUNT.set(0);
    }

    public static void spawn(ClientLevel level, double x, double y, double z,
                             double vx, double vy, double vz,
                             float size, int lifetime, float gravityScale,
                             boolean arterialBright, RandomSource random) {
        SpriteSet sprites = cachedSprites;
        if (sprites == null || ACTIVE_COUNT.get() >= MAX_ACTIVE) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.particleEngine == null) {
            return;
        }
        mc.particleEngine.add(new BloodDropParticle(level, x, y, z, vx, vy, vz,
                size, lifetime, gravityScale, arterialBright, sprites, random));
    }

    @Override
    public void tick() {
        this.oRoll = this.roll;
        super.tick();
        if (this.removed) {
            return;
        }
        if (this.onGround) {
            this.xd *= 0.25D;
            this.zd *= 0.25D;
            this.groundedTicks++;
            if (this.groundedTicks >= 6) {
                this.remove();
                return;
            }
        } else {
            this.roll += this.spinSpeed;
        }
        float t = Math.clamp(this.age / (float) Math.max(1, this.lifetime), 0.0F, 1.0F);
        // 快速膨胀定型，随后缓慢收束并在落地或末段淡出。
        float sizeCurve = this.onGround
                ? 0.92F * (1.0F - this.groundedTicks / 6.5F)
                : (t < 0.18F ? Mth.lerp(t / 0.18F, 0.72F, 1.08F) : Mth.lerp((t - 0.18F) / 0.82F, 1.08F, 0.42F));
        this.quadSize = Math.max(0.012F, this.baseSize * sizeCurve);
        this.setColor(Mth.lerp(t, startR, endR), Mth.lerp(t, startG, endG), Mth.lerp(t, startB, endB));
        float groundFade = this.onGround ? (1.0F - this.groundedTicks / 6.0F) : 1.0F;
        float lifeFade = t > 0.65F ? (1.0F - (t - 0.65F) / 0.35F) : 1.0F;
        this.setAlpha(0.95F * groundFade * lifeFade);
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
        int block = Math.max(7, (packed >> 4) & 0xF);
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
            float size = 0.055F + random.nextFloat() * 0.045F;
            int life = 11 + random.nextInt(9);
            float grav = 0.78F + random.nextFloat() * 0.28F;
            return new BloodDropParticle(level, x, y, z, vx, vy, vz, size, life, grav,
                    random.nextFloat() < 0.65F, sprites, random);
        }
    }
}
