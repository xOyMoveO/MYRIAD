package com.myriad.game.ai.tactics;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.engine.AiTerritorySafety;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Cherry Front 3v3 macro planner integrated with {@link AiTeamCoordinator} and real-map topology:
 * - Coordinated base defense, win-fight crystal/tower siege, Rift Crab contests & steals,
 *   pincer shutdown collapses, early 0:20 wing-camp XP splits (adapting to cherry_v3 320% camp XP!),
 *   and anti-trickle regrouping.
 * - Eliminates the passive "fountain cowardice" loop (tight recovery thresholds, fast exit once
 *   battle-ready, no mid-fight recall spam) while preserving clean fountain healing when critically low.
 * - Preserves support/tank minion last-hit yielding ("让刀") and never recalls purely for shopping.
 */
public final class AiMacroPlanner implements AiTacticalBrain.MacroAdvisor {
    public enum Directive {
        DEFEND_BASE,
        PUSH_CRYSTAL,
        PUSH_TOWER,
        CONTEST_CRAB,
        CLEAR_WING_CAMP,
        HOLD_MID_LANE,
        SCREEN_ALLY,
        RECALL_SAFETY,
        FOLLOW_SIGNAL
    }

    public record Plan(Directive directive, Vec3 goal, String reason) {}

    /** 10 minutes stalemate threshold (12,000 ticks at 20 TPS). */
    public static final long STALEMATE_TICKS = 10L * 60L * 20L;
    /** Minimum enemy respawn ticks (~10s) to commit to post-fight tower/crystal push. */
    public static final int PUSH_MIN_ENEMY_RESPAWN_TICKS = 10 * 20;
    /** Short enemy respawn window (<= 7s) where low-HP team (<35%) disengages instead of overstaying. */
    public static final int RETREAT_MAX_ENEMY_RESPAWN_TICKS = 7 * 20;

    /** Only commit to finishing the walk to fountain if already right beside base (<= 18b) AND hurt! */
    public static final double NEAR_FOUNTAIN_COMMIT_RADIUS = 18.0;
    /** Safe distance inside LaneSystem.FOUNTAIN_RADIUS (6.0b) where rapid 10%/s fountain healing ticks. */
    public static final double FOUNTAIN_HEAL_PAD_RADIUS = 4.5;
    /** Exit fountain promptly once battle-ready (prevents sitting idle in base for 40% of the match!). */
    public static final float RECOVERY_EXIT_HP = 0.85f;
    public static final float RECOVERY_EXIT_MANA = 0.65f;

    /** Max ticks to hold a single wing-camp clear commitment before timing out safely. */
    private static final long MAX_CAMP_COMMIT_TICKS = 45L * 20L;
    /** Max straight-line distance from an active wing-camp jungler to interrupt for an urgent fight. */
    private static final double CAMP_INTERRUPT_SUPPORT_RANGE = 30.0;

    private final AiTeamSignalCoordinator signals;
    private Plan lastPlan = new Plan(Directive.HOLD_MID_LANE, Vec3.ZERO, "init");
    private boolean recoveringToFountain;

    // Explicit macro task commitment (hysteresis) preventing half-way camp <-> mid oscillation!
    private Directive committedDirective;
    private String committedCampId;
    private Vec3 committedGoal;
    private long committedSinceTick = -1L;
    private long committedExpectedSpawnTick = -1L;

    // Dynamic support anchor hysteresis so Support follows whoever actively drives fights/tempo
    // (frontline carry, bruiser, mage, or injured ally) instead of permanently gluing to one laner!
    private UUID preferredSupportAllyId;
    private long supportAnchorLockUntilTick = -1L;

    public AiMacroPlanner(AiTeamSignalCoordinator signals) {
        this.signals = signals;
    }

    public Plan lastPlan() {
        return lastPlan;
    }

    @Override
    public boolean isRecoveringToFountain() {
        return recoveringToFountain;
    }

    @Override
    public boolean isDedicatedPveTask() {
        return lastPlan.directive() == Directive.CLEAR_WING_CAMP;
    }

    @Override
    public boolean isDefendingBase() {
        return lastPlan.directive() == Directive.DEFEND_BASE;
    }

    @Override
    public void reset() {
        recoveringToFountain = false;
        clearCommitment();
        preferredSupportAllyId = null;
        supportAnchorLockUntilTick = -1L;
    }

    public void resetRecovery() {
        recoveringToFountain = false;
    }

    private void clearCommitment() {
        committedDirective = null;
        committedCampId = null;
        committedGoal = null;
        committedSinceTick = -1L;
        committedExpectedSpawnTick = -1L;
    }

    private Plan commitCamp(String campId, Vec3 campPos, long expectedSpawnTick, long now, String reason) {
        committedDirective = Directive.CLEAR_WING_CAMP;
        committedCampId = campId;
        committedGoal = campPos;
        committedSinceTick = now;
        committedExpectedSpawnTick = expectedSpawnTick;
        return new Plan(Directive.CLEAR_WING_CAMP, campPos, reason);
    }

    @Override
    public Vec3 planGoal(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime) {
        Plan plan = evaluate(obs, memory, seat, gameTime);
        lastPlan = plan;
        return plan.goal();
    }

    public Plan evaluate(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime) {
        var self = obs.self();
        Faction myFaction = self.faction();
        updateRecoveryLatch(obs, myFaction);

        // 0. Latched base-recovery commitment: finish walking onto the fountain heal pad & recover.
        if (recoveringToFountain) {
            clearCommitment();
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), "fountain_recovery_latch");
        }

        // 1. Highest priority: Own crystal or high-ground tower under emergency attack -> DROP EVERYTHING & DEFEND!
        AiObservation.ObjectiveView threatenedBase = findThreatenedHighPriorityBase(obs, myFaction);
        if (threatenedBase != null) {
            clearCommitment();
            return new Plan(Directive.DEFEND_BASE, threatenedBase.pos(), "base_emergency");
        }

        // 2. Active team signal integration (respects difficulty autonomy & universal suicidal dive rejection).
        // If already committed deep in a wing-camp clear >30b away, don't thrash halfway back for distant noise!
        if (signals != null) {
            var sigResponse = signals.evaluateIncomingSignals(obs, seat, gameTime);
            if (sigResponse.follow() && sigResponse.targetPos() != null) {
                boolean reachableDuringCamp = committedDirective != Directive.CLEAR_WING_CAMP
                        || self.pos().distanceToSqr(sigResponse.targetPos()) <= CAMP_INTERRUPT_SUPPORT_RANGE * CAMP_INTERRUPT_SUPPORT_RANGE;
                if (reachableDuringCamp) {
                    clearCommitment();
                    return new Plan(Directive.FOLLOW_SIGNAL, sigResponse.targetPos(), "ally_signal");
                }
            }
        }

        // 3. Won teamfight / respawn-window evaluation!
        int aliveEnemies = obs.arena().aliveEnemyHeroCount();
        int minEnemyRespawn = obs.arena().minEnemyRespawnTicks();
        float teamAvgHp = averageAliveTeamHp(obs);

        // Enemy respawning soon (<= 7s) while team is battered (<35% HP) -> pull back cleanly!
        if (aliveEnemies == 0 && minEnemyRespawn > 0
                && minEnemyRespawn <= RETREAT_MAX_ENEMY_RESPAWN_TICKS
                && teamAvgHp < 0.35f) {
            clearCommitment();
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), "enemy_respawning_low_hp");
        }

        // Consult Faction-level Shared Team Commander (for NORMAL/HARD coordinated macro!).
        AiTeamCoordinator.TeamPlan teamPlan = AiTeamCoordinator.planFor(obs, seat, gameTime);

        // Won fight or team siege call -> push towers in tier order or melt crystal directly!
        AiObservation.ObjectiveView nextEnemyStruct = nextPushStructure(obs, myFaction);
        boolean alliesHaveWaveNearStruct = nextEnemyStruct != null && hasAlliedMinionNear(obs, nextEnemyStruct.pos(), 16.0);
        if (nextEnemyStruct != null
                && ((aliveEnemies <= 1 && minEnemyRespawn >= PUSH_MIN_ENEMY_RESPAWN_TICKS)
                    || (alliesHaveWaveNearStruct && aliveEnemies == 0)
                    || teamPlan.call() == AiTeamCoordinator.PlayCall.WIN_SIEGE_CRYSTAL
                    || teamPlan.call() == AiTeamCoordinator.PlayCall.WIN_SIEGE_TOWER)) {
            clearCommitment();
            Directive dir = nextEnemyStruct.isCrystal() ? Directive.PUSH_CRYSTAL : Directive.PUSH_TOWER;
            Vec3 siegeSpot = computeSiegeStandPoint(obs, nextEnemyStruct, seat);
            return new Plan(dir, siegeSpot, "win_fight_push");
        }

        // 4. Rift Crab Steal / Team Contest (routed cleanly across real-map bridges via O(1) Flow Field!).
        AiObservation.CampView liveCrab = findLiveRiftCrab(obs);
        boolean stalemate = obs.arena().matchElapsedTicks() >= STALEMATE_TICKS;
        boolean uncollectedWave = AiTeamCoordinator.hasUncollectedLaneWave(obs, myFaction);
        if (liveCrab != null) {
            boolean stealCall = teamPlan.call() == AiTeamCoordinator.PlayCall.STEAL_CRAB;
            boolean teamCrabCall = stealCall || teamPlan.call() == AiTeamCoordinator.PlayCall.TEAM_CRAB;
            boolean committedOnWay = lastPlan.directive() == Directive.CONTEST_CRAB
                    && self.hpRatio() >= 0.42f
                    && self.pos().distanceToSqr(liveCrab.pos()) <= 95.0 * 95.0;
            boolean shouldLeaveLaneDefender = isDesignatedLaneAnchor(obs, seat)
                    && (isOwnOuterTowerPressured(obs, myFaction) || (uncollectedWave && !committedOnWay))
                    && !stealCall;
            boolean readyForCrab = stealCall || stalemate || committedOnWay || (self.level() >= 3 && !uncollectedWave);
            if ((teamCrabCall || (!shouldLeaveLaneDefender && readyForCrab && self.hpRatio() >= 0.45f))
                    && !shouldLeaveLaneDefender) {
                clearCommitment();
                Vec3 crabSpot = computeCrabContestSpot(obs, liveCrab, seat);
                return new Plan(Directive.CONTEST_CRAB, crabSpot,
                        stealCall ? "steal_crab" : "contest_crab");
            }
        }

        // 5. Critical HP safety (0.28 frontline / 0.32 ranged when out of pills -> eliminates 30%-HP tower-freeze!).
        float criticalMacroHp = self.role().isFrontline() ? 0.28f : 0.32f;
        if (self.hpRatio() < criticalMacroHp && !self.inOwnFountain() && !self.hasHealingPill()) {
            clearCommitment();
            recoveringToFountain = true;
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), "critical_hp_retreat");
        }

        // 5b. Active Wing-Camp Commitment State Machine:
        // Once the jungler has committed to clearing a camp (including 0:00 pre-spawn opening rotation),
        // FINISH the camp (and seamlessly chain its adjacent paired small monster!) instead of turning
        // back halfway when a distant mid-lane skirmish starts!
        Plan continuedCamp = continueCampCommitment(obs, teamPlan, gameTime);
        if (continuedCamp != null) {
            return continuedCamp;
        }

        // 6. Coordinated Shutdown Pincer Collapse (HARD): only when no mid wave is being abandoned!
        if (!uncollectedWave && teamPlan.call() == AiTeamCoordinator.PlayCall.SHUTDOWN_COLLAPSE
                && teamPlan.primaryObjective() != null) {
            // If we are the designated opening jungler and the collapse is far away (>30b), finish opening camp first!
            boolean openingJungler = self.playerId().equals(teamPlan.junglerId())
                    && teamPlan.junglerCampPos() != null
                    && obs.arena().matchElapsedTicks() <= 75 * 20L
                    && self.level() < 3
                    && self.pos().distanceToSqr(teamPlan.primaryObjective()) > CAMP_INTERRUPT_SUPPORT_RANGE * CAMP_INTERRUPT_SUPPORT_RANGE;
            if (!openingJungler) {
                if (self.playerId().equals(teamPlan.flankerId()) && teamPlan.flankWaypoint() != null
                        && self.pos().distanceToSqr(teamPlan.primaryObjective()) > 144.0) {
                    return new Plan(Directive.SCREEN_ALLY, teamPlan.flankWaypoint(), "pincer_flank");
                }
                return new Plan(Directive.HOLD_MID_LANE, teamPlan.primaryObjective(), "pincer_collapse");
            }
        }

        // 7. Opening Pre-Spawn & Mid-Game Wing Camp Farming (roamer commits cleanly to own-side camps!).
        boolean openingTempo = obs.arena().matchElapsedTicks() <= 75 * 20L && self.level() < 3;
        boolean noCloseFight = hasNoCloseEnemy(obs, self.pos(), openingTempo ? 15.0 : 24.0);
        boolean allyHoldingMid = hasAliveAllyInLane(obs);
        if (self.playerId().equals(teamPlan.junglerId()) && teamPlan.junglerCampPos() != null
                && self.hpRatio() >= 0.52f && noCloseFight
                && (openingTempo || !uncollectedWave || allyHoldingMid
                        || self.pos().distanceToSqr(teamPlan.junglerCampPos()) <= 400.0)) {
            return commitCamp(teamPlan.junglerCampId(), teamPlan.junglerCampPos(),
                    teamPlan.junglerCampSpawnTick(), gameTime,
                    openingTempo ? "opening_wing_camp_rotation" : "team_tempo_wing_farm");
        }
        if (!isDesignatedLaneAnchor(obs, seat)
                && self.level() >= 3
                && self.hpRatio() >= 0.60f
                && noCloseFight
                && !anyAllyInjuredInLane(obs)
                && (!uncollectedWave || allyHoldingMid)) {
            AiObservation.CampView wingCamp = AiTeamCoordinator.findBestOwnSideCamp(
                    obs, myFaction, self.pos(), self.level(), gameTime, true);
            if (wingCamp != null && (!AiTeamCoordinator.isHeavyCamp(wingCamp.typeId()) || self.level() >= 4)) {
                return commitCamp(wingCamp.spawnPointId(), wingCamp.pos(),
                        wingCamp.respawnAtTick(), gameTime, "elastic_wing_farm");
            }
        }

        // 8. Anti-trickle Regroup / Goal Staging: sync up with approaching allies instead of inting 1v2/1v3!
        if (teamPlan.call() == AiTeamCoordinator.PlayCall.REGROUP_STAGING && teamPlan.primaryObjective() != null) {
            return new Plan(Directive.SCREEN_ALLY, teamPlan.primaryObjective(), "team_regroup");
        }
        if (!uncollectedWave) {
            Vec3 stagingPoint = computeGoalStagingPoint(obs, myFaction);
            if (stagingPoint != null) {
                return new Plan(Directive.SCREEN_ALLY, stagingPoint, "goal_staging_regroup");
            }
        }

        // 9. When far behind in level against a fed solo enemy carry and alone -> play safely near own front tower
        // soaking lane XP/wave instead of running into mid to feed 1v1!
        if (teamPlan.shouldPlaySafeBehind()) {
            Vec3 safeTowerPos = ownFrontTowerDefensePoint(obs, myFaction);
            if (safeTowerPos != null) {
                return new Plan(Directive.HOLD_MID_LANE, safeTowerPos, "safe_under_tower_xp");
            }
        }

        // 10. Flank positioning when mid wave is clear and fight is brewing (never abandon wave to wander jungle!).
        if (!uncollectedWave && seat != null && seat.difficulty() == AiDifficulty.HARD
                && self.playerId().equals(teamPlan.flankerId())
                && teamPlan.flankWaypoint() != null
                && self.level() >= 4
                && self.hpRatio() >= 0.65f
                && self.pos().distanceToSqr(teamPlan.flankWaypoint()) > 36.0) {
            return new Plan(Directive.HOLD_MID_LANE, teamPlan.flankWaypoint(), "side_flank_approach");
        }

        // 10b. Dynamic Support Roam/Triangulation:
        // Instead of gluing permanently to mid mage on the exact same pixel, Support dynamically
        // shadows whichever active ally needs peel/healing or is driving mid/river/frontline tempo
        // (while still holding mid when a lane wave would otherwise crash uncontested!).
        if (self.role() == AiHeroPool.Role.SUPPORT && !obs.allies().isEmpty()) {
            boolean midNeedsEmergencyCover = isOwnOuterTowerPressured(obs, myFaction)
                    || (uncollectedWave && !hasOtherAllyNearWave(obs));
            if (!midNeedsEmergencyCover) {
                AiObservation.AllyHeroView anchor = selectDynamicSupportAnchor(obs, gameTime);
                if (anchor != null) {
                    Vec3 supportPos = computeSupportTriangulatedSpot(obs, anchor, seat);
                    if (supportPos != null && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, supportPos)) {
                        return new Plan(Directive.SCREEN_ALLY, supportPos, "dynamic_support_anchor");
                    }
                }
            }
        }

        // 11. Default: actively farm enemy lane wave (soak/last-hit XP & gold!) or escort wave into enemy structure!
        Vec3 laneFront = laneFrontPosition(obs, nextEnemyStruct, seat);
        return new Plan(Directive.HOLD_MID_LANE, laneFront, nextEnemyStruct != null ? "lane_pressure" : "push_crystal");
    }

    /**
     * Evaluates an active {@link Directive#CLEAR_WING_CAMP} commitment:
     * - Stays committed through pre-spawn approach + kill completion (never turns back halfway for a
     *   distant mid skirmish it cannot reach in time!).
     * - Automatically chains onto an adjacent paired camp (<= 20b away) once the first monster dies!
     * - Aborts cleanly if HP drops low (<40%), timeout expires, or a close high-value collapse is right
     *   next to us (<= 30b) before we've engaged the camp.
     */
    private Plan continueCampCommitment(AiObservation obs, AiTeamCoordinator.TeamPlan teamPlan, long now) {
        if (committedDirective != Directive.CLEAR_WING_CAMP || committedGoal == null) {
            return null;
        }
        var self = obs.self();
        if (self.hpRatio() < 0.40f || now - committedSinceTick > MAX_CAMP_COMMIT_TICKS) {
            clearCommitment();
            return null;
        }
        // Only interrupt a camp trip for a close, genuinely reachable collapse when not already fighting the camp!
        if (teamPlan.call() == AiTeamCoordinator.PlayCall.SHUTDOWN_COLLAPSE
                && teamPlan.primaryObjective() != null
                && obs.arena().matchElapsedTicks() > 55 * 20L
                && self.pos().distanceToSqr(committedGoal) > 196.0
                && self.pos().distanceToSqr(teamPlan.primaryObjective()) <= CAMP_INTERRUPT_SUPPORT_RANGE * CAMP_INTERRUPT_SUPPORT_RANGE) {
            clearCommitment();
            return null;
        }

        AiObservation.CampView target = findTrackedCamp(obs, committedCampId, committedGoal);
        if (target != null) {
            if (target.alive()) {
                committedGoal = target.pos();
                return new Plan(Directive.CLEAR_WING_CAMP, target.pos(), "committed_camp_clear");
            }
            // Still approaching / waiting for the SAME pre-spawn window we committed to (not yet killed & respawned!).
            boolean sameSpawnWindow = target.respawnAtTick() > 0L
                    && (committedExpectedSpawnTick <= 0L || target.respawnAtTick() <= committedExpectedSpawnTick + 20L)
                    && target.respawnAtTick() >= now - 40L
                    && target.respawnAtTick() - now <= 28 * 20L;
            if (sameSpawnWindow) {
                committedGoal = target.pos();
                committedExpectedSpawnTick = target.respawnAtTick();
                return new Plan(Directive.CLEAR_WING_CAMP, target.pos(), "committed_camp_prespawn");
            }
        }

        // Primary camp cleared! Seamlessly chain onto an adjacent paired camp (e.g. hare_1 -> hare_2, scout_1 -> scout_2)!
        AiObservation.CampView partner = findAdjacentPairedCamp(obs, committedGoal, self.level(), now);
        if (partner != null && self.hpRatio() >= 0.45f) {
            return commitCamp(partner.spawnPointId(), partner.pos(), partner.respawnAtTick(), now, "committed_camp_chain");
        }
        clearCommitment();
        return null;
    }

    private static AiObservation.CampView findTrackedCamp(AiObservation obs, String campId, Vec3 fallbackPos) {
        if (campId != null) {
            for (var c : obs.camps()) {
                if (campId.equals(c.spawnPointId())) return c;
            }
        }
        if (fallbackPos != null) {
            for (var c : obs.camps()) {
                if (!c.riftCrab() && c.pos().distanceToSqr(fallbackPos) <= 36.0) return c;
            }
        }
        return null;
    }

    private static AiObservation.CampView findAdjacentPairedCamp(
            AiObservation obs, Vec3 anchor, int level, long now) {
        if (anchor == null) return null;
        AiObservation.CampView best = null;
        double bestDist2 = 22.0 * 22.0;
        for (var c : obs.camps()) {
            if (c.riftCrab()) continue;
            if (AiTeamCoordinator.isHeavyCamp(c.typeId()) && level < 4) continue;
            if (AiTerritorySafety.isInEnemyFountainZone(obs, c.pos(), 4.0)
                    || AiTerritorySafety.isBehindFrontEnemyTower(obs, c.pos(), 4.0)) {
                continue;
            }
            boolean readySoon = c.alive()
                    || (c.respawnAtTick() > 0L && c.respawnAtTick() >= now - 20L && c.respawnAtTick() - now <= 6 * 20L);
            if (!readySoon) continue;
            double d2 = c.pos().distanceToSqr(anchor);
            if (d2 > 4.0 && d2 < bestDist2) {
                bestDist2 = d2;
                best = c;
            }
        }
        return best;
    }

    /**
     * Support & Tank minion last-hit yielding ("让刀"):
     * returns true when a support/vanguard should pause hitting a low-HP minion so a nearby allied
     * carry gets the last-hit gold, while still securing the kill if the minion is about to be lost.
     */
    public static boolean shouldYieldMinionLastHit(AiObservation obs, AiObservation.ObjectiveView enemyMinion) {
        if (obs == null || enemyMinion == null || !enemyMinion.isMinion()) return false;
        AiHeroPool.Role myRole = obs.self().role();
        if (myRole != AiHeroPool.Role.SUPPORT && myRole != AiHeroPool.Role.VANGUARD) return false;
        float hpRatio = enemyMinion.hpRatio();
        if (hpRatio > 0.35f || hpRatio < 0.12f) return false;
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            if (ally.role().isDamageCarry() && ally.pos().distanceToSqr(enemyMinion.pos()) <= 81.0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Disciplined fountain recovery latch (eliminates 44%-of-match fountain camping!):
     * - Latches ON only when truly critical (<24-28% HP without potion) OR already on/beside fountain damaged.
     * - Releases cleanly at >=85% HP & >=65% mana, OR immediately during base emergency at >=45% HP!
     */
    private void updateRecoveryLatch(AiObservation obs, Faction myFaction) {
        var self = obs.self();
        if (!self.alive()) {
            recoveringToFountain = false;
            return;
        }
        double distToFountain = self.pos().distanceTo(obs.arena().ownFountain());
        boolean crystalCriticalEmergency = isOwnCrystalImminentlyFalling(obs, myFaction);
        if (crystalCriticalEmergency && self.hpRatio() >= 0.45f) {
            recoveringToFountain = false;
            return;
        }

        if (recoveringToFountain) {
            boolean manaHealthy = self.maxMana() <= 1f || self.manaRatio() >= RECOVERY_EXIT_MANA;
            if (self.hpRatio() >= RECOVERY_EXIT_HP && manaHealthy) {
                recoveringToFountain = false;
            }
            return;
        }

        boolean onHealPad = distToFountain <= FOUNTAIN_HEAL_PAD_RADIUS;
        if ((onHealPad || self.inOwnFountain())
                && (self.hpRatio() < RECOVERY_EXIT_HP || (self.maxMana() > 1f && self.manaRatio() < 0.58f))) {
            recoveringToFountain = true;
            return;
        }
        // Only commit to walking back to fountain if already right beside base (<=18b) AND genuinely battered (<58% HP or <20% mana)!
        if (distToFountain <= NEAR_FOUNTAIN_COMMIT_RADIUS
                && (self.hpRatio() < 0.58f || (self.maxMana() > 1f && self.manaRatio() < 0.20f))) {
            recoveringToFountain = true;
            return;
        }
        // In the field: latch hard fountain recovery when critically low without a pill (closes 30%-HP tower freeze!).
        float criticalCut = self.role().isFrontline() ? 0.28f : 0.32f;
        if (self.hpRatio() < criticalCut && !self.hasHealingPill() && !crystalCriticalEmergency) {
            recoveringToFountain = true;
        }
    }

    private static boolean isOwnCrystalImminentlyFalling(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() == myFaction && obj.isCrystal() && obj.hpRatio() < 0.50f) {
                for (var e : obs.visibleEnemies()) {
                    if (e.pos().distanceToSqr(obj.pos()) <= 256.0) return true;
                }
            }
        }
        return false;
    }

    /**
     * Disciplined recall gate:
     * - Never recalls purely to buy attributes!
     * - Never recalls inside 30b of own fountain (walking is faster than 6s channel).
     * - During DEFEND_BASE: if far from own Crystal (> 55b), RECALL IMMEDIATELY whenever no enemy
     *   is right on top of us (> 10b) — teleporting home in 6s beats walking 25-35s across the map!
     * - Otherwise only recalls when safe (no visible enemy within 20b) and recovering or critically low/OOM!
     */
    public static boolean shouldRecallNow(AiObservation obs, Plan plan) {
        if (obs == null || plan == null || obs.self().inOwnFountain()) return false;
        if (obs.self().pos().distanceTo(obs.arena().ownFountain()) <= 30.0) return false;
        if (plan.directive() == Directive.DEFEND_BASE) {
            Vec3 crystal = obs.arena().ownCrystal() != null ? obs.arena().ownCrystal() : obs.arena().ownFountain();
            if (crystal == null || obs.self().pos().distanceTo(crystal) <= 55.0) {
                return false; // close enough to sprint-jump directly back to crystal!
            }
            for (var e : obs.visibleEnemies()) {
                if (e.pos().distanceToSqr(obs.self().pos()) <= 100.0) return false;
            }
            return true;
        }
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(obs.self().pos()) <= 400.0) return false;
        }
        if (plan.directive() == Directive.RECALL_SAFETY) return true;
        float hpCut = obs.self().role().isFrontline() ? 0.26f : 0.30f;
        if (obs.self().hpRatio() < hpCut && !obs.self().hasHealingPill()) return true;
        boolean manaHero = "hanze".equals(obs.self().characterId())
                || "qingluo".equals(obs.self().characterId())
                || "tianxing".equals(obs.self().characterId());
        return manaHero && !obs.self().hasManaPill() && obs.self().manaRatio() < 0.10f && obs.self().hpRatio() < 0.65f;
    }

    private static AiObservation.ObjectiveView findThreatenedHighPriorityBase(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() != myFaction) continue;
            boolean highPriority = obj.isCrystal() || (obj.isTower() && obj.tier() >= 2);
            if (!highPriority) continue;
            boolean criticalCrystal = obj.isCrystal() && obj.hpRatio() < 0.60f;
            double heroThreatR2 = obj.isCrystal()
                    ? (criticalCrystal ? 48.0 * 48.0 : (obj.hpRatio() < 0.85f ? 34.0 * 34.0 : 28.0 * 28.0))
                    : (obj.hpRatio() < 0.85f ? 22.0 * 22.0 : 18.0 * 18.0);
            for (var e : obs.visibleEnemies()) {
                if (e.pos().distanceToSqr(obj.pos()) <= heroThreatR2) return obj;
            }
            // Privileged live intel ensures an AI across the map IMMEDIATELY knows their Crystal is under siege!
            for (var e : obs.privilegedEnemyIntel()) {
                if (e.alive() && e.pos().distanceToSqr(obj.pos()) <= heroThreatR2) return obj;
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

    private static boolean isOwnOuterTowerPressured(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() == myFaction && obj.isTower() && obj.tier() == 1) {
                for (var e : obs.visibleEnemies()) {
                    if (e.pos().distanceToSqr(obj.pos()) <= 196.0) return true;
                }
            }
        }
        return false;
    }

    private static AiObservation.ObjectiveView nextPushStructure(AiObservation obs, Faction myFaction) {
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

    private static boolean anyAllyInjuredInLane(AiObservation obs) {
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.hpRatio() < 0.65f && ally.pos().distanceToSqr(obs.self().pos()) <= 1600.0) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNoCloseEnemy(AiObservation obs, Vec3 pos, double radius) {
        double r2 = radius * radius;
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(pos) <= r2) return false;
        }
        return true;
    }

    private static boolean hasAliveAllyInLane(AiObservation obs) {
        Vec3 ownFountain = obs.arena().ownFountain();
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() < 0.40f) continue;
            if (ally.pos().distanceToSqr(ownFountain) >= 45.0 * 45.0) return true;
        }
        return false;
    }

    private static Vec3 computeGoalStagingPoint(AiObservation obs, Faction myFaction) {
        if (obs.visibleEnemies().size() < 2) return null;
        var self = obs.self();
        Vec3 ownBase = obs.arena().ownFountain();
        double selfFromBase = self.pos().distanceTo(ownBase);
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() < 0.35f) continue;
            if (ally.pos().distanceToSqr(self.pos()) <= 100.0 || ally.pos().distanceTo(ownBase) >= selfFromBase - 1.0) {
                return null;
            }
        }
        AiObservation.AllyHeroView trailingAlly = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() < 0.50f) continue;
            double allyFromBase = ally.pos().distanceTo(ownBase);
            double d = ally.pos().distanceTo(self.pos());
            if (allyFromBase < selfFromBase - 4.0 && d >= 10.0 && d <= 28.0 && d < bestDist) {
                bestDist = d;
                trailingAlly = ally;
            }
        }
        if (trailingAlly == null) return null;
        return self.pos().lerp(trailingAlly.pos(), 0.45);
    }

    private static Vec3 ownFrontTowerDefensePoint(AiObservation obs, Faction myFaction) {
        AiObservation.ObjectiveView ownFront = obs.objectives().stream()
                .filter(o -> o.faction() == myFaction && (o.isTower() || o.isCrystal()))
                .min(Comparator.comparingInt(o -> o.isCrystal() ? 99 : o.tier()))
                .orElse(null);
        if (ownFront == null) return null;
        Vec3 toHome = obs.arena().ownFountain().subtract(ownFront.pos()).multiply(1, 0, 1);
        if (toHome.lengthSqr() < 1.0E-4) return ownFront.pos();
        return ownFront.pos().add(toHome.normalize().scale(4.0));
    }

    private static boolean isDesignatedLaneAnchor(AiObservation obs, MatchSeat seat) {
        var role = obs.self().role();
        if (role == AiHeroPool.Role.RANGED_DPS || role == AiHeroPool.Role.MAGE || role == AiHeroPool.Role.SUPPORT) {
            return true;
        }
        long aliveAllies = obs.allies().stream().filter(AiObservation.AllyHeroView::alive).count();
        return aliveAllies == 0;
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

    private static Vec3 laneFrontPosition(AiObservation obs, AiObservation.ObjectiveView targetStruct, MatchSeat seat) {
        var self = obs.self();
        Vec3 ownFountain = obs.arena().ownFountain();
        boolean ranged = self.role().isRanged();

        // 1. Actively farm the frontmost visible ENEMY minion that is NOT behind alive enemy towers
        //    and NOT inside an unescorted enemy defense ring!
        AiObservation.ObjectiveView bestEnemyMinion = null;
        double closestToHome = Double.POSITIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (!obj.isMinion() || obj.faction() == self.faction()) continue;
            if (AiTerritorySafety.isInForbiddenEnemyTerritory(obs, obj.pos())) continue;
            if (isInsideUnescortedEnemyTower(obs, obj.pos())) continue;
            double dHome = obj.pos().distanceToSqr(ownFountain);
            if (dHome < closestToHome) {
                closestToHome = dHome;
                bestEnemyMinion = obj;
            }
        }
        if (bestEnemyMinion != null) {
            double standOff = ranged ? 8.5 : 2.0;
            Vec3 towardHome = ownFountain.subtract(bestEnemyMinion.pos()).multiply(1, 0, 1);
            Vec3 base = towardHome.lengthSqr() > 1.0E-4
                    ? bestEnemyMinion.pos().add(towardHome.normalize().scale(standOff))
                    : bestEnemyMinion.pos();
            return ranged ? applyFormationSpread(obs, base, seat, 3.4) : AiTerritorySafety.clampGoalToSafeTerritory(obs, base, false);
        }

        // 2. If allied minions are tanking the next enemy tower/crystal, step into optimal front-side siege range!
        if (targetStruct != null && AiTerritorySafety.hasAlliedMinionUnderDefense(obs, targetStruct)) {
            return computeSiegeStandPoint(obs, targetStruct, seat);
        }

        // 3. Escort frontmost allied minion wave without snapping back to base waves or crossing behind enemy towers!
        Vec3 midAnchor = midLaneAnchor(obs, targetStruct);
        AiObservation.ObjectiveView frontAllyMinion = null;
        double bestDistToTarget = Double.POSITIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (obj.isMinion() && obj.faction() == self.faction()) {
                if (AiTerritorySafety.isInForbiddenEnemyTerritory(obs, obj.pos())) continue;
                double d = targetStruct == null
                        ? obj.pos().distanceToSqr(obs.arena().enemyCrystal())
                        : obj.pos().distanceToSqr(targetStruct.pos());
                if (d < bestDistToTarget) {
                    bestDistToTarget = d;
                    frontAllyMinion = obj;
                }
            }
        }
        if (frontAllyMinion != null) {
            if (frontAllyMinion.pos().distanceToSqr(ownFountain) >= midAnchor.distanceToSqr(ownFountain) * 0.70) {
                double behind = ranged ? 4.5 : 1.8;
                Vec3 towardHome = ownFountain.subtract(frontAllyMinion.pos()).multiply(1, 0, 1);
                if (towardHome.lengthSqr() > 1.0E-4) {
                    Vec3 escort = frontAllyMinion.pos().add(towardHome.normalize().scale(behind));
                    if (!isInsideUnescortedEnemyTower(obs, escort)
                            && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, escort)) {
                        return ranged ? applyFormationSpread(obs, escort, seat, 3.2) : escort;
                    }
                }
            }
        }
        return ranged ? applyFormationSpread(obs, midAnchor, seat, 3.4) : midAnchor;
    }

    /**
     * Computes a safe front-side siege position facing our own fountain (never behind the tower/crystal
     * toward enemy fountain!) with natural per-role lateral spread so ranged allies don't stack on 1 tile.
     */
    private static Vec3 computeSiegeStandPoint(
            AiObservation obs, AiObservation.ObjectiveView struct, MatchSeat seat) {
        var self = obs.self();
        boolean ranged = self.role().isRanged();
        boolean escorted = AiTerritorySafety.hasAlliedMinionUnderDefense(obs, struct);
        double defenseR = AiTerritorySafety.effectiveDefenseRange(struct);
        double standOff = escorted
                ? (ranged ? Math.min(10.5, Math.max(7.5, defenseR - 4.0)) : 2.8)
                : (defenseR + 2.2);
        Vec3 towardHome = obs.arena().ownFountain().subtract(struct.pos()).multiply(1, 0, 1);
        Vec3 base = towardHome.lengthSqr() > 1.0E-4
                ? struct.pos().add(towardHome.normalize().scale(standOff))
                : struct.pos();
        Vec3 spread = ranged ? applyFormationSpread(obs, base, seat, 3.8) : base;
        return AiTerritorySafety.clampGoalToSafeTerritory(obs, spread, escorted);
    }

    /**
     * Selects the best alive ally for a Support hero to shadow & enable, dynamically balancing
     * frontline tempo drivers (bruiser/vanguard/assassin fighting or pressuring mid/river),
     * endangered/low-HP allies needing heals/peel, and carries — rather than gluing to one mage all match!
     */
    private AiObservation.AllyHeroView selectDynamicSupportAnchor(AiObservation obs, long now) {
        var self = obs.self();
        Vec3 ownFountain = obs.arena().ownFountain();
        AiObservation.AllyHeroView best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            // Don't follow an ally who is already resting inside own fountain or illegally deep behind enemy towers.
            if (ally.pos().distanceToSqr(ownFountain) <= 144.0) continue;
            if (AiTerritorySafety.isInForbiddenEnemyTerritory(obs, ally.pos())) continue;
            double dist = ally.pos().distanceTo(self.pos());
            if (dist > 68.0) continue;

            double score = 6.0 - dist * 0.08;
            // 1. Highest priority: ally actively engaged with or threatened by nearby enemies!
            double nearestEnemyToAlly = Double.POSITIVE_INFINITY;
            for (var e : obs.visibleEnemies()) {
                double d = e.pos().distanceTo(ally.pos());
                if (d < nearestEnemyToAlly) nearestEnemyToAlly = d;
            }
            if (nearestEnemyToAlly == Double.POSITIVE_INFINITY) {
                for (var e : obs.privilegedEnemyIntel()) {
                    if (!e.alive()) continue;
                    double d = e.pos().distanceTo(ally.pos());
                    if (d < nearestEnemyToAlly) nearestEnemyToAlly = d;
                }
            }
            if (nearestEnemyToAlly <= 16.0) score += 9.5;
            else if (nearestEnemyToAlly <= 26.0) score += 4.5;

            // 2. Injured or crowd-controlled ally urgently needs Qingluo heals/shield/tether!
            if (ally.crowdControlled()) score += 8.0;
            if (ally.hpRatio() < 0.72f) score += (0.85f - ally.hpRatio()) * 14.0;

            // 3. Favor frontline initiators & teammates actively pushing forward in lane/river!
            if (ally.role().isFrontline()) score += 3.5;
            else if (ally.role() == AiHeroPool.Role.RANGED_DPS || ally.role() == AiHeroPool.Role.MAGE) score += 2.0;
            Vec3 axis = AiTerritorySafety.laneAxisToEnemy(obs);
            if (axis != null) {
                double allyAdvance = ally.pos().subtract(ownFountain).multiply(1, 0, 1).dot(axis);
                double selfAdvance = self.pos().subtract(ownFountain).multiply(1, 0, 1).dot(axis);
                score += Math.clamp((allyAdvance - selfAdvance) * 0.08, -2.0, 3.5);
            }

            // 4. Mild hysteresis (2.5s lock) so Support rotates cleanly instead of ping-ponging every tick!
            if (ally.id().equals(preferredSupportAllyId) && now <= supportAnchorLockUntilTick) {
                score += 4.2;
            }
            if (score > bestScore) {
                bestScore = score;
                best = ally;
            }
        }
        if (best != null && (!best.id().equals(preferredSupportAllyId) || now > supportAnchorLockUntilTick)) {
            preferredSupportAllyId = best.id();
            supportAnchorLockUntilTick = now + 50L;
        }
        return best;
    }

    /**
     * Positions Support in a healthy 6.0-7.5b diagonal back-flank triangle behind the anchored ally
     * (never stacked on top of the ally and never pushed into walls/towers!).
     */
    private static Vec3 computeSupportTriangulatedSpot(
            AiObservation obs, AiObservation.AllyHeroView anchor, MatchSeat seat) {
        Vec3 ownFountain = obs.arena().ownFountain();
        Vec3 backDir = ownFountain.subtract(anchor.pos()).multiply(1, 0, 1);
        if (backDir.lengthSqr() < 1.0E-4) {
            Vec3 axis = AiTerritorySafety.laneAxisToEnemy(obs);
            backDir = axis != null ? axis.scale(-1.0) : new Vec3(-1, 0, 0);
        } else {
            backDir = backDir.normalize();
        }
        Vec3 lateral = new Vec3(-backDir.z, 0, backDir.x);
        double sideSign = (seat != null && (seat.seatIndex() & 1) == 0) ? 1.0 : -1.0;
        // 5.2b back + 4.2b lateral -> ~6.7b natural diagonal triangle offset (well inside 14-16b heal/shield range!).
        Vec3 candidate = anchor.pos().add(backDir.scale(5.2)).add(lateral.scale(4.2 * sideSign));
        AiArenaNavGrid grid = AiArenaNavGrid.active();
        if (grid != null && !grid.isFineTileWalkable(candidate)) {
            Vec3 alt = anchor.pos().add(backDir.scale(5.2)).add(lateral.scale(-4.2 * sideSign));
            candidate = grid.isFineTileWalkable(alt) ? alt : grid.snapToWalkable(anchor.pos().add(backDir.scale(5.5)));
        }
        return AiTerritorySafety.clampGoalToSafeTerritory(obs, candidate, false);
    }

    private static boolean hasOtherAllyNearWave(AiObservation obs) {
        Faction myFaction = obs.self().faction();
        for (var obj : obs.objectives()) {
            if (!obj.isMinion() || obj.faction() == myFaction) continue;
            if (AiTerritorySafety.isInForbiddenEnemyTerritory(obs, obj.pos())) continue;
            for (var ally : obs.allies()) {
                if (ally.alive() && ally.pos().distanceToSqr(obj.pos()) <= 484.0) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Applies a gentle role-based lateral spread perpendicular to the lane axis so two ranged/support
     * laners never walk shoulder-to-shoulder on the exact same 1-block tile!
     */
    private static Vec3 applyFormationSpread(
            AiObservation obs, Vec3 base, MatchSeat seat, double magnitude) {
        if (obs == null || base == null || obs.allies().isEmpty()) {
            return AiTerritorySafety.clampGoalToSafeTerritory(obs, base, false);
        }
        boolean allyNearby = false;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.pos().distanceToSqr(base) <= 324.0) {
                allyNearby = true;
                break;
            }
        }
        if (!allyNearby) {
            return AiTerritorySafety.clampGoalToSafeTerritory(obs, base, false);
        }
        Vec3 axis = AiTerritorySafety.laneAxisToEnemy(obs);
        if (axis == null) return AiTerritorySafety.clampGoalToSafeTerritory(obs, base, false);
        Vec3 perp = new Vec3(-axis.z, 0, axis.x);
        double sign = switch (obs.self().role()) {
            case SUPPORT -> -1.15;
            case MAGE -> 0.85;
            case RANGED_DPS -> -0.85;
            default -> (seat != null && (seat.seatIndex() & 1) == 0) ? 0.5 : -0.5;
        };
        Vec3 shifted = base.add(perp.scale(magnitude * sign));
        AiArenaNavGrid grid = AiArenaNavGrid.active();
        if (grid != null && !grid.isFineTileWalkable(shifted)) {
            Vec3 alt = base.add(perp.scale(-magnitude * sign));
            shifted = grid.isFineTileWalkable(alt) ? alt : base;
        }
        return AiTerritorySafety.clampGoalToSafeTerritory(obs, shifted, false);
    }

    /**
     * Positions heroes AROUND the giant 5.87b-wide Rift Crab instead of walking straight into its
     * center hitbox and getting wedged inside it:
     * - Ranged heroes (Mage/ADC/Support) hold a 7.2-8.8b fanned arc on the approach side.
     * - Melee heroes stand cleanly at the 3.8b outer shell edge (reachable for melee, never wedged!).
     */
    private static Vec3 computeCrabContestSpot(
            AiObservation obs, AiObservation.CampView crab, MatchSeat seat) {
        if (obs == null || crab == null) return null;
        Vec3 crabPos = crab.pos();
        Vec3 selfPos = obs.self().pos();
        boolean ranged = obs.self().role().isRanged();
        double standoff = ranged ? 7.8 : 3.8;

        // Approach vector: from crab toward self if already close on island, else toward own side/bridge.
        Vec3 fromCrab = selfPos.subtract(crabPos).multiply(1, 0, 1);
        double d = fromCrab.length();
        Vec3 dir;
        if (d >= 2.0 && d <= 24.0) {
            dir = fromCrab.scale(1.0 / d);
        } else {
            Vec3 toOwn = obs.arena().ownFountain().subtract(crabPos).multiply(1, 0, 1);
            dir = toOwn.lengthSqr() > 1.0E-4 ? toOwn.normalize() : new Vec3(0, 0, -1);
        }
        Vec3 perp = new Vec3(-dir.z, 0, dir.x);
        double angleSpread = switch (obs.self().role()) {
            case SUPPORT -> -3.4;
            case MAGE -> 2.8;
            case RANGED_DPS -> -2.6;
            default -> (seat != null && (seat.seatIndex() & 1) == 0) ? 1.4 : -1.4;
        };

        Vec3 candidate = crabPos.add(dir.scale(standoff)).add(perp.scale(angleSpread));
        AiArenaNavGrid grid = AiArenaNavGrid.active();
        if (grid != null) {
            if (grid.isFineTileWalkable(candidate)) return candidate;
            // Try mirrored arc and pure radial standoff before snapping so we never pick void/cliff!
            Vec3 mirrored = crabPos.add(dir.scale(standoff)).add(perp.scale(-angleSpread));
            if (grid.isFineTileWalkable(mirrored)) return mirrored;
            for (double r : new double[]{standoff, Math.max(4.0, standoff - 2.0), 4.0}) {
                for (double ang = 0.0; ang < Math.PI * 2.0; ang += Math.PI / 4.0) {
                    Vec3 probe = crabPos.add(Math.cos(ang) * r, 0.0, Math.sin(ang) * r);
                    if (grid.isFineTileWalkable(probe)) return probe;
                }
            }
            return grid.snapToWalkable(candidate);
        }
        return candidate;
    }

    private static Vec3 midLaneAnchor(AiObservation obs, AiObservation.ObjectiveView targetStruct) {
        Faction myFaction = obs.self().faction();
        AiObservation.ObjectiveView ownFront = obs.objectives().stream()
                .filter(o -> o.faction() == myFaction && (o.isTower() || o.isCrystal()))
                .min(Comparator.comparingInt(o -> o.isCrystal() ? 99 : o.tier()))
                .orElse(null);
        Vec3 ownAnchor = ownFront != null ? ownFront.pos() : obs.arena().ownCrystal();
        Vec3 enemyAnchor = targetStruct != null ? targetStruct.pos() : obs.arena().enemyCrystal();
        Vec3 mid = ownAnchor.lerp(enemyAnchor, 0.50);
        if (isInsideUnescortedEnemyTower(obs, mid)) {
            Vec3 towardHome = obs.arena().ownFountain().subtract(mid).multiply(1, 0, 1);
            if (towardHome.lengthSqr() > 1.0E-4) {
                mid = mid.add(towardHome.normalize().scale(6.0));
            }
        }
        return AiTerritorySafety.clampGoalToSafeTerritory(obs, mid, false);
    }

    private static boolean isInsideUnescortedEnemyTower(AiObservation obs, Vec3 point) {
        return AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, point, 0.5);
    }

    private static float averageAliveTeamHp(AiObservation obs) {
        float sum = obs.self().alive() ? obs.self().hpRatio() : 0f;
        int count = obs.self().alive() ? 1 : 0;
        for (var a : obs.allies()) {
            if (a.alive()) {
                sum += a.hpRatio();
                count++;
            }
        }
        return count == 0 ? 0f : sum / count;
    }
}
