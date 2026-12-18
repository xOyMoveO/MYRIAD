package com.myriad.client.firstperson.heavy;

import com.myriad.client.firstperson.MeleeStrokeTiming;

/** Player age drives the pose. Only compare packet timestamps against the level clock. */
public final class FlameDaoContact {
    private static final double CLOSE = MeleeStrokeTiming.END_OF_CUT + .65;
    private long earliest = Long.MAX_VALUE, fence = Long.MIN_VALUE;
    private double start = Double.NEGATIVE_INFINITY, latestFrame, impact = Double.NaN, hold;

    private double rate = 1, anchor, visualAnchor;

    /** Integrate rate changes once per tick. Local recoil duration stays in real time. */
    public void rate(double now, double next) {
        if (!Double.isFinite(start) || !Double.isFinite(next) || next <= 0 || next > 1 || rate == next) return;
        double visual = sample(now);
        if (now < impact && visual < start + MeleeStrokeTiming.HIT) {
            impact = now + (start + MeleeStrokeTiming.HIT - visual) / next;
        }
        rate = next;
        anchor = warped(now);
        visualAnchor = visual;
    }

    public void begin(double now, long levelTick) {
        cancel();
        start = latestFrame = now;
        earliest = levelTick - 1;
        anchor = visualAnchor = now;
    }

    public void confirm(long stamp, long levelTick, double now, boolean molten) {
        double received = Math.max(latestFrame, now);
        if (stamp < earliest || stamp <= fence || stamp > levelTick + 1
                || received > start + CLOSE || !Double.isNaN(impact)) return;
        impact = received + Math.max(0, start + MeleeStrokeTiming.HIT - sample(received)) / rate;
        hold = molten ? 1.5 : .9;
        fence = stamp;
    }

    public double sample(double now) {
        latestFrame = Math.max(now, latestFrame);
        if (!Double.isFinite(start)) return now;
        return visualAnchor + (warped(now) - anchor) * rate;
    }

    private double warped(double now) {
        if (!(now > impact)) return now;
        double age = now - impact;
        // Ease back onto the original recovery clock without delaying the next input.
        double u = Math.clamp((age - hold) / 3, 0, 1);
        return now - .9 * Math.min(age, hold) * (1 - u * u * (3 - 2 * u));
    }

    public boolean confirmed() {
        return Double.isFinite(impact);
    }

    public void cancel() {
        if (Double.isFinite(start)) fence = Math.max(fence, earliest + (long) CLOSE + 2);
        start = Double.NEGATIVE_INFINITY;
        impact = Double.NaN;
        rate = 1;
    }

    public void reset() {
        cancel();
        fence = Long.MIN_VALUE;
    }
}
