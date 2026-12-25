package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.lobby.RecallSystem;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Default tactical AI brain combining seat-filtered perception, 3-tier reaction delay,
 * terrain-aware navigation, universal encounter micro, and scheduler budget accounting.
 *
 * <p>Macro strategy ({@link MacroAdvisor}) and hero-specific combat/build modules
 * ({@link HeroCombatPlugin}) plug into this brain cleanly without bypassing fair vision,
 * reaction delay, or {@link AiActionGateway}.
 */
public final class AiTacticalBrain implements AiSeatController {
    @FunctionalInterface
    public interface MacroAdvisor {
        Vec3 planGoal(AiObservation delayedObs, AiReactionBuffer memory, MatchSeat seat, long gameTime);

        default boolean isRecoveringToFountain() {
            return false;
        }

        default void reset() {}
    }

    public interface HeroCombatPlugin {
        /**
         * Optional pre-motion aim/move override computed BEFORE the single per-tick authoritative
         * {@link AiMotionController#submitMove} / {@link AiMotionController#submitAim} submission.
         */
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
                AiObservation delayedObs,
                AiReactionBuffer memory,
                AiMicroEngine.Decision micro,
                long gameTime) {
            return AimAndMoveOverride.NONE;
        }

        void onTickCombat(
                AiHeroPlayer player,
                MatchSeat seat,
                AiObservation delayedObs,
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

            // 1. Fair vision perception & causal delay buffer ALWAYS run (never bypassed by budget degradation).
            AiObservation rawObs = AiPerceptionBuilder.observe(level, player, seat, gameTime);
            reactionBuffer.ingest(rawObs, gameTime);
            AiObservation delayed = reactionBuffer.latestAvailable();
            if (delayed == null) {
                legitimatelyWaiting = true;
                return;
            }
            legitimatelyWaiting = false;

            // 2. Staggered macro planning (10-20 ticks), skipped cleanly if tick budget overrun.
            // Refresh faster (tactical cadence) while retreating or inside/near fountain recovery so
            // fountain recovery latches engage and release immediately without a U-turn gap.
            boolean allowExpensivePlan = AiSchedulerBudget.tryConsumePlanningBudget(gameTime);
            boolean recoveringNow = macroAdvisor != null && macroAdvisor.isRecoveringToFountain();
            boolean needFastMacroRefresh = recoveringNow
                    || delayed.self().inOwnFountain()
                    || (cachedMicro != null && cachedMicro.stance() == AiMicroEngine.Stance.RETREAT);
            if (cachedMacroGoal == null
                    || (allowExpensivePlan && (AiSchedulerBudget.shouldRunMacro(seat.seatIndex(), gameTime)
                            || (needFastMacroRefresh && Math.floorMod(gameTime + seat.seatIndex(), 6L) == 0L)))) {
                cachedMacroGoal = macroAdvisor != null
                        ? macroAdvisor.planGoal(delayed, reactionBuffer, seat, gameTime)
                        : defaultLaneGoal(delayed);
            }

            // 3. Staggered encounter micro (HARD=2t, NORMAL=3t, EASY=5t), always reading ONLY delayed clues.
            boolean recovering = macroAdvisor != null && macroAdvisor.isRecoveringToFountain();
            if (cachedMicro == null
                    || AiSchedulerBudget.shouldRunTactical(seat.seatIndex(), seat.difficulty(), gameTime)) {
                cachedMicro = microEngine.evaluate(delayed, reactionBuffer, cachedMacroGoal, recovering, gameTime);
            }

            // Refresh live aim coordinates EVERY tick from causally delayed tracked memory (eliminates 5-tick aim lag!).
            Vec3 liveAimPoint = cachedMicro == null ? null : cachedMicro.aimPoint();
            Vec3 liveAimVel = cachedMicro == null ? Vec3.ZERO : cachedMicro.aimVelocity();
            if (cachedMicro != null && cachedMicro.focusEnemyId() != null) {
                var liveTracked = reactionBuffer.trackedEnemy(cachedMicro.focusEnemyId());
                if (liveTracked != null && liveTracked.isCurrentlyVisible()) {
                    liveAimPoint = liveTracked.lastKnownPos.add(0, 1.0, 0);
                    liveAimVel = liveTracked.lastKnownVel;
                }
            }

            // 4. Every-tick bounded terrain navigation + single authoritative move & aim submission.
            boolean channelingRecall = RecallSystem.isChanneling(player);
            if (channelingRecall) {
                // Hold completely still while channeling recall unless an enemy is dangerously close (<16b)!
                boolean closeThreat = false;
                for (var e : delayed.visibleEnemies()) {
                    if (e.pos().distanceToSqr(player.position()) <= 256.0) {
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
                    ? heroPlugin.prepareAimAndMove(player, seat, delayed, reactionBuffer, cachedMicro, gameTime)
                    : HeroCombatPlugin.AimAndMoveOverride.NONE;
            if (combatOverride == null) combatOverride = HeroCombatPlugin.AimAndMoveOverride.NONE;

            boolean avoidTowers = cachedMicro == null || !cachedMicro.allowTowerDive();
            Vec3 moveGoal = cachedMicro != null && cachedMicro.moveGoal() != null
                    ? cachedMicro.moveGoal()
                    : cachedMacroGoal;
            AiNavigator.NavCommand nav = navigator.step(
                    level, player, delayed, moveGoal, avoidTowers, allowExpensivePlan, gameTime);
            motion.submitMove(
                    combatOverride.moveOverride() != null ? combatOverride.moveOverride() : nav.move(),
                    gameTime);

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
                // Face the escape direction so forward=+1.0 and sprint engages cleanly instead of slow backpedaling!
                motion.submitAim(nav.desiredYaw(), 0.0f, turnCap, gameTime);
            } else if (liveAimPoint != null) {
                var aim = reactionBuffer.computeAim(
                        cachedMicro.focusEnemyId(),
                        player.getEyePosition(),
                        liveAimPoint,
                        liveAimVel,
                        1.5);
                motion.submitAim(aim.yaw(), aim.pitch(), turnCap, gameTime);
            } else {
                motion.submitAim(nav.desiredYaw(), 0.0f, turnCap, gameTime);
            }

            // 5. Authoritative combat/skill/progression execution strictly through AiActionGateway.
            if (heroPlugin != null) {
                heroPlugin.onTickCombat(player, seat, delayed, reactionBuffer, cachedMicro, motion, actions, gameTime);
            } else if (liveAimPoint != null
                    && cachedMicro != null
                    && cachedMicro.stance() != AiMicroEngine.Stance.RETREAT) {
                double dist = player.position().distanceTo(liveAimPoint);
                if (dist <= (delayed.self().role().isRanged() ? 14.0 : 3.2)) {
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

    private static Vec3 defaultLaneGoal(AiObservation obs) {
        var wps = obs.arena().laneWaypoints();
        if (wps != null && !wps.isEmpty()) {
            return wps.get(wps.size() / 2);
        }
        return obs.arena().enemyCrystal();
    }
}
