package com.myriad.game.match;

import com.google.gson.Gson;
import com.myriad.Myriad;
import com.myriad.character.CharacterType;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.engine.AiTacticalBrain;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;

/** Paired five-seat fixture. Inject only completed server work, never a sleep or a change to simulation speed. */
public final class AiLoadPressureChecks {
    private static final long TARGET = 50_000_000L;
    private static final long LOW = 15_000_000L;
    private static final long HIGH = 75_000_000L;
    private static final int SETTLE = 32;
    private static final int TRAVEL = 80;
    private static final int PLAY = 360;

    private AiLoadPressureChecks() {}

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        long originalBudget = AiSchedulerBudget.tickBudgetNanos();
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            checkBudget(suite);
            var human = suite.player(1);
            // Reverse order for the second pair. Keep Luoxia hard, add an easy last seat to pair two.
            var firstControl = play(suite, human, 1200, 392, false, LOW);
            var firstHot = play(suite, human, 2400, 392, false, HIGH);
            var secondHot = play(suite, human, 3600, 393, true, HIGH);
            var secondControl = play(suite, human, 4800, 393, true, LOW);
            suite.check(firstControl.builds().equals(firstHot.builds())
                            && secondControl.builds().equals(secondHot.builds()),
                    "paired controller seeds produce the same five builds");
            long control = firstControl.travelMicros() + secondControl.travelMicros();
            long loaded = firstHot.travelMicros() + secondHot.travelMicros();
            Myriad.LOGGER.info("[ai-load] travelTicks={} controlMicro={} pressureMicro={}", TRAVEL, control, loaded);
            helper.succeed();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        } finally {
            AiMatchRuntime.setDefaultControllerFactory(null);
            if (GameManager.get() != null) GameManager.get().resetToLobby(server, false);
            AiSchedulerBudget.setTickBudgetNanos(originalBudget);
            AiSchedulerBudget.resetTelemetry();
            QueueLobby.reset(server);
            suite.removePlayers();
        }
    }

    /** No wall-clock measurements in this drill. Simulate even the case where the first seat consumes all headroom. */
    private static void checkBudget(ArenaFixtureChecks.Suite suite) {
        long budget = AiSchedulerBudget.DEFAULT_TICK_BUDGET_NANOS;
        AiSchedulerBudget.setTickBudgetNanos(budget);
        AiSchedulerBudget.resetTelemetry();
        for (int i = 0; i < 16; i++) {
            AiSchedulerBudget.observeServerTick(1, TARGET * 5, TARGET);
        }
        for (int t = 2; t <= 32; t++) AiSchedulerBudget.observeServerTick(t, LOW, TARGET);
        var spike = AiSchedulerBudget.loadTelemetry();
        suite.check(spike.serverSamples() == 32 && spike.transitions() == 0 && spike.normalTicks() == 32,
                "one long tick, even if observed repeatedly, cannot trigger pressure");

        for (int t = 33; t <= 64; t++) AiSchedulerBudget.observeServerTick(t, HIGH, TARGET);
        var hot = AiSchedulerBudget.loadTelemetry();
        suite.check(hot.busyTicks() > 0 && hot.criticalTicks() > 0 && hot.pressureLevel() == 2
                        && hot.effectiveTickBudgetNanos() < budget && AiSchedulerBudget.tickBudgetNanos() == budget,
                "sustained pressure narrows the soft budget in stages");
        int[] allowed = new int[5];
        for (int t = 65; t <= 80; t++) {
            AiSchedulerBudget.observeServerTick(t, HIGH, TARGET);
            AiSchedulerBudget.recordSpend(t, budget);
            int grants = 0;
            for (int seat = 1; seat <= 5; seat++) {
                if (AiSchedulerBudget.tryConsumePlanningBudget(seat, t)) {
                    suite.check(!AiSchedulerBudget.isOverBudget(seat, t), "planner can use its granted turn");
                    allowed[seat - 1]++;
                    grants++;
                }
            }
            suite.check(grants <= 1 && AiSchedulerBudget.isOverBudget(t),
                    "reserved turn stays seat-local and leaves the shared budget exhausted");
        }
        for (int count : allowed) {
            suite.check(count == 2, "every seat including the last gets one turn per eight ticks");
        }
        var fair = AiSchedulerBudget.loadTelemetry();
        suite.check(fair.fairGrants() == 10 && fair.planningDeferrals() == 70, "account for all 80 planning attempts");
        AiSchedulerBudget.observeServerTick(81, LOW, TARGET);
        suite.check(AiSchedulerBudget.pressureLevel() == 2, "one fast tick does not clear pressure");
        for (int t = 82; t <= 144; t++) AiSchedulerBudget.observeServerTick(t, LOW, TARGET);
        suite.check(AiSchedulerBudget.pressureLevel() == 0 && AiSchedulerBudget.effectiveTickBudgetNanos() == budget
                        && AiSchedulerBudget.loadTelemetry().transitions() == 4,
                "sustained headroom restores both stages");
        for (int t = 145; t <= 176; t++) {
            AiSchedulerBudget.observeServerTick(t, LOW, TARGET);
            AiSchedulerBudget.recordSpend(t, 2 * budget);
        }
        suite.check(AiSchedulerBudget.pressureLevel() == 2, "repeated AI overruns alone can trigger pressure");
        for (long limit = 0; limit <= 1; limit++) {
            AiSchedulerBudget.setTickBudgetNanos(limit);
            AiSchedulerBudget.resetTelemetry();
            for (int t = 1; t <= 32; t++) {
                AiSchedulerBudget.observeServerTick(t, HIGH, TARGET);
                AiSchedulerBudget.recordSpend(t, limit);
                suite.check(!AiSchedulerBudget.tryConsumePlanningBudget(5, t),
                        "forced budget remains binding on seat 5");
            }
            suite.check(AiSchedulerBudget.loadTelemetry().fairGrants() == 0
                            && AiSchedulerBudget.loadTelemetry().planningDeferrals() == 32,
                    "explicit overrun drill is preserved");
        }
        AiSchedulerBudget.setTickBudgetNanos(budget);
    }

    private record Trial(long seed, long injectedNanos, int rampTicks, int measuredTicks, long travelMicros,
            List<SeatResult> seats, AiSchedulerBudget.LoadTelemetry load, AiSchedulerBudget.Telemetry scheduler) {
        List<String> builds() {
            return seats.stream().map(SeatResult::build).toList();
        }
    }

    private static Trial play(ArenaFixtureChecks.Suite suite, ServerPlayer human, long start, long seed,
            boolean easyTail, long work) {
        boolean pressure = work == HIGH;
        var server = suite.server;
        var gm = GameManager.get();
        suite.clock(start);
        var specs = new ArrayList<MatchSeat.Spec>();
        specs.add(MatchSeat.Spec.human(human.getUUID(), human.getName().getString(), Faction.GUARDIAN));
        for (var hero : AiIntegrationAndPerfChecks.BENCHMARK_AI) {
            int i = specs.size();
            var tier = i == 3 ? AiDifficulty.HARD : easyTail && i == 5 ? AiDifficulty.EASY : AiDifficulty.NORMAL;
            specs.add(new MatchSeat.Spec(ParticipantType.AI, new UUID(seed, i), "",
                    i < 3 ? Faction.GUARDIAN : Faction.DESTRUCTION, tier, AiStatAssist.NONE, hero));
        }
        suite.check(gm.startSeatedMatch(server, List.of(human), specs), "admit the same solo roster");
        suite.check(AiSchedulerBudget.pressureLevel() == 0 && AiSchedulerBudget.loadTelemetry().serverSamples() == 0,
                "new match starts with no carried pressure");
        // Only seed the factory. Real seat IDs, admission, locking, controllers and action validation stay intact.
        AiMatchRuntime.setDefaultControllerFactory(s -> AiBrainFactory.create(new MatchSeat(
                new UUID(0, seed), s.seatIndex(), s.type(), s.playerId(), s.profileName(), s.displayName(),
                s.faction(), s.lockedCharacterId(), s.difficulty(), s.statAssist(), s.pinnedCharacterId())));
        for (UUID picker : gm.queuePickOrder()) {
            var seat = AiMatchRuntime.seat(picker);
            boolean locked = seat.isHuman() ? gm.queueLock(human, "yike")
                    : gm.lockAiPick(picker, CharacterType.byId(seat.pinnedCharacterId()));
            suite.check(locked, "pinned pick accepted at the seat's turn");
        }
        AiMatchRuntime.setDefaultControllerFactory(null);
        long opening = gm.queuePreparationDeadline();
        suite.check(opening > start && opening - start <= 750, "bounded preparation");
        for (long t = start + 1; t < opening; t++) {
            suite.clock(t);
            gm.tick(server, t);
            AiMatchRuntime.tickServer(server, t);
        }
        var probes = AiMatchRuntime.aiPlayers().stream().map(Probe::new).toList();
        suite.check(probes.size() == 5, "spawned five real AI controllers");
        // On a slow host even LOW may trigger the independent AI budget signal. Verify actual work
        // against every original slot, so a contaminated control cannot hide skipped work or fail on timing.
        int travelSlots = probes.stream().mapToInt(probe -> TRAVEL / probe.period).sum();
        long travelMicros = 0;
        for (int i = 0; i < SETTLE + PLAY; i++) {
            long t = opening + i;
            suite.clock(t);
            gm.tick(server, t);
            if (i == SETTLE) {
                suite.check(!pressure || AiSchedulerBudget.pressureLevel() == 2,
                        "workload starts after the pressure ramp");
                probes.forEach(Probe::start);
            }
            AiSchedulerBudget.observeServerTick(t, work, TARGET);
            AiMatchRuntime.tickServer(server, t);
            if (i < SETTLE) continue;
            for (var probe : probes) probe.sample(t);
            if (i + 1 == SETTLE + TRAVEL) {
                travelMicros = probes.stream().mapToLong(Probe::micros).sum();
                long deferred = probes.stream().mapToLong(Probe::deferredMicros).sum();
                suite.check(travelMicros + deferred == travelSlots, "account for every scheduled travel evaluation");
                if (pressure) suite.check(travelMicros < travelSlots, "pressure saves actual travel decisions");
                if (AiSchedulerBudget.loadTelemetry().transitions() == 0) {
                    suite.check(travelMicros == travelSlots, "normal pressure retains the original travel cadence");
                }
            }
        }
        var seats = probes.stream().map(Probe::finish).toList();
        var trial = new Trial(seed, work, SETTLE, PLAY, travelMicros, seats,
                AiSchedulerBudget.loadTelemetry(), AiSchedulerBudget.matchTelemetry());
        Myriad.LOGGER.info("[ai-load] {}", new Gson().toJson(trial));
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING && trial.load.serverSamples() == SETTLE + PLAY,
                "single pressure sample per fixture tick with all five controllers");
        if (pressure) {
            suite.check(trial.load.criticalTicks() >= PLAY && seats.stream().anyMatch(s -> s.deferredMacros > 0),
                    "under sustained load controllers defer non-urgent macro updates");
        }
        for (var s : seats) {
            suite.check(s.learned > 0 && s.bought > 0 && s.macros > 0 && s.micros > 0,
                    "continued planning, skill learning and attribute purchases for " + s.hero);
            suite.check(!pressure || s.longestMacroWait < 16, "no starvation under pressure for " + s.hero);
        }
        suite.check(seats.stream().mapToInt(SeatResult::basics).sum() > 0
                        && seats.stream().mapToInt(SeatResult::skills).sum() > 0
                        && seats.stream().mapToInt(SeatResult::damage).sum() > 0,
                "real basic and skill accepts plus damage against heroes");
        for (var tier : AiDifficulty.values()) {
            if (tier != AiDifficulty.EASY || easyTail) {
                suite.check(seats.stream().anyMatch(s -> s.tier == tier && s.contactChecks > 0),
                        "observed combat decisions on the original cadence for " + tier);
            }
        }
        gm.resetToLobby(server, false);
        suite.check(!AiMatchRuntime.hasSeats() && AiSchedulerBudget.pressureLevel() == 0,
                "cleanup releases pressure before the next arena");
        suite.check(MatchArena.select(server, "5v5") && MatchArena.select(server, "3v3"),
                "can switch arenas after every trial");
        return trial;
    }

    private record SeatResult(String hero, AiDifficulty tier, String build, long macros, long micros,
            long deferredMacros, long deferredMicros, int longestMacroWait, int contactChecks,
            int minDelay, int maxDelay, int learned, int bought, int basics, int skills, int damage) {}

    private static final class Probe {
        final AiHeroPlayer player;
        final MatchSeat seat;
        final AiTacticalBrain brain;
        final AiReactionBuffer.DifficultyProfile profile;
        final int period;
        long macros, micros, deferredMacros, deferredMicros, lastMacro, lastMicro;
        int macroWait, longestMacroWait, contactChecks, initialDamage;
        int minDelay = Integer.MAX_VALUE, maxDelay;
        boolean hadFrame;
        AiMatchTelemetry.Actions before;

        Probe(AiHeroPlayer player) {
            this.player = player;
            seat = AiMatchRuntime.seat(player.getUUID());
            brain = (AiTacticalBrain) AiMatchRuntime.controller(player.getUUID());
            profile = AiReactionBuffer.DifficultyProfile.of(seat.difficulty());
            period = switch (seat.difficulty()) { case HARD -> 1; case NORMAL -> 2; case EASY -> 4; };
        }

        void start() {
            macros = lastMacro = brain.macroEvaluations();
            micros = lastMicro = brain.microEvaluations();
            deferredMacros = brain.deferredMacros();
            deferredMicros = brain.deferredMicros();
            before = AiMatchTelemetry.actions(player.getUUID());
            initialDamage = GameManager.get().heroDamageOf(player.getUUID());
            hadFrame = brain.reactionBuffer().latestAvailable() != null;
            // Same mid-game grant as the original benchmark, after the load ramp in both arms.
            var data = PlayerDataProvider.get(player);
            LevelSystem.addXp(player, data, 2200);
            PlayerDataProvider.grantMatchGold(player, data, 1800);
        }

        void sample(long now) {
            var obs = brain.reactionBuffer().latestAvailable();
            boolean refreshed = brain.microEvaluations() > lastMicro;
            macroWait = obs == null || brain.macroEvaluations() > lastMacro ? 0 : macroWait + 1;
            longestMacroWait = Math.max(macroWait, longestMacroWait);
            lastMacro = brain.macroEvaluations();
            lastMicro = brain.microEvaluations();
            boolean firstFrame = !hadFrame;
            hadFrame = obs != null;
            if (obs == null) return;
            int age = Math.toIntExact(now - obs.tick());
            minDelay = Math.min(minDelay, age);
            maxDelay = Math.max(maxDelay, age);
            if (age < profile.minDelayTicks() || age > profile.maxDelayTicks()) {
                throw new AssertionError(seat.lockedCharacterId() + " delayed frame outside tier: " + age);
            }
            // The first released frame after a respawn initializes the decision even between regular slots.
            boolean due = firstFrame || Math.floorMod(now + seat.seatIndex(), period) == 0;
            for (var enemy : obs.visibleEnemies()) {
                // Include ranged exchanges outside melee approach distance.
                if (!enemy.lineOfSight() || enemy.pos().distanceToSqr(player.position()) > 20 * 20) continue;
                if (due) contactChecks++;
                if (refreshed != due) {
                    throw new AssertionError("combat cadence changed " + seat.lockedCharacterId() + " at " + now);
                }
                break;
            }
        }

        long micros() { return brain.microEvaluations() - micros; }
        long deferredMicros() { return brain.deferredMicros() - deferredMicros; }

        SeatResult finish() {
            var after = AiMatchTelemetry.actions(player.getUUID());
            return new SeatResult(seat.lockedCharacterId(), seat.difficulty(),
                    ((AiHeroCombatRouter) brain.heroPlugin()).buildName(), brain.macroEvaluations() - macros, micros(),
                    brain.deferredMacros() - deferredMacros, deferredMicros(),
                    longestMacroWait, contactChecks, minDelay, maxDelay, after.skillsLearned() - before.skillsLearned(),
                    after.attributesBought() - before.attributesBought(), after.basics() - before.basics(),
                    after.skills() - before.skills(), GameManager.get().heroDamageOf(player.getUUID()) - initialDamage);
        }
    }
}
