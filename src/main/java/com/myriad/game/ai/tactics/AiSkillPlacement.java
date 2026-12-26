package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.chixiao.UnreturningLeapSkill;
import com.myriad.character.skills.fenjue.HeavenFireSeaSkill;
import com.myriad.character.skills.fenjue.LavaCageSkill;
import com.myriad.character.skills.hanze.AbsoluteZeroSkill;
import com.myriad.character.skills.hanze.FrostShieldSkill;
import com.myriad.character.skills.hanze.FrozenExpanseSkill;
import com.myriad.character.skills.qingluo.HeartPillArraySkill;
import com.myriad.character.skills.qingluo.SpringGroveSkill;
import com.myriad.character.skills.tianxing.NineThunderSkill;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTerritorySafety;
import net.minecraft.world.phys.Vec3;

/** Placement codes are 100 + candidate index, including the two passive candidates. */
public final class AiSkillPlacement {
    private AiSkillPlacement() {}

    static final int W = 103;
    static final int E_A = 104;
    static final int R_A = 106;

    static double range(CharacterType hero, int type) {
        return switch (hero) {
            case HANZE -> type == W ? FrostShieldSkill.POINT_RANGE
                    : type == E_A ? AbsoluteZeroSkill.POINT_RANGE : FrozenExpanseSkill.POINT_RANGE;
            case CHIXIAO -> UnreturningLeapSkill.RANGE;
            case FENJUE -> type == E_A ? LavaCageSkill.RANGE : HeavenFireSeaSkill.RANGE;
            case TIANXING -> NineThunderSkill.RANGE;
            case QINGLUO -> type == E_A ? HeartPillArraySkill.RANGE : SpringGroveSkill.RANGE;
            default -> 12;
        };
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
                if (from.distanceToSqr(point) <= 6.5 * 6.5) {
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
                        case NORMAL -> 3;
                        case HARD -> leap(hero, type) || type == E_A ? 8 : 5;
                    };
                    var lead = focus.lastKnownVel.multiply(1, 0, 1).scale(ticks);
                    point = point.add(lead.lengthSqr() > 9 ? lead.normalize().scale(3) : lead);
                }
            }
        }
        Vec3 delta = point.subtract(from);
        double range = range(hero, type) - .45;
        if (delta.lengthSqr() > range * range) point = from.add(delta.normalize().scale(range));
        return point.add(0, -.04, 0);
    }

    /** Evaluate the actual full path. Dashes continue past a nearby target. */
    public static boolean safeEngage(AiObservation obs, Vec3 end, boolean allowDive) {
        if (end == null || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, end)) return false;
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
