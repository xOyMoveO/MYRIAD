package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiNavigator;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.TacticalSupplySystem.DeviceView;
import com.myriad.game.lane.VisionSystem.BrushInfo;
import com.myriad.game.lobby.QueueLobby;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Automated verification for #364:
 * - Strict causal information isolation (identical tick-by-tick trajectories across 3 hidden enemy branches)
 * - Exact #353 3-tier reaction latency benchmark (tick 0 shot -> tick 1 reversal cannot affect tick 4 shot even on HARD)
 * - Smooth decaying aim offset & monotonic timestamp guard (old clue never overwrites new clue)
 * - Encounter micro controls: tower safety (with/without minions), ally peel, human/AI identity swap parity
 * - Dynamic multi-map strategic waypoints + bounded local A* around solid walls & visible enemy ice barriers
 * - Scheduler budget overrun degradation preserving fair vision, reaction delay, physics, and action checks
 */
public final class AiFairVisionAndMicroChecks {
    private AiFairVisionAndMicroChecks() {}

    public static void run(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");

            AiMovementChecks.run(suite, server);
            testInformationIsolationAcrossHiddenBranches(suite);
            testThreeTierReactionAndIceConeBenchmark(suite);
            testTrackingAndScheduling(suite);
            testMicroControlsAndHumanAiProtectionParity(suite);
            testTeamfightEarlyRetreatBeforeAllyDies(suite);
            AiSkirmishChecks.run(suite);
            testSprintCadence(suite, server);
            testMarksmanDisengage(suite);
            brushEscapesAndCutoffs(suite, server.overworld());
            testRealMapNavigationObstacleAvoidanceAndBudgetDegradation(suite, server);

            helper.succeed();
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            AiSchedulerBudget.setTickBudgetNanos(AiSchedulerBudget.DEFAULT_TICK_BUDGET_NANOS);
            AiSchedulerBudget.resetTelemetry();
            AiMatchRuntime.setDefaultControllerFactory(null);
            AiMatchRuntime.cleanup(server);
            if (GameManager.get() != null) {
                GameManager.get().resetToLobby(server, false);
            }
            QueueLobby.reset(server);
            suite.removePlayers();
        }
    }

    private static void testInformationIsolationAcrossHiddenBranches(ArenaFixtureChecks.Suite suite) {
        UUID selfId = UUID.fromString("00000000-0000-0000-0000-000000000101");
        UUID enemyId = UUID.fromString("00000000-0000-0000-0000-000000000202");

        // Run 3 branches with IDENTICAL seed (9001L) and visible ticks 0..10;
        // at tick 11 enemy vanishes behind corner/brush:
        // Branch 0: enemy crouches stationary in brush
        // Branch 1: enemy reverses along wall and recalls
        // Branch 2: enemy sprints straight toward tower exit
        // Because hidden movement generates NO visibleEnemy entry, all 3 branches MUST produce
        // bit-for-bit identical AI aim, movement goal, and blind-cast target for ticks 11..45!
        for (var tier : AiDifficulty.values()) {
            List<String> traceA = runHiddenBranchTrace(selfId, enemyId, tier, 9001L, 0);
            List<String> traceB = runHiddenBranchTrace(selfId, enemyId, tier, 9001L, 1);
            List<String> traceC = runHiddenBranchTrace(selfId, enemyId, tier, 9001L, 2);
            suite.check(traceA.equals(traceB) && traceA.equals(traceC),
                    tier + " hidden enemy branches yield tick-for-tick identical AI decisions");
        }

        // Verify the blind-cast extrapolated point genuinely whiffs against the reversed enemy in Branch 1!
        AiReactionBuffer buf = new AiReactionBuffer(AiDifficulty.NORMAL, 9001L);
        AiMicroEngine micro = new AiMicroEngine();
        Vec3 lastVisiblePos = new Vec3(10, 64, 10);
        Vec3 lastVisibleVel = new Vec3(0.25, 0, 0); // heading +X before vanishing
        for (long t = 0; t <= 20; t++) {
            List<AiObservation.EnemyHeroView> vis = t <= 5
                    ? List.of(enemyView(enemyId, lastVisiblePos.add(lastVisibleVel.scale(t)), lastVisibleVel, 100f, 100f, false, t))
                    : List.of();
            buf.ingest(syntheticObs(t, selfId, new Vec3(0, 64, 10), AiHeroPool.Role.MAGE, 100f, List.of(), vis, List.of()), t);
        }
        AiObservation delayed = buf.latestAvailable();
        AiMicroEngine.Decision dec = micro.evaluate(delayed, buf, new Vec3(20, 64, 10), 20);
        suite.check(dec.stance() == AiMicroEngine.Stance.PURSUE_LAST_KNOWN && dec.aimPoint() != null,
                "lost enemy enters PURSUE_LAST_KNOWN with frozen extrapolated blind-cast aim");
        // Actual enemy reversed to (-X) at x=7.0; extrapolated blind cast aims forward (+X, > 11.25) -> genuine whiff!
        Vec3 actualReversedEnemyPos = new Vec3(7.0, 64, 10);
        suite.check(dec.aimPoint().x > 11.2 && dec.aimPoint().distanceTo(actualReversedEnemyPos) > 4.0,
                "blind cast aims along frozen pre-vanish velocity and misses reversed hidden enemy: aimX=" + dec.aimPoint().x);

        // Verify portal vanish stops pursuit immediately (0 tick window).
        buf.markPortalVanish(enemyId, 20);
        var te = buf.trackedEnemy(enemyId);
        suite.check(buf.shouldStopLossPursuit(delayed, te), "invisible ink portal exit stops pursuit immediately");
    }

    private static List<String> runHiddenBranchTrace(UUID selfId, UUID enemyId, AiDifficulty tier, long seed, int branch) {
        AiReactionBuffer buf = new AiReactionBuffer(tier, seed);
        AiMicroEngine micro = new AiMicroEngine();
        List<String> trace = new ArrayList<>();
        Vec3 selfPos = new Vec3(0, 64, 10);
        Vec3 enemyPos = new Vec3(8, 64, 10);
        Vec3 enemyVel = new Vec3(0.22, 0, 0.05);

        for (long t = 0; t <= 45; t++) {
            if (t <= 10) {
                enemyPos = enemyPos.add(enemyVel);
            } else {
                // Hidden movement diverges wildly across branches, while fair vision reports empty visibleEnemies.
                if (branch == 0) enemyVel = Vec3.ZERO;
                else if (branch == 1) enemyPos = enemyPos.add(-0.25, 0, -0.1);
                else enemyPos = enemyPos.add(0.30, 0, 0.25);
            }
            List<AiObservation.EnemyHeroView> vis = t <= 10
                    ? List.of(enemyView(enemyId, enemyPos, enemyVel, 80f, 100f, false, t))
                    : List.of();
            // Changing hidden enemy private cooldowns / position does not enter fair AiObservation.
            AiObservation obs = syntheticObs(t, selfId, selfPos, AiHeroPool.Role.MAGE, 100f, List.of(), vis, List.of());
            buf.ingest(obs, t);
            AiObservation delayed = buf.latestAvailable();
            if (delayed == null) {
                trace.add(t + ":WAIT");
                continue;
            }
            AiMicroEngine.Decision dec = micro.evaluate(delayed, buf, new Vec3(30, 64, 10), t);
            String aimStr = "NONE";
            if (dec.aimPoint() != null) {
                var ang = buf.computeAim(dec.focusEnemyId(), selfPos.add(0, 1.62, 0), dec.aimPoint(), dec.aimVelocity(), 1.4);
                aimStr = String.format(java.util.Locale.ROOT, "%.3f,%.3f", ang.yaw(), ang.pitch());
            }
            trace.add(t + ":" + dec.stance() + ":" + dec.blindCastOpportunity() + ":" + aimStr
                    + ":" + String.format(java.util.Locale.ROOT, "%.2f,%.2f", dec.moveGoal().x, dec.moveGoal().z));
        }
        return trace;
    }

    private static void testThreeTierReactionAndIceConeBenchmark(ArenaFixtureChecks.Suite suite) {
        UUID selfId = UUID.randomUUID();
        UUID enemyId = UUID.randomUUID();

        // Reaction delay gradient benchmark:
        // Tick 0: enemy moves +Z (vel = +0.25); Tick 1: enemy reverses (-Z, vel = -0.25).
        // HARD (3-4t delay): tick 1 clue is NOT available at tick 1, legally available by tick 5.
        // NORMAL (5-7t delay): tick 1 clue is NOT available at tick 5, legally available by tick 8.
        // EASY (8-12t delay): tick 1 clue is NOT available at tick 8, legally available by tick 14.
        AiReactionBuffer hard = new AiReactionBuffer(AiDifficulty.HARD, 101L);
        AiReactionBuffer normal = new AiReactionBuffer(AiDifficulty.NORMAL, 101L);
        AiReactionBuffer easy = new AiReactionBuffer(AiDifficulty.EASY, 101L);

        for (long t = -16; t <= 16; t++) {
            Vec3 vel = t < 1 ? new Vec3(0, 0, 0.25) : new Vec3(0, 0, -0.25);
            Vec3 pos = new Vec3(10, 64, t < 1 ? 10 + t * 0.25 : 10 + (1 - t) * 0.25);
            var obs = syntheticObs(t, selfId, new Vec3(0, 64, 10), AiHeroPool.Role.MAGE, 100f, List.of(),
                    List.of(enemyView(enemyId, pos, vel, 100f, 100f, false, t)), List.of());
            hard.ingest(obs, t);
            normal.ingest(obs, t);
            easy.ingest(obs, t);

            if (t == 1) {
                var hTracked = hard.trackedEnemy(enemyId);
                suite.check(hTracked != null && hTracked.lastObservedTick < 1 && hTracked.lastKnownVel.z > 0,
                        "HARD at tick 1 still respects minimum causal delay");
            }
            if (t == 5) {
                var hTracked = hard.trackedEnemy(enemyId);
                suite.check(hTracked != null && hTracked.lastObservedTick >= 1 && hTracked.lastKnownVel.z < 0,
                        "HARD (3-4t delay) reacts crisply by tick 5");
                var nTracked = normal.trackedEnemy(enemyId);
                suite.check(nTracked != null && nTracked.lastObservedTick < 1 && nTracked.lastKnownVel.z > 0,
                        "NORMAL (5-7t delay) has not yet reacted at tick 5");
            }
            if (t == 8) {
                var nTracked = normal.trackedEnemy(enemyId);
                suite.check(nTracked != null && nTracked.lastObservedTick >= 1 && nTracked.lastKnownVel.z < 0,
                        "NORMAL legally reacts by tick 8");
                var eTracked = easy.trackedEnemy(enemyId);
                suite.check(eTracked != null && eTracked.lastObservedTick < 1,
                        "EASY (8-12t delay) still has not reacted at tick 8");
            }
            if (t == 14) {
                var eTracked = easy.trackedEnemy(enemyId);
                suite.check(eTracked != null && eTracked.lastObservedTick >= 1 && eTracked.lastKnownVel.z < 0,
                        "EASY legally reacts within 8-12 ticks");
            }
        }

        // Verify strict difficulty profile ordering: EASY > NORMAL > HARD in delay & aim error, HARD fastest turn.
        var pEasy = AiReactionBuffer.DifficultyProfile.of(AiDifficulty.EASY);
        var pNorm = AiReactionBuffer.DifficultyProfile.of(AiDifficulty.NORMAL);
        var pHard = AiReactionBuffer.DifficultyProfile.of(AiDifficulty.HARD);
        suite.check(pEasy.minDelayTicks() > pNorm.minDelayTicks() && pNorm.minDelayTicks() > pHard.minDelayTicks()
                        && pHard.minDelayTicks() >= 1,
                "delay ordering strictly satisfies EASY > NORMAL > HARD >= 1t");
        suite.check(pEasy.initialAimSigmaDeg() > pNorm.initialAimSigmaDeg()
                        && pNorm.initialAimSigmaDeg() > pHard.initialAimSigmaDeg(),
                "aim sigma ordering strictly satisfies EASY > NORMAL > HARD");
        suite.check(pHard.maxTurnDegPerTick() > pNorm.maxTurnDegPerTick()
                        && pNorm.maxTurnDegPerTick() > pEasy.maxTurnDegPerTick(),
                "turn speed ordering strictly satisfies HARD > NORMAL > EASY");
    }

    private static void testTrackingAndScheduling(ArenaFixtureChecks.Suite suite) {
        UUID self = new UUID(0, 100);
        UUID target = new UUID(0, 200);
        Vec3 eye = new Vec3(0, 65, 0);
        double previous = Double.POSITIVE_INFINITY;
        for (AiDifficulty difficulty : AiDifficulty.values()) {
            var buffer = new AiReactionBuffer(difficulty, 78L);
            var profile = buffer.profile();
            double error = 0;
            for (int tick = 0; tick < 90; tick++) {
                // A walking client reports zero entity velocity. Estimate lateral motion from the visible track.
                var view = enemyView(target, new Vec3(12, 64, tick * .15 - 6), Vec3.ZERO, 100, 100, false, tick);
                var obs = syntheticObs(tick, self, eye, AiHeroPool.Role.MAGE, 100, List.of(), List.of(view), List.of());
                buffer.ingest(obs, tick);
                if (tick < profile.maxDelayTicks()) continue;
                long age = tick - buffer.latestAppliedObsTick();
                suite.check(age >= profile.minDelayTicks() && age <= profile.maxDelayTicks(),
                        "each enemy clue is in the legal reaction window");
                var track = buffer.trackedEnemy(target);
                var point = track.lastKnownPos.add(0, 1, 0);
                var aim = buffer.computeAim(target, eye, point, track.lastKnownVel, 1.5);
                buffer.flushAvailable(tick);
                suite.check(aim.equals(buffer.computeAim(target, eye, point, track.lastKnownVel, 1.5)),
                        "no aim reroll or extra convergence on duplicate tick");
                if (tick < 24) continue;
                suite.check(Math.abs(track.lastKnownVel.z - .15) < 1e-5, "client walking velocity from adjacent samples");
                double expected = Math.toDegrees(Math.atan2((tick + 9) * .15 - 6, 12)) - 90;
                error += Math.abs(expected - aim.yaw());
            }
            suite.check(error < previous, "interception accuracy improves across difficulties");
            previous = error;
            buffer.resetForNewLife();
            suite.check(buffer.latestAvailable() == null && buffer.trackedEnemies().isEmpty(),
                    "respawn clears sight history and pending clues");
        }
        for (int t = 0; t < 8; t++) {
            int scheduled = 0;
            for (int seat = 0; seat < 6; seat++) if (AiSchedulerBudget.shouldRunMacro(seat, t)) scheduled++;
            suite.check(scheduled <= 1, "macro slots stagger even with six seats");
        }
        AiSchedulerBudget.resetTelemetry();
        for (int t = 0; t < 513; t++) AiSchedulerBudget.recordSpend(t, t == 0 ? 9_000_000 : 100_000);
        suite.check(AiSchedulerBudget.snapshotTelemetry().maxMs() < 1
                && AiSchedulerBudget.matchTelemetry().samples() == 513
                && AiSchedulerBudget.matchTelemetry().maxMs() == 9, "rolling and full-match timings remain distinct");
        AiSchedulerBudget.resetTelemetry();
    }

    private static void testMicroControlsAndHumanAiProtectionParity(ArenaFixtureChecks.Suite suite) {
        UUID selfId = UUID.randomUUID();
        UUID enemyId = UUID.randomUUID();
        UUID allyHumanId = UUID.randomUUID();
        UUID allyAiId = UUID.randomUUID();
        UUID towerId = UUID.randomUUID();

        // Control 1: Under enemy tower WITHOUT minions -> must RETREAT; WITH allied minions & lethal enemy -> allows dive.
        var enemyTower = new AiObservation.ObjectiveView(
                towerId, "TOWER", Faction.DESTRUCTION, 1, new Vec3(20, 64, 0), 1000f, 1000f, selfId, 10.5);
        var noMinionObs = syntheticObs(100, selfId, new Vec3(14, 64, 0), AiHeroPool.Role.VANGUARD, 85f,
                List.of(), List.of(enemyView(enemyId, new Vec3(18, 64, 0), Vec3.ZERO, 80f, 100f, false, 100)),
                List.of(enemyTower));
        AiReactionBuffer bufNoMinion = new AiReactionBuffer(AiDifficulty.HARD, 7L);
        bufNoMinion.ingest(noMinionObs, 100);
        bufNoMinion.flushAvailable(110);
        AiMicroEngine microNoMinion = new AiMicroEngine();
        var decNoMinion = microNoMinion.evaluate(bufNoMinion.latestAvailable(), bufNoMinion, new Vec3(25, 64, 0), 110);
        suite.check(decNoMinion.stance() == AiMicroEngine.Stance.RETREAT && !decNoMinion.allowTowerDive()
                        && decNoMinion.moveGoal().distanceTo(enemyTower.pos()) > enemyTower.towerRange(),
                "under enemy tower without minions triggers RETREAT with moveGoal strictly outside enemy tower ring");

        var allyMinion = new AiObservation.ObjectiveView(
                UUID.randomUUID(), "MINION", Faction.GUARDIAN, 0, new Vec3(16, 64, 0), 200f, 200f, null, 0.0);
        var towerOnMinion = new AiObservation.ObjectiveView(
                towerId, "TOWER", Faction.DESTRUCTION, 1, new Vec3(20, 64, 0), 1000f, 1000f, allyMinion.id(), 10.5);
        var withMinionObs = syntheticObs(100, selfId, new Vec3(14, 64, 0), AiHeroPool.Role.VANGUARD, 85f,
                List.of(), List.of(enemyView(enemyId, new Vec3(18, 64, 0), Vec3.ZERO, 15f, 100f, false, 100)),
                List.of(towerOnMinion, allyMinion));
        AiReactionBuffer bufWithMinion = new AiReactionBuffer(AiDifficulty.HARD, 7L);
        bufWithMinion.ingest(withMinionObs, 100);
        bufWithMinion.flushAvailable(110);
        AiMicroEngine microWithMinion = new AiMicroEngine();
        var decWithMinion = microWithMinion.evaluate(bufWithMinion.latestAvailable(), bufWithMinion, new Vec3(25, 64, 0), 110);
        suite.check(decWithMinion.stance() == AiMicroEngine.Stance.ENGAGE && decWithMinion.allowTowerDive(),
                "with allied minions tanking tower and lethal target, Vanguard commits");

        // Control 2 & 3: Healthy ally vs Endangered ally + Human vs AI identity swap parity!
        var healthyAlly = new AiObservation.AllyHeroView(
                allyHumanId, "luoxia", AiHeroPool.Role.RANGED_DPS, new Vec3(4, 64, 0), Vec3.ZERO,
                95f, 100f, 0f, true, 0, false, false);
        var endangeredHuman = new AiObservation.AllyHeroView(
                allyHumanId, "luoxia", AiHeroPool.Role.RANGED_DPS, new Vec3(4, 64, 0), Vec3.ZERO,
                22f, 100f, 0f, true, 0, true, false);
        var endangeredAi = new AiObservation.AllyHeroView(
                allyAiId, "luoxia", AiHeroPool.Role.RANGED_DPS, new Vec3(4, 64, 0), Vec3.ZERO,
                22f, 100f, 0f, true, 0, true, false);
        var diverObs = syntheticObs(200, selfId, new Vec3(0, 64, 0), AiHeroPool.Role.SUPPORT, 100f,
                List.of(endangeredHuman),
                List.of(enemyView(enemyId, new Vec3(6, 64, 0), Vec3.ZERO, 90f, 100f, false, 200)),
                List.of());
        AiReactionBuffer diverBuf = new AiReactionBuffer(AiDifficulty.NORMAL, 11L);
        diverBuf.ingest(diverObs, 200);
        diverBuf.flushAvailable(215);

        double healthyScore = AiMicroEngine.allyProtectionPriority(healthyAlly, diverBuf.trackedEnemies());
        double humanScore = AiMicroEngine.allyProtectionPriority(endangeredHuman, diverBuf.trackedEnemies());
        double aiScore = AiMicroEngine.allyProtectionPriority(endangeredAi, diverBuf.trackedEnemies());
        suite.check(humanScore > healthyScore + 2.0, "endangered ally gets markedly higher peel priority than healthy ally");
        suite.check(Double.compare(humanScore, aiScore) == 0,
                "swapping human vs AI teammate identity produces identical protection priority: " + humanScore + " vs " + aiScore);

        AiMicroEngine peelEngine = new AiMicroEngine();
        var peelDec = peelEngine.evaluate(diverBuf.latestAvailable(), diverBuf, new Vec3(20, 64, 0), 215);
        suite.check(peelDec.stance() == AiMicroEngine.Stance.PEEL_ALLY && allyHumanId.equals(peelDec.protectAllyId()),
                "support turns to PEEL_ALLY when ally is critically endangered by diver");
    }

    private static void testTeamfightEarlyRetreatBeforeAllyDies(ArenaFixtureChecks.Suite suite) {
        UUID selfId = UUID.randomUUID();
        UUID ally1 = UUID.randomUUID();
        UUID ally2 = UUID.randomUUID();
        UUID enemy1 = UUID.randomUUID();
        UUID enemy2 = UUID.randomUUID();
        UUID enemy3 = UUID.randomUUID();

        // Scenario A: 3v3 full-alive clash (ALL 3 allies still alive!) where squishy Mage drops to 42% HP.
        // Must disengage to RETREAT BEFORE any teammate dies (instead of fighting to 0% HP)!
        var aliveAllyA = new AiObservation.AllyHeroView(
                ally1, "chixiao", AiHeroPool.Role.VANGUARD, new Vec3(3, 64, 2), Vec3.ZERO,
                70f, 100f, 0f, true, 0, false, false);
        var aliveAllyB = new AiObservation.AllyHeroView(
                ally2, "qingluo", AiHeroPool.Role.SUPPORT, new Vec3(-2, 64, -2), Vec3.ZERO,
                75f, 100f, 0f, true, 0, false, false);
        var threeEnemies = List.of(
                enemyView(enemy1, new Vec3(8, 64, 0), Vec3.ZERO, 85f, 100f, false, 300),
                enemyView(enemy2, new Vec3(10, 64, 3), Vec3.ZERO, 90f, 100f, false, 300),
                enemyView(enemy3, new Vec3(11, 64, -3), Vec3.ZERO, 80f, 100f, false, 300));
        var mage3v3Obs = syntheticObs(300, selfId, new Vec3(0, 64, 0), AiHeroPool.Role.MAGE, 42f,
                List.of(aliveAllyA, aliveAllyB), threeEnemies, List.of());
        AiReactionBuffer buf3v3 = new AiReactionBuffer(AiDifficulty.NORMAL, 17L);
        buf3v3.ingest(mage3v3Obs, 300);
        buf3v3.flushAvailable(315);
        AiMicroEngine micro3v3 = new AiMicroEngine();
        var dec3v3 = micro3v3.evaluate(buf3v3.latestAvailable(), buf3v3, new Vec3(20, 64, 0), 315);
        suite.check(dec3v3.stance() == AiMicroEngine.Stance.RETREAT,
                "3v3 squishy at 42% HP retreats BEFORE any teammate dies (got " + dec3v3.stance() + ")");

        // Retreat exit hysteresis: healing slightly to 52% while enemies are still 8 blocks away must STAY in RETREAT!
        var mageStillPressured = syntheticObs(345, selfId, new Vec3(-1, 64, 0), AiHeroPool.Role.MAGE, 52f,
                List.of(aliveAllyA, aliveAllyB), threeEnemies, List.of());
        buf3v3.ingest(mageStillPressured, 345);
        buf3v3.flushAvailable(360);
        var decHysteresis = micro3v3.evaluate(buf3v3.latestAvailable(), buf3v3, new Vec3(20, 64, 0), 360);
        suite.check(decHysteresis.stance() == AiMicroEngine.Stance.RETREAT,
                "retreating AI does not flip back to fight at 52% HP while enemies remain within 14b");

        // Scenario B: 3v3 frontline taking rapid focus burst (72% -> 46% HP within 0.5s, all allies still alive)
        // must disengage early rather than dying during reaction latency!
        AiReactionBuffer burstBuf = new AiReactionBuffer(AiDifficulty.NORMAL, 23L);
        AiMicroEngine burstMicro = new AiMicroEngine();
        var preBurst = syntheticObs(400, selfId, new Vec3(0, 64, 0), AiHeroPool.Role.VANGUARD, 72f,
                List.of(aliveAllyA, aliveAllyB), threeEnemies, List.of());
        burstBuf.ingest(preBurst, 400);
        burstBuf.flushAvailable(410);
        burstMicro.evaluate(burstBuf.latestAvailable(), burstBuf, new Vec3(20, 64, 0), 410);

        var postBurst = syntheticObs(410, selfId, new Vec3(0, 64, 0), AiHeroPool.Role.VANGUARD, 46f,
                List.of(aliveAllyA, aliveAllyB), threeEnemies, List.of());
        burstBuf.ingest(postBurst, 410);
        burstBuf.flushAvailable(420);
        var decBurst = burstMicro.evaluate(burstBuf.latestAvailable(), burstBuf, new Vec3(20, 64, 0), 420);
        suite.check(decBurst.stance() == AiMicroEngine.Stance.RETREAT,
                "3v3 frontline taking >=20% burst within 1s disengages at 46% HP before dying (got " + decBurst.stance() + ")");

        // Scenario C: Melee ASSASSIN (Tianxing) closes cleanly into melee range (~1.8b) instead of hovering at 5.5b,
        // and HARD actively dodges incoming visible enemy projectiles laterally!
        var singleEnemy = List.of(enemyView(enemy1, new Vec3(8, 64, 0), Vec3.ZERO, 100f, 100f, false, 500));
        var assassinObs = syntheticObs(500, selfId, new Vec3(0, 64, 0), AiHeroPool.Role.ASSASSIN, 100f,
                List.of(), singleEnemy, List.of());
        AiReactionBuffer hardAssassinBuf = new AiReactionBuffer(AiDifficulty.HARD, 31L);
        hardAssassinBuf.ingest(assassinObs, 500);
        hardAssassinBuf.flushAvailable(510);
        AiMicroEngine assassinMicro = new AiMicroEngine();
        var decAssassin = assassinMicro.evaluate(hardAssassinBuf.latestAvailable(), hardAssassinBuf, new Vec3(20, 64, 0), 510);
        suite.check(decAssassin.stance() == AiMicroEngine.Stance.ENGAGE
                        && decAssassin.moveGoal().distanceTo(new Vec3(8, 64, 0)) <= 4.5,
                "ASSASSIN closes decisively toward enemy instead of backing off at 5.5b");

        // Incoming projectile along -X toward self at (0, 64, 0) from (7, 64, 0): HARD sidesteps laterally (|z| >= 2.0)!
        var hazard = new AiObservation.HazardView(new Vec3(7, 64, 0), new Vec3(-1, 0, 0), 1.4, 520);
        var dodgeObs = new AiObservation(
                520, assassinObs.self(), List.of(), singleEnemy, List.of(), List.of(), List.of(),
                List.of(hazard), List.of(), assassinObs.arena());
        hardAssassinBuf.ingest(dodgeObs, 520);
        hardAssassinBuf.flushAvailable(530);
        var decDodge = assassinMicro.evaluate(hardAssassinBuf.latestAvailable(), hardAssassinBuf, new Vec3(20, 64, 0), 530);
        suite.check(Math.abs(decDodge.moveGoal().z) >= 2.0,
                "HARD AI sidesteps incoming visible enemy projectile laterally (goalZ=" + decDodge.moveGoal().z + ")");

        // Scenario D: Lone enemy visible at 34 blocks (within 40b sight range) -> AI actively advances/engages instead of ignoring beyond 28b!
        var farEnemy = List.of(enemyView(enemy1, new Vec3(34, 64, 0), Vec3.ZERO, 100f, 100f, false, 560));
        var farObs = syntheticObs(560, selfId, new Vec3(0, 64, 0), AiHeroPool.Role.VANGUARD, 100f,
                List.of(), farEnemy, List.of());
        AiReactionBuffer farBuf = new AiReactionBuffer(AiDifficulty.HARD, 37L);
        farBuf.ingest(farObs, 560);
        farBuf.flushAvailable(570);
        AiMicroEngine farMicro = new AiMicroEngine();
        var decFar = farMicro.evaluate(farBuf.latestAvailable(), farBuf, new Vec3(0, 64, 0), 570);
        suite.check(decFar.stance() == AiMicroEngine.Stance.ENGAGE && decFar.moveGoal().x > 25.0,
                "AI actively engages lone visible enemy at 34b instead of camping under tower (goalX=" + decFar.moveGoal().x + ")");

        // Scenario E: Wave-first laning discipline! When an active enemy minion wave is right at mid (x=4)
        // and a healthy enemy hero is 28b off to the side (x=28), AI stays on the wave instead of chasing off-lane!
        var activeMidMinion = new AiObservation.ObjectiveView(
                UUID.randomUUID(), "MINION", Faction.DESTRUCTION, 0, new Vec3(4, 64, 0), 120f, 300f, null, 0.0);
        var sideHero = List.of(enemyView(enemy1, new Vec3(28, 64, 10), Vec3.ZERO, 95f, 100f, false, 580));
        var waveFirstObs = syntheticObs(580, selfId, new Vec3(0, 64, 0), AiHeroPool.Role.VANGUARD, 100f,
                List.of(), sideHero, List.of(activeMidMinion));
        AiReactionBuffer waveBuf = new AiReactionBuffer(AiDifficulty.HARD, 41L);
        waveBuf.ingest(waveFirstObs, 580);
        waveBuf.flushAvailable(585);
        AiMicroEngine waveMicro = new AiMicroEngine();
        var decWave = waveMicro.evaluate(waveBuf.latestAvailable(), waveBuf, new Vec3(3, 64, 0), 585);
        suite.check(decWave.focusEnemyId() == null && decWave.moveGoal().distanceTo(new Vec3(3, 64, 0)) <= 1.0,
                "AI farms active dying minion wave instead of abandoning lane to chase healthy hero 28b away: focus=" + decWave.focusEnemyId());

        // Scenario F: Wall-occluded ranged target (!hasLineOfSight)! Ranged DPS at 12b behind a pillar/hill
        // MUST advance/reposition toward enemy to open sightline instead of freezing at 12b shooting rock!
        var wallBlockedEnemy = List.of(new AiObservation.EnemyHeroView(
                enemy1, "hanze", AiHeroPool.Role.MAGE, new Vec3(12, 64, 0), Vec3.ZERO, 0f,
                95f, 100f, 0f, false, false, null, 590, false));
        var losBlockedObs = syntheticObs(590, selfId, new Vec3(0, 64, 0), AiHeroPool.Role.RANGED_DPS, 100f,
                List.of(), wallBlockedEnemy, List.of());
        AiReactionBuffer losBuf = new AiReactionBuffer(AiDifficulty.HARD, 42L);
        losBuf.ingest(losBlockedObs, 590);
        losBuf.flushAvailable(595);
        AiMicroEngine losMicro = new AiMicroEngine();
        var decLos = losMicro.evaluate(losBuf.latestAvailable(), losBuf, new Vec3(0, 64, 0), 595);
        suite.check(decLos.moveGoal().x >= 10.0,
                "ranged AI with blocked 3D line-of-sight repositions around obstacle instead of freezing behind wall (goalX=" + decLos.moveGoal().x + ")");
    }

    private static void testMarksmanDisengage(ArenaFixtureChecks.Suite suite) {
        UUID self = UUID.randomUUID(), diver = UUID.randomUUID(), bait = UUID.randomUUID();
        Vec3 pos = new Vec3(0, 64, 0);
        var role = AiHeroPool.Role.RANGED_DPS;
        var healthy = enemyView(diver, pos.add(5, 0, 0), Vec3.ZERO, 95, 100, false, 600);
        var weak = enemyView(bait, pos.add(12, 0, 0), Vec3.ZERO, 12, 100, false, 600);
        var frontline = new AiObservation.AllyHeroView(UUID.randomUUID(), "chixiao", AiHeroPool.Role.VANGUARD,
                pos.add(3, 0, 0), Vec3.ZERO, 90, 100, 0, true, 0, false, false);
        for (var difficulty : AiDifficulty.values()) {
            var memory = new AiReactionBuffer(difficulty, 45L);
            var micro = new AiMicroEngine();
            var losing = syntheticObs(600, self, pos, role, 52, List.of(), List.of(healthy, weak), List.of());
            memory.ingest(losing, 615);
            var decision = micro.evaluate(losing, memory, weak.pos(), 615);
            suite.check(decision.stance() == AiMicroEngine.Stance.RETREAT && diver.equals(decision.focusEnemyId())
                            && decision.moveGoal().x < pos.x && !decision.allowTowerDive(),
                    difficulty + " ignores a low-HP decoy and retreats from the closest pursuer");

            var chasing = syntheticObs(630, self, pos.add(-13, 0, 0), role, 52,
                    List.of(), List.of(healthy), List.of());
            memory.ingest(chasing, 645);
            suite.check(micro.evaluate(chasing, memory, healthy.pos(), 645).stance() == AiMicroEngine.Stance.RETREAT,
                    difficulty + " keeps disengaging at 18 blocks even after the stance lock expires");

            var covered = syntheticObs(660, self, pos, role, 52, List.of(frontline), List.of(healthy), List.of());
            memory.ingest(covered, 675);
            suite.check(micro.evaluate(covered, memory, healthy.pos(), 675).stance() != AiMicroEngine.Stance.RETREAT,
                    difficulty + " resumes combat behind an ally");

            var winning = syntheticObs(690, self, pos, role, 85, List.of(), List.of(weak), List.of());
            memory.ingest(winning, 705);
            var finish = micro.evaluate(winning, memory, weak.pos(), 705);
            suite.check(finish.stance() == AiMicroEngine.Stance.POKE && bait.equals(finish.focusEnemyId()),
                    difficulty + " keeps shooting a lone finishable target");
        }
    }

    /** Local geometry with a genuine navigation grid. Every player and device is a released observation. */
    private static void brushEscapesAndCutoffs(ArenaFixtureChecks.Suite suite, ServerLevel level) {
        var center = new Vec3(836.5, 64, 240.5);
        var base = BlockPos.containing(center);
        var patch = new BrushInfo("garden", base.offset(-2, 0, -1), base.offset(2, 2, 1));
        var scouting = new AiObservation.Scouting(List.of(patch), List.of(), List.of());
        var home = center.add(-24, 0, 0);
        for (int x = -13; x <= 14; x++) for (int z = -5; z <= 7; z++) {
            level.setBlockAndUpdate(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            for (int y = 0; y <= 3; y++) level.setBlockAndUpdate(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
        }
        var self = new UUID(0, 41);
        var other = new UUID(0, 42);
        var enemy = new UUID(0, 43);
        var from = center.add(6, 0, 0);
        var chaser = enemyView(enemy, from.add(7, 0, 0), new Vec3(-.24, 0, 0), 95, 100, false, 100);
        var low = syntheticObs(100, self, from, AiHeroPool.Role.BRUISER, 17, List.of(), List.of(chaser), List.of());
        var retreat = withGarden(low, center, scouting, List.of());
        AiArenaNavGrid.clear();
        try {
            AiArenaNavGrid.ensureReady(level, retreat, 100);
            for (var tier : AiDifficulty.values()) {
                var buffer = new AiReactionBuffer(tier, 71L);
                buffer.ingest(retreat, 115);
                var dec = new AiMicroEngine().evaluate(buffer.latestAvailable(), buffer, home, true, 115);
                boolean deliberate = tier != AiDifficulty.EASY;
                suite.check(dec.protectConcealment() == deliberate && dec.moveGoal().equals(deliberate ? center : home)
                        && (!deliberate || dec.focusEnemyId() == null && dec.aimPoint() == null && !dec.blindCastOpportunity()),
                        tier + " chooses a bounded brush detour and withholds attacks during the approach");
            }
            // The industrial scout is thirteen blocks from cover. Verify the
            // longer retreat on actual walkable tiles, including the edge case.
            var normalMemory = new AiReactionBuffer(AiDifficulty.NORMAL, 71L);
            Vec3 distant = center.add(13, 0, 0);
            var behind = enemyView(enemy, distant.add(8, 0, 0), new Vec3(-.24, 0, 0), 95, 100, false, 100);
            var fleeing = withGarden(syntheticObs(100, self, distant, AiHeroPool.Role.MAGE, 33,
                    List.of(), List.of(behind), List.of()), center, scouting, List.of());
            normalMemory.ingest(fleeing, 115);
            var cross = new AiMicroEngine().evaluate(fleeing, normalMemory, home, true, 115);
            suite.check(cross.protectConcealment() && center.equals(cross.moveGoal()),
                    "normal ranged retreat uses an open, homeward grass junction from a scout's distance");
            var inFog = withGarden(syntheticObs(100, self, distant, AiHeroPool.Role.MAGE, 33,
                    List.of(), List.of(), List.of()), center, scouting, List.of());
            var fogMemory = new AiReactionBuffer(AiDifficulty.NORMAL, 73L);
            fogMemory.ingest(inFog, 115);
            var retreating = new AiMicroEngine();
            suite.check(retreating.evaluate(inFog, fogMemory, home, true, 115).protectConcealment(),
                    "wounded recovery crosses grass on its existing route without inventing an enemy");
            var outside = withGarden(syntheticObs(100, self, center.add(-6, 0, 0), AiHeroPool.Role.MAGE, 33,
                    List.of(), List.of(), List.of()), center, scouting, List.of());
            suite.check(!retreating.evaluate(outside, fogMemory, home, true, 121).protectConcealment(),
                    "never backtrack into grass behind the retreat");
            var memory = new AiReactionBuffer(AiDifficulty.HARD, 71L);
            memory.ingest(retreat, 115);
            var engine = new AiMicroEngine();
            var auto = engine.evaluate(retreat, memory, home, 115);
            suite.check(auto.stance() == AiMicroEngine.Stance.RETREAT && auto.protectConcealment(),
                    "critical health selects cover even before a fountain order");
            var pressured = withGarden(syntheticObs(100, self, from, AiHeroPool.Role.BRUISER, 43,
                    List.of(), List.of(chaser), List.of()), center, scouting, List.of());
            var proactive = new AiMicroEngine().evaluate(pressured, memory, home, 115);
            suite.check(proactive.protectConcealment() && proactive.moveGoal().equals(center),
                    "a wounded isolated seat seeing a healthier pursuer close the gap breaks off before critical HP");
            var inside = syntheticObs(118, self, center, AiHeroPool.Role.BRUISER, 17, List.of(), List.of(chaser), List.of());
            var covered = withGarden(inside, center, scouting, List.of());
            var tagged = withGarden(inside, center, new AiObservation.Scouting(List.of(patch), List.of(), List.of(), true), List.of());
            suite.check(engine.evaluate(covered, memory, home, true, 118).moveGoal().equals(center),
                    "safe concealment buys a brief break in pursuit");
            var exposed = engine.evaluate(tagged, memory, home, true, 122);
            suite.check(exposed.protectConcealment() && exposed.moveGoal().equals(home),
                    "exposed inside brush keeps moving and does not attack to renew the reveal");
            suite.check(engine.evaluate(covered, memory, home, true, 140).moveGoal().equals(home),
                    "a retreat never parks in the brush indefinitely");

            var trapped = new AiObservation.Scouting(List.of(patch), List.of(), List.of(new DeviceView(center, true)));
            var warded = new AiObservation.Scouting(List.of(patch), List.of(), List.of(new DeviceView(center, false)));
            var ice = new AiObservation.BarrierView(1, false, center.add(3, 0, 0), new Vec3(1, 0, 0), 4, .4, 40);
            var tower = new AiObservation.ObjectiveView(new UUID(0, 47), "TOWER", Faction.DESTRUCTION,
                    1, center, 800, 800, null, 4);
            var unsafe = withGarden(syntheticObs(100, self, from, AiHeroPool.Role.BRUISER, 17,
                    List.of(), List.of(chaser), List.of(tower)), center, scouting, List.of());
            for (var blocked : List.of(withGarden(low, center, trapped, List.of()), withGarden(low, center, warded, List.of()),
                    withGarden(low, center, scouting, List.of(ice)), unsafe,
                    withGarden(low, center, AiObservation.Scouting.NONE, List.of()))) {
                var fallback = new AiMicroEngine().evaluate(blocked, memory, home, true, 115);
                suite.check(!fallback.protectConcealment() && fallback.moveGoal().equals(home),
                        "known devices, an ice wall, a tower or a map with no tactical grass preserve the recovery route");
            }

            Vec3 back = center.add(-9, 0, 0), wing = center.add(-6, 0, 5);
            var first = brushChase(center, scouting, self, back, other, wing, enemy, AiDifficulty.HARD, true);
            var second = brushChase(center, scouting, other, wing, self, back, enemy, AiDifficulty.HARD, true);
            var normal = brushChase(center, scouting, other, wing, self, back, enemy, AiDifficulty.NORMAL, true);
            var visible = brushChase(center, scouting, other, wing, self, back, enemy, AiDifficulty.HARD, false);
            suite.check(first.stance() == AiMicroEngine.Stance.PURSUE_LAST_KNOWN && first.moveGoal().x < center.x - 2.5
                    && second.stance() == first.stance() && second.moveGoal().x > center.x + 2.5
                    && second.moveGoal().z > center.z + 1.5 && first.aimPoint().equals(second.aimPoint()),
                    "two hard seats split the near and far edges but extrapolate from the same last sighting");
            suite.check(normal.moveGoal().x < center.x && visible.moveGoal().x > center.x,
                    "normal screens the entrance, hard can cut off a visible fleeing opponent");
        } finally {
            AiArenaNavGrid.clear();
        }
    }

    private static AiMicroEngine.Decision brushChase(Vec3 center, AiObservation.Scouting scouting,
            UUID me, Vec3 here, UUID other, Vec3 there, UUID enemy, AiDifficulty tier, boolean lost) {
        var friend = new AiObservation.AllyHeroView(other, "chixiao", AiHeroPool.Role.BRUISER, there,
                Vec3.ZERO, 100, 100, 0, true, 0, false, false, 5);
        var runner = enemyView(enemy, center.add(-3.3, 0, 0), new Vec3(.21, 0, 0), 24, 100, false, 200);
        var memory = new AiReactionBuffer(tier, 171L);
        memory.ingest(withGarden(syntheticObs(200, me, here, AiHeroPool.Role.BRUISER, 95,
                List.of(friend), List.of(runner), List.of()), center, scouting, List.of()), 210);
        if (lost) memory.ingest(withGarden(syntheticObs(201, me, here, AiHeroPool.Role.BRUISER, 95,
                List.of(friend), List.of(), List.of()), center, scouting, List.of()), 211);
        return new AiMicroEngine().evaluate(memory.latestAvailable(), memory, center, lost ? 211 : 210);
    }

    private static AiObservation withGarden(AiObservation sample, Vec3 center, AiObservation.Scouting scouting,
            List<AiObservation.BarrierView> walls) {
        var arena = new AiObservation.ArenaContext(sample.tick(), MatchTempo.CHERRY_V3,
                center.add(-24, 0, 0), center.add(24, 0, 0), center.add(-20, 0, 0), center.add(20, 0, 0),
                List.of(center), false, false, false, 1, 0);
        return new AiObservation(sample.tick(), sample.self(), sample.allies(), sample.visibleEnemies(), sample.objectives(),
                List.of(), walls, sample.visibleHazards(), List.of(), arena, List.of(), AiObservation.OwnerHints.NONE,
                List.of(), List.of(), List.of(), List.of(), List.of(), scouting);
    }

    private static void testSprintCadence(ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        ServerLevel level = server.overworld();
        Vec3 start = new Vec3(810.5, 64, 240.5);
        Vec3 goal = start.add(46, 0, 46);
        // A diagonal crosses the 10-cell path joins where the old navigation skipped a landing.
        for (int i = -2; i <= 48; i++) {
            for (int side = -3; side <= 3; side++) {
                BlockPos floor = BlockPos.containing(start).offset(i, -1, i + side);
                level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                for (int h = 1; h <= 4; h++) level.setBlockAndUpdate(floor.above(h), Blocks.AIR.defaultBlockState());
            }
        }
        AiArenaNavGrid.clear();
        var nav = new AiNavigator();
        var hero = sprintRunner(server, start, "ai_sprint");
        var held = sprintRunner(server, start, "held_jump");
        try {
            var speed = hero.getAttribute(Attributes.MOVEMENT_SPEED);
            var haste = new AttributeModifier(Identifier.parse("myriad:test_haste"), 1.80,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
            List<Vec3> lane = List.of(start, goal);
            int jumps = 0;
            for (int t = 0; t < 120; t++) {
                long gt = 14000L + t;
                if (t == 96) speed.addTransientModifier(haste);
                var obs = syntheticObsWithWaypoints(gt, hero.getUUID(), hero.position(), lane, MatchTempo.CHERRY_V3);
                var cmd = nav.step(level, hero, obs, goal, false, true, gt);
                hero.motion().submitNavigation(cmd.move(), hero.getYRot(), gt);
                hero.motion().submitAim(cmd.desiredYaw(), 0.0f, 28.0f, gt);
                boolean grounded = hero.onGround();
                hero.tickAuthoritative(gt);
                if (t < 96) {
                    held.motion().submitMove(new AiMotionController.MoveInput(1, 0, true, true, false), gt);
                    held.tickAuthoritative(gt);
                    if (grounded && !hero.onGround()) jumps++;
                    suite.check(Math.abs(hero.getY() - held.getY()) < 1.0E-5,
                            "flat sprint matches held jump through diagonal waypoints at tick " + t);
                } else {
                    suite.check(hero.isSprinting() && hero.onGround() && !cmd.move().jump(),
                            "departure haste stays grounded at tick " + t);
                }
            }
            suite.check(jumps == 8 && hero.position().distanceTo(held.position()) > 18,
                    "eight consecutive jumps followed by a full-speed grounded sprint");
            speed.removeModifier(haste.id());
            var obs = syntheticObsWithWaypoints(14120L, hero.getUUID(), hero.position(), lane, MatchTempo.CHERRY_V3);
            suite.check(nav.step(level, hero, obs, goal, false, true, 14120L).move().jump(),
                    "jump resumes as haste expires even with the vanilla sprint modifier active");
            speed.setBaseValue(0.136);
            suite.check(!nav.step(level, hero, obs, goal, false, true, 14121L).move().jump(),
                    "sustained speed above the crossover skips travel jumps without a haste buff");
        } finally {
            held.discardEphemeralResources();
            hero.discardEphemeralResources();
            AiArenaNavGrid.clear();
        }
    }

    private static AiHeroPlayer sprintRunner(MinecraftServer server, Vec3 start, String name) {
        var hero = new AiHeroPlayer(server, server.overworld(), new com.mojang.authlib.GameProfile(UUID.randomUUID(), name),
                UUID.randomUUID(), 9, "[AI] 跑跳验证");
        hero.setPos(start);
        hero.setYRot(-45.0f);
        hero.setOnGround(true);
        hero.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.12);
        return hero;
    }

    private static void testRealMapNavigationObstacleAvoidanceAndBudgetDegradation(
            ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        ServerLevel level = server.overworld();

        // 1. Dynamic multi-map strategic waypoints (Cherry Flat vs Cherry Compact coordinates).
        UUID selfId = UUID.randomUUID();
        var flatObs = syntheticObsWithWaypoints(1, selfId, new Vec3(0, 64, 0),
                List.of(new Vec3(0, 64, 0), new Vec3(40, 64, 0), new Vec3(80, 64, 0)), MatchTempo.CHERRY_V4);
        var compactObs = syntheticObsWithWaypoints(1, selfId, new Vec3(0, 64, 0),
                List.of(new Vec3(0, 64, 0), new Vec3(0, 64, 25), new Vec3(0, 64, 50)), MatchTempo.CHERRY_V3);
        Vec3 flatStep = AiNavigator.nextStrategicWaypoint(flatObs, new Vec3(80, 64, 0));
        Vec3 compactStep = AiNavigator.nextStrategicWaypoint(compactObs, new Vec3(0, 64, 50));
        suite.check(flatStep.x == 40.0 && compactStep.z == 25.0,
                "navigator dynamically reads active map waypoints without hardcoded coordinates");

        // 2. Bounded local A* navigates around a solid stone wall without wall-clipping!
        BlockPos origin = new BlockPos(120, 64, 120);
        for (int dx = -2; dx <= 8; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                level.setBlockAndUpdate(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(origin.offset(dx, 0, dz), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(origin.offset(dx, 1, dz), Blocks.AIR.defaultBlockState());
            }
        }
        // Build a 3-block wide solid wall at dx=3, dz=-1..1 (height 2).
        for (int dz = -1; dz <= 1; dz++) {
            level.setBlockAndUpdate(origin.offset(3, 0, dz), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(origin.offset(3, 1, dz), Blocks.STONE.defaultBlockState());
        }
        Vec3 start = Vec3.atBottomCenterOf(origin);
        Vec3 goal = Vec3.atBottomCenterOf(origin.offset(6, 0, 0));
        var navObs = syntheticObs(10, selfId, start, AiHeroPool.Role.VANGUARD, 100f, List.of(), List.of(), List.of());
        List<Vec3> path = AiNavigator.planLocalAStar(level, start, goal, navObs, true, AiSchedulerBudget.DEFAULT_MAX_ASTAR_NODES);
        suite.check(path.size() >= 3, "bounded A* computed multi-step detour around solid wall");
        for (Vec3 wp : path) {
            BlockPos bp = BlockPos.containing(wp);
            suite.check(level.getBlockState(bp).getCollisionShape(level, bp).isEmpty(),
                    "A* path never clips through solid wall blocks: " + bp);
        }

        // 2b. Walkable real-map surfaces: bottom slabs & dirt paths MUST be traversable by bounded A*!
        BlockPos slabOrigin = new BlockPos(120, 64, 134);
        for (int dx = 0; dx <= 6; dx++) {
            level.setBlockAndUpdate(slabOrigin.offset(dx, -1, 0), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(slabOrigin.offset(dx, 0, 0),
                    (dx >= 2 && dx <= 4) ? Blocks.SMOOTH_STONE_SLAB.defaultBlockState() : Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(slabOrigin.offset(dx, 1, 0), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(slabOrigin.offset(dx, 2, 0), Blocks.AIR.defaultBlockState());
        }
        Vec3 slabStart = Vec3.atBottomCenterOf(slabOrigin);
        Vec3 slabGoal = Vec3.atBottomCenterOf(slabOrigin.offset(6, 0, 0));
        var slabObs = syntheticObs(12, selfId, slabStart, AiHeroPool.Role.VANGUARD, 100f, List.of(), List.of(), List.of());
        List<Vec3> slabPath = AiNavigator.planLocalAStar(level, slabStart, slabGoal, slabObs, true, 64);
        suite.check(!slabPath.isEmpty() && slabPath.getLast().distanceTo(slabGoal) <= 2.0,
                "bounded A* smoothly traverses bottom slabs / stairs on real maps: end=" + slabPath.getLast());

        // 2c. 2-block-tall platform ledge with side stairs: A* must detour around the 2-block wall via the stairs!
        BlockPos ledgeOrigin = new BlockPos(120, 64, 144);
        for (int dx = 0; dx <= 6; dx++) {
            for (int dz = -1; dz <= 3; dz++) {
                level.setBlockAndUpdate(ledgeOrigin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlockAndUpdate(ledgeOrigin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        // Build 2-block-high platform at dx=3..6, dz=-1..1 (top standable at y=66).
        for (int dx = 3; dx <= 6; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlockAndUpdate(ledgeOrigin.offset(dx, 0, dz), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(ledgeOrigin.offset(dx, 1, dz), Blocks.STONE.defaultBlockState());
            }
        }
        // Build 2-step side stairs at dz=2: dx=2 (y=64 solid -> stand y=65), dx=3 (y=64..65 solid -> stand y=66).
        level.setBlockAndUpdate(ledgeOrigin.offset(2, 0, 2), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(ledgeOrigin.offset(3, 0, 2), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(ledgeOrigin.offset(3, 1, 2), Blocks.STONE.defaultBlockState());
        Vec3 ledgeStart = Vec3.atBottomCenterOf(ledgeOrigin);
        Vec3 ledgeGoal = Vec3.atBottomCenterOf(ledgeOrigin.offset(5, 2, 0));
        var ledgeObs = syntheticObs(14, selfId, ledgeStart, AiHeroPool.Role.VANGUARD, 100f, List.of(), List.of(), List.of());
        List<Vec3> ledgePath = AiNavigator.planLocalAStar(level, ledgeStart, ledgeGoal, ledgeObs, true, 160);
        suite.check(!ledgePath.isEmpty() && ledgePath.getLast().distanceTo(ledgeGoal) <= 2.2,
                "bounded A* climbs side stairs onto 2-block-tall platform instead of stalling against ledge: end=" + ledgePath.getLast());

        // 2d. Real-map chasm & side-bridge routing (mimics Cherry Front's mid-to-Rift-Crab chasm!):
        // Two stone islands at z=160..164 and z=174..178 separated by an open chasm at z=165..173,
        // connected ONLY by a side bridge at x=136..139! AiArenaNavGrid must route across the bridge!
        BlockPos chasmOrigin = new BlockPos(120, 64, 160);
        for (int dx = -4; dx <= 20; dx++) {
            for (int dz = 0; dz <= 18; dz++) {
                boolean northIsland = dz <= 4;
                boolean southIsland = dz >= 14;
                boolean eastBridge = dx >= 14 && dx <= 18;
                boolean hasFloor = northIsland || southIsland || eastBridge;
                level.setBlockAndUpdate(chasmOrigin.offset(dx, -1, dz),
                        hasFloor ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlockAndUpdate(chasmOrigin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        Vec3 northStart = Vec3.atBottomCenterOf(chasmOrigin.offset(0, 0, 2));
        Vec3 southCrab = Vec3.atBottomCenterOf(chasmOrigin.offset(0, 0, 16));
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();
        var chasmObs = syntheticObsWithWaypoints(16, selfId, northStart,
                List.of(northStart, Vec3.atBottomCenterOf(chasmOrigin.offset(18, 0, 9)), southCrab),
                MatchTempo.CHERRY_V3);
        var navGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, chasmObs, 16);
        List<Vec3> bridgePath = navGrid.planMacroPath(northStart, southCrab, chasmObs, false);
        boolean crossedEastBridge = bridgePath.stream().anyMatch(p -> p.x >= chasmOrigin.getX() + 12.0);
        suite.check(!bridgePath.isEmpty() && crossedEastBridge && bridgePath.getLast().distanceTo(southCrab) <= 3.0,
                "AiArenaNavGrid routes around open chasm across side bridge to Boss Island: waypoints=" + bridgePath.size());
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();

        // A second crossing opens beside us. Reuse one mesh and change only the
        // released wall observation, so a cached blocked approach cannot pass.
        for (int x = -2; x <= 2; x++) for (int z = 5; z < 14; z++) {
            level.setBlockAndUpdate(chasmOrigin.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        }
        var twinGrid = AiArenaNavGrid.ensureReady(level, chasmObs, 17);
        var closure = new AiObservation.BarrierView(78, false, Vec3.atBottomCenterOf(chasmOrigin.offset(0, 0, 9)),
                new Vec3(0, 0, 1), 2.6, .65, 80);
        var closed = new AiObservation(17, chasmObs.self(), List.of(), List.of(), List.of(), List.of(),
                List.of(closure), List.of(), List.of(), chasmObs.arena());
        for (var scene : List.of(chasmObs, closed, chasmObs)) {
            var pathToIsland = twinGrid.planMacroPath(northStart, southCrab, scene, false);
            var from = northStart;
            for (var point : pathToIsland) {
                suite.check(!AiArenaNavGrid.segmentHitsHostileBarrier(from, point, scene, .45),
                        "no step through the closed bridge");
                from = point;
            }
            boolean usedFar = pathToIsland.stream().anyMatch(p -> p.x >= chasmOrigin.getX() + 12);
            suite.check(usedFar == (scene == closed) && from.distanceTo(southCrab) < 2,
                    "use the far crossing only while the near one is closed");
        }
        AiArenaNavGrid.clear();

        // 2e. 1.5-block-tall TUFF_BRICK_WALL stone railing with a side opening (exact Cherry Front z=25/z=45 geometry!):
        // Neither AiArenaNavGrid nor local A* may ever step onto or through the railing; both must route via the opening!
        BlockPos railOrigin = new BlockPos(120, 64, 184);
        for (int dx = 0; dx <= 16; dx++) {
            for (int dz = 0; dz <= 8; dz++) {
                level.setBlockAndUpdate(railOrigin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlockAndUpdate(railOrigin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        // Continuous 1-block-thick tuff_brick_wall railing along dz=4 with an opening ONLY at dx=12..14!
        for (int dx = 0; dx <= 16; dx++) {
            if (dx >= 12 && dx <= 14) continue;
            level.setBlockAndUpdate(railOrigin.offset(dx, 0, 4), Blocks.TUFF_BRICK_WALL.defaultBlockState());
        }
        Vec3 railNorth = Vec3.atBottomCenterOf(railOrigin.offset(3, 0, 2));
        Vec3 railSouth = Vec3.atBottomCenterOf(railOrigin.offset(3, 0, 6));
        var railObs = syntheticObsWithWaypoints(18, selfId, railNorth,
                List.of(railNorth, Vec3.atBottomCenterOf(railOrigin.offset(13, 0, 4)), railSouth),
                MatchTempo.CHERRY_V3);
        var railGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, railObs, 18);
        List<Vec3> railMacroPath = railGrid.planMacroPath(railNorth, railSouth, railObs, false);
        boolean usedOpening = railMacroPath.stream().anyMatch(p -> p.x >= railOrigin.getX() + 11.0);
        boolean steppedOnWall = railMacroPath.stream().anyMatch(p -> {
            BlockPos bp = BlockPos.containing(p);
            return level.getBlockState(bp).is(Blocks.TUFF_BRICK_WALL)
                    || level.getBlockState(bp.below()).is(Blocks.TUFF_BRICK_WALL);
        });
        suite.check(usedOpening && !steppedOnWall && railMacroPath.getLast().distanceTo(railSouth) <= 2.5,
                "AiArenaNavGrid routes cleanly through side opening without climbing 1.5b tuff_brick_wall railing");

        List<Vec3> railLocalPath = AiNavigator.planLocalAStar(level, railNorth, railSouth, railObs, false, 160);
        boolean localSteppedOnWall = railLocalPath.stream().anyMatch(p -> {
            BlockPos bp = BlockPos.containing(p);
            return level.getBlockState(bp).is(Blocks.TUFF_BRICK_WALL)
                    || level.getBlockState(bp.below()).is(Blocks.TUFF_BRICK_WALL);
        });
        suite.check(!localSteppedOnWall,
                "local A* strictly rejects stepping onto 1.5b tuff_brick_wall railing");
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();

        // 2f. 1.5b slab-topped pillars (chiseled_tuff_bricks + polished_tuff_slab), lantern posts
        // (chiseled_tuff_bricks + lantern), and L-corner wall-embedded posts (exact Cherry Front stuck spots!):
        // MUST be strictly rejected as unjumpable so AIs route cleanly AROUND them!
        BlockPos postOrigin = new BlockPos(120, 64, 198);
        for (int dx = 0; dx <= 10; dx++) {
            for (int dz = -2; dz <= 4; dz++) {
                level.setBlockAndUpdate(postOrigin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlockAndUpdate(postOrigin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        // Build a continuous barrier along dx=5 using slab-topped pillar (dz=-1..0), lantern post (dz=1),
        // and wall-flanked corner post (wall at dz=2, chiseled at dz=3, wall at dx=4,dz=3), leaving ONLY dz=-2 open!
        level.setBlockAndUpdate(postOrigin.offset(5, 0, -1), Blocks.CHISELED_TUFF_BRICKS.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(5, 1, -1), Blocks.POLISHED_TUFF_SLAB.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(5, 0, 0), Blocks.CHISELED_TUFF_BRICKS.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(5, 1, 0), Blocks.POLISHED_TUFF_SLAB.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(5, 0, 1), Blocks.CHISELED_TUFF_BRICKS.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(5, 1, 1), Blocks.LANTERN.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(5, 0, 2), Blocks.TUFF_BRICK_WALL.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(5, 0, 3), Blocks.CHISELED_TUFF_BRICKS.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(4, 0, 3), Blocks.TUFF_BRICK_WALL.defaultBlockState());
        level.setBlockAndUpdate(postOrigin.offset(5, 0, 4), Blocks.TUFF_BRICK_WALL.defaultBlockState());

        Vec3 postStart = Vec3.atBottomCenterOf(postOrigin.offset(2, 0, 1));
        Vec3 postGoal = Vec3.atBottomCenterOf(postOrigin.offset(8, 0, 1));
        var postObs = syntheticObsWithWaypoints(20, selfId, postStart, List.of(postStart, postGoal), MatchTempo.CHERRY_V3);
        List<Vec3> postLocalPath = AiNavigator.planLocalAStar(level, postStart, postGoal, postObs, false, 160);
        boolean climbedPost = postLocalPath.stream().anyMatch(p -> {
            BlockPos bp = BlockPos.containing(p);
            return bp.getX() == postOrigin.getX() + 5 && bp.getZ() >= postOrigin.getZ() - 1;
        });
        suite.check(!postLocalPath.isEmpty() && !climbedPost && postLocalPath.getLast().distanceTo(postGoal) <= 2.5,
                "local A* rejects 1.5b slab-topped pillars, lantern posts & wall-corner posts and detours cleanly around them");
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();

        // 2g. Ceiling overhang above +1 step (exact Image 1 oak_log at y+2 above cobblestone reproduction!):
        // Jumping +1 onto stone while oak_log sits at y+2 above the origin tile MUST be rejected!
        BlockPos beamOrigin = new BlockPos(120, 64, 212);
        for (int dx = 0; dx <= 8; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlockAndUpdate(beamOrigin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlockAndUpdate(beamOrigin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        // Step up +1 at dx=4 across dz=-1..2, with oak_log ceiling at y+2 above dx=3 (dz=-1..2) leaving ONLY dz=-2 clear!
        for (int dz = -1; dz <= 2; dz++) {
            level.setBlockAndUpdate(beamOrigin.offset(3, 2, dz), Blocks.OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(beamOrigin.offset(4, 0, dz), Blocks.STONE.defaultBlockState());
        }
        Vec3 beamStart = Vec3.atBottomCenterOf(beamOrigin.offset(2, 0, 0));
        Vec3 beamGoal = Vec3.atBottomCenterOf(beamOrigin.offset(6, 0, 0));
        var beamObs = syntheticObsWithWaypoints(21, selfId, beamStart, List.of(beamStart, beamGoal), MatchTempo.CHERRY_V3);
        var beamGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, beamObs, 21);
        List<Vec3> beamPath = beamGrid.planMacroPath(beamStart, beamGoal, beamObs, false);
        boolean detouredAroundBeam = beamPath.stream().anyMatch(p -> p.z <= beamOrigin.getZ() - 1.2);
        suite.check(!beamPath.isEmpty() && detouredAroundBeam && beamPath.getLast().distanceTo(beamGoal) <= 2.5,
                "navgrid rejects jumping +1 under y+2 oak_log overhang and detours cleanly around beam");
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();

        // 2h. Hostile Hanze Ice Wall (5.2b wide OBB BarrierView) real-time detour!
        BlockPos iceOrigin = new BlockPos(120, 64, 224);
        for (int dx = 0; dx <= 12; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                level.setBlockAndUpdate(iceOrigin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 2; dy++) {
                    level.setBlockAndUpdate(iceOrigin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        Vec3 iceStart = Vec3.atBottomCenterOf(iceOrigin.offset(1, 0, 0));
        Vec3 iceGoal = Vec3.atBottomCenterOf(iceOrigin.offset(11, 0, 0));
        var iceBarrier = new AiObservation.BarrierView(
                77, false, Vec3.atBottomCenterOf(iceOrigin.offset(6, 0, 0)), new Vec3(1, 0, 0), 2.6, 0.65, 80);
        var iceBaseObs = syntheticObsWithWaypoints(22, selfId, iceStart, List.of(iceStart, iceGoal), MatchTempo.CHERRY_V3);
        var iceObs = new AiObservation(22, iceBaseObs.self(), List.of(), List.of(), List.of(), List.of(),
                List.of(iceBarrier), List.of(), List.of(), iceBaseObs.arena());
        var iceGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, iceObs, 22);
        List<Vec3> iceDetour = iceGrid.planFinePath(iceStart, iceGoal, iceObs, false, 600);
        boolean skirtedIce = iceDetour.stream().anyMatch(p -> Math.abs(p.z - iceOrigin.getZ()) >= 2.8);
        boolean clippedIce = iceDetour.stream().anyMatch(p -> com.myriad.game.ai.engine.AiArenaNavGrid.isBlockedByHostileBarrier(p, iceObs, 0.4));
        suite.check(!iceDetour.isEmpty() && skirtedIce && !clippedIce && iceDetour.getLast().distanceTo(iceGoal) <= 2.5,
                "fine A* cleanly detours around hostile 5.2b Hanze Ice Wall OBB without clipping");
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();

        // 2i. Wide 36-block chasm with far side bridge + Rift Crab landmark -> O(1) Flow Field reaches Crab without cliff stall!
        BlockPos farChasm = new BlockPos(120, 64, 240);
        for (int dx = 0; dx <= 38; dx++) {
            for (int dz = 0; dz <= 14; dz++) {
                boolean north = dz <= 3;
                boolean south = dz >= 11;
                boolean farBridge = dx >= 35 && dx <= 38;
                level.setBlockAndUpdate(farChasm.offset(dx, -1, dz),
                        (north || south || farBridge) ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                for (int dy = 0; dy <= 2; dy++) {
                    level.setBlockAndUpdate(farChasm.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        Vec3 farNorth = Vec3.atBottomCenterOf(farChasm.offset(2, 0, 1));
        Vec3 farCrabPos = Vec3.atBottomCenterOf(farChasm.offset(2, 0, 13));
        var crabCamp = new AiObservation.CampView(UUID.randomUUID(), "boss_crab", "cherry_rift_crab",
                true, farCrabPos, true, 2500f, 2500f, -1L);
        var farBaseObs = syntheticObsWithWaypoints(23, selfId, farNorth,
                List.of(farNorth, Vec3.atBottomCenterOf(farChasm.offset(36, 0, 7)), farCrabPos), MatchTempo.CHERRY_V3);
        var farCrabObs = new AiObservation(23, farBaseObs.self(), List.of(), List.of(), List.of(),
                List.of(crabCamp), List.of(), List.of(), List.of(), farBaseObs.arena());
        var farGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, farCrabObs, 23);
        List<Vec3> farBridgePath = farGrid.planMacroPath(farNorth, farCrabPos, farCrabObs, false);
        boolean crossedFarBridge = farBridgePath.stream().anyMatch(p -> p.x >= farChasm.getX() + 33.0);
        suite.check(!farBridgePath.isEmpty() && crossedFarBridge && farBridgePath.getLast().distanceTo(farCrabPos) <= 2.5,
                "O(1) Flow Field routes across far 36b bridge to Rift Crab without stalling at chasm cliff edge");
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();

        // 2j. 3D Hill Straight-Line Traversal vs Long Flat Detour:
        // A 4-block-high walkable stepped hill (dx=4..14, dz=-8..8) lies straight between start (dx=1,dz=0)
        // and goal (dx=17,dz=0); flat ground exists only around dz=+-10 (~26b detour). The 3D physics-cost
        // navgrid MUST take the faster straight line OVER the hill instead of detouring around flat ground!
        BlockPos hillOrigin = new BlockPos(120, 64, 268);
        for (int dx = 0; dx <= 18; dx++) {
            for (int dz = -11; dz <= 11; dz++) {
                level.setBlockAndUpdate(hillOrigin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 6; dy++) {
                    level.setBlockAndUpdate(hillOrigin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        // Build stepped 4-block hill across dx=4..14, dz=-8..8 (height 1,2,3,4,4,4,4,3,2,1 -> max feetY = +4)
        int[] hillHeights = {1, 2, 3, 4, 4, 4, 4, 4, 3, 2, 1};
        for (int i = 0; i < hillHeights.length; i++) {
            int dx = 4 + i;
            int h = hillHeights[i];
            for (int dz = -8; dz <= 8; dz++) {
                for (int dy = 0; dy < h; dy++) {
                    level.setBlockAndUpdate(hillOrigin.offset(dx, dy, dz), Blocks.GRASS_BLOCK.defaultBlockState());
                }
            }
        }
        Vec3 hillStart = Vec3.atBottomCenterOf(hillOrigin.offset(1, 0, 0));
        Vec3 hillGoal = Vec3.atBottomCenterOf(hillOrigin.offset(17, 0, 0));
        var hillObs = syntheticObsWithWaypoints(24, selfId, hillStart, List.of(hillStart, hillGoal), MatchTempo.CHERRY_V3);
        var hillGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, hillObs, 24);
        List<Vec3> hillPath = hillGrid.planMacroPath(hillStart, hillGoal, hillObs, false);
        boolean climbedOverHill = hillPath.stream().anyMatch(p -> p.y >= hillOrigin.getY() + 3.0);
        boolean avoidedWideFlatDetour = hillPath.stream().allMatch(p -> Math.abs(p.z - hillOrigin.getZ()) <= 4.5);
        suite.check(!hillPath.isEmpty() && climbedOverHill && avoidedWideFlatDetour
                        && hillPath.getLast().distanceTo(hillGoal) <= 2.5,
                "3D navgrid crosses walkable 4-block hill directly instead of detouring around flat ground (pts="
                        + hillPath.size() + " climbed=" + climbedOverHill + " noDetour=" + avoidedWideFlatDetour
                        + " first=" + (hillPath.isEmpty() ? "none" : hillPath.getFirst())
                        + " last=" + (hillPath.isEmpty() ? "none" : hillPath.getLast()) + ")");
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();

        // 2k. Opening 0:00 Pre-Spawn Wing-Camp Direct Rotation + Commitment Hysteresis + Dedicated PvE Gate + Paired Chain:
        com.myriad.game.ai.tactics.AiTeamCoordinator.clearGlobal();
        UUID jgId = UUID.randomUUID();
        UUID midAlly1Id = UUID.randomUUID();
        UUID midAlly2Id = UUID.randomUUID();
        UUID farEnemyId = UUID.randomUUID();
        MatchSeat jgSeat = new MatchSeat(UUID.randomUUID(), 0, com.myriad.game.ai.ParticipantType.AI, jgId,
                "ai_jg", "[AI] 天刑", Faction.GUARDIAN, "tianxing", AiDifficulty.HARD, AiStatAssist.NONE);
        var macro = new com.myriad.game.ai.tactics.AiMacroPlanner(null);
        var jgMem = new AiReactionBuffer(AiDifficulty.HARD, 99L);
        var jgMicro = new AiMicroEngine();

        Vec3 gFountain = new Vec3(-138, 81, 35);
        Vec3 dFountain = new Vec3(138, 81, -35);
        Vec3 scout1Pos = new Vec3(-78, 81, 79);
        Vec3 scout2Pos = new Vec3(-71, 81, 76);
        var preSpawnScout1 = new AiObservation.CampView(null, "west_industry_scout_1", "cherry_scout_bot",
                false, scout1Pos, false, 0f, 1000f, 400L);
        var preSpawnScout2 = new AiObservation.CampView(null, "west_industry_scout_2", "cherry_scout_bot",
                false, scout2Pos, false, 0f, 1000f, 400L);
        var midAlly1 = new AiObservation.AllyHeroView(midAlly1Id, "hanze", AiHeroPool.Role.MAGE,
                new Vec3(-40, 81, 5), Vec3.ZERO, 90f, 100f, 0f, true, 0, false, false);
        var midAlly2 = new AiObservation.AllyHeroView(midAlly2Id, "qingluo", AiHeroPool.Role.SUPPORT,
                new Vec3(-44, 81, 10), Vec3.ZERO, 95f, 100f, 0f, true, 0, false, false);
        var arenaCtx0 = new AiObservation.ArenaContext(
                20L, MatchTempo.CHERRY_V3, gFountain, dFountain, new Vec3(-123, 85, 35), new Vec3(123, 85, -35),
                List.of(gFountain, new Vec3(0, 81, 0), dFountain), false, false, false, 3, 0);
        var jgSelf0 = new AiObservation.SelfState(
                jgId, Faction.GUARDIAN, "tianxing", AiHeroPool.Role.ASSASSIN, gFountain, gFountain.add(0, 1.62, 0), Vec3.ZERO,
                0f, 0f, 100f, 100f, 0f, 100f, 100f, 1, 500, 1, true, true, null,
                false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 0, 0, 0, 0});
        var openObs0 = new AiObservation(20L, jgSelf0, List.of(midAlly1, midAlly2), List.of(), List.of(),
                List.of(preSpawnScout1, preSpawnScout2), List.of(), List.of(), List.of(), arenaCtx0);
        var openPlan0 = macro.evaluate(openObs0, jgMem, jgSeat, 20L);
        suite.check(openPlan0.directive() == com.myriad.game.ai.tactics.AiMacroPlanner.Directive.CLEAR_WING_CAMP
                        && openPlan0.goal().distanceTo(scout1Pos) <= 12.0,
                "opening jungler routes DIRECTLY from fountain to 0:20 pre-spawn camp at 0:01 instead of going mid first (got "
                        + openPlan0.directive() + ")");

        // Halfway to camp at (-100, 81, 60) while a mid-lane 2v2 skirmish erupts 65b away at (-35, 81, 5):
        // 1) Macro stays COMMITTED to CLEAR_WING_CAMP without turning back;
        // 2) Micro with dedicatedPveTask=true does NOT hijack moveGoal toward an enemy 30b away!
        Vec3 halfwayPos = new Vec3(-100, 81, 60);
        var jgSelfMidway = new AiObservation.SelfState(
                jgId, Faction.GUARDIAN, "tianxing", AiHeroPool.Role.ASSASSIN, halfwayPos, halfwayPos.add(0, 1.62, 0), Vec3.ZERO,
                0f, 0f, 100f, 100f, 0f, 100f, 100f, 1, 500, 0, true, false, null,
                false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 0, 0, 0, 0});
        var injuredAlly = new AiObservation.AllyHeroView(midAlly1Id, "hanze", AiHeroPool.Role.MAGE,
                new Vec3(-35, 81, 5), Vec3.ZERO, 45f, 100f, 0f, true, 0, false, false);
        var distantSkirmishEnemy = new AiObservation.EnemyHeroView(farEnemyId, "fenjue", AiHeroPool.Role.BRUISER,
                new Vec3(-72, 81, 52), Vec3.ZERO, 0f, 55f, 100f, 0f, false, false, null, 280L, true);
        var distantIntel = new AiObservation.EnemyCue(
                farEnemyId, AiHeroPool.Role.BRUISER, new Vec3(-32, 81, 4),
                45f, 100f, 0f, 1, true, true,
                false, false, false,
                false, false, false, false, 0.8f);
        var arenaCtx280 = new AiObservation.ArenaContext(
                280L, MatchTempo.CHERRY_V3, gFountain, dFountain, new Vec3(-123, 85, 35), new Vec3(123, 85, -35),
                List.of(gFountain, new Vec3(0, 81, 0), dFountain), false, false, false, 3, 0);
        var midwayObs = new AiObservation(280L, jgSelfMidway, List.of(injuredAlly, midAlly2),
                List.of(distantSkirmishEnemy), List.of(), List.of(preSpawnScout1, preSpawnScout2),
                List.of(), List.of(), List.of(), arenaCtx280, List.of(distantIntel));
        var midwayPlan = macro.evaluate(midwayObs, jgMem, jgSeat, 280L);
        suite.check(midwayPlan.directive() == com.myriad.game.ai.tactics.AiMacroPlanner.Directive.CLEAR_WING_CAMP,
                "committed jungler halfway to camp does NOT turn back for distant mid skirmish (got " + midwayPlan.directive() + ")");
        jgMem.ingest(midwayObs, 280L);
        var microDec = jgMicro.evaluate(midwayObs, jgMem, midwayPlan.goal(), false, true,
                com.myriad.game.ai.tactics.AiTeamCoordinator.TeamPlan.EMPTY, 280L);
        suite.check(microDec.focusEnemyId() == null && microDec.moveGoal().distanceTo(midwayPlan.goal()) <= 1.0,
                "dedicatedPve micro gate prevents 29b-away enemy from hijacking jungler moveGoal");

        // After scout_1 is killed (respawnAtTick jumped to 1900L), planner seamlessly chains to adjacent live scout_2!
        var deadScout1 = new AiObservation.CampView(null, "west_industry_scout_1", "cherry_scout_bot",
                false, scout1Pos, false, 0f, 1000f, 1900L);
        var liveScout2 = new AiObservation.CampView(UUID.randomUUID(), "west_industry_scout_2", "cherry_scout_bot",
                false, scout2Pos, true, 1000f, 1000f, -1L);
        var jgAtCamp = new AiObservation.SelfState(
                jgId, Faction.GUARDIAN, "tianxing", AiHeroPool.Role.ASSASSIN, scout1Pos, scout1Pos.add(0, 1.62, 0), Vec3.ZERO,
                0f, 0f, 82f, 100f, 0f, 80f, 100f, 2, 550, 1, true, false, null,
                false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 0, 0, 0});
        var chainObs = new AiObservation(520L, jgAtCamp, List.of(injuredAlly, midAlly2), List.of(), List.of(),
                List.of(deadScout1, liveScout2), List.of(), List.of(), List.of(),
                new AiObservation.ArenaContext(520L, MatchTempo.CHERRY_V3, gFountain, dFountain,
                        new Vec3(-123, 85, 35), new Vec3(123, 85, -35),
                        List.of(gFountain, new Vec3(0, 81, 0), dFountain), false, false, false, 3, 0));
        var chainPlan = macro.evaluate(chainObs, jgMem, jgSeat, 520L);
        suite.check(chainPlan.directive() == com.myriad.game.ai.tactics.AiMacroPlanner.Directive.CLEAR_WING_CAMP
                        && chainPlan.goal().distanceTo(scout2Pos) <= 2.0,
                "after finishing first opening camp, jungler seamlessly chains to paired adjacent camp");
        com.myriad.game.ai.tactics.AiTeamCoordinator.clearGlobal();

        // 2l. NavGrid auto-rebuilds when new far wing camps appear outside initial tick-0 lane bounds!
        BlockPos expOrigin = new BlockPos(120, 64, 300);
        for (int dx = 0; dx <= 16; dx++) {
            for (int dz = 0; dz <= 42; dz++) {
                level.setBlockAndUpdate(expOrigin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 2; dy++) {
                    level.setBlockAndUpdate(expOrigin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        Vec3 expFtnA = Vec3.atBottomCenterOf(expOrigin.offset(2, 0, 2));
        Vec3 expFtnB = Vec3.atBottomCenterOf(expOrigin.offset(14, 0, 4));
        Vec3 expFarCamp = Vec3.atBottomCenterOf(expOrigin.offset(8, 0, 40));
        var expObsNoCamps = syntheticObsWithWaypoints(25, selfId, expFtnA, List.of(expFtnA, expFtnB), MatchTempo.CHERRY_V3);
        var expGrid1 = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, expObsNoCamps, 25);
        suite.check(expGrid1 != null && !expGrid1.contains(expFarCamp),
                "initial navgrid without camps does not yet cover far camp 36b beyond lane");
        var farCampView = new AiObservation.CampView(null, "far_scout", "cherry_scout_bot",
                false, expFarCamp, false, 0f, 1000f, 400L);
        var expObsWithCamp = new AiObservation(26, expObsNoCamps.self(), List.of(), List.of(), List.of(),
                List.of(farCampView), List.of(), List.of(), List.of(), expObsNoCamps.arena());
        var expGrid2 = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, expObsWithCamp, 26);
        List<Vec3> expPath = expGrid2.planMacroPath(expFtnA, expFarCamp, expObsWithCamp, false);
        List<Vec3> expReturn = expGrid2.planMacroPath(expFarCamp, expFtnB, expObsWithCamp, false);
        suite.check(expGrid2 != expGrid1 && expGrid2.contains(expFarCamp)
                        && !expPath.isEmpty() && expPath.getLast().distanceTo(expFarCamp) <= 2.5
                        && !expReturn.isEmpty() && expReturn.getLast().distanceTo(expFtnB) <= 2.5,
                "navgrid automatically rebuilds to cover far wing camps & routes cleanly both TO and FROM the camp");
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();

        // 2m. Enemy fountain exclusion, behind-front-tower line barrier, no behind-tower camp invade/minion intercept,
        // and immediate escape retreat when accidentally behind an alive enemy tower!
        {
            UUID terrSelfId = UUID.randomUUID();
            UUID enemyId = UUID.randomUUID();
            UUID towerId = UUID.randomUUID();
            Vec3 ownFtn = new Vec3(-138, 64, 35);
            Vec3 enemyFtn = new Vec3(138, 64, -35);
            Vec3 ownCry = new Vec3(-123, 64, 35);
            Vec3 enemyCry = new Vec3(123, 64, -35);
            var enemyT1 = new AiObservation.ObjectiveView(
                    towerId, "TOWER", Faction.DESTRUCTION, 1, new Vec3(46, 64, -35), 6000f, 6000f, null, 16.0);
            var enemyT3 = new AiObservation.ObjectiveView(
                    UUID.randomUUID(), "TOWER", Faction.DESTRUCTION, 3, new Vec3(91, 64, -35), 10000f, 10000f, null, 16.0);
            var arenaFull = new AiObservation.ArenaContext(
                    12000L, MatchTempo.CHERRY_V3, ownFtn, enemyFtn, ownCry, enemyCry,
                    List.of(ownCry, new Vec3(0, 64, 0), enemyCry),
                    false, false, false, 3, 0);

            // (a) Low-HP enemy fleeing into enemy fountain (136, -34) while T3 stands -> NEVER chased into fountain!
            var selfNearT3 = new AiObservation.SelfState(
                    terrSelfId, Faction.GUARDIAN, "chixiao", AiHeroPool.Role.VANGUARD,
                    new Vec3(72, 64, -35), new Vec3(72, 65.62, -35), Vec3.ZERO,
                    0f, 0f, 95f, 100f, 0f, 100f, 100f, 11, 500, 0, true, false, null,
                    false, false, false, false, false, false, false, false, false, false, false,
                    new int[5], new int[]{1, 1, 1, 1, 1});
            var fleeingIntoFountain = enemyView(enemyId, new Vec3(135, 64, -35), Vec3.ZERO, 15f, 100f, false, 12000L);
            var ftnObs = new AiObservation(12000L, selfNearT3, List.of(), List.of(fleeingIntoFountain),
                    List.of(enemyT3), List.of(), List.of(), List.of(), List.of(), arenaFull);
            AiReactionBuffer ftnBuf = new AiReactionBuffer(AiDifficulty.HARD, 31L);
            ftnBuf.ingest(ftnObs, 12000L);
            ftnBuf.flushAvailable(12010L);
            AiMicroEngine ftnMicro = new AiMicroEngine();
            var ftnDec = ftnMicro.evaluate(ftnBuf.latestAvailable(), ftnBuf, new Vec3(72, 64, -35), 12010L);
            suite.check(ftnDec.focusEnemyId() == null
                            && !com.myriad.game.ai.engine.AiTerritorySafety.isInEnemyFountainZone(ftnObs, ftnDec.moveGoal(), 0.0)
                            && !com.myriad.game.ai.engine.AiTerritorySafety.isBehindFrontEnemyTower(ftnObs, ftnDec.moveGoal(), 3.5),
                    "HARD melee refuses to chase low-HP enemy into enemy fountain / behind alive T3 tower");

            // (b) AI accidentally standing behind alive enemy T1 (66, -35) immediately triggers RETREAT toward own side!
            var selfBehindT1 = new AiObservation.SelfState(
                    terrSelfId, Faction.GUARDIAN, "chixiao", AiHeroPool.Role.VANGUARD,
                    new Vec3(66, 64, -35), new Vec3(66, 65.62, -35), Vec3.ZERO,
                    0f, 0f, 90f, 100f, 0f, 100f, 100f, 8, 500, 0, true, false, null,
                    false, false, false, false, false, false, false, false, false, false, false,
                    new int[5], new int[]{1, 1, 1, 1, 1});
            var behindObs = new AiObservation(12020L, selfBehindT1, List.of(), List.of(),
                    List.of(enemyT1, enemyT3), List.of(), List.of(), List.of(), List.of(), arenaFull);
            AiReactionBuffer behindBuf = new AiReactionBuffer(AiDifficulty.HARD, 32L);
            behindBuf.ingest(behindObs, 12020L);
            behindBuf.flushAvailable(12030L);
            var behindDec = new AiMicroEngine().evaluate(behindBuf.latestAvailable(), behindBuf, new Vec3(66, 64, -35), 12030L);
            suite.check(behindDec.stance() == AiMicroEngine.Stance.RETREAT
                            && behindDec.moveGoal().x < enemyT1.pos().x,
                    "AI standing behind alive enemy front tower immediately retreats toward own half");

            // (c) Macro laneFrontPosition & camp selector NEVER pick minions or camps behind alive enemy T1!
            var behindMinion = new AiObservation.ObjectiveView(
                    UUID.randomUUID(), "MINION", Faction.DESTRUCTION, 0, new Vec3(66, 64, -35), 300f, 300f, null, 0.0);
            var deepEnemyCamp = new AiObservation.CampView(
                    UUID.randomUUID(), "east_industry_scout_1", "scout", false,
                    new Vec3(78, 64, -79), true, 400f, 400f, -1L);
            var selfMid = new AiObservation.SelfState(
                    terrSelfId, Faction.GUARDIAN, "chixiao", AiHeroPool.Role.VANGUARD,
                    new Vec3(10, 64, -10), new Vec3(10, 65.62, -10), Vec3.ZERO,
                    0f, 0f, 100f, 100f, 0f, 100f, 100f, 10, 500, 0, true, false, null,
                    false, false, false, false, false, false, false, false, false, false, false,
                    new int[5], new int[]{1, 1, 1, 1, 1});
            var interceptObs = new AiObservation(12040L, selfMid, List.of(), List.of(),
                    List.of(enemyT1, enemyT3, behindMinion), List.of(deepEnemyCamp), List.of(), List.of(), List.of(), arenaFull);
            var pickedCamp = com.myriad.game.ai.tactics.AiTeamCoordinator.findBestOwnSideCamp(
                    interceptObs, Faction.GUARDIAN, selfMid.pos(), 10, 12040L, true);
            suite.check(pickedCamp == null,
                    "camp selector refuses deep enemy wing camp located behind alive enemy front tower");
            var macroIntercept = new com.myriad.game.ai.tactics.AiMacroPlanner(new com.myriad.game.ai.tactics.AiTeamSignalCoordinator());
            var interceptPlan = macroIntercept.evaluate(interceptObs, behindBuf,
                    new MatchSeat(UUID.randomUUID(), 0, com.myriad.game.ai.ParticipantType.AI, terrSelfId,
                            "ai_0", "[AI] 赤霄", Faction.GUARDIAN, "chixiao", AiDifficulty.HARD, AiStatAssist.NONE),
                    12040L);
            suite.check(!com.myriad.game.ai.engine.AiTerritorySafety.isBehindFrontEnemyTower(interceptObs, interceptPlan.goal(), 3.5),
                    "macro lane positioning NEVER crosses behind alive enemy front tower to intercept fresh minions");
        }

        // 2n. Bidirectional 3D headroom regression (exact (65,22) y=83 -> (65,21) y=82 + y=84 oak_log tree overhang!):
        // Stepping DOWN from a raised block into a lower block with a solid log at y_high + 1 MUST be blocked
        // so AIs route cleanly around the clear side corridor instead of ramming their head for 50s!
        {
            int bx = 560, bz = 140, by = 64;
            for (int x = bx - 5; x <= bx + 5; x++) {
                for (int z = bz - 5; z <= bz + 5; z++) {
                    level.setBlockAndUpdate(new BlockPos(x, by - 1, z), Blocks.STONE.defaultBlockState());
                    for (int dy = 0; dy <= 5; dy++) {
                        level.setBlockAndUpdate(new BlockPos(x, by + dy, z), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            // Raised southern terrace at z >= bz (floor at y = by + 1 -> surface by + 2)
            for (int x = bx - 3; x <= bx + 3; x++) {
                for (int z = bz; z <= bz + 3; z++) {
                    level.setBlockAndUpdate(new BlockPos(x, by, z), Blocks.COBBLESTONE.defaultBlockState());
                }
            }
            // Low oak_log overhang at (bx..bx+2, by+2, bz-1): surface below is by, ceiling is by+2 -> headroom=2.0 on low tile,
            // BUT stepping DOWN from surface by+1 to by hits head on oak_log at [by+2, by+3]!
            // Leave x = bx - 2 completely open (no overhang) as the clear bypass route!
            for (int x = bx - 1; x <= bx + 2; x++) {
                level.setBlockAndUpdate(new BlockPos(x, by + 2, bz - 1), Blocks.OAK_LOG.defaultBlockState());
            }
            // Block the east side trunk at x = bx + 3 so bypass MUST go west through x = bx - 2!
            for (int dy = 0; dy <= 4; dy++) {
                level.setBlockAndUpdate(new BlockPos(bx + 3, by + dy, bz - 1), Blocks.OAK_LOG.defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(bx + 3, by + dy, bz), Blocks.OAK_LOG.defaultBlockState());
            }
            Vec3 overhangStart = new Vec3(bx + 0.5, by + 1.0, bz + 1.5);
            Vec3 overhangGoal = new Vec3(bx + 0.5, by, bz - 3.5);
            AiObservation overhangObs = syntheticObsWithWaypoints(
                    12100L, UUID.randomUUID(), overhangStart, List.of(overhangStart, overhangGoal), MatchTempo.CHERRY_V3);
            com.myriad.game.ai.engine.AiArenaNavGrid.clear();
            var overhangGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, overhangObs, 12100L);
            List<Vec3> overhangPath = overhangGrid.planFinePath(overhangStart, overhangGoal, overhangObs, false, 400);
            boolean steppedIntoLowLog = false;
            for (Vec3 wp : overhangPath) {
                if (wp.x >= bx - 1.0 && wp.x <= bx + 3.0 && Math.abs(wp.z - (bz - 0.5)) <= 0.7) {
                    steppedIntoLowLog = true;
                    break;
                }
            }
            suite.check(!overhangPath.isEmpty()
                            && overhangPath.getLast().distanceTo(overhangGoal) <= 2.0
                            && !steppedIntoLowLog,
                    "bidirectional 3D headroom prunes step-down oak_log overhang edge and routes via clear west bypass");
            com.myriad.game.ai.engine.AiArenaNavGrid.clear();
        }

        // 2o. Dynamic Support anchor (follows active/engaged frontline instead of gluing to mid mage)
        // + Rift Crab standoff (ranged holds >= 5.5b outside 5.87b crab shell!)
        // + Strategic ward placement (refuses own fountain/crystal/tower; allows crab/jungle/brush)!
        {
            UUID qingluoId = UUID.randomUUID();
            UUID hanzeId = UUID.randomUUID();
            UUID chixiaoId = UUID.randomUUID();
            UUID enemyId = UUID.randomUUID();
            Vec3 ownFtn = new Vec3(-138, 64, 35);
            Vec3 enemyFtn = new Vec3(138, 64, -35);
            Vec3 ownCry = new Vec3(-123, 64, 35);
            Vec3 enemyCry = new Vec3(123, 64, -35);
            var arena = new AiObservation.ArenaContext(
                    12200L, MatchTempo.CHERRY_V3, ownFtn, enemyFtn, ownCry, enemyCry,
                    List.of(ownCry, new Vec3(0, 64, 0), enemyCry),
                    false, false, false, 3, 0);

            // Hanze safely farming mid at (-10, 0), Chixiao actively fighting enemy at (10, 18) ->
            // Qingluo chooses Chixiao as dynamic support anchor AND keeps >= 5.0b triangulated spacing!
            var qingSelf = new AiObservation.SelfState(
                    qingluoId, Faction.GUARDIAN, "qingluo", AiHeroPool.Role.SUPPORT,
                    new Vec3(-6, 64, 2), new Vec3(-6, 65.62, 2), Vec3.ZERO,
                    0f, 0f, 100f, 100f, 0f, 100f, 100f, 6, 500, 0, true, false, null,
                    false, false, false, false, false, false, false, false, false, false, false,
                    new int[5], new int[]{1, 1, 1, 1, 1});
            var allyHanze = new AiObservation.AllyHeroView(
                    hanzeId, "hanze", AiHeroPool.Role.MAGE, new Vec3(-12, 64, 0), Vec3.ZERO,
                    100f, 100f, 0f, true, 0, false, false);
            var allyChixiao = new AiObservation.AllyHeroView(
                    chixiaoId, "chixiao", AiHeroPool.Role.VANGUARD, new Vec3(12, 64, 18), Vec3.ZERO,
                    68f, 100f, 0f, true, 0, false, false);
            var enemyNearChixiao = enemyView(enemyId, new Vec3(16, 64, 20), Vec3.ZERO, 80f, 100f, false, 12200L);
            var supportObs = new AiObservation(12200L, qingSelf, List.of(allyHanze, allyChixiao),
                    List.of(enemyNearChixiao), List.of(), List.of(), List.of(), List.of(), List.of(), arena);
            var qingSeat = new MatchSeat(UUID.randomUUID(), 2, com.myriad.game.ai.ParticipantType.AI, qingluoId,
                    "ai_2", "[AI] 青萝", Faction.GUARDIAN, "qingluo", AiDifficulty.HARD, AiStatAssist.NONE);
            var qingMacro = new com.myriad.game.ai.tactics.AiMacroPlanner(new com.myriad.game.ai.tactics.AiTeamSignalCoordinator());
            var qingPlan = qingMacro.evaluate(supportObs, new AiReactionBuffer(AiDifficulty.HARD, 41L), qingSeat, 12200L);
            suite.check(qingPlan.directive() == com.myriad.game.ai.tactics.AiMacroPlanner.Directive.SCREEN_ALLY
                            && qingPlan.goal().distanceTo(allyChixiao.pos()) >= 4.5
                            && qingPlan.goal().distanceTo(allyChixiao.pos()) <= 9.0
                            && qingPlan.goal().distanceTo(allyChixiao.pos()) < qingPlan.goal().distanceTo(allyHanze.pos()),
                    "Support dynamically shadows active engaged frontline (Chixiao) with 4.5-9.0b triangulated spacing instead of gluing to mid mage");

            // Rift Crab standoff: ranged Mage contesting Crab stands >= 5.5b outside giant crab center!
            var hanzeSelf = new AiObservation.SelfState(
                    hanzeId, Faction.GUARDIAN, "hanze", AiHeroPool.Role.MAGE,
                    new Vec3(0, 64, 65), new Vec3(0, 65.62, 65), Vec3.ZERO,
                    0f, 0f, 100f, 100f, 0f, 100f, 100f, 6, 500, 0, true, false, null,
                    false, false, false, false, false, false, false, false, false, false, false,
                    new int[5], new int[]{1, 1, 1, 1, 1});
            var liveCrab = new AiObservation.CampView(
                    UUID.randomUUID(), "rift_crab", "rift_crab", true,
                    new Vec3(0, 64, 79), true, 4000f, 4000f, -1L);
            var crabObs = new AiObservation(12220L, hanzeSelf, List.of(allyChixiao), List.of(),
                    List.of(), List.of(liveCrab), List.of(), List.of(), List.of(), arena);
            var hanzeSeat = new MatchSeat(UUID.randomUUID(), 1, com.myriad.game.ai.ParticipantType.AI, hanzeId,
                    "ai_1", "[AI] 寒泽", Faction.GUARDIAN, "hanze", AiDifficulty.HARD, AiStatAssist.NONE);
            var crabPlan = new com.myriad.game.ai.tactics.AiMacroPlanner(new com.myriad.game.ai.tactics.AiTeamSignalCoordinator())
                    .evaluate(crabObs, new AiReactionBuffer(AiDifficulty.HARD, 42L), hanzeSeat, 12220L);
            suite.check(crabPlan.directive() == com.myriad.game.ai.tactics.AiMacroPlanner.Directive.CONTEST_CRAB
                            && crabPlan.goal().distanceTo(liveCrab.pos()) >= 5.5,
                    "ranged Mage contesting giant Rift Crab holds >=5.5b standoff instead of walking into crab center hitbox");

            // Strategic ward placement: forbidden beside own crystal/fountain, allowed near Rift Crab!
            var atOwnCrystalSelf = new AiObservation.SelfState(
                    hanzeId, Faction.GUARDIAN, "hanze", AiHeroPool.Role.MAGE,
                    new Vec3(-120, 64, 35), new Vec3(-120, 65.62, 35), Vec3.ZERO,
                    0f, 0f, 100f, 100f, 0f, 100f, 100f, 6, 500, 0, true, false, null,
                    false, false, false, false, false, false, false, false, false, false, true,
                    new int[5], new int[]{1, 1, 1, 1, 1});
            var baseWardObs = new AiObservation(12240L, atOwnCrystalSelf, List.of(), List.of(enemyNearChixiao),
                    List.of(), List.of(liveCrab), List.of(), List.of(), List.of(), arena);
            suite.check(!com.myriad.game.ai.tactics.AiProgressionManager.isStrategicWardLocation(baseWardObs),
                    "scout_totem placement is strictly refused beside own crystal/fountain even when allies spot enemies elsewhere");
            suite.check(com.myriad.game.ai.tactics.AiProgressionManager.isStrategicWardLocation(crabObs),
                    "scout_totem placement is allowed in contested Rift Crab / jungle vision zones");
            suite.check(com.myriad.game.ai.tactics.AiHeroCombatRouter.placementMaxRange(
                            com.myriad.character.CharacterType.HANZE, 104) >= 13.5
                            && com.myriad.game.ai.tactics.AiHeroCombatRouter.placementMaxRange(
                            com.myriad.character.CharacterType.HANZE, 103) == 12.0,
                    "Hanze ground-placement cancel range matches authoritative 14b E-A/R-A & 12b W pointRange");
        }

        // 2p. Real-physics Crystal lantern corner navigation (exact (117, 81, -29) tuff+lantern+pedestal),
        // 2-block-tall cliff 3D escalation (never stalls at cliff base!), and flat open-ground sprint-jumping!
        {
            int bx = 600, bz = 140, by = 64;
            for (int x = bx - 8; x <= bx + 16; x++) {
                for (int z = bz - 8; z <= bz + 8; z++) {
                    level.setBlockAndUpdate(new BlockPos(x, by - 1, z), Blocks.POLISHED_DIORITE.defaultBlockState());
                    for (int dy = 0; dy <= 6; dy++) {
                        level.setBlockAndUpdate(new BlockPos(x, by + dy, z), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            // Exact Crystal lantern pillar corner: chiseled_tuff_bricks + lantern at (bx, bz),
            // plus adjacent +1b pedestal step at (bx+1..bx+2, bz-1) and tall pillar at (bx+2, bz-2).
            level.setBlockAndUpdate(new BlockPos(bx, by, bz), Blocks.CHISELED_TUFF_BRICKS.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(bx, by + 1, bz), Blocks.LANTERN.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(bx + 1, by, bz - 1), Blocks.POLISHED_TUFF.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(bx + 2, by, bz - 1), Blocks.TUFF_BRICKS.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(bx + 2, by, bz - 2), Blocks.TUFF_BRICKS.defaultBlockState());
            level.setBlockAndUpdate(new BlockPos(bx + 2, by + 1, bz - 2), Blocks.CHISELED_TUFF_BRICKS.defaultBlockState());

            Vec3 startPin = new Vec3(bx + 1.30, by, bz + 0.55);
            Vec3 goalAcross = new Vec3(bx - 3.5, by, bz + 0.5);
            Vec3 sprintGoal = new Vec3(bx + 14.5, by, bz + 4.5);
            UUID simId = UUID.randomUUID();
            AiObservation lanternObs = syntheticObsWithWaypoints(
                    12300L, simId, startPin, List.of(goalAcross, startPin, sprintGoal), MatchTempo.CHERRY_V3);
            com.myriad.game.ai.engine.AiArenaNavGrid.clear();
            var lanternGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, lanternObs, 12300L);

            // Verified escape from east face of lantern pillar MUST NEVER point west through the lantern!
            Vec3 esc = lanternGrid.findVerifiedAdjacentEscape(
                    level, startPin, new Vec3(-1, 0, 0), lanternObs, false, null, 12300L, 0);
            suite.check(esc != null && esc.x >= bx + 0.5 && com.myriad.game.ai.engine.AiArenaNavGrid.isPhysicsSweepClear(level, startPin, esc),
                    "findVerifiedAdjacentEscape from crystal lantern corner picks physics-verified open tile (never behind lantern)");

            // Real AiHeroPlayer physics walk from flush against east face of lantern pillar to goal on west side!
            AiHeroPlayer simHero = new AiHeroPlayer(
                    server, level, new com.mojang.authlib.GameProfile(simId, "ai_nav_sim"),
                    UUID.randomUUID(), 9, "[AI] 导航验证");
            try {
                simHero.setPos(startPin.x, startPin.y, startPin.z);
                simHero.setOnGround(true);
                AiNavigator nav = new AiNavigator();
                boolean reachedAcross = false;
                for (int t = 0; t < 65; t++) {
                    long gt = 12301L + t;
                    AiObservation stepObs = syntheticObsWithWaypoints(
                            gt, simId, simHero.position(), List.of(goalAcross, sprintGoal), MatchTempo.CHERRY_V3);
                    var cmd = nav.step(level, simHero, stepObs, goalAcross, false, true, gt);
                    simHero.motion().submitNavigation(cmd.move(), simHero.getYRot(), gt);
                    simHero.motion().submitAim(cmd.desiredYaw(), 0.0f, 35.0f, gt);
                    simHero.tickAuthoritative(gt);
                    if (simHero.position().distanceTo(goalAcross) <= 1.35) {
                        reachedAcross = true;
                        break;
                    }
                }
                suite.check(reachedAcross,
                        "real AiHeroPlayer physics walks cleanly around chiseled_tuff+lantern corner without corner-cutting stall");

                // Flat open-ground sprint-jumping test: wide open corridor triggers sprint + jump!
                Vec3 openStart = new Vec3(bx + 2.5, by, bz + 4.5);
                simHero.setPos(openStart.x, openStart.y, openStart.z);
                simHero.setYRot(-90.0f); // facing +X toward sprintGoal
                simHero.setOnGround(true);
                nav.reset();
                AiObservation openObs = syntheticObsWithWaypoints(
                        12400L, simId, openStart, List.of(openStart, sprintGoal), MatchTempo.CHERRY_V3);
                var openCmd = nav.step(level, simHero, openObs, sprintGoal, false, true, 12400L);
                suite.check(openCmd.move().sprint() && openCmd.move().jump(),
                        "flat open-ground sprint transit activates sprint-jumping");

                // Low overhang above head (y = by + 2.5..3.0 ceiling) MUST suppress flat sprint-jumping!
                for (int x = bx + 1; x <= bx + 6; x++) {
                    level.setBlockAndUpdate(new BlockPos(x, by + 3, bz + 4), Blocks.OAK_LOG.defaultBlockState());
                }
                var lowCeilCmd = nav.step(level, simHero, openObs, sprintGoal, false, true, 12401L);
                suite.check(lowCeilCmd.move().sprint() && !lowCeilCmd.move().jump(),
                        "low 3-block ceiling suppresses flat sprint-jumping so AIs never bang heads");

                // Haste suppresses travel jumps but not an actual one-block climb.
                for (int x = bx + 1; x <= bx + 6; x++) {
                    level.setBlockAndUpdate(new BlockPos(x, by + 3, bz + 4), Blocks.AIR.defaultBlockState());
                }
                var speed = simHero.getAttribute(Attributes.MOVEMENT_SPEED);
                double initialSpeed = speed.getBaseValue();
                speed.setBaseValue(0.28);
                BlockPos step = BlockPos.containing(openStart).east();
                level.setBlockAndUpdate(step, Blocks.STONE.defaultBlockState());
                suite.check(nav.step(level, simHero, openObs, sprintGoal, false, true, 12402L).move().jump(),
                        "departure speed never suppresses a required one-block step-up");
                level.setBlockAndUpdate(step, Blocks.AIR.defaultBlockState());
                speed.setBaseValue(initialSpeed);

                // Melee jump-crit initiation check ("跳劈 +10%"):
                simHero.setPos(openStart.x, openStart.y, openStart.z);
                simHero.setOnGround(true);
                for (int k = 0; k < 20; k++) simHero.tickAuthoritative(12410L + k); // recharge attackStrengthScale -> 1.0
                var meleeSelf = new AiObservation.SelfState(
                        simId, Faction.GUARDIAN, "fenjue", AiHeroPool.Role.BRUISER,
                        simHero.position(), simHero.getEyePosition(), Vec3.ZERO,
                        0f, 0f, 100f, 100f, 0f, 100f, 100f, 6, 500, 0, true, false, null,
                        false, false, false, false, false, false, false, false, false, false, false,
                        new int[5], new int[]{1, 1, 1, 1, 1});
                var rangedSelf = new AiObservation.SelfState(
                        simId, Faction.GUARDIAN, "luoxia", AiHeroPool.Role.RANGED_DPS,
                        simHero.position(), simHero.getEyePosition(), Vec3.ZERO,
                        0f, 0f, 100f, 100f, 0f, 100f, 100f, 6, 500, 0, true, false, null,
                        false, false, false, false, false, false, false, false, false, false, false,
                        new int[5], new int[]{1, 1, 1, 1, 1});
                var meleeObs = new AiObservation(12430L, meleeSelf, List.of(), List.of(),
                        List.of(), List.of(), List.of(), List.of(), List.of(), openObs.arena());
                var rangedObs = new AiObservation(12430L, rangedSelf, List.of(), List.of(),
                        List.of(), List.of(), List.of(), List.of(), List.of(), openObs.arena());
                Vec3 closeTarget = simHero.position().add(2.5, 1.0, 0.0);
                var engageDec = new AiMicroEngine.Decision(AiMicroEngine.Stance.ENGAGE, UUID.randomUUID(), null,
                        closeTarget, closeTarget, Vec3.ZERO, false, false);
                var retreatDec = new AiMicroEngine.Decision(AiMicroEngine.Stance.RETREAT, UUID.randomUUID(), null,
                        openStart, closeTarget, Vec3.ZERO, false, false);
                suite.check(AiTacticalBrain.shouldInitiateMeleeJumpCrit(level, simHero, meleeObs, engageDec, closeTarget),
                        "melee hero initiates jump-crit when in strike range with clear headroom");
                suite.check(!AiTacticalBrain.shouldInitiateMeleeJumpCrit(level, simHero, rangedObs, engageDec, closeTarget)
                                && !AiTacticalBrain.shouldInitiateMeleeJumpCrit(level, simHero, meleeObs, retreatDec, closeTarget),
                        "ranged heroes and retreating melee heroes do NOT initiate melee jump-crit");
            } finally {
                simHero.discardEphemeralResources();
                simHero.discard();
            }

            // 2-block-tall cliff 3D escalation test (Fenjue screenshot regression):
            // Goal is 2b horizontally on top of a 2-block-tall cliff with a ramp 10b to the west ->
            // Fine A* MUST NOT stop at the cliff base (y=by); MUST route up the ramp to y=by+2!
            int cx = 640, cz = 140;
            for (int x = cx - 6; x <= cx + 14; x++) {
                for (int z = cz - 8; z <= cz + 6; z++) {
                    level.setBlockAndUpdate(new BlockPos(x, by - 1, z), Blocks.STONE.defaultBlockState());
                    for (int dy = 0; dy <= 5; dy++) {
                        level.setBlockAndUpdate(new BlockPos(x, by + dy, z), Blocks.AIR.defaultBlockState());
                    }
                }
            }
            // 2-block-tall plateau for z <= cz, x in [cx..cx+12]
            for (int x = cx; x <= cx + 12; x++) {
                for (int z = cz - 6; z <= cz; z++) {
                    level.setBlockAndUpdate(new BlockPos(x, by, z), Blocks.COBBLESTONE.defaultBlockState());
                    level.setBlockAndUpdate(new BlockPos(x, by + 1, z), Blocks.GRASS_BLOCK.defaultBlockState());
                }
            }
            // Walkable 2-step ramp on west end x = cx - 2 (step 1) & cx - 1 (step 2) -> plateau!
            for (int z = cz - 3; z <= cz; z++) {
                level.setBlockAndUpdate(new BlockPos(cx - 2, by, z), Blocks.COBBLESTONE.defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(cx - 1, by, z), Blocks.COBBLESTONE.defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(cx - 1, by + 1, z), Blocks.GRASS_BLOCK.defaultBlockState());
            }
            Vec3 cliffStart = new Vec3(cx + 6.5, by, cz + 1.5);
            Vec3 cliffTopGoal = new Vec3(cx + 6.5, by + 2.0, cz - 1.5);
            AiObservation cliffObs = syntheticObsWithWaypoints(
                    12450L, UUID.randomUUID(), cliffStart, List.of(cliffStart, cliffTopGoal), MatchTempo.CHERRY_V3);
            com.myriad.game.ai.engine.AiArenaNavGrid.clear();
            var cliffGrid = com.myriad.game.ai.engine.AiArenaNavGrid.ensureReady(level, cliffObs, 12450L);
            List<Vec3> cliffPath = cliffGrid.planFinePath(cliffStart, cliffTopGoal, cliffObs, false, 450);
            suite.check(!cliffPath.isEmpty()
                            && cliffPath.getLast().y >= by + 1.85
                            && cliffPath.getLast().distanceTo(cliffTopGoal) <= 2.5,
                    "2-block cliff goal routes cleanly up side ramp to y+2 instead of terminating at cliff base");
            com.myriad.game.ai.engine.AiArenaNavGrid.clear();
        }

        // 2q. Base-emergency defense & far-map recall regression:
        // When own Crystal is under attack (<60% HP with enemy near Crystal), a teammate 200b away in the
        // enemy jungle MUST trigger DEFEND_BASE, recall home immediately, and refuse to chase distant enemies!
        {
            UUID defSelfId = UUID.randomUUID();
            UUID siegeEnemyId = UUID.randomUUID();
            UUID jungleEnemyId = UUID.randomUUID();
            Vec3 ownFtn = new Vec3(-138, 64, 35);
            Vec3 ownCry = new Vec3(-123, 64, 35);
            Vec3 enemyCry = new Vec3(123, 64, -35);
            Vec3 enemyFtn = new Vec3(138, 64, -35);
            var arena = new AiObservation.ArenaContext(
                    12500L, MatchTempo.CHERRY_V3, ownFtn, enemyFtn, ownCry, enemyCry,
                    List.of(ownCry, new Vec3(0, 64, 0), enemyCry),
                    false, false, false, 3, 0);
            // Self is deep in enemy jungle at (95, -45), enemy bait is 15b away at (82, -38),
            // while own Crystal is at 48% HP with an enemy attacking from (-102, 35)!
            var defSelf = new AiObservation.SelfState(
                    defSelfId, Faction.GUARDIAN, "chixiao", AiHeroPool.Role.VANGUARD,
                    new Vec3(95, 64, -45), new Vec3(95, 65.62, -45), Vec3.ZERO,
                    0f, 0f, 100f, 100f, 0f, 100f, 100f, 16, 1500, 0, true, false, null,
                    false, false, false, false, false, false, false, false, false, false, false,
                    new int[5], new int[]{3, 3, 3, 2, 1});
            var dyingCrystal = new AiObservation.ObjectiveView(
                    UUID.randomUUID(), "CRYSTAL", Faction.GUARDIAN, 3, ownCry, 1920f, 4000f, null, 16.0);
            var siegeIntel = new AiObservation.EnemyCue(
                siegeEnemyId, AiHeroPool.Role.ASSASSIN, new Vec3(-102, 64, 35),
                1800f, 2000f, 0f, 16, true, true,
                false, false, false,
                false, false, false, false, 1.0f);
            var jungleBait = enemyView(jungleEnemyId, new Vec3(82, 64, -38), Vec3.ZERO, 1400f, 2000f, false, 12500L);
            var defObs = new AiObservation(12500L, defSelf, List.of(), List.of(jungleBait),
                    List.of(dyingCrystal), List.of(), List.of(), List.of(), List.of(), arena, List.of(siegeIntel));
            var defSeat = new MatchSeat(UUID.randomUUID(), 0, com.myriad.game.ai.ParticipantType.AI, defSelfId,
                    "ai_0", "[AI] 赤霄", Faction.GUARDIAN, "chixiao", AiDifficulty.HARD, AiStatAssist.NONE);
            var defMacro = new com.myriad.game.ai.tactics.AiMacroPlanner(new com.myriad.game.ai.tactics.AiTeamSignalCoordinator());
            var defPlan = defMacro.evaluate(defObs, new AiReactionBuffer(AiDifficulty.HARD, 77L), defSeat, 12500L);
            suite.check(defPlan.directive() == com.myriad.game.ai.tactics.AiMacroPlanner.Directive.DEFEND_BASE,
                    "dying own crystal under siege triggers DEFEND_BASE via allied sight even from 200b away");
            suite.check(!com.myriad.game.ai.tactics.AiMacroPlanner.shouldRecallNow(defObs, defPlan),
                    "Do not channel in reach of a nearby mage even in a base emergency");
            var clearRoute = new AiObservation(12500L, defSelf, List.of(), List.of(),
                    List.of(dyingCrystal), List.of(), List.of(), List.of(), List.of(), arena, List.of(siegeIntel));
            suite.check(com.myriad.game.ai.tactics.AiMacroPlanner.shouldRecallNow(clearRoute, defPlan),
                    "Once clear, recall across the map to save the crystal");
            var defMem = new AiReactionBuffer(AiDifficulty.HARD, 77L);
            defMem.ingest(defObs, 12500L);
            var defMicro = new AiMicroEngine().evaluate(
                    defObs, defMem, defPlan.goal(), false, false, true,
                    com.myriad.game.ai.tactics.AiTeamCoordinator.TeamPlan.EMPTY, 12500L);
            suite.check(defMicro.stance() == AiMicroEngine.Stance.RETREAT
                            && defMicro.moveGoal().distanceTo(ownCry) <= 5.0,
                    "base-emergency override refuses to chase enemy-jungle bait and forces retreat/recall toward dying crystal");
        }

        // 3. Scheduler budget overrun degradation: with 1ns budget, planning degrades while fair vision,
        // reaction delay, and motion STILL execute cleanly!
        AiSchedulerBudget.resetTelemetry();
        AiSchedulerBudget.setTickBudgetNanos(1L); // force budget overrun on every tick
        AiMatchRuntime.setDefaultControllerFactory(seat -> new AiTacticalBrain(seat, 42L + seat.seatIndex()));
        var human = suite.player(1);
        List<MatchSeat.Spec> specs = List.of(
                MatchSeat.Spec.human(human.getUUID(), human.getName().getString(), Faction.GUARDIAN),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.EASY, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.HARD, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.EASY, AiStatAssist.NONE));
        suite.check(GameManager.get().startSeatedMatch(server, List.of(human), specs),
                "5-AI seated match started for budget degradation verification");
        // Advance through draft + prep into PLAYING.
        long now = server.overworld().getGameTime();
        int guard = 0;
        while (GameManager.get().getPhase() != GameManager.Phase.PLAYING && guard++ < 700) {
            now++;
            suite.clock(now);
            if (human.getUUID().equals(GameManager.get().queueCurrentPicker())) {
                GameManager.get().queueLock(human, "yike");
            }
            GameManager.get().tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PLAYING, "entered PLAYING with 5 tactical AI brains");
        // Tick 30 combat ticks under forced overrun budget!
        for (int i = 0; i < 30; i++) {
            now++;
            suite.clock(now);
            GameManager.get().tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        var stats = AiSchedulerBudget.snapshotTelemetry();
        suite.check(stats.samples() >= 25 && stats.degradedCalls() > 0,
                "overrun budget triggered graceful planning degradation without crashing: " + stats);
        // Verify all 5 AI entities remained alive, valid, and carry synced custom display names ("[AI] ...")!
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            suite.check(ai.isAlive() && !ai.isRemoved(), "AI remained healthy under budget degradation");
            suite.check(ai.hasCustomName() && ai.getCustomName() != null
                            && ai.getCustomName().getString().startsWith("[AI] "),
                    "AI entity syncs clean custom display name instead of internal profile ID: "
                            + (ai.getCustomName() == null ? "null" : ai.getCustomName().getString()));
        }
    }

    private static AiObservation.EnemyHeroView enemyView(
            UUID id, Vec3 pos, Vec3 vel, float hp, float maxHp, boolean cc, long tick) {
        return new AiObservation.EnemyHeroView(
                id, "hanze", AiHeroPool.Role.MAGE, pos, vel, 0f, hp, maxHp, 0f, cc, false, null, tick);
    }

    private static AiObservation syntheticObs(
            long tick, UUID selfId, Vec3 selfPos, AiHeroPool.Role role, float hp,
            List<AiObservation.AllyHeroView> allies,
            List<AiObservation.EnemyHeroView> enemies,
            List<AiObservation.ObjectiveView> objectives) {
        var self = new AiObservation.SelfState(
                selfId, Faction.GUARDIAN, role == AiHeroPool.Role.RANGED_DPS ? "luoxia" : "hanze",
                role, selfPos, selfPos.add(0, 1.62, 0), Vec3.ZERO,
                0f, 0f, hp, 100f, 0f, 100f, 100f, 5, 500, 0, true, false, null,
                false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        var arena = new AiObservation.ArenaContext(
                tick, MatchTempo.CHERRY_V4, new Vec3(-30, 64, 0), new Vec3(60, 64, 0),
                new Vec3(-25, 64, 0), new Vec3(55, 64, 0),
                List.of(new Vec3(-25, 64, 0), new Vec3(15, 64, 0), new Vec3(55, 64, 0)),
                false, false, false, Math.max(1, enemies.size()), 0);
        return new AiObservation(tick, self, allies, enemies, objectives, List.of(), List.of(), List.of(), List.of(), arena);
    }

    private static AiObservation syntheticObsWithWaypoints(
            long tick, UUID selfId, Vec3 selfPos, List<Vec3> waypoints, MatchTempo tempo) {
        var self = new AiObservation.SelfState(
                selfId, Faction.GUARDIAN, "chixiao", AiHeroPool.Role.VANGUARD, selfPos, selfPos.add(0, 1.62, 0), Vec3.ZERO,
                0f, 0f, 100f, 100f, 0f, 100f, 100f, 1, 500, 0, true, false, null,
                false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        // Keep synthetic fountains clear of test waypoints so enemy-fountain exclusion never sits on top of a nav goal.
        Vec3 ownFtn = waypoints.getFirst().add(-24, 0, 0);
        Vec3 enemyFtn = waypoints.getLast().add(24, 0, 0);
        var arena = new AiObservation.ArenaContext(
                tick, tempo, ownFtn, enemyFtn,
                ownFtn.add(10, 0, 0), enemyFtn.add(-10, 0, 0), waypoints,
                false, false, false, 3, 0);
        return new AiObservation(tick, self, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), arena);
    }
}
