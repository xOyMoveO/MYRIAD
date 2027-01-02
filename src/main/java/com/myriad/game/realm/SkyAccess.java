package com.myriad.game.realm;

/** Published only after the matching physical routes have committed. */
public enum SkyAccess {
    NORTH, SOUTH, GARDENS, OUTER, TEMPLE;

    // Match time, excluding picking and preparation. Other worlds keep their own RealmClock.
    public static final int FIRST_TICK = 300 * 20;
    public static final int OUTER_TICK = 480 * 20;
    public static final int TEMPLE_TICK = 600 * 20;
    public static final int CHARGE_TICK = 720 * 20;
    public static final int WARDEN_TICK = 840 * 20;

    public boolean outer() { return this == OUTER || this == TEMPLE; }
    public boolean bank(boolean north) { return outer() || this == (north ? NORTH : SOUTH); }

    /** Keep the whole camp footprint and both teams' approaches in the same batch.
     * Cherry's east approach comes from the south, so a Z half-plane would cut it off. */
    static SkyAccess batch(RealmTerrain.Cell c, boolean cherry, boolean northFirst) {
        int x = c.x(), z = c.z();
        if (cherry) {
            if (z <= 8 || (x >= 26 && x <= 33 && z <= 15)
                    || (x >= 13 && x <= 26 && z <= 13 && c.y() < 102)) return GARDENS;
            // Leave both ferry berths through Z=36 open; the altar starts at Z=39.
            return z >= 38 ? TEMPLE : OUTER;
        }
        if (Math.abs(x) < 28 && Math.abs(z) <= 10) return TEMPLE;
        if (Math.abs(z) >= 16 && (z < 0) == northFirst) return northFirst ? NORTH : SOUTH;
        return OUTER;
    }
}
