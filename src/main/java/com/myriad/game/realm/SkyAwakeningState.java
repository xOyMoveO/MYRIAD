package com.myriad.game.realm;

/** Compact wire state for Awakened Sky City synced inside {@code SkyBattlePayload#awakening()}.
 * Separates discrete state transitions from per-tick countdowns so 5Hz network throttling stays intact.
 */
public record SkyAwakeningState(
        boolean enabled,
        boolean northOpen,
        SkyAwakening.ShiftPhase shiftPhase,
        int shiftCountdown,
        SkyAwakening.StatueState statueState,
        int statueTicks,
        int statuePattern,
        boolean shuttleHeld,
        boolean calmed
) {
    public static final SkyAwakeningState INACTIVE = new SkyAwakeningState(
            false, false, SkyAwakening.ShiftPhase.STABLE, 0,
            SkyAwakening.StatueState.AWAKENED, 0, 0, false, false);

    /** Mask keeping only discrete fields (excluding per-tick countdown bits 4..11 and 14..20). */
    private static final int DISCRETE_MASK = 1 | 2 | (3 << 2) | (3 << 12) | (3 << 21) | (1 << 23) | (1 << 24);

    public int pack() {
        if (!enabled) return 0;
        return 1
                | (northOpen ? 2 : 0)
                | ((shiftPhase.ordinal() & 3) << 2)
                | ((Math.clamp(shiftCountdown, 0, 255) & 255) << 4)
                | ((statueState.ordinal() & 3) << 12)
                | ((Math.clamp(statueTicks, 0, 127) & 127) << 14)
                | ((statuePattern & 3) << 21)
                | (shuttleHeld ? (1 << 23) : 0)
                | (calmed ? (1 << 24) : 0);
    }

    public static SkyAwakeningState unpack(int packed) {
        if ((packed & 1) == 0) return INACTIVE;
        int shiftIdx = (packed >> 2) & 3;
        var phases = SkyAwakening.ShiftPhase.values();
        var shift = shiftIdx < phases.length ? phases[shiftIdx] : SkyAwakening.ShiftPhase.STABLE;
        var statue = SkyAwakening.StatueState.values()[(packed >> 12) & 3];
        return new SkyAwakeningState(
                true,
                (packed & 2) != 0,
                shift,
                (packed >> 4) & 255,
                statue,
                (packed >> 14) & 127,
                (packed >> 21) & 3,
                ((packed >> 23) & 1) != 0,
                ((packed >> 24) & 1) != 0
        );
    }

    /** True when two packed values share identical discrete state (ignoring per-tick countdown drift). */
    public static boolean sameDiscrete(int a, int b) {
        return (a & DISCRETE_MASK) == (b & DISCRETE_MASK);
    }
}
