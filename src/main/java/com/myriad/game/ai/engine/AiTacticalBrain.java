package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.lobby.RecallSystem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Tactical AI brain combining tiered perception (with 0-tick live own state and live custom
 * projectile / privileged tactical intel on NORMAL/HARD), 3-tier reaction buffer, real-map
 * topological navigation, team-coordinated encounter micro, and CPU budget accounting.
 */
public final class AiTacticalBrain implements AiSeatController {
    @FunctionalInterface
    public interface MacroAdvisor {
        Vec3 planGoal(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime);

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

        default void reset() {}
    }

    public interface HeroCombatPlugin {
        record AimAndMoveOverride(
                Vec3 aimPoint,
                Vec3 aimVelocity,
                double projectileSpeed,
                boolean useEnemyErrorProfile,
                AiMotionController.MoveInput moveOverride) {
            public static final AimAndMoveOverride NONE = new AimAndMoveOverride(null, Vec3.ZERO, 1.4, false, null);
        }

        default AimAndMoveOverride prepareAimAndMove(
                AiHeroPlayer player,
                MatchSeat seat,
                AiObservation obs,
                AiReactionBuffer memory,
                AiMicroEngine.Decision micro,
                long gameTime) {
            return AimAndMoveOverride.NONE;
        }

        void onTickCombat(
                AiHeroPlayer player,
                MatchSeat seat,
                AiObservation obs,
                AiReactionBuffer memory,
                AiMicroEngine.Decision micro,
                AiMotionController motion,
                AiActionGateway actions,
                long gameTime);

        default void onTickWhileRespawning(
                AiHeroPlayer player,
                MatchSeat seat,
                AiActionGateway actions,
                long gameTime) {}
    }

    private final AiReactionBuffer reactionBuffer;
    private final AiNavigator navigator = new AiNavigator();
    private final AiMicroEngine microEngine = new AiMicroEngine();

    private MacroAdvisor macroAdvisor;
    private HeroCombatPlugin heroPlugin;

    private Vec3 cachedMacroGoal;
    private AiMicroEngine.Decision cachedMicro;
    private boolean legitimatelyWaiting;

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

    public AiReactionBuffer reactionBuffer() { return reactionBuffer; }
    public AiNavigator navigator() { return navigator; }
    public AiMicroEngine microEngine() { return microEngine; }
    public AiMicroEngine.Decision lastMicroDecision() { return cachedMicro; }
    public MacroAdvisor macroAdvisor() { return macroAdvisor; }
    public HeroCombatPlugin heroPlugin() { return heroPlugin; }

    @Override
    public void tick(AiHeroPlayer player, MatchSeat seat, AiMotionController motion,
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

            // Merge 0-tick live SELF state (a player always knows their own HP/mana/cooldowns/pos immediately!),
            // plus live custom projectiles & privileged enemy tactical intel on NORMAL/HARD!
            AiDifficulty diff = seat.difficulty() == null ? AiDifficulty.NORMAL : seat.difficulty();
            AiObservation effectiveObs = diff == AiDifficulty.EASY
                    ? delayed.withLiveSelfAndHazards(rawObs.self(), null, null)
                    : delayed.withLiveSelfAndHazards(rawObs.self(), rawObs.visibleHazards(), rawObs.privilegedEnemyIntel());

            // 2. Staggered macro planning (8 ticks per seat; fast refresh when retreating/fountain).
            boolean allowExpensivePlan = AiSchedulerBudget.tryConsumePlanningBudget(gameTime);
            boolean recoveringNow = macroAdvisor != null && macroAdvisor.isRecoveringToFountain();
            boolean needFastMacroRefresh = recoveringNow
                    || effectiveObs.self().inOwnFountain()
                    || (cachedMicro != null && cachedMicro.stance() == AiMicroEngine.Stance.RETREAT);
            if (cachedMacroGoal == null
                    || (allowExpensivePlan && (AiSchedulerBudget.shouldRunMacro(seat.seatIndex(), gameTime)
                            || (needFastMacroRefresh && Math.floorMod(gameTime + seat.seatIndex(), 4L) == 0L)))) {
                cachedMacroGoal = macroAdvisor != null
                        ? macroAdvisor.planGoal(effectiveObs, reactionBuffer, seat, gameTime)
                        : defaultLaneGoal(effectiveObs);
            }

            // 3. Encounter micro (HARD=1t, NORMAL=2t, EASY=4t) fed with shared TeamPlan focus target!
            boolean recovering = macroAdvisor != null && macroAdvisor.isRecoveringToFountain();
            boolean dedicatedPve = macroAdvisor != null && macroAdvisor.isDedicatedPveTask();
            boolean defendingBase = macroAdvisor != null && macroAdvisor.isDefendingBase();
            AiTeamCoordinator.TeamPlan teamPlan = AiTeamCoordinator.latestFor(seat.faction(), diff);
            if (cachedMicro == null
                    || AiSchedulerBudget.shouldRunTactical(seat.seatIndex(), diff, gameTime)) {
                cachedMicro = microEngine.evaluate(
                        effectiveObs, reactionBuffer, cachedMacroGoal, recovering, dedicatedPve, defendingBase, teamPlan, gameTime);
            }

            // Refresh live aim coordinates every tick from tracked memory (or live privileged intel on HARD!).
            Vec3 liveAimPoint = cachedMicro == null ? null : cachedMicro.aimPoint();
            Vec3 liveAimVel = cachedMicro == null ? Vec3.ZERO : cachedMicro.aimVelocity();
            if (cachedMicro != null && cachedMicro.focusEnemyId() != null) {
                var liveIntel = diff == AiDifficulty.HARD ? effectiveObs.intelFor(cachedMicro.focusEnemyId()) : null;
                if (liveIntel != null && liveIntel.alive()) {
                    liveAimPoint = liveIntel.pos().add(0, 1.0, 0);
                    liveAimVel = liveIntel.velocity();
                } else {
                    var liveTracked = reactionBuffer.trackedEnemy(cachedMicro.focusEnemyId());
                    if (liveTracked != null && liveTracked.isCurrentlyVisible()) {
                        liveAimPoint = liveTracked.lastKnownPos.add(0, 1.0, 0);
                        liveAimVel = liveTracked.lastKnownVel;
                    }
                }
            }

            // 4. Every-tick real-map navigation + single authoritative move & aim submission.
            if (RecallSystem.isChanneling(player)) {
                double cancelThreatR2 = defendingBase ? 81.0 : 196.0;
                boolean closeThreat = false;
                for (var e : effectiveObs.visibleEnemies()) {
                    if (e.pos().distanceToSqr(player.position()) <= cancelThreatR2) {
                        closeThreat = true;
                        break;
                    }
                }
                if (!closeThreat) {
                    motion.submitMove(AiMotionController.MoveInput.NONE, gameTime);
                    legitimatelyWaiting = true;
                    return;
                }
            }
            HeroCombatPlugin.AimAndMoveOverride combatOverride = heroPlugin != null
                    ? heroPlugin.prepareAimAndMove(player, seat, effectiveObs, reactionBuffer, cachedMicro, gameTime)
                    : HeroCombatPlugin.AimAndMoveOverride.NONE;
            if (combatOverride == null) combatOverride = HeroCombatPlugin.AimAndMoveOverride.NONE;

            boolean avoidTowers = cachedMicro == null || !cachedMicro.allowTowerDive();
            Vec3 moveGoal = cachedMicro != null && cachedMicro.moveGoal() != null
                    ? cachedMicro.moveGoal()
                    : cachedMacroGoal;
            AiNavigator.NavCommand nav = navigator.step(
                    level, player, effectiveObs, moveGoal, avoidTowers, allowExpensivePlan, gameTime);
            AiMotionController.MoveInput finalMove =
                    combatOverride.moveOverride() != null ? combatOverride.moveOverride() : nav.move();
            // Melee Jump-Crit ("跳劈 +10% 伤害"): initiate a timed jump right around 48% attack recharge
            // so attackStrengthScale peaks at 1.0 during the falling half (fallDistance > 0 -> +10% damage!).
            Vec3 activeCombatAim = combatOverride.aimPoint() != null ? combatOverride.aimPoint() : liveAimPoint;
            if (!finalMove.jump() && shouldInitiateMeleeJumpCrit(level, player, effectiveObs, cachedMicro, activeCombatAim)) {
                finalMove = new AiMotionController.MoveInput(
                        finalMove.forward(), finalMove.strafe(), true, finalMove.sprint(), false);
            }
            motion.submitMove(finalMove, gameTime);

            float turnCap = reactionBuffer.profile().maxTurnDegPerTick();
            boolean retreating = cachedMicro != null && cachedMicro.stance() == AiMicroEngine.Stance.RETREAT;
            if (combatOverride.aimPoint() != null) {
                if (combatOverride.useEnemyErrorProfile() && cachedMicro != null && cachedMicro.focusEnemyId() != null) {
                    var aim = reactionBuffer.computeAim(
                            cachedMicro.focusEnemyId(),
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
            } else if (liveAimPoint != null) {
                var aim = reactionBuffer.computeAim(
                        cachedMicro.focusEnemyId(),
                        player.getEyePosition(),
                        liveAimPoint,
                        liveAimVel,
                        1.8);
                motion.submitAim(aim.yaw(), aim.pitch(), turnCap, gameTime);
            } else {
                motion.submitAim(nav.desiredYaw(), 0.0f, turnCap, gameTime);
            }

            // 5. Authoritative combat/skill/progression execution strictly through AiActionGateway.
            if (heroPlugin != null) {
                heroPlugin.onTickCombat(player, seat, effectiveObs, reactionBuffer, cachedMicro, motion, actions, gameTime);
            } else if (liveAimPoint != null
                    && cachedMicro != null
                    && cachedMicro.stance() != AiMicroEngine.Stance.RETREAT) {
                double dist = player.position().distanceTo(liveAimPoint);
                if (dist <= (effectiveObs.self().role().isRanged() ? 14.5 : 3.4)) {
                    actions.basicAttack(player);
                }
            }
        } finally {
            AiSchedulerBudget.recordSpend(gameTime, System.nanoTime() - startNs);
        }
    }

    @Override
    public void tickWhileWaitingRespawn(AiHeroPlayer player, MatchSeat seat, AiActionGateway actions, long gameTime) {
        if (heroPlugin != null) {
            heroPlugin.onTickWhileRespawning(player, seat, actions, gameTime);
        }
    }

    @Override
    public void onDeath(AiHeroPlayer player, MatchSeat seat) {
        reactionBuffer.resetForNewLife();
        navigator.reset();
        microEngine.reset();
        if (macroAdvisor != null) macroAdvisor.reset();
        cachedMicro = null;
        cachedMacroGoal = null;
        legitimatelyWaiting = true;
    }

    @Override
    public void onRecover(AiHeroPlayer player, MatchSeat seat) {
        reactionBuffer.resetForNewLife();
        navigator.reset();
        microEngine.reset();
        if (macroAdvisor != null) macroAdvisor.reset();
        cachedMicro = null;
        legitimatelyWaiting = false;
    }

    @Override
    public void onCleanup(AiHeroPlayer player, MatchSeat seat) {
        reactionBuffer.resetForNewLife();
        navigator.reset();
        microEngine.reset();
        if (macroAdvisor != null) macroAdvisor.reset();
        cachedMicro = null;
        cachedMacroGoal = null;
    }

    @Override
    public boolean isLegitimatelyWaiting(AiHeroPlayer player, long gameTime) {
        return legitimatelyWaiting || !player.isAlive() || player.isSpectator();
    }

    private static AiReactionBuffer.AimAngles directAimAngles(Vec3 eyePos, Vec3 targetPoint) {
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
            AiHeroPlayer player,
            AiObservation obs,
            AiMicroEngine.Decision micro,
            Vec3 activeAimPoint) {
        if (obs == null || activeAimPoint == null || !player.onGround() || player.isUsingItem()) return false;
        var self = obs.self();
        if (self.role().isRanged() || "keheng".equals(self.characterId())) return false;
        if (self.isCrowdControlled() || self.casting() || self.dashing()) return false;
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
