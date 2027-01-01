package com.myriad.combat;

/** Flight-only tuning for MYRIAD hero projectiles, independent of actor time and blast radius. */
public final class HeroProjectileTuning {
    public static final double SPEED = 1.30;
    public static final double ENTITY_PADDING = 1.20;

    /** Real-time safety budget only. Actual flight progress still samples its own local clock. */
    public static int timeout(double workTicks) {
        return (int)Math.ceil(workTicks / .05) + 2;
    }

    private HeroProjectileTuning() {}
}
