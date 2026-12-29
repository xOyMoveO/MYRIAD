package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.tactics.AiMacroPlanner.Directive;
import com.myriad.game.ai.tactics.AiMacroPlanner.Plan;
import com.myriad.game.ai.tactics.AiTeamCoordinator.PlayCall;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamPlan;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.LaneSystem;
import java.util.UUID;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One seat, one fixed cut-off. A sighting suggests a route, never grants a target lock. */
public final class AiBrushAmbush {
    private record Watch(String brush, Vec3 at, Vec3 look, UUID enemy, String reason, double score, boolean passing) {
        boolean support() { return enemy == null; }
    }

    private Watch watch;
    private boolean hard, holding;
    private long deadline, retry, lastSighting, confirmBy;
    private float health;

    public boolean active() { return watch != null; }
    public boolean holding() { return holding; }
    public Vec3 watchPoint() { return holding ? watch.look : null; }

    public void cancel(long now) {
        if (active()) retry = now + (hard ? 60 : 90);
        watch = null;
        holding = false;
    }

    public void reset() {
        watch = null;
        holding = false;
        retry = 0;
    }

    /** The team's proposal uses public terrain and released contacts only. Devices and
     * the exposed indicator are private; the assigned lookout checks them on adoption. */
    public static Vec3 supportBrush(AiObservation obs, Vec3 from, Vec3 camp) {
        if (from == null || camp == null) return null;
        Vec3 best = null;
        double cost = Double.POSITIVE_INFINITY;
        for (var brush : obs.scouting().brushes()) {
            Vec3 at = AiObservation.Scouting.ground(brush);
            double gap = at.distanceTo(camp);
            if (gap > 34 || from.distanceToSqr(at) > 50 * 50 || !safeGround(obs, at)
                    || AiTeamCoordinator.countNearbyActiveEnemies(obs, at, 13) > 0) continue;
            double walk = AiRouteEstimate.distance(obs, from, at, 1);
            double score = walk + gap * .65;
            if (walk <= 50 && score < cost) {
                cost = score;
                best = at;
            }
        }
        return best;
    }

    /** Reconsider contact, exposure and deadlines on the tactical cadence. Never extend
     * a deadline by re-adopting the same order on consecutive planning ticks. */
    public boolean interrupt(AiObservation obs, long now) {
        return active() && (finished(obs, now) || holding != inside(obs, watch.brush));
    }

    public Plan plan(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, TeamPlan team, long now) {
        if (seat == null || !seat.isAi() || seat.difficulty() == AiDifficulty.EASY
                || now < retry || obs.scouting().brushes().isEmpty()) {
            cancel(now);
            return null;
        }
        hard = seat.difficulty() == AiDifficulty.HARD;
        var self = obs.self();
        boolean invasion = team.call() == PlayCall.INVADE_CAMP;
        boolean support = invasion && hard && self.playerId().equals(team.flankerId()) && team.flankWaypoint() != null;
        if (invasion && !support || team.shouldPlaySafeBehind()
                || active() && (support != watch.support() || support && !watch.at.equals(team.flankWaypoint())
                    || finished(obs, now) || vanished(memory))) {
            cancel(now);
            return null;
        }
        if (!active()) {
            if (!support && !hasLead(obs, memory, now) || !ready(obs, now, support) || !support && !covered(obs))
                return null;
            if (support) {
                Vec3 at = team.flankWaypoint();
                String id = obs.scouting().brushAt(at);
                if (id == null || team.junglerCampPos() == null || !safeGround(obs, at) || compromised(obs, id, at)
                        || AiRouteEstimate.distance(obs, self.pos(), at, 1) > 50) return null;
                watch = new Watch(id, at, team.junglerCampPos(), null, "brush_support", 0, false);
                confirmBy = 0;
            } else {
                watch = choose(obs, memory, team, now);
                if (watch == null) return null;
            }
            // The guard inherits the raid's outer limit. Solo travel gets only the
            // walk to a nearby patch and one short watch, including any detour.
            deadline = now + (support ? 14 * 20 : watch.passing ? 70 : hard ? 120 : 76);
            health = self.effectiveHp();
        }
        if (!holding && inside(obs, watch.brush)) {
            holding = true;
            if (!support) deadline = Math.min(deadline, now + (watch.passing ? 8 : holdTicks()));
        }
        return new Plan(Directive.BRUSH_AMBUSH, watch.at, watch.reason);
    }

    private boolean hasLead(AiObservation obs, AiReactionBuffer memory, long now) {
        if (!obs.visibleEnemies().isEmpty()) return true;
        if (memory == null) return false;
        for (var enemy : memory.trackedEnemies())
            if (enemy.vanishReason == AiReactionBuffer.VanishReason.BRUSH_OR_CORNER
                    && now - enemy.lastObservedTick <= memoryWindow()) return true;
        return false;
    }

    private boolean vanished(AiReactionBuffer memory) {
        if (memory == null || watch.support()) return false;
        var enemy = memory.trackedEnemy(watch.enemy);
        return enemy != null && (enemy.vanishReason == AiReactionBuffer.VanishReason.PORTAL
                || enemy.vanishReason == AiReactionBuffer.VanishReason.STEALTH);
    }

    private static boolean ready(AiObservation obs, long now, boolean support) {
        var s = obs.self();
        if (!s.alive() || s.inOwnFountain() || s.isCrowdControlled() || s.casting() || s.dashing()
                || s.hpRatio() < .62f || s.manaRatio() < .18f || s.level() < 3
                || obs.scouting().brushes().isEmpty() || obs.scouting().exposed()
                || !support && obs.arena().aliveEnemyHeroCount() == 0
                || obs.arena().matchElapsedTicks() <= obs.arena().tempo().firstWaveTicks()
                || obs.nearDanger(s.pos(), 1) || AiTerritorySafety.isInsideEnemyDefenseRange(obs, s.pos(), 1)
                || AiTeamCoordinator.isOwnOuterPressured(obs, s.faction())) return false;
        for (var hazard : obs.visibleHazards())
            if (hazard.threatEta(s.pos(), 1.8, .6, now) <= 14) return false;
        double contact = s.role().isRanged() ? 11 : 5.5;
        for (var enemy : obs.visibleEnemies()) {
            if (enemy.pos().distanceToSqr(s.pos()) <= (enemy.lineOfSight() ? contact * contact : 9)) return false;
        }
        return true;
    }

    private boolean finished(AiObservation obs, long now) {
        if (now >= deadline || obs.self().effectiveHp() < health || !ready(obs, now, watch.support())
                || holding && !inside(obs, watch.brush) || compromised(obs, watch.brush, watch.at)
                || obs.nearDanger(watch.at, 1)
                || AiArenaNavGrid.segmentHitsHostileBarrier(obs.self().pos(), watch.at, obs, .5)) return true;
        if (watch.support()) return false;
        if (!covered(obs) || occupied(obs, watch.brush)) return true;
        for (var e : obs.visibleEnemies()) {
            if (!watch.enemy.equals(e.id())) continue;
            lastSighting = e.observedTick();
            Vec3 delta = watch.at.subtract(e.pos());
            if (watch.passing && !nearAlly(obs, e.pos(), 18)) return true;
            if (confirmBy > 0 && watch.look.distanceTo(watch.at) - delta.length() >= .22) confirmBy = 0;
            if (confirmBy > 0 && now >= confirmBy) return true;
            return now - lastSighting > memoryWindow() || delta.horizontalDistanceSqr() > 26 * 26 || movingAway(e.velocity(), delta)
                    || confirmBy == 0 && e.lineOfSight() && holding && e.pos().distanceToSqr(obs.self().pos()) <= 8 * 8
                        && e.velocity().horizontalDistanceSqr() < .0025;
        }
        return confirmBy > 0 && now >= confirmBy || now - lastSighting > (watch.passing ? 9 : memoryWindow());
    }

    private int memoryWindow() { return hard ? 22 : 13; }
    private int holdTicks() { return hard ? 38 : 24; }

    private static boolean movingAway(Vec3 velocity, Vec3 delta) {
        return velocity.x * delta.x + velocity.z * delta.z < -.055 * delta.horizontalDistance();
    }

    private static boolean inside(AiObservation obs, String id) {
        return id.equals(obs.self().currentBrushId());
    }

    private static boolean covered(AiObservation obs) {
        var self = obs.self();
        var wave = AiMacroPlanner.frontMinion(obs);
        double reward2 = LaneSystem.MINION_REWARD_RADIUS * LaneSystem.MINION_REWARD_RADIUS;
        int ready = 0;
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            if (ally.immobilized() || ally.hpRatio() < .48) {
                if (AiTeamCoordinator.countNearbyActiveEnemies(obs, ally.pos(), 17) > 0) return false;
                continue;
            }
            if (wave == null ? AiMacroPlanner.distanceToLane(obs, ally.pos()) <= 15
                    : ally.pos().distanceToSqr(wave.pos()) <= reward2)
                ready++;
        }
        if (wave == null) return ready >= 1;
        // Never turn away from a nearby collectible wave or leave a solo defender to hold it.
        if (ready < 2 || AiTeamCoordinator.countNearbyActiveEnemies(obs, wave.pos(), 18) >= 2) return false;
        for (var unit : obs.objectives())
            if (unit.isMinion() && unit.faction() != self.faction() && unit.health() > 0
                    && self.pos().distanceToSqr(unit.pos()) <= reward2) return false;
        return true;
    }

    private Watch choose(AiObservation obs, AiReactionBuffer memory, TeamPlan team, long now) {
        var self = obs.self();
        boolean returning = AiMacroPlanner.distanceToLane(obs, self.pos()) >= 12;
        if (!returning && (team.junglerId() != null && !self.playerId().equals(team.junglerId())
                || team.flankerId() != null && !self.playerId().equals(team.flankerId()))) return null;
        Watch best = null;
        for (var b : obs.scouting().brushes()) {
            Vec3 at = AiObservation.Scouting.ground(b);
            boolean inside = inside(obs, b.id());
            int radius = hard ? 24 : 14;
            if (!inside && self.pos().distanceToSqr(at) > radius * radius
                    || !safeGround(obs, at) || compromised(obs, b.id(), at) || occupied(obs, b.id())
                    || AiArenaNavGrid.segmentHitsHostileBarrier(self.pos(), at, obs, .5)) continue;
            double walk = inside ? 0 : AiRouteEstimate.distance(obs, self.pos(), at, 1);
            if (walk > radius) continue;
            for (var enemy : obs.visibleEnemies()) {
                // A fight on the lane need not cross the brush. A roamer returning
                // from the wing can still approach that fight from a covered angle.
                if (returning && walk <= (hard ? 14 : 9) && (best == null || best.passing))
                    best = screen(obs, b.id(), at, walk, enemy, now, best);
                var track = memory == null ? null : memory.trackedEnemy(enemy.id());
                Vec3 velocity = track != null && track.isCurrentlyVisible() && track.lastObservedTick == enemy.observedTick()
                        ? track.lastKnownVel : enemy.velocity();
                // A first glimpse can precede the first movement packet. Use facing only
                // when personally seen, then require forward progress within a few ticks.
                boolean tentative = hard && walk <= 6 && enemy.lineOfSight() && velocity.horizontalDistanceSqr() < .0025
                        && Vec3.directionFromRotation(0, enemy.yaw()).dot(at.subtract(enemy.pos()).normalize()) > .93;
                if (tentative) velocity = Vec3.directionFromRotation(0, enemy.yaw()).scale(.18);
                best = consider(obs, team, b.id(), at, walk, enemy.id(), enemy.pos(), velocity,
                        now, enemy.observedTick(), tentative, best);
            }
            if (memory == null) continue;
            for (var track : memory.trackedEnemies()) {
                if (track.vanishReason != AiReactionBuffer.VanishReason.BRUSH_OR_CORNER
                        || track.isCurrentlyVisible() || now - track.lastObservedTick > memoryWindow()) continue;
                best = consider(obs, team, b.id(), at, walk, track.id, track.lastKnownPos, track.lastKnownVel,
                        now, track.lastObservedTick, false, best);
            }
        }
        return best;
    }

    private static boolean nearAlly(AiObservation obs, Vec3 enemy, double radius) {
        for (var ally : obs.allies())
            if (ally.alive() && ally.pos().distanceToSqr(enemy) <= radius * radius) return true;
        return false;
    }

    /** Briefly check the exit on the way back to a teammate. No trip across the
     * lane just to sit in grass, and no commitment based on an unobserved fight. */
    private Watch screen(AiObservation obs, String id, Vec3 at, double walk,
                         AiObservation.EnemyHeroView enemy, long now, Watch best) {
        Vec3 pos = enemy.pos();
        double gap = at.distanceTo(pos);
        double direct = obs.self().pos().distanceTo(pos);
        if (gap > (hard ? 26 : 21) || direct < 13 || gap > direct + 1 || movingAway(enemy.velocity(), at.subtract(pos))
                || walk + gap > direct + (hard ? 6 : 3) || now - enemy.observedTick() > 8
                || !nearAlly(obs, pos, 16) || AiTerritorySafety.isInsideEnemyDefenseRange(obs, pos, 1)
                || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, pos)
                || AiArenaNavGrid.segmentHitsHostileBarrier(at, pos, obs, .5)
                || AiRouteEstimate.distance(obs, at, pos, 3) > gap + 7) return best;
        double score = -30 - walk - gap;
        if (best != null && best.score >= score) return best;
        lastSighting = enemy.observedTick();
        confirmBy = 0;
        return new Watch(id, at, pos, enemy.id(), "brush_screen", score, true);
    }

    /** Compare arrival with the target's closest pass, using only its last released heading.
     * For a fresh loss the route stays fixed; a blind estimate never follows the hidden body. */
    private Watch consider(AiObservation obs, TeamPlan team, String id, Vec3 at, double walk, UUID enemy,
                           Vec3 pos, Vec3 velocity, long now, long observed, boolean tentative, Watch best) {
        Vec3 toBrush = at.subtract(pos).multiply(1, 0, 1);
        double distance = toBrush.length();
        if (distance < 4 || distance > (hard ? 26 : 18) || observed > now || now - observed > memoryWindow()
                || Math.abs(pos.y - at.y) > 4 || movingAway(velocity, toBrush)) return best;
        boolean counter = false, engaged = false;
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            double approach = ally.pos().distanceTo(pos);
            if (approach <= 15) engaged = true;
            if (ally.pos().distanceToSqr(at) <= 11 * 11 && approach > distance
                    && approach <= 23 && ally.pos().subtract(pos).normalize().dot(toBrush.normalize()) > .8)
                counter = true;
        }
        boolean flank = hard && engaged && obs.self().level() >= 4
                && toBrush.dot(obs.arena().enemyFountain().subtract(pos).normalize()) > 2
                && (enemy.equals(team.focusEnemyId()) || obs.self().escapeReady());
        double speed = velocity.horizontalDistance();
        double along = speed > .045 ? toBrush.dot(velocity.scale(1 / speed)) : 0;
        double miss = Math.sqrt(Math.max(0, distance * distance - along * along));
        double reach = obs.self().role().isRanged() ? 11 : hard ? 6 : 4;
        if (speed > .045) {
            if (along < 2 || miss > reach) return best;
            double pace = Math.clamp(speed, .14, .35);
            double closest = along / pace - (now - observed);
            double contact = closest - Math.sqrt(Math.max(0, reach * reach - miss * miss)) / pace;
            if (closest < walk * 3.8 || contact > walk * 4 + holdTicks()) return best;
        } else if (!flank || distance > reach + 2 || walk > 10 || now - observed > 7) return best;
        // A detour through the enemy's current position would give the ambush away.
        if (walk > 0 && obs.self().pos().distanceTo(pos) + distance < walk + 3) return best;
        double score = (counter ? 5 : flank ? 4 : 0) + (enemy.equals(team.focusEnemyId()) ? 2 : 0)
                - walk * .4 - miss - (now - observed) * .12;
        if (best != null && best.score >= score) return best;
        lastSighting = observed;
        confirmBy = tentative ? now + 9 : 0;
        return new Watch(id, at, pos, enemy, counter ? "brush_counter" : flank ? "brush_flank" : "brush_intercept", score, false);
    }

    private static boolean safeGround(AiObservation obs, Vec3 at) {
        var grid = AiArenaNavGrid.active();
        return (grid == null || !grid.contains(at) || grid.isFineTileWalkable(at))
                && !obs.nearDanger(at, 1) && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, at)
                && !AiTerritorySafety.isInsideEnemyDefenseRange(obs, at, 2);
    }

    private static boolean compromised(AiObservation obs, String id, Vec3 at) {
        for (var device : obs.scouting().devices()) {
            if (id.equals(obs.scouting().brushAt(device.position()))) return true;
            if (!device.trap()) continue;
            var area = new AABB(device.position(), device.position()).inflate(TacticalSupplySystem.TRAP_RADIUS + .5);
            if (area.contains(at) || area.clip(obs.self().pos(), at).isPresent()) return true;
        }
        return AiTeamCoordinator.countNearbyActiveEnemies(obs, at, 14) > 1;
    }

    private static boolean occupied(AiObservation obs, String id) {
        for (var ally : obs.allies())
            if (ally.alive() && id.equals(obs.scouting().brushAt(ally.pos()))) return true;
        return false;
    }
}
