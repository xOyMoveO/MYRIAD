package com.myriad.client.gui.lobby;

import com.myriad.client.gui.choice.SkillChoiceLayout.Box;

/** Pixel geometry shared by the draft skill icon, popover, clipping and scroll hit testing. */
public record DraftSkillPreviewLayout(Box panel, Box header, Box body, Box footer, int maxScroll) {
    private static final int PAD = 6;

    public static Box icon(int width, int unit, int bar, int index) {
        int size = Math.max(1, Math.min(unit, (width / 2 - 32) / 8));
        return new Box(width / 2 - size * 4 + index * size, bar, size, size);
    }

    public static int panelWidth(int screenWidth) {
        return Math.min(300, Math.max(1, screenWidth - 2 * PAD));
    }

    /** Prefer the side of a branch button. On narrow screens use the larger gap above or below. */
    static DraftSkillPreviewLayout duel(Box area, Box anchor,
            int headerHeight, int bodyHeight, int footerHeight) {
        int width = panelWidth(area.w());
        int left = anchor.x() - area.x(), right = area.right() - anchor.right();
        int above = anchor.y() - area.y(), below = area.bottom() - anchor.bottom();
        boolean beside = Math.max(left, right) >= width + 2 * PAD;
        int room = (beside ? area.h() : Math.max(above, below)) - 2 * PAD;
        int footer = headerHeight + bodyHeight <= room ? 0 : footerHeight;
        int visible = Math.min(bodyHeight, Math.max(1, room - headerHeight - footer));
        int height = headerHeight + visible + footer;
        int x = beside ? (left > right ? anchor.x() - width - PAD : anchor.right() + PAD)
                : Math.clamp(anchor.x() + (anchor.w() - width) / 2, area.x() + PAD, area.right() - width - PAD);
        int y = beside ? Math.clamp(anchor.y() + (anchor.h() - height) / 2, area.y() + PAD, area.bottom() - height - PAD)
                : above >= below ? anchor.y() - height - PAD : anchor.bottom() + PAD;
        return boxes(x, y, width, headerHeight, visible, footer, bodyHeight);
    }

    public static DraftSkillPreviewLayout create(int screenWidth, int bar, Box anchor,
            int headerHeight, int bodyHeight, int footerHeight) {
        int w = panelWidth(screenWidth);
        int heightRoom = Math.max(3, bar - 2 * PAD);
        // Keep the icon strip and every lock/filter/roster control below it uncovered.
        int minimumBody = Math.min(12, Math.max(1, heightRoom - 2));
        int headerH = Math.min(headerHeight, Math.max(1, heightRoom - minimumBody - 1));
        int footerH = Math.min(footerHeight, Math.max(1, heightRoom - headerH - minimumBody));
        int viewH = Math.max(1, Math.min(bodyHeight, heightRoom - headerH - footerH));
        int h = headerH + viewH + footerH;
        int x = Math.clamp(anchor.x() + anchor.w() / 2 - w / 2, PAD, Math.max(PAD, screenWidth - w - PAD));
        int y = Math.max(PAD, bar - PAD - h);
        return boxes(x, y, w, headerH, viewH, footerH, bodyHeight);
    }

    private static DraftSkillPreviewLayout boxes(int x, int y, int w, int headerH, int viewH, int footerH, int bodyHeight) {
        Box panel = new Box(x, y, w, headerH + viewH + footerH);
        Box header = new Box(x + PAD, y, w - 2 * PAD, headerH);
        Box body = new Box(x + PAD, header.bottom(), w - 2 * PAD, viewH);
        Box footer = new Box(x + PAD, body.bottom(), w - 2 * PAD, footerH);
        return new DraftSkillPreviewLayout(panel, header, body, footer, Math.max(0, bodyHeight - viewH));
    }
}
