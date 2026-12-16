package com.myriad.combat;

import com.myriad.character.CharacterType;
import com.myriad.player.PlayerDataProvider;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Side-independent geometry for melee targeting: passes through allies, prefers direct reticle hits, then sweeps. */
public final class MeleeAssistTargeting {
    private MeleeAssistTargeting() {}

    public static LivingEntity find(Player player, Predicate<LivingEntity> allowed) {
        return find(player, roleOf(player), allowed, false, BasicAttackAssist::isPriorityHero);
    }

    public static LivingEntity find(Player player, CharacterType role, Predicate<LivingEntity> allowed,
            boolean heroOnly, Predicate<LivingEntity> heroPredicate) {
        return pick(player, role, allowed, allowed, true, heroOnly, heroPredicate);
    }

    /** Direct + assist targeting for client reticle preview and authoritative melee intents. */
    public static LivingEntity resolve(Player player, CharacterType role, Predicate<LivingEntity> directAllowed,
            Predicate<LivingEntity> sweepAllowed, boolean allowSweep, boolean heroOnly,
            Predicate<LivingEntity> heroPredicate) {
        return pick(player, role, directAllowed, sweepAllowed, allowSweep, heroOnly, heroPredicate);
    }

    static LivingEntity assist(ServerPlayer player, boolean heroOnly) {
        CharacterType role = roleOf(player);
        Predicate<LivingEntity> direct = target -> VanillaMeleeAttack.validTarget(player, target)
                && player.level().getWorldBorder().isWithinBounds(target.blockPosition())
                && (target instanceof com.myriad.game.lane.DefenseTowerEntity || BasicAttackAssist.canAssist(player, target));
        return pick(player, role, direct, target -> BasicAttackAssist.canAssist(player, target),
                BasicAttackAssist.enabled(), heroOnly, BasicAttackAssist::isPriorityHero);
    }

    /** Buffered presses can hit a native target (including enemy buildings) or an eligible sweep target. */
    static LivingEntity buffered(ServerPlayer player) {
        return buffered(player, false);
    }

    static LivingEntity buffered(ServerPlayer player, boolean heroOnly) {
        return assist(player, heroOnly);
    }

    private static CharacterType roleOf(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            var data = PlayerDataProvider.get(serverPlayer);
            return data == null ? null : CharacterType.byId(data.getCharacterId());
        }
        return null;
    }

    private static LivingEntity pick(Player player, CharacterType role, Predicate<LivingEntity> directAllowed,
            Predicate<LivingEntity> sweepAllowed, boolean allowSweep, boolean heroOnly,
            Predicate<LivingEntity> heroPredicate) {
        double baseReach = player.entityInteractionRange();
        if (baseReach <= 0) return null;
        Vec3 start = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        if (look.lengthSqr() < 1e-8) return null;
        look = look.normalize();

        // 1) Direct reticle ray passing through allies/ambient entities (only hostile targets participate).
        Vec3 directLimit = start.add(look.scale(baseReach));
        var directBlock = clip(player, start, directLimit, ClipContext.Block.OUTLINE);
        boolean directStopped = directBlock.getType() == HitResult.Type.BLOCK;
        Vec3 directEnd = directStopped ? directBlock.getLocation() : directLimit;
        double directMaxSqr = start.distanceToSqr(directEnd);
        if (directMaxSqr <= 0) return null;

        AABB directSearch = new AABB(start, directEnd).inflate(1.0);
        LivingEntity directTarget = null;
        double directBestSqr = directMaxSqr;
        for (var entity : player.level().getEntities(player, directSearch, EntitySelector.CAN_BE_PICKED)) {
            if (!(entity instanceof LivingEntity living) || !directAllowed.test(living)) continue;
            if (heroOnly && !heroPredicate.test(living)) continue;
            if (!player.level().getWorldBorder().isWithinBounds(living.blockPosition())) continue;
            AABB box = living.getBoundingBox().inflate(living.getPickRadius());
            Vec3 hit = box.contains(start) ? start : box.clip(start, directEnd).orElse(null);
            if (hit == null) continue;
            double distSqr = start.distanceToSqr(hit);
            if (directStopped ? distSqr >= directBestSqr : distSqr > directBestSqr) continue;
            if (!player.hasLineOfSight(living) || obstructed(player, start, hit)) continue;
            directBestSqr = distSqr;
            directTarget = living;
        }
        if (directTarget != null) return directTarget;
        if (!allowSweep) return null;

        // 2) Assist fallback: forward capsule + narrow cone sweep with hero priority over minions.
        BasicAttackAssist.MeleeSweepProfile profile = BasicAttackAssist.meleeSweepProfile(role);
        if (!profile.active()) return null;
        double sweepReach = baseReach + profile.reachGrace();
        Vec3 sweepLimit = start.add(look.scale(sweepReach));
        var outline = clip(player, start, sweepLimit, ClipContext.Block.OUTLINE);
        boolean stopped = outline.getType() == HitResult.Type.BLOCK;
        Vec3 end = stopped ? outline.getLocation() : sweepLimit;
        var collider = clip(player, start, end, ClipContext.Block.COLLIDER);
        if (collider.getType() == HitResult.Type.BLOCK) {
            stopped = true;
            end = collider.getLocation();
        }
        if (start.distanceToSqr(end) <= 0) return null;

        double searchInflate = Math.max(1.0 + profile.lateralPadding(), sweepReach * 0.45);
        AABB search = new AABB(start, end).inflate(searchInflate);
        BasicAttackAssist.Contact best = null;
        LivingEntity target = null;
        boolean bestHero = false;
        for (var entity : player.level().getEntities(player, search, EntitySelector.CAN_BE_PICKED)) {
            if (!(entity instanceof LivingEntity living) || !BasicAttackAssist.eligibleTarget(living)
                    || !player.isWithinEntityInteractionRange(living, profile.reachGrace())) continue;
            if (heroOnly && !heroPredicate.test(living)) continue;
            if (!sweepAllowed.test(living)) continue;
            var contact = BasicAttackAssist.meleeSweepContact(start, look, end, stopped, sweepReach,
                    living.getBoundingBox(), profile);
            if (contact == null) continue;
            boolean candidateHero = heroPredicate.test(living);
            if (!BasicAttackAssist.precedesWithHeroPriority(contact, candidateHero, living.getId(),
                    best, bestHero, target == null ? 0 : target.getId())) continue;
            if (!player.level().getWorldBorder().isWithinBounds(living.blockPosition())
                    || !player.hasLineOfSight(living)
                    || obstructed(player, start, contact.originalPoint())) continue;
            best = contact;
            target = living;
            bestHero = candidateHero;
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
