package com.myriad.game.ai.tactics;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.skills.fenjue.LavaCageSkill;
import com.myriad.character.skills.hanze.AbsoluteZeroSkill;
import com.myriad.character.skills.hanze.FrozenExpanseSkill;
import com.myriad.character.skills.keheng.BeyondOneSecondSkill;
import com.myriad.character.skills.keheng.DelayedBoundarySkill;
import com.myriad.character.skills.tianxing.NineThunderSkill;
import com.myriad.character.skills.xuanchen.PairedPortalSkill;
import com.myriad.character.skills.xuanchen.SealedBoundarySkill;
import com.myriad.character.skills.yike.DistantBombardment;
import com.myriad.character.skills.yunsheng.CloudEscortSkill;
import com.myriad.character.skills.yunsheng.ConvergingChorusSkill;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.player.PlayerDataProvider;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Placement codes are 100 + candidate index, including the two passive candidates. */
public final class AiSkillPlacement {
    private AiSkillPlacement() {}

    static final int W = 103;
    static final int E_A = 104;
    static final int R_A = 106;
    static final int R_B = 107;

    /** Live placement range depends on the owner's rank and current covenant. */
    public static double placementRange(ServerPlayer player, int placementType) {
        var skill = FirstGroupSkills.node(PlayerDataProvider.get(player).getCharacterId(), placementType - 100);
        return skill == null || !skill.needsPoint() ? 0 : skill.pointRange(AbilityRuntime.context(player, skill));
    }

    static boolean isAimAligned(ServerPlayer p, Vec3 target, double angle) {
        Vec3 to = target.subtract(p.getEyePosition());
        return p.getLookAngle().dot(to) >= Math.cos(Math.toRadians(angle)) * to.length();
    }

    enum Status { WAITING, CONFIRMED, CANCELLED }
    record Resolution(Status status, Vec3 point, long retryAt) {
        static final Resolution WAIT = new Resolution(Status.WAITING, null, 0);
    }

    /** Check the actual ray result against the intended recipient, including after a delayed turn. */
    static boolean covers(AiObservation obs, java.util.UUID recipient, Vec3 point, double radius) {
        if (recipient == null) return true;
        if (recipient.equals(obs.self().playerId())) return obs.self().pos().distanceToSqr(point) <= radius * radius;
        for (var ally : obs.allies()) {
            if (ally.alive() && recipient.equals(ally.id())) return ally.pos().distanceToSqr(point) <= radius * radius;
        }
        return false;
    }

    /** Real ticks start when the gateway opens a preview. Policy owns target choice and safety. */
    static final class Selection {
        private long started = -1;

        void begin(long now) { if (!active()) started = now; }
        boolean active() { return started >= 0; }
        void reset() { started = -1; }

        Resolution step(ServerPlayer player, AiObservation obs, AiActionGateway actions, long now,
                Vec3 aim, boolean landing, boolean wall, Predicate<Vec3> safe) {
            long age = now - started;
            var data = PlayerDataProvider.get(player);
            int type = data.getPlacementType();
            if (active() && type != 0 && aim != null && age >= 0 && age < 15) {
                if (obs.self().stunned() || obs.self().silenced()
                        || !isAimAligned(player, aim, 13)) return Resolution.WAIT;
                var point = AbilityTargeting.ground(player, placementRange(player, type), landing);
                double tolerance = wall ? 1.45 : landing ? 1.8 : 2.5;
                if (point == null || point.distanceToSqr(aim) > tolerance * tolerance) {
                    if (age < 6) return Resolution.WAIT;
                } else if (safe.test(point) && actions.confirmPlacement(player).accepted()) {
                    reset();
                    return new Resolution(Status.CONFIRMED, point, 0);
                }
            }
            if (data.getPlacementType() != 0) actions.cancelPlacement(player);
            reset();
            return new Resolution(Status.CANCELLED, null, now + 14);
        }
    }

    static double range(CharacterType hero, int type) {
        var skill = FirstGroupSkills.node(hero.getId(), type - 100);
        if (skill == null || !skill.needsPoint()) return 0;
        if (skill instanceof PairedPortalSkill) return PairedPortalSkill.range(skill.maxRank());
        if (skill instanceof CloudEscortSkill) return CloudEscortSkill.COVENANT_RANGE;
        return skill.pointRange(null);
    }

    static boolean leap(CharacterType hero, int type) {
        return type == R_A && (hero == CharacterType.CHIXIAO || hero == CharacterType.FENJUE);
    }

    static Vec3 predict(CharacterType hero, int type, AiObservation obs, AiDifficulty difficulty,
            AiReactionBuffer.TrackedEnemy focus, AiSupportPlan support) {
        Vec3 from = obs.self().pos();
        Vec3 point;
        if (hero == CharacterType.QINGLUO) {
            if (support == null) return null;
            point = support.aim();
            // Cover both players when possible without pulling the edge off the injured teammate.
            if (difficulty != AiDifficulty.EASY && from.distanceToSqr(point) > 1) {
                double shift = type == E_A ? 2.1 : 3.5;
                point = point.lerp(from, Math.min(.5, shift / from.distanceTo(point)));
            }
        } else {
            if (focus == null || !focus.isCurrentlyVisible() || !focus.hasLineOfSight) return null;
            point = focus.lastKnownPos;
            if (from.distanceTo(point) > range(hero, type) + 1.8) return null;
            Vec3 axis = point.subtract(from).multiply(1, 0, 1).normalize();
            if (hero == CharacterType.HANZE && type == W) {
                boolean pursuing = focus.lastKnownVel.dot(axis) < -.06;
                if (from.distanceToSqr(point) <= 6.5 * 6.5 || pursuing) {
                    point = point.subtract(axis.scale(Math.min(2.1, from.distanceTo(point) * .47)));
                } else if (difficulty != AiDifficulty.EASY) {
                    point = point.add(axis.scale(1.4));
                }
                if (!AiHeroCombatRouter.isWallPlacementAllySafe(obs, point)) return null;
            } else {
                if (leap(hero, type)) point = point.subtract(axis.scale(.9)); // avoid landing inside a body
                if (!focus.crowdControlled) {
                    double ticks = switch (difficulty) {
                        case EASY -> 0;
                        case NORMAL -> leap(hero, type) || type == E_A ? 6 : 4;
                        case HARD -> leap(hero, type) || type == E_A ? 11 : 7;
                    };
                    if (ticks > 0) point = point.add(focus.lead(ticks, 3, difficulty));
                }
                point = coverGroup(hero, type, obs, difficulty, focus, point);
            }
        }
        return groundAim(from, point, range(hero, type));
    }

    /** Move a damaging field just far enough to cover another visible hero.
     * Do not give up the primary target, a previous hit, or a purpose-built retreat cast. */
    public static Vec3 coverGroup(CharacterType hero, int type, AiObservation obs, AiDifficulty tier,
            AiReactionBuffer.TrackedEnemy focus, Vec3 center) {
        if (tier == AiDifficulty.EASY || obs.visibleEnemies().size() < 2 || focus == null
                || !focus.isCurrentlyVisible() || !focus.hasLineOfSight) return center;
        double radius = switch (hero) {
            case HANZE -> type == E_A ? AbsoluteZeroSkill.RADIUS : type == R_A ? FrozenExpanseSkill.RADIUS : 0;
            case TIANXING -> type == R_A ? NineThunderSkill.RADIUS : 0;
            case FENJUE -> type == E_A ? LavaCageSkill.RADIUS : 0;
            case KEHENG -> type == E_A ? DelayedBoundarySkill.RADIUS : type == R_A ? BeyondOneSecondSkill.RADIUS : 0;
            case XUANCHEN -> type == R_B ? SealedBoundarySkill.RADIUS : 0;
            case YIKE -> type == R_A ? DistantBombardment.BLAST_RADIUS : 0;
            case YUNSHENG -> type == R_A ? ConvergingChorusSkill.RADIUS : 0;
            default -> 0;
        };
        if (radius <= 0 || center.distanceToSqr(focus.lastKnownPos) > radius * radius) return center;
        boolean hard = tier == AiDifficulty.HARD;
        Vec3 best = center;
        double bestScore = 0;
        for (var other : obs.visibleEnemies()) {
            if (!other.lineOfSight() || other.id().equals(focus.id) || Math.abs(other.pos().y - center.y) > 1.5) continue;
            Vec3 delta = other.pos().subtract(center).multiply(1, 0, 1);
            double distance = delta.length();
            if (distance <= radius || distance > radius * (hard ? 1.6 : 1.32)) continue;
            double shift = distance - radius + (hard ? .55 : .3);
            Vec3 candidate = center.add(delta.scale(shift / distance));
            if (candidate.distanceTo(focus.lastKnownPos) > radius - .2) continue;
            double score = -shift * .1;
            for (var e : obs.visibleEnemies()) {
                if (!e.lineOfSight() || e.id().equals(focus.id)) continue;
                boolean before = e.pos().distanceToSqr(center) <= radius * radius;
                boolean after = e.pos().distanceToSqr(candidate) <= radius * radius;
                if (before && !after) { score = -1; break; }
                if (after && !before) score += hard && e.crowdControlled() ? 1.5 : 1;
            }
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    static Vec3 groundAim(Vec3 from, Vec3 point, double maximum) {
        Vec3 delta = point.subtract(from);
        double range = Math.max(.1, maximum - .45);
        if (delta.lengthSqr() > range * range) point = from.add(delta.normalize().scale(range));
        return point.add(0, -.04, 0);
    }

    /** Evaluate the actual full path. Dashes continue past a nearby target. */
    public static boolean safeEngage(AiObservation obs, Vec3 end, boolean allowDive) {
        if (end == null || !com.myriad.game.ai.engine.AiDuelTactics.permitsTravel(obs, end)
                || obs.nearDanger(end, .35) || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, end)) return false;
        if (AiTerritorySafety.isBehindFrontEnemyTower(obs, end, AiTerritorySafety.BEHIND_FRONT_TOWER_STRICT_MARGIN)) {
            return false;
        }
        Vec3 mid = obs.self().pos().lerp(end, .5);
        if (AiTerritorySafety.isInEnemyFountainZone(obs, end, 1)
                || AiTerritorySafety.isInEnemyFountainZone(obs, mid, .5)) return false;
        return allowDive || !(AiTerritorySafety.isInsideEnemyDefenseRange(obs, end, .4)
                || AiTerritorySafety.isInsideEnemyDefenseRange(obs, mid, .4));
    }
}
