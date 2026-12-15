package com.myriad.client.firstperson.dagger;

import com.myriad.client.firstperson.heavy.RivetHammerContact;
/**
 * Local spear contact hit-stop and stale-receipt fence, in level ticks.
 * <p>
 * Follows ADR 0009 and {@link RivetHammerContact}:
 * <ul>
 *   <li>Only warps the spear's visual sampling clock ({@code <= 150 ms}); never alters
 *       crosshair aim, camera input velocity, or server damage/cooldowns.</li>
 *   <li>Enforces per-window stale-stamp fencing ({@code previousLatestStamp}) so a
 *       delayed receipt from a superseded or interrupted strike can never trigger on
 *       the next thrust.</li>
 *   <li>Supports a single-slot same-tick pre-arrival stash for server skill thrusts
 *       where {@code BURST} impact packets arrive immediately before {@code BEAM}/{@code ARC}
 *       on the same tick.</li>
 * </ul>
 */
public final class CenduSpearContact {
    static final double HOLD_RATE = 0.10;
    static final double HOLD_BASIC = 0.85;     // 42.5 ms
    static final double HOLD_SHAFT = 0.85;     // 42.5 ms
    static final double HOLD_TIP = 1.25;       // 62.5 ms
    static final double HOLD_INTERCEPT = 1.35; // 67.5 ms
    static final double HOLD_HEAVY = 1.50;     // 75.0 ms

    static final float VIB_BASIC = 0.016f;
    static final float VIB_SHAFT = 0.015f;
    static final float VIB_TIP = 0.026f;
    static final float VIB_INTERCEPT = 0.028f;
    static final float VIB_HEAVY = 0.032f;

    private double start = Double.NEGATIVE_INFINITY;
    private double opens;
    private double closes;
    private int activeVariant = Integer.MIN_VALUE; // -1 basic, >=0 skill variant

    private double previousLatestStamp = Double.NEGATIVE_INFINITY;
    private long newestReceipt = Long.MIN_VALUE;
    private long confirmedTick;
    private double scheduled = Double.NaN;
    private double impact = Double.NaN;
    private double activeHold = HOLD_BASIC;
    private float activeVibration = VIB_BASIC;
    private double lastSample = Double.NEGATIVE_INFINITY;

    private int stashedVariant = Integer.MIN_VALUE;
    private long stashedTick = Long.MIN_VALUE;
    private double stashedNow = Double.NaN;
    private double stashedHold;
    private float stashedVibration;

    public void start(int variant, double now, double opensAt, double closesAt) {
        if (!Double.isFinite(now)) return;
        if (now == start && variant == activeVariant) return;
        int pendingVariant = stashedVariant;
        long pendingTick = stashedTick;
        double pendingNow = stashedNow;
        double pendingHold = stashedHold;
        float pendingVib = stashedVibration;

        cancel();
        clearStash();
        start = now;
        activeVariant = variant;
        opens = opensAt;
        closes = closesAt;
        scheduled = impact = Double.NaN;
        lastSample = Math.max(lastSample, now);

        if (variant >= 0 && pendingVariant == variant
                && pendingTick >= Math.floor(now) - 1
                && pendingTick <= Math.floor(now) + 1
                && pendingTick > previousLatestStamp
                && pendingTick > newestReceipt) {
            double received = Math.max(Math.max(now, pendingNow), lastSample);
            if (received <= closes) {
                activeHold = pendingHold;
                activeVibration = pendingVib;
                confirmedTick = pendingTick;
                scheduled = Math.max(opens, received);
                sample(received);
            }
        }
    }

    public void receiveBasic(long tick,double now,float stage) {
        if (stage==com.myriad.character.skills.cendu.CenduVfx.BASIC_SHAFT)
            deliver(-1,tick,now,1.18,.028f);
        else if (stage==com.myriad.character.skills.cendu.CenduVfx.BASIC) receiveBasic(tick,now);
        else deliver(-1,tick,now,.54,.012f);
    }

    public void receiveBasic(long serverTick, double now) {
        deliver(-1, serverTick, now, HOLD_BASIC, VIB_BASIC);
    }

    public void receiveSkill(int variant, boolean tip, long serverTick, double now) {
        if (variant < 0) return;
        double hold;
        float vib;
        if (variant == 4) {
            hold = HOLD_INTERCEPT;
            vib = VIB_INTERCEPT;
        } else if (variant == 7 || (variant == 6 && tip)) {
            hold = HOLD_HEAVY;
            vib = VIB_HEAVY;
        } else if (tip) {
            hold = HOLD_TIP;
            vib = VIB_TIP;
        } else {
            hold = HOLD_SHAFT;
            vib = VIB_SHAFT;
        }
        if (Double.isFinite(start) && activeVariant == variant) {
            deliver(variant, serverTick, now, hold, vib);
            return;
        }
        // In SpearCombat.thrust() and CloseCrossing.release(), BURST arrives right before BEAM/ARC
        // on the same server tick. Stash strictly bounded to the same tick and future/unfenced stamps.
        if (serverTick > previousLatestStamp && serverTick > newestReceipt
                && Math.abs(serverTick - Math.floor(now)) <= 1
                && (serverTick > stashedTick || (serverTick == stashedTick && hold > stashedHold))) {
            stashedVariant = variant;
            stashedTick = serverTick;
            stashedNow = now;
            stashedHold = hold;
            stashedVibration = vib;
        }
    }

    private void deliver(int expectedVariant, long serverTick, double now, double hold, float vib) {
        if (!Double.isFinite(start) || activeVariant != expectedVariant || !Double.isNaN(scheduled)) return;
        double received = Math.max(now, lastSample);
        if (received > closes || serverTick < Math.floor(start) - 1 || serverTick > Math.floor(received) + 1
                || serverTick <= previousLatestStamp || serverTick <= newestReceipt) return;
        activeHold = hold;
        activeVibration = vib;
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
        double fraction = age / activeHold;
        return activeVibration * Math.sin(4 * Math.PI * fraction) * (1 - fraction) * (1 - fraction);
    }

    public void cancel() {
        if (Double.isFinite(start)) {
            previousLatestStamp = Math.max(previousLatestStamp, Math.floor(closes) + 1);
        }
        start = Double.NEGATIVE_INFINITY;
        activeVariant = Integer.MIN_VALUE;
        scheduled = impact = Double.NaN;
        clearStash();
    }

    public void reset() {
        start = previousLatestStamp = lastSample = Double.NEGATIVE_INFINITY;
        activeVariant = Integer.MIN_VALUE;
        newestReceipt = Long.MIN_VALUE;
        scheduled = impact = Double.NaN;
        clearStash();
    }

    private void clearStash() {
        stashedVariant = Integer.MIN_VALUE;
        stashedTick = Long.MIN_VALUE;
        stashedNow = Double.NaN;
        stashedHold = 0;
        stashedVibration = 0;
    }
}
