package com.myriad.game.ai.engine;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.Myriad;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.lobby.RecallSystem;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Runs one seat from delayed, team-visible observations to legal movement and combat inputs. */
public final class AiTacticalBrain implements AiSeatController {
    private static final boolean TRACE_MATCH_SPIKES = Boolean.getBoolean("fabric-api.gametest")
            && "myriad:ai_full_match".equals(System.getProperty("fabric-api.gametest.filter"));
    private static final long SPIKE_NS = 40_000_000L;

    @FunctionalInterface
    public interface MacroAdvisor {
        Vec3 planGoal(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime);

        /** Only a frame that has completed this seat's own reaction delay can be published. */
        default void observe(AiObservation delayed, MatchSeat seat, long now) {}

        default boolean interrupt(AiObservation obs, long now) { return false; }

        /** The same revision as this seat's active movement goal. */
        default AiTeamCoordinator.TeamPlan teamPlan() { return AiTeamCoordinator.TeamPlan.EMPTY; }

        default boolean interact(AiObservation obs, ServerPlayer player, AiActionGateway actions, long now) {
            return false;
        }

        default boolean stopRecall(AiObservation obs) { return false; }

        default boolean isRecoveringToFountain() {
            return false;
        }

        /** True while committed to a dedicated non-lane PvE objective (e.g. clearing a wing camp). */
        default boolean isDedicatedPveTask() {
            return false;
        }

        /** True when own crystal/high-ground tower is under emergency siege. */
        default boolean isDefendingBase() {
            return false;
        }

        default boolean isDisengaging() { return false; }

        default boolean isAmbushing() { return false; }
        default boolean scoutingCamp() { return false; }
        default boolean holdingBrush() { return false; }
        default boolean holdingCorner() { return false; }
        default Vec3 brushWatchPoint() { return null; }

        default void reset() {}
    }

    public interface HeroCombatPlugin {
        default void reset() {}

        default boolean wantsJumpCrit() { return true; }

        default AiMotionController.MoveInput travel(AiMotionController.MoveInput step, long now) {
            return step;
        }

        record AimAndMoveOverride(
                Vec3 aimPoint,
                Vec3 aimVelocity,
                double projectileSpeed,
                boolean useEnemyErrorProfile,
                AiMotionController.MoveInput moveOverride,
                UUID targetId) {
            public AimAndMoveOverride(Vec3 point, Vec3 velocity, double speed, boolean applyError,
                    AiMotionController.MoveInput move) {
                this(point, velocity, speed, applyError, move, null);
            }
            public static final AimAndMoveOverride NONE = new AimAndMoveOverride(null, Vec3.ZERO, 1.4, false, null);
        }

        default AimAndMoveOverride prepareAimAndMove(
                ServerPlayer player,
                MatchSeat seat,
                AiObservation obs,
                AiReactionBuffer memory,
                AiMicroEngine.Decision micro,
                long gameTime) {
            return AimAndMoveOverride.NONE;
        }

        void onTickCombat(
                ServerPlayer player,
                MatchSeat seat,
                AiObservation obs,
                AiReactionBuffer memory,
                AiMicroEngine.Decision micro,
                AiMotionController motion,
                AiActionGateway actions,
                long gameTime);

        default void onProgressionTick(
                ServerPlayer player,
                MatchSeat seat,
                AiActionGateway actions,
                long gameTime) {}

        /** Keep progression and recovery available without acquiring a new offensive target. */
        default void onConcealmentTick(ServerPlayer player, MatchSeat seat, AiObservation obs,
                AiMicroEngine.Decision micro, AiActionGateway actions, long gameTime) {
            onProgressionTick(player, seat, actions, gameTime);
        }
    }

    private final AiReactionBuffer reactionBuffer;
    private final AiNavigator navigator = new AiNavigator();
    private final AiMicroEngine microEngine = new AiMicroEngine();
    private final AiStructureFootwork structures = new AiStructureFootwork();

    private MacroAdvisor macroAdvisor;
    private HeroCombatPlugin heroPlugin;
    private AiDuelTactics duel;

    private Vec3 cachedMacroGoal;
    private AiMicroEngine.Decision cachedMicro;
    private boolean legitimatelyWaiting;
    private long lastMacroTick = Long.MIN_VALUE;
    private boolean postponedMacro;
    private boolean microNeedsGoal;
    private float lastMicroHealth;
    private long macroEvaluations, microEvaluations, deferredMacros, deferredMicros;
    private long nextJumpDecision;
    private final AiAreaAvoidance areaAvoidance = new AiAreaAvoidance();
    private final AiScouting scouting = new AiScouting();
    private final AiBenefitMovement benefits = new AiBenefitMovement();

    public AiTacticalBrain(MatchSeat seat, long seed) {
        this.reactionBuffer = new AiReactionBuffer(seat.difficulty(), seed);
    }

    public AiTacticalBrain withMacroAdvisor(MacroAdvisor advisor) {
        this.macroAdvisor = advisor;
        return this;
    }

    public AiTacticalBrain withHeroPlugin(HeroCombatPlugin plugin) {
        this.heroPlugin = plugin;
        return this;
    }

    public AiTacticalBrain withDuelTactics(AiDuelTactics tactics) {
        this.duel = tactics;
        return this;
    }

    public AiDuelTactics duelTactics() { return duel; }

    public AiReactionBuffer reactionBuffer() { return reactionBuffer; }
    public AiNavigator navigator() { return navigator; }
    public AiMicroEngine microEngine() { return microEngine; }
    public AiMicroEngine.Decision lastMicroDecision() { return cachedMicro; }
    public MacroAdvisor macroAdvisor() { return macroAdvisor; }
    public HeroCombatPlugin heroPlugin() { return heroPlugin; }

    /** Controller lifetime counts. Deferrals count scheduled slots yielded during safe travel,
     * separately from planning budget rejections and the number of decisions actually executed. */
    public long macroEvaluations() { return macroEvaluations; }
    public long microEvaluations() { return microEvaluations; }
    public long deferredMacros() { return deferredMacros; }
    public long deferredMicros() { return deferredMicros; }

    @Override
    public void tick(ServerPlayer player, MatchSeat seat, AiMotionController motion,
            AiActionGateway actions, long gameTime) {
        long startNs = System.nanoTime();
        try {
            AiSchedulerBudget.beginTick(gameTime);
            ServerLevel level = player.level();
            if (!player.isAlive() || player.isSpectator()) {
                legitimatelyWaiting = true;
                return;
            }

            // 1. Perception & causal delay buffer ALWAYS run (never skipped by budget overrun).
            AiObservation rawObs = AiPerceptionBuilder.observe(level, player, seat, gameTime);
            reactionBuffer.ingest(rawObs, gameTime);
            AiObservation delayed = reactionBuffer.latestAvailable();
            if (delayed == null) {
                legitimatelyWaiting = true;
                return;
            }
            legitimatelyWaiting = false;

            // Only our own state bypasses reaction latency. Never merge a fresh enemy or projectile.
            if (macroAdvisor != null) macroAdvisor.observe(delayed, seat, gameTime);
            AiObservation effectiveObs = delayed.withSelf(rawObs.self());

            // Revoke both cached travel and the channel on the same released frame.
            if (macroAdvisor != null && (macroAdvisor.isRecoveringToFountain() || RecallSystem.isChanneling(player))
                    && macroAdvisor.stopRecall(effectiveObs)) {
                if (RecallSystem.isChanneling(player)) actions.cancelRecall(player);
                cachedMacroGoal = null;
                cachedMicro = null;
            }

            // 2–3. Only repeated travel decisions may yield. Always prepare fresh combat inputs below.
            boolean allowExpensivePlan = AiSchedulerBudget.tryConsumePlanningBudget(seat.seatIndex(), gameTime);
            if (duel != null) {
                cachedMicro = duel.decide(effectiveObs, reactionBuffer, gameTime,
                        com.myriad.game.duel.Duels.elapsed(), com.myriad.game.duel.Duels.radius(),
                        com.myriad.game.duel.DuelCombat.healthRatio(player), TwinControls.read(player));
                microEvaluations++;
            } else {
                refreshDecisions(player, effectiveObs, seat, gameTime, allowExpensivePlan);
            }

            // Preserve the selected target between tactical evaluations. Only update from released clues.
            Vec3 aimPoint = cachedMicro.aimPoint();
            Vec3 aimVelocity = cachedMicro.aimVelocity();
            var tracked = reactionBuffer.trackedEnemy(cachedMicro.focusEnemyId());
            if (tracked != null && tracked.isCurrentlyVisible() && tracked.hasLineOfSight) {
                aimPoint = tracked.lastKnownPos.add(0, 1.0, 0);
                aimVelocity = tracked.lastKnownVel;
            }

            // 4. Every-tick real-map navigation + single authoritative move & aim submission.
            if (RecallSystem.isChanneling(player)) {
                int remaining = Math.max(1, com.myriad.player.PlayerDataProvider.get(player).getDirectBuff("recall"));
                if (AiDefense.unsafeRecall(effectiveObs, remaining)) {
                    actions.cancelRecall(player);
                } else {
                    motion.submitMove(AiMotionController.MoveInput.NONE, gameTime);
                    legitimatelyWaiting = true;
                    return;
                }
            }
            if (macroAdvisor != null && macroAdvisor.interact(effectiveObs, player, actions, gameTime)) {
                motion.submitMove(AiMotionController.MoveInput.NONE, gameTime);
                legitimatelyWaiting = true;
                return;
            }
            // Safety and urgent peel still win. Do not let routine farm attacks, a ward
            // or a delayed blind cast break a deliberately concealed approach or escape.
            // An unknown camp grants movement to its lookout only. Keep a remote
            // target from diverting this scout back into the lane on the way there.
            boolean approach = macroAdvisor != null && (macroAdvisor.isAmbushing() || macroAdvisor.scoutingCamp())
                    && cachedMicro.stance() != AiMicroEngine.Stance.RETREAT
                    && cachedMicro.stance() != AiMicroEngine.Stance.PEEL_ALLY;
            boolean conceal = approach || cachedMicro.protectConcealment();
            boolean mustMove = duel != null && duel.returning() || macroAdvisor != null && (macroAdvisor.isDefendingBase()
                    || macroAdvisor.isDisengaging() || macroAdvisor.isRecoveringToFountain()
                    || macroAdvisor.isDedicatedPveTask() && nearOccupiedCamp(effectiveObs));
            if (!conceal && scouting.tick(player, effectiveObs, reactionBuffer, cachedMicro, navigator, motion,
                    actions, mustMove, gameTime)) {
                legitimatelyWaiting = true;
                return;
            }
            HeroCombatPlugin.AimAndMoveOverride combatOverride = !conceal && heroPlugin != null
                    ? heroPlugin.prepareAimAndMove(player, seat, effectiveObs, reactionBuffer, cachedMicro, gameTime)
                    : HeroCombatPlugin.AimAndMoveOverride.NONE;
            if (combatOverride == null) combatOverride = HeroCombatPlugin.AimAndMoveOverride.NONE;

            boolean avoidTowers = conceal || !cachedMicro.allowTowerDive();
            boolean holding = approach && (macroAdvisor.holdingBrush() || macroAdvisor.holdingCorner());
            Vec3 moveGoal = approach || cachedMicro.moveGoal() == null ? cachedMacroGoal : cachedMicro.moveGoal();
            if (holding) moveGoal = player.position();
            boolean retreating = cachedMicro.stance() == AiMicroEngine.Stance.RETREAT;
            // A cover shot or a skill can turn the camera away from the escape route.
            boolean navigatingRetreat = retreating && combatOverride.aimPoint() == null
                    && combatOverride.moveOverride() == null;
            boolean useRoute = combatOverride.moveOverride() == null
                    || duel != null && duel.returning() && !combatOverride.moveOverride().sneak();
            if (useRoute && !conceal && (duel == null || !duel.returning())) {
                boolean urgent = macroAdvisor != null && (macroAdvisor.isDefendingBase()
                        || macroAdvisor.isDedicatedPveTask() || macroAdvisor.isRecoveringToFountain());
                moveGoal = benefits.steer(player, effectiveObs, cachedMicro, moveGoal, navigator, seat.difficulty(),
                        urgent, gameTime);
            }
            if (useRoute && !conceal && !retreating && macroAdvisor != null && macroAdvisor.isDedicatedPveTask()
                    && cachedMicro.focusEnemyId() == null && cachedMicro.protectAllyId() == null) {
                moveGoal = AiCampFootwork.steer(player, effectiveObs, moveGoal, navigator, seat.difficulty(), gameTime);
            }
            boolean elevatedSky = player.getY() >= 88.0 && GameManager.skyBattle() != null;
            if (elevatedSky && useRoute && !conceal && !retreating) {
                moveGoal = anchorSkyCampGoal(level, player, effectiveObs, moveGoal);
            }
            AiNavigator.NavCommand nav = navigator.step(
                    level, player, effectiveObs, moveGoal, avoidTowers, allowExpensivePlan, gameTime, navigatingRetreat);
            AiMotionController.MoveInput finalMove = conceal ? nav.move()
                    : useRoute ? benefits.input(nav.move(), effectiveObs, gameTime) : combatOverride.moveOverride();
            var dodge = areaAvoidance.steer(player, effectiveObs, finalMove, navigator, seat.difficulty(), gameTime);
            if (dodge != null) {
                nav = dodge;
                finalMove = dodge.move();
            }
            if (elevatedSky && dodge == null) {
                finalMove = guardSkyLedge(level, player, finalMove, player.getYRot());
            }
            if (conceal) {
                motion.submitNavigation(finalMove, player.getYRot(), gameTime);
                Vec3 watch = approach && dodge == null ? macroAdvisor.brushWatchPoint() : null;
                if (watch != null) {
                    var look = directAimAngles(player.getEyePosition(), watch.add(0, 1, 0));
                    motion.submitAim(look.yaw(), look.pitch(), reactionBuffer.profile().maxTurnDegPerTick(), gameTime);
                } else {
                    motion.submitAim(nav.desiredYaw(), 0, reactionBuffer.profile().maxTurnDegPerTick(), gameTime);
                }
                legitimatelyWaiting = holding && dodge == null;
                if (heroPlugin != null)
                    heroPlugin.onConcealmentTick(player, seat, effectiveObs, cachedMicro, actions, gameTime);
                return;
            }
            // Melee Jump-Crit ("跳劈 +10% 伤害"): initiate a timed jump right around 48% attack recharge
            // so attackStrengthScale peaks at 1.0 during the falling half (fallDistance > 0 -> +10% damage!).
            Vec3 activeCombatAim = combatOverride.aimPoint() != null ? combatOverride.aimPoint() : aimPoint;
            if (dodge == null && !finalMove.jump() && !finalMove.sneak() && (heroPlugin == null || heroPlugin.wantsJumpCrit())
                    && gameTime >= nextJumpDecision
                    && shouldInitiateMeleeJumpCrit(level, player, effectiveObs, cachedMicro, activeCombatAim)
                    && commitJumpAttack(effectiveObs, gameTime)) {
                finalMove = new AiMotionController.MoveInput(
                        finalMove.forward(), finalMove.strafe(), true, finalMove.sprint(), false);
            }
            if (dodge != null || useRoute) {
                if (dodge == null && heroPlugin != null) finalMove = heroPlugin.travel(finalMove, gameTime);
                if (elevatedSky) finalMove = guardSkyLedge(level, player, finalMove, player.getYRot());
                motion.submitNavigation(finalMove, player.getYRot(), gameTime);
            } else {
                if (elevatedSky) finalMove = guardSkyLedge(level, player, finalMove, player.getYRot());
                motion.submitMove(finalMove, gameTime);
            }

            float turnCap = reactionBuffer.profile().maxTurnDegPerTick();
            if (combatOverride.aimPoint() != null) {
                UUID intended = combatOverride.targetId() != null ? combatOverride.targetId() : cachedMicro.focusEnemyId();
                if (combatOverride.useEnemyErrorProfile() && intended != null) {
                    var aim = reactionBuffer.computeAim(
                            intended,
                            player.getEyePosition(),
                            combatOverride.aimPoint(),
                            combatOverride.aimVelocity(),
                            combatOverride.projectileSpeed());
                    motion.submitAim(aim.yaw(), aim.pitch(), turnCap, gameTime);
                } else {
                    var aim = directAimAngles(player.getEyePosition(), combatOverride.aimPoint());
                    motion.submitAim(aim.yaw(), aim.pitch(), turnCap, gameTime);
                }
            } else if (retreating) {
                motion.submitAim(nav.desiredYaw(), 0.0f, turnCap, gameTime);
            } else if (aimPoint != null) {
                var aim = reactionBuffer.computeAim(
                        cachedMicro.focusEnemyId(),
                        player.getEyePosition(),
                        aimPoint,
                        aimVelocity,
                        1.8);
                motion.submitAim(aim.yaw(), aim.pitch(), turnCap, gameTime);
            } else {
                motion.submitAim(nav.desiredYaw(), 0.0f, turnCap, gameTime);
            }

            // 5. Authoritative combat/skill/progression execution strictly through AiActionGateway.
            if (heroPlugin != null) {
                heroPlugin.onTickCombat(player, seat, effectiveObs, reactionBuffer, cachedMicro, motion, actions, gameTime);
            } else if (aimPoint != null
                    && cachedMicro != null
                    && cachedMicro.stance() != AiMicroEngine.Stance.RETREAT) {
                double dist = player.position().distanceTo(aimPoint);
                if (dist <= (effectiveObs.self().role().isRanged() ? AiDefense.tradeRange(effectiveObs.self()) : 3.4)) {
                    if (tracked != null && tracked.isCurrentlyVisible() && tracked.hasLineOfSight
                            && AiPerceptionBuilder.mayCommitTarget(player, tracked.id)) actions.basicAttack(player);
                }
            }
        } finally {
            long spent = System.nanoTime() - startNs;
            AiSchedulerBudget.recordSpend(gameTime, spent);
            if (TRACE_MATCH_SPIKES) {
                // Log the first crossing only. Subsequent seats can still add to the final tick total.
                long total = AiSchedulerBudget.currentTickSpentNanos();
                if (total > SPIKE_NS && total - spent <= SPIKE_NS) {
                    var gm = GameManager.get();
                    Myriad.LOGGER.info("[ai-full-spike] tick={} playTick={} phase={} seat={} hero={} seatNs={} throughSeatNs={} stance={} pressure={}",
                            gameTime, gm.getMatchElapsedTicks(gameTime), gm.getPhase(), seat.seatIndex(),
                            seat.lockedCharacterId(), spent, total, cachedMicro == null ? null : cachedMicro.stance(),
                            AiSchedulerBudget.pressureLevel());
                }
            }
        }
    }

    private static boolean nearOccupiedCamp(AiObservation obs) {
        for (var camp : obs.camps()) {
            if (camp.alive() && camp.pos().distanceToSqr(obs.self().pos()) < 14 * 14) return true;
        }
        return false;
    }

    /** While elevated on a Sky City terrace/island fighting a visible sky monster, keep the
     * tactical movement goal anchored on the same elevated floor instead of walking toward a
     * ground-level macro objective and stepping off the ledge. */
    private static Vec3 anchorSkyCampGoal(ServerLevel level, ServerPlayer player, AiObservation obs, Vec3 moveGoal) {
        Vec3 here = player.position();
        for (var enemy : obs.visibleEnemies()) {
            if (Math.abs(enemy.pos().y - here.y) <= 5.0 && enemy.pos().distanceToSqr(here) <= 9.0 * 9.0) {
                return moveGoal;
            }
        }
        AiObservation.CampView nearest = null;
        double bestD2 = 10.5 * 10.5;
        for (var camp : obs.camps()) {
            if (!camp.alive() || camp.pos().y < 90.0 || Math.abs(camp.pos().y - here.y) > 4.5) continue;
            double d2 = camp.pos().distanceToSqr(here);
            if (d2 < bestD2) {
                bestD2 = d2;
                nearest = camp;
            }
        }
        if (nearest == null) return moveGoal;
        boolean ranged = obs.self().role().isRanged();
        double desired = ranged ? 3.8 : 2.1;
        double dist = Math.sqrt(bestD2);
        if (ranged && dist >= 2.6 && dist <= 5.2) return here;
        if (!ranged && dist <= 2.3) return here;
        Vec3 delta = nearest.pos().subtract(here).multiply(1, 0, 1);
        if (delta.lengthSqr() < 0.04) return here;
        Vec3 candidate = nearest.pos().subtract(delta.normalize().scale(Math.min(desired, dist)));
        BlockPos below = BlockPos.containing(candidate.x, here.y - 0.5, candidate.z);
        if (level.isLoaded(below) && !level.getBlockState(below).getCollisionShape(level, below).isEmpty()) {
            return new Vec3(candidate.x, here.y, candidate.z);
        }
        return here;
    }

    /** Prevent ordinary ground-mesh combat footwork from stepping off an elevated Sky City ledge. */
    private static AiMotionController.MoveInput guardSkyLedge(
            ServerLevel level, ServerPlayer player, AiMotionController.MoveInput move, float yawDeg) {
        if (move == null || (move.forward() == 0.0f && move.strafe() == 0.0f) || !player.onGround()) return move;
        float rad = (float) Math.toRadians(yawDeg);
        double sin = Mth.sin(rad), cos = Mth.cos(rad);
        double dx = move.strafe() * cos - move.forward() * sin;
        double dz = move.forward() * cos + move.strafe() * sin;
        double len = Math.hypot(dx, dz);
        if (len < 1e-4) return move;
        dx /= len;
        dz /= len;
        Vec3 pos = player.position();
        for (double probe : new double[]{0.85, 1.35}) {
            double px = pos.x + dx * probe;
            double pz = pos.z + dz * probe;
            BlockPos b1 = BlockPos.containing(px, pos.y - 0.5, pz);
            BlockPos b2 = b1.below();
            boolean supported = level.isLoaded(b1) && (!level.getBlockState(b1).getCollisionShape(level, b1).isEmpty()
                    || !level.getBlockState(b2).getCollisionShape(level, b2).isEmpty());
            if (!supported) {
                return AiMotionController.MoveInput.NONE;
            }
        }
        return move;
    }

    private void refreshDecisions(ServerPlayer player, AiObservation obs, MatchSeat seat, long now, boolean allowPlan) {
        int index = seat.seatIndex();
        AiDifficulty difficulty = reactionBuffer.difficulty();
        boolean tactical = cachedMicro == null || AiSchedulerBudget.shouldRunTactical(index, difficulty, now);
        boolean interrupt = tactical && macroAdvisor != null && macroAdvisor.interrupt(obs, now);
        boolean fast = obs.self().inOwnFountain() || macroAdvisor != null && macroAdvisor.isRecoveringToFountain()
                || cachedMicro != null && cachedMicro.stance() == AiMicroEngine.Stance.RETREAT;
        int pressure = AiSchedulerBudget.pressureLevel();
        boolean slot = AiSchedulerBudget.shouldRunMacro(index, now);

        // Keep the reserved 8-tick phase. Yield one in three slots when busy, one in two
        // when critical. Never yield twice, even across load transitions. Resume on contact.
        long age = cachedMacroGoal == null ? 0 : now - lastMacroTick;
        long macroPhase = now + index * 3L;
        boolean yieldMacro = pressure > 0 && slot && !postponedMacro && age <= 8L
                && Math.floorMod(macroPhase, pressure == 1 ? 24L : 16L) == 0L;
        // Align alternate tactical slots with macro handoffs. For every third slot use
        // the tactical phase instead, so three seats do not all wake on the same tick.
        boolean yieldMicro = pressure > 0 && tactical && !microNeedsGoal
                && Math.floorMod((pressure == 1 ? macroPhase : now + index)
                        / AiSchedulerBudget.tacticalPeriod(difficulty), pressure + 1) != 0;
        boolean checkRoute = allowPlan && (yieldMacro || postponedMacro && tactical);
        boolean travel = pressure > 0 && !fast && !interrupt && (yieldMicro || checkRoute)
                && quietTravel(obs);
        boolean due = slot || fast && Math.floorMod(now + index, 4L) == 0L
                || (postponedMacro ? age >= 16L || tactical && !travel : age >= 12L);
        if (cachedMacroGoal == null || interrupt || allowPlan && due) {
            if (travel && yieldMacro) {
                postponedMacro = true;
                deferredMacros++;
            } else {
                cachedMacroGoal = macroAdvisor != null
                        ? macroAdvisor.planGoal(obs, reactionBuffer, seat, now)
                        : defaultLaneGoal(obs);
                lastMacroTick = now;
                postponedMacro = false;
                microNeedsGoal = true;
                macroEvaluations++;
            }
        }

        if (!tactical) return;
        // Thin only the seat's own tactical slots. A new goal always reaches micro on
        // its first regular opportunity, including when a macro landed between slots.
        if (travel && yieldMicro && !microNeedsGoal) {
            deferredMicros++;
            return;
        }
        cachedMicro = microEngine.evaluate(obs, reactionBuffer, cachedMacroGoal,
                macroAdvisor != null && macroAdvisor.isRecoveringToFountain(),
                macroAdvisor != null && macroAdvisor.isDedicatedPveTask(),
                macroAdvisor != null && macroAdvisor.isDefendingBase(),
                macroAdvisor != null && macroAdvisor.isDisengaging(),
                macroAdvisor == null ? AiTeamCoordinator.TeamPlan.EMPTY : macroAdvisor.teamPlan(), now);
        cachedMicro = structures.adjust(player, obs, cachedMicro, macroAdvisor != null && macroAdvisor.isDefendingBase(),
                microEngine.recentHpLoss(), now);
        if (macroAdvisor != null) {
            com.myriad.game.ai.tactics.AiIntent.propose(obs, cachedMicro, seat, now,
                    macroAdvisor.isDedicatedPveTask() || macroAdvisor.isRecoveringToFountain()
                            || macroAdvisor.scoutingCamp() || macroAdvisor.isAmbushing());
        }
        microNeedsGoal = false;
        lastMicroHealth = obs.self().health();
        microEvaluations++;
    }

    /** Uses released contacts, including our last sighting, and immediate self state only. */
    private boolean quietTravel(AiObservation obs) {
        var self = obs.self();
        if (cachedMacroGoal == null || cachedMicro == null || cachedMicro.stance() != AiMicroEngine.Stance.POKE
                || cachedMicro.focusEnemyId() != null || cachedMicro.protectAllyId() != null || cachedMicro.allowTowerDive()
                || cachedMicro.moveGoal() == null || cachedMicro.moveGoal().distanceToSqr(cachedMacroGoal) > 1
                || self.pos().distanceToSqr(cachedMacroGoal) < 8 * 8) return false;
        if (self.health() < lastMicroHealth || self.hpRatio() < .7f || self.manaRatio() < .2f
                || self.isCrowdControlled() || self.casting() || self.dashing()) return false;
        if (!obs.mapOrders().isEmpty() || !obs.teamSignals().isEmpty() || !obs.visibleHazards().isEmpty()
                || !obs.dangerZones().isEmpty() || !obs.visibleBarriers().isEmpty()) return false;
        if (macroAdvisor != null && (macroAdvisor.isDefendingBase() || macroAdvisor.isDisengaging())) return false;
        for (var enemy : reactionBuffer.trackedEnemies()) {
            if (self.pos().distanceToSqr(enemy.lastKnownPos) <= 40 * 40) return false;
        }
        for (var ally : obs.allies()) {
            if (ally.alive() && (ally.crowdControlled() || ally.underEnemyTower() || ally.hpRatio() < .7f)
                    && self.pos().distanceToSqr(ally.pos()) <= 20 * 20) return false;
        }
        for (var obj : obs.objectives()) {
            if (obj.faction() == self.faction()) continue;
            // Include the active wave and custom tower ranges, regardless of elevation.
            double reach = obj.isMinion() ? 30 : Math.max(30, AiTerritorySafety.effectiveDefenseRange(obj) + 3);
            double dx = obj.pos().x - self.pos().x, dz = obj.pos().z - self.pos().z;
            if (dx * dx + dz * dz <= reach * reach) return false;
        }
        for (var camp : obs.camps()) {
            if (camp.alive() && self.pos().distanceToSqr(camp.pos()) <= 20 * 20) return false;
        }
        return !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, self.pos());
    }

    @Override
    public void tickProgressionOnly(ServerPlayer player, MatchSeat seat, AiActionGateway actions, long gameTime) {
        if (heroPlugin != null) {
            heroPlugin.onProgressionTick(player, seat, actions, gameTime);
        }
    }

    @Override
    public void onDeath(ServerPlayer player, MatchSeat seat) {
        resetLife(true);
    }

    @Override
    public void onRecover(ServerPlayer player, MatchSeat seat) {
        resetLife(false);
    }

    @Override
    public void onCleanup(ServerPlayer player, MatchSeat seat) {
        resetLife(false);
    }

    private void resetLife(boolean waiting) {
        reactionBuffer.resetForNewLife();
        areaAvoidance.reset();
        scouting.reset();
        benefits.reset();
        navigator.reset();
        microEngine.reset();
        structures.reset();
        if (macroAdvisor != null) macroAdvisor.reset();
        if (heroPlugin != null) heroPlugin.reset();
        cachedMicro = null;
        cachedMacroGoal = null;
        lastMacroTick = Long.MIN_VALUE;
        postponedMacro = microNeedsGoal = false;
        lastMicroHealth = 0;
        nextJumpDecision = 0L;
        legitimatelyWaiting = waiting;
    }

    // Decide once per attack window, never roll repeatedly until a jump is selected.
    private boolean commitJumpAttack(AiObservation obs, long now) {
        nextJumpDecision = now + 10L;
        if (obs.self().hpRatio() < 0.32f || cachedMicro.focusEnemyId() == null) return false;
        var target = reactionBuffer.trackedEnemy(cachedMicro.focusEnemyId());
        if (target == null || !target.isCurrentlyVisible() || !target.hasLineOfSight) return false;
        double chance = switch (reactionBuffer.difficulty()) {
            case EASY -> 0.16;
            case NORMAL -> 0.45;
            case HARD -> 0.72;
        };
        return reactionBuffer.rng().nextDouble() < chance;
    }

    @Override
    public boolean isLegitimatelyWaiting(ServerPlayer player, long gameTime) {
        return legitimatelyWaiting || !player.isAlive() || player.isSpectator();
    }

    static AiReactionBuffer.AimAngles directAimAngles(Vec3 eyePos, Vec3 targetPoint) {
        Vec3 d = targetPoint.subtract(eyePos);
        double horiz = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) (net.minecraft.util.Mth.atan2(d.z, d.x) * (180.0 / Math.PI)) - 90.0f;
        float pitch = (float) (-(net.minecraft.util.Mth.atan2(d.y, Math.max(1.0E-4, horiz)) * (180.0 / Math.PI)));
        return new AiReactionBuffer.AimAngles(yaw, net.minecraft.util.Mth.clamp(pitch, -85.0f, 85.0f));
    }

    /**
     * Authoritative MYRIAD melee jump-crit ("跳劈", DamageEventSystem +10% bonus when fallDistance > 0):
     * triggers a clean jump on ground at >= 48% melee recharge when closing in on a combat/PvE target
     * with unobstructed overhead headroom, syncing full recharge right onto the falling window!
     */
    public static boolean shouldInitiateMeleeJumpCrit(
            ServerLevel level,
            ServerPlayer player,
            AiObservation obs,
            AiMicroEngine.Decision micro,
            Vec3 activeAimPoint) {
        if (obs == null || activeAimPoint == null || !player.onGround() || player.isUsingItem()) return false;
        var self = obs.self();
        if (self.role().isRanged() || "keheng".equals(self.characterId())) return false;
        if (self.stunned() || self.rooted() || self.casting() || self.dashing()) return false;
        if (micro != null && micro.stance() == AiMicroEngine.Stance.RETREAT) return false;
        if (player.getAttackStrengthScale(0.0f) < 0.48f) return false;
        double d2 = player.position().distanceToSqr(activeAimPoint);
        if (d2 > 23.04) return false; // within 4.8b (covers heroes, towers, minions, and giant Rift Crab!)
        return level.noBlockCollision(null,
                AiArenaNavGrid.playerBoxAt(player.getX(), player.getY() + 1.15, player.getZ(), 0.30, 1.80), true);
    }

    private static Vec3 defaultLaneGoal(AiObservation obs) {
        var wps = obs.arena().laneWaypoints();
        if (wps != null && !wps.isEmpty()) {
            return wps.get(wps.size() / 2);
        }
        return obs.arena().enemyCrystal();
    }
}
