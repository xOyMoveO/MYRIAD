package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiTeamCoordinator.countNearbyActiveEnemies;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.CampView;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamMember;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.LaneSystem;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** After the opening, elect a single spare seat and a short, safe round trip together.
 * Uses the team's released map only. An unscouted marker is worth a look, never a shot. */
final class AiWingRotation {
    record Trip(TeamMember member, CampView camp, double score) {}
    private AiWingRotation() {}

    static Trip choose(AiObservation obs, List<TeamMember> team, List<TeamMember> candidates,
                       UUID prior, Map<String, Long> timers, long now) {
        if (team.size() != 3 || obs.camps().isEmpty()) return null;
        for (var m : team) {
            if (needsHelp(obs, m.pos(), m.hpRatio(), m.immobilized())) return null;
        }
        var wave = AiMacroPlanner.frontMinion(obs);
        var outer = pressuredTower(obs);
        if (outer != null && (outer.hpRatio() < .5 || countNearbyActiveEnemies(obs, outer.pos(), 21) >= 2)) return null;
        var tempo = obs.arena().tempo();
        int shared = Math.max(1, AiLaneEconomy.sharedWaveXp(obs));
        // Roles can change with health or a newly visible camp. An ally already
        // across the lane edge owns the trip, even before reaching attack range.
        TeamMember travelling = null;
        for (var m : team) {
            if (!onWing(obs, m.pos())) continue;
            if (travelling != null) return null;
            travelling = m;
        }
        Trip best = null;
        for (var m : candidates) {
            if (travelling != null && m != travelling) continue;
            if (m.level() < 3 || m.hpRatio() < .62 || m.immobilized()
                    || countNearbyActiveEnemies(obs, m.pos(), 14) > 0
                    || !covered(obs, team, m, wave, outer)) continue;
            for (var camp : obs.camps()) {
                if (camp.riftCrab() || !available(camp, timers, now)) continue;
                var type = MonsterType.byId(camp.typeId());
                if (type == null || type.isMediumMonster() && (m.level() < 4 || m.hpRatio() < .72)) continue;
                Vec3 at = camp.pos();
                double direct = m.pos().distanceTo(at);
                if (direct > 65 || camp.unscouted() && (direct < 9 || direct > 58)
                        || at.distanceToSqr(obs.arena().ownFountain()) > at.distanceToSqr(obs.arena().enemyFountain())
                        || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, at)
                        || AiTerritorySafety.isInsideEnemyDefenseRange(obs, at, 2)
                        || countNearbyActiveEnemies(obs, at, 24) != 0
                        || occupied(team, m, at)) continue;
                double walk = AiRouteEstimate.distance(obs, m.pos(), at, 3);
                if (walk > 76) continue;
                double eta = walk * 20 / 5.4;
                long spawn = camp.alive() ? 0 : timers.getOrDefault(camp.spawnPointId(), camp.respawnAtTick());
                double wait = Math.max(0, spawn - now - eta);
                if (wait > 35) continue;

                // On return we share income before reaching the lane centre. Only
                // budget a fraction of a neighbouring camp until we can see it.
                double back = Math.max(0, AiRouteEstimate.returnToLane(obs, at) - (LaneSystem.MINION_REWARD_RADIUS - 6));
                double clear = type.isMediumMonster() ? 170 : 100;
                double cost = eta + wait + clear + back * 20 / 5.4;
                double value = AiLaneEconomy.campXp(obs, type);
                if (type.isSmallMonster()) {
                    for (var other : obs.camps()) {
                        if (other == camp || other.riftCrab() || other.pos().distanceToSqr(at) > 16 * 16
                                || !other.alive() && timers.getOrDefault(other.spawnPointId(), other.respawnAtTick())
                                    > now + eta + clear) continue;
                        var partner = MonsterType.byId(other.typeId());
                        if (partner == null || !partner.isSmallMonster()) continue;
                        value += AiLaneEconomy.campXp(obs, partner) * (other.alive() ? 1 : .6);
                        cost += 70;
                        break;
                    }
                }
                double waves = cost / tempo.waveIntervalTicks();
                if (waves > (outer != null ? 1.10 : 1.38)) continue;
                double missed = Math.max(.2, waves - (wave == null ? .55 : .35));
                // A duo holding the lane can afford a short gold-positive clear,
                // but never trade multiple waves for a single low-value camp.
                double score = value / shared + Math.min(.30, type.getGold() / 140.0) - missed;
                if (score < -.08) continue;
                score += m.hpRatio() * .25 + (camp.alive() ? .18 : 0) - walk / 100
                        + (m.id().equals(prior) ? .5 : 0) - AiTeamCoordinator.roamRank(m.role()) * .10;
                if (best == null || score > best.score || score == best.score && m.id().compareTo(best.member.id()) < 0)
                    best = new Trip(m, camp, score);
            }
        }
        return best;
    }

    static CampView simpleTrip(AiObservation obs, long now) {
        if (!canSpareSeat(obs)) return null;
        var self = obs.self();
        for (var ally : obs.allies()) {
            var seat = AiMatchRuntime.seat(ally.id());
            if (seat == null || !seat.isAi()) continue;
            if (seat.difficulty() != AiDifficulty.EASY) return null;
            int other = AiTeamCoordinator.roamRank(ally.role()), own = AiTeamCoordinator.roamRank(self.role());
            if (other < own || other == own && ally.id().compareTo(self.playerId()) < 0) return null;
        }
        var site = AiTeamCoordinator.findBestOwnSideCamp(obs, self.faction(), self.pos(), self.level(), now, true);
        if (site == null || AiTeamCoordinator.isHeavyCamp(site.typeId())
                || mustReturn(obs, site.pos()) || AiRouteEstimate.distance(obs, self.pos(), site.pos(), 3) > 55)
            return null;
        return site;
    }

    private static boolean available(CampView c, Map<String, Long> timers, long now) {
        return c.alive() || timers.getOrDefault(c.spawnPointId(), c.respawnAtTick()) <= now + 240;
    }

    static boolean onWing(AiObservation obs, Vec3 pos) {
        if (AiMacroPlanner.distanceToLane(obs, pos) < 12) return false;
        for (var camp : obs.camps()) {
            if (pos.distanceToSqr(camp.pos()) < 32 * 32) return true;
        }
        return false;
    }

    private static boolean occupied(List<TeamMember> team, TeamMember m, Vec3 at) {
        for (var other : team) if (other != m && other.pos().distanceToSqr(at) < 15 * 15) return true;
        return false;
    }

    /** Recheck a trip using this seat's own delayed evidence. Do not send a second
     * player out while another teammate is already working a different camp. */
    static boolean mustReturn(AiObservation obs, Vec3 target) {
        if (obs.nearDanger(target, .6) || countNearbyActiveEnemies(obs, target, 16) > 0) return true;
        if (!obs.scouting().brushes().isEmpty()) {
            if (!canSpareSeat(obs)) return true;
            var outer = pressuredTower(obs);
            if (outer != null && (outer.hpRatio() < .5 || countNearbyActiveEnemies(obs, outer.pos(), 21) >= 2))
                return true;
        }
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            if (ally.pos().distanceToSqr(obs.self().pos()) <= 52 * 52
                    && needsHelp(obs, ally.pos(), ally.hpRatio(), ally.immobilized())) return true;
            if (ally.pos().distanceToSqr(target) < 15 * 15) continue;
            for (var camp : obs.camps()) {
                if (camp.alive() && !camp.riftCrab() && ally.pos().distanceToSqr(camp.pos()) < 9 * 9) return true;
            }
        }
        return false;
    }

    /** No assumptions about a human player's next input. A teammate in the jungle
     * or on the island is not a second lane defender even if standing near a wall. */
    static boolean canSpareSeat(AiObservation obs) {
        int ready = 0;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.immobilized() || ally.hpRatio() < .48 || onWing(obs, ally.pos())) continue;
            if (AiMacroPlanner.distanceToLane(obs, ally.pos()) <= 15) ready++;
        }
        return ready >= 2;
    }

    private static boolean needsHelp(AiObservation obs, Vec3 point, float hp, boolean pinned) {
        int near = countNearbyActiveEnemies(obs, point, 17);
        return near > 0 && (pinned || hp < .55 || near >= 3
                || near == 2 && (hp < .72 || countNearbyActiveEnemies(obs, point, 12) > 0));
    }

    private static boolean covered(AiObservation obs, List<TeamMember> team, TeamMember candidate,
                                   AiObservation.ObjectiveView wave, AiObservation.ObjectiveView outer) {
        Vec3 point = outer != null ? outer.pos() : wave == null ? null : wave.pos();
        // The wave may still be crossing the enemy half. Healthy teammates
        // holding our lane ahead of it need not already be in reward range.
        if (outer == null && point != null
                && point.distanceTo(obs.arena().ownFountain()) > candidate.pos().distanceTo(obs.arena().ownFountain()) + 36
                && AiMacroPlanner.distanceToLane(obs, candidate.pos()) < 18) point = null;
        int defenders = 0;
        for (var ally : team) {
            if (ally == candidate || ally.immobilized() || ally.hpRatio() < .48) continue;
            if (point == null ? AiMacroPlanner.distanceToLane(obs, ally.pos()) <= 15
                    : ally.pos().distanceToSqr(point) <= 27 * 27) defenders++;
        }
        int required = obs.scouting().brushes().isEmpty() ? 1 : 2;
        return defenders >= required && (point == null || defenders > countNearbyActiveEnemies(obs, point, 18));
    }

    private static AiObservation.ObjectiveView pressuredTower(AiObservation obs) {
        if (!AiTeamCoordinator.isOwnOuterPressured(obs, obs.self().faction())) return null;
        for (var o : obs.objectives()) {
            if (o.faction() == obs.self().faction() && o.isTower() && o.tier() == 1) return o;
        }
        return null;
    }
}
