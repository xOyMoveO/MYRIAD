package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiHeroPool.Role;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import net.minecraft.world.phys.Vec3;

/** Time to contribute at a point, based only on the released map and observed positions.
 * This is a planning estimate, never permission to target an entity or enter a tower. */
final class AiArrival {
    // Blocks per tick. Plan our own walk conservatively and allow a faster enemy return.
    private static final double WALK = 5.4 / 20;
    private static final double FAST_RETURN = 6.4 / 20;
    static final int TRADE = 2 * 20;
    private static final int ATTACK_SETUP = 30;
    private static final int ROTATION = 15 * 20;
    private static final int NEVER = Integer.MAX_VALUE;

    private AiArrival() {}

    private static double reach(Role role) { return role.isRanged() ? 10 : 3; }

    static int ticks(AiObservation obs, Vec3 from, Role role, Vec3 target) {
        double range = reach(role);
        double travel = AiRouteEstimate.distance(obs, from, target, range);
        if (!Double.isFinite(travel)) return NEVER;
        return (int) Math.ceil(Math.max(0, travel - range) / WALK);
    }

    /** A long route to a distant island differs from a short crossing requiring an enormous
     * detour. Reject an excessive detour even when the objective is still uncontested. */
    static int crabTicks(AiObservation obs, Vec3 from, Role role, Vec3 island) {
        double range = reach(role);
        double direct = from.distanceTo(island);
        double route = AiRouteEstimate.distance(obs, from, island, range);
        if (route - direct > Math.max(20, 1.5 * direct)) return NEVER;
        return (int) Math.ceil(Math.max(0, route - range) / WALK);
    }

    /** Healthy teammates already in position or close enough to trade. No promise from a
     * far-away human, a dead ally or a teammate across the ravine. */
    private static int ready(AiObservation obs, Vec3 point, int limit, boolean island) {
        var self = obs.self();
        int n = self.alive() && self.hpRatio() >= .45f
                && (island ? crabTicks(obs, self.pos(), self.role(), point)
                        : ticks(obs, self.pos(), self.role(), point)) <= limit ? 1 : 0;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.hpRatio() >= .45f
                    && (island ? crabTicks(obs, ally.pos(), ally.role(), point)
                            : ticks(obs, ally.pos(), ally.role(), point)) <= limit) n++;
        }
        return n;
    }

    static int trading(AiObservation obs, Vec3 point) { return ready(obs, point, TRADE, false); }

    static int crabReady(AiObservation obs, Vec3 point, int limit) { return ready(obs, point, limit, true); }

    /** A damaged contested monster leaves less time to join. Scouting the public timer
     * adds only the known remaining wait, never an assumption that the camp is alive. */
    static int crabWindow(AiObservation.CampView crab, long now, int enemies) {
        if (enemies == 0) return 2 * ROTATION;
        if (!crab.alive()) return ROTATION + (int) Math.clamp(crab.respawnAtTick() - now, 0, ROTATION);
        double left = crab.health() / Math.max(1f, crab.maxHealth());
        return Math.clamp((int) Math.ceil(ROTATION * left), TRADE, ROTATION);
    }

    /** Public enemy respawn plus a fast walk from their fountain to a ranged firing position.
     * The push must leave time for a hit and withdrawal. Re-evaluate as the wave advances. */
    static boolean siege(AiObservation obs, AiObservation.ObjectiveView target, long now) {
        var self = obs.self();
        int arrival = ticks(obs, self.pos(), self.role(), target.pos());
        if (arrival == NEVER || self.playerId().equals(target.towerLockTarget())) return false;
        int remaining = obs.arena().minEnemyRespawnTicks();
        if (remaining <= 0 || arrival <= TRADE) return true;
        double returnTrip = Math.max(0, obs.arena().enemyFountain().distanceTo(target.pos()) - 14.5);
        double response = Math.max(0, remaining - Math.max(0, now - obs.tick())) + returnTrip / FAST_RETURN;
        double out = Math.max(0, AiTerritorySafety.effectiveDefenseRange(target) + 2 - reach(self.role()));
        return arrival + ATTACK_SETUP + out / WALK <= response;
    }

    /** Hold together on the near edge of a fight that fewer allies can actually reach.
     * Keep the rendezvous near the threatened ally instead of recalling the team to base. */
    static Vec3 regroup(AiObservation obs) {
        Vec3 fallback = null;
        int worstDeficit = 0;
        for (var e : obs.enemyCues()) {
            if (!e.alive() || !e.visibleToTeam()) continue;
            int enemies = AiTeamCoordinator.countNearbyActiveEnemies(obs, e.pos(), 20);
            if (enemies < 2) continue;
            int allies = trading(obs, e.pos());
            // If the near edge is a fair trade, do not order a retreat merely because the
            // far-side opponent in that same skirmish is a few steps beyond reach.
            if (allies >= enemies) return null;
            int deficit = enemies - allies;
            if (allies == 0 || deficit <= worstDeficit) continue;
            Vec3 towardHome = obs.arena().ownFountain().subtract(e.pos()).multiply(1, 0, 1).normalize();
            Vec3 spot = e.pos().add(towardHome.scale(19));
            if (spot.distanceToSqr(obs.arena().ownFountain()) > e.pos().distanceToSqr(obs.arena().ownFountain())) continue;
            fallback = AiTerritorySafety.clampGoalToSafeTerritory(obs, spot, false);
            worstDeficit = deficit;
        }
        return fallback;
    }
}
