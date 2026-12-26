package com.myriad.client.firstperson;

/**
 * First-person scythe hit-stop & contact micro-vibration with stale receipt fencing.
 * Mirrors RivetHammerContact's contract: at most one hit-stop per swing, strictly inside
 * [contactOpen, contactClose], capped at <= 150 ms (<= 3.0 ticks), and never leaking late
 * receipts into the next cut.
 */
public final class JieContact {
    static final double MAX_HOLD_TICKS = 2.6; // 130 ms cap (< 150 ms rule)
    static final double HOLD_RATE = 0.10;

    private double start = Double.NEGATIVE_INFINITY;
    private double opens = Double.NEGATIVE_INFINITY;
    private double closes = Double.NEGATIVE_INFINITY;
    private double previousLatestStamp = Double.NEGATIVE_INFINITY;
    private long newestReceipt = Long.MIN_VALUE;
    private long confirmedTick = Long.MIN_VALUE;
    private double holdTicks = 1.3;
    private double scheduled = Double.NaN;
    private double impact = Double.NaN;
    private double lastSample = Double.NEGATIVE_INFINITY;

    public void start(double now, double opensAt, double closesAt) {
        if (!Double.isFinite(now)) return;
        if (now == start) return;
        cancel();
        start = now;
        opens = Math.max(now, opensAt);
        closes = Math.max(opens, closesAt);
        scheduled = Double.NaN;
        impact = Double.NaN;
        holdTicks = 1.3;
        lastSample = now;
    }

    /** Accepts a MARK_TICK receipt (durationMs in [20..150]) strictly for the current swing. */
    public boolean receive(long serverTick, double now, int durationMs) {
        if (!Double.isFinite(start) || !Double.isNaN(scheduled) || !Double.isFinite(now)) return false;
        double received = Math.max(now, lastSample);
        if (received > closes
                || serverTick < Math.floor(start) - 1
                || serverTick > Math.floor(received) + 2
                || serverTick <= previousLatestStamp
                || serverTick <= newestReceipt) {
            return false;
        }
        // Map server ms (45..130) into visual ticks (0.9..2.6), strictly <= 150 ms.
        holdTicks = Math.clamp(durationMs / 50.0, 0.75, MAX_HOLD_TICKS);
        confirmedTick = serverTick;
        scheduled = Math.max(opens, received);
        sample(received);
        return true;
    }

    private void sample(double now) {
        if (!Double.isFinite(now)) return;
        lastSample = Math.max(lastSample, now);
        if (Double.isNaN(impact) && now >= scheduled) {
            impact = scheduled;
            newestReceipt = confirmedTick;
        }
    }

    /** Returns warped visual animation time (freezes weapon briefly during impact, never rewinds). */
    public double animationTime(double now) {
        if (!Double.isFinite(now)) return 0.0;
        sample(now);
        if (Double.isNaN(impact) || now <= impact) return now;
        double held = Math.min(now - impact, holdTicks);
        return now - held * (1.0 - HOLD_RATE);
    }

    public double impactAge(double now) {
        sample(now);
        if (Double.isNaN(impact)) return -1.0;
        double age = now - impact;
        return age >= 0.0 && age < holdTicks ? age : -1.0;
    }

    /** Decaying high-frequency tactile tremor during contact hold. */
    public double vibration(double now) {
        double age = impactAge(now);
        if (age < 0.0) return 0.0;
        double f = age / Math.max(0.1, holdTicks);
        return Math.sin(4.0 * Math.PI * f) * (1.0 - f) * (1.0 - f);
    }

    public double activeHoldTicks() {
        return holdTicks;
    }

    public boolean triggered() {
        return !Double.isNaN(impact);
    }

    /** Interrupt or finish current swing: advance stale fence so late packets cannot pollute the next cut. */
    public void cancel() {
        if (Double.isFinite(start)) {
            previousLatestStamp = Math.max(previousLatestStamp, Math.floor(closes) + 1.0);
        }
        start = Double.NEGATIVE_INFINITY;
        opens = Double.NEGATIVE_INFINITY;
        closes = Double.NEGATIVE_INFINITY;
        scheduled = Double.NaN;
        impact = Double.NaN;
    }

    public void reset() {
        start = Double.NEGATIVE_INFINITY;
        opens = Double.NEGATIVE_INFINITY;
        closes = Double.NEGATIVE_INFINITY;
        previousLatestStamp = Double.NEGATIVE_INFINITY;
        lastSample = Double.NEGATIVE_INFINITY;
        newestReceipt = Long.MIN_VALUE;
        confirmedTick = Long.MIN_VALUE;
        scheduled = Double.NaN;
        impact = Double.NaN;
    }
}
