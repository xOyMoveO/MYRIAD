package com.myriad.combat;

import com.myriad.game.ModState;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.Packets;
import com.myriad.network.payload.HitBloodPayload;
import java.util.LinkedHashMap;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;

/**
 * 服务端击中溅血调度器：仅在实际扣血后触发，严格遵守战争迷雾可见性、训练场隔离与每目标频控预算。
 */
public final class HitBloodVisuals {
    private static final double BROADCAST_RADIUS_SQR = 40.0D * 40.0D;
    private static final Cadence CADENCE = new Cadence();

    private HitBloodVisuals() {}

    /** 纯装饰节流器：防止高频持续伤害或多人集火刷屏发包，暴击与致命一击可穿透常规节流。 */
    public static final class Cadence {
        private static final int MAX_TRACKED = 128;
        private final LinkedHashMap<UUID, Long> lastAt = new LinkedHashMap<>();

        public synchronized boolean allow(UUID targetId, long nowTick, boolean periodic, boolean priority) {
            Long prev = lastAt.get(targetId);
            if (prev != null && nowTick >= prev) {
                long gap = nowTick - prev;
                long minGap = priority ? 1L : (periodic ? 4L : 2L);
                if (gap < minGap) {
                    return false;
                }
            }
            if (lastAt.size() >= MAX_TRACKED && !lastAt.containsKey(targetId)) {
                lastAt.remove(lastAt.keySet().iterator().next());
            }
            lastAt.put(targetId, nowTick);
            return true;
        }

        public synchronized void clear() {
            lastAt.clear();
        }

        public synchronized void remove(UUID targetId) {
            lastAt.remove(targetId);
        }

        public synchronized int tracked() {
            return lastAt.size();
        }
    }

    public static boolean eligibleTarget(LivingEntity target) {
        if (target == null || target.isSpectator()) {
            return false;
        }
        if (target instanceof DefenseTowerEntity || target instanceof ArmorStand) {
            return false;
        }
        return true;
    }

    /** 将命中点定位在目标面向攻击者的躯干表面，避免埋在实体中心导致视角遮挡。 */
    public static Vec3 contactPoint(Entity source, LivingEntity target) {
        Vec3 center = target.getBoundingBox().getCenter();
        if (source == null || source == target) {
            return center;
        }
        Vec3 from = source.getEyePosition();
        Vec3 hit = target.getBoundingBox().clip(from, center).orElse(center);
        Vec3 outward = from.subtract(center);
        if (outward.lengthSqr() > 1.0E-6) {
            hit = hit.add(outward.normalize().scale(0.05D));
        }
        return hit;
    }

    /** 计算击中飞溅主方向（沿攻击推进方向，带轻微上扬趋势）。 */
    public static Vec3 impactDirection(Entity source, LivingEntity target) {
        if (source != null && source != target) {
            Vec3 delta = target.getBoundingBox().getCenter().subtract(source.getEyePosition());
            if (delta.lengthSqr() > 1.0E-6) {
                return delta.normalize();
            }
        }
        double yawRad = Math.toRadians(target.getYRot());
        return new Vec3(-Math.sin(yawRad), 0.15D, Math.cos(yawRad)).normalize();
    }

    public static HitBloodPayload buildPayload(Entity source, LivingEntity target,
                                               float actualDamage, float maxHealth,
                                               boolean critical, boolean periodic, boolean fatal) {
        Vec3 at = contactPoint(source, target);
        Vec3 dir = impactDirection(source, target);
        float ratio = Math.clamp(actualDamage / Math.max(1.0F, maxHealth), 0.0F, 1.0F);
        float intensity = Math.clamp(0.28F + ratio * 2.6F + (critical ? 0.28F : 0.0F) + (fatal ? 0.35F : 0.0F),
                0.22F, 1.0F);
        int flags = (critical ? HitBloodPayload.FLAG_CRIT : 0)
                | (fatal ? HitBloodPayload.FLAG_FATAL : 0)
                | (periodic ? HitBloodPayload.FLAG_PERIODIC : 0);
        return new HitBloodPayload(at.x, at.y, at.z,
                (float) dir.x, (float) dir.y, (float) dir.z, intensity, flags);
    }

    public static void emit(Entity source, LivingEntity target, float actualDamage, float maxHealth,
                            boolean critical, boolean periodic, boolean fatal) {
        if (!ModState.isEnabled() || !Float.isFinite(actualDamage) || actualDamage <= 0.0F) {
            return;
        }
        if (!eligibleTarget(target) || !(target.level() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        if (!CADENCE.allow(target.getUUID(), now, periodic, critical || fatal)) {
            return;
        }
        HitBloodPayload payload = buildPayload(source, target, actualDamage, maxHealth, critical, periodic, fatal);
        Vec3 at = new Vec3(payload.x(), payload.y(), payload.z());
        boolean trainingLevel = TrainingGround.isTraining(level);
        ServerPlayer attackerPlayer = source instanceof ServerPlayer sp ? sp : null;

        for (ServerPlayer viewer : level.players()) {
            if (viewer.position().distanceToSqr(at) > BROADCAST_RADIUS_SQR) {
                continue;
            }
            if (viewer != target && viewer != attackerPlayer) {
                if (trainingLevel && !TrainingGround.mayInteract(viewer, target)) {
                    continue;
                }
                if (!VisionSystem.canSee(viewer, target) || !VisionSystem.canSeePosition(viewer, at)) {
                    continue;
                }
            } else if (viewer == attackerPlayer && !VisionSystem.canSee(viewer, target)) {
                // 盲放技能命中战争迷雾中的敌方玩家时，不得通过溅血坐标泄露位置。
                continue;
            }
            Packets.sendToPlayer(viewer, payload);
        }
    }

    public static void clearAll() {
        CADENCE.clear();
    }

    public static void clearFor(UUID entityId) {
        CADENCE.remove(entityId);
    }
}
