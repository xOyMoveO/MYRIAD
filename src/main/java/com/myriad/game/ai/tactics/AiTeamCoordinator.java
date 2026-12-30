package com.myriad.game.ai.tactics;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.arena.FieldTrial;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.arena.MonsterType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Faction-level shared tactical commander synchronizing all 3 seats on a team:
 * <ul>
 *   <li>Unified {@link PlayCall} (base defense, win-fight crystal/tower siege, Rift Crab contest
 *       or steal across the real-map bridges, pincer shutdown collapse on an overextended/fed carry,
 *       early 0:20 camp-tempo split, and anti-trickle team regroup).</li>
 *   <li>Shared focus and a stable flank route built from delayed team sight.</li>
 *   <li>Combat power comparison using observable levels and health, reserving strength for
 *       living opponents who are missing from the map.</li>
 * </ul>
 */
public final class AiTeamCoordinator {
    private static final String COVER_RETREAT = "cover_retreat";

    public enum PlayCall {
        DEFEND_BASE,
        WIN_SIEGE_CRYSTAL,
        WIN_SIEGE_TOWER,
        STEAL_CRAB,
        TEAM_CRAB,
        SHUTDOWN_COLLAPSE,
        REGROUP_STAGING,
        EARLY_TEMPO_SPLIT,
        INVADE_CAMP,
        STANDARD_LANE
    }

    public record TeamPlan(
            long computedTick,
            PlayCall call,
            Vec3 primaryObjective,
            UUID focusEnemyId,
            String focusReason,
            UUID flankerId,
            Vec3 flankWaypoint,
            UUID junglerId,
            String junglerCampId,
            Vec3 junglerCampPos,
            long junglerCampSpawnTick,
            float teamPowerAdvantage,
            boolean shouldCommitAllIn,
            boolean shouldPlaySafeBehind) {

        public static final TeamPlan EMPTY = new TeamPlan(
                -1L, PlayCall.STANDARD_LANE, null, null, "", null, null, null, null, null, -1L, 1.0f, false, false);
    }

    private record CacheKey(Faction faction, AiDifficulty difficulty) {}

    private static final Map<CacheKey, AiTeamOrders> GROUPS = new HashMap<>();

    private AiTeamCoordinator() {}

    public static void clearGlobal() { GROUPS.clear(); AiIntent.clear(); AiRotationWindow.clear(); }

    private static AiTeamOrders group(MatchSeat seat) {
        var key = new CacheKey(seat.faction(), seat.difficulty());
        var group = GROUPS.get(key);
        if (group == null || !group.match.equals(seat.matchId())) {
            group = new AiTeamOrders(seat.matchId(), seat.difficulty());
            GROUPS.put(key, group);
        }
        return group;
    }

    static void observe(AiObservation delayed, MatchSeat seat, long now) {
        if (seat != null && seat.isAi() && seat.difficulty() != AiDifficulty.EASY) {
            group(seat).publish(delayed, seat, now);
        }
    }

    static void leave(MatchSeat seat) {
        AiIntent.withdraw(seat.playerId());
        AiRotationWindow.leave(seat.playerId());
        if (!seat.isAi() || seat.difficulty() == AiDifficulty.EASY) return;
        var group = GROUPS.get(new CacheKey(seat.faction(), seat.difficulty()));
        if (group != null && group.match.equals(seat.matchId())) group.leave(seat);
    }

    static boolean pendingCover(MatchSeat seat, AiObservation local, long now) {
        return seat != null && seat.difficulty() == AiDifficulty.HARD && group(seat).pendingCover(seat, local, now);
    }

    static AiTeamOrders.Revision decision(AiObservation obs, MatchSeat seat, long now) {
        if (obs == null || seat == null || !seat.isAi() || seat.difficulty() == AiDifficulty.EASY) {
            return AiTeamOrders.Revision.NONE;
        }
        return group(seat).offer(seat, obs, now);
    }

    /** Compute directly for a standalone advisor, or read a revision eligible for this seat. */
    public static TeamPlan planFor(AiObservation obs, MatchSeat seat, long now) {
        return decision(obs, seat, now).plan();
    }

    /** Diagnostics only. Execution reads the revision previously accepted by this seat. */
    public static TeamPlan latestFor(Faction faction, AiDifficulty difficulty) {
        var group = GROUPS.get(new CacheKey(faction, difficulty));
        return group == null ? TeamPlan.EMPTY : group.latest().plan();
    }

    public static String raidReason(Faction faction, AiDifficulty difficulty) {
        var group = GROUPS.get(new CacheKey(faction, difficulty));
        return group == null ? "idle" : group.raidReason();
    }

    static boolean openingCampWindow(AiObservation obs) {
        return obs.arena().matchElapsedTicks() <= 75 * 20L;
    }

    static AiTeamOrders.Revision coordinate(AiObservation obs, MatchSeat seat, long now,
            TeamPlan prior, Set<UUID> active, Set<UUID> pinned, Map<String, Long> campTimers,
            AiInvasion invasion) {
        var self = obs.self();
        AiDifficulty diff = seat.difficulty();
        List<TeamMember> aliveTeam = aliveTeam(obs, pinned);

        if (aliveTeam.isEmpty()) return AiTeamOrders.Revision.NONE;

        // Independently elect the same open duties across NORMAL and HARD using this
        // tier's released facts. EASY and human allies remain free to act independently.
        var other = diff == AiDifficulty.HARD ? AiDifficulty.NORMAL : AiDifficulty.HARD;
        var peers = GROUPS.get(new CacheKey(seat.faction(), other));
        Set<UUID> pooled = active != null && peers != null && peers.match.equals(seat.matchId())
                ? new HashSet<>(active) : active;
        boolean mixed = pooled != active && peers.addMembers(pooled, obs.tick(), now);
        List<TeamMember> eligible = pooled == null ? aliveTeam
                : aliveTeam.stream().filter(m -> pooled.contains(m.id)).toList();
        // Routine solo farm and raids must leave the support with the lane. This
        // applies to replacements as well, even when only a support is reporting.
        var roamers = eligible.stream().filter(m -> m.role != AiHeroPool.Role.SUPPORT)
                .filter(m -> !FieldTrial.ROTATIONS || AiRotationWindow.ready(obs, m.id)).toList();
        TeamPlan call = computePlan(obs, self.faction(), diff, now, prior, aliveTeam, roamers,
                mixed ? null : prior.junglerId(), campTimers);
        // Both tiers can elect the same roamer using public health and levels.
        // Only the elected seat's own tier may issue a raid, never a peer order
        // based on a faster report or a different minimum level.
        // A support may still guard a brush, never take the camp itself.
        List<TeamMember> raiders = eligible;
        if (mixed) {
            var qualified = roamers.stream()
                    .filter(m -> AiInvasion.ready(m, active.contains(m.id) ? diff : other)).toList();
            var lead = pickBestRoamer(qualified, null);
            raiders = lead != null && active.contains(lead.id) ? List.of(lead) : List.of();
        }
        var raid = invasion.select(obs, diff, now, call, prior, aliveTeam, raiders, campTimers);
        if (raid != null) {
            var holders = eligible.stream().filter(m -> !m.id.equals(raid.junglerId())
                    && !m.id.equals(raid.flankerId())).toList();
            UUID anchor = chooseDuty(obs, holders, raid.primaryObjective(), 0);
            return new AiTeamOrders.Revision(raid, obs.tick(),
                    Math.min(invasion.deadline(), now + (diff == AiDifficulty.HARD ? 24 : 32)), null, anchor);
        }
        var wave = AiMacroPlanner.frontMinion(obs);
        var laners = call.junglerId() == null ? eligible
                : eligible.stream().filter(m -> !m.id.equals(call.junglerId())).toList();
        UUID anchor = chooseDuty(obs, laners, wave == null ? null : wave.pos(), 0);
        UUID scout = null;
        if (aliveTeam.size() > 1) {
            for (var camp : obs.camps()) {
                if (camp.riftCrab()) {
                    int opponents = countNearbyActiveEnemies(obs, camp.pos(), 19);
                    scout = chooseDuty(obs, eligible, camp.pos(), AiArrival.crabWindow(camp, now, opponents));
                    break;
                }
            }
        }
        return new AiTeamOrders.Revision(call, obs.tick(), now + (diff == AiDifficulty.HARD ? 24 : 32),
                scout, anchor);
    }

    // The shared decision uses controls confirmed by all reporters. An individual
    // seat can also withdraw on seeing a control in its own delayed frame.
    static List<TeamMember> aliveTeam(AiObservation obs, Set<UUID> pinned) {
        var self = obs.self();
        List<TeamMember> aliveTeam = new ArrayList<>(3);
        if (self.alive()) {
            aliveTeam.add(new TeamMember(self.playerId(), self.role(), self.pos(), self.hpRatio(), self.level(),
                    self.effectiveHp() < .35f * self.maxHealth(), self.velocity(), pinned == null
                            ? self.stunned() || self.rooted() : pinned.contains(self.playerId())));
        }
        for (var ally : obs.allies()) {
            if (ally.alive()) {
                aliveTeam.add(new TeamMember(ally.id(), ally.role(), ally.pos(), ally.hpRatio(), ally.level(),
                        ally.effectiveHp() < .35f * ally.maxHealth(), ally.velocity(), pinned == null
                                ? ally.immobilized() : pinned.contains(ally.id())));
            }
        }
        return aliveTeam;
    }

    /** Prefer the familiar role among members within one trade of the earliest arrival. */
    private static UUID chooseDuty(AiObservation obs, List<TeamMember> eligible, Vec3 point, int scoutWindow) {
        boolean scout = scoutWindow > 0;
        int[] arrival = new int[eligible.size()];
        int first = Integer.MAX_VALUE;
        for (int i = 0; i < eligible.size(); i++) {
            TeamMember member = eligible.get(i);
            int eta = Integer.MAX_VALUE;
            if (scout && member.hpRatio >= .55f && member.level >= 3) {
                eta = AiArrival.crabTicks(obs, member.pos, member.role, point);
                if (eta > scoutWindow) eta = Integer.MAX_VALUE;
            } else if (!scout && member.hpRatio >= .45f) {
                eta = point == null ? 0 : AiArrival.ticks(obs, member.pos, member.role, point);
            }
            arrival[i] = eta;
            first = Math.min(first, eta);
        }
        UUID selected = null;
        int best = Integer.MAX_VALUE;
        for (int i = 0; i < eligible.size(); i++) {
            if (arrival[i] == Integer.MAX_VALUE || arrival[i] - first > AiArrival.TRADE) continue;
            TeamMember member = eligible.get(i);
            int rank = scout ? roamRank(member.role) : AiMacroPlanner.laneRank(member.role);
            if (rank < best || rank == best && member.id.compareTo(selected) < 0) {
                selected = member.id;
                best = rank;
            }
        }
        return selected;
    }

    private static TeamPlan computePlan(AiObservation obs, Faction myFaction, AiDifficulty diff, long now,
            TeamPlan prior, List<TeamMember> aliveTeam, List<TeamMember> roamers,
            UUID priorRoamer, Map<String, Long> campTimers) {
        var self = obs.self();
        boolean hard = diff == AiDifficulty.HARD;
        Vec3 teamCentroid = Vec3.ZERO;
        double teamHpSum = 0.0;
        double teamLevelSum = 0.0;
        double ourCombatPower = 0.0;
        for (var m : aliveTeam) {
            teamCentroid = teamCentroid.add(m.pos);
            teamHpSum += m.hpRatio;
            teamLevelSum += m.level;
            ourCombatPower += (1.0 + (m.level - 1) * 0.22) * (0.45 + 0.55 * m.hpRatio);
        }
        teamCentroid = teamCentroid.scale(1.0 / aliveTeam.size());
        double teamAvgHp = teamHpSum / aliveTeam.size();
        double teamAvgLevel = teamLevelSum / aliveTeam.size();
        boolean activeLaneWave = hasUncollectedLaneWave(obs, myFaction);

        // Disappearing into brush must never look like dying. Estimate missing enemies
        // at an ordinary full health level, without guessing positions or cooldowns.
        List<AiObservation.EnemyCue> enemies = obs.enemyCues();
        double enemyCombatPower = 0.0;
        int highestEnemyLevel = 1;
        int seen = 0;
        for (var e : enemies) {
            if (!e.alive() || !e.visibleToTeam()) continue;
            seen++;
            enemyCombatPower += e.combatPowerScore();
            if (e.level() > highestEnemyLevel) highestEnemyLevel = e.level();
        }
        int aliveEnemies = obs.arena().aliveEnemyHeroCount();
        int missing = Math.max(0, aliveEnemies - seen);
        enemyCombatPower += missing * (1.0 + (teamAvgLevel - 1) * 0.22);
        float powerRatio = enemyCombatPower <= 0.1
                ? 2.0f
                : (float) (ourCombatPower / Math.max(0.3, enemyCombatPower));
        boolean playSafeBehind = aliveTeam.size() == 1 && (highestEnemyLevel >= self.level() + 3
                || (hard && aliveEnemies >= 2 && teamAvgHp < 0.7));

        // Compute unified Team Focus Target & Flank setup!
        FocusPick focus = chooseTeamFocusTarget(obs, aliveTeam, teamCentroid, teamAvgLevel, hard, prior.focusEnemyId());
        UUID flankerId = null;
        Vec3 flankWaypoint = null;
        boolean outerPressure = isOwnOuterPressured(obs, myFaction);
        int atFight = focus.id == null ? 0 : AiArrival.trading(obs, focus.pos);
        boolean covering = COVER_RETREAT.equals(focus.reason);
        boolean pincerWindow = !covering && atFight >= 2
                && !AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, focus.pos, 0.5)
                && (hard || focus.commitAllIn || "exposed_support".equals(focus.reason));
        if (pincerWindow && !outerPressure && powerRatio >= (hard ? 0.80f : 0.95f)) {
            TeamMember flanker = pickBestFlanker(roamers, focus.pos);
            if (flanker != null) {
                AiArenaNavGrid grid = AiArenaNavGrid.active();
                if (grid != null) {
                    // Keep one waypoint for this approach. Rebuilding it relative to a
                    // moving flanker every poll creates an orbit around a stationary victim.
                    boolean sameApproach = flanker.id.equals(prior.flankerId()) && focus.id.equals(prior.focusEnemyId());
                    Vec3 wp = sameApproach ? prior.flankWaypoint() : null;
                    if (wp == null) {
                        int sideSign = ((flanker.id.hashCode() ^ focus.id.hashCode()) & 1) == 0 ? 1 : -1;
                        wp = grid.findFlankWaypoint(flanker.pos, focus.pos, sideSign, obs);
                        if (wp == null) wp = grid.findFlankWaypoint(flanker.pos, focus.pos, -sideSign, obs);
                    }
                    if (wp != null && !AiTerritorySafety.isInEnemyDefenseDanger(obs, wp)
                            && wp.distanceToSqr(focus.pos) <= 28 * 28) {
                        flankerId = flanker.id;
                        flankWaypoint = wp;
                    }
                }
            }
        }

        boolean commitAllIn = !covering && focus.id != null && atFight >= countNearbyActiveEnemies(obs, focus.pos, 20)
                && ((focus.commitAllIn && powerRatio >= 0.8f)
                    || (powerRatio >= 1.25f && teamAvgHp >= 0.55));

        // ---- PRIORITY 1: Own crystal or high-ground tower emergency defense ----
        AiObservation.ObjectiveView threatenedBase = findThreatenedBase(obs, myFaction);
        if (threatenedBase != null) {
            // When two defenders already cover light pressure, only the elected
            // spare seat may take a nearby camp. All other seats still defend.
            if (!outerPressure && !commitAllIn && threatenedBase.isTower()
                    && !obs.scouting().brushes().isEmpty() && aliveTeam.size() == 3) {
                var spare = roamers.stream().filter(m -> coveredProbe(obs, threatenedBase, m.id)).toList();
                var trip = AiWingRotation.choose(obs, aliveTeam, spare, priorRoamer, campTimers, now, true);
                if (trip != null) {
                    var site = trip.camp();
                    return new TeamPlan(now, PlayCall.DEFEND_BASE, threatenedBase.pos(), null, "covered_defense",
                            null, null, trip.member().id(), site.spawnPointId(), site.pos(), site.respawnAtTick(),
                            powerRatio, false, false);
                }
            }
            // A call to protect a structure is not permission for a lone full chase.
            int defenders = 0;
            for (var ally : aliveTeam) {
                if (ally.hpRatio >= .45 && ally.pos.distanceToSqr(threatenedBase.pos()) <= 22 * 22) defenders++;
            }
            boolean advantage = defenders > countNearbyActiveEnemies(obs, threatenedBase.pos(), 26);
            return new TeamPlan(now, PlayCall.DEFEND_BASE, threatenedBase.pos(),
                    focus.id, focus.reason, null, null, null, null, null, -1L, powerRatio, commitAllIn && advantage, false);
        }

        // ---- PRIORITY 2: Won fight / man-advantage ruthless siege on Crystal / Tower ----
        AiObservation.ObjectiveView nextStruct = nextEnemyStructure(obs, myFaction);
        int minRespawn = obs.arena().minEnemyRespawnTicks();
        boolean waveAtStruct = nextStruct != null && AiTerritorySafety.hasSiegeEscort(obs, nextStruct);
        boolean localSiege = waveAtStruct && canConvertWave(obs, aliveTeam, nextStruct, aliveEnemies, hard);
        boolean strongSiegeWindow = nextStruct != null
                && (localSiege || (aliveEnemies == 0 && (minRespawn >= 160 || waveAtStruct || teamAvgHp >= 0.45))
                    || (aliveEnemies <= 1 && aliveTeam.size() >= 2 && (minRespawn >= 180 || waveAtStruct) && teamAvgHp >= 0.50)
                    || (!outerPressure && obs.arena().hasRiftSiegeBuff() && aliveTeam.size() >= 2
                        && aliveEnemies <= aliveTeam.size() && teamAvgHp >= 0.55));
        if (strongSiegeWindow) {
            if (FieldTrial.ROTATIONS && !waveAtStruct && !commitAllIn && !covering) {
                var spare = AiRotationWindow.beforeEscort(obs,nextStruct,aliveTeam,roamers,priorRoamer,campTimers,now);
                if (spare != null) {
                    var site = spare.camp();
                    return new TeamPlan(now, PlayCall.WIN_SIEGE_TOWER, nextStruct.pos(),
                            focus.id, "escort_pending", null, null, spare.member().id(), site.spawnPointId(),
                            site.pos(), site.respawnAtTick(), powerRatio, false, false);
                }
            }
            AiMatchTelemetry.trialDecision(waveAtStruct ? "siege_ready" : "siege_no_wave");
            PlayCall siegeCall = nextStruct.isCrystal() ? PlayCall.WIN_SIEGE_CRYSTAL : PlayCall.WIN_SIEGE_TOWER;
            return new TeamPlan(now, siegeCall, nextStruct.pos(),
                    focus.id, focus.reason, null, null, null, null, null, -1L, powerRatio, commitAllIn, false);
        }

        // ---- PRIORITY 3: Rift Crab STEAL or Coordinated Team Contest (routed across real-map bridges!) ----
        AiObservation.CampView liveCrab = findLiveRiftCrab(obs);
        if (liveCrab != null && aliveTeam.size() >= 2) {
            int enemiesAtCrab = countNearbyActiveEnemies(obs, liveCrab.pos(), 19.0);
            int alliesAtCrab = AiArrival.trading(obs, liveCrab.pos());
            int canReach = AiArrival.crabReady(obs, liveCrab.pos(), AiArrival.crabWindow(liveCrab, now, enemiesAtCrab));
            boolean damaged = liveCrab.health() < liveCrab.maxHealth() * 0.96f;
            boolean enemyHittingCrab = enemiesAtCrab > 0 || (damaged && alliesAtCrab == 0);
            if (enemyHittingCrab && teamAvgHp >= 0.45 && canReach >= Math.max(1, enemiesAtCrab)
                    && (!outerPressure || alliesAtCrab > 0)) {
                return new TeamPlan(now, PlayCall.STEAL_CRAB, liveCrab.pos(),
                        focus.id, "crab_steal", null, null, null, null, null, -1L, powerRatio, commitAllIn, false);
            }
            boolean stalemate = obs.arena().matchElapsedTicks() >= AiMacroPlanner.STALEMATE_TICKS;
            // A damaged crab with only friends beside it is our team's attempt, not a steal.
            boolean goodCrabTempo = teamAvgHp >= 0.55 && (!outerPressure || (damaged && alliesAtCrab > 0))
                    && (teamAvgLevel >= 3.0 || stalemate)
                    && (alliesAtCrab > 0 || !activeLaneWave || aliveEnemies <= 1 || stalemate)
                    && canReach >= Math.max(1, enemiesAtCrab);
            if (goodCrabTempo) {
                return new TeamPlan(now, PlayCall.TEAM_CRAB, liveCrab.pos(),
                        focus.id, "team_crab", null, null, null, null, null, -1L, powerRatio, commitAllIn, false);
            }
        }

        // The first clear uses public spawn times. Later rotations require
        // actual lane cover, including when a harmless wave approaches a tower.
        long elapsed = obs.arena().matchElapsedTicks();
        UUID junglerId = null;
        AiObservation.CampView assignedCamp = null;
        if (elapsed <= obs.arena().tempo().firstWaveTicks()) {
            if (!outerPressure && aliveTeam.size() >= 2) {
                var available = new ArrayList<>(roamers);
                while (!available.isEmpty()) {
                    TeamMember jungler = pickBestRoamer(available, priorRoamer);
                    if (jungler == null) break;
                    available.remove(jungler);
                    if (countNearbyActiveEnemies(obs, jungler.pos, 15) != 0) {
                        if (obs.camps().stream().anyMatch(c -> jungler.pos.distanceToSqr(c.pos()) < 16 * 16)) break;
                        continue;
                    }
                    if (!obs.scouting().brushes().isEmpty() && (aliveTeam.stream().anyMatch(m -> m != jungler
                            && m.hpRatio >= .48 && AiWingRotation.onWing(obs, m.pos())
                            && (!jungler.id.equals(priorRoamer)
                                || m.pos.distanceToSqr(jungler.pos) <= 40 * 40))
                            || aliveTeam.stream().noneMatch(m -> m != jungler && !m.immobilized && m.hpRatio >= .48))) continue;
                    assignedCamp = findBestOwnSideCamp(obs, myFaction, jungler.pos, jungler.level, now, true);
                    if (assignedCamp != null) {
                        junglerId = jungler.id;
                        break;
                    }
                    // A short wait at the entrance is still a live assignment. Do not
                    // elect a distant replacement merely because its travel absorbs the wait.
                    if (obs.camps().stream().anyMatch(c -> !c.riftCrab() && !c.alive()
                            && (c.unscouted() || c.respawnAtTick() > now) && jungler.pos.distanceToSqr(c.pos()) < 12 * 12)) break;
                }
            }
        } else if (!covering && !commitAllIn) {
            var trip = AiWingRotation.choose(obs, aliveTeam, roamers, priorRoamer, campTimers, now);
            if (trip != null) {
                junglerId = trip.member().id();
                assignedCamp = trip.camp();
            }
        }
        UUID activeJunglerId = assignedCamp != null ? junglerId : null;
        String activeCampId = assignedCamp != null ? assignedCamp.spawnPointId() : null;
        Vec3 activeCampPos = assignedCamp != null ? assignedCamp.pos() : null;
        long activeCampSpawnTick = assignedCamp != null ? assignedCamp.respawnAtTick() : -1L;

        // A hero assigned to a camp does not count as a member of a lane collapse.
        List<TeamMember> laneSquad = aliveTeam;
        if (activeJunglerId != null && aliveTeam.size() >= 2) {
            List<TeamMember> filtered = new ArrayList<>(aliveTeam.size() - 1);
            for (var m : aliveTeam) {
                if (!m.id.equals(activeJunglerId)) {
                    filtered.add(m);
                }
            }
            if (!filtered.isEmpty()) {
                laneSquad = filtered;
            }
        }

        // Only collapse when there is no uncollected wave and the opponent is exposed.
        if (hard && !covering && laneSquad.size() >= 2 && teamAvgHp >= 0.52 && !activeLaneWave && !outerPressure) {
            AiObservation.EnemyCue collapseTarget = findCollapseTarget(obs, laneSquad);
            if (collapseTarget != null && (collapseTarget.id().equals(focus.id) || atFight < 2
                    || AiArrival.trading(obs, collapseTarget.pos()) >= 2)) {
                boolean sameTarget = collapseTarget.id().equals(focus.id);
                return new TeamPlan(now, PlayCall.SHUTDOWN_COLLAPSE, collapseTarget.pos(),
                        collapseTarget.id(), "pincer_shutdown", sameTarget ? flankerId : null, sameTarget ? flankWaypoint : null,
                        activeJunglerId, activeCampId, activeCampPos, activeCampSpawnTick,
                        powerRatio, true, false);
            }
        }

        // ---- PRIORITY 5: Early-game Wing Camp Tempo Split (0:00 pre-spawn direct rotation -> 1:15 clear!) ----
        if (openingCampWindow(obs) && assignedCamp != null) {
            return new TeamPlan(now, PlayCall.EARLY_TEMPO_SPLIT, null,
                    focus.id, focus.reason, flankerId, flankWaypoint,
                    activeJunglerId, activeCampId, activeCampPos, activeCampSpawnTick,
                    powerRatio, commitAllIn, playSafeBehind);
        }

        // A distant third member should neither authorize a fight nor pull two ready allies home.
        if (!activeLaneWave && laneSquad.size() >= 2) {
            Vec3 regroup = AiArrival.regroup(obs);
            if (regroup != null) {
                return new TeamPlan(now, PlayCall.REGROUP_STAGING, regroup,
                        focus.id, "wait_for_backup", null, null, activeJunglerId, activeCampId,
                        activeCampPos, activeCampSpawnTick, powerRatio, false, playSafeBehind);
            }
        }

        // ---- DEFAULT: Mid Control + Active Mid-Game Jungler Wing Camp Farming! ----
        return new TeamPlan(now, PlayCall.STANDARD_LANE, null,
                focus.id, focus.reason, flankerId, flankWaypoint,
                activeJunglerId, activeCampId, activeCampPos, activeCampSpawnTick,
                powerRatio, commitAllIn, playSafeBehind);
    }

    record TeamMember(UUID id, AiHeroPool.Role role, Vec3 pos, float hpRatio, int level,
            boolean critical, Vec3 velocity, boolean immobilized) {}

    private record FocusPick(UUID id, Vec3 pos, String reason, boolean commitAllIn) {}

    private static FocusPick chooseTeamFocusTarget(
            AiObservation obs, List<TeamMember> team, Vec3 centroid, double averageLevel, boolean hard,
            UUID previousFocus) {
        UUID bestId = null;
        Vec3 bestPos = null;
        String bestReason = "";
        double bestScore = Double.NEGATIVE_INFINITY;
        boolean bestCommit = false;

        for (var e : obs.enemyCues()) {
            if (!e.alive() || !e.visibleToTeam()) continue;
            // Never call team focus-fire on an enemy sitting in enemy fountain or deep behind alive enemy towers!
            if (AiTerritorySafety.isInEnemyFountainZone(obs, e.pos(), 1.0)) continue;
            if (AiTerritorySafety.isBehindFrontEnemyTower(obs, e.pos(), AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN)) {
                continue;
            }
            double distFromTeam = e.pos().distanceTo(centroid);
            if (distFromTeam > (hard ? 42.0 : 34.0)) continue;
            double score = 12.0 - distFromTeam * 0.24;
            if (e.id().equals(previousFocus)) score += hard ? 3.0 : 1.5;
            String reason = "engage";
            boolean commit = false;

            if (e.effectiveHp() <= 0.28f * e.maxHealth()) {
                score += 14.0;
                reason = "execute";
                commit = true;
            }
            if (e.crowdControlled()) {
                score += 11.0;
                reason = "cc_chain";
                commit = true;
            }
            boolean underDefense = AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, e.pos(), 0.5);
            if (e.role() == AiHeroPool.Role.RANGED_DPS || e.role() == AiHeroPool.Role.MAGE) {
                score += 5.5;
            } else if (e.role() == AiHeroPool.Role.SUPPORT && !commit && !underDefense
                    && countNearbyHealthyAllies(team, e.pos(), hard ? 21.0 : 16.0) >= 2) {
                // Punish an exposed healer, without chasing one behind the enemy line
                // or abandoning a nearly secured elimination.
                score += hard ? 10.0 : 7.0;
                reason = "exposed_support";
            }
            if (e.highThreatCarry()) {
                score += 3.5 + Math.max(0, e.level() - averageLevel) * 1.4;
            }
            if (e.recalling() || e.drawingBow() || e.casting()) {
                score += 4.0;
            }
            // Covering a teammate's exit keeps the group facing the pursuer. It must
            // not release a flanker or turn a local rescue into a full-team chase.
            if (!commit && !underDefense && !e.recalling() && canCover(obs, team, e.pos(), hard)) {
                score += hard ? 11 : 8;
                reason = COVER_RETREAT;
            } else {
                for (var m : team) {
                    if (m.role.isRanged() && e.pos().distanceToSqr(m.pos) <= 49.0 && m.hpRatio < .75f) {
                        score += 7.5;
                        reason = "peel_carry";
                        break;
                    }
                }
            }
            // A remote sliver of health must not pull a ready pair away from a fight.
            // Apply arrival to competing targets before locking the shared focus.
            if (obs.enemyCues().size() > 1 && !COVER_RETREAT.equals(reason) && !"peel_carry".equals(reason)
                    && AiArrival.trading(obs, e.pos()) == 0) {
                score -= hard ? 16 : 11;
                commit = false;
            }
            if (underDefense) {
                score -= 12.0;
                commit = false;
            }
            if (score > bestScore) {
                bestScore = score;
                bestId = e.id();
                bestPos = e.pos();
                bestReason = reason;
                bestCommit = commit;
            }
        }
        if (bestId == null) {
            for (var e : obs.visibleEnemies()) {
                if (AiTerritorySafety.isInEnemyFountainZone(obs, e.pos(), 1.0)) continue;
                if (AiTerritorySafety.isBehindFrontEnemyTower(obs, e.pos(), AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN)) {
                    continue;
                }
                double distFromTeam = e.pos().distanceTo(centroid);
                if (distFromTeam > 36.0) continue;
                double score = 10.0 - distFromTeam * 0.25;
                if (e.id().equals(previousFocus)) score += hard ? 3.0 : 1.5;
                if (e.hpRatio() <= 0.28f) score += 12.0;
                if (e.crowdControlled()) score += 9.5;
                if (e.role() == AiHeroPool.Role.RANGED_DPS || e.role() == AiHeroPool.Role.MAGE) score += 4.5;
                if (score > bestScore) {
                    bestScore = score;
                    bestId = e.id();
                    bestPos = e.pos();
                    bestReason = e.crowdControlled() ? "cc_chain" : "focus";
                    bestCommit = e.hpRatio() <= 0.28f || e.crowdControlled();
                }
            }
        }
        return new FocusPick(bestId, bestPos, bestReason, bestCommit);
    }

    private static boolean canCover(AiObservation obs, List<TeamMember> team, Vec3 enemy, boolean hard) {
        for (var m : team) {
            if (!m.critical && !m.immobilized) continue;
            double distanceSq = enemy.distanceToSqr(m.pos);
            if (distanceSq > 4.5 * 4.5) {
                if (!hard || distanceSq > 9 * 9) continue;
                // Earlier warning needs evidence of withdrawal, with the opponent
                // behind the runner rather than on the safe side of the formation.
                Vec3 home = obs.arena().ownFountain().subtract(m.pos).multiply(1, 0, 1).normalize();
                if ((!m.immobilized && m.velocity.dot(home) < .08) || enemy.subtract(m.pos).dot(home) > -2) continue;
            }
            return AiArrival.trading(obs, enemy) > 0;
        }
        return false;
    }

    /**
     * Detects a juicy collapse target on HARD:
     * 1. Isolated enemy carry/hero far from enemy teammates & outside their tower!
     * 2. Overextended enemy pushing our side of the map!
     * 3. Enemy farming a wing camp or channeling recall nearby!
     */
    private static AiObservation.EnemyCue findCollapseTarget(AiObservation obs, List<TeamMember> team) {
        Vec3 ownBase = obs.arena().ownCrystal();
        Vec3 enemyBase = obs.arena().enemyCrystal();
        AiObservation.EnemyCue best = null;
        double bestScore = 3.0;

        for (var e : obs.enemyCues()) {
            if (!e.alive() || !e.visibleToTeam()) continue;
            if (AiTerritorySafety.isInEnemyFountainZone(obs, e.pos(), 1.5)) continue;
            if (AiTerritorySafety.isBehindFrontEnemyTower(obs, e.pos(), AiTerritorySafety.BEHIND_FRONT_TOWER_STRICT_MARGIN)) {
                continue;
            }
            if (AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, e.pos(), 0.5)) continue;

            // Count how many enemy teammates are near this target (isolated if 0!).
            int enemyBackups = 0;
            for (var other : obs.enemyCues()) {
                if (other.alive() && other.visibleToTeam() && !other.id().equals(e.id())
                        && other.pos().distanceToSqr(e.pos()) <= 400.0) {
                    enemyBackups++;
                }
            }
            // Only count healthy allies able to contribute within the next 4.5 seconds.
            int ourCollapsers = 0;
            for (var m : team) {
                if (m.hpRatio >= 0.48f && AiArrival.ticks(obs, m.pos, m.role, e.pos()) <= 90) ourCollapsers++;
            }
            if (ourCollapsers <= enemyBackups + 1) continue;

            boolean inOurHalf = e.pos().distanceToSqr(ownBase) < e.pos().distanceToSqr(enemyBase);
            // If an active enemy minion wave is pushing uncontested in lane, only collapse for an in-our-half or low-HP target!
            if (!inOurHalf && e.hpRatio() > 0.55f && !e.nearRiftCrab() && !e.recalling()) continue;
            double score = (ourCollapsers - enemyBackups) * 3.5;
            if (inOurHalf) score += 3.5;
            if (e.highThreatCarry()) score += 3.0;
            if (e.nearNeutralCamp() || e.recalling()) score += 3.0;
            if (e.hpRatio() < 0.65f) score += 2.5;

            if (score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    private static TeamMember pickBestRoamer(List<TeamMember> team, UUID assigned) {
        TeamMember best = null;
        int bestRank = Integer.MAX_VALUE;
        for (var m : team) {
            if (m.hpRatio < .52f || m.immobilized) continue;
            if (m.id.equals(assigned)) return m;
            int rank = roamRank(m.role);
            // Deterministic UUID tie-breaker ensures all 3 seats agree on the exact same designated jungler!
            if (rank < bestRank || (rank == bestRank && best != null && m.id.compareTo(best.id) < 0)) {
                bestRank = rank;
                best = m;
            }
        }
        return best;
    }

    static int roamRank(AiHeroPool.Role role) {
        return switch (role) {
            case ASSASSIN -> 0;
            case BRUISER -> 1;
            case VANGUARD -> 2;
            case MAGE -> 3;
            case RANGED_DPS -> 4;
            case SUPPORT -> 5;
        };
    }

    /** The same inexpensive election works across mixed-difficulty seats. */
    static boolean isRoamer(AiObservation obs) {
        int own = roamRank(obs.self().role());
        int teammates = 0;
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            teammates++;
            int other = roamRank(ally.role());
            if (other < own || (other == own && ally.id().compareTo(obs.self().playerId()) < 0)) return false;
        }
        return teammates > 0;
    }

    private static TeamMember pickBestFlanker(List<TeamMember> team, Vec3 targetPos) {
        TeamMember best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (var m : team) {
            double d2 = m.pos.distanceToSqr(targetPos);
            if (m.role.isRanged() || m.hpRatio < 0.50f || d2 <= 15 * 15 || d2 > 38 * 38 || m.level < 3) continue;
            double roleBonus = switch (m.role) {
                case ASSASSIN -> 6.0;
                case BRUISER -> 4.5;
                case VANGUARD -> 2.5;
                default -> 0.0;
            };
            double score = roleBonus - Math.sqrt(d2) * 0.10;
            if (score > bestScore) {
                bestScore = score;
                best = m;
            }
        }
        return best;
    }

    /** Picks the closest safe own-side neutral camp (accounting for real-map distances and pre-spawn ETA!). */
    public static AiObservation.CampView findBestOwnSideCamp(
            AiObservation obs, Faction myFaction, Vec3 fromPos, int level) {
        return findBestOwnSideCamp(obs, myFaction, fromPos, level, obs == null ? 0L : obs.tick(), false);
    }

    /**
     * Spatio-temporal camp selector:
     * - Considers both live camps AND upcoming camps whose spawn timer matches walking ETA
     *   (e.g. at 0:00 when small camps spawn at 0:20 and take ~14-20s to reach from fountain,
     *   the jungler routes directly from fountain at 0:00 instead of walking to mid then turning around!).
     * - Prefers own-side paired small camps so the jungler clears an entire camp pair cleanly.
     */
    public static AiObservation.CampView findBestOwnSideCamp(
            AiObservation obs, Faction myFaction, Vec3 fromPos, int level, long now, boolean allowPreSpawn) {
        return findBestOwnSideCamp(obs, myFaction, fromPos, level, now, allowPreSpawn, false);
    }

    static AiObservation.CampView findBestOwnSideCamp(AiObservation obs, Faction myFaction, Vec3 fromPos,
            int level, long now, boolean allowPreSpawn, boolean smallOnly) {
        if (obs == null || fromPos == null) return null;
        Vec3 ownBase = obs.arena().ownFountain();
        Vec3 enemyBase = obs.arena().enemyFountain();
        AiObservation.CampView best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        var tempo = obs.arena().tempo();
        boolean opening = obs.arena().matchElapsedTicks() <= tempo.firstWaveTicks();
        // Compare the opportunity cost with staying in the shared wave. A slower
        // wave and richer camps leave time to take a more distant medium camp.
        int sharedXp = Math.max(1, AiLaneEconomy.wave(obs).sharedXp());

        for (var c : obs.camps()) {
            if (c.riftCrab()) continue;
            boolean heavy = isHeavyCamp(c.typeId());
            if (heavy && (level < 4 || smallOnly)) continue;
            var type = MonsterType.byId(c.typeId());
            double relativeXp = type == null ? .5 : Math.min(1, (double) AiLaneEconomy.campXp(obs, type) / sharedXp);
            double travelBudget = tempo.waveIntervalTicks() * (.55 + .25 * relativeXp);
            // NEVER invade camps deep behind the enemy's surviving front tower or near enemy fountain!
            if (AiTerritorySafety.isInEnemyFountainZone(obs, c.pos(), 4.0)
                    || AiTerritorySafety.isBehindFrontEnemyTower(obs, c.pos(), 4.0)) {
                continue;
            }
            double ownDistanceSq = c.pos().distanceToSqr(ownBase);
            double enemyDistanceSq = c.pos().distanceToSqr(enemyBase);
            // On a tactical map, only the team invasion order can send a seat
            // across mid. Keep the legacy selector on maps without brush.
            if (!obs.scouting().brushes().isEmpty() && ownDistanceSq > enemyDistanceSq) continue;
            boolean ownHalf = ownDistanceSq <= enemyDistanceSq * 1.15;
            boolean sheltered = ownDistanceSq < enemyDistanceSq * 0.55;
            if (!ownHalf) {
                // Missing opponents aren't proof that an invade is safe.
                if (level < 6 || obs.arena().aliveEnemyHeroCount() > 1
                        || countNearbyActiveEnemies(obs, c.pos(), 42.0) > 0) continue;
            }

            double straightDist = c.pos().distanceTo(fromPos);
            double radius = heavy && relativeXp >= .85 ? 60 : 45;
            if (straightDist > (opening ? 145 : radius) || (c.unscouted() && (!allowPreSpawn || !ownHalf
                    || straightDist > radius - 7 || straightDist < 9.0))) continue;
            double walkDist = AiRouteEstimate.distance(obs, fromPos, c.pos(), 3);
            if (walkDist > 165.0) continue;

            long waitTicks = 0L;
            if (!c.alive() && !c.unscouted()) {
                if (!allowPreSpawn || c.respawnAtTick() <= 0L) continue;
                long remTicks = c.respawnAtTick() - now;
                long walkTicks = (long) Math.ceil((walkDist / 5.4) * 20.0);
                // Early in the match a small wait in our own jungle beats an opening
                // duel over a contested camp in the center. Later, minimize dead time.
                long patience = sheltered && level == 1 ? 220L : 140L;
                if (remTicks < -20L || remTicks > walkTicks + patience) continue;
                waitTicks = Math.max(0L, remTicks - walkTicks);
            }

            // Arriving before the next wave is insufficient. Include the shortest
            // walk back to the actual lane, spawn wait, and a basic clear allowance.
            double returnDistance = AiRouteEstimate.returnToLane(obs, c.pos());
            if (!Double.isFinite(returnDistance)) continue;
            double tripTicks = (walkDist + returnDistance) * (20.0 / 5.4) + waitTicks + (heavy ? 10 : 7) * 20;
            if (!opening && tripTicks > travelBudget) continue;

            // Bonus for paired camps (e.g. two small monsters ~7-10b apart) so the jungler sweeps both in one trip!
            boolean hasNearbyPartner = false;
            for (var other : obs.camps()) {
                if (other == c || other.riftCrab() || heavy || isHeavyCamp(other.typeId())) continue;
                if (other.pos().distanceToSqr(c.pos()) <= 256.0
                        && (other.alive() || (allowPreSpawn && other.respawnAtTick() > 0L
                                && other.respawnAtTick() - now <= 24 * 20L))) {
                    hasNearbyPartner = true;
                    break;
                }
            }

            double value = type == null ? (heavy ? 17 : 12)
                    : 6 + relativeXp * 5 + type.getGold() / 15.0;
            if (hasNearbyPartner) value += 5.0;
            double score = value - walkDist * 0.16 - returnDistance * .10 - (waitTicks / 20.0) * 0.85
                    + (c.alive() ? 3.5 : c.unscouted() ? -6.0 : 0.0)
                    + (sheltered && level <= 2 ? 12.0 : ownHalf ? 6.0 : -5.0);
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    public static boolean isHeavyCamp(String typeId) {
        return typeId != null && (typeId.contains("jade_beast") || typeId.contains("heavy_walker"));
    }

    static AiObservation.ObjectiveView findThreatenedBase(AiObservation obs, Faction myFaction) {
        AiObservation.ObjectiveView threatenedTower = null;
        AiObservation.ObjectiveView crystal = null;
        for (var obj : obs.objectives()) {
            if (obj.faction() != myFaction) continue;
            boolean highPriority = obj.isCrystal() || (obj.isTower() && obj.tier() >= 2);
            if (!highPriority) continue;
            if (!obj.isCrystal()) {
                if (countNearbyActiveEnemies(obs, obj.pos(), 19) > 0
                        || waveAtTower(obs, obj)) threatenedTower = obj;
                continue;
            }
            // A single escort inside the 12-block ring removes protection. Beyond the
            // immediate danger area, leave room to meet the wave rather than camping in base.
            boolean critical = obj.hpRatio() < .60f;
            if (incomingMinions(obs, obj.pos(), 12 * 12) > 0 || countNearbyActiveEnemies(obs, obj.pos(), 12) > 0) return obj;
            if (countNearbyActiveEnemies(obs, obj.pos(), critical ? 26 : 21) > 0
                    || incomingMinions(obs, obj.pos(), 22 * 22) >= (critical ? 1 : 2)) crystal = obj;
        }
        return threatenedTower != null ? threatenedTower : crystal;
    }

    static boolean coveredProbe(AiObservation obs, AiObservation.ObjectiveView tower, UUID spare) {
        if (!tower.isTower() || tower.hpRatio() < .60 || obs.scouting().brushes().isEmpty()
                || countNearbyActiveEnemies(obs, tower.pos(), 32) > 1
                || countNearbyActiveEnemies(obs, tower.pos(), AiTerritorySafety.effectiveDefenseRange(tower)) > 0)
            return false;
        // A lone distant poke OR a light wave. Never leave an escorted attacker.
        boolean poke = countNearbyActiveEnemies(obs, tower.pos(), 32) > 0;
        int approaching = 0;
        for (var unit : obs.objectives()) {
            if (unit.faction() == obs.self().faction() || !unit.isMinion() || unit.health() <= 0
                    || unit.pos().distanceToSqr(tower.pos()) > 26 * 26) continue;
            if (poke || "SIEGE".equals(unit.kind()) || ++approaching > 2) return false;
        }
        int ready = 0;
        for (var m : aliveTeam(obs, null)) {
            if (!m.id.equals(spare) && m.hpRatio >= .6 && !m.immobilized
                    && m.pos.distanceToSqr(tower.pos()) <= 18 * 18 && !AiWingRotation.onWing(obs, m.pos)) ready++;
        }
        return ready == 2;
    }

    static boolean waveAtTower(AiObservation obs, AiObservation.ObjectiveView tower) {
        return incomingMinions(obs, tower.pos(), 16 * 16) > 0;
    }

    private static int incomingMinions(AiObservation obs, Vec3 point, double radiusSq) {
        int count = 0;
        for (var obj : obs.objectives()) {
            if (obj.faction() != obs.self().faction() && obj.isMinion() && obj.health() > 0
                    && obj.pos().distanceToSqr(point) <= radiusSq) count++;
        }
        return count;
    }

    static boolean isOwnOuterPressured(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() == myFaction && obj.isTower() && obj.tier() == 1) {
                return countNearbyActiveEnemies(obs, obj.pos(), 18.0) > 0
                        || incomingMinions(obs, obj.pos(), 20 * 20) >= 2;
            }
        }
        return false;
    }

    static AiObservation.ObjectiveView nextEnemyStructure(AiObservation obs, Faction myFaction) {
        return obs.objectives().stream()
                .filter(o -> o.faction() != myFaction && (o.isTower() || o.isCrystal()))
                .min(Comparator.comparingInt(o -> o.isCrystal() ? 99 : o.tier()))
                .orElse(null);
    }

    static AiObservation.CampView findLiveRiftCrab(AiObservation obs) {
        for (var c : obs.camps()) {
            if (c.riftCrab() && c.alive()) return c;
        }
        return null;
    }

    private static int countNearbyHealthyAllies(List<TeamMember> team, Vec3 point, double radius) {
        int count = 0;
        for (var member : team) {
            if (member.hpRatio >= 0.40 && member.pos.distanceToSqr(point) <= radius * radius) count++;
        }
        return count;
    }

    private static boolean canConvertWave(AiObservation obs, List<TeamMember> team,
            AiObservation.ObjectiveView target, int aliveEnemies, boolean hard) {
        int attackers = countNearbyHealthyAllies(team, target.pos(), hard ? 32.0 : 25.0);
        if (attackers == 0) return false;
        int defenders = countNearbyActiveEnemies(obs, target.pos(), 24.0);
        // A lone laner chips an undefended tower but shouldn't call the entire team
        // away from mid unless it can quickly finish, or all defenders are accounted for.
        if (target.hpRatio() < (hard ? 0.33 : 0.20) && attackers >= defenders) return true;
        return attackers > defenders && (attackers >= 2 || aliveEnemies <= 1);
    }

    /**
     * True when there is an enemy minion wave actively contesting mid lane / approaching our structures
     * (ignores fresh enemy minions that just spawned near the enemy crystal 100b away!).
     */
    public static boolean hasUncollectedLaneWave(AiObservation obs, Faction myFaction) {
        if (obs == null) return false;
        Vec3 enemyCrystal = obs.arena().enemyCrystal();
        Vec3 selfPos = obs.self().pos();
        for (var obj : obs.objectives()) {
            if (!obj.isMinion() || obj.faction() == myFaction) continue;
            // Ignore freshly spawned minions still behind enemy alive towers or back near enemy base!
            if (AiTerritorySafety.isInForbiddenEnemyTerritory(obs, obj.pos())) {
                continue;
            }
            if (enemyCrystal != null
                    && obj.pos().distanceToSqr(enemyCrystal) <= 36.0 * 36.0
                    && selfPos.distanceToSqr(obj.pos()) > 32.0 * 32.0) {
                continue;
            }
            if (!AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, obj.pos(), 0.5)) return true;
        }
        return false;
    }

    static int countNearbyActiveEnemies(AiObservation obs, Vec3 center, double radius) {
        double r2 = radius * radius;
        int n = 0;
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(center) <= r2) n++;
        }
        for (var e : obs.enemyCues()) {
            if (!e.alive() || !e.visibleToTeam() || e.pos().distanceToSqr(center) > r2) continue;
            boolean counted = false;
            for (var known : obs.visibleEnemies()) {
                if (known.id().equals(e.id())) {
                    counted = true;
                    break;
                }
            }
            if (!counted) n++;
        }
        return n;
    }
}
