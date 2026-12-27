package com.myriad.game.match;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.lobby.AiLobbyConfig;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Automated end-to-end integration, 5-AI CPU performance benchmark, degradation & fault drills for #366:
 * - Solo 1-human + 5-AI full chain (entry -> draft -> prep -> live 240t combat/pathing/progression -> crystal win -> lobby)
 * - Multiplayer 3-human + 3-AI full chain (invite -> join/switch -> custom assist -> highlight -> draft -> win -> rebuild)
 * - Same-environment baseline (0 AI) vs 5-AI loaded P50/P95/P99 AI & full server tick timing benchmark
 * - Budget overrun degradation, silent fault recovery within 12s, unrecoverable fault timeout abort & clean teardown
 */
public final class AiIntegrationAndPerfChecks {
    private AiIntegrationAndPerfChecks() {}

    public static void run(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            AiLobbyManager.setRngForTest(new Random(366L));
            AiSchedulerBudget.setTickBudgetNanos(AiSchedulerBudget.DEFAULT_TICK_BUDGET_NANOS);
            AiSchedulerBudget.resetTelemetry();

            // 1. Measure baseline server tick (0 AI, 120 ticks) in the exact same arena environment.
            long[] baselineTickNs = measureBaselineServerTicks(suite, server, 120);

            // 2. Full Solo 1-human + 5-AI end-to-end chain + 240-tick loaded benchmark!
            var soloPerf = runSoloFullChainAndBenchmark(suite, server, 240);

            // 3. Full Multiplayer 3-human + 3-AI end-to-end chain with custom difficulty/assist + next-round rebuild!
            runMultiplayerFullChainAndRebuild(suite, server);

            // 4. Budget overrun degradation + silent fault recovery + unrecoverable timeout abort drills!
            var drillReport = runDegradationAndFaultDrills(suite, server);

            // Write structured benchmark report to build/reports/ai-perf-benchmark.json (relative to repo root).
            writeBenchmarkReport(baselineTickNs, soloPerf, drillReport);

            // Verify P95/P99 against #360 round-1 targets (P95 <= 2.0ms, P99 <= 4.0ms).
            suite.check(soloPerf.aiTelemetry().p95Ms() <= 2.0,
                    "5-seat AI P95 latency within 2.0ms target: " + soloPerf.aiTelemetry().p95Ms() + "ms");
            suite.check(soloPerf.aiTelemetry().p99Ms() <= 4.0,
                    "5-seat AI P99 latency within 4.0ms target: " + soloPerf.aiTelemetry().p99Ms() + "ms");

            helper.succeed();
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            AiSchedulerBudget.setTickBudgetNanos(AiSchedulerBudget.DEFAULT_TICK_BUDGET_NANOS);
            AiSchedulerBudget.resetTelemetry();
            AiLobbyManager.setSoloModeOverrideForTest(null);
            AiLobbyManager.setRouteReadyOverrideForTest(null);
            AiLobbyManager.setRngForTest(null);
            AiLobbyManager.clear();
            AiMatchRuntime.setFaultRecoveryTicks(AiMatchRuntime.DEFAULT_FAULT_RECOVERY_TICKS);
            AiMatchRuntime.setDefaultControllerFactory(null);
            AiMatchRuntime.cleanup(server);
            if (GameManager.get() != null) {
                GameManager.get().resetToLobby(server, false);
            }
            QueueLobby.reset(server);
            suite.removePlayers();
        }
    }

    private record LoadedBenchResult(
            int ticks,
            long[] fullTickNs,
            AiSchedulerBudget.Telemetry aiTelemetry) {}

    private record DrillReport(
            long overrunDegradedCalls,
            boolean silentRecoveryPassed,
            boolean timeoutAbortPassed) {}

    private static long[] measureBaselineServerTicks(ArenaFixtureChecks.Suite suite, MinecraftServer server, int ticks) {
        long now = server.overworld().getGameTime();
        // Warmup 20 ticks
        for (int i = 0; i < 20; i++) {
            now++;
            suite.clock(now);
            QueueLobby.tick(server);
            GameManager.get().tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        long[] samples = new long[ticks];
        for (int i = 0; i < ticks; i++) {
            now++;
            suite.clock(now);
            long t0 = System.nanoTime();
            QueueLobby.tick(server);
            GameManager.get().tick(server, now);
            AiMatchRuntime.tickServer(server, now);
            samples[i] = System.nanoTime() - t0;
        }
        return samples;
    }

    private static LoadedBenchResult runSoloFullChainAndBenchmark(
            ArenaFixtureChecks.Suite suite, MinecraftServer server, int measureTicks) {
        AiLobbyManager.setSoloModeOverrideForTest(true);
        ServerPlayer solo = suite.player(1);

        AiLobbyConfig cfg = AiLobbyConfig.defaults()
                .setGlobalDifficulty(AiDifficulty.NORMAL)
                .setSlotDifficulty(3, AiDifficulty.HARD)
                .setSlotPinnedRole(1, "qingluo")
                .setSlotPinnedRole(3, "luoxia");
        suite.check(AiLobbyManager.handle(solo, new AiLobbyActionPayload("solo_start", 0L, "", cfg.toJsonString())),
                "solo full-chain start accepted");
        GameManager gm = GameManager.get();
        long now = server.overworld().getGameTime();
        int guard = 0;
        while (gm.getPhase() != GameManager.Phase.PLAYING && guard++ < 750) {
            now++;
            suite.clock(now);
            if (solo.getUUID().equals(gm.queueCurrentPicker())) {
                QueueLobby.handle(solo, new LobbyNetworking.Action("lock", "yike", QueueLobby.snapshot(solo).pickToken()));
            }
            QueueLobby.tick(server);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING && AiMatchRuntime.aiPlayers().size() == 5,
                "solo full-chain entered PLAYING with 5 live AI heroes");

        // Grant mid-game XP & gold so all 5 AIs run full skill learning, attribute shopping, pathing, and combat!
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            PlayerData d = PlayerDataProvider.get(ai);
            LevelSystem.addXp(ai, d, 2200);
            PlayerDataProvider.grantMatchGold(ai, d, 1800);
        }

        // Warmup 30 ticks (JIT + reaction buffer fill) before recording benchmark window.
        for (int i = 0; i < 30; i++) {
            now++;
            suite.clock(now);
            QueueLobby.tick(server);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }

        AiSchedulerBudget.resetTelemetry();
        long[] fullSamples = new long[measureTicks];
        for (int i = 0; i < measureTicks; i++) {
            now++;
            suite.clock(now);
            long t0 = System.nanoTime();
            QueueLobby.tick(server);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
            fullSamples[i] = System.nanoTime() - t0;
        }
        var aiStats = AiSchedulerBudget.snapshotTelemetry();

        // Finish match by destroying enemy crystal and confirm clean settlement + teardown!
        gm.crystalDestroyed(gm.factionOf(solo), now);
        now += 100;
        suite.clock(now);
        gm.tick(server, now);
        suite.check(gm.getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats()
                        && AiMatchRuntime.aiPlayers().isEmpty(),
                "solo full-chain settled and cleaned up cleanly");

        return new LoadedBenchResult(measureTicks, fullSamples, aiStats);
    }

    private static void runMultiplayerFullChainAndRebuild(ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        AiLobbyManager.setSoloModeOverrideForTest(false);
        ServerPlayer p1 = suite.player(1);
        ServerPlayer p2 = suite.player(2);
        ServerPlayer p3 = suite.player(3);

        AiLobbyConfig mpCfg = AiLobbyConfig.defaults()
                .setGlobalDifficulty(AiDifficulty.NORMAL)
                .setTeamDifficulty(false, AiDifficulty.HARD)
                .setTeamAssist(false, new AiStatAssist(115, 110, 105));
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("invite_create", 0L, "manual", mpCfg.toJsonString())),
                "multiplayer 3v3 AI invite created");
        long token = AiLobbyManager.activeInviteToken();
        suite.check(AiLobbyManager.handle(p2, new AiLobbyActionPayload("invite_join", token, "", "")), "p2 joined");
        suite.check(AiLobbyManager.handle(p3, new AiLobbyActionPayload("invite_join", token, "", "")), "p3 joined");
        suite.check(AiLobbyManager.handle(p3, new AiLobbyActionPayload("invite_switch", token, "", "")), "p3 switched to Beta (2v1 humans)");

        long now = server.overworld().getGameTime();
        for (int i = 0; i < 320; i++) {
            now++;
            suite.clock(now);
            QueueLobby.tick(server);
            GameManager.get().tick(server, now);
            if (GameManager.get().getPhase() == GameManager.Phase.PICKING) break;
        }
        GameManager gm = GameManager.get();
        suite.check(gm.getPhase() == GameManager.Phase.PICKING && AiMatchRuntime.aiSeats().size() == 3,
                "multiplayer 3-human + 3-AI locked into PICKING");

        // Team-only highlight + complete draft -> PLAYING -> crystal settlement -> clean next-round rebuild!
        QueueLobby.handle(p1, new LobbyNetworking.Action("show_pick", "yike", QueueLobby.snapshot(p1).pickToken()));
        List<String> humanRoles = List.of("yike", "yingxiao", "cendu");
        int hIdx = 0;
        int guard = 0;
        while (gm.getPhase() != GameManager.Phase.PLAYING && guard++ < 750) {
            now++;
            suite.clock(now);
            UUID cur = gm.queueCurrentPicker();
            MatchSeat seat = AiMatchRuntime.seat(cur);
            if (seat != null && seat.isHuman()) {
                ServerPlayer sp = server.getPlayerList().getPlayer(cur);
                QueueLobby.handle(sp, new LobbyNetworking.Action("lock", humanRoles.get(hIdx++ % humanRoles.size()),
                        QueueLobby.snapshot(sp).pickToken()));
            }
            QueueLobby.tick(server);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING && AiMatchRuntime.aiPlayers().size() == 3,
                "multiplayer 3-human + 3-AI entered PLAYING");
        for (int i = 0; i < 40; i++) {
            now++;
            suite.clock(now);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        gm.crystalDestroyed(Faction.GUARDIAN, now);
        now += 100;
        suite.clock(now);
        gm.tick(server, now);
        suite.check(gm.getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats(),
                "multiplayer full-chain settled and cleaned up cleanly");
    }

    private static DrillReport runDegradationAndFaultDrills(ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        // 1. Overrun degradation drill (1ns budget).
        AiSchedulerBudget.resetTelemetry();
        AiSchedulerBudget.setTickBudgetNanos(1L);
        AiLobbyManager.setSoloModeOverrideForTest(true);
        ServerPlayer p1 = suite.player(1);
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_start", 0L, "", "")),
                "drill match started");
        GameManager gm = GameManager.get();
        long now = server.overworld().getGameTime();
        int guard = 0;
        while (gm.getPhase() != GameManager.Phase.PLAYING && guard++ < 750) {
            now++;
            suite.clock(now);
            if (p1.getUUID().equals(gm.queueCurrentPicker())) {
                QueueLobby.handle(p1, new LobbyNetworking.Action("lock", "yike", QueueLobby.snapshot(p1).pickToken()));
            }
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        for (int i = 0; i < 15; i++) {
            now++;
            suite.clock(now);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        long degraded = AiSchedulerBudget.snapshotTelemetry().degradedCalls();
        suite.check(degraded > 0, "overrun degradation fired cleanly: " + degraded);
        AiSchedulerBudget.setTickBudgetNanos(AiSchedulerBudget.DEFAULT_TICK_BUDGET_NANOS);
        gm.resetToLobby(server, false);

        // 2. Silent recovery within 10s window + unrecoverable timeout abort drill.
        AiMatchRuntime.setFaultRecoveryTicks(200); // 10s boundary
        final boolean[] shouldFail = {true};
        final int[] recoverCalls = {0};
        AiMatchRuntime.setDefaultControllerFactory(seat -> new AiSeatController() {
            @Override
            public void tick(AiHeroPlayer player, MatchSeat s, AiMotionController m, AiActionGateway a, long gt) {}

            @Override
            public boolean isFaulted() { return shouldFail[0]; }

            @Override
            public void onRecover(AiHeroPlayer player, MatchSeat s) {
                recoverCalls[0]++;
                if (recoverCalls[0] >= 2) shouldFail[0] = false; // recovers silently on 2nd attempt!
            }
        });
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_start", 0L, "", "")),
                "fault recovery drill match started");
        guard = 0;
        while (gm.getPhase() != GameManager.Phase.PLAYING && guard++ < 750) {
            now++;
            suite.clock(now);
            if (p1.getUUID().equals(gm.queueCurrentPicker())) {
                QueueLobby.handle(p1, new LobbyNetworking.Action("lock", "yike", QueueLobby.snapshot(p1).pickToken()));
            }
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        for (int i = 0; i < 60; i++) {
            now++;
            suite.clock(now);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        boolean silentRecovered = gm.getPhase() == GameManager.Phase.PLAYING && !shouldFail[0] && recoverCalls[0] >= 2;
        suite.check(silentRecovered, "AI recovered silently within 10s window without aborting match");
        gm.resetToLobby(server, false);

        // 3. Unrecoverable fault timeout abort drill.
        AiMatchRuntime.setDefaultControllerFactory(seat -> new AiSeatController() {
            @Override
            public void tick(AiHeroPlayer player, MatchSeat s, AiMotionController m, AiActionGateway a, long gt) {}
            @Override
            public boolean isFaulted() { return true; }
        });
        suite.check(AiLobbyManager.handle(p1, new AiLobbyActionPayload("solo_start", 0L, "", "")),
                "unrecoverable abort drill match started");
        guard = 0;
        while (gm.getPhase() != GameManager.Phase.PLAYING && guard++ < 750) {
            now++;
            suite.clock(now);
            if (p1.getUUID().equals(gm.queueCurrentPicker())) {
                QueueLobby.handle(p1, new LobbyNetworking.Action("lock", "yike", QueueLobby.snapshot(p1).pickToken()));
            }
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        for (int i = 0; i < 210; i++) {
            now++;
            suite.clock(now);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
            if (gm.getPhase() == GameManager.Phase.WAITING) break;
        }
        boolean aborted = gm.getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats()
                && AiMatchRuntime.aiPlayers().isEmpty();
        suite.check(aborted, "unrecoverable fault aborted cleanly after 10s window and released arena");

        return new DrillReport(degraded, silentRecovered, aborted);
    }

    private static void writeBenchmarkReport(long[] baseNs, LoadedBenchResult loaded, DrillReport drills) {
        try {
            Arrays.sort(baseNs);
            long[] fullSorted = Arrays.copyOf(loaded.fullTickNs(), loaded.fullTickNs().length);
            Arrays.sort(fullSorted);
            JsonObject root = new JsonObject();
            root.addProperty("baselineTicks", baseNs.length);
            root.addProperty("baselineServerP50Ms", pctMs(baseNs, 0.50));
            root.addProperty("baselineServerP95Ms", pctMs(baseNs, 0.95));
            root.addProperty("baselineServerP99Ms", pctMs(baseNs, 0.99));
            root.addProperty("loadedTicks", loaded.ticks());
            root.addProperty("loadedDurationSeconds", loaded.ticks() / 20.0);
            root.addProperty("loadedServerP50Ms", pctMs(fullSorted, 0.50));
            root.addProperty("loadedServerP95Ms", pctMs(fullSorted, 0.95));
            root.addProperty("loadedServerP99Ms", pctMs(fullSorted, 0.99));
            root.addProperty("aiIncrementalP50Ms", round3(loaded.aiTelemetry().p50Ms()));
            root.addProperty("aiIncrementalP95Ms", round3(loaded.aiTelemetry().p95Ms()));
            root.addProperty("aiIncrementalP99Ms", round3(loaded.aiTelemetry().p99Ms()));
            root.addProperty("aiIncrementalMaxMs", round3(loaded.aiTelemetry().maxMs()));
            root.addProperty("overrunDegradedCalls", drills.overrunDegradedCalls());
            root.addProperty("silentRecoveryPassed", drills.silentRecoveryPassed());
            root.addProperty("timeoutAbortPassed", drills.timeoutAbortPassed());

            Path out = Path.of("..", "build", "reports", "ai-perf-benchmark.json").normalize();
            Files.createDirectories(out.getParent());
            Files.writeString(out, new GsonBuilder().setPrettyPrinting().create().toJson(root));
            com.myriad.Myriad.LOGGER.info("[ai-perf] {}", root);
        } catch (Exception ex) {
            com.myriad.Myriad.LOGGER.warn("[ai-perf] Failed writing benchmark report", ex);
        }
    }

    private static double pctMs(long[] sorted, double p) {
        int idx = (int) ((sorted.length - 1) * p);
        return round3(sorted[idx] / 1_000_000.0);
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
