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
    public static final double PROJECTILE_MAX_EXTRA_PADDING = 0.28;
    public static final double HERO_PRIORITY_OFFSET_ADVANTAGE = 0.35;
    private static final double SERVER_FRACTION = "0".equals(System.getProperty("myriad.basicAttackAssistFraction"))
            ? 0 : DEFAULT_FRACTION;

    private BasicAttackAssist() {}

    public record Contact(Vec3 point, Vec3 originalPoint, double offsetSquared, double distanceSquared) {}

    public record MeleeSweepProfile(double reachGrace, double lateralPadding, double verticalPadding,
                                    double cosHalfAngle) {
        public static final MeleeSweepProfile DISABLED = new MeleeSweepProfile(0, 0, 0, 1.0);
        public boolean active() { return lateralPadding > 0 || cosHalfAngle < 1.0; }
    }

    public static MeleeSweepProfile meleeSweepProfile(CharacterType role) {
        if (!enabled()) return MeleeSweepProfile.DISABLED;
        if (role == null) return new MeleeSweepProfile(0.35, 0.55, 0.35, Math.cos(Math.toRadians(20.0)));
        return switch (role) {
            case FENJUE, CHIXIAO, RIVET ->
                    new MeleeSweepProfile(0.45, 0.68, 0.40, Math.cos(Math.toRadians(24.0)));
            case YINGXIAO, SULAN, KEHENG ->
                    new MeleeSweepProfile(0.30, 0.48, 0.35, Math.cos(Math.toRadians(18.0)));
            case CENDU ->
                    new MeleeSweepProfile(0.0, 0.38, 0.32, Math.cos(Math.toRadians(10.0)));
            default ->
                    new MeleeSweepProfile(0.35, 0.55, 0.35, Math.cos(Math.toRadians(20.0)));
        };
    }

    public static double meleeReachGrace(ServerPlayer player) {
        if (!enabled() || player == null) return 0;
        var data = PlayerDataProvider.get(player);
        return meleeSweepProfile(data == null ? null : CharacterType.byId(data.getCharacterId())).reachGrace();
    }

    public static boolean isPriorityHero(LivingEntity target) {
        return target instanceof Player || JiarenManager.isJiaren(target.getUUID());
    }

    public static boolean enabled() {
        return SERVER_FRACTION > 0;
    }

    public static boolean eligibleTarget(LivingEntity target) {
        return target.isAlive() && !(target instanceof DefenseTowerEntity) && !target.isSpectator()
                && !(target instanceof Player player && player.isCreative());
    }

    public static boolean canAssist(ServerPlayer attacker, LivingEntity target) {
        return target != attacker && eligibleTarget(target) && SkillTargets.hostile(attacker, target)
                && !target.isInvisible() && !target.isInvisibleTo(attacker) && VisionSystem.canSee(attacker, target)
                && (target instanceof ServerPlayer hero && TrainingGround.canFight(hero)
                        && CharacterType.byId(PlayerDataProvider.get(hero).getCharacterId()) != null
                        || target instanceof LaneMinionEntity && LaneSystem.factionOf(target) != null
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

    /** Additive horizontal/vertical graze padding for basic projectiles so narrow shots still gain assist. */
    public static Contact projectileContact(Vec3 start, Vec3 end, boolean blockedAtEnd, double maxDistance,
            AABB original, double existingRadius) {
        if (!enabled()) return null;
        double extraX = Math.min(Math.max(original.getXsize() * 0.35, 0.16), PROJECTILE_MAX_EXTRA_PADDING);
        double extraY = Math.min(Math.max(original.getYsize() * 0.15, 0.16), PROJECTILE_MAX_EXTRA_PADDING);
        double extraZ = Math.min(Math.max(original.getZsize() * 0.35, 0.16), PROJECTILE_MAX_EXTRA_PADDING);
        AABB expanded = original.inflate(existingRadius + extraX, existingRadius + extraY, existingRadius + extraZ);
        Vec3 hit = expanded.contains(start) ? start : expanded.clip(start, end).orElse(null);
        if (hit == null) return null;
        double distanceSquared = start.distanceToSqr(hit);
        if (blockedAtEnd && distanceSquared >= start.distanceToSqr(end)) return null;

        Vec3 nearest = nearestOnSegment(start, end, original);
        Vec3 originalPoint = closestInBox(nearest, original);
        if (start.distanceToSqr(originalPoint) > maxDistance * maxDistance) return null;
        return new Contact(hit, originalPoint, nearest.distanceToSqr(originalPoint), distanceSquared);
    }

    /** Forward capsule + narrow cone fallback for melee basic attacks; still bounded by real reach and line of sight. */
    public static Contact meleeSweepContact(Vec3 start, Vec3 look, Vec3 end, boolean blockedAtEnd,
            double maxDistance, AABB original, MeleeSweepProfile profile) {
        if (profile == null || !profile.active()) return null;
        Vec3 nearest = nearestOnSegment(start, end, original);
        Vec3 originalPoint = closestInBox(nearest, original);
        double originalDistSqr = start.distanceToSqr(originalPoint);
        if (originalDistSqr > maxDistance * maxDistance) return null;

        AABB expanded = original.inflate(profile.lateralPadding(), profile.verticalPadding(), profile.lateralPadding());
        Vec3 boxHit = expanded.contains(start) ? start : expanded.clip(start, end).orElse(null);

        boolean coneHit = false;
        if (boxHit == null) {
            if (originalDistSqr < 1e-6) {
                coneHit = true;
            } else {
                Vec3 toOrig = originalPoint.subtract(start);
                double origDist = Math.sqrt(originalDistSqr);
                double cos = look.dot(toOrig) / origDist;
                if (cos >= profile.cosHalfAngle() && Math.abs(toOrig.y) <= Math.max(1.25, origDist * 0.70)) {
                    coneHit = true;
                }
            }
        }
        if (boxHit == null && !coneHit) return null;

        Vec3 hit = boxHit != null ? boxHit : originalPoint;
        double distanceSquared = start.distanceToSqr(hit);
        if (blockedAtEnd && distanceSquared >= start.distanceToSqr(end)) return null;
        return new Contact(hit, originalPoint, nearest.distanceToSqr(originalPoint), distanceSquared);
    }

    public static boolean precedes(Contact candidate, int candidateId, Contact incumbent, int incumbentId) {
        if (incumbent == null) return true;
        int offset = Double.compare(candidate.offsetSquared, incumbent.offsetSquared);
        if (offset != 0) return offset < 0;
        int distance = Double.compare(candidate.distanceSquared, incumbent.distanceSquared);
        return distance < 0 || distance == 0 && candidateId < incumbentId;
    }

    /** Prefer enemy heroes over nearby minions during assist fallback unless the reticle clearly favors the minion. */
    public static boolean precedesWithHeroPriority(Contact candidate, boolean candidateHero, int candidateId,
            Contact incumbent, boolean incumbentHero, int incumbentId) {
        if (incumbent == null) return true;
        if (candidateHero != incumbentHero) {
            double candidateOffset = Math.sqrt(candidate.offsetSquared);
            double incumbentOffset = Math.sqrt(incumbent.offsetSquared);
            if (candidateHero) {
                if (candidateOffset <= incumbentOffset + HERO_PRIORITY_OFFSET_ADVANTAGE) return true;
            } else if (incumbentOffset <= candidateOffset + HERO_PRIORITY_OFFSET_ADVANTAGE) {
                return false;
            }
        }
        return precedes(candidate, candidateId, incumbent, incumbentId);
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
