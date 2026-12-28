package com.myriad.client.hud;

/** GUI-pixel geometry shared by the combat HUD and the editor. */
public final class CombatHudLayout {
    public static final int GAP = 6;
    public static final int SLOT = 26;
    public static final int SLOT_STEP = 30;
    public static final int COMPACT_WIDTH = 162;
    public static final int PORTRAIT_WIDTH = 202;
    public static final int FULL_WIDTH = 252;
    public static final int MOBA_FULL_WIDTH = 264;
    public static final int MOBA_FULL_BODY_HEIGHT = 62;
    public static final int MOBA_PORTRAIT_BODY_HEIGHT = 56;
    private static final int MOBA_FLOAT_ROW = 12;
    private static final int HOTBAR_HALF = 91;
    private static final int HOTBAR_HEIGHT = 23;
    private static final int SKILL_Y = 44;
    private static final int AFTER_KEYS = 82;

    private CombatHudLayout() {}

    public record Bounds(int x, int y, int width, int height) {
        public int right() { return x + width; }
        public int bottom() { return y + height; }
    }

    public record Layout(Bounds bounds, float scale, int width, int height, boolean compact,
                         boolean attackRow, int roleTop, int controlTop, int attackTop, int xpTop) {
        public int contentX() { return compact ? GAP : 46; }
        public int skillY() { return SKILL_Y; }
        /** Top offset of the main MOBA HUD frame below any floating status/control pills. */
        public int bodyTop() { return attackTop; }
    }

    public static Layout at(int width, int height, float xAnchor, float yAnchor, float scale,
                            int roleRows, int controlRows, boolean charges) {
        return at(width, height, xAnchor, yAnchor, scale, roleRows, controlRows, charges,
                hotbar(width, height, 0, 0));
    }

    public static Bounds hotbar(int width, int height, int leftExtra, int rightExtra) {
        int left = width / 2 - HOTBAR_HALF - Math.max(1, leftExtra);
        int right = width / 2 + HOTBAR_HALF + Math.max(1, rightExtra);
        return new Bounds(left, height - HOTBAR_HEIGHT, right - left, HOTBAR_HEIGHT);
    }

    public static Layout at(int width, int height, float xAnchor, float yAnchor, float scale,
                            int roleRows, int controlRows, boolean charges, Bounds hotbar) {
        int wantedX = Math.max(GAP, Math.round(width * xAnchor));
        int wantedBottom = Math.min(height - GAP, Math.round(height * yAnchor));
        boolean compact = width / 2 - HOTBAR_HALF - 1 - 2 * GAP < FULL_WIDTH;
        int rawWidth = compact ? COMPACT_WIDTH : FULL_WIDTH;
        boolean attackRow = compact;
        int roleTop = AFTER_KEYS + (charges ? 15 : 0);
        int controlTop = roleTop + 11 * roleRows;
        int attackTop = controlTop + 11 * controlRows;
        int xpTop = attackTop + (attackRow ? 15 : 0);
        int rawHeight = xpTop + 11;

        float fittedScale = fit(scale, width - 2 * GAP, rawWidth);
        int x = Math.clamp(wantedX, GAP, Math.max(GAP, width - GAP - ceiling(rawWidth * fittedScale)));
        int right = x + ceiling(rawWidth * fittedScale);
        int maxBottom = height - GAP;
        if (x < hotbar.right() + GAP && right > hotbar.x() - GAP) maxBottom = hotbar.y() - GAP;

        // The default compact panel can cross the reticle only on the narrowest GUI viewport.
        int reticleLeft = width / 2 - 10;
        if (xAnchor == 0 && x == GAP && right > reticleLeft && maxBottom > height / 2 - 10
                && maxBottom - ceiling(rawHeight * fittedScale) < height / 2 + 10) {
            fittedScale = fit(fittedScale, reticleLeft - x, rawWidth);
        }

        fittedScale = fit(fittedScale, maxBottom - GAP, rawHeight);
        if (fittedScale <= 0) return null;
        int minBottom = Math.min(maxBottom, ceiling(rawHeight * fittedScale) + GAP);
        int bottom = Math.clamp(wantedBottom, minBottom, maxBottom);
        int drawnWidth = ceiling(rawWidth * fittedScale);
        int drawnHeight = ceiling(rawHeight * fittedScale);
        return new Layout(new Bounds(x, bottom - drawnHeight, drawnWidth, drawnHeight),
                fittedScale, rawWidth, rawHeight, compact, attackRow, roleTop, controlTop, attackTop, xpTop);
    }

    /**
     * Bottom-center anchored MOBA combat layout (xAnchor = normalized horizontal center,
     * yAnchor = normalized bottom edge): circular hero medallion + XP arc on the left,
     * passive + 4 skills + D/F-style side slots on top, long HP & Mana bars along the bottom,
     * and floating role/control pills tucked cleanly above the frame.
     */
    public static Layout atCentered(int width, int height, float xAnchor, float yAnchor, float scale,
                                    int roleRows, int controlRows, boolean charges, Bounds hotbar) {
        int wantedBottom = Math.min(height - GAP, Math.round(height * yAnchor));
        float autoScale = HudGeometry.viewportScale(width, height);
        float effectiveScale = scale * autoScale;
        boolean hasObstacle = hotbar != null && hotbar.width() > 0 && hotbar.height() > 0;
        boolean leftObstacle = hasObstacle && hotbar.x() < width / 2 && hotbar.right() <= width / 2;
        int sideReserve = leftObstacle ? hotbar.right() + GAP : GAP;
        int centeredRoom = width - 2 * sideReserve;
        boolean full = centeredRoom >= ceiling(MOBA_FULL_WIDTH * autoScale);
        boolean compact = !full && centeredRoom < ceiling(PORTRAIT_WIDTH * autoScale);
        int rawWidth = full ? MOBA_FULL_WIDTH : compact ? COMPACT_WIDTH : PORTRAIT_WIDTH;
        boolean attackRow = !full;
        int floatingRows = roleRows + controlRows;
        int roleTop = 0;
        int controlTop = roleRows * MOBA_FLOAT_ROW;
        int bodyTop = floatingRows > 0 ? floatingRows * MOBA_FLOAT_ROW + 2 : (!full ? 10 : 0);
        int bodyHeight = full ? MOBA_FULL_BODY_HEIGHT : MOBA_PORTRAIT_BODY_HEIGHT;
        int xpTop = bodyTop + bodyHeight - 4;
        int rawHeight = bodyTop + bodyHeight;

        float fittedScale = fit(effectiveScale, width - 2 * GAP, rawWidth);
        int drawnWidth = ceiling(rawWidth * fittedScale);
        int x = clampedCenteredX(width, xAnchor, drawnWidth);
        int maxBottom = height - GAP;
        boolean pushedAside = false;
        if (hasObstacle && wantedBottom > hotbar.y() - GAP
                && x < hotbar.right() + GAP && x + drawnWidth > hotbar.x() - GAP) {
            int pushedRight = hotbar.right() + GAP;
            if (leftObstacle && pushedRight + drawnWidth <= width - GAP) {
                x = pushedRight;
                pushedAside = true;
            } else {
                maxBottom = hotbar.y() - GAP;
            }
        }

        fittedScale = fit(fittedScale, maxBottom - GAP, rawHeight);
        if (fittedScale <= 0) return null;
        drawnWidth = ceiling(rawWidth * fittedScale);
        int drawnHeight = ceiling(rawHeight * fittedScale);
        x = clampedCenteredX(width, xAnchor, drawnWidth);
        if (pushedAside && hasObstacle && wantedBottom > hotbar.y() - GAP
                && x < hotbar.right() + GAP && x + drawnWidth > hotbar.x() - GAP) {
            int pushedRight = hotbar.right() + GAP;
            if (pushedRight + drawnWidth <= width - GAP) x = pushedRight;
        }
        int minBottom = Math.min(maxBottom, drawnHeight + GAP);
        int bottom = Math.clamp(wantedBottom, minBottom, maxBottom);
        return new Layout(new Bounds(x, bottom - drawnHeight, drawnWidth, drawnHeight),
                fittedScale, rawWidth, rawHeight, compact, attackRow, roleTop, controlTop, bodyTop, xpTop);
    }

    /** Screen-space slot beside the portrait. Keep the main panel centered as the twins change state. */
    public static Bounds twinSwap(Layout panel, int width, int height, Bounds belt) {
        Bounds b = panel.bounds();
        int size = Math.max(16, Math.round(50 * panel.scale()));
        int gap = Math.max(2, Math.round(3 * panel.scale()));
        int y = b.bottom() - size;
        Bounds left = new Bounds(b.x() - gap - size, y, size, size);
        if (fits(left, width, height, belt)) return left;
        Bounds right = new Bounds(b.right() + gap, y, size, size);
        if (fits(right, width, height, belt)) return right;
        // The editor can stretch the panel all the way across the viewport.
        Bounds above = new Bounds(b.x(), b.y() - size - gap, size, size);
        if (fits(above, width, height, belt)) return above;
        Bounds below = new Bounds(b.x(), b.bottom() + gap, size, size);
        return fits(below, width, height, belt) ? below : null;
    }

    private static boolean fits(Bounds slot, int width, int height, Bounds belt) {
        if (slot.x() < 0 || slot.right() > width || slot.y() < 0 || slot.bottom() > height) return false;
        return belt == null || belt.width() == 0 || belt.height() == 0
                || slot.x() >= belt.right() + 2 || slot.right() <= belt.x() - 2
                || slot.y() >= belt.bottom() + 2 || slot.bottom() <= belt.y() - 2;
    }

    private static int clampedCenteredX(int width, float xAnchor, int drawnWidth) {
        int wantedX = Math.round(width * xAnchor - drawnWidth * 0.5F);
        return Math.clamp(wantedX, GAP, Math.max(GAP, width - GAP - drawnWidth));
    }

    private static float fit(float scale, int available, int size) {
        return ceiling(size * scale) <= available ? scale : Math.nextDown(available / (float)size);
    }

    private static int ceiling(float value) {
        return (int)Math.ceil(value);
    }
}
