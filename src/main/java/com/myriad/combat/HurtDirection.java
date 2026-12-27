package com.myriad.combat;

/** Only this quantized world bearing may cross the wire. North = -Z, east = +X. */
public record HurtDirection(Octant octant, Source source, Weight weight) {
    public enum Octant { NORTH, NORTH_EAST, EAST, SOUTH_EAST, SOUTH, SOUTH_WEST, WEST, NORTH_WEST, UNKNOWN }
    public enum Source { UNKNOWN, HERO, PROJECTILE, TOWER }
    public enum Weight { NONE, SHIELD, NORMAL, HEAVY }

    public static final HurtDirection UNKNOWN = new HurtDirection(Octant.UNKNOWN, Source.UNKNOWN, Weight.NONE);
    private static final Octant[] OCTANTS = Octant.values();
    private static final Source[] SOURCES = Source.values();
    private static final Weight[] WEIGHTS = Weight.values();

    public HurtDirection {
        if (source == null || weight == null || octant == null
                || (source == Source.UNKNOWN) != (octant == Octant.UNKNOWN)
                || (source == Source.UNKNOWN) != (weight == Weight.NONE))
            throw new IllegalArgumentException("Invalid hurt direction");
    }

    public static Octant quantize(double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || x * x + z * z < 1e-8) return Octant.UNKNOWN;
        int sector = (int) Math.floor(Math.atan2(x, -z) * 4 / Math.PI + .5);
        return OCTANTS[sector & 7];
    }

    public static Weight weight(float damage, float maxHealth) {
        return damage <= 0 ? Weight.SHIELD : damage * 100d >= 15d * maxHealth ? Weight.HEAVY : Weight.NORMAL;
    }

    /** Bit 0 remains the original playSound flag. Unknown is exactly the old 0/1 with no spare bits. */
    public int flags(boolean playSound) {
        int audio = playSound ? 1 : 0;
        if (source == Source.UNKNOWN) return audio;
        return audio | source.ordinal() << 1 | weight.ordinal() << 3 | octant.ordinal() << 5;
    }

    public static HurtDirection decode(int flags) {
        if (flags < 0 || flags > 255) throw new IllegalArgumentException("Invalid hurt flags");
        if (flags <= 1) return UNKNOWN;
        var source = SOURCES[(flags >> 1) & 3];
        var weight = WEIGHTS[(flags >> 3) & 3];
        return new HurtDirection(OCTANTS[flags >> 5], source, weight);
    }
}
