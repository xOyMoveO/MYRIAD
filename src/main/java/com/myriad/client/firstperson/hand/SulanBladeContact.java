package com.myriad.client.firstperson.hand;

/**
 * Local visual hit-stop & stale-receipt fence for Sulan's Celadon Feather Blade (ADR 0009).
 * Only warps visual weapon sampling (<= 75 ms), never alters aim, input cadence, or server damage.
 * Never triggers on whiffs: requires an owner-only BASIC_CONTACT receipt within the active window.
 */
public final class SulanBladeContact {
    static final double HOLD_RATE = 0.12;
    static final double HOLD_BASIC = 0.90;      // 45 ms
    static final double HOLD_EMPOWERED = 1.30;  // 65 ms
    static final float VIB_BASIC = 0.014f;
    static final float VIB_EMPOWERED = 0.022f;

    private double start = Double.NEGATIVE_INFINITY;
    private double opens;
    private double closes;
    private double previousLatestStamp = Double.NEGATIVE_INFINITY;
    private long newestReceipt = Long.MIN_VALUE;
    private long confirmedTick;
    private double scheduled = Double.NaN;
    private double impact = Double.NaN;
    private double activeHold = HOLD_BASIC;
    private float activeVibration = VIB_BASIC;
    private double lastSample = Double.NEGATIVE_INFINITY;

    public void startBasic(double now, double opensAt, double closesAt) {
        if (!Double.isFinite(now)) return;
        if (now == start) return;
        cancel();
        start = now;
        opens = opensAt;
        closes = closesAt;
        scheduled = impact = Double.NaN;
        lastSample = Math.max(lastSample, now);
    }

    public void receiveBasic(long serverTick, double now, boolean empowered) {
        if (!Double.isFinite(start) || !Double.isNaN(scheduled)) return;
        double received = Math.max(now, lastSample);
        if (received > closes
                || serverTick < Math.floor(start) - 1
                || serverTick > Math.floor(received) + 1
                || serverTick <= previousLatestStamp
                || serverTick <= newestReceipt) {
            return;
        }
        activeHold = empowered ? HOLD_EMPOWERED : HOLD_BASIC;
        activeVibration = empowered ? VIB_EMPOWERED : VIB_BASIC;
        confirmedTick = serverTick;
        scheduled = Math.max(opens, received);
        sample(received);
    }

    private void sample(double now) {
        lastSample = Math.max(lastSample, now);
        if (Double.isNaN(impact) && now >= scheduled) {
            impact = scheduled;
            newestReceipt = Math.max(newestReceipt, confirmedTick);
        }
    }

    public double animationTime(double now) {
        sample(now);
        if (Double.isNaN(impact) || now <= impact) return now;
        double held = Math.min(now - impact, activeHold);
        return now - held * (1.0 - HOLD_RATE);
    }

    public double impactAge(double now) {
        sample(now);
        double age = now - impact;
        return age >= 0 && age < activeHold ? age : -1;
    }

    public double vibration(double now) {
        double age = impactAge(now);
        if (age < 0) return 0;
        double f = age / activeHold;
        return activeVibration * Math.sin(4 * Math.PI * f) * (1 - f) * (1 - f);
    }

    public void cancel() {
        if (Double.isFinite(start)) {
            previousLatestStamp = Math.max(previousLatestStamp, Math.floor(closes) + 1);
        }
        start = Double.NEGATIVE_INFINITY;
        scheduled = impact = Double.NaN;
    }

    public void reset() {
        start = previousLatestStamp = lastSample = Double.NEGATIVE_INFINITY;
        newestReceipt = Long.MIN_VALUE;
        scheduled = impact = Double.NaN;
    }
}
