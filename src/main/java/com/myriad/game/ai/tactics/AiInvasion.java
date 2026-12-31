package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiTeamCoordinator.countNearbyActiveEnemies;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.CampView;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.tactics.AiTeamCoordinator.PlayCall;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamMember;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamPlan;
import com.myriad.game.arena.MonsterType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * One visible small camp per opening. The clock belongs to the team's released
 * reports, including the guard's progress. A seat can separately veto an order
 * using private information without publishing the reason to teammates.
 */
final class AiInvasion {
    private static final String SCOUT = "scout_invade";
    private static final String RECHECK = "recheck_invade";
    private static final String EDGE = "edge_invade";
    private static final String PROBE = "edge_scout";
    private long lastConfirmed;
    private double confirmedGap;
    private long deadline;
    private long retry;
    private long checkAt;
    private double approach;
    private double support;
    private int approaches;
    private String reason = "start";
    String reason() { return reason; }

    void releaseProposal() {
        deadline = 0;
        lastConfirmed = 0;
        approaches = 0;
    }

    long deadline() { return deadline; }

    private static boolean edge(TeamPlan plan) {
        return EDGE.equals(plan.focusReason()) || PROBE.equals(plan.focusReason());
    }

    static boolean scouting(TeamPlan plan) {
        return plan.call() == PlayCall.INVADE_CAMP && (SCOUT.equals(plan.focusReason())
                || PROBE.equals(plan.focusReason()) || RECHECK.equals(plan.focusReason()));
    }

    /** A brief occlusion on the last approach revokes the attack immediately.
     * Travel only to the public marker. No extension of the original clear deadline. */
    TeamPlan recheck(AiObservation obs, TeamPlan prior, long now) {
        if (prior.call() != PlayCall.INVADE_CAMP || SCOUT.equals(prior.focusReason()) || edge(prior)
                || lastConfirmed == 0 || now - lastConfirmed > 36 || now >= deadline) return null;
        var site = tracked(obs, prior);
        if (site == null || !site.unscouted()) return null;
        var taker = member(AiTeamCoordinator.aliveTeam(obs, null), prior.junglerId());
        // One more second to round the last screen only after closing
        // the gap. Keep the original lease and the same public marker.
        if (taker == null) return null;
        double gap = taker.pos().distanceTo(site.marker());
        if (gap > 24 || now - lastConfirmed > 16 && gap + 1 >= confirmedGap) return null;
        var check = new TeamPlan(prior.computedTick(), PlayCall.INVADE_CAMP, prior.primaryObjective(),
                null, RECHECK, prior.flankerId(), prior.flankWaypoint(), prior.junglerId(), prior.junglerCampId(),
                site.marker(), -1, prior.teamPowerAdvantage(), false, false);
        return valid(obs, check, now) ? check : null;
    }

    static boolean ready(TeamMember member, AiDifficulty tier) {
        boolean hard = tier == AiDifficulty.HARD;
        return member.role() != com.myriad.game.ai.AiHeroPool.Role.SUPPORT
                && member.level() >= (hard ? 4 : 5) && member.hpRatio() >= (hard ? .72 : .8);
    }

    TeamPlan select(AiObservation obs, AiDifficulty tier, long now, TeamPlan ordinary, TeamPlan prior,
                    List<TeamMember> team, List<TeamMember> eligible, Map<String, Long> timers) {
        reason = now < retry ? "retry" : "no_tactical_map";
        if (tier == AiDifficulty.EASY || now < retry || obs.scouting().brushes().isEmpty()) return null;
        boolean continuing = deadline != 0;
        if (continuing && edge(prior)) {
            var owner = member(eligible, prior.junglerId());
            var site = tracked(obs, prior);
            if (now < deadline && owner != null && canDetour(obs, ordinary)
                    && edgeWindow(obs, team, owner, site, now, scouting(prior))) {
                reason = site.alive() ? "edge_clear" : "edge_scouting";
                return edgeOrder(now, ordinary, owner, site);
            }
            reason = now >= deadline ? "timeout" : site == null || !site.alive()
                    ? "edge_site_lost" : "edge_cover_lost";
            deadline = 0;
            retry = now + 200;
            return null;
        }
        if (!continuing && canDetour(obs, ordinary)) {
            // A visible camp on the near side of the garden has a short
            // exit to mid. Price a single clear against the next wave.
            TeamMember owner = null;
            CampView choice = null;
            double best = Double.POSITIVE_INFINITY;
            for (var m : eligible) {
                if (!ready(m, tier)) continue;
                for (var site : obs.camps()) {
                    if (site.spawnPointId() == null || site.unscouted() && timers.getOrDefault(site.spawnPointId(), 0L) > now
                            || !edgeWindow(obs, team, m, site, now, true)) continue;
                    double cost = m.pos().distanceTo(site.pos())
                            + (site.alive() ? 10 * site.health() / Math.max(1, site.maxHealth()) : 18);
                    if (cost < best) {
                        best = cost;
                        owner = m;
                        choice = site;
                    }
                }
            }
            // Price this candidate against own clears in the joint search.
            if (owner != null) {
                reason = choice.alive() ? "send_edge_clear" : "send_edge_scout";
                deadline = now + 12 * 20;
                lastConfirmed = 0;
                return edgeOrder(now, ordinary, owner, choice);
            }
        }
        // Regroup is issued only for a real local deficit at a visible fight.
        // Withdraw before a distant skirmish turns into a two-on-one.
        boolean free = (ordinary.call() == PlayCall.STANDARD_LANE
                || ordinary.call() == PlayCall.WIN_SIEGE_TOWER && obs.arena().aliveEnemyHeroCount() <= 1)
                && !ordinary.shouldCommitAllIn()
                && ordinary.teamPowerAdvantage() >= (continuing ? 1.0f : tier == AiDifficulty.HARD ? 1.04f : 1.10f);
        reason = ordinary.shouldCommitAllIn() ? "fight"
                : ordinary.call() != PlayCall.STANDARD_LANE ? ordinary.call().name() : "strength";
        Vec3 front = free ? coveredFront(obs, team, now, continuing) : null;
        if (free) {
            int seen = 0;
            for (var cue : obs.enemyCues()) if (cue.alive() && cue.visibleToTeam()) seen++;
            reason = seen < obs.arena().aliveEnemyHeroCount() ? "missing_contact"
                    : front == null ? "lane_or_recovery" : "no_ready_roamer";
        }
        if (continuing) {
            if (front != null && now < deadline && prior.call() == PlayCall.INVADE_CAMP) {
                var taker = member(eligible, prior.junglerId());
                var guard = member(eligible, prior.flankerId());
                var camp = tracked(obs, prior);
                // A glimpse on the way in does not make the direct route clear.
                // Reach the surveyed angle before switching to a live target.
                Vec3 lookout = null;
                var check = recheck(obs, prior, now);
                if (check != null && taker != null && (prior.flankerId() == null || guard != null)) {
                    reason = "recheck_occlusion";
                    return new TeamPlan(now, check.call(), front, null, RECHECK, check.flankerId(), check.flankWaypoint(),
                            check.junglerId(), check.junglerCampId(), check.junglerCampPos(), -1,
                            ordinary.teamPowerAdvantage(), false, false);
                }
                if (SCOUT.equals(prior.focusReason()) && taker != null && camp != null) {
                    var point = prior.junglerCampPos();
                    boolean arrived = taker.pos().distanceToSqr(point) <= 2.5 * 2.5;
                    if (!arrived || camp.unscouted()) lookout = point;
                    if (arrived && camp.unscouted() && approaches < 2 && deadline - now >= 30) {
                        // A first angle can still be screened by a ridge. Never extend the lease.
                        approaches++;
                        var nearer = AiRouteEstimate.closerLookout(obs, taker.pos(), camp.pos(), deadline - now);
                        if (nearer != null) lookout = nearer;
                    }
                }
                if (taker != null && (prior.flankerId() == null || guard != null)
                        && safe(obs, team, front, taker, camp, guard, prior.flankWaypoint(), lookout, now)
                        && (lookout != null || advancing(taker, camp, guard, prior.flankWaypoint(), now))) {
                    if (SCOUT.equals(prior.focusReason()) && lookout == null) deadline = now + 14 * 20;
                    if (lookout == null) {
                        lastConfirmed = now;
                        confirmedGap = taker.pos().distanceTo(camp.marker());
                    }
                    reason = lookout != null ? "scouting" : "clearing";
                    return order(now, ordinary, front, taker, camp, guard, prior.flankWaypoint(), lookout);
                }
            }
            // A disappearing objective, late guard, or a change of priority ends
            // this attempt. Don't immediately send a replacement to the next icon.
            if (now >= deadline) reason = "timeout";
            else if (front == null) reason = "stop_" + reason;
            else if (prior.call() != PlayCall.INVADE_CAMP) reason = "expired_order";
            else {
                var site = tracked(obs, prior);
                if (site == null || !site.alive() && !site.unscouted()) reason = "camp_empty";
                else if (site.unscouted() && !scouting(prior)) reason = "lost_site";
                else if (member(eligible, prior.junglerId()) == null) reason = "reassigned";
                else if (!open(obs, site.pos(), obs.arena().aliveEnemyHeroCount() == 3 ? 36 : 25))
                    reason = "contested_or_tower";
                else reason = "guard_route_or_time";
            }
            deadline = 0;
            retry = now + 10 * 20;
            return null;
        }
        if (front == null) return null;

        boolean hard = tier == AiDifficulty.HARD;
        TeamMember chosen = null;
        CampView site = null;
        Vec3 lookout = null;
        double best = Double.POSITIVE_INFINITY;
        for (var candidate : eligible) {
            if (!ready(candidate, tier) || candidate.immobilized()) continue;
            reason = "route_or_exposure";
            for (var camp : obs.camps()) {
                Vec3 watch = null;
                if (camp.unscouted() && !camp.riftCrab() && camp.spawnPointId() != null
                        && enemySide(obs, camp.pos())
                        && timers.getOrDefault(camp.spawnPointId(), 0L) <= now) {
                    watch = AiRouteEstimate.campLookout(obs, candidate.pos(), camp.pos());
                }
                if (!safe(obs, team, front, candidate, camp, null, null, watch, now)) continue;
                double walk = AiRouteEstimate.distance(obs, candidate.pos(), camp.pos(), 3);
                if (walk > (hard ? 55 : watch == null ? 43 : 50)) continue;
                double cost = walk + (watch == null ? 0 : 35) + 3 * AiTeamCoordinator.roamRank(candidate.role())
                        + 12 * (1 - candidate.hpRatio()) + AiRouteEstimate.returnToLane(obs, camp.pos()) * .5;
                // Allow a second approach in the six-second scouting budget. A distant
                // angle leaves less room to correct for a screening ridge or brush.
                if (watch != null && AiArenaNavGrid.active() != null)
                    cost += 4 * Math.max(0, watch.distanceTo(camp.marker()) - AiRouteEstimate.SURVEY_GAP);
                // Rank viable trips against staying in shared wave range. Denial is
                // discounted until confirmed. Never use a hidden generation to price a camp.
                var monster = MonsterType.byId(camp.typeId());
                double travel = (walk + AiRouteEstimate.returnToLane(obs, camp.pos())) * 20 / 5.4;
                double missed = Math.max(.2, (travel + AiWingRotation.clearTicks(obs, camp, monster, candidate.level()))
                        / obs.arena().tempo().waveIntervalTicks() - .35);
                double value = AiLaneEconomy.wave(obs).score(AiLaneEconomy.campXp(obs, monster),
                        AiLaneEconomy.campGold(obs, monster), missed, candidate.level());
                cost -= 12 * value + (watch == null ? 4 : 0);
                if (cost < best || cost == best && candidate.id().compareTo(chosen.id()) < 0) {
                    chosen = candidate;
                    site = camp;
                    lookout = watch;
                    best = cost;
                }
            }
        }
        if (chosen == null) return null;
        TeamMember guard = null;
        Vec3 post = null;
        if (lookout == null && obs.arena().aliveEnemyHeroCount() == 2) {
            // Keep the lane specialist in position. A human already covering
            // mid counts as cover but is never assigned a new movement order.
            for (var ally : eligible) {
                if (ally == chosen || ally.level() < 4 || ally.hpRatio() < .72
                        || guard != null && AiMacroPlanner.laneRank(ally.role()) <= AiMacroPlanner.laneRank(guard.role()))
                    continue;
                var at = AiBrushAmbush.supportBrush(obs, ally.pos(), site.pos());
                // Normal may cover a nearby junction on the way back. Only hard
                // can call a second seat all the way across the lane for this.
                if (at != null && (hard || AiBrushAmbush.localSupport(obs, ally.pos(), at))
                        && safe(obs, team, front, chosen, site, ally, at, null, now)) {
                    guard = ally;
                    post = at;
                }
            }
        }
        deadline = now + (lookout == null ? 14 : 6) * 20;
        approaches = 0;
        lastConfirmed = lookout == null ? now : 0;
        confirmedGap = chosen.pos().distanceTo(site.marker());
        checkAt = 0;
        if (lookout == null) advancing(chosen, site, guard, post, now);
        reason = lookout != null ? "send_scout" : "send_clear";
        return order(now, ordinary, front, chosen, site, guard, post, lookout);
    }

    private boolean advancing(TeamMember taker, CampView site, TeamMember guard, Vec3 post, long now) {
        if (now < checkAt) return true;
        double walk = taker.pos().distanceTo(site.pos());
        double help = guard == null ? 0 : guard.pos().distanceTo(post);
        if (checkAt != 0 && (walk > 11 && walk > approach - 3 || help > 5 && help > support - 3)) return false;
        approach = walk;
        support = help;
        checkAt = now + 4 * 20;
        return true;
    }

    private static TeamPlan order(long now, TeamPlan ordinary, Vec3 front, TeamMember taker,
                                  CampView site, TeamMember guard, Vec3 post, Vec3 lookout) {
        return new TeamPlan(now, PlayCall.INVADE_CAMP, front, null, lookout == null ? "invade_camp" : SCOUT,
                guard == null ? null : guard.id(), post, taker.id(), site.spawnPointId(), lookout == null ? site.pos() : lookout,
                -1, ordinary.teamPowerAdvantage(), false, false);
    }

    private static boolean canDetour(AiObservation obs, TeamPlan ordinary) {
        if (ordinary.shouldCommitAllIn() || ordinary.shouldPlaySafeBehind()
                || ordinary.call() != PlayCall.STANDARD_LANE && ordinary.call() != PlayCall.WIN_SIEGE_TOWER)
            return false;
        return obs.arena().matchElapsedTicks() > obs.arena().tempo().firstWaveTicks();
    }

    private static TeamPlan edgeOrder(long now, TeamPlan ordinary, TeamMember owner, CampView site) {
        return new TeamPlan(now, PlayCall.INVADE_CAMP, null, null, site.alive() ? EDGE : PROBE, null, null, owner.id(),
                site.spawnPointId(), site.pos(), -1, ordinary.teamPowerAdvantage(), false, false);
    }

    /** A short look at an exposed site may turn into a single clear.
     * Losing sight after confirmation revokes it, even with time left. */
    private static boolean edgeWindow(AiObservation obs, List<TeamMember> team, TeamMember owner,
                                      CampView site, long now, boolean scout) {
        if (owner == null || owner.role() == com.myriad.game.ai.AiHeroPool.Role.SUPPORT
                || owner.immobilized() || owner.hpRatio() < .67f || team.size() != 3
                || site == null || site.spawnPointId() == null
                || (site.alive() ? site.entityId() == null : !scout || !site.unscouted()
                    || owner.pos().distanceToSqr(site.marker()) < 5 * 5)
                || site.riftCrab() || site.pos().distanceToSqr(owner.pos()) > 36 * 36
                || !enemySide(obs, site.marker()) || !enemySide(obs, owner.pos())
                || AiMacroPlanner.distanceToLane(obs, site.marker()) > 31
                || site.marker().distanceToSqr(obs.arena().enemyFountain()) < 75 * 75
                || countNearbyActiveEnemies(obs, owner.pos(), 15) > 0 || !open(obs, site.pos(), 20)
                || !passage(obs, owner.pos(), site.pos())) return false;
        var type = MonsterType.byId(site.typeId());
        if (type == null || !type.isSmallMonster()) return false;
        var faction = obs.self().faction();
        if (AiTeamCoordinator.isOwnOuterPressured(obs, faction)
                || AiTeamCoordinator.findThreatenedBase(obs, faction) != null) return false;
        var target = AiTeamCoordinator.nextEnemyStructure(obs, faction);
        if (target != null && (target.isCrystal() || AiTerritorySafety.hasAlliedMinionUnderDefense(obs, target))) return false;
        // When returning from the island, the safe exit may be behind
        // the wave. Do not require walking through the fight to reach a holder.
        boolean nearby = site.alive() && owner.pos().distanceToSqr(site.pos()) <= 16 * 16;
        int holders = 0;
        boolean exit = false;
        for (var mate : team) {
            if (mate == owner) continue;
            if (mate.immobilized() || mate.hpRatio() < .55f
                    || countNearbyActiveEnemies(obs, mate.pos(), 17) >= 2
                    || countNearbyActiveEnemies(obs, mate.pos(), 12) > 0 && mate.hpRatio() < .75f) return false;
            double lane = AiMacroPlanner.distanceToLane(obs, mate.pos());
            if (lane > (nearby ? 21 : 15)) return false;
            if (lane <= 15) holders++;
            if (mate.pos().distanceToSqr(site.pos()) <= 48 * 48 && passage(obs, site.pos(), mate.pos())) exit = true;
        }
        if (holders == 0) return false;
        if (nearby && !exit) {
            for (Vec3 p : obs.arena().laneWaypoints()) {
                if (p.distanceToSqr(site.pos()) <= 36 * 36 && !enemySide(obs, p)
                        && open(obs, p, 16) && passage(obs, site.pos(), p)
                        && AiRouteEstimate.distance(obs, site.pos(), p, 2) <= 40) {
                    exit = true;
                    break;
                }
            }
        }
        if (!exit) return false;
        double walk = AiRouteEstimate.distance(obs, owner.pos(), site.pos(), 3);
        double back = AiRouteEstimate.returnToLane(obs, site.pos());
        if (walk > 39 || back > 36) return false;
        double cost = (walk + back) * 20 / 5.4 + AiWingRotation.clearTicks(obs, site, type, owner.level());
        // A returning opponent may already be in range before reaching the site.
        if (cost > 18 * 20 || obs.arena().aliveEnemyHeroCount() < 3
                && obs.arena().minEnemyRespawnTicks() - Math.max(0, now - obs.tick())
                    + Math.max(0, site.pos().distanceTo(obs.arena().enemyFountain()) - 15) * 20 / 6.4 < cost)
            return false;
        double missed = Math.max(.2, cost / obs.arena().tempo().waveIntervalTicks() - .2);
        return AiLaneEconomy.wave(obs).score(AiLaneEconomy.campXp(obs, type), AiLaneEconomy.campGold(obs, type),
                missed, owner.level()) > 0;
    }

    static boolean valid(AiObservation obs, TeamPlan plan, long now) {
        if (plan.call() != PlayCall.INVADE_CAMP || !obs.self().alive()) return false;
        var team = AiTeamCoordinator.aliveTeam(obs, null);
        if (edge(plan))
            return edgeWindow(obs, team, member(team, plan.junglerId()), tracked(obs, plan), now, scouting(plan));
        var front = coveredFront(obs, team, now, true);
        if (front == null) return false;
        var taker = member(team, plan.junglerId());
        var guard = member(team, plan.flankerId());
        return taker != null && (plan.flankerId() == null || guard != null)
                && safe(obs, team, front, taker, tracked(obs, plan), guard, plan.flankWaypoint(),
                        scouting(plan) ? plan.junglerCampPos() : null, now);
    }

    private static TeamMember member(List<TeamMember> members, UUID id) {
        for (var m : members) if (m.id().equals(id)) return m;
        return null;
    }

    private static CampView tracked(AiObservation obs, TeamPlan plan) {
        for (var c : obs.camps()) {
            if (plan.junglerCampId().equals(c.spawnPointId())) return c;
        }
        return null;
    }

    static boolean enemySide(AiObservation obs, Vec3 point) {
        return point.distanceToSqr(obs.arena().ownFountain()) > point.distanceToSqr(obs.arena().enemyFountain());
    }

    /** Missing contacts are never deaths. With both teams at full strength,
     * only a short solo clear is possible and two defenders must stay mid. */
    private static Vec3 coveredFront(AiObservation obs, List<TeamMember> team, long now, boolean continuing) {
        var arena = obs.arena();
        int enemies = arena.aliveEnemyHeroCount();
        if (team.size() != 3 || obs.scouting().brushes().isEmpty() || arena.laneWaypoints().size() < 2
                || arena.matchElapsedTicks() <= arena.tempo().firstWaveTicks()
                || enemies < 3 && arena.minEnemyRespawnTicks() - Math.max(0, now - obs.tick()) < (continuing ? 15 : 75)
                || AiTeamCoordinator.isOwnOuterPressured(obs, obs.self().faction())) return null;
        int observed = 0;
        for (var e : obs.enemyCues()) if (e.alive() && e.visibleToTeam()) observed++;
        if (observed < enemies) return null;
        for (var m : team) {
            if (m.hpRatio() < .55 || m.immobilized() || countNearbyActiveEnemies(obs, m.pos(), 14) > 0
                    || AiTerritorySafety.isInsideEnemyDefenseRange(obs, m.pos(), 1)) return null;
        }
        var tower = AiTeamCoordinator.nextEnemyStructure(obs, obs.self().faction());
        // A won fight can produce a siege order long before the next wave.
        // Send at most one scout in that gap and give the escort priority as
        // soon as it is close enough for the structure to become vulnerable.
        boolean waiting = enemies <= 1 && tower != null && tower.isTower();
        Vec3 front = null;
        int pushed = 0;
        for (var unit : obs.objectives()) {
            if (!unit.isMinion() || unit.health() <= 0) continue;
            if (unit.faction() != obs.self().faction()) {
                if (!enemySide(obs, unit.pos())) return null;
                if (waiting && AiTeamCoordinator.countNearbyActiveEnemies(obs, unit.pos(), 15) > 0) return null;
            } else if (enemySide(obs, unit.pos()) && AiMacroPlanner.distanceToLane(obs, unit.pos()) <= 10) {
                if (waiting && unit.pos().distanceToSqr(tower.pos()) <= 30 * 30) return null;
                pushed++;
                if (front == null || unit.pos().distanceToSqr(arena.enemyFountain())
                        < front.distanceToSqr(arena.enemyFountain())) front = unit.pos();
            }
        }
        if (pushed >= (continuing ? 1 : 2)) return front;
        if (!waiting || arena.minEnemyRespawnTicks() < (continuing ? 30 : 140)) return null;
        int defenders = 0;
        Vec3 guard = null;
        for (var m : team) {
            if (enemySide(obs, m.pos()) && AiMacroPlanner.distanceToLane(obs, m.pos()) <= 12) {
                defenders++;
                guard = m.pos();
            }
        }
        return defenders >= 2 ? guard : null;
    }

    private static boolean safe(AiObservation obs, List<TeamMember> team, Vec3 front, TeamMember taker,
                                CampView site, TeamMember guard, Vec3 post, Vec3 lookout, long now) {
        if (site == null || site.spawnPointId() == null
                || site.riftCrab() || !enemySide(obs, site.pos()) || taker.hpRatio() < .63) return false;
        boolean full = obs.arena().aliveEnemyHeroCount() == 3;
        if (taker.immobilized() || full && (guard != null
                || countNearbyActiveEnemies(obs, taker.pos(), 19) > 0)) return false;
        if (lookout == null) {
            if (!site.alive() || site.entityId() == null) return false;
        } else if (!site.alive() && !site.unscouted() || !open(obs, lookout, 19)) return false;
        var type = MonsterType.byId(site.typeId());
        if (type == null || !type.isSmallMonster() || !open(obs, site.pos(), full ? 36 : 25)) return false;
        // Escort minions can run straight into an enemy. The return corridor
        // ends at a healthy lane holder, not at the tip of the moving wave.
        Vec3 cover = null;
        for (var m : team) {
            if (m == taker || m == guard) continue;
            if (AiMacroPlanner.distanceToLane(obs, m.pos()) > 15
                    || !enemySide(obs, m.pos()) && m.pos().distanceToSqr(front) > 26 * 26
                    || obs.nearDanger(m.pos(), 1)
                    || countNearbyActiveEnemies(obs, m.pos(), 19) >= (guard == null ? 2 : 1)) return false;
            if (cover == null || m.pos().distanceToSqr(site.pos()) < cover.distanceToSqr(site.pos())) cover = m.pos();
        }
        if (guard != null && (post == null || guard.hpRatio() < .62 || !open(obs, post, 17)
                || obs.scouting().brushAt(post) == null || post.distanceToSqr(site.pos()) > 36 * 36
                || AiRouteEstimate.distance(obs, guard.pos(), post, 1) > 55
                || AiArenaNavGrid.segmentHitsHostileBarrier(guard.pos(), post, obs, .5))) return false;

        Vec3 from = taker.pos(), camp = site.pos();
        if (cover == null || from.distanceToSqr(camp) > 60 * 60
                || !passage(obs, from, camp) || !passage(obs, camp, cover)) return false;
        double walk = AiRouteEstimate.distance(obs, from, camp, 3);
        double back = AiRouteEstimate.returnToLane(obs, camp);
        double clear = site.alive() ? 20 + 90 * Math.clamp(site.health() / Math.max(1, site.maxHealth()), 0, 1) : 110;
        double cost = (Math.max(0, walk - 3) + back) * 20 / 5.4 + clear;
        // On the twin-bridge map the garden is about 47 blocks from mid. A
        // 36-block cap on the first look would require someone to be off lane
        // already. Still require the short approach before granting a clear.
        if (full) return (lookout == null ? walk <= 45 : lookout.distanceToSqr(camp) <= 36 * 36)
                && cost <= obs.arena().tempo().waveIntervalTicks();
        // A returning opponent can fire before reaching the camp. Count the age
        // of the released frame and budget the entire walk back to lane.
        double response = obs.arena().minEnemyRespawnTicks() - Math.max(0, now - obs.tick())
                + Math.max(0, camp.distanceTo(obs.arena().enemyFountain()) - 15) * 20 / 6.4;
        return cost <= Math.min(response, obs.arena().tempo().waveIntervalTicks() * 1.2);
    }

    /** Reject a visibly cut approach or exit before asking navigation to commit.
     * This checks the exposed corridor, not a guarantee of a traversable path. */
    private static boolean passage(AiObservation obs, Vec3 from, Vec3 to) {
        if (AiArenaNavGrid.segmentHitsHostileBarrier(from, to, obs, .5)) return false;
        for (int i = 1; i < 4; i++) {
            Vec3 point = from.lerp(to, i * .25);
            if (obs.nearDanger(point, 2) || countNearbyActiveEnemies(obs, point, 13) > 0
                    || AiTerritorySafety.isInsideEnemyDefenseRange(obs, point, 2)) return false;
        }
        return true;
    }

    private static boolean open(AiObservation obs, Vec3 at, double clearance) {
        return !AiTerritorySafety.isInEnemyFountainZone(obs, at, 4)
                && !AiTerritorySafety.isBehindFrontEnemyTower(obs, at, AiTerritorySafety.BEHIND_FRONT_TOWER_STRICT_MARGIN)
                && !AiTerritorySafety.isInsideEnemyDefenseRange(obs, at, 3)
                && !obs.nearDanger(at, 1) && countNearbyActiveEnemies(obs, at, clearance) == 0;
    }
}
