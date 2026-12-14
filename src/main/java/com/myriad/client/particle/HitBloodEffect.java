package com.myriad.client.particle;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.payload.HitBloodPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * 客户端击中溅血分层生成器：
 * - 第一层：沿受击冲击方向的高速喷溅锥（占 60%），强化打击穿透与方向感
 * - 第二层：创口表面的广角飞沫（占 25%），保证第一人称近战也能清晰读出受击瞬间
 * - 第三层：极短命低透明深红血雾（占 15%，低特效档位与远距自动裁切），补足轮廓体量
 */
public final class HitBloodEffect {
    private static final double MAX_DISTANCE = 36.0D;

    private HitBloodEffect() {}

    public static void reset() {
        BloodDropParticle.resetBudget();
        BloodMistParticle.resetBudget();
    }

    public static void receive(HitBloodPayload payload) {
        if (!ClientDataHolder.modEnabled() || !Option.BLOOD.on()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null || !BloodDropParticle.canSpawn()) {
            return;
        }
        if (mc.options.particles().get() == net.minecraft.server.level.ParticleStatus.MINIMAL) {
            return;
        }
        ClientLevel level = mc.level;
        Vec3 origin = new Vec3(payload.x(), payload.y(), payload.z());
        double dist = mc.gameRenderer.mainCamera().position().distanceTo(origin);
        if (dist > MAX_DISTANCE) {
            return;
        }

        // 结合「特效质量」与「视距 LOD」分级缩放粒子数量，杜绝团战过绘雪崩。
        int quality = Option.EFFECTS.value(); // 0=低, 1=中, 2=高
        float qualityScale = switch (quality) {
            case 0 -> 0.42F;
            case 1 -> 0.68F;
            default -> 1.0F;
        };
        float lodScale = dist <= 16.0D ? 1.0F
                : (float) Mth.lerp((dist - 16.0D) / (MAX_DISTANCE - 16.0D), 1.0D, 0.42D);
        float intensity = Math.clamp(payload.intensity(), 0.2F, 1.0F);
        boolean crit = payload.isCrit();
        boolean fatal = payload.isFatal();
        boolean periodic = payload.isPeriodic();

        float baseDrops = periodic
                ? 7.0F + intensity * 5.0F
                : 12.0F + intensity * 14.0F + (crit ? 6.0F : 0.0F) + (fatal ? 8.0F : 0.0F);
        int totalDrops = Math.clamp(Math.round(baseDrops * qualityScale * lodScale), 4, 34);
        int jetCount = Math.max(2, Math.round(totalDrops * 0.62F));
        int splashCount = Math.max(2, totalDrops - jetCount);
        int mistCount = quality == 0 || dist > 26.0D ? 0
                : Math.clamp(Math.round((2.0F + intensity * 2.5F + (crit || fatal ? 1.5F : 0.0F))
                        * (quality == 1 ? 0.65F : 1.0F) * lodScale), 1, 5);

        Vec3 dir = new Vec3(payload.dirX(), payload.dirY(), payload.dirZ());
        if (dir.lengthSqr() < 1.0E-6) {
            dir = new Vec3(0.0D, 0.2D, 1.0D);
        }
        dir = dir.normalize();
        Vec3 upRef = Math.abs(dir.y) > 0.92D ? new Vec3(1.0D, 0.0D, 0.0D) : new Vec3(0.0D, 1.0D, 0.0D);
        Vec3 right = dir.cross(upRef).normalize();
        Vec3 up = right.cross(dir).normalize();

        RandomSource random = level.getRandom();
        float speedBoost = 0.85F + intensity * 0.45F + (crit ? 0.18F : 0.0F) + (fatal ? 0.22F : 0.0F);

        // Layer 1: 沿受击方向的高速动脉喷溅锥（强方向性 + 弧线抛物线）
        for (int i = 0; i < jetCount; i++) {
            float coneAngle = random.nextFloat() * Mth.TWO_PI;
            float spread = (0.10F + random.nextFloat() * 0.48F) * (fatal ? 1.25F : 1.0F);
            Vec3 vDir = dir
                    .add(right.scale(Math.cos(coneAngle) * spread))
                    .add(up.scale(Math.sin(coneAngle) * spread))
                    .normalize();
            double speed = (0.16D + random.nextDouble() * 0.26D) * speedBoost;
            double vx = vDir.x * speed;
            double vy = vDir.y * speed + 0.08D + random.nextDouble() * 0.16D;
            double vz = vDir.z * speed;

            double jitter = 0.08D;
            double px = origin.x + (random.nextDouble() - 0.5D) * jitter;
            double py = origin.y + (random.nextDouble() - 0.5D) * jitter;
            double pz = origin.z + (random.nextDouble() - 0.5D) * jitter;

            float mass = random.nextFloat();
            float size = (0.048F + mass * 0.054F) * (crit || fatal ? 1.15F : 1.0F);
            int life = Math.round((10.0F + random.nextFloat() * 11.0F) * (fatal ? 1.2F : 1.0F));
            // 质量耦合重力：大血滴更重下落更快，细飞沫滞空略长。
            float gravity = 0.72F + mass * 0.42F;
            boolean bright = random.nextFloat() < (crit ? 0.72F : 0.58F);
            BloodDropParticle.spawn(level, px, py, pz, vx, vy, vz, size, life, gravity, bright, random);
        }

        // Layer 2: 创口广角飞溅（包含朝向攻击者的回溅微珠，近战读感极强）
        for (int i = 0; i < splashCount; i++) {
            double theta = random.nextDouble() * Mth.TWO_PI;
            double zBias = random.nextDouble() * 1.4D - 0.55D;
            Vec3 radial = right.scale(Math.cos(theta))
                    .add(up.scale(Math.sin(theta)))
                    .add(dir.scale(zBias))
                    .normalize();
            double speed = (0.08D + random.nextDouble() * 0.17D) * speedBoost;
            double vx = radial.x * speed;
            double vy = Math.max(-0.04D, radial.y * speed + 0.06D + random.nextDouble() * 0.12D);
            double vz = radial.z * speed;

            double px = origin.x + (random.nextDouble() - 0.5D) * 0.14D;
            double py = origin.y + (random.nextDouble() - 0.5D) * 0.14D;
            double pz = origin.z + (random.nextDouble() - 0.5D) * 0.14D;

            float mass = random.nextFloat();
            float size = 0.036F + mass * 0.042F;
            int life = 8 + random.nextInt(10);
            float gravity = 0.68F + mass * 0.35F;
            BloodDropParticle.spawn(level, px, py, pz, vx, vy, vz, size, life, gravity,
                    random.nextFloat() < 0.45F, random);
        }

        // Layer 3: 命中瞬间深红血雾（短命快散，低画质自动关闭）
        for (int i = 0; i < mistCount; i++) {
            double speed = (0.03D + random.nextDouble() * 0.06D) * speedBoost;
            double vx = dir.x * speed + (random.nextDouble() - 0.5D) * 0.045D;
            double vy = dir.y * speed + 0.015D + random.nextDouble() * 0.035D;
            double vz = dir.z * speed + (random.nextDouble() - 0.5D) * 0.045D;

            double px = origin.x + (random.nextDouble() - 0.5D) * 0.16D;
            double py = origin.y + (random.nextDouble() - 0.5D) * 0.16D;
            double pz = origin.z + (random.nextDouble() - 0.5D) * 0.16D;

            float startSize = 0.09F + random.nextFloat() * 0.06F;
            float endSize = (0.26F + random.nextFloat() * 0.14F) * (crit || fatal ? 1.25F : 1.0F);
            int life = 6 + random.nextInt(5);
            float alpha = 0.34F + intensity * 0.16F;
            BloodMistParticle.spawn(level, px, py, pz, vx, vy, vz, startSize, endSize, life, alpha, random);
        }
    }
}
