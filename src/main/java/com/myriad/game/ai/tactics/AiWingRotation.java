package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiTeamCoordinator.countNearbyActiveEnemies;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.arena.FieldTrial;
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
    private enum Cover { ABSENT, NEARBY, IN_LANE }
    record Trip(TeamMember member, CampView camp, double score) {}
    private AiWingRotation() {}

    static Vec3 screenEntrance(AiObservation obs, Vec3 farmer) {
        Vec3 nearest = null;
        double best = 40 * 40;
        for (var waypoint : obs.arena().laneWaypoints()) {
            if (waypoint.distanceTo(obs.arena().ownFountain()) + 10 > waypoint.distanceTo(obs.arena().enemyFountain())
                    || obs.nearDanger(waypoint, 1)
                    || AiTerritorySafety.isInEnemyDefenseDanger(obs, waypoint)) continue;
            double gap = farmer.distanceToSqr(waypoint);
            if (gap < best) {
                nearest = waypoint;
                best = gap;
            }
        }
        return nearest;
    }

    /** Before the first wave, a healthy spare can check an exposed small
     * camp on the way up to mid. The first jungler and lane holder keep their
     * own jobs. The public marker grants movement only. */
    static CampView openingCrossing(AiObservation obs, AiTeamCoordinator.TeamPlan plan, long now) {
        var self = obs.self();
        long left = obs.arena().tempo().firstWaveTicks() - obs.arena().matchElapsedTicks();
        if (left < 60 || obs.scouting().brushes().isEmpty() || obs.allies().size() != 2
                || self.role() == com.myriad.game.ai.AiHeroPool.Role.SUPPORT || self.hpRatio() < .8
                || self.isCrowdControlled() || plan.junglerId() == null || self.playerId().equals(plan.junglerId())
                || plan.junglerCampPos() == null || plan.shouldCommitAllIn()
                || countNearbyActiveEnemies(obs, self.pos(), 18) > 0 || obs.nearDanger(self.pos(), 1)) return null;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() < .65 || ally.immobilized()) return null;
            if (ally.id().equals(plan.junglerId())) continue;
            if (AiMacroPlanner.distanceToLane(obs, ally.pos()) > 18
                    || countNearbyActiveEnemies(obs, ally.pos(), 14) > 0
                    || AiMacroPlanner.laneRank(ally.role()) > AiMacroPlanner.laneRank(self.role())
                        && ally.role() != com.myriad.game.ai.AiHeroPool.Role.SUPPORT
                    || ally.role() == self.role() && ally.id().compareTo(self.playerId()) < 0) return null;
        }
        for (var site : obs.camps()) {
            Vec3 at = site.marker();
            if (site.riftCrab() || site.spawnPointId() == null || AiInvasion.enemySide(obs, at)
                    || at.distanceToSqr(self.pos()) > 58 * 58 || at.distanceToSqr(plan.junglerCampPos()) < 40 * 40
                    || AiMacroPlanner.distanceToLane(obs, at) > 31
                    || at.distanceToSqr(obs.arena().ownFountain()) < 75 * 75
                    || countNearbyActiveEnemies(obs, at, 22) != 0 || obs.nearDanger(at, 1)
                    || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, at)
                    || AiTerritorySafety.isInsideEnemyDefenseRange(obs, at, 3)
                    || !site.alive() && !site.unscouted() && site.respawnAtTick() > now + left) continue;
            var type = MonsterType.byId(site.typeId());
            if (type == null || !type.isSmallMonster()) continue;
            double walk = AiRouteEstimate.distance(obs, self.pos(), at, 3);
            double back = AiRouteEstimate.returnToLane(obs, at);
            // The wave still has to walk from its spawn to the central crossing.
            if (walk <= 65 && back <= 36 && Math.max(walk * 20 / 5.4, site.respawnAtTick() - now)
                    + clearTicks(obs, site, type, self.level()) + back * 20 / 5.4 < left + 10 * 20)
                return site;
        }
        return null;
    }

    static Trip choose(AiObservation obs, List<TeamMember> team, List<TeamMember> candidates,
                       UUID prior, Map<String, Long> timers, long now) {
        return choose(obs, team, candidates, prior, timers, now, false);
    }

    static Trip choose(AiObservation obs, List<TeamMember> team, List<TeamMember> candidates,
                       UUID prior, Map<String, Long> timers, long now, boolean defending) {
        if (candidates.isEmpty() || team.size() < 2 || obs.camps().isEmpty() || obs.arena().ownFountain() == null) return null;
        boolean tactical = !obs.scouting().brushes().isEmpty();
        AiMatchTelemetry.trialDecision("assess");
        for (var m : team) if (needsHelp(obs, m.pos(), m.hpRatio(), m.immobilized())) {
            AiMatchTelemetry.trialDecision("ally_emergency");
            return null;
        }
        var wave = AiMacroPlanner.frontMinion(obs);
        var outer = pressuredTower(obs);
        if (outer != null && (outer.hpRatio() < .5 || countNearbyActiveEnemies(obs, outer.pos(), 21) >= 2)) return null;
        var tempo = obs.arena().tempo();
        var income = AiLaneEconomy.wave(obs);
        // One healthy defender can cover a quiet, unpressured lane during a respawn.
        boolean relief = singleCover(obs, outer) || AiRotationWindow.lightPressure(obs);
        // Roles can change with health or a newly visible camp. An ally already
        // across the lane edge owns the trip, even before reaching attack range.
        TeamMember travelling = null;
        for (var m : team) {
            // A long route has a gap between the lane and the first camp's
            // 32-block approach area. Its departing owner still occupies the role.
            if (FieldTrial.ROTATIONS && !AiRotationWindow.working(obs,m.id())
                    && AiRotationWindow.holding(obs,m.pos(),m.hpRatio(),m.immobilized())) continue;
            if (!onWing(obs, m.pos()) && !(m.id().equals(prior)
                    && AiMacroPlanner.distanceToLane(obs, m.pos()) >= 12)) continue;
            if (relief && (m.hpRatio() < .48 || m.immobilized())) continue;
            if (travelling != null) return null;
            travelling = m;
        }
        boolean quiet = outer == null && tactical
                && team.stream().noneMatch(a -> countNearbyActiveEnemies(obs, a.pos(), 22) > 0);
        boolean lostOuter = tactical && obs.objectives().stream().anyMatch(o -> o.isTower()
                && o.tier() == 1 && o.faction() != obs.self().faction() && o.health() > 0)
                && obs.objectives().stream().noneMatch(o -> o.isTower()
                    && o.tier() == 1 && o.faction() == obs.self().faction() && o.health() > 0);
        Trip best = null;
        for (var m : candidates) {
            if (travelling != null && m != travelling) continue;
            boolean early = m.level() < 3;
            if (early && (!quiet || team.size() < 3 || m.hpRatio() < .8) || m.hpRatio() < .62 || m.pos().distanceToSqr(obs.arena().ownFountain()) < 12 * 12 || m.immobilized()
                    || countNearbyActiveEnemies(obs, m.pos(), 15) > 0
                    || !covered(obs, team, m, wave, outer)) {
                AiMatchTelemetry.trialDecision("busy_or_uncovered");
                continue;
            }
            for (var camp : obs.camps()) {
                if (camp.riftCrab() || !available(camp, timers, now)) continue;
                var type = MonsterType.byId(camp.typeId());
                if (type == null || type.isMediumMonster() && (m.level() < 4 || m.hpRatio() < .72)) continue;
                Vec3 at = camp.pos();
                double direct = m.pos().distanceTo(at);
                // The two garden camps lie 85–97 blocks from the lane.
                // Price the round trip instead of dropping the public marker.
                boolean deep = quiet && m.hpRatio() >= .75;
                double limit = deep ? 110 : tactical && outer == null ? 76 : camp.unscouted() ? 58 : 65;
                if (team.size() < 3 && (!type.isSmallMonster() || direct > 55)) continue;
                if (direct > limit || camp.unscouted() && direct < 9
                        || at.distanceToSqr(obs.arena().ownFountain()) > at.distanceToSqr(obs.arena().enemyFountain())
                        || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, at)
                        || AiTerritorySafety.isInsideEnemyDefenseRange(obs, at, 2)
                        || obs.nearDanger(at, .6)
                        || countNearbyActiveEnemies(obs, at, 24) != 0
                        || occupied(team, m, at)) {
                    AiMatchTelemetry.trialDecision("range_risk_or_taken");
                    continue;
                }
                double walk = AiRouteEstimate.distance(obs, m.pos(), at, 3);
                if (early && (walk > 46 || AiRouteEstimate.returnToLane(obs, at) > 42)) continue;
                if (defending && (walk > 48 || AiRouteEstimate.returnToLane(obs, at) > 42)) continue;
                if (walk > (deep ? 120 : tactical && outer == null ? 85 : 76)) continue;
                // Ranged clears can begin before reaching the centre, but a
                // marker in fog never earns this discount.
                double approach = camp.alive() ? Math.max(0, walk - (m.role().isRanged() ? 8 : 2)) : walk;
                double eta = approach * 20 / 5.4;
                long spawn = camp.alive() ? 0 : timers.getOrDefault(camp.spawnPointId(), camp.respawnAtTick());
                double wait = Math.max(0, spawn - now - eta);
                if (wait > 35) continue;

                // On return we share income before reaching the lane centre. Only
                // budget a fraction of a neighbouring camp until we can see it.
                double back = Math.max(0, AiRouteEstimate.returnToLane(obs, at) - (LaneSystem.MINION_REWARD_RADIUS - 6));
                double clear = clearTicks(obs, camp, type, m.level());
                double cost = eta + wait + clear + back * 20 / 5.4;
                double xp = AiLaneEconomy.campXp(obs, type);
                double gold = AiLaneEconomy.campGold(obs, type);
                if (FieldTrial.ROTATIONS && FieldTrial.ECONOMY) {
                    if (FieldTrial.SPRING.equals(camp.spawnPointId())) { xp=380; gold=90; }
                    else if (FieldTrial.FORGE.equals(camp.spawnPointId())) { xp=295; gold=115; }
                    else { xp=FieldTrial.normal((int)xp,type); gold=FieldTrial.normal((int)gold,type); }
                }
                Vec3 exit = at;
                boolean pair = false;
                if (type.isSmallMonster()) {
                    for (var other : obs.camps()) {
                        if (other == camp || other.riftCrab() || other.marker().distanceToSqr(camp.marker()) > 16 * 16
                                || !other.alive() && timers.getOrDefault(other.spawnPointId(), other.respawnAtTick())
                                    > now + eta + clear) continue;
                        var partner = MonsterType.byId(other.typeId());
                        if (partner == null || !partner.isSmallMonster()) continue;
                        double between = AiRouteEstimate.distance(obs, at, other.pos(), 3);
                        if (between > 20 || countNearbyActiveEnemies(obs, other.pos(), 16) > 0
                                || obs.nearDanger(other.pos(), .6)) continue;
                        pair = true;
                        if (FieldTrial.ROTATIONS) {
                            exit=other.pos();
                            double after=Math.max(0,AiRouteEstimate.returnToLane(obs,exit)-(LaneSystem.MINION_REWARD_RADIUS-6));
                            cost+=(after-back)*20/5.4;
                            back=after;
                        }
                        double confidence = other.alive() || other.respawnAtTick() > 0 ? 1 : .6;
                        if (FieldTrial.ROTATIONS && FieldTrial.ECONOMY) confidence*=FieldTrial.BOUNTY_PERCENT/100.;
                        xp += AiLaneEconomy.campXp(obs, partner) * confidence;
                        gold += AiLaneEconomy.campGold(obs, partner) * confidence;
                        cost += clearTicks(obs, other, partner, m.level())
                                + Math.max(0, between - (m.role().isRanged() ? 9 : 3)) * 20 / 5.4;
                        break;
                    }
                }
                double waves = cost / tempo.waveIntervalTicks();
                boolean coveredPair = pair && quiet && m.hpRatio() >= .75f;
                double budget = outer != null ? 1.10 : walk > 76 && !coveredPair ? 1.20 : 1.38;
                if (waves > budget || defending && waves > 1 || early && waves > .75) {
                    AiMatchTelemetry.trialDecision("late_return");
                    continue;
                }
                // On a quiet lane a covered pair can be cleared between waves.
                // The round trip is still charged, including the second fight.
                double missed = Math.max(.2, waves - (wave == null ? .55 : .35));
                // A duo holding the lane can afford a short gold-positive clear,
                // but never trade multiple waves for a single low-value camp.
                missed=AiRotationWindow.missed(obs,m,team,exit,cost,back,missed);
                double score = income.score(xp, gold, missed, m.level());
                if (FieldTrial.ROTATIONS && FieldTrial.ECONOMY)
                    score += .12 * FieldTrial.amount(camp.spawnPointId(), type);
                if (!Double.isFinite(score) || score < -.08) {
                    AiMatchTelemetry.trialDecision("low_value");
                    continue;
                }
                // Cost already includes both legs. With cover, prefer filling a level
                // gap from a pair over competing with the other two heroes for the wave.
                int bestLevel = m.level();
                // After losing outer, catch up at a nearby camp while two
                // teammates hold the lane. Never discount the travel budget.
                if (coveredPair || lostOuter && walk <= 48)
                    for (var ally : team) bestLevel = Math.max(bestLevel, ally.level());
                score += Math.min(2, bestLevel - m.level()) * .16;
                // The elapsed-wave estimate has already priced both legs. Apply the
                // same residual distance cost to a covered medium clear and a pair.
                boolean coveredMedium = deep && type.isMediumMonster();
                score += m.hpRatio() * .25 + (camp.alive() ? .18 : 0) - walk / (coveredPair || coveredMedium ? 260 : 100)
                        + (m.id().equals(prior) ? .5 : 0) - AiTeamCoordinator.roamRank(m.role()) * .10;
                if (best == null || score > best.score || score == best.score && m.id().compareTo(best.member.id()) < 0)
                    best = new Trip(m, camp, score);
            }
        }
        if (best != null) AiMatchTelemetry.trialDecision("elected");
        return best;
    }

    static double clearTicks(AiObservation obs, CampView camp, MonsterType type, int level) {
        // Unseen camps use the public base value, never the live generation or aggro table.
        double hp = camp.alive() ? camp.health() : type.healthFor(obs.arena().tempo());
        double rate = Math.min(9, 1.6 + .55 * level);
        double mitigation = type.isMediumMonster() ? 1.55 : 1.1;
        return 10 + hp * mitigation / rate;
    }

    static CampView simpleTrip(AiObservation obs, long now) {
        var self = obs.self();
        if (self.role() == com.myriad.game.ai.AiHeroPool.Role.SUPPORT) return null;
        boolean opening = obs.arena().matchElapsedTicks() < obs.arena().tempo().firstWaveTicks()
                && !obs.scouting().brushes().isEmpty();
        // Walking out of the fountain precedes lane occupancy. Elect exactly
        // one bot from the public lineup without sharing a tactical frame.
        if (opening) {
            if (obs.allies().size() < 2 || obs.allies().stream().anyMatch(a -> !a.alive()
                    || a.immobilized() || a.hpRatio() < .6 || onWing(obs, a.pos()))) return null;
        } else if (!canSpareSeat(obs)) return null;
        for (var ally : obs.allies()) {
            var seat = AiMatchRuntime.seat(ally.id());
            if (ally.role() == com.myriad.game.ai.AiHeroPool.Role.SUPPORT) continue;
            if (seat == null || !seat.isAi() || !ally.alive() || ally.immobilized() || ally.hpRatio() < .6f) continue;
            if (seat.difficulty() != AiDifficulty.EASY) return null;
            int other = AiTeamCoordinator.roamRank(ally.role()), own = AiTeamCoordinator.roamRank(self.role());
            if (other < own || other == own && ally.id().compareTo(self.playerId()) < 0) return null;
        }
        var site = AiTeamCoordinator.findBestOwnSideCamp(obs, self.faction(), self.pos(), self.level(), now, true, true);
        if (site == null || AiTeamCoordinator.isHeavyCamp(site.typeId())
                || (opening ? obs.nearDanger(site.pos(), 1) || countNearbyActiveEnemies(obs, site.pos(), 24) != 0
                        : mustReturn(obs, site.pos()))
                || AiRouteEstimate.distance(obs, self.pos(), site.pos(), 3) > (opening ? 110 : 55))
            return null;
        return site;
    }

    private static boolean available(CampView c, Map<String, Long> timers, long now) {
        return c.alive() || timers.getOrDefault(c.spawnPointId(), c.respawnAtTick()) <= now + 240;
    }

    static boolean onWing(AiObservation obs, Vec3 pos) {
        double lateral = AiMacroPlanner.distanceToLane(obs, pos);
        if (lateral < 12) return false;
        // A player taking a flank on the edge of the 15-block lane band
        // is still cover. A public marker alone doesn't claim the jungle slot.
        // Keep the normal approach radius for the island and for deep trips.
        for (var camp : obs.camps()) {
            int radius = lateral <= 15 && !camp.riftCrab() ? 18 : 32;
            if (pos.distanceToSqr(camp.pos()) < radius * radius) return true;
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

    /** Finish an injured monster, or its visible neighbour as the first wave leaves
     * base. Never leave lane on this exception. A reachable rescue takes priority. */
    static boolean canFinish(AiObservation obs, CampView camp, boolean partner) {
        var self = obs.self();
        long sinceWave = obs.arena().matchElapsedTicks() - obs.arena().tempo().firstWaveTicks();
        boolean openingPair = partner && sinceWave <= 10 * 20 && self.hpRatio() >= .53
                && camp != null && !AiInvasion.enemySide(obs, camp.marker())
                && !AiTeamCoordinator.isHeavyCamp(camp.typeId());
        if (camp == null || !camp.alive() || camp.entityId() == null || camp.riftCrab()
                || camp.health() <= 0 || !openingPair && camp.health() > camp.maxHealth() * .65
                || self.hpRatio() < .45 || self.pos().distanceToSqr(camp.pos()) > 12 * 12
                || obs.nearDanger(self.pos(), 1) || obs.nearDanger(camp.pos(), 1)
                || countNearbyActiveEnemies(obs, camp.pos(), 16) != 0
                || countNearbyActiveEnemies(obs, self.pos(), 15) != 0
                || AiTeamCoordinator.isOwnOuterPressured(obs, self.faction())) return false;
        int holders = 0;
        for (var ally : obs.allies()) {
            // A distant reset before first contact with the wave is not
            // reason to leave a live partner while a healthy laner is present.
            if (openingPair && (!ally.alive() || self.pos().distanceToSqr(ally.pos()) > 52 * 52
                    && onWing(obs, ally.pos()))) continue;
            if (!ally.alive() || onWing(obs, ally.pos())) return false;
            if (ally.pos().distanceToSqr(self.pos()) <= 52 * 52
                    && needsHelp(obs, ally.pos(), ally.hpRatio(), ally.immobilized())) return false;
            if (laneCover(obs, ally.pos(), ally.hpRatio(), ally.immobilized(), false) == Cover.IN_LANE) holders++;
        }
        return obs.allies().size() == 2 && (holders > 0
                || openingPair && obs.allies().stream().anyMatch(a -> a.alive() && !a.immobilized()
                    && a.hpRatio() >= .48 && AiMacroPlanner.distanceToLane(obs, a.pos()) <= 18));
    }

    /** No assumptions about a human player's next input. A teammate in the jungle
     * or on the island is not a second lane defender even if standing near a wall. */
    static boolean canSpareSeat(AiObservation obs) {
        int ready = 0, inLane = 0;
        boolean quiet = !obs.scouting().brushes().isEmpty() && !AiTeamCoordinator.isOwnOuterPressured(obs, obs.self().faction());
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            var cover = laneCover(obs, ally.pos(), ally.hpRatio(), ally.immobilized(), quiet);
            if (cover != Cover.ABSENT) ready++;
            if (cover == Cover.IN_LANE) inLane++;
        }
        if (ready >= 2 && inLane >= 1) return true;
        if (AiRotationWindow.coveredQuietWave(obs) && obs.allies().stream()
                .noneMatch(a -> a.alive() && AiRotationWindow.working(obs, a.id()))) return true;
        return inLane >= 1 && singleCover(obs, pressuredTower(obs)) && obs.allies().stream()
                .noneMatch(a -> a.alive() && a.hpRatio() >= .48 && !a.immobilized() && onWing(obs, a.pos()));
    }

    private static boolean singleCover(AiObservation obs, AiObservation.ObjectiveView outer) {
        if (outer != null || obs.scouting().brushes().isEmpty()) return false;
        for (var enemy : obs.enemyCues()) {
            if (enemy.alive() && enemy.visibleToTeam() && AiMacroPlanner.distanceToLane(obs, enemy.pos()) <= 20
                    && !AiInvasion.enemySide(obs, enemy.pos())) return false;
        }
        return obs.arena().aliveEnemyHeroCount() <= 1
                || obs.arena().aliveEnemyHeroCount() == 2 && obs.enemyCues().stream()
                        .filter(e -> e.visibleToTeam() && e.alive()).count() == 2;
    }

    // One actual laner and one supporting seat. A short sidestep on a
    // quiet lane is fine, a teammate at another camp or the island isn't.
    private static Cover laneCover(AiObservation obs, Vec3 pos, float hp, boolean pinned, boolean quiet) {
        if (pinned || onWing(obs,pos) && !(FieldTrial.ROTATIONS && quiet
                && AiRotationWindow.holding(obs,pos,hp,false))) return Cover.ABSENT;
        double distance = AiMacroPlanner.distanceToLane(obs, pos);
        if (distance <= 15 && hp >= .48) return Cover.IN_LANE;
        if (quiet && hp >= .60 && distance <= 22
                && pos.distanceToSqr(obs.arena().ownFountain()) > 18 * 18
                && countNearbyActiveEnemies(obs, pos, 22) == 0) return Cover.NEARBY;
        return Cover.ABSENT;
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
                && countNearbyActiveEnemies(obs, point, 22) == 0
                && AiMacroPlanner.distanceToLane(obs, candidate.pos()) < 18) point = null;
        // Two healthy players between a distant wave and our tower can meet
        // it without walking up to the enemy to satisfy a proximity test.
        if (point != null && outer == null && !obs.scouting().brushes().isEmpty()
                && AiInvasion.enemySide(obs, point) && countNearbyActiveEnemies(obs, point, 22) == 0) {
            double front = point.distanceTo(obs.arena().ownFountain());
            int waiting = 0;
            for (var ally : team) {
                if (ally == candidate || ally.hpRatio() < .60 || ally.immobilized()
                        || AiMacroPlanner.distanceToLane(obs, ally.pos()) > 15
                        || countNearbyActiveEnemies(obs, ally.pos(), 19) > 0) continue;
                double lead = front - ally.pos().distanceTo(obs.arena().ownFountain());
                if (lead >= 0 && lead <= 60) waiting++;
            }
            if (waiting == 2) point = null;
        }
        int defenders = 0, inLane = 0;
        boolean tactical = !obs.scouting().brushes().isEmpty();
        for (var ally : team) {
            if (ally == candidate) continue;
            if (!tactical) {
                if (ally.immobilized() || ally.hpRatio() < .48) continue;
                if (point == null ? AiMacroPlanner.distanceToLane(obs, ally.pos()) <= 15
                        : ally.pos().distanceToSqr(point) <= 27 * 27) defenders++;
                continue;
            }
            var cover = laneCover(obs, ally.pos(), ally.hpRatio(), ally.immobilized(), outer == null);
            if (cover == Cover.ABSENT) continue;
            // Both must be on hand at a threatened tower. Between fights a
            // second defender can cover from one short rotation behind the wave.
            boolean holding = point == null || ally.pos().distanceToSqr(point) <= 27 * 27;
            if (!holding && (outer != null || ally.pos().distanceToSqr(point) > 45 * 45
                    || countNearbyActiveEnemies(obs, point, 22) != 0)) continue;
            defenders++;
            if (holding && cover == Cover.IN_LANE) inLane++;
        }
        if (tactical && inLane < 1) return false;
        boolean single = singleCover(obs,outer) || AiRotationWindow.lightPressure(obs) && outer == null;
        return defenders >= (tactical && !single ? 2 : 1)
                && (point == null || defenders > countNearbyActiveEnemies(obs, point, 18));
    }

    private static AiObservation.ObjectiveView pressuredTower(AiObservation obs) {
        if (!AiTeamCoordinator.isOwnOuterPressured(obs, obs.self().faction())) return null;
        for (var o : obs.objectives()) {
            if (o.faction() == obs.self().faction() && o.isTower() && o.tier() == 1) return o;
        }
        return null;
    }
}
