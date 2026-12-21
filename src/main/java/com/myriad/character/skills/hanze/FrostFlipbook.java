package com.myriad.character.skills.hanze;

import static com.myriad.character.ability.AbilityVfxMaterials.*;

/** Per-instance 4x2 flipbook sampling for Hanze's HD frost layers with smooth cross-frame blending. */
public final class FrostFlipbook {
    public static final int COLUMNS = 4, ROWS = 2, FRAMES = 8;

    private FrostFlipbook() {}

    public record Cell(int frame, float u0, float u1, float v0, float v1) {}

    public record Blend(Cell current, Cell next, double mix) {}

    public static Cell cell(int frame) {
        int f = Math.clamp(frame, 0, FRAMES - 1);
        int x = f % COLUMNS, y = f / COLUMNS;
        return new Cell(f, x / (float) COLUMNS, (x + 1) / (float) COLUMNS,
                y / (float) ROWS, (y + 1) / (float) ROWS);
    }

    public static double ticksPerFrame(int material) {
        return switch (material) {
            case HANZE_ANIM_STREAM -> 1.5;
            case HANZE_ANIM_RING -> 3.0;
            case HANZE_ANIM_FISSURE -> 2.5;
            case HANZE_ANIM_VEIL -> 2.5;
            case HANZE_ANIM_AURORA -> 2.0;
            case HANZE_ANIM_MOTES -> 3.5;
            default -> 2.0;
        };
    }

    /** Continuous world phase that stays exact across short renewed packets and large world times. */
    public static double phase(long started, float age) {
        return (Math.floorMod(started, 8000L) + (double) age) * Math.PI / 40.0;
    }

    private static Blend interpolate(double frame, boolean loop) {
        int i = (int) Math.floor(frame);
        int clamped = loop ? Math.floorMod(i, FRAMES) : Math.clamp(i, 0, FRAMES - 1);
        int next = loop ? (clamped + 1) % FRAMES : Math.min(clamped + 1, FRAMES - 1);
        double frac = next == clamped ? 0.0 : frame - i;
        return new Blend(cell(clamped), cell(next), Math.clamp(frac, 0.0, 1.0));
    }

    /** Exact whole-tick loop period keeps frame & blend continuous across renewed short packets. */
    public static Blend sample(int material, long started, float age, int phaseOffset) {
        double step = ticksPerFrame(material);
        long period = Math.round(step * FRAMES);
        double local = (Math.floorMod(started, period) + Math.max(0.0, age)) % period;
        return interpolate((local / step + Math.floorMod(phaseOffset, FRAMES)) % FRAMES, true);
    }

    public static Cell loop(int material, long started, float age, int phaseOffset) {
        return sample(material, started, age, phaseOffset).current();
    }

    /** One-shot burst progression mapped strictly to effect progress [0..1]; never wraps back to ignition. */
    public static Blend impact(double progress) {
        double p = Math.clamp(progress, 0.0, 1.0);
        if (p >= 1.0) return new Blend(cell(FRAMES - 1), cell(FRAMES - 1), 0.0);
        return interpolate(p * FRAMES, false);
    }

    public static Cell burst(double progress) {
        return impact(progress).current();
    }

    /** Staged frost-crack bloom mapped to effect progress [0..1] (ignites -> full crystalline web -> cools). */
    public static Blend staged(double progress) {
        return impact(progress);
    }
}
