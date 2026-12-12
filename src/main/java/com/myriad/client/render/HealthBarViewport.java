package com.myriad.client.render;

/** Visible screen in local coordinates after the HUD editor's scale and translation. */
public record HealthBarViewport(float left, float top, float right, float bottom) {
    public static HealthBarViewport of(int width, int height, float sx, float sy, float tx, float ty) {
        return new HealthBarViewport(-tx / sx, -ty / sy, (width - tx) / sx, (height - ty) / sy);
    }

    /** Return the closest legal centre. Try less detail before allowing a large displacement. */
    public Integer center(int anchor, int leftExtent, int rightExtent, float scale, boolean minimal) {
        int min = (int)Math.ceil(left + leftExtent * scale);
        int max = (int)Math.floor(right - rightExtent * scale);
        if (min > max || anchor < left || anchor > right) return null;
        int x = Math.clamp(anchor, min, max);
        if (!minimal && Math.abs(x - anchor) > 18 * scale) return null;
        return x;
    }
}
