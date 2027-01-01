package com.myriad.combat;

import com.myriad.character.CharacterType;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.lane.LaneMinionEntity;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.lane.VisionSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.Arrays;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A temporary hitbox for basic attacks. All entity and projectile collision shapes stay unchanged. */
public final class BasicAttackAssist {
    public static final double MAX_PADDING = 0.30;
    public static final double DEFAULT_FRACTION = 0.15;
    public static final double MELEE_MIN_LATERAL = 0.28;
    public static final double MELEE_MAX_LATERAL = 0.62;
    public static final double MELEE_SPEAR_LATERAL = 0.28;
    public static final double MELEE_CLOSE_DISTANCE = 1.8;
    public static final double MELEE_CLOSE_HALF_ANGLE = Math.toRadians(24);
    public static final double MELEE_STANDARD_HALF_ANGLE = Math.toRadians(18);
    public static final double MELEE_MAX_VERTICAL_OFFSET = 0.55;
    public static final double PROJECTILE_HORIZONTAL_ASSIST = 0.24;
    public static final double PROJECTILE_DISTANCE_ASSIST_PER_BLOCK = 0.014;
    public static final double PROJECTILE_MAX_DISTANCE_ASSIST = 0.14;
    public static final double PROJECTILE_MIN_VERTICAL_ASSIST = 0.22;
    public static final double PROJECTILE_MAX_VERTICAL_ASSIST = 0.32;
    public static final double MAX_PROJECTILE_EXTRA_PADDING =
            PROJECTILE_HORIZONTAL_ASSIST + PROJECTILE_MAX_DISTANCE_ASSIST;
    private static final double SERVER_FRACTION = "0".equals(System.getProperty("myriad.basicAttackAssistFraction"))
            ? 0 : DEFAULT_FRACTION;

    private BasicAttackAssist() {}

    public record Contact(Vec3 point, Vec3 originalPoint, double offsetSquared, double distanceSquared) {}

    public static boolean enabled() {
        return SERVER_FRACTION > 0;
    }

    public static boolean eligibleTarget(LivingEntity target) {
        return target.isAlive() && !(target instanceof DefenseTowerEntity) && !target.isSpectator()
                && !(target instanceof Player player && player.isCreative());
    }

    public static boolean canAssist(ServerPlayer attacker, LivingEntity target) {
        if (com.myriad.game.intro.Trial.owns(attacker) && "luoxia".equals(PlayerDataProvider.get(attacker).getCharacterId())) return false;
        return target != attacker && eligibleTarget(target) && SkillTargets.hostile(attacker, target)
                && (VisionSystem.tactical(attacker) ? VisionSystem.canLock(attacker, target)
                        : !target.isInvisible() && !target.isInvisibleTo(attacker) && VisionSystem.canSee(attacker, target))
                && (target instanceof ServerPlayer hero && TrainingGround.canFight(hero)
                        && CharacterType.byId(PlayerDataProvider.get(hero).getCharacterId()) != null
                        || target instanceof LaneMinionEntity && LaneSystem.factionOf(target) != null
                        || target instanceof com.myriad.game.realm.SkyCombat
                        || MonsterManager.isMonster(target)
                        || JiarenManager.isJiaren(target.getUUID()));
    }

    public static Contact contact(Vec3 start, Vec3 end, boolean blockedAtEnd, double maxDistance,
            AABB original, double existingRadius) {
        return contact(start, end, blockedAtEnd, maxDistance, original, existingRadius, SERVER_FRACTION);
    }

    /** Call after checking the native hit. The caller verifies the path to originalPoint. */
    public static Contact contact(Vec3 start, Vec3 end, boolean blockedAtEnd, double maxDistance,
            AABB original, double existingRadius, double fraction) {
        double x = Math.min(original.getXsize() * fraction, MAX_PADDING);
        double y = Math.min(original.getYsize() * fraction, MAX_PADDING);
        double z = Math.min(original.getZsize() * fraction, MAX_PADDING);
        if (x <= existingRadius && y <= existingRadius && z <= existingRadius) return null;

        AABB expanded = original.inflate(Math.max(x, existingRadius), Math.max(y, existingRadius),
                Math.max(z, existingRadius));
        Vec3 hit = expanded.contains(start) ? start : expanded.clip(start, end).orElse(null);
        if (hit == null) return null;
        double distanceSquared = start.distanceToSqr(hit);
        if (blockedAtEnd && distanceSquared >= start.distanceToSqr(end)) return null;

        Vec3 nearest = nearestOnSegment(start, end, original);
        Vec3 originalPoint = closestInBox(nearest, original);
        if (start.distanceToSqr(originalPoint) > maxDistance * maxDistance) return null;
        return new Contact(hit, originalPoint, nearest.distanceToSqr(originalPoint), distanceSquared);
    }

    public static boolean precedes(Contact candidate, int candidateId, Contact incumbent, int incumbentId) {
        if (incumbent == null) return true;
        int offset = Double.compare(candidate.offsetSquared, incumbent.offsetSquared);
        if (offset != 0) return offset < 0;
        int distance = Double.compare(candidate.distanceSquared, incumbent.distanceSquared);
        return distance < 0 || distance == 0 && candidateId < incumbentId;
    }

    public static boolean isHeroLikeTarget(LivingEntity target) {
        return target instanceof Player || JiarenManager.isJiaren(target.getUUID());
    }

    /** Single-target narrow cone assist for melee attacks: resolves close-range strafing without AoE cleave. */
    public static Contact meleeConeContact(Vec3 start, Vec3 end, boolean blockedAtEnd, double maxDistance,
            AABB original, boolean longReach, double fraction) {
        if (fraction <= 0) return null;
        Vec3 ray = end.subtract(start);
        if (ray.lengthSqr() < 1e-12) return null;
        Vec3 nearest = nearestOnSegment(start, end, original);
        Vec3 originalPoint = closestInBox(nearest, original);
        if (ray.dot(originalPoint.subtract(start)) <= 0) return null;
        double forwardSquared = start.distanceToSqr(originalPoint);
        if (forwardSquared > maxDistance * maxDistance) return null;
        double rayDistanceSquared = start.distanceToSqr(nearest);
        if (blockedAtEnd && rayDistanceSquared >= start.distanceToSqr(end)) return null;
        if (Math.abs(nearest.y - originalPoint.y) > MELEE_MAX_VERTICAL_OFFSET) return null;

        double forward = Math.sqrt(forwardSquared);
        double maxLateral;
        if (longReach) {
            maxLateral = MELEE_SPEAR_LATERAL;
        } else {
            double halfAngle = forward < MELEE_CLOSE_DISTANCE ? MELEE_CLOSE_HALF_ANGLE : MELEE_STANDARD_HALF_ANGLE;
            maxLateral = Math.min(MELEE_MAX_LATERAL, Math.max(MELEE_MIN_LATERAL, forward * Math.tan(halfAngle)));
        }
        double offsetSquared = nearest.distanceToSqr(originalPoint);
        if (offsetSquared > maxLateral * maxLateral) return null;
        return new Contact(nearest, originalPoint, offsetSquared, rayDistanceSquared);
    }

    /** Prefer smaller angular/lateral deviation; give heroes a slight edge over minions in crowded fights. */
    public static boolean precedesMelee(Contact candidate, LivingEntity candidateEntity,
            Contact incumbent, LivingEntity incumbentEntity) {
        if (incumbent == null) return true;
        double candidateScore = candidate.offsetSquared * (isHeroLikeTarget(candidateEntity) ? 0.65 : 1.0);
        double incumbentScore = incumbent.offsetSquared * (isHeroLikeTarget(incumbentEntity) ? 0.65 : 1.0);
        int score = Double.compare(candidateScore, incumbentScore);
        if (score != 0) return score < 0;
        int distance = Double.compare(candidate.distanceSquared, incumbent.distanceSquared);
        return distance < 0 || distance == 0 && candidateEntity.getId() < incumbentEntity.getId();
    }

    /** Additive projectile grazing box so narrow player widths never cancel out horizontal assist. */
    public static Contact projectileContact(Vec3 start, Vec3 end, boolean blockedAtEnd, double maxDistance,
            AABB original, double existingRadius, double traveled) {
        if (SERVER_FRACTION <= 0) return null;
        double extraHorizontal = PROJECTILE_HORIZONTAL_ASSIST
                + Math.clamp(traveled * PROJECTILE_DISTANCE_ASSIST_PER_BLOCK, 0, PROJECTILE_MAX_DISTANCE_ASSIST);
        double extraVertical = Math.min(Math.max(original.getYsize() * SERVER_FRACTION, PROJECTILE_MIN_VERTICAL_ASSIST),
                PROJECTILE_MAX_VERTICAL_ASSIST);
        double padH = existingRadius + extraHorizontal;
        double padV = existingRadius + extraVertical;
        AABB expanded = original.inflate(padH, padV, padH);
        Vec3 hit = expanded.contains(start) ? start : expanded.clip(start, end).orElse(null);
        if (hit == null) return null;
        double distanceSquared = start.distanceToSqr(hit);
        if (blockedAtEnd && distanceSquared >= start.distanceToSqr(end)) return null;

        Vec3 nearest = nearestOnSegment(start, end, original);
        Vec3 originalPoint = closestInBox(nearest, original);
        if (start.distanceToSqr(originalPoint) > maxDistance * maxDistance) return null;
        return new Contact(hit, originalPoint, nearest.distanceToSqr(originalPoint), distanceSquared);
    }

    /** Gentle launch-time aim magnetism for ranged basic attacks; preserves direct aim on any hostile entity. */
    public static Vec3 magnetizedAim(ServerPlayer shooter, Vec3 origin, Vec3 rawLook, double range,
            double maxAngleDegrees, double directRadius) {
        if (rawLook.lengthSqr() < 1e-6) return rawLook;
        Vec3 look = rawLook.normalize();
        if (!enabled() || maxAngleDegrees <= 0 || range <= 0) return look;

        Vec3 desired = origin.add(look.scale(range));
        var segment = ProjectileBasicAttack.clip(shooter, origin, desired);
        Vec3 rayEnd = segment.end();
        double maxDist = origin.distanceTo(rayEnd);
        if (maxDist < 0.4) return look;

        // If the raw aim ray already directly hits a hostile target (including towers), keep exact aim.
        AABB directBox = new AABB(origin, rayEnd).inflate(Math.max(0.05, directRadius));
        for (LivingEntity hostile : shooter.level().getEntitiesOfClass(LivingEntity.class, directBox,
                t -> t != shooter && t.isAlive() && !t.isSpectator()
                        && !(t instanceof Player p && p.isCreative())
                        && SkillTargets.hostile(shooter, t)
                        && (VisionSystem.tactical(shooter) ? VisionSystem.canLock(shooter, t)
                            : VisionSystem.canSee(shooter, t) && !t.isInvisibleTo(shooter)))) {
            AABB expanded = hostile.getBoundingBox().inflate(directRadius);
            if (expanded.contains(origin) || expanded.clip(origin, rayEnd).isPresent()) {
                return look;
            }
        }

        double maxAngleRad = Math.toRadians(maxAngleDegrees);
        double minCos = Math.cos(maxAngleRad);
        double searchPad = Math.min(maxDist * Math.tan(maxAngleRad) + 1.0, 3.0);
        AABB search = new AABB(origin, rayEnd).inflate(searchPad);
        LivingEntity best = null;
        Vec3 bestDir = null;
        double bestScore = Double.MAX_VALUE;
        double bestDistSqr = Double.MAX_VALUE;

        for (LivingEntity candidate : shooter.level().getEntitiesOfClass(LivingEntity.class, search,
                t -> canAssist(shooter, t))) {
            AABB box = candidate.getBoundingBox();
            Vec3 aimPoint = new Vec3(box.getCenter().x, box.minY + box.getYsize() * 0.58, box.getCenter().z);
            Vec3 delta = aimPoint.subtract(origin);
            double distSqr = delta.lengthSqr();
            if (distSqr < 0.16 || distSqr > maxDist * maxDist) continue;
            double dist = Math.sqrt(distSqr);
            // Never pull an intentional lead shot backwards onto a moving target's stale position.
            if (isLeadingMovingTarget(origin, look, aimPoint, dist, candidate)) continue;
            Vec3 dir = delta.scale(1.0 / dist);
            double cos = Math.clamp(look.dot(dir), -1.0, 1.0);
            if (cos < minCos) continue;

            double angle = Math.acos(cos);
            double score = angle * (isHeroLikeTarget(candidate) ? 0.80 : 1.0);
            if (score > bestScore || (score == bestScore && (distSqr > bestDistSqr
                    || distSqr == bestDistSqr && best != null && candidate.getId() > best.getId()))) {
                continue;
            }
            var toTarget = ProjectileBasicAttack.clip(shooter, origin, aimPoint);
            if (toTarget.blocked()) continue;
            best = candidate;
            bestDir = dir;
            bestScore = score;
            bestDistSqr = distSqr;
        }
        return bestDir != null ? bestDir : look;
    }

    private static boolean isLeadingMovingTarget(Vec3 origin, Vec3 look, Vec3 aimPoint, double dist,
            LivingEntity candidate) {
        Vec3 motion = horizontalMotion(candidate);
        if (motion.lengthSqr() < 0.04 * 0.04) return false;
        Vec3 rayPoint = origin.add(look.scale(dist));
        Vec3 horizontalOffset = new Vec3(rayPoint.x - aimPoint.x, 0.0, rayPoint.z - aimPoint.z);
        return horizontalOffset.dot(motion.normalize()) > 0.08;
    }

    private static Vec3 horizontalMotion(LivingEntity entity) {
        Vec3 stepped = new Vec3(entity.getX() - entity.xo, 0.0, entity.getZ() - entity.zo);
        Vec3 delta = entity.getDeltaMovement();
        Vec3 vel = new Vec3(delta.x, 0.0, delta.z);
        return stepped.lengthSqr() >= vel.lengthSqr() ? stepped : vel;
    }

    private static Vec3 nearestOnSegment(Vec3 start, Vec3 end, AABB box) {
        Vec3 direction = end.subtract(start);
        double before = slope(start, direction, box);
        if (before >= 0) return start;

        // Squared separation is quadratic between crossings of the six box planes. Find the
        // first zero of its piecewise linear derivative, which also resolves parallel faces.
        double[] times = {crossing(box.minX, start.x, direction.x), crossing(box.maxX, start.x, direction.x),
                crossing(box.minY, start.y, direction.y), crossing(box.maxY, start.y, direction.y),
                crossing(box.minZ, start.z, direction.z), crossing(box.maxZ, start.z, direction.z)};
        Arrays.sort(times);
        double previous = 0;
        for (double time : times) {
            if (time <= previous) continue;
            double after = slope(start.add(direction.scale(time)), direction, box);
            if (after >= 0) {
                double nearestTime = previous + (time - previous) * (-before / (after - before));
                return start.add(direction.scale(nearestTime));
            }
            before = after;
            previous = time;
        }
        return end;
    }

    private static double crossing(double plane, double start, double direction) {
        return direction == 0 ? 1 : Math.clamp((plane - start) / direction, 0, 1);
    }

    private static double slope(Vec3 point, Vec3 direction, AABB box) {
        return direction.dot(point.subtract(closestInBox(point, box)));
    }

    private static Vec3 closestInBox(Vec3 point, AABB box) {
        return new Vec3(Math.clamp(point.x, box.minX, box.maxX), Math.clamp(point.y, box.minY, box.maxY),
                Math.clamp(point.z, box.minZ, box.maxZ));
    }
}
