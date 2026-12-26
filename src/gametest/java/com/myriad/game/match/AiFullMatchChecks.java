package com.myriad.game.match;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.AiSeatController;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.LaneSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.GameType;

/** Six production controllers, natural world ticks. No grants, forced damage, clock skips or scripted win. */
public final class AiFullMatchChecks {
    private static final List<String> HEROES = List.of("chixiao", "hanze", "qingluo", "fenjue", "luoxia", "tianxing");

    private static final int PLAY_LIMIT = 90 * 60 * 20;
    // Six regular 30-second picks plus preparation fit in four minutes. Leave time for ENDED -> WAITING.
    // The test instance allows 114,000 ticks, so a stuck phase can still fail through the XML reporter.
    private static final int DRAFT_LIMIT = 4 * 60 * 20;
    private static final int WATCHDOG = DRAFT_LIMIT + PLAY_LIMIT + 200;

    private AiFullMatchChecks() {}

    private static int playLimitTicks() {
        String override = System.getProperty("myriad.aiTestPlayLimitTicks");
        if (override == null) return PLAY_LIMIT;
        int limit = Integer.parseInt(override);
        if (!Boolean.getBoolean("myriad.combatTests") || !Boolean.getBoolean("fabric-api.gametest")
                || !"myriad:ai_full_match".equals(System.getProperty("fabric-api.gametest.filter"))
                || limit <= 0 || limit >= PLAY_LIMIT) {
            throw new IllegalArgumentException("Only the isolated ai_full_match GameTest may shorten its observation window");
        }
        return limit;
    }

    private static String forcedBuilds() {
        String builds = System.getProperty("myriad.aiBuilds");
        if (builds != null && (!"myriad:ai_full_match".equals(System.getProperty("fabric-api.gametest.filter"))
                || !builds.matches("[AB]{6}"))) {
            throw new IllegalArgumentException("aiBuilds requires ai_full_match and six A/B letters in hero order 012345");
        }
        return builds;
    }

    /** Keep the seed and optional build tied to the hero across seat and side permutations. */
    private static AiSeatController controller(MatchSeat seat, long seed, String builds) {
        int hero = HEROES.indexOf(seat.lockedCharacterId());
        var paired = new MatchSeat(new UUID(0, seed), hero, seat.type(), seat.playerId(), seat.profileName(),
                seat.displayName(), seat.faction(), seat.lockedCharacterId(), seat.difficulty(), seat.statAssist());
        return builds == null ? AiBrainFactory.create(paired)
                : AiBrainFactory.createWithBuild(paired, builds.charAt(hero) == 'B');
    }

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        int playLimit = playLimitTicks();
        long seed = Long.getLong("myriad.aiSeed", 371L);
        boolean swap = Boolean.getBoolean("myriad.aiSwap");
        String builds = forcedBuilds();
        String lineup = System.getProperty("myriad.aiLineup", "012345");
        if (lineup.length() != 6 || !lineup.matches("[0-5]+") || lineup.chars().distinct().count() != 6) {
            throw new IllegalArgumentException("aiLineup must be a permutation of 012345");
        }
        String scenario = System.getProperty("myriad.aiScenario", "mirrored-mid-v1");
        String mapRun = System.getProperty("myriad.aiMapRun");
        try {
            if (mapRun == null) suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            MatchTempo tempo;
            if (mapRun != null) {
                tempo = AiMapFixture.verify(suite, mapRun, scenario);
            } else {
                configureArena(suite, scenario);
                tempo = MatchTempo.CHERRY_V4;
            }
            var observer = suite.player(1);
            observer.setGameMode(GameType.SPECTATOR);
            if (mapRun != null) {
                var route = LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.GUARDIAN);
                var center = route.get(route.size() / 2);
                observer.setPos(center.getX() + .5, center.getY() + 14, center.getZ() + .5);
            } else observer.setPos(336.5, 78, 64.5);

            List<MatchSeat.Spec> specs = new ArrayList<>();
            for (int i = 0; i < HEROES.size(); i++) {
                boolean blue = i < 3;
                var side = blue ? Faction.GUARDIAN : Faction.DESTRUCTION;
                var difficulty = AiDifficulty.byId(System.getProperty(blue ? "myriad.aiBlue" : "myriad.aiRed", "normal"));
                suite.check(difficulty != null, "valid difficulty");
                int hero = lineup.charAt(swap ? (i + 3) % 6 : i) - '0';
                specs.add(new MatchSeat.Spec(ParticipantType.AI, new UUID(seed, hero + 1), "", side,
                        difficulty, AiStatAssist.NONE, HEROES.get(hero)));
            }
            // The real round ID and world RNG remain independent.
            AiMatchRuntime.setDefaultControllerFactory(s -> controller(s, seed, builds));
            if (builds != null) Myriad.LOGGER.info("[ai-full-builds] builds={}", builds);
            AiSchedulerBudget.resetTelemetry();
            AiMatchTelemetry.setFileExportEnabled(true);
            var gm = GameManager.get();
            suite.check(gm.startSeatedMatch(server, List.of(), specs), "six-seat match starts");
            AiMatchTelemetry.labelExperiment(scenario, seed, System.getProperty("myriad.aiSourceId"));
            Myriad.LOGGER.info("[ai-full] seed={} swap={} lineup={} blue={} red={}", seed, swap, lineup, specs.getFirst().difficulty(),
                    specs.getLast().difficulty());
            // Run the terminal action exactly once. A test with a pending failure can still receive
            // another tick after cleanup has reset the match to WAITING.
            helper.startSequence().thenWaitUntil(() -> {
                long tick = helper.getTick();
                long now = server.overworld().getGameTime();
                long elapsed = gm.getMatchElapsedTicks(now);
                var phase = gm.getPhase();
                if (phase == GameManager.Phase.PLAYING && elapsed > 0 && elapsed % 1200 == 0) {
                    Myriad.LOGGER.info("[ai-full] tick={} elapsedTicks={} firstTower={} crab={} report={}", tick,
                            elapsed, gm.firstTowerTick(), gm.crabKillCount(), AiMatchTelemetry.activeSummaryPath());
                }
                helper.assertTrue(tick >= WATCHDOG || switch (phase) {
                    case PICKING -> tick >= DRAFT_LIMIT;
                    case PLAYING -> elapsed >= playLimit || GameManager.combatTempo() != tempo;
                    case ENDED -> false;
                    case WAITING -> true;
                }, "waiting for crystal or observation limit");
            }).thenExecute(() -> {
                try {
                    long now = server.overworld().getGameTime();
                    long elapsed = gm.getMatchElapsedTicks(now);
                    var phase = gm.getPhase();
                    if (phase == GameManager.Phase.PLAYING) {
                        suite.check(GameManager.combatTempo() == tempo, "active arena tempo " + tempo);
                        String reason = elapsed >= playLimit ? "play_time_limit" : "test_watchdog";
                        throw new AssertionError(unfinished(suite, gm, now, elapsed, playLimit, reason));
                    }
                    suite.check(phase == GameManager.Phase.WAITING,
                            "GameTest phase timeout " + phase + " tick=" + helper.getTick());
                    suite.check(!AiMatchRuntime.hasSeats() && AiMatchRuntime.aiPlayers().isEmpty(), "natural teardown");
                    var file = AiMatchTelemetry.activeSummaryPath();
                    var report = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                    suite.check(report.get("final").getAsBoolean() && report.get("endReason").getAsString().equals("crystal")
                            && report.get("seed").getAsLong() == seed
                            && report.get("scenarioId").getAsString().equals(scenario)
                            && report.get("arenaId").getAsString().equals("3v3")
                            && report.get("firstTowerTick").getAsLong() > 0
                            && report.get("crystalTick").getAsLong() > report.get("firstTowerTick").getAsLong()
                            && !report.get("winner").getAsString().isEmpty()
                            && report.get("tempo").getAsString().equals(tempo.name()), "natural crystal win");
                    var seats = report.getAsJsonArray("seats");
                    suite.check(seats.size() == 6, "six participants");
                    for (var elem : seats) {
                        var seat = elem.getAsJsonObject();
                        int index = seat.get("seatIndex").getAsInt();
                        if (builds != null) {
                            String hero = specs.get(index).pinnedCharacterId();
                            boolean alternate = builds.charAt(HEROES.indexOf(hero)) == 'B';
                            var expected = AiProgressionManager.buildFor(CharacterType.byId(hero), alternate);
                            suite.check(expected.buildName().equals(seat.get("buildName").getAsString()),
                                    "controlled build for " + hero);
                        }
                        suite.check(seat.get("lowMotionAliveTicks").getAsInt()
                                == seat.get("lowMotionCombatTicks").getAsInt()
                                + seat.get("lowMotionReturnTicks").getAsInt()
                                + seat.get("stationaryNoCombatTicks").getAsInt(), "movement windows " + index);
                        suite.check(specs.get(index).pinnedCharacterId().equals(seat.get("hero").getAsString())
                                && seat.get("level").getAsInt() > 1 && seat.get("distanceTraveled").getAsDouble() > 40
                                && seat.get("basicAccepted").getAsInt() > 0, "participation of seat " + index);
                    }
                    Myriad.LOGGER.info("[ai-full] winner={} crystal={} report={}", report.get("winner"),
                            report.get("crystalTick"), file);
                    helper.succeed();
                } catch (Exception | AssertionError ex) {
                    // GameTestSequence records GameTest assertions in XML. Escaping arbitrary exceptions
                    // here can terminate the server before the test reporter runs.
                    helper.fail(ex.toString());
                } finally {
                    cleanup(suite);
                }
            });
        } catch (Exception | AssertionError ex) {
            cleanup(suite);
            helper.fail(ex.toString());
        }
    }

    /** Snapshot the live objectives and all seats before reset. A capped run has no result or winner. */
    private static String unfinished(ArenaFixtureChecks.Suite suite, GameManager gm, long now, long elapsed,
            int playLimit, String reason) throws IOException {
        var file = AiMatchTelemetry.writeLiveReport(suite.server, gm, now);
        suite.check(file != null, reason + " elapsedTicks=" + elapsed + " missing live telemetry");
        var report = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        suite.check(!report.get("final").getAsBoolean() && report.get("winner").getAsString().isEmpty()
                && "live_snapshot".equals(report.get("endReason").getAsString())
                && report.get("elapsedTicks").getAsLong() == elapsed, reason + " stale live telemetry " + file);
        report.addProperty("phase", gm.getPhase().name());
        report.addProperty("endReason", "unfinished");
        report.addProperty("testStopReason", reason);
        report.addProperty("playLimitTicks", playLimit);
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(report);
        Files.writeString(file, json);
        Files.writeString(file.resolveSibling("latest-summary.json"), json);
        String message = "unfinished reason=" + reason + " elapsedTicks=" + elapsed
                + " firstTower=" + gm.firstTowerTick() + " crab=" + gm.crabKillCount()
                + " structures=" + report.get("structures") + " report=" + file;
        Myriad.LOGGER.warn("[ai-full] {}", message);
        return message;
    }

    private static void configureArena(ArenaFixtureChecks.Suite suite, String scenario) {
        if (scenario.equals("fixture-v1")) return;
        if (!scenario.equals("mirrored-mid-v1") && !scenario.equals("close-mid-v1")) {
            throw new IllegalArgumentException("Unknown AI match scenario " + scenario);
        }
        for (Faction side : List.of(Faction.GUARDIAN, Faction.DESTRUCTION)) {
            int sign = side == Faction.GUARDIAN ? -1 : 1;
            if (scenario.equals("mirrored-mid-v1")) {
                suite.check(LaneSystem.setTowerPoint(side, LaneSystem.Lane.MID, 1,
                        new BlockPos(336 + sign * 28, 64, 64)), "move outer towers");
                suite.check(LaneSystem.setTowerPoint(side, LaneSystem.Lane.MID, 2,
                        new BlockPos(336 + sign * 49, 64, 64)), "move inner towers");
            }
            suite.check(MonsterManager.setSpawnPoint("wing_" + side.getName(),
                    new BlockPos(336 + sign * 32, 64, 38), MonsterType.CHERRY_DUSK_FOX, false), "wing camp");
            suite.check(MonsterManager.setSpawnPoint("wing2_" + side.getName(),
                    new BlockPos(336 + sign * 40, 64, 90), MonsterType.CHERRY_JADE_BEAST, false), "medium camp");
        }
        suite.check(MonsterManager.setSpawnPoint("3_boss", new BlockPos(336, 64, 112),
                MonsterType.CHERRY_RIFT_CRAB, false), "crab");
    }

    private static void cleanup(ArenaFixtureChecks.Suite suite) {
        AiMatchRuntime.setDefaultControllerFactory(null);
        AiMatchTelemetry.setFileExportEnabled(false);
        if (GameManager.get() != null) GameManager.get().resetToLobby(suite.server, false);
        suite.removePlayers();
    }
}
