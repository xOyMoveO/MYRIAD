package com.myriad.combat;

import com.myriad.character.skills.huzuo.ActorEntity;
import com.myriad.game.lane.VisionSystem;
import java.util.function.Predicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Side-independent geometry for one assisted melee attempt. */
public final class MeleeAssistTargeting {
    private MeleeAssistTargeting() {}

    public static LivingEntity find(Player player, Predicate<LivingEntity> allowed) {
        return pick(player, target -> false, allowed, true);
    }

    /** Buffered presses can hit a native target (including enemy buildings) or an eligible graze. */
    static LivingEntity buffered(net.minecraft.server.level.ServerPlayer player) {
        return pick(player, target -> VanillaMeleeAttack.validTarget(player, target)
                        && player.level().getWorldBorder().isWithinBounds(target.blockPosition())
                        && (target instanceof com.myriad.game.lane.DefenseTowerEntity
                        // Costumed bodies permit a direct hit, never assisted grazing.
                        || target instanceof ActorEntity && (VisionSystem.tactical(player) || VisionSystem.canSeePosition(player, target.position()))
                        || BasicAttackAssist.canAssist(player, target)),
                target -> BasicAttackAssist.canAssist(player, target), BasicAttackAssist.enabled());
    }

    private static LivingEntity pick(Player player, Predicate<LivingEntity> nativeTarget,
            Predicate<LivingEntity> allowed, boolean allowGraze) {
        double reach = player.entityInteractionRange();
        if (reach <= 0) return null;
        var itemRange = player.getMainHandItem().get(DataComponents.ATTACK_RANGE);
        if (itemRange != null && itemRange.getClosesetHit(player, 1, EntitySelector.CAN_BE_PICKED)
                instanceof EntityHitResult hit) {
            return hit.getEntity() instanceof LivingEntity living && nativeTarget.test(living) ? living : null;
        }

        Vec3 start = player.getEyePosition();
        Vec3 limit = start.add(player.getLookAngle().scale(reach));
        var block = clip(player, start, limit, ClipContext.Block.OUTLINE);
        boolean stopped = block.getType() == HitResult.Type.BLOCK;
        Vec3 end = stopped ? block.getLocation() : limit;
        double distanceSquared = start.distanceToSqr(end);
        if (distanceSquared == 0) return null;

        // Use vanilla picking (including its pick radii), even for entities the player cannot damage.
        AABB search = new AABB(start, end).inflate(1.2 + BasicAttackAssist.MELEE_MAX_LATERAL);
        var exact = ProjectileUtil.getEntityHitResult(player, start, end, search,
                EntitySelector.CAN_BE_PICKED, distanceSquared);
        if (exact != null && start.distanceToSqr(exact.getLocation()) < distanceSquared) {
            return exact.getEntity() instanceof LivingEntity living && nativeTarget.test(living) ? living : null;
        }
        if (!allowGraze) return null;

        var collider = clip(player, start, end, ClipContext.Block.COLLIDER);
        if (collider.getType() == HitResult.Type.BLOCK) {
            stopped = true;
            end = collider.getLocation();
        }
        boolean longReach = reach > 4.5;
        BasicAttackAssist.Contact best = null;
        LivingEntity target = null;
        for (var entity : player.level().getEntities(player, search, EntitySelector.CAN_BE_PICKED)) {
            if (!(entity instanceof LivingEntity living) || !BasicAttackAssist.eligibleTarget(living)
                    || !player.isWithinEntityInteractionRange(living, 0)) continue;
            var contact = BasicAttackAssist.meleeConeContact(start, end, stopped, reach, living.getBoundingBox(),
                    longReach, BasicAttackAssist.DEFAULT_FRACTION);
            if (contact == null || !BasicAttackAssist.precedesMelee(contact, living, best, target)
                    || !allowed.test(living)
                    || !player.level().getWorldBorder().isWithinBounds(living.blockPosition())
                    || !player.hasLineOfSight(living)
                    || obstructed(player, start, contact.originalPoint())) continue;
            best = contact;
            target = living;
        }
        return target;
    }

    private static boolean obstructed(Player player, Vec3 start, Vec3 point) {
        return clip(player, start, point, ClipContext.Block.COLLIDER).getType() == HitResult.Type.BLOCK
                || clip(player, start, point, ClipContext.Block.OUTLINE).getType() == HitResult.Type.BLOCK;
    }

    private static HitResult clip(Player player, Vec3 start, Vec3 end, ClipContext.Block mode) {
        return player.level().clip(new ClipContext(start, end, mode, ClipContext.Fluid.NONE, player));
    }
}
