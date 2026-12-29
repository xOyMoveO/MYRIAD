package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.lane.VisionSystem.BrushInfo;
import java.util.UUID;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Local choices from the released map, contacts and seat-only device reports. No world or entity lookup. */
final class AiBrushRoutes {
    private AiBrushRoutes() {}

    static Vec3 escape(AiObservation obs, AiDifficulty tier, Vec3 goal, long now) {
        var self = obs.self();
        var here = self.pos();
        if (AiArenaNavGrid.active() == null || here.distanceToSqr(obs.arena().ownFountain()) <= 36
                || obs.nearDanger(here, .8) || obs.scouting().exposed()) return null;
        boolean chased = false;
        for (var enemy : obs.visibleEnemies()) {
            Vec3 toward = here.subtract(enemy.pos());
            if (!enemy.lineOfSight() || toward.lengthSqr() > 18 * 18) continue;
            if (self.hpRatio() < .45 || enemy.velocity().dot(toward) > .08 * toward.length()
                    || toward.lengthSqr() < 7 * 7) chased = true;
        }
        double direct = here.distanceTo(goal);
        // A wounded seat already withdrawing through fog can cross a patch on
        // its route. No missing opponent is treated as a pursuer or a target.
        if (!chased && (tier == AiDifficulty.EASY || self.hpRatio() >= .45 || direct < 18
                || obs.visibleEnemies().size() >= obs.arena().aliveEnemyHeroCount())) return null;
        double reach = switch (tier) { case EASY -> 4; case NORMAL -> 15; case HARD -> 19; };
        double extra = !chased ? 1 : switch (tier) { case EASY -> .5; case NORMAL -> 3; case HARD -> 4; };
        double best = Double.POSITIVE_INFINITY;
        Vec3 result = null;
        for (var patch : obs.scouting().brushes()) {
            Vec3 center = AiObservation.Scouting.ground(patch);
            if (here.distanceToSqr(center) > (reach + 3) * (reach + 3) || Math.abs(center.y - here.y) > 2.5
                    || compromised(obs, patch.id())) continue;
            // The centre can be behind a pillar while the near shoulder is
            // open. Both candidates must pass the real swept corridor check.
            for (int i = 0; i < (tier == AiDifficulty.EASY ? 1 : 2); i++) {
                var point = i == 0 ? center : new Vec3(
                        Math.clamp(here.x, patch.min().getX() + .5, patch.max().getX() + .5), center.y,
                        Math.clamp(here.z, patch.min().getZ() + .5, patch.max().getZ() + .5));
                double range = here.distanceTo(point);
                double remaining = point.distanceTo(goal);
                double detour = range + remaining - direct;
                if (range > reach || remaining > direct - .35 || detour > extra) continue;
                double cost = range + 2 * detour;
                if (cost >= best || !clearOfPursuers(obs, point) || !safe(obs, point, now)) continue;
                best = cost;
                result = point;
                break;
            }
        }
        return result;
    }

    private static boolean compromised(AiObservation obs, String patch) {
        for (var device : obs.scouting().devices()) {
            if (patch.equals(obs.scouting().brushAt(device.position()))) return true;
        }
        for (var enemy : obs.visibleEnemies()) {
            if (patch.equals(obs.scouting().brushAt(enemy.pos()))) return true;
        }
        return false;
    }

    private static boolean clearOfPursuers(AiObservation obs, Vec3 point) {
        Vec3 from = obs.self().pos(), route = point.subtract(from);
        for (var enemy : obs.visibleEnemies()) {
            Vec3 delta = enemy.pos().subtract(from);
            double t = Math.clamp(delta.dot(route) / Math.max(.01, route.lengthSqr()), 0., 1.);
            if (enemy.pos().distanceToSqr(from.lerp(point, t)) + .01 < Math.min(3.5 * 3.5, delta.lengthSqr())
                    || enemy.pos().distanceToSqr(point) + .01 < delta.lengthSqr() && delta.lengthSqr() < 12 * 12)
                return false;
        }
        return true;
    }

    static boolean canPause(AiObservation obs, String patch) {
        if (!obs.visibleHazards().isEmpty() || obs.nearDanger(obs.self().pos(), 1)
                || compromised(obs, patch)) return false;
        for (var enemy : obs.visibleEnemies()) {
            var toward = obs.self().pos().subtract(enemy.pos());
            if (toward.lengthSqr() <= 6 * 6 || toward.lengthSqr() <= 9 * 9
                    && enemy.velocity().dot(toward) > .08 * toward.length()) return false;
        }
        return true;
    }

    /** Project the final observed movement through a nearby rectangle. A corner or a portal
     * does not imply any specific brush, and a brush never tells us whether it is occupied. */
    static Vec3 intercept(AiObservation obs, AiDifficulty tier, AiReactionBuffer.TrackedEnemy track, long now) {
        var self = obs.self();
        if (tier == AiDifficulty.EASY || obs.scouting().brushes().isEmpty() || AiArenaNavGrid.active() == null
                || !track.hasLineOfSight || self.hpRatio() < .45 || self.casting() || self.dashing()
                || self.stunned() || self.rooted() || obs.nearDanger(self.pos(), 1)) return null;
        boolean visible = track.isCurrentlyVisible();
        if (!visible && track.vanishReason != AiReactionBuffer.VanishReason.BRUSH_OR_CORNER) return null;
        Vec3 velocity = track.lastKnownVel.multiply(1, 0, 1);
        if (velocity.lengthSqr() < .0025 || velocity.lengthSqr() > .64) return null;
        Vec3 heading = velocity.normalize();
        Vec3 gap = track.lastKnownPos.subtract(self.pos());
        if (visible && (self.role().isRanged() || track.crowdControlled || gap.lengthSqr() < 4.5 * 4.5
                || gap.lengthSqr() > 14 * 14 || heading.dot(gap) < .25 * gap.length()
                || track.lastKnownHp + track.lastKnownShield > track.lastKnownMaxHp * .40)) return null;
        for (var patch : obs.scouting().brushes()) {
            Vec3 center = AiObservation.Scouting.ground(patch);
            Vec3 toward = center.subtract(track.lastKnownPos);
            if (toward.lengthSqr() > 36 || toward.dot(heading) <= 0 || Math.abs(toward.y) > 1.5) continue;
            var box = new AABB(patch.min().getX(), center.y, patch.min().getZ(),
                    patch.max().getX() + 1., center.y + 1, patch.max().getZ() + 1.);
            var start = new Vec3(track.lastKnownPos.x, center.y + .5, track.lastKnownPos.z);
            var end = start.add(heading.scale(12));
            Vec3 in = box.clip(start, end).orElse(null);
            Vec3 out = box.clip(end, start).orElse(null);
            if (in == null || out == null || in.distanceToSqr(start) > (visible ? 12.25 : 4)
                    || in.distanceToSqr(out) < 1) continue;
            Vec3 entrance = in.add(0, -.5, 0).subtract(heading.scale(self.role().isRanged() ? 4.5 : 1.05));
            Vec3 exit = out.add(0, -.5, 0).add(heading.scale(1.1));
            boolean flank = tier == AiDifficulty.HARD && takeFarSide(obs, exit, center);
            if (visible && !flank) {
                // A lone melee seat can beat a runner to the mouth, never charge through the whole patch.
                if (self.pos().distanceTo(entrance) > gap.length() + 2.2) return null;
            }
            if (flank && safe(obs, exit, now)) {
                // Approach along a shoulder, not straight through a possible ambush.
                Vec3 side = new Vec3(-heading.z, 0, heading.x);
                double offset = self.pos().subtract(center).dot(side);
                double width = .5 * (Math.abs(side.x) * box.getXsize() + Math.abs(side.z) * box.getZsize());
                if (self.pos().subtract(out).dot(heading) >= 0 || Math.abs(offset) > width + .5
                        && self.pos().subtract(center).dot(heading) >= 0) return exit;
                double margin = (offset < 0 ? -1 : 1) * (width + 1);
                Vec3 shoulder = Math.abs(offset) > width + .35 ? exit : in.add(0, -.5, 0).subtract(heading.scale(.8));
                Vec3 around = shoulder.add(side.scale(margin - shoulder.subtract(center).dot(side)));
                if (safe(obs, around, now)) return around;
            }
            if (safe(obs, entrance, now)) return entrance;
        }
        return null;
    }

    /** Assign exactly one healthy melee seat to cut off the far side. Tie-break independently
     * of list order or who controls the other seats. A lone pursuer screens the near side. */
    private static boolean takeFarSide(AiObservation obs, Vec3 exit, Vec3 center) {
        var self = obs.self();
        if (self.role().isRanged() || self.hpRatio() < .65 || self.pos().distanceToSqr(center) > 144) return false;
        boolean support = false;
        double distance = self.pos().distanceToSqr(exit);
        UUID id = self.playerId();
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.immobilized() || ally.hpRatio() < .45 || ally.underEnemyTower()
                    || ally.pos().distanceToSqr(center) > 144) continue;
            support = true;
            if (ally.role().isRanged() || ally.hpRatio() < .65) continue;
            double other = ally.pos().distanceToSqr(exit);
            if (other < distance || other == distance && ally.id().compareTo(id) < 0) return false;
        }
        return support;
    }

    private static boolean safe(AiObservation obs, Vec3 point, long now) {
        var grid = AiArenaNavGrid.active();
        var from = obs.self().pos();
        if (grid == null || !grid.isFineTileWalkable(point) || obs.nearDanger(point, 1) || obs.unsafeDash(point)
                || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, point)
                || AiTerritorySafety.isInsideEnemyDefenseRange(obs, point, .75)) return false;
        for (var device : obs.scouting().devices()) {
            if (!device.trap()) continue;
            var area = new AABB(device.position(), device.position()).inflate(3.0);
            if (area.contains(point) || area.clip(from, point).isPresent()) return false;
        }
        return grid.hasSweptClearLine(from, point, obs, true, null, now);
    }
}
