package com.myriad.game.ai.engine;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.game.ai.engine.AiMicroEngine.Decision;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.engine.AiObservation.ObjectiveView;
import com.myriad.game.ai.tactics.AiFarmTarget;
import java.util.UUID;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Melee positioning at raised objectives. Only the local collision map and this seat's
 * released contacts inform the choice. Movement and attack execution retain their own checks. */
final class AiStructureFootwork {
    private UUID siegeTarget;
    private Vec3 strikeTile, exitGoal;
    private long reassessAt, exitUntil, coverUntil, lastShift;
    private boolean exposed;

    void reset() {
        siegeTarget = null;
        strikeTile = exitGoal = null;
        reassessAt = exitUntil = coverUntil = lastShift = 0;
        exposed = false;
    }

    Decision adjust(ServerPlayer player, AiObservation obs, Decision action, boolean defending, float loss, long now) {
        var self = obs.self();
        if (self.role().isRanged() || action.stance() == Stance.PEEL_ALLY) return action;
        if (defending) {
            exitUntil = 0;
            return defend(player, obs, action, loss, now);
        }
        coverUntil = 0;
        var tower = AiTerritorySafety.frontmostEnemyTower(obs);
        if (tower == null) return action;
        if (!tower.id().equals(siegeTarget)) {
            reset();
            siegeTarget = tower.id();
        }
        double d = self.pos().subtract(tower.pos()).horizontalDistance();
        if (now < exitUntil && action.stance() != Stance.RETREAT) {
            // The shooter can still reach us outside the tower ring. Re-evaluate
            // after clearing both, or hand back to normal combat at the deadline.
            if (loss >= .035f || d < AiTerritorySafety.effectiveDefenseRange(tower) + 4) {
                return withdraw(self.pos().distanceToSqr(exitGoal) < 9 ? obs.arena().ownFountain() : exitGoal);
            }
            exitUntil = 0;
        }
        if (action.stance() == Stance.RETREAT || d > 10 || !action.allowTowerDive()
                || action.focusEnemyId() != null || !AiTerritorySafety.isEscortedSiegeGoal(obs, action.moveGoal())) {
            strikeTile = null;
            exposed = false;
            return action;
        }

        Vec3 defender = null;
        int opponents = 0;
        for (var enemy : obs.visibleEnemies()) {
            if (!enemy.lineOfSight() || self.pos().distanceToSqr(enemy.pos()) > 18 * 18) continue;
            if (defender == null || self.pos().distanceToSqr(enemy.pos()) < self.pos().distanceToSqr(defender))
                defender = enemy.pos();
            opponents++;
        }
        // Minions absorb the tower, not an enemy's fire. Don't wait until critical HP.
        boolean hit = loss >= .035f;
        if (loss >= .12f || hit && (self.hpRatio() < .72 || opponents > 1)
                || defender != null && self.hpRatio() < .50) {
            return leave(obs, tower, defender, now);
        }

        boolean shift = hit && !exposed && (lastShift == 0 || now - lastShift >= 24);
        exposed = hit;
        if (shift) lastShift = now;
        if (shift || now >= reassessAt || strikeTile != null && obs.nearDanger(strikeTile, .5)) {
            reassessAt = now + 12;
            strikeTile = strikePosition(player, obs, tower, defender, shift);
        }
        if (strikeTile == null && hit) return leave(obs, tower, defender, now);
        return strikeTile == null ? action : move(action, strikeTile);
    }

    private Decision defend(ServerPlayer player, AiObservation obs, Decision action, float loss, long now) {
        var self = obs.self();
        Vec3 crystal = obs.arena().ownCrystal();
        if (crystal == null || self.pos().distanceToSqr(crystal) > 25 * 25 || action.stance() == Stance.RETREAT)
            return action;
        var enemy = obs.visibleEnemies().stream().filter(e -> e.id().equals(action.focusEnemyId())).findFirst().orElse(null);
        var wave = nearestInvader(obs, crystal);
        // A wave that is already in reach can be cleared from the stair. Otherwise
        // approach its near side at lane height, leaving space for the actual swing.
        if (wave != null && (enemy == null || enemy.pos().distanceToSqr(self.pos()) > 5 * 5)
                && (loss < .09 || self.hpRatio() >= .65)) {
            if (self.pos().distanceToSqr(wave.pos()) <= 14 * 14) {
                var goal = AiCombatFootwork.keepDistance(self.pos(), wave.pos(), 1.65);
                if (self.pos().distanceToSqr(wave.pos()) <= 2.8 * 2.8
                        && AiPerceptionBuilder.clearRay(player.level(), player, wave.pos().add(0, 1.15, 0))) goal = self.pos();
                return move(action, AiCombatFootwork.openMeleeAngle(obs, wave.pos().add(0, 1.15, 0), goal));
            }
        }
        if (enemy != null && enemy.lineOfSight() && self.pos().distanceToSqr(enemy.pos()) <= 5 * 5
                && self.hpRatio() >= .5 && loss < .15) {
            coverUntil = 0;
            return move(action, AiCombatFootwork.keepDistance(self.pos(), enemy.pos(), 1.8));
        }
        if (loss >= .035f) coverUntil = now + 42;
        if (now >= coverUntil) return action;
        // Don't let a distant attacker repeatedly pin a defender to the front stair.
        Vec3 home = obs.arena().ownFountain().subtract(crystal).multiply(1, 0, 1).normalize();
        double side = self.pos().subtract(crystal).dot(new Vec3(-home.z, 0, home.x)) < 0 ? -1 : 1;
        Vec3 fallback = crystal.add(home.scale(3)).add(-home.z * side * 3, 0, home.x * side * 3);
        return withdraw(self.hpRatio() < .52 ? obs.arena().ownFountain() : fallback);
    }

    private static ObjectiveView nearestInvader(AiObservation obs, Vec3 home) {
        ObjectiveView best = null;
        double nearest = 13 * 13;
        for (var obj : obs.objectives()) {
            if (!obj.isMinion() || obj.faction() == obs.self().faction() || obj.health() <= 0) continue;
            double distance = obj.pos().distanceToSqr(home);
            if (distance < nearest) {
                nearest = distance;
                best = obj;
            }
        }
        return best;
    }

    private static Vec3 strikePosition(ServerPlayer player, AiObservation obs, ObjectiveView tower,
            Vec3 defender, boolean shift) {
        var grid = AiArenaNavGrid.active();
        if (grid == null) return null;
        var self = obs.self();
        // Navigation settles short of a cell centre. Reserve an arrival margin
        // instead of selecting a mathematical hit at the very end of the ray.
        double reach = player.entityInteractionRange() - 1.0;
        Vec3 home = obs.arena().ownFountain().subtract(tower.pos()).multiply(1, 0, 1).normalize();
        Vec3 best = null;
        double score = Double.POSITIVE_INFINITY;
        // A small fan on the friendly side of the tower. The minimap marker and
        // minion platform radius do not establish either melee reach or visibility.
        for (int side = -3; side <= 3; side++) {
            for (int depth = 2; depth <= 4; depth++) {
                Vec3 p = tower.pos().add(home.scale(depth)).add(-home.z * side, 0, home.x * side);
                if (!grid.isFineTileWalkable(p)) continue;
                p = grid.snapToWalkable(p);
                double travel = self.pos().distanceToSqr(p);
                if (shift && travel < 3 || obs.nearDanger(p, .6)
                        || !AiTerritorySafety.isEscortedSiegeGoal(obs, p)
                        || !grid.isPointFineConnected(self.pos(), p)) continue;
                double cost = travel + p.distanceToSqr(tower.pos())
                        + (defender == null ? 0 : 8 * Math.max(0, 12 - p.distanceTo(defender)));
                if (cost >= score) continue;
                Vec3 eye = p.add(0, self.eyePos().y - self.pos().y, 0);
                if (AiFarmTarget.structureShot(eye, false, tower, reach, aim -> player.level().clip(
                        new ClipContext(eye, aim, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                        .getType() == HitResult.Type.MISS) == null) continue;
                best = p;
                score = cost;
            }
        }
        return best;
    }

    private static Decision move(Decision d, Vec3 goal) {
        return new Decision(d.stance(), d.focusEnemyId(), d.protectAllyId(), goal,
                d.aimPoint(), d.aimVelocity(), d.allowTowerDive(), d.blindCastOpportunity());
    }

    private Decision leave(AiObservation obs, ObjectiveView tower, Vec3 defender, long now) {
        exitUntil = now + 110;
        Vec3 home = obs.arena().ownFountain().subtract(tower.pos()).multiply(1, 0, 1).normalize();
        Vec3 safe = AiTerritorySafety.standOutsideDefense(obs, tower.pos());
        exitGoal = safe.add(home.scale(9));
        // A defender on the direct way home can keep shooting for the whole
        // crossing. Take the open shoulder and keep that exit through loss of sight.
        var grid = AiArenaNavGrid.active();
        if (defender != null && grid != null && defender.subtract(obs.self().pos()).dot(home) > 0) {
            Vec3 side = new Vec3(-home.z, 0, home.x);
            double sign = defender.subtract(obs.self().pos()).dot(side) > 0 ? -1 : 1;
            Vec3 offset = exitGoal.add(side.scale(sign * 12));
            if (grid.isWalkableNear(offset)) {
                offset = grid.snapToWalkable(offset);
                if (grid.isPointFineConnected(obs.self().pos(), offset) && !obs.nearDanger(offset, 1)
                        && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, offset)
                        && !AiTerritorySafety.isInsideEnemyDefenseRange(obs, offset, 1)) exitGoal = offset;
            }
        }
        return withdraw(exitGoal);
    }

    private static Decision withdraw(Vec3 goal) {
        return new Decision(Stance.RETREAT, null, null, goal, null, Vec3.ZERO, false, false);
    }
}
