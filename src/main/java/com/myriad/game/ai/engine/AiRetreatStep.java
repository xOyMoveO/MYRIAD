package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiDifficulty;
import net.minecraft.world.phys.Vec3;

/** A short detour only when the first strides of a retreat would cross a visible pursuer.
 * The recovery latch, movement permissions, reaction delay and final navigator still apply. */
final class AiRetreatStep {
    private static final double STRIDE = 4;
    private static final double CONTACT = 3.5;
    private static final double[] FORWARD = {1, .8660254, .8660254, .5, .5, 0, 0};
    private static final double[] LATERAL = {0, .5, -.5, .8660254, -.8660254, 1, -1};

    private Vec3 waypoint;
    private Vec3 lastDirection;
    private double clearance;
    private long expires;
    private boolean quiet;
    private String shelter;
    private long entered;

    void reset() {
        waypoint = null;
        lastDirection = null;
        quiet = false;
        shelter = null;
    }

    private Vec3 straight(Vec3 goal) {
        waypoint = lastDirection = null;
        return goal;
    }

    boolean quiet() { return quiet; }

    Vec3 choose(AiObservation obs, Vec3 goal, AiDifficulty tier, long now, boolean useBrush, boolean sidestep) {
        var self = obs.self();
        if (useBrush && !obs.scouting().brushes().isEmpty() && goal != null && !self.inOwnFountain()
                && !self.dashing() && !self.casting() && !self.stunned() && !self.rooted()
                && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, self.pos())
                && !AiTerritorySafety.isInsideEnemyDefenseRange(obs, self.pos(), .5)) {
            String inside = obs.scouting().brushAt(self.pos());
            if (inside != null && (quiet || self.hpRatio() < .45 || !obs.visibleEnemies().isEmpty())) {
                if (!inside.equals(shelter)) {
                    shelter = inside;
                    entered = now;
                }
                quiet = true;
                // Continue across the patch until a post-entry observation actually reports concealment.
                // Never wait out a reveal, a pursuer in contact, a trap, or a live skill warning.
                if (tier != AiDifficulty.EASY && !obs.visibleEnemies().isEmpty()
                        && obs.tick() >= entered && !obs.scouting().exposed()
                        && now - entered < (tier == AiDifficulty.HARD ? 14 : 10)
                        && AiBrushRoutes.canPause(obs, inside)) return self.pos();
                return sidestep ? detour(obs, goal, now) : straight(goal);
            }
            if (inside == null && shelter == null) {
                var cover = AiBrushRoutes.escape(obs, tier, goal, now);
                if (cover != null) {
                    quiet = true;
                    waypoint = lastDirection = null;
                    return cover;
                }
            }
        }
        quiet = false;
        shelter = null;
        return sidestep ? detour(obs, goal, now) : straight(goal);
    }

    private Vec3 detour(AiObservation obs, Vec3 goal, long now) {
        var self = obs.self();
        var grid = AiArenaNavGrid.active();
        if (grid == null || goal == null || obs.visibleEnemies().isEmpty()
                || self.inOwnFountain() || self.stunned() || self.rooted() || self.dashing()) return straight(goal);
        Vec3 from = self.pos();
        Vec3 home = obs.arena().ownFountain().subtract(from).multiply(1, 0, 1);
        Vec3 route = goal.subtract(from).multiply(1, 0, 1);
        if (home.lengthSqr() <= 36 || route.lengthSqr() < 1
                || AiTerritorySafety.isInsideEnemyDefenseRange(obs, from, .5)
                || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, from)) return straight(goal);
        double length = Math.min(STRIDE, route.length());
        Vec3 heading = route.normalize();
        double original = clearance(obs, from, heading, length);
        if (original + .01 >= clearance(obs, from, Vec3.ZERO, 0)) return straight(goal);

        // When the navigator must already detour, the raw line to the fountain is not
        // the route we will walk. Do not steer around an enemy on the far side of a bend.
        if (!grid.hasSweptClearLine(from, from.add(heading.scale(length)), obs, true, null, now)) {
            waypoint = null;
            return goal;
        }

        // Finish the chosen sidestep while it still separates us from the blockers.
        // Reconsider immediately if the route closes or a fresh sighting obstructs it.
        if (waypoint != null && now < expires) {
            Vec3 left = waypoint.subtract(from).multiply(1, 0, 1);
            if (left.lengthSqr() > 1 && left.lengthSqr() <= STRIDE * STRIDE + .01) {
                double remaining = clearance(obs, from, left.normalize(), left.length());
                if (remaining + .01 >= clearance && remaining > original + .01
                        && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, waypoint)
                        && grid.hasSweptClearLine(from, waypoint, obs, true, null, now)) return waypoint;
            }
        }
        Vec3 previous = now <= expires + 4 ? lastDirection : null;
        waypoint = null;

        // Fan across the homeward half-plane. A side step can clear a body in the way,
        // but a second pursuer or a blocked tile must never send us back into the fight.
        Vec3 axis = home.normalize();
        Vec3 best = goal;
        double space = original;
        int cover = -1;
        for (int i = 0; i < FORWARD.length; i++) {
            Vec3 direction = new Vec3(axis.x * FORWARD[i] - axis.z * LATERAL[i], 0,
                    axis.z * FORWARD[i] + axis.x * LATERAL[i]);
            double gap = clearance(obs, from, direction, length);
            if (previous != null && previous.dot(direction) < -.01) continue;
            if (gap <= original + .01 || gap < space - .01) continue;
            Vec3 step = from.add(direction.scale(length));
            int shelter = cover(obs, step);
            if (gap <= space + .01 && shelter <= cover) continue;
            if (AiTerritorySafety.isInForbiddenEnemyTerritory(obs, step)
                    || !grid.hasSweptClearLine(from, step, obs, true, null, now)) continue;
            best = step;
            space = gap;
            cover = shelter;
        }
        if (best != goal) {
            waypoint = best;
            lastDirection = best.subtract(from).normalize();
            clearance = space;
            expires = now + AiMicroEngine.STANCE_HYSTERESIS_TICKS;
        }
        return best;
    }

    /** Worst horizontal clearance anywhere along this short line. A far-away enemy or a
     * teammate's marker alone cannot steer this player's feet. No velocity extrapolation. */
    private static double clearance(AiObservation obs, Vec3 from, Vec3 dir, double length) {
        double best = CONTACT * CONTACT;
        for (var enemy : obs.visibleEnemies()) {
            if (!enemy.lineOfSight() || enemy.pos().distanceToSqr(from) > (STRIDE + CONTACT) * (STRIDE + CONTACT)) continue;
            double x = enemy.pos().x - from.x, z = enemy.pos().z - from.z;
            double t = Math.clamp(x * dir.x + z * dir.z, 0, length);
            x -= t * dir.x;
            z -= t * dir.z;
            best = Math.min(best, x * x + z * z);
        }
        return best;
    }

    private static int cover(AiObservation obs, Vec3 step) {
        for (var unit : obs.objectives()) {
            if (!unit.isMinion() && unit.faction() == obs.self().faction() && unit.health() > 0) {
                double radius = AiTerritorySafety.effectiveDefenseRange(unit);
                if (unit.pos().distanceToSqr(step) <= radius * radius) return 2;
            }
        }
        for (var ally : obs.allies()) {
            if (ally.alive() && !ally.crowdControlled() && ally.hpRatio() >= .45f
                    && ally.pos().distanceToSqr(step) <= 16 * 16) return 1;
        }
        return 0;
    }
}
