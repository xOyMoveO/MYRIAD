package com.myriad.game.ai.macro;

/**
 * Compare arrival times for a resource or a siege. All times are
 * estimates in ticks. No enemy identity, world access or attack permission.
 */
public final class ObjectiveTiming {
    private ObjectiveTiming() {}

    /** Discount the opportunity to deny a crossing when we arrive too late.
     * With no sighting, that consideration is worth at most one third of a clear. */
    public static double deferral(double crossing, double finish, int period) {
        double exposure = Math.clamp(1 - crossing / (.30 * period), 0, 1);
        double timely = Math.clamp((crossing + 120 - finish) / 85, 0, 1);
        return exposure * timely / 3;
    }

    /** A short first stop can fit before the more valuable pack spawns.
     * Value the time freed for the next decision; scarce entrance camps
     * are harder to postpone than camps a long walk from the crossing. */
    public static double firstStop(int finish, int period, double fromCrossing) {
        double window = Math.max(1, period * .5);
        double urgency = Math.clamp(1 - fromCrossing / window, 0, 1);
        return (1 + .8 * urgency) / (1 + finish / window);
    }

    // A recent loss suggests a route, not a reservation by the opponent.
    // At full confidence an early pickup both pays us and denies them the
    // pickup. A late trip can waste the entire window. Blend across the time
    // uncertainty instead of flipping the order when two ETAs cross.
    public static double pickupMultiplier(double confidence, double ourFinish, double threatenedAt, double uncertainty) {
        double margin = (threatenedAt - ourFinish) / Math.max(1, uncertainty);
        return 1 + Math.clamp(confidence, 0, 1) * Math.clamp(margin, -1, 1);
    }

    /** Earlier clears allow another spawn and free the seat sooner. */
    public static double turnover(int finish, int back, long interval) {
        double slack = Math.max(0, 1 - (finish + back) / (double) interval);
        return 1 + slack * .36 + Math.max(0, 1 - finish / 390.) * .58;
    }

    /** A wave reaching the enemy structure while we can assemble a superior
     * group has value even if neither team is fully levelled. */
    public static boolean canPress(int arrivals, int defenders, int outside, int living, double force) {
        if (arrivals < 2 || force < .95) return false;
        if (force >= 1.17 && arrivals >= living && arrivals > defenders) return true;
        if (outside <= 0) return false;
        // Give every missing opponent the benefit of being able to defend.
        return arrivals > Math.max(defenders, living - outside);
    }
}
