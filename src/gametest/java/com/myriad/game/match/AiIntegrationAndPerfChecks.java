package com.myriad.game.match;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.myriad.character.CharacterType;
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
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiBrainFactory;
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
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Automated end-to-end integration, 5-AI CPU performance benchmark, degradation & fault drills for #366:
 * - Solo 1-human + 5-AI full chain (entry -> draft -> prep -> 240t opening -> 1200t sustained -> crystal win -> lobby)
 * - Multiplayer 3-human + 3-AI full chain (invite -> join/switch -> custom assist -> highlight -> draft -> win -> rebuild)
 * - Same-environment baseline (0 AI) vs 5-AI loaded P50/P95/P99 AI & fixture tick timing benchmark
 * - Budget overrun degradation, silent fault recovery within 12s, unrecoverable fault timeout abort & clean teardown
 */
public final class AiIntegrationAndPerfChecks {
    static final List<String> BENCHMARK_AI = List.of("qingluo", "lingyuan", "luoxia", "jie", "xuanchen");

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
            // A random live match UUID also randomizes build choice. Pair only the test controller seeds.
            Long seed = Long.getLong("myriad.aiSeed");
            if (seed != null) AiMatchRuntime.setDefaultControllerFactory(seat -> AiBrainFactory.create(
                    new MatchSeat(new UUID(0, seed), seat.seatIndex(), seat.type(), seat.playerId(),
                            seat.profileName(), seat.displayName(), seat.faction(), seat.lockedCharacterId(),
                            seat.difficulty(), seat.statAssist())));
            var soloPerf = runSoloFullChainAndBenchmark(suite, server, 240);
            AiMatchRuntime.setDefaultControllerFactory(null);

            // 3. Full Multiplayer 3-human + 3-AI end-to-end chain with custom difficulty/assist + next-round rebuild!
            runMultiplayerFullChainAndRebuild(suite, server);

            // 4. Budget overrun degradation + silent fault recovery + unrecoverable timeout abort drills!
            var drillReport = runDegradationAndFaultDrills(suite, server);

            // Write structured benchmark report to build/reports/ai-perf-benchmark.json (relative to repo root).
            writeBenchmarkReport(baselineTickNs, soloPerf, drillReport);

            // At 20 TPS reserve at least 80% of a tick even at the opening P99.
            // Keep the original 2/4 ms targets once the initial fight has settled.
            checkBudget(suite, "opening", soloPerf.aiTelemetry(), soloPerf.initial(), 240, 5, 10);
            checkBudget(suite, "sustained", soloPerf.sustainedTelemetry(), soloPerf.sustained(), 600, 2, 4);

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

    private static void checkBudget(ArenaFixtureChecks.Suite suite, String stage, AiSchedulerBudget.Telemetry ai,
                                    TickWindow fixture, int minimum, double p95, double p99) {
        suite.check(ai.samples() >= minimum && ai.samples() == fixture.ticks,
                stage + " incomplete timing samples: " + ai.samples() + "/" + fixture.ticks);
        suite.check(ai.p95Ms() <= p95 && ai.p99Ms() <= p99,
                stage + " 5-seat AI P95/P99 " + ai.p95Ms() + "/" + ai.p99Ms() + "ms, limits " + p95 + "/" + p99);
        // Track individual spikes too. A series of stalls can hide in the last percentile.
        suite.check(fixture.longestOverrun() < 3, stage + " three consecutive fixture ticks exceeded 50ms");
    }

    private record LoadedBenchResult(
            TickWindow preparation, TickWindow warmup, TickWindow initial, AiSchedulerBudget.Telemetry aiTelemetry,
            TickWindow sustained, AiSchedulerBudget.Telemetry sustainedTelemetry, JsonArray builds) {}

    // These are fixture ticks (queue + manager + AI), not natural world ticks. Time the entire
    // AI runtime separately from scheduler spend so grid preparation and entity work stay visible.
    private static final class TickWindow {
        final long[] fullTickNs;
        final long[] runtimeNs;
        final int[] heroDamage;
        int ticks;

        TickWindow(int capacity) {
            fullTickNs = new long[capacity];
            runtimeNs = new long[capacity];
            heroDamage = new int[capacity];
        }

        boolean hasRoom() {
            return ticks < fullTickNs.length;
        }

        void tick(MinecraftServer server, GameManager gm, long now, UUID[] heroes) {
            long start = System.nanoTime();
            QueueLobby.tick(server);
            gm.tick(server, now);
            long aiStart = System.nanoTime();
            AiMatchRuntime.tickServer(server, now);
            long end = System.nanoTime();
            fullTickNs[ticks] = end - start;
            runtimeNs[ticks] = end - aiStart;
            // Read the cumulative scoreboard after timing. No snapshots or sorting in the loop.
            if (heroes != null) {
                for (UUID id : heroes) heroDamage[ticks] += gm.heroDamageOf(id);
            }
            ticks++;
        }

        int longestOverrun() {
            int streak = 0, peak = 0;
            for (int i = 0; i < ticks; i++) {
                streak = fullTickNs[i] > 50_000_000L ? streak + 1 : 0;
                peak = Math.max(peak, streak);
            }
            return peak;
        }

        JsonObject describe(int firstPlayTick, int previousDamage) {
            JsonObject report = new JsonObject();
            report.addProperty("ticks", ticks);
            if (ticks == 0) return report;
            long[] sorted = Arrays.copyOf(fullTickNs, ticks);
            Arrays.sort(sorted);
            report.addProperty("fixtureOver50Ms", Arrays.stream(sorted).filter(t -> t > 50_000_000L).count());
            report.addProperty("fixtureLongestOver50Ms", longestOverrun());
            report.addProperty("fixtureP95Ms", pctMs(sorted, 0.95));
            report.addProperty("fixtureP99Ms", pctMs(sorted, 0.99));
            int peak = 0;
            int firstHit = -1;
            for (int i = 0; i < ticks; i++) {
                if (fullTickNs[i] > fullTickNs[peak]) peak = i;
                if (firstHit < 0 && heroDamage[i] > previousDamage) firstHit = i;
            }
            report.addProperty("fixtureMaxMs", pctMs(sorted, 1.0));
            report.addProperty("fixtureMaxPlayTick", firstPlayTick + peak);
            if (firstPlayTick > 0) {
                report.addProperty("heroDamage", heroDamage[ticks - 1] - previousDamage);
                if (firstHit >= 0) report.addProperty("firstHeroDamagePlayTick", firstPlayTick + firstHit);
            }
            JsonArray slow = new JsonArray();
            IntStream.range(0, ticks).boxed().sorted(Comparator.comparingLong((Integer i) -> runtimeNs[i]).reversed())
                    .limit(5).forEach(i -> {
                        JsonObject sample = new JsonObject();
                        sample.addProperty("playTick", firstPlayTick + i);
                        sample.addProperty("runtimeMs", round3(runtimeNs[i] / 1_000_000.0));
                        sample.addProperty("fixtureMs", round3(fullTickNs[i] / 1_000_000.0));
                        if (firstPlayTick > 0) sample.addProperty("heroDamage",
                                heroDamage[i] - (i == 0 ? previousDamage : heroDamage[i - 1]));
                        slow.add(sample);
                    });
            report.add("slowestRuntimeTicks", slow);
            return report;
        }
    }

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
                .setSlotDifficulty(3, AiDifficulty.HARD);
        // Keep both original combat paths alongside a sword user, the crescent weapon and a portal caster.
        for (int i = 0; i < BENCHMARK_AI.size(); i++) cfg.setSlotPinnedRole(i + 1, BENCHMARK_AI.get(i));
        suite.check(AiLobbyManager.handle(solo, new AiLobbyActionPayload("solo_start", 0L, "", cfg.toJsonString())),
                "solo full-chain start accepted");
        GameManager gm = GameManager.get();
        long now = server.overworld().getGameTime();
        var preparation = new TickWindow(750);
        while (gm.getPhase() != GameManager.Phase.PLAYING && preparation.hasRoom()) {
            now++;
            suite.clock(now);
            if (solo.getUUID().equals(gm.queueCurrentPicker())) {
                QueueLobby.handle(solo, new LobbyNetworking.Action("lock", "yike", QueueLobby.snapshot(solo).pickToken()));
            }
            preparation.tick(server, gm, now, null);
        }
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING && AiMatchRuntime.aiPlayers().size() == 5,
                "solo full-chain entered PLAYING with 5 live AI heroes");
        for (var seat : AiMatchRuntime.aiSeats()) {
            suite.check(BENCHMARK_AI.contains(seat.pinnedCharacterId())
                            && seat.pinnedCharacterId().equals(seat.lockedCharacterId()),
                    "benchmark lineup honored " + seat.pinnedCharacterId());
        }

        // Grant mid-game XP & gold so all 5 AIs run full skill learning, attribute shopping, pathing, and combat!
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            PlayerData d = PlayerDataProvider.get(ai);
            LevelSystem.addXp(ai, d, 2200);
            PlayerDataProvider.grantMatchGold(ai, d, 1800);
        }

        UUID[] heroes = AiMatchRuntime.aiPlayers().stream().map(AiHeroPlayer::getUUID).toArray(UUID[]::new);
        var warmup = new TickWindow(30);
        while (warmup.hasRoom()) {
            suite.clock(++now);
            warmup.tick(server, gm, now, heroes);
        }

        AiSchedulerBudget.resetTelemetry();
        var loaded = new TickWindow(measureTicks);
        while (loaded.hasRoom()) {
            suite.clock(++now);
            loaded.tick(server, gm, now, heroes);
        }
        var aiStats = AiSchedulerBudget.snapshotTelemetry();

        // Freeze opening stats before continuing the same fight. The rolling 512-tick
        // snapshot cannot cover the sustained window, so use the full histogram (10 us bins).
        AiSchedulerBudget.resetTelemetry();
        var sustained = new TickWindow(1200);
        while (sustained.hasRoom() && gm.getPhase() == GameManager.Phase.PLAYING) {
            suite.clock(++now);
            sustained.tick(server, gm, now, heroes);
        }
        var sustainedStats = AiSchedulerBudget.matchTelemetry();
        JsonArray builds = new JsonArray();
        for (var seat : AiMatchRuntime.aiSeats()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("seat", seat.seatIndex());
            entry.addProperty("hero", seat.lockedCharacterId());
            if (AiMatchRuntime.controller(seat.playerId()) instanceof AiTacticalBrain brain
                    && brain.heroPlugin() instanceof AiHeroCombatRouter router) {
                entry.addProperty("build", router.buildName());
            }
            builds.add(entry);
        }

        // Finish match by destroying enemy crystal and confirm clean settlement + teardown!
        gm.crystalDestroyed(gm.factionOf(solo), now);
        now += 100;
        suite.clock(now);
        gm.tick(server, now);
        suite.check(gm.getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats()
                        && AiMatchRuntime.aiPlayers().isEmpty(),
                "solo full-chain settled and cleaned up cleanly");

        return new LoadedBenchResult(preparation, warmup, loaded, aiStats, sustained, sustainedStats, builds);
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
        int guard = 0;
        while (gm.getPhase() != GameManager.Phase.PLAYING && guard++ < 750) {
            now++;
            suite.clock(now);
            UUID cur = gm.queueCurrentPicker();
            MatchSeat seat = AiMatchRuntime.seat(cur);
            if (seat != null && seat.isHuman()) {
                ServerPlayer sp = server.getPlayerList().getPlayer(cur);
                lockAvailable(suite, gm, sp, sp == p1 ? "yike" : sp == p2 ? "yingxiao" : "cendu");
            }
            QueueLobby.tick(server);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING && AiMatchRuntime.aiPlayers().size() == 3,
                "multiplayer 3-human + 3-AI entered PLAYING");
        suite.check(gm.queuePickOrder().stream().map(gm::queuePickedRole).filter(id -> !id.isBlank())
                .distinct().count() == 6, "all six seats have distinct picks after multiplayer draft");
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

    /** Team highlights cannot reserve a pick against the other team. Only consult public locks. */
    private static void lockAvailable(ArenaFixtureChecks.Suite suite, GameManager gm, ServerPlayer human, String preferred) {
        var taken = gm.queuePickOrder().stream().map(gm::queuePickedRole).toList();
        String role = taken.contains(preferred) ? Arrays.stream(CharacterType.playableValues())
                .map(CharacterType::getId).filter(id -> !taken.contains(id)).findFirst().orElseThrow() : preferred;
        QueueLobby.handle(human, new LobbyNetworking.Action("lock", role, QueueLobby.snapshot(human).pickToken()));
        suite.check(gm.queuePickedRole(human.getUUID()).equals(role), "human draft lock accepted for " + role);
    }

    private static long playDrillDraft(ArenaFixtureChecks.Suite suite, MinecraftServer server, ServerPlayer human) {
        var gm = GameManager.get();
        long now = server.overworld().getGameTime();
        for (int i = 0; i < 750 && gm.getPhase() != GameManager.Phase.PLAYING; i++) {
            suite.clock(++now);
            if (human.getUUID().equals(gm.queueCurrentPicker())) lockAvailable(suite, gm, human, "yike");
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING && AiMatchRuntime.aiPlayers().size() == 5,
                "fault drill starts only after all five AIs have entered play");
        return now;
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
        long now = playDrillDraft(suite, server, p1);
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
        now = playDrillDraft(suite, server, p1);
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
        now = playDrillDraft(suite, server, p1);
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
            long[] fullSorted = loaded.initial().fullTickNs.clone();
            Arrays.sort(fullSorted);
            JsonObject root = new JsonObject();
            if (Long.getLong("myriad.aiSeed") != null) root.addProperty("controllerSeed", Long.getLong("myriad.aiSeed"));
            root.addProperty("baselineTicks", baseNs.length);
            root.addProperty("baselineServerP50Ms", pctMs(baseNs, 0.50));
            root.addProperty("baselineServerP95Ms", pctMs(baseNs, 0.95));
            root.addProperty("baselineServerP99Ms", pctMs(baseNs, 0.99));
            root.addProperty("loadedTicks", loaded.initial().ticks);
            root.addProperty("loadedHeroes", String.join(",", BENCHMARK_AI));
            root.add("loadedBuilds", loaded.builds());
            root.addProperty("loadedDurationSeconds", loaded.initial().ticks / 20.0);
            root.addProperty("loadedServerP50Ms", pctMs(fullSorted, 0.50));
            root.addProperty("loadedServerP95Ms", pctMs(fullSorted, 0.95));
            root.addProperty("loadedServerP99Ms", pctMs(fullSorted, 0.99));
            root.addProperty("aiIncrementalP50Ms", round3(loaded.aiTelemetry().p50Ms()));
            root.addProperty("aiIncrementalP95Ms", round3(loaded.aiTelemetry().p95Ms()));
            root.addProperty("aiIncrementalP99Ms", round3(loaded.aiTelemetry().p99Ms()));
            root.addProperty("aiIncrementalMaxMs", round3(loaded.aiTelemetry().maxMs()));
            root.addProperty("initialMeetsLegacyTarget",
                    loaded.aiTelemetry().p95Ms() <= 2 && loaded.aiTelemetry().p99Ms() <= 4);
            // Play tick zero is the transition to PLAYING. Earlier preparation ticks are negative.
            var prep = loaded.preparation();
            var warmup = loaded.warmup();
            var initial = loaded.initial();
            root.add("preparation", prep.describe(1 - prep.ticks, 0));
            root.add("warmup", warmup.describe(1, 0));
            root.add("initial", initial.describe(1 + warmup.ticks, warmup.heroDamage[warmup.ticks - 1]));
            var sustained = loaded.sustained().describe(
                    1 + warmup.ticks + initial.ticks, initial.heroDamage[initial.ticks - 1]);
            var gson = new GsonBuilder().setPrettyPrinting().create();
            sustained.add("aiHistogram", gson.toJsonTree(loaded.sustainedTelemetry()));
            root.add("sustained", sustained);
            root.addProperty("overrunDegradedCalls", drills.overrunDegradedCalls());
            root.addProperty("silentRecoveryPassed", drills.silentRecoveryPassed());
            root.addProperty("timeoutAbortPassed", drills.timeoutAbortPassed());

            Path out = Path.of("..", "build", "reports", "ai-perf-benchmark.json").normalize();
            com.myriad.Myriad.LOGGER.info("[ai-perf] {}", root);
            Files.createDirectories(out.getParent());
            Files.writeString(out, gson.toJson(root));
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
