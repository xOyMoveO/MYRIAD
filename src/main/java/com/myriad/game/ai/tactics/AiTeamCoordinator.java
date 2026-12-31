package com.myriad.game.ai.tactics;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.macro.JointPlanner;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.arena.MonsterType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Shared released observations and tactical proposals. AiAllocation owns the only team election. */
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

    private static JointPlanner.Value value = JointPlanner.RULES;

    /** Choose the evaluator before the first team revision, never midway through an allocation. */
    public static void useValue(JointPlanner.Value evaluator) {
        if (!GROUPS.isEmpty()) throw new IllegalStateException("active team plans");
        value = java.util.Objects.requireNonNull(evaluator);
    }

    private static final Map<Faction, AiTeamOrders> GROUPS = new HashMap<>();

    private AiTeamCoordinator() {}

    public static void clearGlobal() {
        GROUPS.clear();
        AiIntent.clear();
        MacroSamples.clear();
        value = JointPlanner.RULES;
    }

    private static AiTeamOrders group(MatchSeat seat) {
        var key = seat.faction();
        var group = GROUPS.get(key);
        if (group == null || !group.match.equals(seat.matchId())) {
            group = new AiTeamOrders(seat.matchId(), value);
            GROUPS.put(key, group);
        }
        return group;
    }

    static void observe(AiObservation delayed, MatchSeat seat, long now, AiAllocation.Availability state) {
        if (seat != null && seat.isAi()) {
            group(seat).publish(delayed, seat, now, state);
        }
    }

    static void leave(MatchSeat seat) {
        AiIntent.withdraw(seat.playerId());
        if (!seat.isAi()) return;
        var group = GROUPS.get(seat.faction());
        if (group != null && group.match.equals(seat.matchId())) group.leave(seat);
    }

    static boolean pendingCover(MatchSeat seat, AiObservation local, long now) {
        return seat != null && seat.difficulty() == AiDifficulty.HARD && group(seat).pendingCover(seat, local, now);
    }

    static AiTeamOrders.Revision decision(AiObservation obs, MatchSeat seat, long now) {
        if (obs == null || seat == null || !seat.isAi()) {
            return AiTeamOrders.Revision.NONE;
        }
        return group(seat).offer(seat, obs, now);
    }

    /** Compute directly for a standalone advisor, or read a revision eligible for this seat. */
    public static TeamPlan planFor(AiObservation obs, MatchSeat seat, long now) {
        return decision(obs, seat, now).plan();
    }

    /** Diagnostics only. Execution reads the revision previously accepted by this seat. */
    public static TeamPlan latestFor(Faction faction) {
        var group = GROUPS.get(faction);
        return group == null ? TeamPlan.EMPTY : group.latest().plan();
    }

    public static String raidReason(Faction faction) {
        var group = GROUPS.get(faction);
        return group == null ? "idle" : group.raidReason();
    }

    static boolean openingCampWindow(AiObservation obs) {
        return obs.arena().matchElapsedTicks() <= 75 * 20L;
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
    static UUID laneAnchor(AiObservation obs, List<TeamMember> eligible, Vec3 point) {
        int[] arrival = new int[eligible.size()];
        int first = Integer.MAX_VALUE;
        for (int i = 0; i < eligible.size(); i++) {
            TeamMember member = eligible.get(i);
            int eta = Integer.MAX_VALUE;
            if (member.hpRatio >= .45f) {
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
            int rank = AiMacroPlanner.laneRank(member.role);
            if (rank < best || rank == best && member.id.compareTo(selected) < 0) {
                selected = member.id;
                best = rank;
            }
        }
        return selected;
    }

    static TeamPlan front(AiObservation obs, Faction myFaction, AiDifficulty diff, long now, TeamPlan prior,
                          List<TeamMember> aliveTeam, List<TeamMember> roamers) {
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
            PlayCall siegeCall = nextStruct.isCrystal() ? PlayCall.WIN_SIEGE_CRYSTAL : PlayCall.WIN_SIEGE_TOWER;
            return new TeamPlan(now, siegeCall, nextStruct.pos(),
                    focus.id, focus.reason, null, null, null, null, null, -1L, powerRatio, commitAllIn, false);
        }

        // Only collapse when there is no uncollected wave and the opponent is exposed.
        if (hard && !covering && aliveTeam.size() >= 2 && teamAvgHp >= 0.52 && !activeLaneWave && !outerPressure) {
            AiObservation.EnemyCue collapseTarget = findCollapseTarget(obs, aliveTeam);
            if (collapseTarget != null && (collapseTarget.id().equals(focus.id) || atFight < 2
                    || AiArrival.trading(obs, collapseTarget.pos()) >= 2)) {
                boolean sameTarget = collapseTarget.id().equals(focus.id);
                return new TeamPlan(now, PlayCall.SHUTDOWN_COLLAPSE, collapseTarget.pos(),
                        collapseTarget.id(), "pincer_shutdown", sameTarget ? flankerId : null, sameTarget ? flankWaypoint : null,
                        null, null, null, -1,
                        powerRatio, true, false);
            }
        }

        // A distant third member should neither authorize a fight nor pull two ready allies home.
        if (!activeLaneWave && aliveTeam.size() >= 2) {
            Vec3 regroup = AiArrival.regroup(obs);
            if (regroup != null) {
                return new TeamPlan(now, PlayCall.REGROUP_STAGING, regroup,
                        focus.id, "wait_for_backup", null, null, null, null, null, -1, powerRatio, false, playSafeBehind);
            }
        }

        return new TeamPlan(now, PlayCall.STANDARD_LANE, null,
                focus.id, focus.reason, flankerId, flankWaypoint,
                null, null, null, -1,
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

    /** Legacy maps without surveyed brush have no dependable detour estimate or lookout.
     * Bound an unobserved scouting trip by the full walking distance to lane, not just XP radius. */
    public static boolean canScoutCamp(AiObservation obs, AiObservation.CampView site, Vec3 from, int level) {
        var kind = MonsterType.byId(site.typeId());
        if (kind == null || site.riftCrab() || isHeavyCamp(site.typeId()) && level < 4
                || AiInvasion.enemySide(obs, site.marker())
                || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, site.marker())) return false;
        double walk = AiRouteEstimate.distance(obs, from, site.marker(), 3);
        double back = AiRouteEstimate.returnToLane(obs, site.marker());
        double cost = (walk + back) / .27 + AiWingRotation.clearTicks(obs, site, kind, level);
        double relativeXp = Math.min(1, AiLaneEconomy.campXp(obs, kind)
                / (double) Math.max(1, AiLaneEconomy.wave(obs).sharedXp()));
        return cost <= obs.arena().tempo().waveIntervalTicks() * (.55 + .25 * relativeXp);
    }

    public static boolean isHeavyCamp(String typeId) {
        return typeId != null && (typeId.contains("jade_beast") || typeId.contains("heavy_walker")
                || MonsterType.CLOUDFORGE_SPRING.getId().equals(typeId)
                || MonsterType.CLOUDFORGE_FORGE.getId().equals(typeId)
                || MonsterType.CLOUDFORGE_YOUNG_CRAB.getId().equals(typeId));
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
