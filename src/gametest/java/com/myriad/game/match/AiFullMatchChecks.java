package com.myriad.game.match;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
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

/** Natural world ticks. Fixed-level experiments report a separate checkpoint, never a win. */
public final class AiFullMatchChecks {
    private static final List<String> HEROES = List.of("chixiao", "hanze", "qingluo", "fenjue", "luoxia", "tianxing");

    private static final int PLAY_LIMIT = 90 * 60 * 20;
    // Six regular 30-second picks plus preparation fit in four minutes. Leave time for ENDED -> WAITING.
    // The test instance allows 114,000 ticks, so a stuck phase can still fail through the XML reporter.
    private static final int DRAFT_LIMIT = 4 * 60 * 20;
    private static final int WATCHDOG = DRAFT_LIMIT + PLAY_LIMIT + 200;

    private AiFullMatchChecks() {}

    /** Replaces only the previous server-work sample. AI work is still measured on the real clock. */
    private static final class BudgetExperiment {
        private final String profile = System.getProperty("myriad.aiBudgetProfile");
        private int samples;
        private int heavySamples;

        void label() {
            if (profile == null) return;
            if (!Boolean.getBoolean("myriad.combatTests") || !Boolean.getBoolean("fabric-api.gametest")
                    || !"myriad:ai_full_match".equals(System.getProperty("fabric-api.gametest.filter"))
                    || !List.of("control", "sustained", "recovery").contains(profile)) {
                throw new IllegalArgumentException("Invalid budget experiment or GameTest filter");
            }
            AiMatchTelemetry.labelBudgetExperiment(profile);
        }

        void observe(GameManager gm, long now) {
            if (profile == null) return;
            // GameTest runs before END_SERVER_TICK, which also starts PLAYING on the preparation deadline.
            if (gm.getPhase() != GameManager.Phase.PLAYING
                    && !(gm.getPhase() == GameManager.Phase.PICKING && gm.queuePreparationDeadline() == now)) return;
            boolean heavy = profile.equals("sustained") || profile.equals("recovery") && samples < 2400;
            AiSchedulerBudget.observeServerTick(now, heavy ? 60_000_000L : 20_000_000L, 50_000_000L);
            samples++;
            if (heavy) heavySamples++;
        }

        void verify(ArenaFixtureChecks.Suite suite, JsonObject report) {
            if (profile == null) return;
            var budget = report.getAsJsonObject("aiBudget");
            suite.check(profile.equals(report.get("budgetProfile").getAsString())
                    && samples == budget.get("serverSamples").getAsLong()
                    && Math.abs(report.get("elapsedTicks").getAsLong() - samples) <= 1,
                    "budget sample coverage " + profile + " injected=" + samples + " budget=" + budget);
            Myriad.LOGGER.info("[ai-full-budget] profile={} samples={} heavySamples={} workMs=20/60 targetMs=50",
                    profile, samples, heavySamples);
        }
    }

    // GameTest runs before the next END_SERVER_TICK. Read the runtime's
    // previous completed sample once, never substitute fixture or idle time.
    private static final class ServerWindows {
        private final long[] work = new long[PLAY_LIMIT + 1];
        private long previous;
        private long target;
        private int count;
        private int skipped;

        void collect() {
            var load = AiSchedulerBudget.loadTelemetry();
            if (load.serverSamples() == previous) return;
            skipped += (int) Math.max(0, load.serverSamples() - previous - 1);
            previous = load.serverSamples();
            if (load.lastWorkNanos() <= 0 || load.targetNanos() <= 0 || count == work.length
                    || (target != 0 && target != load.targetNanos())) {
                skipped++;
                return;
            }
            target = load.targetNanos();
            work[count++] = load.lastWorkNanos();
        }

        void publish() {
            int split = Math.min(270, count);
            log("opening", 0, split);
            log("sustained", split, count);
        }

        private void log(String phase, int start, int end) {
            if (start == end) return;
            var values = java.util.Arrays.copyOfRange(work, start, end);
            int over = 0, streak = 0, longest = 0, peak = 0;
            for (int i = 0; i < values.length; ++i) {
                if (values[i] > values[peak]) peak = i;
                if (values[i] > target) {
                    ++over;
                    longest = Math.max(longest, ++streak);
                } else streak = 0;
            }
            java.util.Arrays.sort(values);
            int n = values.length;
            var stats = new JsonObject();
            stats.addProperty("phase", phase);
            stats.addProperty("samples", n);
            stats.addProperty("skippedInMatch", skipped);
            stats.addProperty("targetNs", target);
            stats.addProperty("p50Ns", values[(n - 1) / 2]);
            stats.addProperty("p95Ns", values[(int) Math.ceil(n * .95) - 1]);
            stats.addProperty("p99Ns", values[(int) Math.ceil(n * .99) - 1]);
            stats.addProperty("peakNs", values[n - 1]);
            stats.addProperty("peakSample", start + peak + 1);
            stats.addProperty("overTarget", over);
            stats.addProperty("longestOverTarget", longest);
            Myriad.LOGGER.info("[ai-server-work] {}", stats);
        }
    }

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
            throw new IllegalArgumentException("aiBuilds requires ai_full_match and six A/B letters");
        }
        return builds;
    }

    private static List<String> lineup(String raw) {
        if (raw.matches("[0-5]{6}") && raw.chars().distinct().count() == 6) {
            return raw.chars().mapToObj(digit -> HEROES.get(digit - '0')).toList();
        }
        var ids = List.of(raw.split(",", -1));
        if (ids.size() != 6 || ids.stream().distinct().count() != 6
                || !CharacterType.ids().containsAll(ids) || !ids.stream().allMatch(AiHeroPool::containsId)
                || ids.stream().mapToInt(AiFullMatchChecks::heroKey).distinct().count() != 6) {
            throw new IllegalArgumentException("aiLineup requires a permutation of 012345 or six unique AI hero IDs");
        }
        return ids;
    }

    /** Keep the original six seeds, and make the rest independent of draft order and future pool additions. */
    private static int heroKey(String id) {
        int legacy = HEROES.indexOf(id);
        return legacy >= 0 ? legacy : HEROES.size() + (id.hashCode() & 0x3fffffff);
    }

    private static boolean legalBuild(String id, String name) {
        for (boolean alternate : new boolean[]{false, true}) {
            for (int mask = 0; mask < 8; mask++) {
                var picks = com.myriad.game.ai.tactics.AiBranches.fromMask(mask);
                if (new AiProgressionManager(CharacterType.byId(id), alternate, picks).build().buildName().equals(name))
                    return true;
            }
        }
        return false;
    }

    private static List<String> buildOptions(String id) {
        var type = CharacterType.byId(id);
        return List.of(id, AiProgressionManager.buildFor(type, false).buildName(),
                AiProgressionManager.buildFor(type, true).buildName());
    }

    /** Only the constructor receives this seed surrogate. The running controller uses its real seat. */
    private static AiSeatController controller(MatchSeat seat, long seed, String builds, List<String> order) {
        int hero = heroKey(seat.lockedCharacterId());
        var paired = new MatchSeat(new UUID(0, seed), hero, seat.type(), seat.playerId(), seat.profileName(),
                seat.displayName(), seat.faction(), seat.lockedCharacterId(), seat.difficulty(), seat.statAssist());
        if (AiMirrorFixture.active()) return AiMirrorFixture.raids(seat.seatIndex())
                ? com.myriad.game.ai.tactics.RaidOpponent.create(paired, seed, false)
                : AiBrainFactory.createWithBuild(paired, false);
        if (seat.lockedCharacterId().equals(System.getProperty("myriad.aiRaider"))) {
            return com.myriad.game.ai.tactics.RaidOpponent.create(paired, seed,
                    builds != null && builds.charAt(order.indexOf(seat.lockedCharacterId())) == 'B');
        }
        if (TeamExperiment.active()) return TeamExperiment.create(paired);
        return builds == null ? AiBrainFactory.create(paired)
                : AiBrainFactory.createWithBuild(paired, builds.charAt(order.indexOf(seat.lockedCharacterId())) == 'B');
    }

    /** Observe the unique twin seat after its commands. No observations feed back into the policy. */
    private static final class TwinTravel {
        private UUID owner;
        private int paired, near, assigned, arrived, swaps;
        private boolean tracking, wei, moving;
        private final java.util.Map<Object,Long> sampled = new java.util.IdentityHashMap<>();
        private int relays, visible, marked, ready, inReach;

        void sample(com.myriad.game.ai.AiHeroPlayer ai) {
            if (owner != null && !owner.equals(ai.getUUID())) return;
            var t = TwinControls.read(ai);
            if (t != null) {
                relays += com.myriad.character.skills.huzuo.TwinChecks.newRelays(ai, sampled);
            }
            if (t == null || t.solo() || t.partner() == null || !ai.isAlive()) {
                tracking = moving = false;
                return;
            }
            owner = ai.getUUID();
            ++paired;
            if (AiMatchRuntime.controller(owner) instanceof com.myriad.game.ai.engine.AiTacticalBrain brain) {
                var intent = brain.lastMicroDecision();
                var enemy = intent == null || intent.focusEnemyId() == null ? null
                        : brain.reactionBuffer().trackedEnemy(intent.focusEnemyId());
                if (enemy != null && enemy.isCurrentlyVisible() && enemy.hasLineOfSight) {
                    ++visible;
                    if (t.prompts().markTicks() > 0) {
                        ++marked;
                        if (t.canSwap() && ai.onGround()) {
                            ++ready;
                            if (t.partner().distanceTo(enemy.lastKnownPos) <= (t.wei() ? TwinRules.DART_RANGE : TwinRules.WEI_Q_DASH_RANGE)) ++inReach;
                        }
                    }
                }
            }
            if (ai.position().distanceToSqr(t.partner()) <= 100) ++near;
            if (tracking && wei != t.wei()) ++swaps;
            if (!moving && t.positioning()) ++assigned;
            if (moving && !t.positioning() && !t.blocked() && !t.following() && wei == t.wei()) ++arrived;
            tracking = true;
            wei = t.wei();
            moving = t.positioning();
        }

        void report() {
            if (paired > 0) Myriad.LOGGER.info("[twin-contact] relays={} focusTicks={} markTicks={} readyTicks={} inReachTicks={}",
                    relays, visible, marked, ready, inReach);
            if (paired > 0) Myriad.LOGGER.info("[twin-travel] pairedTicks={} nearTicks={} orders={} arrivals={} swaps={}",
                    paired, near, assigned, arrived, swaps);
        }
    }

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        var mixed = new AiMixedFixture(Integer.getInteger("myriad.aiMixedSeats", 0));
        int playLimit = System.getProperty("myriad.aiMirror") == null ? playLimitTicks() : AiMirrorFixture.LIMIT + 1;
        long seed = Long.getLong("myriad.aiSeed", 371L);
        boolean swap = Boolean.getBoolean("myriad.aiSwap");
        String builds = forcedBuilds();
        String lineup = System.getProperty("myriad.aiLineup", "012345");
        List<String> draft = lineup(lineup);
        List<String> buildOrder = lineup.contains(",") ? draft : HEROES;
        String scenario = System.getProperty("myriad.aiScenario", "mirrored-mid-v1");
        String mapRun = System.getProperty("myriad.aiMapRun");
        try {
            TeamExperiment.begin(buildOrder,mapRun,builds,seed,swap);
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
            var realm = RealmMatchTrial.requested(suite, tempo, seed);
            var observer = suite.player(1);
            observer.setGameMode(GameType.SPECTATOR);
            if (mapRun != null) {
                var route = LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.GUARDIAN);
                var center = route.get(route.size() / 2);
                observer.setPos(center.getX() + .5, center.getY() + 14, center.getZ() + .5);
            } else observer.setPos(336.5, 78, 64.5);

            List<MatchSeat.Spec> specs = new ArrayList<>();
            for (int i = 0; i < draft.size(); i++) {
                boolean blue = i < 3;
                var side = blue ? Faction.GUARDIAN : Faction.DESTRUCTION;
                var difficulty = AiDifficulty.byId(System.getProperty(blue ? "myriad.aiBlue" : "myriad.aiRed", "normal"));
                suite.check(difficulty != null, "valid difficulty");
                String hero = draft.get(swap ? (i + 3) % 6 : i);
                specs.add(new MatchSeat.Spec(ParticipantType.AI, new UUID(seed, heroKey(hero) + 1L), "", side,
                        difficulty, AiStatAssist.NONE, hero));
            }
            // The real round ID and world RNG remain independent.
            AiMatchRuntime.setDefaultControllerFactory(s -> controller(s, seed, builds, buildOrder));
            if (lineup.contains(",")) {
                var options = buildOrder.stream().map(AiFullMatchChecks::buildOptions).toList();
                Myriad.LOGGER.info("[ai-full-roster] options={}", new GsonBuilder().create().toJson(options));
            }
            if (builds != null) Myriad.LOGGER.info("[ai-full-builds] builds={}", builds);
            AiSchedulerBudget.resetTelemetry();
            AiMatchTelemetry.setFileExportEnabled(true);
            var gm = GameManager.get();
            AiMirrorFixture.begin(mapRun, builds, specs);
            var callers = mixed.install(suite, specs);
            suite.check(gm.startSeatedMatch(server, callers, specs), "six-seat match starts");
            AiMatchTelemetry.labelExperiment(scenario, seed, System.getProperty("myriad.aiSourceId"));
            if (Boolean.getBoolean("myriad.aiEconomy")) {
                String raider = System.getProperty("myriad.aiRaider", "");
                suite.check(mapRun != null && mixed.aiCount() == 6 && (raider.isEmpty() || draft.contains(raider)),
                        "economic audit requires an imported six-seat match and a valid opponent");
                com.myriad.game.ai.JungleLedger.start(AiMirrorFixture.active() ? AiMirrorFixture.opponent() : raider);
            }
            var twins = draft.contains("huzuo") && !AiMirrorFixture.active() ? new TwinTravel() : null;
            var budget = new BudgetExperiment();
            var measured = budget.profile == null ? new ServerWindows() : null;
            budget.label();
            Myriad.LOGGER.info("[ai-full] seed={} swap={} lineup={} blue={} red={}", seed, swap, lineup, specs.getFirst().difficulty(),
                    specs.getLast().difficulty());
            // Run the terminal action exactly once. A test with a pending failure can still receive
            // another tick after cleanup has reset the match to WAITING.
            helper.startSequence().thenWaitUntil(() -> {
                long tick = helper.getTick();
                long now = server.overworld().getGameTime();
                long elapsed = gm.getMatchElapsedTicks(now);
                if (realm != null && !realm.observe(gm, elapsed)) return;
                AiMirrorFixture.tick(gm);
                mixed.tick(gm, draft, elapsed);
                var phase = gm.getPhase();
                if (phase == GameManager.Phase.PLAYING && elapsed > 0) {
                    var players = AiMatchRuntime.aiPlayers();
                    if (players.size() != mixed.aiCount()) throw new IllegalStateException("Lost active match seat at " + elapsed);
                    for (var ai : players) {
                        if (TeamExperiment.active()) TeamExperiment.sample(ai,elapsed);
                        if (twins != null) twins.sample(ai);
                        long deadline = com.myriad.game.HeroRespawnSystem.deadline(ai.getUUID());
                        if (!AiMatchRuntime.isAuthoritativeInstance(server, ai)
                                || (deadline < 0 ? !ai.isAlive() || ai.isSpectator() : now > deadline + 2)) {
                            throw new IllegalStateException("Unavailable match seat " + ai.getUUID()
                                    + " at " + now + " respawn=" + deadline + " removed=" + ai.isRemoved());
                        }
                    }
                }
                if (measured != null && phase == GameManager.Phase.PLAYING) measured.collect();
                budget.observe(gm, now);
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
                    if (twins != null) twins.report();
                    if (measured != null) measured.publish();
                    if (realm != null && phase == GameManager.Phase.WAITING) realm.verify();
                    if (phase == GameManager.Phase.PLAYING) {
                        suite.check(GameManager.combatTempo() == tempo, "active arena tempo " + tempo);
                        if (AiMirrorFixture.active() && elapsed == playLimit) {
                            AiMirrorFixture.verify();
                            AiMatchTelemetry.finishMatch(server, gm, null, "mirror_window", now);
                            helper.succeed();
                            return;
                        }
                        String reason = elapsed >= playLimit ? "play_time_limit" : "test_watchdog";
                        throw new AssertionError(unfinished(suite, gm, now, elapsed, playLimit, reason));
                    }
                    suite.check(!AiMirrorFixture.active(), "mirror ended before its observation window");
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
                    budget.verify(suite, report);
                    var seats = report.getAsJsonArray("seats");
                    suite.check(seats.size() == mixed.aiCount(), "all automated participants");
                    mixed.verify(suite);
                    for (var elem : seats) {
                        var seat = elem.getAsJsonObject();
                        int index = seat.get("seatIndex").getAsInt();
                        String hero = specs.get(index).pinnedCharacterId();
                        var options = buildOptions(hero);
                        String actual = seat.get("buildName").getAsString();
                        suite.check(!options.get(1).equals(options.get(2)) && (builds == null
                                ? legalBuild(hero, actual)
                                : options.get(builds.charAt(buildOrder.indexOf(hero)) == 'B' ? 2 : 1).equals(actual)),
                                "selected build for " + hero);
                        suite.check(seat.get("lowMotionAliveTicks").getAsInt()
                                == seat.get("lowMotionCombatTicks").getAsInt()
                                + seat.get("lowMotionReturnTicks").getAsInt()
                                + seat.get("stationaryNoCombatTicks").getAsInt(), "movement windows " + index);
                        suite.check(specs.get(index).pinnedCharacterId().equals(seat.get("hero").getAsString())
                                && seat.get("level").getAsInt() > 1 && seat.get("distanceTraveled").getAsDouble() > 40
                                && seat.get("basicAccepted").getAsInt() > 0, "participation of seat " + index);
                    }
                    TeamExperiment.finish(report);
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
        TeamExperiment.clear();
        AiMirrorFixture.clear();
        AiMatchRuntime.setDefaultControllerFactory(null);
        com.myriad.game.ai.JungleLedger.stop();
        AiMatchTelemetry.setFileExportEnabled(false);
        if (GameManager.get() != null) GameManager.get().resetToLobby(suite.server, false);
        suite.removePlayers();
    }
}
