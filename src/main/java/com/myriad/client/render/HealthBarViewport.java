package com.myriad.client.render;

import com.myriad.client.hud.HudGeometry;
import com.myriad.network.payload.EnemyHealthPayload.Kind;

/** Visible screen in local coordinates after the HUD editor's scale and translation. */
public record HealthBarViewport(float left, float top, float right, float bottom) {
    /** Computed per-plate visual style adapting to GUI scale, distance, and lane wave crowding. */
    public record PlateStyle(float scale, boolean compact, boolean hideName, int alpha) {}

    public static HealthBarViewport of(int width, int height, float sx, float sy, float tx, float ty) {
        return new HealthBarViewport(-tx / sx, -ty / sy, (width - tx) / sx, (height - ty) / sy);
    }

    /** Keep a fixed GUI-space margin around the reticle, even for translated or scaled plates. */
    public HealthBarViewport reticle(int width,int height) {
        float cx=(left+right)*.5f,cy=(top+bottom)*.5f;
        float dx=(right-left)*8/width,dy=(bottom-top)*8/height;
        return new HealthBarViewport(cx-dx,cy-dy,cx+dx,cy+dy);
    }

    public record Anchor(int x, int y) {}

    /**
     * Project the visible part of a tall tower, not an indicator at the screen edge.
     * Clip its projected axis from crown to base before allowing any inward adjustment.
     * Both endpoints must already be in front of the camera.
     */
    public static Anchor towerAnchor(double x, double y, double baseX, double baseY, int width, int height) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(baseX) || !Double.isFinite(baseY)) return null;
        double dx = baseX - x, dy = baseY - y;
        double enter = 0, leave = 1;
        if (dx == 0) {
            if (x < 0 || x > width) return null;
        } else {
            double a = -x / dx, b = (width - x) / dx;
            enter = Math.max(enter, Math.min(a, b));
            leave = Math.min(leave, Math.max(a, b));
        }
        if (dy == 0) {
            if (y < 0 || y > height) return null;
        } else {
            double a = -y / dy, b = (height - y) / dy;
            enter = Math.max(enter, Math.min(a, b));
            leave = Math.min(leave, Math.max(a, b));
        }
        if (enter > leave) return null;
        return new Anchor((int) Math.round(x + dx * enter), (int) Math.round(y + dy * enter));
    }

    /** Only an already visible, pointed-at boss may borrow the idle attack target slot. */
    public static boolean previewBoss(Kind kind, boolean focused, float distance, boolean idle) {
        return idle && focused && kind == Kind.BOSS && distance >= 0 && distance <= kind.full;
    }

    /** Extra width on each side of the health scale including room for impact motion. */
    public static int endCap(Kind kind, boolean compact) {
        if (kind == Kind.BOSS) return 8;
        return kind.building() && !compact ? 16 : 2;
    }

    /**
     * Pure viewport/distance/crowd sizing policy for overhead plates.
     * In dense minion waves, unfocused enemy hero plates scale down, switch to compact layout,
     * drop redundant name text, and become gently translucent so they never block lane vision.
     */
    public static PlateStyle style(
            Kind kind,
            boolean ally,
            boolean focus,
            boolean lastHit,
            boolean fullHp,
            float distance,
            int userScalePercent,
            int screenWidth,
            int screenHeight,
            int visibleMinions,
            int nearbyMinions,
            int nearbyPlates,
            boolean nearCrosshair,
            boolean focusingOther) {
        float vpScale = Math.clamp(HudGeometry.viewportScale(screenWidth, screenHeight) * 1.10F, 0.62F, 1.0F);
        float dist = Math.max(0.1F, distance);
        float distScale = switch (kind) {
            case BOSS, TOWER, CRYSTAL -> !focus && dist > kind.full ? Math.max(0.62F, kind.full / dist) : 1.0F;
            case HERO, DUMMY -> focus
                    ? (dist > 10.0F ? Math.max(0.74F, (float) Math.pow(10.0F / dist, 0.45)) : 1.0F)
                    : (dist > 6.5F ? Math.max(0.54F, (float) Math.pow(6.5F / dist, 0.55)) : 1.0F);
            case MONSTER -> focus
                    ? (dist > 10.0F ? Math.max(0.70F, 10.0F / dist) : 1.0F)
                    : (dist > 8.0F ? Math.max(0.56F, (float) Math.pow(8.0F / dist, 0.55)) : 1.0F);
            case MINION -> focus
                    ? (dist > 9.0F ? Math.max(0.68F, 9.0F / dist) : 1.0F)
                    : (dist > 5.5F ? Math.max(0.52F, (float) Math.pow(5.5F / dist, 0.55)) : 1.0F);
        };

        boolean far = dist > kind.full && !focus;
        boolean denseWave = visibleMinions >= 4;
        boolean heavyWave = visibleMinions >= 7;
        float crowdScale = 1.0F;
        boolean compact = far;
        boolean hideName = kind == Kind.MINION;
        int alpha = 255;

        if (!focus) {
            if (kind == Kind.HERO) {
                boolean crowded = nearbyMinions >= 2 || (denseWave && nearbyPlates >= 2) || heavyWave;
                if (crowded) {
                    boolean heavyCrowd = nearbyMinions >= 4 || (heavyWave && nearbyMinions >= 2);
                    crowdScale = heavyCrowd ? 0.76F : 0.84F;
                    if (nearCrosshair && focusingOther) crowdScale *= 0.90F;
                    if (!ally) {
                        compact = compact || dist > 7.5F || nearbyMinions >= 3 || (nearCrosshair && focusingOther);
                        hideName = nearbyMinions >= 3 || (heavyWave && nearbyMinions >= 1)
                                || (nearCrosshair && focusingOther);
                        alpha = nearCrosshair && focusingOther ? 165 : heavyCrowd ? 184 : 206;
                    } else {
                        compact = compact || dist > 8.0F || nearbyMinions >= 3;
                        hideName = nearbyMinions >= 3 || heavyWave;
                        alpha = nearCrosshair && focusingOther ? 165 : 196;
                    }
                } else if (nearCrosshair && focusingOther) {
                    crowdScale = 0.88F;
                    alpha = 188;
                }
            } else if (kind == Kind.MINION) {
                if (lastHit) {
                    crowdScale = denseWave ? 0.92F : 1.0F;
                } else if (ally && fullHp && denseWave) {
                    crowdScale = 0.78F;
                    alpha = heavyWave ? 132 : 156;
                } else if (denseWave) {
                    crowdScale = heavyWave ? 0.80F : 0.88F;
                    alpha = nearCrosshair && focusingOther ? 176 : 220;
                }
            }
        }

        float scale = Math.max(0.42F, userScalePercent * 0.01F * vpScale * distScale * crowdScale);
        return new PlateStyle(scale, compact, hideName, alpha);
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
