package com.myriad.combat.effect;

import com.myriad.game.duel.DuelClock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** 统一击退缓冲：一次击退生效后，目标在接下来的 20 tick 内免疫新的击退。 */
public final class KnockbackBuffer {
    public static final int BUFFER_TICKS = 20;
    private static final Map<UUID, Long> NEXT_ALLOWED = new HashMap<>();
    private static final Map<UUID, Long> IMPULSES = new HashMap<>();

    private KnockbackBuffer() { }

    /** 供当前原版击退 Mixin 使用；返回 false 时应取消本次击退。 */
    public static boolean allow(LivingEntity target) {
        if (target instanceof com.myriad.game.lane.DefenseTowerEntity) return false;
        long now = DuelClock.now(target);
        long next = NEXT_ALLOWED.getOrDefault(target.getUUID(), Long.MIN_VALUE);
        if (now < next) return false;
        NEXT_ALLOWED.put(target.getUUID(), now + BUFFER_TICKS);
        IMPULSES.merge(target.getUUID(), 1L, Long::sum);
        return true;
    }

    /** 供技能直接施加击退速度时使用。 */
    public static boolean apply(LivingEntity target, Vec3 motion) {
        if (!allow(target)) return false;
        double factor = com.myriad.character.skills.rivet.EmergencyStrut.knockbackMultiplier(target);
        target.setDeltaMovement(motion.multiply(factor, 1, factor));
        target.syncVelocity=true;
        return true;
    }

    public static boolean apply(net.minecraft.server.level.ServerPlayer source, LivingEntity target, Vec3 motion) {
        if (!apply(target,motion)) return false;
        if (motion.horizontalDistanceSqr()>0) com.myriad.game.realm.SkyDescent.displaced(source,target);
        return true;
    }

    /** Skill-owned pushes can explicitly replace a prior impulse while preserving interruption identity. */
    public static long beginIndependent(LivingEntity target) {
        NEXT_ALLOWED.put(target.getUUID(), DuelClock.now(target) + BUFFER_TICKS);
        return IMPULSES.merge(target.getUUID(), 1L, Long::sum);
    }

    public static void clear(UUID targetId) {
        NEXT_ALLOWED.remove(targetId);
        IMPULSES.remove(targetId);
    }

    public static void clearAll() {
        NEXT_ALLOWED.clear();
        IMPULSES.clear();
    }

    public static boolean recentlyForced(LivingEntity target) {
        return DuelClock.now(target) < NEXT_ALLOWED.getOrDefault(target.getUUID(), Long.MIN_VALUE);
    }
    /** Identifies a newly accepted explicit impulse, independently of ordinary gravity/landing. */
    public static long impulseToken(LivingEntity target) {
        return IMPULSES.getOrDefault(target.getUUID(), Long.MIN_VALUE);
    }
}
