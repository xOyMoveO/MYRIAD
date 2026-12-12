package com.myriad.client.render;

/** The first hit holds for 150 ms. Further hits retarget the moving edge without another hold. */
public final class DamageTrail {
    private static final long HOLD = 150, CHASE = 300;
    private long chaseStart;
    private float from;

    public float value(float hp, long now) {
        float remaining = Math.clamp((chaseStart + CHASE - now) / (float)CHASE, 0, 1);
        return hp + Math.max(0, from - hp) * remaining;
    }

    public void hit(float previous, long now) {
        float edge = value(previous, now);
        chaseStart = edge > previous ? Math.max(chaseStart, now) : now + HOLD;
        from = edge;
    }

    public void clear() { from = 0; }
}
