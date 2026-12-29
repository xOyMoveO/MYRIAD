package com.myriad.client.gui.polish;

import static com.myriad.client.gui.polish.PolishDraw.*;

import com.myriad.client.gui.polish.ButtonSkin.Face;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Edge details drawn before the caption. The widget supplies its existing, reduced-motion-aware transition. */
final class ButtonAccent {
    private ButtonAccent() {}

    @FunctionalInterface
    interface Fill {
        void fill(int left, int top, int right, int bottom, int color);
    }

    static void draw(GuiGraphicsExtractor g, Face face, int x, int y, int w, int h,
                     boolean enabled, float level, boolean selected, boolean down, boolean focused) {
        if (!selected && !focused && !(enabled && (down || level > .25f))) return;
        paint(g::fill, face, x, y, w, h, enabled, level, selected, down, focused);
    }

    static void paint(Fill g, Face face, int x, int y, int w, int h,
                      boolean enabled, float level, boolean selected, boolean down, boolean focused) {
        if (w < 8 || h < 8) return;
        if (face == Face.ICON) {
            int side = Math.min(w, h);
            x += (w - side) / 2;
            y += (h - side) / 2;
            w = h = side;
        }
        // Leave ten GUI units for the default font. Cards can have a caption right below a portrait.
        int depth = Math.clamp((h - 10) / 2, 1, face == Face.CARD || face == Face.SLOT ? 2 : 4);
        int cx = x + w / 2, bottom = y + h, span = Math.min(w / 6, 18);
        if (enabled && down) {
            // Reverse the light at the lip without moving the caption or the hit target.
            g.fill(cx - span, y, cx + span, y + 1, INK);
            if (depth >= 2 && span >= 2) {
                int gap = Math.max(1, span / 3);
                g.fill(cx - span, y + 1, cx - gap, y + 2, MUTED);
                g.fill(cx + gap, y + 1, cx + span, y + 2, MUTED);
            }
        } else if (enabled && level > .25f && h >= 12) {
            // Learned skills use a resting tint of .22, below the start of the reflection.
            float t = (Math.min(level, 1f) - .25f) / .75f;
            int length = Math.max(1, Math.round(span * t));
            int color = face == Face.DANGER ? GOLD : JADE;
            int top = y + (depth > 1 ? 1 : 0);
            g.fill(cx - length, top, cx + length, top + 1, Math.round(224 * t) << 24 | (color & 0xffffff));
        }

        if (selected) {
            int color = enabled ? GOLD : MUTED;
            if (face == Face.ROW || face == Face.TOGGLE) {
                // Interrupt the atlas rail with a pointer. A scoreboard portrait starts at x + 3.
                int cy = y + h / 2, half = Math.min(4, (h - 2) / 2);
                g.fill(x, cy - half, x + 3, cy + half + 1, INK);
                for (int i = 0; i < 3; i++) {
                    g.fill(x + i, cy - 2 + i, x + i + 1, cy + 3 - i, color);
                }
            } else {
                // The selection notch must fit even on short tabs with descenders.
                g.fill(cx - span, bottom - 1, cx + span, bottom, color);
                if (depth >= 2 && span >= 2) g.fill(cx - 2, bottom - 2, cx + 2, bottom - 1, color);
                if (depth >= 3 && span >= 3) g.fill(cx - 1, bottom - 3, cx + 1, bottom - 2, color);
            }
        }
        if (focused) {
            int inset = Math.min(w / 5, face == Face.PRIMARY ? h * 3 / 4 : h / 2);
            // Focus is visible immediately. Only the last two pixels follow the hover transition.
            int length = Math.clamp(w / 8, 2, 11);
            if (enabled && length >= 6) length -= Math.round(2 * (1 - Math.clamp(level, 0f, 1f)));
            int top = y + (depth >= 3 ? 1 : 0), base = bottom - (top - y);
            for (int side = 0; side < 2; side++) {
                int start = side == 0 ? x + inset : x + w - inset - length;
                int stem = side == 0 ? start : start + length - 1;
                if (depth >= 3) {
                    g.fill(start, top + 1, start + length, top + 2, INK);
                    g.fill(start, base - 2, start + length, base - 1, INK);
                }
                g.fill(start, top, start + length, top + 1, TEXT);
                g.fill(start, base - 1, start + length, base, TEXT);
                if (depth > 1) {
                    g.fill(stem, top + 1, stem + 1, y + depth, TEXT);
                    g.fill(stem, bottom - depth, stem + 1, base - 1, TEXT);
                }
            }
        }
    }
}
