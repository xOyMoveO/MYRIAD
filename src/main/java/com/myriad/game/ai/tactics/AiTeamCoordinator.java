package com.myriad.game.ai.tactics;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Faction-level shared tactical commander synchronizing all 3 seats on a team:
 * <ul>
 *   <li>Unified {@link PlayCall} (base defense, win-fight crystal/tower siege, Rift Crab contest
 *       or steal across the real-map bridges, pincer shutdown collapse on an overextended/fed carry,
 *       early 0:20 camp-tempo split, and anti-trickle team regroup).</li>
 *   <li>Unified {@link #focusEnemyId} so all 3 teammates burst the SAME killable / CC'd /
 *       escape-down priority target instead of splitting damage.</li>
 *   <li>Real-map flank assignment ({@link #flankerId} + {@link #flankWaypoint}) so assassins/bruisers
 *       collapse from side corridors instead of walking single-file down a marksman's crosshair.</li>
 *   <li>Combat power advantage evaluation comparing level, attributes, HP/shield, and ult readiness.</li>
 * </ul>
 */
public final class AiTeamCoordinator {
    public enum PlayCall {
        DEFEND_BASE,
        WIN_SIEGE_CRYSTAL,
        WIN_SIEGE_TOWER,
        STEAL_CRAB,
        TEAM_CRAB,
        SHUTDOWN_COLLAPSE,
        REGROUP_STAGING,
        EARLY_TEMPO_SPLIT,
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

    private static final long REFRESH_INTERVAL_TICKS = 4L;
    private static final Map<CacheKey, TeamPlan> PLANS = new HashMap<>();

    private AiTeamCoordinator() {}

    public static void clearGlobal() {
        PLANS.clear();
    }

    /** Returns the cached or freshly computed unified team plan for this faction & difficulty tier. */
    public static TeamPlan planFor(AiObservation obs, MatchSeat seat, long now) {
        if (obs == null || seat == null) return TeamPlan.EMPTY;
        AiDifficulty diff = seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty();
        // EASY AIs act largely independently without synchronized omniscient collapses.
        if (diff == AiDifficulty.EASY) return TeamPlan.EMPTY;

        CacheKey key = new CacheKey(seat.faction(), diff);
        TeamPlan cached = PLANS.get(key);
        if (cached != null && now - cached.computedTick() < REFRESH_INTERVAL_TICKS && now >= cached.computedTick()) {
            return cached;
        }
        TeamPlan fresh = computePlan(obs, seat.faction(), diff, now);
        PLANS.put(key, fresh);
        return fresh;
    }

    /** Direct read for micro/combat layers without triggering a full recompute. */
    public static TeamPlan latestFor(Faction faction, AiDifficulty difficulty) {
        if (faction == null || difficulty == null || difficulty == AiDifficulty.EASY) return TeamPlan.EMPTY;
        return PLANS.getOrDefault(new CacheKey(faction, difficulty), TeamPlan.EMPTY);
    }

    private static TeamPlan computePlan(AiObservation obs, Faction myFaction, AiDifficulty diff, long now) {
        var self = obs.self();
        boolean hard = diff == AiDifficulty.HARD;

        // Collect all alive allied units (self + allies) for team centroid, roles & power math.
        List<TeamMember> aliveTeam = new ArrayList<>(3);
        if (self.alive()) {
            aliveTeam.add(new TeamMember(self.playerId(), self.characterId(), self.role(),
                    self.pos(), self.hpRatio(), self.effectiveHp(), self.level(), self.skillReady(3)));
        }
        for (var ally : obs.allies()) {
            if (ally.alive()) {
                // Approximate ally level using self level if not directly exposed; effective HP is exact.
                aliveTeam.add(new TeamMember(ally.id(), ally.characterId(), ally.role(),
                        ally.pos(), ally.hpRatio(), ally.effectiveHp(), Math.max(1, self.level()), false));
            }
        }
        if (aliveTeam.isEmpty()) return TeamPlan.EMPTY;

        Vec3 teamCentroid = Vec3.ZERO;
        double teamHpSum = 0.0;
        double teamLevelSum = 0.0;
        double ourCombatPower = 0.0;
        for (var m : aliveTeam) {
            teamCentroid = teamCentroid.add(m.pos);
            teamHpSum += m.hpRatio;
            teamLevelSum += m.level;
            ourCombatPower += (1.0 + (m.level - 1) * 0.22) * (0.45 + 0.55 * m.hpRatio) * (m.ultReady ? 1.12 : 1.0);
        }
        teamCentroid = teamCentroid.scale(1.0 / aliveTeam.size());
        double teamAvgHp = teamHpSum / aliveTeam.size();
        double teamAvgLevel = teamLevelSum / aliveTeam.size();
        boolean activeLaneWave = hasUncollectedLaneWave(obs, myFaction);

        // Collect enemy intel (privileged on HARD, visible on NORMAL).
        List<AiObservation.EnemyIntelView> enemies = obs.privilegedEnemyIntel();
        double enemyCombatPower = 0.0;
        int highestEnemyLevel = 1;
        for (var e : enemies) {
            if (!e.alive()) continue;
            enemyCombatPower += e.combatPowerScore();
            if (e.level() > highestEnemyLevel) highestEnemyLevel = e.level();
        }
        float powerRatio = enemyCombatPower <= 0.1
                ? 2.0f
                : (float) (ourCombatPower / Math.max(0.3, enemyCombatPower));
        boolean playSafeBehind = hard && (highestEnemyLevel >= self.level() + 3) && aliveTeam.size() <= 1;

        // Pick designated jungler/roamer (Assassin > Bruiser > Vanguard) for wing camp & flank duties.
        TeamMember jungler = pickBestRoamer(aliveTeam);
        UUID junglerId = jungler == null ? null : jungler.id;

        // Compute unified Team Focus Target & Flank setup!
        FocusPick focus = chooseTeamFocusTarget(obs, aliveTeam, teamCentroid, myFaction, hard);
        UUID flankerId = null;
        Vec3 flankWaypoint = null;
        if (focus.id != null && focus.pos != null && aliveTeam.size() >= 2) {
            TeamMember flanker = pickBestFlanker(aliveTeam, focus.pos);
            if (flanker != null && flanker.pos.distanceTo(focus.pos) >= 10.0) {
                AiArenaNavGrid grid = AiArenaNavGrid.active();
                if (grid != null) {
                    int sideSign = ((now / 160L) & 1L) == 0L ? 1 : -1;
                    Vec3 wp = grid.findFlankWaypoint(flanker.pos, focus.pos, sideSign, obs);
                    if (wp == null) wp = grid.findFlankWaypoint(flanker.pos, focus.pos, -sideSign, obs);
                    if (wp != null) {
                        flankerId = flanker.id;
                        flankWaypoint = wp;
                    }
                }
            }
        }

        boolean commitAllIn = focus.commitAllIn || (powerRatio >= 1.25f && teamAvgHp >= 0.55);

        // ---- PRIORITY 1: Own crystal or high-ground tower emergency defense ----
        AiObservation.ObjectiveView threatenedBase = findThreatenedBase(obs, myFaction);
        if (threatenedBase != null) {
            return new TeamPlan(now, PlayCall.DEFEND_BASE, threatenedBase.pos(),
                    focus.id, focus.reason, null, null, null, null, null, -1L, powerRatio, true, false);
        }

        // ---- PRIORITY 2: Won fight / man-advantage ruthless siege on Crystal / Tower ----
        AiObservation.ObjectiveView nextStruct = nextEnemyStructure(obs, myFaction);
        int aliveEnemies = obs.arena().aliveEnemyHeroCount();
        int minRespawn = obs.arena().minEnemyRespawnTicks();
        boolean waveAtStruct = nextStruct != null && hasAlliedMinionNear(obs, nextStruct.pos(), 18.0);
        boolean strongSiegeWindow = nextStruct != null
                && ((aliveEnemies == 0 && (minRespawn >= 160 || waveAtStruct || teamAvgHp >= 0.45))
                    || (aliveEnemies <= 1 && aliveTeam.size() >= 2 && (minRespawn >= 180 || waveAtStruct) && teamAvgHp >= 0.50)
                    || (obs.arena().hasRiftSiegeBuff() && aliveTeam.size() >= 2 && aliveEnemies <= aliveTeam.size() && teamAvgHp >= 0.55));
        if (strongSiegeWindow) {
            PlayCall siegeCall = nextStruct.isCrystal() ? PlayCall.WIN_SIEGE_CRYSTAL : PlayCall.WIN_SIEGE_TOWER;
            return new TeamPlan(now, siegeCall, nextStruct.pos(),
                    focus.id, focus.reason, flankerId, flankWaypoint, null, null, null, -1L, powerRatio, true, false);
        }

        // ---- PRIORITY 3: Rift Crab STEAL or Coordinated Team Contest (routed across real-map bridges!) ----
        AiObservation.CampView liveCrab = findLiveRiftCrab(obs);
        if (liveCrab != null) {
            boolean enemyHittingCrab = liveCrab.health() < liveCrab.maxHealth() * 0.96f;
            if (!enemyHittingCrab && hard) {
                for (var e : enemies) {
                    if (e.alive() && e.nearRiftCrab()) {
                        enemyHittingCrab = true;
                        break;
                    }
                }
            }
            if (enemyHittingCrab && aliveTeam.size() >= 2 && teamAvgHp >= 0.45) {
                return new TeamPlan(now, PlayCall.STEAL_CRAB, liveCrab.pos(),
                        focus.id, "crab_steal", flankerId, flankWaypoint, null, null, null, -1L, powerRatio, true, false);
            }
            boolean stalemate = obs.arena().matchElapsedTicks() >= AiMacroPlanner.STALEMATE_TICKS;
            boolean alreadyCommittedToCrab = false;
            for (var m : aliveTeam) {
                if (m.pos.distanceToSqr(liveCrab.pos()) <= 75.0 * 75.0) {
                    alreadyCommittedToCrab = true;
                    break;
                }
            }
            // Shove mid wave first & wait until Lv.3+ before starting Crab; once en route on bridge/island, COMMIT!
            boolean goodCrabTempo = aliveTeam.size() >= 2 && teamAvgHp >= 0.55
                    && (teamAvgLevel >= 3.0 || stalemate)
                    && (alreadyCommittedToCrab || !activeLaneWave || aliveEnemies <= 1 || stalemate)
                    && (aliveEnemies <= 1 || powerRatio >= 1.10f || stalemate || !isOwnOuterPressured(obs, myFaction));
            if (goodCrabTempo) {
                return new TeamPlan(now, PlayCall.TEAM_CRAB, liveCrab.pos(),
                        focus.id, "team_crab", flankerId, flankWaypoint, null, null, null, -1L, powerRatio, true, false);
            }
        }

        // ---- PARALLEL ROLE ASSIGNMENT: Designated Jungler Wing-Camp Schedule ----
        // Computed orthogonally to mid-lane skirmish calls so an opening jungler (0:00 pre-spawn rotation!)
        // or mid-game wing farmer is NEVER yanked back and forth across the map by a distant 2v2!
        long elapsed = obs.arena().matchElapsedTicks();
        boolean openingCampWindow = elapsed <= 75 * 20L;
        AiObservation.CampView assignedCamp = null;
        if (jungler != null && aliveTeam.size() >= 2 && jungler.hpRatio >= 0.52f) {
            boolean junglerFreeFromDuel = countNearbyActiveEnemies(obs, jungler.pos, openingCampWindow ? 15.0 : 22.0) == 0;
            if (junglerFreeFromDuel && (openingCampWindow && jungler.level < 3 || jungler.level >= 3)) {
                assignedCamp = findBestOwnSideCamp(obs, myFaction, jungler.pos, jungler.level, now, true);
            }
        }
        UUID activeJunglerId = assignedCamp != null ? junglerId : null;
        String activeCampId = assignedCamp != null ? assignedCamp.spawnPointId() : null;
        Vec3 activeCampPos = assignedCamp != null ? assignedCamp.pos() : null;
        long activeCampSpawnTick = assignedCamp != null ? assignedCamp.respawnAtTick() : -1L;

        // Build lane-only squad (excluding jungler currently assigned to a wing camp) so mid teammates
        // evaluate regroup spread & collapse numbers honestly instead of counting a jungler 70b away!
        List<TeamMember> laneSquad = aliveTeam;
        Vec3 laneCentroid = teamCentroid;
        if (activeJunglerId != null && aliveTeam.size() >= 3) {
            List<TeamMember> filtered = new ArrayList<>(aliveTeam.size() - 1);
            Vec3 c = Vec3.ZERO;
            for (var m : aliveTeam) {
                if (!m.id.equals(activeJunglerId)) {
                    filtered.add(m);
                    c = c.add(m.pos);
                }
            }
            if (!filtered.isEmpty()) {
                laneSquad = filtered;
                laneCentroid = c.scale(1.0 / filtered.size());
            }
        }

        // ---- PRIORITY 4: Shutdown Pincer Collapse on Overextended / Solo / Escape-Down Carry (HARD!) ----
        // Never abandon an active uncollected lane wave to chase across the jungle!
        if (hard && laneSquad.size() >= 2 && teamAvgHp >= 0.52 && !activeLaneWave) {
            AiObservation.EnemyIntelView collapseTarget = findCollapseTarget(obs, laneSquad, myFaction);
            if (collapseTarget != null) {
                return new TeamPlan(now, PlayCall.SHUTDOWN_COLLAPSE, collapseTarget.pos(),
                        collapseTarget.id(), "pincer_shutdown", flankerId, flankWaypoint,
                        activeJunglerId, activeCampId, activeCampPos, activeCampSpawnTick,
                        powerRatio, true, false);
            }
        }

        // ---- PRIORITY 5: Early-game Wing Camp Tempo Split (0:00 pre-spawn direct rotation -> 1:15 clear!) ----
        if (openingCampWindow && assignedCamp != null) {
            return new TeamPlan(now, PlayCall.EARLY_TEMPO_SPLIT, null,
                    focus.id, focus.reason, flankerId, flankWaypoint,
                    activeJunglerId, activeCampId, activeCampPos, activeCampSpawnTick,
                    powerRatio, commitAllIn, playSafeBehind);
        }

        // ---- PRIORITY 6: Anti-trickle Team Regroup when facing grouped enemies (evaluated on lane squad!) ----
        if (!activeLaneWave && laneSquad.size() >= 2 && countNearbyActiveEnemies(obs, laneCentroid, 45.0) >= 2) {
            double maxSpread = maxTeamSpread(laneSquad);
            if (maxSpread >= 18.0 && powerRatio < 1.15f) {
                Vec3 regroupAnchor = safeRegroupAnchor(obs, myFaction, laneSquad);
                if (regroupAnchor != null) {
                    return new TeamPlan(now, PlayCall.REGROUP_STAGING, regroupAnchor,
                            focus.id, focus.reason, null, null,
                            activeJunglerId, activeCampId, activeCampPos, activeCampSpawnTick,
                            powerRatio, false, playSafeBehind);
                }
            }
        }

        // ---- DEFAULT: Mid Control + Active Mid-Game Jungler Wing Camp Farming! ----
        return new TeamPlan(now, PlayCall.STANDARD_LANE, null,
                focus.id, focus.reason, flankerId, flankWaypoint,
                activeJunglerId, activeCampId, activeCampPos, activeCampSpawnTick,
                powerRatio, commitAllIn, playSafeBehind);
    }

    private record TeamMember(
            UUID id, String heroId, AiHeroPool.Role role, Vec3 pos,
            float hpRatio, float effectiveHp, int level, boolean ultReady) {}

    private record FocusPick(UUID id, Vec3 pos, String reason, boolean commitAllIn) {}

    private static FocusPick chooseTeamFocusTarget(
            AiObservation obs, List<TeamMember> team, Vec3 centroid, Faction myFaction, boolean hard) {
        UUID bestId = null;
        Vec3 bestPos = null;
        String bestReason = "";
        double bestScore = Double.NEGATIVE_INFINITY;
        boolean bestCommit = false;

        // Prefer privilegedEnemyIntel when present; fall back to visibleEnemies.
        if (!obs.privilegedEnemyIntel().isEmpty()) {
            for (var e : obs.privilegedEnemyIntel()) {
                if (!e.alive()) continue;
                // Never call team focus-fire on an enemy sitting in enemy fountain or deep behind alive enemy towers!
                if (AiTerritorySafety.isInEnemyFountainZone(obs, e.pos(), 1.0)) continue;
                if (AiTerritorySafety.isBehindFrontEnemyTower(obs, e.pos(), AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN)) {
                    continue;
                }
                double distFromTeam = e.pos().distanceTo(centroid);
                if (distFromTeam > (hard ? 42.0 : 34.0)) continue;
                double score = 12.0 - distFromTeam * 0.24;
                String reason = "engage";
                boolean commit = false;

                if (e.hpRatio() <= 0.28f || e.effectiveHp() <= 260f) {
                    score += 14.0;
                    reason = "execute";
                    commit = true;
                }
                if (e.crowdControlled()) {
                    score += 11.0;
                    reason = "cc_chain";
                    commit = true;
                }
                if (!e.escapeSkillReady() && e.role().isDamageCarry()) {
                    score += 8.5;
                    reason = "escape_down";
                    commit = true;
                }
                if (e.role() == AiHeroPool.Role.RANGED_DPS || e.role() == AiHeroPool.Role.MAGE) {
                    score += 5.5;
                }
                if (e.highThreatCarry()) {
                    score += 3.5 + Math.max(0, e.level() - obs.self().level()) * 1.4;
                }
                if (e.recalling() || e.drawingBow() || e.casting()) {
                    score += 4.0;
                }
                // Peel bonus if enemy is diving our backline carry/support!
                for (var m : team) {
                    if ((m.role == AiHeroPool.Role.RANGED_DPS || m.role == AiHeroPool.Role.MAGE || m.role == AiHeroPool.Role.SUPPORT)
                            && e.pos().distanceToSqr(m.pos) <= 49.0 && m.hpRatio < 0.75f) {
                        score += 7.5;
                        reason = "peel_carry";
                        break;
                    }
                }
                // Slight penalty if enemy is safely sitting deep under an unescorted enemy tower.
                if (isUnderUnescortedEnemyTower(obs, myFaction, e.pos()) && e.hpRatio() > 0.25f) {
                    score -= 9.0;
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestId = e.id();
                    bestPos = e.pos();
                    bestReason = reason;
                    bestCommit = commit;
                }
            }
        } else {
            for (var e : obs.visibleEnemies()) {
                if (AiTerritorySafety.isInEnemyFountainZone(obs, e.pos(), 1.0)) continue;
                if (AiTerritorySafety.isBehindFrontEnemyTower(obs, e.pos(), AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN)) {
                    continue;
                }
                double distFromTeam = e.pos().distanceTo(centroid);
                if (distFromTeam > 36.0) continue;
                double score = 10.0 - distFromTeam * 0.25;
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

    /**
     * Detects a juicy collapse target on HARD:
     * 1. Isolated enemy carry/hero far from enemy teammates & outside their tower!
     * 2. Overextended enemy pushing our side of the map!
     * 3. Enemy farming a wing camp or channeling recall nearby!
     */
    private static AiObservation.EnemyIntelView findCollapseTarget(
            AiObservation obs, List<TeamMember> team, Faction myFaction) {
        Vec3 ownBase = obs.arena().ownCrystal();
        Vec3 enemyBase = obs.arena().enemyCrystal();
        AiObservation.EnemyIntelView best = null;
        double bestScore = 3.0;

        for (var e : obs.privilegedEnemyIntel()) {
            if (!e.alive()) continue;
            if (AiTerritorySafety.isInEnemyFountainZone(obs, e.pos(), 1.5)) continue;
            if (AiTerritorySafety.isBehindFrontEnemyTower(obs, e.pos(), AiTerritorySafety.BEHIND_FRONT_TOWER_STRICT_MARGIN)) {
                continue;
            }
            if (isUnderUnescortedEnemyTower(obs, myFaction, e.pos())) continue;

            // Count how many enemy teammates are near this target (isolated if 0!).
            int enemyBackups = 0;
            for (var other : obs.privilegedEnemyIntel()) {
                if (other.alive() && !other.id().equals(e.id())
                        && other.pos().distanceToSqr(e.pos()) <= 400.0) {
                    enemyBackups++;
                }
            }
            // Count how many of OUR healthy teammates are within collapse reach (<= 34b — don't pull laners 48b off waves!).
            int ourCollapsers = 0;
            for (var m : team) {
                if (m.hpRatio >= 0.48f && m.pos.distanceToSqr(e.pos()) <= 1156.0) ourCollapsers++;
            }
            if (ourCollapsers <= enemyBackups) continue; // Only collapse when we outnumber!

            boolean inOurHalf = e.pos().distanceToSqr(ownBase) < e.pos().distanceToSqr(enemyBase);
            // If an active enemy minion wave is pushing uncontested in lane, only collapse for an in-our-half or low-HP target!
            if (!inOurHalf && e.hpRatio() > 0.55f && !e.nearRiftCrab() && !e.recalling()) continue;
            double score = (ourCollapsers - enemyBackups) * 3.5;
            if (inOurHalf) score += 3.5;
            if (e.highThreatCarry()) score += 3.0;
            if (!e.escapeSkillReady()) score += 3.5;
            if (e.nearNeutralCamp() || e.recalling()) score += 3.0;
            if (e.hpRatio() < 0.65f) score += 2.5;

            if (score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    private static TeamMember pickBestRoamer(List<TeamMember> team) {
        TeamMember best = null;
        int bestRank = Integer.MAX_VALUE;
        for (var m : team) {
            int rank = switch (m.role) {
                case ASSASSIN -> 0;
                case BRUISER -> 1;
                case VANGUARD -> 2;
                case MAGE -> 3;
                case RANGED_DPS -> 4;
                case SUPPORT -> 5;
            };
            // Deterministic UUID tie-breaker ensures all 3 seats agree on the exact same designated jungler!
            if (rank < bestRank || (rank == bestRank && best != null && m.id.compareTo(best.id) < 0)) {
                bestRank = rank;
                best = m;
            }
        }
        return best;
    }

    private static TeamMember pickBestFlanker(List<TeamMember> team, Vec3 targetPos) {
        TeamMember best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (var m : team) {
            if (m.role == AiHeroPool.Role.SUPPORT || m.role == AiHeroPool.Role.RANGED_DPS) continue;
            if (m.hpRatio < 0.50f) continue;
            double roleBonus = switch (m.role) {
                case ASSASSIN -> 6.0;
                case BRUISER -> 4.5;
                case VANGUARD -> 2.5;
                default -> 0.0;
            };
            double score = roleBonus - m.pos.distanceTo(targetPos) * 0.10;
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
        if (obs == null || fromPos == null) return null;
        Vec3 ownBase = obs.arena().ownFountain();
        Vec3 enemyBase = obs.arena().enemyFountain();
        AiArenaNavGrid grid = AiArenaNavGrid.active();
        AiObservation.CampView best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (var c : obs.camps()) {
            if (c.riftCrab()) continue;
            boolean heavy = isHeavyCamp(c.typeId());
            if (heavy && level < 4) continue;
            // NEVER invade camps deep behind the enemy's surviving front tower or near enemy fountain!
            if (AiTerritorySafety.isInEnemyFountainZone(obs, c.pos(), 4.0)
                    || AiTerritorySafety.isBehindFrontEnemyTower(obs, c.pos(), 4.0)) {
                continue;
            }
            boolean ownHalf = c.pos().distanceToSqr(ownBase) <= c.pos().distanceToSqr(enemyBase) * 1.15;
            if (!ownHalf) {
                // Only counter-jungle enemy-side camps when Lv.6+ AND safe (enemy dead or far from the camp)!
                if (level < 6) continue;
                if (obs.arena().aliveEnemyHeroCount() >= 3
                        && countNearbyActiveEnemies(obs, c.pos(), 42.0) > 0) {
                    continue;
                }
            }

            double straightDist = c.pos().distanceTo(fromPos);
            if (straightDist > 145.0) continue;
            double walkDist = grid != null ? grid.estimateWalkDistance(fromPos, c.pos(), obs) : straightDist;
            if (walkDist > 165.0) continue;

            long waitTicks = 0L;
            if (!c.alive()) {
                if (!allowPreSpawn || c.respawnAtTick() <= 0L) continue;
                long remTicks = c.respawnAtTick() - now;
                long walkTicks = (long) Math.ceil((walkDist / 5.4) * 20.0);
                // Depart only if the camp will be ready before arrival or within <= 8s after arrival!
                if (remTicks < -20L || remTicks > walkTicks + 160L) continue;
                waitTicks = Math.max(0L, remTicks - walkTicks);
            }

            // Bonus for paired camps (e.g. two small monsters ~7-10b apart) so the jungler sweeps both in one trip!
            boolean hasNearbyPartner = false;
            for (var other : obs.camps()) {
                if (other == c || other.riftCrab() || isHeavyCamp(other.typeId()) && level < 4) continue;
                if (other.pos().distanceToSqr(c.pos()) <= 256.0
                        && (other.alive() || (allowPreSpawn && other.respawnAtTick() > 0L
                                && other.respawnAtTick() - now <= 24 * 20L))) {
                    hasNearbyPartner = true;
                    break;
                }
            }

            double value = heavy ? 17.0 : 12.0;
            if (hasNearbyPartner) value += 5.0;
            double score = value - walkDist * 0.16 - (waitTicks / 20.0) * 0.85
                    + (c.alive() ? 3.5 : 0.0) + (ownHalf ? 6.0 : -5.0);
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

    private static AiObservation.ObjectiveView findThreatenedBase(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() != myFaction) continue;
            boolean highPriority = obj.isCrystal() || (obj.isTower() && obj.tier() >= 2);
            if (!highPriority) continue;
            boolean criticalCrystal = obj.isCrystal() && obj.hpRatio() < 0.60f;
            double heroR2 = obj.isCrystal()
                    ? (criticalCrystal ? 48.0 * 48.0 : (obj.hpRatio() < 0.85f ? 34.0 * 34.0 : 28.0 * 28.0))
                    : (obj.hpRatio() < 0.85f ? 22.0 * 22.0 : 18.0 * 18.0);
            for (var e : obs.visibleEnemies()) {
                if (e.pos().distanceToSqr(obj.pos()) <= heroR2) {
                    return obj;
                }
            }
            for (var e : obs.privilegedEnemyIntel()) {
                if (e.alive() && e.pos().distanceToSqr(obj.pos()) <= heroR2) return obj;
            }
            int enemyMinionsNear = 0;
            double minionR2 = obj.isCrystal() ? 22.0 * 22.0 : 15.0 * 15.0;
            for (var m : obs.objectives()) {
                if (m.isMinion() && m.faction() != myFaction && m.pos().distanceToSqr(obj.pos()) <= minionR2) {
                    enemyMinionsNear++;
                }
            }
            if (enemyMinionsNear >= (criticalCrystal ? 1 : 2)) return obj;
        }
        return null;
    }

    private static boolean isOwnOuterPressured(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() == myFaction && obj.isTower() && obj.tier() == 1) {
                for (var e : obs.visibleEnemies()) {
                    if (e.pos().distanceToSqr(obj.pos()) <= 225.0) return true;
                }
            }
        }
        return false;
    }

    private static AiObservation.ObjectiveView nextEnemyStructure(AiObservation obs, Faction myFaction) {
        return obs.objectives().stream()
                .filter(o -> o.faction() != myFaction && (o.isTower() || o.isCrystal()))
                .min(Comparator.comparingInt(o -> o.isCrystal() ? 99 : o.tier()))
                .orElse(null);
    }

    private static AiObservation.CampView findLiveRiftCrab(AiObservation obs) {
        for (var c : obs.camps()) {
            if (c.riftCrab() && c.alive()) return c;
        }
        return null;
    }

    private static boolean hasAlliedMinionNear(AiObservation obs, Vec3 point, double radius) {
        double r2 = radius * radius;
        for (var obj : obs.objectives()) {
            if (obj.isMinion() && obj.faction() == obs.self().faction() && obj.pos().distanceToSqr(point) <= r2) {
                return true;
            }
        }
        return false;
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

    private static boolean isUnderUnescortedEnemyTower(AiObservation obs, Faction myFaction, Vec3 point) {
        return AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, point, 0.5);
    }

    private static int countNearbyActiveEnemies(AiObservation obs, Vec3 center, double radius) {
        double r2 = radius * radius;
        if (!obs.privilegedEnemyIntel().isEmpty()) {
            int n = 0;
            for (var e : obs.privilegedEnemyIntel()) {
                if (e.alive() && e.pos().distanceToSqr(center) <= r2) n++;
            }
            return n;
        }
        int n = 0;
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(center) <= r2) n++;
        }
        return n;
    }

    private static double maxTeamSpread(List<TeamMember> team) {
        double max = 0.0;
        for (int i = 0; i < team.size(); i++) {
            for (int j = i + 1; j < team.size(); j++) {
                double d = team.get(i).pos.distanceTo(team.get(j).pos);
                if (d > max) max = d;
            }
        }
        return max;
    }

    private static Vec3 safeRegroupAnchor(AiObservation obs, Faction myFaction, List<TeamMember> team) {
        // Regroup slightly ahead of own frontmost living tower (or midpoint of trailing teammates).
        AiObservation.ObjectiveView ownFront = obs.objectives().stream()
                .filter(o -> o.faction() == myFaction && (o.isTower() || o.isCrystal()))
                .min(Comparator.comparingInt(o -> o.isCrystal() ? 99 : o.tier()))
                .orElse(null);
        if (ownFront == null) return null;
        Vec3 towardMid = obs.arena().enemyCrystal().subtract(ownFront.pos()).multiply(1, 0, 1);
        if (towardMid.lengthSqr() < 1.0E-4) return ownFront.pos();
        return ownFront.pos().add(towardMid.normalize().scale(10.0));
    }
}
