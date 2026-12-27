package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiDifficulty;
import java.util.Arrays;

/**
 * Staggered AI scheduler, main-thread work budget monitor, and rolling per-tick latency telemetry.
 *
 * <p>Pressure can defer planning, route searches and low-risk tactical refreshes. Fair vision,
 * reaction delay, physics and authoritative action validation still run on every eligible tick.
 */
public final class AiSchedulerBudget {
    /** Soft per-tick budget across all AI seats (1.5 ms -> leaves headroom under 2ms P95 target). */
    public static final long DEFAULT_TICK_BUDGET_NANOS = 1_500_000L;
    public static final int DEFAULT_MAX_ASTAR_NODES = 48;
    public static final int DEFAULT_MAX_RAYCASTS = 6;

    private static final int SAMPLE_WINDOW = 512;
    // Entire-round histogram. 10 microsecond bins, capped at one 50 ms server tick;
    // keep the exact maximum separately. No per-tick allocation or sorting on the hot path.
    private static final int BIN_NS = 10_000;
    private static final int[] MATCH_BINS = new int[5001];
    private static int matchSamples;
    private static long matchMaxNs;

    private static final Load LOAD = new Load();
    private static long tickBudgetNanos = DEFAULT_TICK_BUDGET_NANOS;
    private static long currentTickId = Long.MIN_VALUE;
    private static long currentTickSpentNanos = 0L;
    private static int currentTickDegradations = 0;
    private static long lastAStarTickId = Long.MIN_VALUE;

    private static final long[] TICK_SAMPLES = new long[SAMPLE_WINDOW];
    private static int sampleCursor = 0;
    private static int sampleCount = 0;
    private static long totalDegradedCalls = 0L;

    private AiSchedulerBudget() {}

    public record Telemetry(int samples, double p50Ms, double p95Ms, double p99Ms, double maxMs, long degradedCalls) {}

    /** Per-tier ticks include gaps. Only valid work/target pairs advance serverSamples and the input readings. */
    public record LoadTelemetry(long normalTicks, long busyTicks, long criticalTicks, int pressureLevel,
            long effectiveTickBudgetNanos, long serverSamples, long transitions, long planningDeferrals,
            long fairGrants, long lastWorkNanos, long targetNanos) {}

    public static LoadTelemetry loadTelemetry() {
        return new LoadTelemetry(LOAD.ticks[0], LOAD.ticks[1], LOAD.ticks[2], pressureLevel(),
                effectiveTickBudgetNanos(), LOAD.samples, LOAD.transitions, totalDegradedCalls, LOAD.fairGrants,
                LOAD.lastWorkNanos, LOAD.targetNanos);
    }

    public static int pressureLevel() {
        return LOAD.level;
    }

    /** Busy and critical ticks retain two thirds and one third of the configured soft budget. */
    public static long effectiveTickBudgetNanos() {
        return tickBudgetNanos - (tickBudgetNanos / 3) * pressureLevel();
    }

    /** At most one completed work sample per game tick. A missing sample never indicates headroom. */
    public static void observeServerTick(long gameTime, long workNanos, long targetNanos) {
        if (gameTime == LOAD.lastTime) return;
        long spent = currentTickId == gameTime - 1 ? currentTickSpentNanos : 0L;
        beginTick(gameTime);
        LOAD.observe(gameTime, workNanos, targetNanos, spent);
    }

    public static void setTickBudgetNanos(long nanos) {
        tickBudgetNanos = Math.max(0L, nanos);
    }

    // A zero or one-nanosecond limit explicitly forces deferral. Keep it independent of
    // the adaptive AI signal and never bypass it for a seat's reserved refresh.
    private static boolean forcedDeferral() {
        return tickBudgetNanos <= 1;
    }

    public static long tickBudgetNanos() {
        return tickBudgetNanos;
    }

    /** Release match-local throttling without erasing the last round's timings. */
    public static void clearPressure() {
        LOAD.clearPressure();
    }

    public static void resetTelemetry() {
        LOAD.reset();
        currentTickId = Long.MIN_VALUE;
        currentTickSpentNanos = 0L;
        currentTickDegradations = 0;
        lastAStarTickId = Long.MIN_VALUE;
        sampleCursor = 0;
        sampleCount = 0;
        totalDegradedCalls = 0L;
        Arrays.fill(TICK_SAMPLES, 0L);
        Arrays.fill(MATCH_BINS, 0);
        matchSamples = 0;
        matchMaxNs = 0;
    }

    public static void beginTick(long gameTime) {
        if (currentTickId != gameTime) {
            if (currentTickId != Long.MIN_VALUE) {
                recordSample(currentTickSpentNanos);
            }
            currentTickId = gameTime;
            currentTickSpentNanos = 0L;
            currentTickDegradations = 0;
        }
    }

    public static void recordSpend(long gameTime, long elapsedNanos) {
        beginTick(gameTime);
        currentTickSpentNanos += Math.max(0L, elapsedNanos);
    }

    public static boolean isOverBudget(long gameTime) {
        beginTick(gameTime);
        return currentTickSpentNanos >= effectiveTickBudgetNanos();
    }

    /** The existing 8-tick macro phases give each seat one turn, including the last seat in a full 3v3. */
    public static boolean isOverBudget(int seatIndex, long gameTime) {
        if (!isOverBudget(gameTime)) return false;
        return pressureLevel() == 0 || forcedDeferral() || seatIndex < 0 || !shouldRunMacro(seatIndex, gameTime);
    }

    public static boolean tryConsumePlanningBudget(long gameTime) {
        return tryConsumePlanningBudget(-1, gameTime);
    }

    public static boolean tryConsumePlanningBudget(int seatIndex, long gameTime) {
        if (isOverBudget(seatIndex, gameTime)) {
            currentTickDegradations++;
            totalDegradedCalls++;
            return false;
        }
        if (currentTickSpentNanos >= effectiveTickBudgetNanos()) LOAD.fairGrants++;
        return true;
    }

    /** Limits expensive local A* terrain searches to at most one AI seat per server tick to eliminate P99 spikes. */
    public static boolean tryConsumeAStarSlot(long gameTime) {
        beginTick(gameTime);
        if (lastAStarTickId == gameTime || isOverBudget(gameTime)) {
            return false;
        }
        lastAStarTickId = gameTime;
        return true;
    }

    /** Staggered tactical refresh: every 3 ticks per seat (within spec 2-5 tick band). */
    public static boolean shouldRunTactical(int seatIndex, long gameTime) {
        return Math.floorMod(gameTime + seatIndex, 3L) == 0L;
    }

    /** Difficulty-scaled tactical cadence (HARD=1t razor-sharp, NORMAL=2t, EASY=4t). */
    public static boolean shouldRunTactical(int seatIndex, AiDifficulty difficulty, long gameTime) {
        int period = tacticalPeriod(difficulty);
        return period == 1 || Math.floorMod(gameTime + seatIndex, period) == 0;
    }

    static int tacticalPeriod(AiDifficulty difficulty) {
        return switch (difficulty == null ? AiDifficulty.NORMAL : difficulty) {
            case HARD -> 1;
            case NORMAL -> 2;
            case EASY -> 4;
        };
    }

    /** Staggered macro refresh (8 ticks per seat so objective collapses & crab steals react fast). */
    public static boolean shouldRunMacro(int seatIndex, long gameTime) {
        return Math.floorMod(gameTime + seatIndex * 3L, 8L) == 0L;
    }

    static long currentTickSpentNanos() {
        return currentTickSpentNanos;
    }

    public static int currentTickDegradations() {
        return currentTickDegradations;
    }

    private static final class Load {
        static final int RAISE_TICKS = 8;
        static final int RELAX_TICKS = 20;
        final long[] ticks = new long[3];
        long lastTime = Long.MIN_VALUE;
        long lastWorkNanos, targetNanos;
        long samples, transitions, fairGrants;
        int level, high, low;

        void clearPressure() {
            lastTime = Long.MIN_VALUE;
            lastWorkNanos = targetNanos = 0;
            level = high = low = 0;
        }

        void reset() {
            clearPressure();
            Arrays.fill(ticks, 0);
            samples = transitions = fairGrants = 0L;
        }

        void observe(long now, long work, long targetNanos, long spent) {
            if (now < lastTime) {
                clearPressure();
                work = 0L;
            }
            if (lastTime != now - 1 || this.targetNanos != targetNanos) high = low = 0;
            lastTime = now;
            if (work > 0 && targetNanos > 0) {
                samples++;
                lastWorkNanos = work;
                this.targetNanos = targetNanos;
                update((double) work / targetNanos, forcedDeferral() ? 0 : (double) spent / tickBudgetNanos);
            } else {
                high = low = 0;
            }
            ticks[level]++;
        }

        // Compare AI work to the configured budget, never the reduced budget it controls.
        // Count evidence instead of averaging durations so a single long stall gets one vote.
        private void update(double server, double ai) {
            boolean busy = level == 0 ? server >= .82 || ai >= 1.0 : server >= .98 || ai >= 1.3;
            boolean idle = level == 2 ? server < .88 && ai < 1.05 : server < .70 && ai < .80;
            high = level < 2 && busy ? high + 1 : Math.max(0, high - 1);
            low = level > 0 && idle ? low + 1 : Math.max(0, low - 1);
            if (high >= RAISE_TICKS || low >= RELAX_TICKS) {
                level += high >= RAISE_TICKS ? 1 : -1;
                transitions++;
                high = low = 0;
            }
        }
    }

    public static Telemetry snapshotTelemetry() {
        if (currentTickId != Long.MIN_VALUE && currentTickSpentNanos > 0L) {
            // The next slot is the oldest sample after wraparound.
            long[] copy = Arrays.copyOf(TICK_SAMPLES, Math.min(SAMPLE_WINDOW, sampleCount + 1));
            copy[sampleCursor] = currentTickSpentNanos;
            return computeStats(copy);
        }
        if (sampleCount == 0) {
            return new Telemetry(0, 0.0, 0.0, 0.0, 0.0, totalDegradedCalls);
        }
        long[] copy = Arrays.copyOf(TICK_SAMPLES, sampleCount);
        return computeStats(copy);
    }

    /** Distribution of completed ticks, plus the current tick without inserting it twice. */
    public static Telemetry matchTelemetry() {
        int n = matchSamples + (currentTickSpentNanos > 0 ? 1 : 0);
        return new Telemetry(n, percentile(n, 0.50), percentile(n, 0.95), percentile(n, 0.99),
                Math.max(matchMaxNs, currentTickSpentNanos) / 1_000_000.0, totalDegradedCalls);
    }

    private static double percentile(int n, double quantile) {
        if (n == 0) return 0;
        int current = currentTickSpentNanos > 0 ? bucket(currentTickSpentNanos) : -1;
        int index = (int) ((n - 1) * quantile);
        for (int i = 0; i < MATCH_BINS.length; i++) {
            index -= MATCH_BINS[i] + (i == current ? 1 : 0);
            if (index < 0) return i * BIN_NS / 1_000_000.0;
        }
        return 0;
    }

    private static int bucket(long ns) {
        return (int) Math.min(MATCH_BINS.length - 1, (ns + BIN_NS - 1) / BIN_NS);
    }

    private static void recordSample(long nanos) {
        MATCH_BINS[bucket(nanos)]++;
        matchMaxNs = Math.max(matchMaxNs, nanos);
        matchSamples++;
        TICK_SAMPLES[sampleCursor] = nanos;
        sampleCursor = (sampleCursor + 1) % SAMPLE_WINDOW;
        if (sampleCount < SAMPLE_WINDOW) sampleCount++;
    }

    private static Telemetry computeStats(long[] sortedInput) {
        Arrays.sort(sortedInput);
        int n = sortedInput.length;
        double p50 = sortedInput[(int) ((n - 1) * 0.50)] / 1_000_000.0;
        double p95 = sortedInput[(int) ((n - 1) * 0.95)] / 1_000_000.0;
        double p99 = sortedInput[(int) ((n - 1) * 0.99)] / 1_000_000.0;
        double max = sortedInput[n - 1] / 1_000_000.0;
        return new Telemetry(n, p50, p95, p99, max, totalDegradedCalls);
    }
}
