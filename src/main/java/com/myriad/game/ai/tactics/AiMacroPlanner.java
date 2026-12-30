package com.myriad.game.ai.tactics;

import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.arena.FieldTrial;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.ai.engine.AiDefense;
import com.myriad.game.signal.TeamSignalKind;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Turns shared, sight-limited team plans into individual movement goals on Cherry Front.
 * Each seat remembers its current rotation, so a momentary loss of vision doesn't cause
 * repeated U-turns. Base pressure, player calls and safe siege windows can interrupt it.
 */
public final class AiMacroPlanner implements AiTacticalBrain.MacroAdvisor {
    public enum Directive {
        DEFEND_BASE,
        PUSH_CRYSTAL,
        PUSH_TOWER,
        CONTEST_CRAB,
        CLEAR_WING_CAMP,
        BRUSH_AMBUSH,
        HOLD_MID_LANE,
        SCREEN_ALLY,
        RECALL_SAFETY,
        FOLLOW_SIGNAL
    }

    public enum Origin { AUTONOMOUS, NEAR_SIGNAL, MAP_ORDER }

    public record Plan(Directive directive, Vec3 goal, String reason, Origin origin) {
        public Plan(Directive directive, Vec3 goal, String reason) {
            this(directive, goal, reason, Origin.AUTONOMOUS);
        }

        private Plan fromSignal() {
            return new Plan(directive, goal, reason, Origin.NEAR_SIGNAL);
        }
    }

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
    private final AiBrushAmbush ambush = new AiBrushAmbush();
    final AiMapOrders mapOrders = new AiMapOrders();
    private MatchSeat publisher;
    private AiTeamOrders.Revision adopted = AiTeamOrders.Revision.NONE;
    private Plan lastPlan = new Plan(Directive.HOLD_MID_LANE, Vec3.ZERO, "init");
    private boolean recoveringToFountain;
    private boolean rescue;

    void requestRescue(boolean value) { rescue = value; }

    // Explicit macro task commitment (hysteresis) preventing half-way camp <-> mid oscillation!
    private Directive committedDirective;
    private String committedCampId;
    private boolean checkingPartner;

    private String crossing;
    /** The public marker we mean to visit. Never an authorization to aim or attack. */
    public String wingDestination() {
        if (lastPlan.reason().equals("opening_crossing")) return crossing;
        return lastPlan.directive() == Directive.CLEAR_WING_CAMP && !invading() ? committedCampId : null;
    }
    private Vec3 committedGoal;
    private long committedSinceTick = -1L;
    private long finishUntil = -1L;
    private long brushPassUntil = -1L;
    private long committedExpectedSpawnTick = -1L;
    private long markerReachedAt = -1L;
    private Vec3 campLookout;
    private long returnFromLookout;
    private long campRetryTick;
    private boolean returningFromCamp;
    private long crabRetryTick;
    private long crabProgressTick;
    private double bestCrabDistance;
    private float lowestCrabHealth;
    private AiObservation.CampView lastSeenCrab;
    private AiObservation.CampView crabSample;
    private long crabSampleTick;
    private double lastCrabLoss, sustainedCrabLoss;
    private long crabSeenAt;
    private boolean disengaging;
    // Different tiers and lanes have different maximum health, even when all are undamaged.
    private final java.util.Map<UUID, Float> buildingHealth = new java.util.HashMap<>();
    private UUID lastHitStructure;
    private long structureAlarmUntil;
    private UUID waveTower;
    private long waveAlarmUntil;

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
    public void observe(AiObservation delayed, MatchSeat seat, long now) {
        if (publisher != null && !publisher.equals(seat)) reset();
        publisher = seat;
        AiTeamCoordinator.observe(delayed, seat, now);
        mapOrders.observe(delayed, seat, now);
    }

    @Override
    public AiTeamCoordinator.TeamPlan teamPlan() { return adopted.plan(); }

    /** Personal safety can revoke an accepted call on the normal tactical clock, even if
     * long-horizon planning was deferred. A short lookout window may advance the next evaluation. */
    @Override
    public boolean interrupt(AiObservation obs, long now) {
        if (lastPlan.directive() == Directive.HOLD_MID_LANE && lastPlan.origin() == Origin.AUTONOMOUS
                && !recoveringToFountain && !disengaging && adopted.plan().call() != AiTeamCoordinator.PlayCall.INVADE_CAMP
                && AiTeamCoordinator.pendingCover(publisher, obs, now)) return true;
        if (mapOrders.changed(lastPlan.origin() == Origin.MAP_ORDER, now)) return true;
        if (ambush.active() && ambush.interrupt(obs, now)) return true;
        if (committedGoal != null && !obs.scouting().brushes().isEmpty()
                && obs.arena().matchElapsedTicks() > obs.arena().tempo().firstWaveTicks()
                && AiWingRotation.mustReturn(obs, committedGoal)) return true;
        if (rescue && !recoveringToFountain) return true;
        if (recoveringToFountain && stopRecall(obs)) return true;
        if (!adopted.valid(obs, now)) return true;
        if (isDefendingBase()) return threatenedBase(obs, now, publisher) == null;
        var self = obs.self();
        if ((!recoveringToFountain || self.hpRatio() >= .45f) && threatenedBase(obs, now, publisher) != null) return true;
        return !recoveringToFountain && criticallyLow(obs);
    }

    private static boolean criticallyLow(AiObservation obs) {
        var self = obs.self();
        return !self.hasHealingPill() && self.hpRatio() < recoveryThreshold(self) && !healingSafely(obs);
    }

    private static float recoveryThreshold(AiObservation.SelfState self) {
        return self.role().isFrontline() ? .28f : .32f;
    }

    /** The last pill leaves the belt immediately, but its first pulse arrives one second later.
     * Only defer a new low-health recall if the first two pulses can clear the recovery threshold. */
    private static boolean healingSafely(AiObservation obs) {
        var self = obs.self();
        int pulse = TacticalSupplySystem.PILL_PULSE_TICKS;
        int elapsed = TacticalSupplySystem.BLOOD_DURATION - self.outOfCombatBloodTicks();
        if (elapsed > 2 * pulse || self.isCrowdControlled() || !obs.visibleHazards().isEmpty()
                || obs.nearDanger(self.pos(), 2) || !hasNoCloseEnemy(obs, self.pos(), 20)
                || AiTerritorySafety.isInsideEnemyDefenseRange(obs, self.pos(), 0)) return false;
        int remaining = elapsed <= pulse ? 2 : 1;
        return self.health() + remaining * TacticalSupplySystem.bloodPerSecond(self.maxHealth())
                >= recoveryThreshold(self) * self.maxHealth();
    }

    @Override
    public boolean isRecoveringToFountain() {
        return recoveringToFountain;
    }

    @Override
    public boolean isDedicatedPveTask() {
        return lastPlan.directive() == Directive.CLEAR_WING_CAMP || lastPlan.directive() == Directive.CONTEST_CRAB;
    }

    @Override public boolean isAmbushing() { return ambush.active(); }
    @Override public boolean holdingBrush() { return ambush.holding(); }
    @Override public Vec3 brushWatchPoint() { return ambush.watchPoint(); }

    @Override
    public boolean scoutingCamp() {
        return AiInvasion.scouting(adopted.plan()) && lastPlan.reason().equals(adopted.plan().focusReason());
    }

    public boolean invading() {
        return adopted.plan().call() == AiTeamCoordinator.PlayCall.INVADE_CAMP
                && (lastPlan.directive() == Directive.CLEAR_WING_CAMP || scoutingCamp());
    }

    @Override
    public boolean isDisengaging() {
        return disengaging;
    }

    @Override
    public boolean isDefendingBase() {
        return lastPlan.directive() == Directive.DEFEND_BASE;
    }

    @Override
    public void reset() {
        ambush.reset();
        mapOrders.reset();
        if (publisher != null) AiTeamCoordinator.leave(publisher);
        publisher = null;
        adopted = AiTeamOrders.Revision.NONE;
        rescue = false;
        recoveringToFountain = false;
        disengaging = false;
        lastPlan = new Plan(Directive.HOLD_MID_LANE, Vec3.ZERO, "init");
        campRetryTick = crabRetryTick = 0;
        returningFromCamp = false;
        lastSeenCrab = null;
        crabSample = null;
        lastCrabLoss = sustainedCrabLoss = 0;
        buildingHealth.clear();
        lastHitStructure = null;
        waveTower = null;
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
        checkingPartner = false;
        committedGoal = null;
        committedSinceTick = -1L;
        finishUntil = -1L;
        committedExpectedSpawnTick = -1L;
        markerReachedAt = -1L;
        campLookout = null;
    }

    private Plan commitCamp(String campId, Vec3 campPos, long expectedSpawnTick, long now, String reason) {
        committedDirective = Directive.CLEAR_WING_CAMP;
        committedCampId = campId;
        checkingPartner = reason.equals("committed_camp_chain");
        markerReachedAt = -1L;
        committedGoal = campPos;
        committedSinceTick = now;
        brushPassUntil = -1L;
        finishUntil = -1L;
        committedExpectedSpawnTick = expectedSpawnTick;
        campLookout = null;
        return new Plan(Directive.CLEAR_WING_CAMP, campPos, reason);
    }

    @Override
    public Vec3 planGoal(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime) {
        return evaluate(obs, memory, seat, gameTime).goal();
    }

    public Plan evaluate(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime) {
        long previousDeparture = committedSinceTick;
        disengaging = false;
        if (seat != null && seat.difficulty() != AiDifficulty.EASY) observeCrabPace(obs);
        Plan next = choosePlan(obs, memory, seat, gameTime);
        boolean urgent = next.directive() == Directive.DEFEND_BASE || next.directive() == Directive.RECALL_SAFETY
                || rescue || recoveringToFountain;
        var order = mapOrders.plan(obs, gameTime, urgent, next.origin() == Origin.NEAR_SIGNAL);
        if (order != null && order.goal() != null) {
            clearCommitment();
            adopted = AiTeamOrders.Revision.NONE;
            disengaging = order.retreat();
            next = new Plan(Directive.FOLLOW_SIGNAL, order.goal(), order.reason(), Origin.MAP_ORDER);
        }
        if (next.directive() != Directive.DEFEND_BASE && next.directive() != Directive.RECALL_SAFETY
                && next.goal() != null && AiRouteEstimate.disconnected(obs.self().pos(), next.goal())) {
            Vec3 mid = midLaneAnchor(obs, AiTeamCoordinator.nextEnemyStructure(obs, obs.self().faction()));
            if (AiRouteEstimate.disconnected(obs.self().pos(), mid)) mid = reachableLanePoint(obs, mid);
            adopted = AiTeamOrders.Revision.NONE;
            clearCommitment();
            next = new Plan(Directive.HOLD_MID_LANE, mid, "unreachable_goal");
        }
        if (lastPlan.directive() == Directive.CONTEST_CRAB && next.directive() != Directive.CONTEST_CRAB) {
            // Another eligible scout may take over while a tier joins. Keep the former
            // scout available if that teammate leaves. Personal failures still back off.
            boolean handedOff = adopted.scout() != null && !obs.self().playerId().equals(adopted.scout())
                    && AiTeamCoordinator.findLiveRiftCrab(obs) == null;
            if (!handedOff) crabRetryTick = gameTime + 12 * 20L;
        }
        if (lastPlan.directive() == Directive.CLEAR_WING_CAMP && next.directive() != Directive.CLEAR_WING_CAMP) {
            // A revoked assignment before leaving mid should not consume
            // the same recovery window as an actual camp excursion.
            boolean falseStart = previousDeparture >= 0 && gameTime - previousDeparture < 2 * 20
                    && !obs.scouting().brushes().isEmpty() && distanceToLane(obs, obs.self().pos()) < 12;
            clearCommitment();
            // An immediate second assignment can pre-empt the last few steps
            // back to lane. Budget the walk back plus three seconds to rejoin.
            double back = distanceToLane(obs, obs.self().pos());
            long rejoin = Math.clamp((long) Math.ceil(back * 20 / 5.4) + 60, 200L, 360L);
            campRetryTick = gameTime + (falseStart ? 60L : FieldTrial.ROTATIONS && back<=12 ? 80L : rejoin);
            returningFromCamp = back > 12 && !obs.scouting().brushes().isEmpty();
        }
        if (ambush.active() && next.directive() != Directive.BRUSH_AMBUSH) ambush.cancel(gameTime);
        if (lastPlan.directive() != next.directive()) {
            if (lastPlan.directive() == Directive.CLEAR_WING_CAMP)
                AiMatchTelemetry.trialDecision("leave_" + next.directive().name());
            if (next.directive() == Directive.CLEAR_WING_CAMP)
                AiMatchTelemetry.trialDecision("accept_" + next.reason());
        }
        if (FieldTrial.ROTATIONS) AiRotationWindow.publish(obs.self().playerId(), gameTime, campRetryTick,
                next.directive() == Directive.CLEAR_WING_CAMP ? committedCampId : null, returningFromCamp || urgent);
        lastPlan = next;
        return next;
    }

    private Plan finishVisible(AiObservation obs, long now) {
        if (committedGoal == null || obs.scouting().brushes().isEmpty()
                || now - committedSinceTick > MAX_CAMP_COMMIT_TICKS || finishUntil >= 0 && now >= finishUntil)
            return null;
        var camp = findTrackedCamp(obs, committedCampId, committedGoal);
        if (!AiWingRotation.canFinish(obs, camp, checkingPartner)) return null;
        if (finishUntil < 0) {
            long wave = obs.arena().tempo().firstWaveTicks() - obs.arena().matchElapsedTicks();
            // A ranged opening pair can take ten seconds after spawn of the first wave.
            finishUntil = now + (checkingPartner && wave >= 0 ? wave + 10 * 20 : 6 * 20);
        }
        committedGoal = camp.pos();
        return new Plan(Directive.CLEAR_WING_CAMP, committedGoal, "finish_visible_camp");
    }

    private Plan choosePlan(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime) {
        var self = obs.self();
        Faction myFaction = self.faction();
        if (returningFromCamp && distanceToLane(obs, self.pos()) <= 12) returningFromCamp = false;
        boolean wasAway = invading() || (isAmbushing() && teamPlan().call() == AiTeamCoordinator.PlayCall.INVADE_CAMP);
        adopted = AiTeamOrders.Revision.NONE;
        var threatenedBase = threatenedBase(obs, gameTime, seat);
        updateRecoveryLatch(obs, threatenedBase != null);

        // 0. Latched base-recovery commitment: finish walking onto the fountain heal pad & recover.
        if (recoveringToFountain) {
            clearCommitment();
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), rescue ? "hero_rescue" : "fountain_recovery_latch");
        }

        // Distinct defensive positions allow everyone to attack the wave without
        // walking into the same spot inside the defended structure's collision box.
        if (threatenedBase != null) {
            clearCommitment();
            return interceptSiege(obs, seat, threatenedBase);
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
                    disengaging = sigResponse.disengage();
                    if (sigResponse.followedKind() == TeamSignalKind.GATHER) {
                        var joint = jointCrab(obs, seat, gameTime, sigResponse.targetPos());
                        if (joint != null) return joint.fromSignal();
                    }
                    if (sigResponse.objective()) {
                        Plan objective = signalledObjective(obs, seat, sigResponse.targetPos(), gameTime);
                        if (objective != null) return objective.fromSignal();
                    }
                    return new Plan(Directive.FOLLOW_SIGNAL, sigResponse.targetPos(),
                            disengaging ? "ally_warning" : "ally_signal", Origin.NEAR_SIGNAL);
                }
            }
        }

        // On a starved server a revoked objective must not hold the last offensive goal.
        if (publisher != null && AiSchedulerBudget.isOverBudget(seat.seatIndex(), gameTime)) {
            // A skipped team election need not abandon an already visible
            // last hit. Check the current local frame and retain the deadline.
            if (self.role() != AiHeroPool.Role.SUPPORT && seat.difficulty() != AiDifficulty.EASY) {
                var finish = finishVisible(obs, gameTime);
                if (finish != null) return finish;
            }
            clearCommitment();
            var next = AiTeamCoordinator.nextEnemyStructure(obs, myFaction);
            return new Plan(Directive.HOLD_MID_LANE, approachAlongLane(obs, midLaneAnchor(obs, next)), "await_plan");
        }
        // Defense already used this seat's own alarm above. An older team call must not
        // override the local all-clear or send the seat back to an abandoned objective.
        var revision = AiTeamCoordinator.decision(obs, seat, gameTime);
        if (revision.plan().call() != AiTeamCoordinator.PlayCall.DEFEND_BASE
                || "covered_defense".equals(revision.plan().focusReason())
                && self.playerId().equals(revision.plan().junglerId())) adopted = revision;
        var teamPlan = adopted.plan();
        boolean opening = AiTeamCoordinator.openingCampWindow(obs);
        boolean laneSupport = self.role() == AiHeroPool.Role.SUPPORT;
        // An explicit signal can still send a support to help. Once it expires, return
        // before the usual near-kill, pre-spawn and adjacent-camp commitments take over.
        boolean reassigned = teamPlan.junglerId() != null && !self.playerId().equals(teamPlan.junglerId());
        if (committedGoal != null && (laneSupport || reassigned)) clearCommitment();

        // Only use the approach to mid before spawn, with a separate
        // player covering the lane. Do not acquire a second farm commitment.
        crossing = null;
        if (committedGoal == null && !laneSupport && seat != null && seat.difficulty() != AiDifficulty.EASY
                && gameTime >= campRetryTick && !returningFromCamp) {
            var entrance = AiWingRotation.openingCrossing(obs, teamPlan, gameTime);
            if (entrance != null) {
                crossing = entrance.spawnPointId();
                return new Plan(Directive.CLEAR_WING_CAMP, entrance.pos(), "opening_crossing");
            }
        }

        // With two seats outside mid before spawn, screen their return
        // from the near bend. Avoid starting a solo fight across the plaza.
        if (teamPlan.junglerId() != null && !self.playerId().equals(teamPlan.junglerId())
                && !obs.scouting().brushes().isEmpty() && committedGoal == null
                && obs.arena().matchElapsedTicks() < obs.arena().tempo().firstWaveTicks()
                && hasNoCloseEnemy(obs, self.pos(), 18) && !teamPlan.shouldCommitAllIn()) {
            for (var ally : obs.allies()) {
                if (!ally.alive() || ally.id().equals(teamPlan.junglerId()) || ally.hpRatio() < .6
                        || !AiWingRotation.onWing(obs, ally.pos())) continue;
                var near = AiWingRotation.screenEntrance(obs, ally.pos());
                if (near != null) return new Plan(Directive.HOLD_MID_LANE, near, "screen_entrance");
            }
        }

        // 3. Won teamfight / respawn-window evaluation!
        int aliveEnemies = obs.arena().aliveEnemyHeroCount();
        int minEnemyRespawn = obs.arena().minEnemyRespawnTicks();
        float teamAvgHp = averageAliveTeamHp(obs);

        // Enemy respawning soon (<= 7s) while team is battered (<35% HP) -> pull back cleanly!
        if (aliveEnemies == 0 && minEnemyRespawn > 0
                && minEnemyRespawn <= RETREAT_MAX_ENEMY_RESPAWN_TICKS
                && teamAvgHp < 0.35f && !recoveredInField(obs)) {
            clearCommitment();
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), "enemy_respawning_low_hp");
        }

        // If there is no wave under the structure yet, clear the blocking wave or escort
        // our own. Waiting by the tower while enemy minions kill the escort loses the window.
        AiObservation.ObjectiveView nextEnemyStruct = AiTeamCoordinator.nextEnemyStructure(obs, myFaction);
        boolean escorted = nextEnemyStruct != null && AiTerritorySafety.hasSiegeEscort(obs, nextEnemyStruct);
        boolean uncollectedWave = AiTeamCoordinator.hasUncollectedLaneWave(obs, myFaction);
        boolean outerPressure = AiTeamCoordinator.isOwnOuterPressured(obs, myFaction);
        // A lane change or distant scouting request shouldn't waste a near kill.
        // Never delay a real siege, a contested crab or a team emergency.
        if (committedGoal != null && !escorted && !outerPressure && !obs.scouting().brushes().isEmpty()
                && seat != null && seat.difficulty() != AiDifficulty.EASY
                && teamPlan.call() != AiTeamCoordinator.PlayCall.TEAM_CRAB
                && teamPlan.call() != AiTeamCoordinator.PlayCall.STEAL_CRAB
                && teamPlan.call() != AiTeamCoordinator.PlayCall.INVADE_CAMP
                && teamPlan.call() != AiTeamCoordinator.PlayCall.SHUTDOWN_COLLAPSE
                && teamPlan.call() != AiTeamCoordinator.PlayCall.WIN_SIEGE_CRYSTAL) {
            var finish = finishVisible(obs, gameTime);
            if (finish != null) return finish;
        }
        boolean push = (aliveEnemies <= 1 && minEnemyRespawn >= PUSH_MIN_ENEMY_RESPAWN_TICKS)
                || (escorted && aliveEnemies == 0)
                || teamPlan.call() == AiTeamCoordinator.PlayCall.WIN_SIEGE_CRYSTAL
                || teamPlan.call() == AiTeamCoordinator.PlayCall.WIN_SIEGE_TOWER;
        if (push && FieldTrial.ROTATIONS && !escorted && aliveEnemies>=2 && !outerPressure
                && self.playerId().equals(teamPlan.junglerId()) && "escort_pending".equals(teamPlan.focusReason())
                && !AiWingRotation.mustReturn(obs,teamPlan.junglerCampPos())) push = false;
        boolean window = (push || escorted) && nextEnemyStruct != null
                && AiArrival.siege(obs, nextEnemyStruct, gameTime);
        // A melee seat already chipping a covered objective should not leave for
        // a distant scout rotation just because the second attacker is absent.
        boolean localSiege = escorted && !self.role().isRanged() && self.hpRatio() >= .55
                && !outerPressure && self.pos().distanceToSqr(nextEnemyStruct.pos()) <= 10 * 10;
        boolean dispatch = teamPlan.call() == AiTeamCoordinator.PlayCall.INVADE_CAMP;
        if ((push || localSiege) && window && (!dispatch || escorted)) {
            // A brief local tower window can end before the island scout even crosses
            // the bridge back. Finish the approach if already much nearer to the crab.
            // A base alarm, a won fight and an opportunity to end always take priority.
            if (lastPlan.directive() == Directive.CONTEST_CRAB && !outerPressure
                    && !nextEnemyStruct.isCrystal() && aliveEnemies >= 2 && self.hpRatio() >= .55f
                    && self.pos().distanceToSqr(nextEnemyStruct.pos()) > 55 * 55 && isRoamer(obs)) {
                Plan scout = crabRotation(obs, seat, teamPlan, uncollectedWave, false, gameTime);
                if (scout != null && self.pos().distanceTo(scout.goal()) + 20 < self.pos().distanceTo(nextEnemyStruct.pos())) {
                    return scout;
                }
            }
            clearCommitment();
            Directive dir = nextEnemyStruct.isCrystal() ? Directive.PUSH_CRYSTAL : Directive.PUSH_TOWER;
            Vec3 siegeSpot = escorted ? computeSiegeStandPoint(obs, nextEnemyStruct, seat)
                    : laneFrontPosition(obs, nextEnemyStruct, seat);
            return new Plan(dir, approachAlongLane(obs, siegeSpot), escorted ? "wave_siege" : "clear_for_push");
        }

        // A raid is leased by the team, not by the ordinary paired-camp commitment.
        // Never continue to a second enemy camp on the strength of a stale assignment.
        if (dispatch) {
            clearCommitment();
            if (self.playerId().equals(teamPlan.junglerId())) {
                if (AiInvasion.scouting(teamPlan)) {
                    return new Plan(Directive.HOLD_MID_LANE, teamPlan.junglerCampPos(), teamPlan.focusReason());
                }
                return new Plan(Directive.CLEAR_WING_CAMP, teamPlan.junglerCampPos(), teamPlan.focusReason());
            }
            if (self.playerId().equals(teamPlan.flankerId())) {
                var cover = ambush.plan(obs, memory, seat, teamPlan, gameTime);
                if (cover != null) return cover;
            }
            return new Plan(Directive.HOLD_MID_LANE, approachAlongLane(obs, laneFrontPosition(obs, nextEnemyStruct, seat)),
                    "cover_invasion");
        }
        if (wasAway && distanceToLane(obs, self.pos()) >= 12) {
            disengaging = true;
            return new Plan(Directive.HOLD_MID_LANE, midLaneAnchor(obs, nextEnemyStruct), "leave_invasion");
        }

        // An expired attack window is still a good reason to approach the wave. Stage outside
        // the ring, otherwise laneFrontPosition silently turns a lane order back into a dive.
        if (escorted && !window && !uncollectedWave
                && !(committedGoal != null && self.pos().distanceToSqr(committedGoal) < 14 * 14
                    && !AiWingRotation.mustReturn(obs, committedGoal))) {
            adopted = AiTeamOrders.Revision.NONE;
            clearCommitment();
            Vec3 near = behindWave(obs, nextEnemyStruct.pos(), AiTerritorySafety.effectiveDefenseRange(nextEnemyStruct) + 3);
            return new Plan(Directive.HOLD_MID_LANE, approachAlongLane(obs, applyFormationSpread(obs, near, seat, 2)),
                    "stage_next_wave");
        }

        // 4. Keep someone on a crashing wave. Pressure on high ground already took priority.
        var joint = jointCrab(obs, seat, gameTime, null);
        if (joint != null) return joint;
        boolean rotation = self.playerId().equals(teamPlan.junglerId()) && teamPlan.junglerCampPos() != null
                && obs.arena().matchElapsedTicks() > obs.arena().tempo().firstWaveTicks();
        // An unscouted marker stops accepting new assignments within 9 blocks.
        // Its current scout must still round the corner while both defenders cover.
        boolean finishingTrip = committedGoal != null && !obs.scouting().brushes().isEmpty()
                && !AiWingRotation.mustReturn(obs, committedGoal);
        if (outerPressure && !rotation && !finishingTrip && (isLaneAnchor(obs) || !hasOtherAllyNearWave(obs))) {
            return new Plan(Directive.HOLD_MID_LANE, approachAlongLane(obs, laneFrontPosition(obs, nextEnemyStruct, seat)),
                    "catch_crashing_wave");
        }
        // A fogged crab marker is a scouting destination. A live crab or an
        // actual contest still goes through the normal priority checks.
        Plan crab = finishingTrip && AiTeamCoordinator.findLiveRiftCrab(obs) == null
                ? null : crabRotation(obs, seat, teamPlan, uncollectedWave, outerPressure, gameTime);
        if (crab != null) return crab;

        // Usually finish a camp pair. Return sooner when a teammate actually needs help
        // or staying away from the wave would deepen an existing level deficit.
        Plan continuedCamp = continueCampCommitment(obs, teamPlan, gameTime);
        if (continuedCamp != null) {
            return continuedCamp;
        }

        // A short cut-off may replace our leg of a pincer. It must yield to all
        // earlier objectives, including a threatened lane and an active camp trip.
        if (!outerPressure && seat != null && memory != null
                && seat.difficulty() != AiDifficulty.EASY && !obs.scouting().brushes().isEmpty()) {
            var cover = ambush.plan(obs, memory, seat, teamPlan, gameTime);
            if (cover != null) return cover;
        }

        // 6. Coordinated Shutdown Pincer Collapse (HARD): only when no mid wave is being abandoned!
        if (!uncollectedWave && teamPlan.call() == AiTeamCoordinator.PlayCall.SHUTDOWN_COLLAPSE
                && teamPlan.primaryObjective() != null) {
            // If we are the designated opening jungler and the collapse is far away (>30b), finish opening camp first!
            boolean openingJungler = self.playerId().equals(teamPlan.junglerId())
                    && teamPlan.junglerCampPos() != null
                    && opening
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
        boolean openingTempo = opening && self.level() < 3;
        boolean noCloseFight = hasNoCloseEnemy(obs, self.pos(), openingTempo || rotation ? 15.0 : 24.0);
        boolean allyHoldingMid = hasOtherAllyNearWave(obs);
        // A timer alone can expire before a long garden return rounds the last wall.
        boolean canRotate = !returningFromCamp && !laneSupport && gameTime >= campRetryTick && (!outerPressure || rotation) && noCloseFight
                && lastPlan.directive() != Directive.CLEAR_WING_CAMP;
        if (canRotate && self.playerId().equals(teamPlan.junglerId()) && teamPlan.junglerCampPos() != null
                && self.hpRatio() >= 0.52f
                && (!rotation || !AiWingRotation.mustReturn(obs, teamPlan.junglerCampPos()))
                && (openingTempo || rotation || !uncollectedWave || allyHoldingMid
                        || self.pos().distanceToSqr(teamPlan.junglerCampPos()) <= 400.0)) {
            return commitCamp(teamPlan.junglerCampId(), teamPlan.junglerCampPos(),
                    teamPlan.junglerCampSpawnTick(), gameTime,
                    openingTempo ? "opening_wing_camp_rotation" : "team_tempo_wing_farm");
        }
        // Simple rosters may send one healthy player to a marked pair. Mixed teams
        // leave this duty to the coordinated tier instead of opening a second trip.
        if (canRotate && seat != null && seat.difficulty() == AiDifficulty.EASY
                && (!obs.scouting().brushes().isEmpty() || isRoamer(obs))
                && (self.level() >= 3 || !obs.scouting().brushes().isEmpty()
                    && obs.arena().matchElapsedTicks() < obs.arena().tempo().firstWaveTicks())
                && self.hpRatio() >= 0.60f
                && !anyAllyInjuredInLane(obs) && (!uncollectedWave || allyHoldingMid)) {
            boolean tactical = !obs.scouting().brushes().isEmpty();
            AiObservation.CampView wingCamp = tactical ? AiWingRotation.simpleTrip(obs, gameTime)
                    : AiTeamCoordinator.findBestOwnSideCamp(obs, myFaction, self.pos(), self.level(), gameTime, false);
            if (wingCamp != null && (tactical || self.pos().distanceToSqr(wingCamp.pos()) <= 28 * 28)) {
                return commitCamp(wingCamp.spawnPointId(), wingCamp.pos(),
                        wingCamp.respawnAtTick(), gameTime, "elastic_wing_farm");
            }
        }

        // Keep formation when regrouping. A single waypoint for three players causes
        // sustained body collisions and gives the opponent a free area attack.
        if (teamPlan.call() == AiTeamCoordinator.PlayCall.REGROUP_STAGING && teamPlan.primaryObjective() != null) {
            Vec3 meetup = applyFormationSpread(obs, teamPlan.primaryObjective(), seat, 3.2);
            return new Plan(Directive.SCREEN_ALLY, meetup, "team_regroup");
        }
        if (!uncollectedWave) {
            Vec3 stagingPoint = computeGoalStagingPoint(obs);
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
        if (!uncollectedWave && seat != null && seat.difficulty() != AiDifficulty.EASY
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
            boolean midNeedsEmergencyCover = outerPressure
                    || (uncollectedWave && !hasOtherAllyNearWave(obs));
            if (!midNeedsEmergencyCover) {
                AiObservation.AllyHeroView anchor = selectDynamicSupportAnchor(obs, teamPlan, gameTime);
                if (anchor != null) {
                    Vec3 supportPos = computeSupportTriangulatedSpot(obs, anchor, seat);
                    if (supportPos != null && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, supportPos)) {
                        return new Plan(Directive.SCREEN_ALLY, opening ? approachAlongLane(obs, supportPos) : supportPos,
                                "dynamic_support_anchor");
                    }
                }
            }
        }

        // 11. Default: actively farm enemy lane wave (soak/last-hit XP & gold!) or escort wave into enemy structure!
        Vec3 laneFront = laneFrontPosition(obs, nextEnemyStruct, seat);
        return new Plan(Directive.HOLD_MID_LANE, approachAlongLane(obs, laneFront),
                nextEnemyStruct != null ? "lane_pressure" : "push_crystal");
    }

    /** A location ping can name a visible camp, but never creates a visible unit. */
    private Plan signalledObjective(AiObservation obs, MatchSeat seat, Vec3 point, long now) {
        var next = AiTeamCoordinator.nextEnemyStructure(obs, obs.self().faction());
        if (next != null && point.distanceToSqr(next.pos()) < 8 * 8
                && AiTerritorySafety.hasSiegeEscort(obs, next)) {
            return new Plan(next.isCrystal() ? Directive.PUSH_CRYSTAL : Directive.PUSH_TOWER,
                    computeSiegeStandPoint(obs, next, seat), "signalled_siege");
        }
        AiObservation.CampView marked = null;
        double closest = 7 * 7;
        for (var camp : obs.camps()) {
            double d2 = camp.pos().distanceToSqr(point);
            if (!camp.alive() || d2 >= closest || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, camp.pos())
                    || AiTerritorySafety.isInEnemyDefenseDanger(obs, camp.pos())) continue;
            marked = camp;
            closest = d2;
        }
        if (marked == null) return null;
        if (!marked.riftCrab()) {
            return commitCamp(marked.spawnPointId(), marked.pos(), -1L, now, "signalled_camp");
        }
        rememberCrab(marked, now);
        if (lastPlan.directive() != Directive.CONTEST_CRAB) {
            crabProgressTick = now;
            bestCrabDistance = obs.self().pos().distanceTo(marked.pos());
            lowestCrabHealth = marked.health();
        }
        return new Plan(Directive.CONTEST_CRAB, computeCrabContestSpot(obs, marked, seat), "signalled_crab");
    }

    private void rememberCrab(AiObservation.CampView crab, long now) {
        if (crab.alive()) {
            lastSeenCrab = crab;
            crabSeenAt = now;
        } else if (!crab.unscouted()) {
            lastSeenCrab = null;
        }
    }

    /** Two consecutive losses on the same observed spawn. Fog, healing or a single burst
     * invalidates the estimate. Only use it to decline a late solo rotation. */
    private void observeCrabPace(AiObservation obs) {
        var seen = AiTeamCoordinator.findLiveRiftCrab(obs);
        long elapsed = obs.tick() - crabSampleTick;
        if (seen == null || crabSample == null || seen.entityId() == null
                || !seen.entityId().equals(crabSample.entityId()) || elapsed < 0 || elapsed > 30
                || seen.health() > crabSample.health()) {
            lastCrabLoss = sustainedCrabLoss = 0;
        } else if (elapsed < 6) {
            return;
        } else {
            double loss = (crabSample.health() - seen.health()) / elapsed;
            sustainedCrabLoss = Math.min(loss, lastCrabLoss);
            lastCrabLoss = loss;
        }
        crabSample = seen;
        crabSampleTick = obs.tick();
    }

    /** A local rally on an ongoing attempt means help finish. Don't send a second
     * defender back across the bridges for a wave a teammate is already clearing. */
    private Plan jointCrab(AiObservation obs, MatchSeat seat, long now, Vec3 rally) {
        if (lastPlan.directive() != Directive.CONTEST_CRAB || obs.self().hpRatio() < .50f
                || obs.arena().hasRiftSiegeBuff() || lastSeenCrab == null) return null;
        var crab = AiTeamCoordinator.findLiveRiftCrab(obs);
        if (crab == null || crab.entityId() == null || !crab.entityId().equals(lastSeenCrab.entityId())
                || crab.health() >= crab.maxHealth() || obs.self().pos().distanceToSqr(crab.pos()) > 15 * 15
                || rally != null && rally.distanceToSqr(crab.pos()) > 8 * 8
                || AiTeamCoordinator.countNearbyActiveEnemies(obs, crab.pos(), 22) != 0
                || !hasNoCloseEnemy(obs, obs.self().pos(), 15)
                || obs.nearDanger(obs.self().pos(), .75)) return null;
        boolean joined = false, covered = false;
        var wave = frontMinion(obs);
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.immobilized() || ally.hpRatio() < .35f) continue;
            if (ally.pos().distanceToSqr(crab.pos()) <= 13 * 13) joined = true;
            if (wave != null && ally.pos().distanceToSqr(wave.pos()) <= 14 * 14) covered = true;
        }
        if (!joined || AiTeamCoordinator.isOwnOuterPressured(obs, obs.self().faction()) && !covered) return null;
        rememberCrab(crab, now);
        return commitCrab(obs, seat, crab, now, "joint_crab");
    }

    private Plan crabRotation(AiObservation obs, MatchSeat seat, AiTeamCoordinator.TeamPlan teamPlan,
            boolean uncollectedWave, boolean outerPressure, long now) {
        var self = obs.self();
        if (seat == null || now < crabRetryTick || self.hpRatio() < 0.42f || obs.arena().hasRiftSiegeBuff()) return null;
        AiObservation.CampView crab = null;
        for (var camp : obs.camps()) {
            if (camp.riftCrab()) {
                crab = camp;
                break;
            }
        }
        if (crab == null) return null;
        int opposition = AiTeamCoordinator.countNearbyActiveEnemies(obs, crab.pos(), 19);
        int window = AiArrival.crabWindow(crab, now, opposition);
        int arrival = AiArrival.crabTicks(obs, self.pos(), self.role(), crab.pos());
        if (crab.alive() && sustainedCrabLoss > 0 && arrival > AiArrival.TRADE
                && seat.difficulty() != AiDifficulty.EASY && crab.health() < .65 * crab.maxHealth()) {
            double remaining = crab.health() / sustainedCrabLoss - Math.max(0, now - obs.tick());
            int slack = seat.difficulty() == AiDifficulty.HARD ? 10 : 26;
            if (arrival > remaining + slack) return null;
        }
        if (arrival > window || opposition > 0 && AiArrival.crabReady(obs, crab.pos(), window) < opposition) return null;
        // Only the elected scout may begin a long unopposed trip. The other two seats can
        // join from nearby or keep their wave. Existing public spawn timing still gates departure.
        if (opposition == 0 && arrival > 15 * 20 && lastPlan.directive() != Directive.CONTEST_CRAB
                && !isRoamer(obs)) return null;
        rememberCrab(crab, now);
        boolean continuing = lastPlan.directive() == Directive.CONTEST_CRAB;
        boolean steal = teamPlan.call() == AiTeamCoordinator.PlayCall.STEAL_CRAB;
        double distance = self.pos().distanceTo(crab.pos());
        if (isLaneAnchor(obs)) {
            if (!continuing && opposition == 0 && crab.alive() && !isRoamer(obs)
                    && AiArrival.crabReady(obs, crab.pos(), window) >= 3) return null;
            if ((outerPressure || uncollectedWave) && (!continuing || distance > 25.0 || outerPressure)) return null;
            // Don't send the last wave clearer across both bridges for an uncontested
            // camp. A distant scout and a second teammate can already finish it.
            if (!continuing && !steal && distance > VisionSystem.PLAYER_VISION_RADIUS
                    && !isRoamer(obs) && obs.arena().aliveEnemyHeroCount() > 1) return null;
        }
        if (!crab.alive()) {
            // Crossing a bridge can briefly hide the island. Finish approaching the last
            // sighting, without granting combat permission against a hidden monster.
            if (crab.unscouted() && continuing && !outerPressure && lastSeenCrab != null
                    && now - crabSeenAt <= 40 && distance > 9) {
                return new Plan(Directive.CONTEST_CRAB, computeCrabContestSpot(obs, lastSeenCrab, seat),
                        "recheck_last_crab_sighting");
            }
            // Only one healthy roamer scouts the marked island. HARD anticipates the
            // public spawn timer by its travel time. NORMAL checks after the spawn.
            if (seat.difficulty() == AiDifficulty.EASY || !isRoamer(obs)
                    || self.level() < 3 || self.hpRatio() < 0.55f || outerPressure) return null;
            if (crab.unscouted() && distance < 9.0) return null;
            // A distant unknown island must not consume the same spare seat
            // twice. A live crab, enemy contact, or a scout already en route wins.
            if (crab.unscouted() && !continuing && opposition == 0
                    && distance > VisionSystem.PLAYER_VISION_RADIUS
                    && !obs.scouting().brushes().isEmpty()
                    && teamPlan.call() == AiTeamCoordinator.PlayCall.STANDARD_LANE
                    && teamPlan.junglerId() != null && teamPlan.junglerCampPos() != null
                    && (!self.playerId().equals(teamPlan.junglerId())
                        || now >= campRetryTick && self.pos().distanceTo(teamPlan.junglerCampPos()) < distance))
                return null;
            if (!continuing && (!hasNoCloseEnemy(obs, self.pos(), 18.0)
                    || (uncollectedWave && (behindInLevels(obs) || !hasOtherAllyNearWave(obs))))) return null;
            double travel = AiRouteEstimate.distance(obs, self.pos(), crab.pos(), 4);
            long advance = seat.difficulty() == AiDifficulty.HARD ? Math.min(400, (long) (travel * 3.4)) : 0;
            long wait = crab.unscouted()
                    ? obs.arena().tempo().firstSpawnTicks(MonsterType.CHERRY_RIFT_CRAB) - obs.arena().matchElapsedTicks()
                    : crab.respawnAtTick() - now;
            if (wait > advance + (continuing ? 80 : 0)) return null;
        } else if (seat.difficulty() == AiDifficulty.EASY) {
            if (distance > 34 || (!continuing && (self.hpRatio() < 0.58f || uncollectedWave))) return null;
        } else if (!steal && teamPlan.call() != AiTeamCoordinator.PlayCall.TEAM_CRAB) {
            // Personal sight reaches beyond the team rally radius. A scout crossing
            // that annulus should not reverse on the very tick the crab becomes visible.
            boolean scouting = isRoamer(obs) && self.hpRatio() >= .55f
                    && distance <= VisionSystem.PLAYER_VISION_RADIUS + 3
                    && hasNoCloseEnemy(obs, self.pos(), 15);
            if (!continuing || (distance > 24.0 && !scouting) || outerPressure) return null;
        }

        return commitCrab(obs, seat, crab, now,
                !crab.alive() ? "scout_crab" : steal ? "steal_crab" : "contest_crab");
    }

    private Plan commitCrab(AiObservation obs, MatchSeat seat, AiObservation.CampView crab, long now, String reason) {
        boolean continuing = lastPlan.directive() == Directive.CONTEST_CRAB;
        double distance = obs.self().pos().distanceTo(crab.pos());
        // When a fight on the bridge stalls, stop ordering an endless rotation. A
        // legitimate approach or a shrinking health bar keeps the commitment alive.
        if (!continuing || distance + 3.0 < bestCrabDistance) {
            bestCrabDistance = distance;
            crabProgressTick = now;
            if (!continuing) lowestCrabHealth = Float.POSITIVE_INFINITY;
        }
        if (crab.alive() && crab.health() < lowestCrabHealth) {
            lowestCrabHealth = crab.health();
            crabProgressTick = now;
        }
        if (now - crabProgressTick >= 15 * 20L) return null;
        return new Plan(Directive.CONTEST_CRAB, computeCrabContestSpot(obs, crab, seat), reason);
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
        if (obs.arena().matchElapsedTicks() > obs.arena().tempo().firstWaveTicks()
                && AiWingRotation.mustReturn(obs, committedGoal)) {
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
            // On tactical maps the rotation already budgets missed income
            // against the camp and rechecks both defenders at each decision.
            if (obs.scouting().brushes().isEmpty()
                    && obs.arena().matchElapsedTicks() >= obs.arena().tempo().firstWaveTicks()
                    && (behindInLevels(obs) || anyAllyInjuredInLane(obs))
                    && (target.unscouted() || self.pos().distanceToSqr(target.pos()) > 14 * 14
                        || target.health() > target.maxHealth() * 0.65f)
                    && hasNearbyWave(obs, 32.0)) {
                clearCommitment();
                return null;
            }
            // A short pass checks a blind entrance. Never replace the camp ID,
            // delay a shot at a nearby target or retry indefinitely at a corner.
            if ((target.unscouted() || target.alive()) && publisher != null && publisher.difficulty() != AiDifficulty.EASY
                    && obs.arena().matchElapsedTicks() > obs.arena().tempo().firstWaveTicks()
                    && (brushPassUntil < 0 || now < brushPassUntil)) {
                Vec3 entrance = AiBrushAmbush.campApproach(obs, target.pos());
                if (entrance != null) {
                    if (brushPassUntil < 0) brushPassUntil = now + 5 * 20;
                    return new Plan(Directive.CLEAR_WING_CAMP, entrance, "check_brush_entrance");
                }
                if (brushPassUntil >= 0) brushPassUntil = 0;
            }
            // First spawn may occur before arrival. Public map markers then become
            // unscouted until team vision reaches the camp, not evidence of a kill.
            if (target.unscouted()) {
                // The exterior of a wall can be inside melee approach distance.
                // Use the published marker until the scout reaches its side, then
                // allow the final personal observation to pass the delay queue.
                boolean tactical = !obs.scouting().brushes().isEmpty();
                double near = tactical ? 2.5 : 9;
                if (self.pos().distanceToSqr(target.pos()) > near * near) {
                    markerReachedAt = -1L;
                    return new Plan(Directive.CLEAR_WING_CAMP, target.pos(), "check_camp");
                }
                if (markerReachedAt < 0) markerReachedAt = now;
                if (tactical && obs.tick() <= markerReachedAt)
                    return new Plan(Directive.CLEAR_WING_CAMP, target.pos(), "observe_camp");
            }
            // AI observes the arena before monsters spawn on the same server tick.
            // At a known due time allow one second for the next delayed sighting.
            // An empty marker never gives the combat router an attackable target.
            if (target.unscouted() && committedExpectedSpawnTick > 0
                    && now >= committedExpectedSpawnTick && now - committedExpectedSpawnTick <= 20
                    && hasNoCloseEnemy(obs, self.pos(), 15)) {
                return new Plan(Directive.CLEAR_WING_CAMP, target.pos(), "check_due_camp");
            }
            if (target.alive()) {
                committedGoal = target.pos();
                committedExpectedSpawnTick = -1;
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
                Vec3 lookout = openingLookout(obs, now);
                if (lookout != null) return new Plan(Directive.CLEAR_WING_CAMP, lookout, "watch_camp_entrance");
                return new Plan(Directive.CLEAR_WING_CAMP, target.pos(), "committed_camp_prespawn");
            }
        }

        // A medium monster is a separate economic decision, even if its enclosure
        // is close to the small pair on the other side of a wall.
        // At most one companion per trip. A wall between the markers can hide
        // the second body. Walk to check it, never infer that it is alive.
        AiObservation.CampView partner = checkingPartner || target != null && AiTeamCoordinator.isHeavyCamp(target.typeId())
                ? null : findAdjacentPairedCamp(obs, target == null ? committedGoal : target.marker(), committedCampId, now);
        if (partner != null && self.hpRatio() >= 0.45f
                && (obs.scouting().brushes().isEmpty() || !AiWingRotation.mustReturn(obs, partner.pos())
                    || AiWingRotation.canFinish(obs, partner, true))) {
            return commitCamp(partner.spawnPointId(), partner.pos(), partner.respawnAtTick(), now, "committed_camp_chain");
        }
        clearCommitment();
        return null;
    }

    /** Use spare time on the first clear to watch the enemy approach once. Keep the
     * actual camp as the commitment and reserve 3.5 seconds to walk back before spawn. */
    private Vec3 openingLookout(AiObservation obs, long now) {
        if (obs.arena().matchElapsedTicks() >= obs.arena().tempo().firstWaveTicks()) return null;
        long remaining = committedExpectedSpawnTick - now;
        if (campLookout == null) {
            if (remaining <= 8 * 20 || obs.self().pos().distanceToSqr(committedGoal) > 4 * 4) return null;
            Vec3 enemyBase = obs.arena().enemyFountain();
            Vec3 ownBase = obs.arena().ownFountain();
            if (enemyBase == null || ownBase == null) return null;
            Vec3 approach = enemyBase.subtract(committedGoal).multiply(1, 0, 1).normalize();
            if (approach.lengthSqr() < .01) return null;
            Vec3 point = committedGoal.add(approach.scale(10));
            if (point.distanceToSqr(ownBase) >= point.distanceToSqr(enemyBase)
                    || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, point)
                    || AiTerritorySafety.isInsideEnemyDefenseRange(obs, point, 4)) return null;
            for (var ally : obs.allies()) {
                if (ally.alive() && ally.pos().distanceToSqr(point) < 10 * 10) return null;
            }
            campLookout = point;
            returnFromLookout = Math.min(now + 6 * 20, committedExpectedSpawnTick - 70);
        }
        if (now >= returnFromLookout || remaining <= 70) return null;
        var grid = AiArenaNavGrid.active();
        if (obs.self().hpRatio() < .75 || !obs.visibleHazards().isEmpty()
                || !hasNoCloseEnemy(obs, campLookout, 17) || !hasNoCloseEnemy(obs, committedGoal, 14)
                || AiArenaNavGrid.segmentHitsHostileBarrier(committedGoal, campLookout, obs, .55)
                || grid != null && (!grid.hasSweptClearLine(committedGoal, campLookout, obs, true, null, now)
                                || !grid.hasSweptClearLine(campLookout, committedGoal, obs, true, null, now))) {
            returnFromLookout = now;
            return null;
        }
        return campLookout;
    }

    private static AiObservation.CampView findTrackedCamp(AiObservation obs, String campId, Vec3 fallbackPos) {
        if (campId != null) {
            for (var c : obs.camps()) {
                if (campId.equals(c.spawnPointId())) return c;
            }
            return null; // A nearby sibling is a different spawn, not a moving copy of this one.
        }
        if (fallbackPos != null) {
            for (var c : obs.camps()) {
                if (!c.riftCrab() && c.pos().distanceToSqr(fallbackPos) <= 36.0) return c;
            }
        }
        return null;
    }

    private static AiObservation.CampView findAdjacentPairedCamp(
            AiObservation obs, Vec3 anchor, String clearedId, long now) {
        if (anchor == null) return null;
        AiObservation.CampView best = null;
        double bestDist2 = 16.0 * 16.0;
        for (var c : obs.camps()) {
            if (c.riftCrab()) continue;
            var type = MonsterType.byId(c.typeId());
            if (type == null || !type.isSmallMonster()) continue;
            if (AiTerritorySafety.isInEnemyFountainZone(obs, c.pos(), 4.0)
                    || AiTerritorySafety.isBehindFrontEnemyTower(obs, c.pos(), 4.0)) {
                continue;
            }
            boolean readySoon = c.alive() || c.unscouted() && !obs.scouting().brushes().isEmpty()
                    && !AiInvasion.enemySide(obs, c.marker()) && !obs.nearDanger(c.marker(), 1)
                    || (c.respawnAtTick() > 0L && c.respawnAtTick() >= now - 20L && c.respawnAtTick() - now <= 6 * 20L);
            if (!readySoon) continue;
            if (clearedId != null && clearedId.equals(c.spawnPointId())) continue;
            // The first monster may have followed us all the way to its neighbour.
            // Pair by public spawns, but validate the actual path from the player.
            double d2 = c.marker().distanceToSqr(anchor);
            if ((clearedId != null || d2 > 4.0) && d2 < bestDist2
                    && AiRouteEstimate.distance(obs, obs.self().pos(), c.pos(), 3) <= 22) {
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
            if (!ally.alive() || ally.crowdControlled()) continue;
            double reach = "yike".equals(ally.characterId()) ? YikeBasicAttack.RANGE - .2
                    : ally.role().isRanged() ? 12.0 : 3.3;
            if (ally.role().isDamageCarry() && ally.pos().distanceToSqr(enemyMinion.pos()) <= reach * reach) {
                return true;
            }
        }
        return false;
    }

    /** Meet the actual approach lane, not a fixed tile behind the crystal. */
    private static Plan interceptSiege(AiObservation obs, MatchSeat seat, AiObservation.ObjectiveView structure) {
        var self = obs.self();
        Vec3 center = structure.pos();
        // A distant defender must return to the structure itself first. The wave can
        // move substantially during a recall, so choose the intercept only on approach.
        Vec3 home = obs.arena().ownCrystal() != null ? obs.arena().ownCrystal() : center;
        if (self.pos().distanceToSqr(home) > 36 * 36 && self.pos().distanceToSqr(center) > 36 * 36) {
            return new Plan(Directive.DEFEND_BASE, center, "return_to_base");
        }
        Vec3 cover = AiDefense.towerCover(obs, structure);
        if (cover != null) return new Plan(Directive.DEFEND_BASE, cover, "defend_tower_cover");
        Vec3 wave = null, attacker = null;
        double waveD2 = 24 * 24, heroD2 = 27 * 27;
        for (var unit : obs.objectives()) {
            if (unit.faction() == self.faction() || !unit.isMinion() || unit.health() <= 0) continue;
            double d2 = unit.pos().distanceToSqr(center);
            if (d2 < waveD2) {
                waveD2 = d2;
                wave = unit.pos();
            }
        }
        for (var hero : obs.visibleEnemies()) {
            double d2 = hero.pos().distanceToSqr(center);
            if (d2 < heroD2) {
                heroD2 = d2;
                attacker = hero.pos();
            }
        }
        for (var cue : obs.enemyCues()) {
            if (!cue.alive() || !cue.visibleToTeam()) continue;
            double d2 = cue.pos().distanceToSqr(center);
            if (d2 < heroD2) {
                heroD2 = d2;
                attacker = cue.pos();
            }
        }
        int defenders = self.hpRatio() >= .5 ? 1 : 0;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.hpRatio() >= .5 && !ally.crowdControlled()
                    && ally.pos().distanceToSqr(center) <= 22 * 22) defenders++;
        }
        int invaders = AiTeamCoordinator.countNearbyActiveEnemies(obs, center, 27);
        boolean backed = self.hpRatio() >= .60 && defenders > invaders;
        boolean outnumbered = defenders < invaders || self.hpRatio() < .5;
        // Clear an escort first unless a hero has already dived past the wave.
        boolean clear = wave != null && (heroD2 > 7 * 7 || waveD2 <= heroD2);
        Vec3 target = clear ? wave : attacker;
        Vec3 dir = target == null ? AiTerritorySafety.laneAxisToEnemy(obs)
                : target.subtract(center).multiply(1, 0, 1).normalize();
        if (dir == null || dir.lengthSqr() < .01) dir = AiTerritorySafety.laneAxisToEnemy(obs);
        if (dir == null) return new Plan(Directive.DEFEND_BASE, center, "base_alarm");
        double range = "yike".equals(self.characterId()) ? YikeBasicAttack.RANGE - 1.5
                : self.role().isRanged() ? (self.role() == AiHeroPool.Role.RANGED_DPS ? 12 : 10)
                : clear ? 1.7 : backed ? 2.5 : 6.5;
        double cap = outnumbered ? 7.5 : backed ? 15 : 11;
        double advance = target == null ? 4 : Math.clamp(target.subtract(center).horizontalDistance() - range, 2.5, cap);
        Vec3 goal = center.add(dir.scale(advance));
        if (target != null && !self.role().isRanged()) {
            // The approach lane is below the crystal. Do not aim a ground
            // interception at the height of the crystal's raised foundation.
            goal = new Vec3(goal.x, target.y, goal.z);
        }
        return new Plan(Directive.DEFEND_BASE, applyFormationSpread(obs, goal, seat, self.role().isRanged() ? 2.2 : 1.0),
                clear ? "defend_wave" : backed ? "defend_counter" : "defend_cover");
    }

    /** Losing health on a friendly structure is public even if its attacker disappears.
     * Remember the alarm briefly, never the hidden attacker's position. */
    private AiObservation.ObjectiveView threatenedBase(AiObservation obs, long now, MatchSeat seat) {
        var visible = AiTeamCoordinator.findThreatenedBase(obs, obs.self().faction());
        // At the edge of team sight the same wave can flicker in and out as a
        // defender crosses a ridge. Keep only the public tower, never the units.
        if (visible != null && visible.isTower() && AiTeamCoordinator.waveAtTower(obs, visible)) {
            waveTower = visible.id();
            waveAlarmUntil = now + 28;
        }
        AiObservation.ObjectiveView recent = null;
        AiObservation.ObjectiveView approach = null;
        for (var obj : obs.objectives()) {
            if (obj.faction() != obs.self().faction()) continue;
            if (!obj.isCrystal() && !(obj.isTower() && obj.tier() >= 2)) continue;
            Float prior = buildingHealth.put(obj.id(), obj.health());
            if (prior != null && obj.health() < prior) {
                lastHitStructure = obj.id();
                structureAlarmUntil = now + 60;
            }
            if (obj.id().equals(lastHitStructure) && now < structureAlarmUntil) recent = obj;
            if (obj.id().equals(waveTower) && obj.health() > 0 && now < waveAlarmUntil
                    && obj.pos().distanceToSqr(obs.self().pos()) > 22 * 22) approach = obj;
        }
        if (approach == null) waveTower = null;
        if (recent == null && visible != null && seat != null
                && AiTeamCoordinator.coveredProbe(obs, visible, obs.self().playerId())) {
            var plan = AiTeamCoordinator.decision(obs, seat, now).plan();
            if (!returningFromCamp && (committedGoal != null || now >= campRetryTick)
                    && obs.self().playerId().equals(plan.junglerId()) && "covered_defense".equals(plan.focusReason()))
                return null;
        }
        return visible != null ? visible : recent != null ? recent : approach;
    }

    @Override public boolean stopRecall(AiObservation obs) {
        return !rescue && !isDefendingBase() && recoveredInField(obs);
    }

    /** The pad has its own exit threshold. In the field, a short-lived shield
     * helps a wounded hero stay with the team but cannot replace a full heal. */
    private static boolean recoveredInField(AiObservation obs) {
        var self = obs.self();
        if (self.inOwnFountain() || self.pos().distanceTo(obs.arena().ownFountain()) <= NEAR_FOUNTAIN_COMMIT_RADIUS
                || self.hpRatio() < .50f || self.isCrowdControlled()) return false;
        boolean support = false;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.pos().distanceToSqr(self.pos()) < 24 * 24) { support = true; break; }
        }
        boolean contested = !hasNoCloseEnemy(obs, self.pos(), 16) || obs.nearDanger(self.pos(), 2);
        boolean urgent = support && contested;
        for (var unit : obs.objectives()) {
            if (unit.isMinion() && unit.health() > 0 && unit.faction() != self.faction()
                    && unit.pos().distanceToSqr(self.pos()) <= 16 * 16) urgent = true;
        }
        for (var camp : obs.camps()) {
            if (camp.riftCrab() && camp.alive() && support && camp.pos().distanceToSqr(self.pos()) < 24 * 24) urgent = true;
        }
        float effective = self.hpRatio() + Math.min(.16f, self.shield() / Math.max(1, self.maxHealth()));
        if (effective < (contested && !support ? .78f : urgent ? .60f : .68f)) return false;
        if (!self.hasManaPill() && self.manaRatio() < (urgent ? .16f : .28f)) return false;
        boolean restock = !self.hasHealingPill() && self.hpRatio() < .65f
                && self.gold() >= TacticalSupplySystem.supplyPrice("blood_pill");
        return urgent || !restock;
    }

    /** Finish healing after a retreat, but answer a base emergency as soon as combat-ready. */
    private void updateRecoveryLatch(AiObservation obs, boolean baseEmergency) {
        var self = obs.self();
        if (!self.alive()) {
            recoveringToFountain = false;
            return;
        }
        // A healthy survivor can still be on a short deadline to save the hero.
        if (rescue) {
            recoveringToFountain = true;
            return;
        }
        double distToFountain = self.pos().distanceTo(obs.arena().ownFountain());
        if (baseEmergency && self.hpRatio() >= 0.45f) {
            recoveringToFountain = false;
            return;
        }

        if (recoveringToFountain) {
            boolean manaHealthy = self.maxMana() <= 1f || self.manaRatio() >= RECOVERY_EXIT_MANA;
            if ((self.hpRatio() >= RECOVERY_EXIT_HP && manaHealthy) || recoveredInField(obs)) {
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
        if (!baseEmergency && criticallyLow(obs)) {
            recoveringToFountain = true;
        }
    }

    /** Compare the trip to the threatened structure with channeling plus the walk out of base. */
    public static boolean shouldRecallNow(AiObservation obs, Plan plan) {
        if (obs == null || plan == null || obs.self().inOwnFountain()) return false;
        if (obs.self().pos().distanceTo(obs.arena().ownFountain()) <= 30.0
                || obs.self().dashing() || obs.self().casting()) return false;
        if (AiTerritorySafety.isInsideEnemyDefenseRange(obs, obs.self().pos(), 0)) return false;
        // A wounded monster may still be chasing us. Run clear before braking for
        // a five-second channel; we know its observed health, not its threat table.
        if (plan.directive() == Directive.RECALL_SAFETY) {
            if (!"hero_rescue".equals(plan.reason()) && recoveredInField(obs)) return false;
            for (var camp : obs.camps()) {
                if (!camp.alive() || camp.health() >= camp.maxHealth()) continue;
                double radius = camp.riftCrab() ? 18 : 10;
                if (obs.self().pos().distanceToSqr(camp.pos()) <= radius * radius) return false;
            }
        }
        if (plan.directive() == Directive.DEFEND_BASE) {
            Vec3 goal = plan.goal() == null ? obs.arena().ownCrystal() : plan.goal();
            if (goal == null || obs.self().pos().distanceTo(goal)
                    <= obs.arena().ownFountain().distanceTo(goal) + RecallSystem.durationTicks() * 0.28) return false;
        }
        float hpCut = obs.self().role().isFrontline() ? 0.26f : 0.30f;
        boolean wounded = obs.self().hpRatio() < hpCut && !obs.self().hasHealingPill() && !healingSafely(obs);
        boolean manaHero = "hanze".equals(obs.self().characterId())
                || "qingluo".equals(obs.self().characterId())
                || "tianxing".equals(obs.self().characterId());
        boolean depleted = manaHero && !obs.self().hasManaPill() && obs.self().manaRatio() < .10f && obs.self().hpRatio() < .65f;
        return (plan.directive() == Directive.DEFEND_BASE || plan.directive() == Directive.RECALL_SAFETY
                || wounded || depleted) && !AiDefense.unsafeRecall(obs, RecallSystem.durationTicks());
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

    private static boolean behindInLevels(AiObservation obs) {
        int threshold = obs.self().level() + 2;
        for (var ally : obs.allies()) if (ally.level() >= threshold) return true;
        return false;
    }

    private static boolean hasNearbyWave(AiObservation obs, double radius) {
        for (var obj : obs.objectives()) {
            if (obj.isMinion() && obj.faction() != obs.self().faction()
                    && obj.pos().distanceToSqr(obs.self().pos()) <= radius * radius
                    && !isInsideUnescortedEnemyTower(obs, obj.pos())) return true;
        }
        return false;
    }

    private static Vec3 computeGoalStagingPoint(AiObservation obs) {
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

    private boolean isRoamer(AiObservation obs) {
        if (publisher == null || publisher.difficulty() == AiDifficulty.EASY) return AiTeamCoordinator.isRoamer(obs);
        return obs.self().playerId().equals(adopted.scout());
    }

    /** Keep one reliable wave clearer in lane while teammates rotate. */
    private boolean isLaneAnchor(AiObservation obs) {
        if (adopted.laneAnchor() != null) return obs.self().playerId().equals(adopted.laneAnchor());
        int rank = laneRank(obs.self().role());
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() < 0.35f) continue;
            int allyRank = laneRank(ally.role());
            if (allyRank < rank || (allyRank == rank && ally.id().compareTo(obs.self().playerId()) < 0)) return false;
        }
        return true;
    }

    static int laneRank(AiHeroPool.Role role) {
        return switch (role) {
            case RANGED_DPS -> 0;
            case MAGE -> 1;
            case VANGUARD -> 2;
            case BRUISER -> 3;
            case SUPPORT -> 4;
            case ASSASSIN -> 5;
        };
    }

    static AiObservation.ObjectiveView frontMinion(AiObservation obs) {
        var self = obs.self();
        Vec3 ownFountain = obs.arena().ownFountain();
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
        return bestEnemyMinion;
    }

    private static Vec3 laneFrontPosition(AiObservation obs, AiObservation.ObjectiveView targetStruct, MatchSeat seat) {
        var self = obs.self();
        Vec3 ownFountain = obs.arena().ownFountain();
        boolean ranged = self.role().isRanged();

        var bestEnemyMinion = frontMinion(obs);
        if (bestEnemyMinion != null) {
            // An underlevelled player can share income behind a contested wave.
            boolean exposed = seat != null && seat.difficulty() != AiDifficulty.EASY
                    && behindInLevels(obs) && !hasNoCloseEnemy(obs, bestEnemyMinion.pos(), 15);
            // An executable minion does not grant a safe gap closer.
            double reach = ranged ? 10 : 3;
            boolean inReach = bestEnemyMinion.lastHit() && self.pos().distanceToSqr(bestEnemyMinion.pos()) <= reach * reach;
            double standOff = AiLaneEconomy.spacing(obs, exposed && !inReach);
            Vec3 base = behindWave(obs, bestEnemyMinion.pos(), standOff);
            return applyFormationSpread(obs, base, seat, ranged ? 3.4 : exposed ? 2.2 : 1.1);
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
                Vec3 escort = behindWave(obs, frontAllyMinion.pos(), behind);
                if (!isInsideUnescortedEnemyTower(obs, escort)
                        && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, escort)) {
                    return ranged ? applyFormationSpread(obs, escort, seat, 3.2) : escort;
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
        boolean escorted = AiTerritorySafety.hasSiegeEscort(obs, struct)
                && !self.playerId().equals(struct.towerLockTarget());
        double defenseR = AiTerritorySafety.effectiveDefenseRange(struct);
        double standOff = escorted
                ? (ranged ? Math.min(10.5, Math.max(7.5, defenseR - 4.0)) : 2.8)
                : (defenseR + 2.2);
        // Artillery mode cannot shoot buildings. Leave room for formation spread and the raised pedestal.
        if (escorted && "yike".equals(self.characterId())) {
            standOff = Math.min(standOff, YikeBasicAttack.RANGE - 1.5);
        }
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
    private AiObservation.AllyHeroView selectDynamicSupportAnchor(AiObservation obs,
            AiTeamCoordinator.TeamPlan teamPlan, long now) {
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
            // A penalty still wins when the other teammate is in base. Do not follow
            // a routine jungle trip or stay at camp just because a teammate arrived.
            if (nearestEnemyToAlly > 16
                    && !ally.crowdControlled() && ally.hpRatio() >= .40f
                    && (ally.id().equals(teamPlan.junglerId()) || distanceToLane(obs, ally.pos()) > 12)) continue;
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
        Vec3 axis = laneHeading(obs, base);
        if (axis == null) axis = AiTerritorySafety.laneAxisToEnemy(obs);
        if (axis == null) return AiTerritorySafety.clampGoalToSafeTerritory(obs, base, false);
        Vec3 perp = new Vec3(-axis.z, 0, axis.x);
        double sign = switch (obs.self().role()) {
            case SUPPORT -> -1.15;
            case MAGE -> 0.85;
            case RANGED_DPS -> -0.85;
            case BRUISER -> -1.0;
            case ASSASSIN -> 1.0;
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

    /** Face the crab from the approach side. Most attacks test the shell, Jie tests the center. */
    private static Vec3 computeCrabContestSpot(
            AiObservation obs, AiObservation.CampView crab, MatchSeat seat) {
        if (obs == null || crab == null) return null;
        Vec3 crabPos = crab.pos();
        boolean ranged = obs.self().role().isRanged();
        boolean centerStrike = "jie".equals(obs.self().characterId());
        double standoff = centerStrike ? 3.18 : ranged ? 7.8 : 3.8;

        // Base the fan on the approach side, not the actor's current position. Adding
        // a lateral offset to the latter every poll sends the actor orbiting the crab.
        Vec3 toOwn = obs.arena().ownFountain().subtract(crabPos).multiply(1, 0, 1);
        Vec3 dir = toOwn.lengthSqr() > 1.0E-4 ? toOwn.normalize() : new Vec3(0, 0, -1);
        // A chasing crab moves the whole fan. Turn back towards the fixed
        // island marker before the formation itself can pull the crab out of range.
        if (crabPos.distanceToSqr(crab.marker()) > 6 * 6)
            dir = crab.marker().subtract(crabPos).multiply(1, 0, 1).normalize();
        if (centerStrike) {
            // The box is 5.45 wide. A diagonal approach can stop outside the 3.5 block slash.
            dir = Math.abs(dir.x) > Math.abs(dir.z) ? new Vec3(Math.signum(dir.x), 0, 0)
                    : new Vec3(0, 0, Math.signum(dir.z));
        }
        Vec3 perp = new Vec3(-dir.z, 0, dir.x);
        double angleSpread = switch (obs.self().role()) {
            case SUPPORT -> -3.4;
            case MAGE -> 2.8;
            case RANGED_DPS -> -2.6;
            default -> centerStrike ? .35 : (seat != null && (seat.seatIndex() & 1) == 0) ? 1.4 : -1.4;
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

    /** A partly loaded lane may have two known ends and a gap in between. Advance only
     * over the known component and leave a margin at the edge. Recheck at the normal cadence. */
    private static Vec3 reachableLanePoint(AiObservation obs, Vec3 mid) {
        var grid = AiArenaNavGrid.active();
        var lane = obs.arena().laneWaypoints();
        Vec3 here = obs.self().pos();
        LanePoint from = project(lane, here, 32);
        LanePoint to = project(lane, mid, 16);
        if (grid == null || from == null || to == null) return here;
        int steps = Math.clamp((int) Math.ceil(Math.abs(to.along - from.along) / 4), 1, 32);
        for (int i = 1; i < steps; ++i) {
            Vec3 point = pointAt(lane, to.along + (from.along - to.along) * i / steps);
            if (grid.tileClearanceAt(point) >= 6 && grid.isPointFineConnected(here, point)
                    && !AiTerritorySafety.isInsideEnemyDefenseRange(obs, point, 1.5)
                    && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, point)) return point;
        }
        return here;
    }

    private static Vec3 midLaneAnchor(AiObservation obs, AiObservation.ObjectiveView targetStruct) {
        Faction myFaction = obs.self().faction();
        AiObservation.ObjectiveView ownFront = obs.objectives().stream()
                .filter(o -> o.faction() == myFaction && (o.isTower() || o.isCrystal()))
                .min(Comparator.comparingInt(o -> o.isCrystal() ? 99 : o.tier()))
                .orElse(null);
        Vec3 ownAnchor = ownFront != null ? ownFront.pos() : obs.arena().ownCrystal();
        Vec3 enemyAnchor = targetStruct != null ? targetStruct.pos() : obs.arena().enemyCrystal();
        List<Vec3> lane = obs.arena().laneWaypoints();
        LanePoint a = project(lane, ownAnchor, 16);
        LanePoint b = project(lane, enemyAnchor, 16);
        Vec3 mid = a != null && b != null && b.along > a.along + 1
                ? pointAt(lane, (a.along + b.along) * .5) : ownAnchor.lerp(enemyAnchor, .5);
        if (isInsideUnescortedEnemyTower(obs, mid)) {
            Vec3 towardHome = obs.arena().ownFountain().subtract(mid).multiply(1, 0, 1);
            if (towardHome.lengthSqr() > 1.0E-4) {
                mid = mid.add(towardHome.normalize().scale(6.0));
            }
        }
        return AiTerritorySafety.clampGoalToSafeTerritory(obs, mid, false);
    }

    /** LaneSystem already orders the path from this team's base to the opposing base.
     * Use horizontal arc length: platform elevations should not change lane progress. */
    private record LanePoint(double along, Vec3 heading, double lateralSq) {}

    private static LanePoint project(List<Vec3> lane, Vec3 pos, double tolerance) {
        if (lane == null || pos == null) return null;
        double offset = 0, best = tolerance * tolerance, progress = -1;
        double unitX = 0, unitZ = 0;
        for (int i = 1; i < lane.size(); i++) {
            Vec3 a = lane.get(i - 1), b = lane.get(i);
            double dx = b.x - a.x, dz = b.z - a.z;
            double length = Math.sqrt(dx * dx + dz * dz);
            if (length < 1e-4) continue;
            double x = pos.x - a.x, z = pos.z - a.z;
            double t = Math.clamp((x * dx + z * dz) / length, 0, length);
            double lateralX = x - t * dx / length, lateralZ = z - t * dz / length;
            double distance = lateralX * lateralX + lateralZ * lateralZ;
            if (distance < best) {
                best = distance;
                progress = offset + t;
                unitX = dx / length;
                unitZ = dz / length;
            }
            offset += length;
        }
        return progress < 0 ? null : new LanePoint(progress, new Vec3(unitX, 0, unitZ), best);
    }

    static double distanceToLane(AiObservation obs, Vec3 position) {
        return distanceToLane(obs.arena().laneWaypoints(), position);
    }

    public static double distanceToLane(List<Vec3> path, Vec3 position) {
        LanePoint at = project(path, position, Double.POSITIVE_INFINITY);
        return at == null ? 0 : Math.sqrt(at.lateralSq);
    }

    private static Vec3 pointAt(List<Vec3> lane, double distance) {
        for (int i = 1; i < lane.size(); i++) {
            Vec3 a = lane.get(i - 1), b = lane.get(i);
            double length = b.subtract(a).horizontalDistance();
            if (length < 1e-4) continue;
            if (distance <= length) return a.lerp(b, Math.max(0, distance / length));
            distance -= length;
        }
        return lane.getLast();
    }

    static Vec3 laneHeading(AiObservation obs, Vec3 position) {
        LanePoint at = project(obs.arena().laneWaypoints(), position, 12);
        return at == null ? null : at.heading;
    }

    private static Vec3 behindWave(AiObservation obs, Vec3 unit, double distance) {
        Vec3 forward = laneHeading(obs, unit);
        if (forward == null) forward = unit.subtract(obs.arena().ownFountain()).multiply(1, 0, 1).normalize();
        return unit.subtract(forward.scale(distance));
    }

    /** Advance through bends on a long lane return instead of heading across the jungle.
     * Leave the exact endpoint and all short-range movement to the tactical/navigation layers. */
    private static Vec3 approachAlongLane(AiObservation obs, Vec3 end) {
        var lane = obs.arena().laneWaypoints();
        Vec3 from = obs.self().pos();
        if (lane == null || lane.size() < 3 || end == null || from.distanceToSqr(end) < 44 * 44) return end;
        LanePoint a = project(lane, from, from.distanceToSqr(obs.arena().ownFountain()) < 32 * 32 ? 32 : 14);
        LanePoint b = project(lane, end, 14);
        if (a == null || b == null || b.along < a.along + 45) return end;
        Vec3 step = pointAt(lane, a.along + 32);
        Vec3 line = end.subtract(from).multiply(1, 0, 1).normalize();
        Vec3 relative = step.subtract(from);
        double deviation = Math.abs(relative.x * line.z - relative.z * line.x);
        if (deviation < 6 || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, step)
                || isInsideUnescortedEnemyTower(obs, step)) return end;
        return step;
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
