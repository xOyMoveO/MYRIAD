package com.myriad.game.ai.engine;

import java.util.Arrays;

/**
 * Staggered 5-seat AI scheduler, CPU time budget monitor, and rolling per-tick latency telemetry.
 *
 * <p>Overrun degradation defers only far-horizon macro / expensive path replanning; it NEVER skips
 * physics, fair vision filtering, reaction delay, or authoritative action validation.
 */
public final class AiSchedulerBudget {
    /** Soft per-tick budget across all 5 AI seats (1.5 ms -> leaves headroom under 2ms P95 target). */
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

    public static void setTickBudgetNanos(long nanos) {
        tickBudgetNanos = Math.max(0L, nanos);
    }

    public static long tickBudgetNanos() {
        return tickBudgetNanos;
    }

    public static void resetTelemetry() {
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
        return currentTickSpentNanos >= tickBudgetNanos;
    }

    public static boolean tryConsumePlanningBudget(long gameTime) {
        if (isOverBudget(gameTime)) {
            currentTickDegradations++;
            totalDegradedCalls++;
            return false;
        }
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
    public static boolean shouldRunTactical(int seatIndex, com.myriad.game.ai.AiDifficulty difficulty, long gameTime) {
        long period = switch (difficulty == null ? com.myriad.game.ai.AiDifficulty.NORMAL : difficulty) {
            case HARD -> 1L;
            case NORMAL -> 2L;
            case EASY -> 4L;
        };
        return period == 1L || Math.floorMod(gameTime + seatIndex, period) == 0L;
    }

    /** Staggered macro refresh (8 ticks per seat so objective collapses & crab steals react fast). */
    public static boolean shouldRunMacro(int seatIndex, long gameTime) {
        return Math.floorMod(gameTime + seatIndex * 3L, 8L) == 0L;
    }

    public static int currentTickDegradations() {
        return currentTickDegradations;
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
