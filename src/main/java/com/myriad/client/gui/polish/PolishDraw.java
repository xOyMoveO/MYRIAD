package com.myriad.client.gui.polish;

import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.mixin.client.GuiGraphicsExtractorAccessor;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** GUI units. Preserve the active language's font and reserve space for the full final value. */
public final class PolishDraw {
    public static final int INK = 0xff071526, PANEL = 0xff08162a, RAISED = 0xff142e46;
    public static final int TEXT = 0xfffff8e6, MUTED = 0xffa6c1d5, JADE = 0xff76f9e2;
    public static final int GOLD = 0xfff1d69e, DANGER = 0xffffa595, VIOLET = 0xffcdadff;
    public static final int EDGE = 0xffa79168, RULE = 0x607296a9;
    public static final int GAP = 4, PAD = 8;

    private PolishDraw() {}

    private static boolean contrast() {
        var owner = Minecraft.getInstance().gui.screen();
        return owner instanceof com.myriad.client.gui.ClientOptionsScreen settings ? settings.contrast()
                : owner instanceof PanelScreen && com.myriad.client.state.ClientPreferences.Option.HIGH_CONTRAST.on();
    }

    public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        boolean contrast = contrast();
        if (contrast) g.fill(x, y, x + w, y + h, 0xff031021);
        else g.fillGradient(x, y, x + w, y + h, 0xed142e46, 0xf508162a);
        g.outline(x, y, w, h, contrast ? GOLD : 0xbbae9667);
        if (Math.min(w, h) < 12) return;
        g.outline(x + 2, y + 2, w - 4, h - 4, 0x426896b9);
        int d = Math.clamp(Math.min(w, h) / 12, 4, 14);
        g.fill(x, y, x + d, y + 1, GOLD);
        g.fill(x, y + 1, x + 1, y + d, GOLD);
        g.fill(x + w - d, y + h - 1, x + w, y + h, GOLD);
        g.fill(x + w - 1, y + h - d, x + w, y + h - 1, GOLD);
    }

    /** The owning screen registers only the top layer's widgets and restores focus on dismissal. */
    public static void dialog(GuiGraphicsExtractor g, int screenW, int screenH, int x, int y, int w, int h,
                              Component title, long openedAtMs) {
        ((GuiGraphicsExtractorAccessor) g).myriad$setDeferredTooltip(null);
        g.nextStratum();
        int alpha = Math.round(0xa0 * PolishMotion.DIALOG.progress(openedAtMs));
        g.fill(0, 0, screenW, screenH, alpha << 24 | 0x030c19);
        panel(g, x, y, w, h);
        if (w > 2 * PAD && h >= 24) {
            text(g, title, x + PAD, y + PAD, w - 2 * PAD, GOLD);
            g.fill(x + PAD, y + 21, x + w - PAD, y + 22, RULE);
        }
    }

    /** Caller supplies the authorized text and remaining fraction, or NaN when no deadline exists. */
    public static void notice(GuiGraphicsExtractor g, int x, int y, int w, int h, Component title,
                              Component body, double remaining, int accent) {
        panel(g, x, y, w, h);
        if (w <= 2 * PAD || h < 24) return;
        g.fill(x, y + GAP, x + 2, y + h - GAP, accent);
        text(g, title, x + PAD, y + PAD, w - 2 * PAD, accent);
        boolean timed = Double.isFinite(remaining);
        wrapped(g, body, x + PAD, y + 21, w - 2 * PAD, h - (timed ? 35 : 25), TEXT);
        if (timed && h >= 32) progress(g, x + PAD, y + h - 10, w - 2 * PAD, 3, remaining, accent);
    }

    public static void text(GuiGraphicsExtractor g, Component message, int x, int y, int maxWidth, int color) {
        if (maxWidth <= 0) return;
        var font = Minecraft.getInstance().font;
        g.text(font, fit(font, message, maxWidth), x, y, color == MUTED && contrast() ? TEXT : color, false);
    }

    public static Component fit(Font font, Component message, int width) {
        if (width < 1) return Component.empty();
        if (font.width(message) <= width) return message;
        int room = width - font.width("…");
        return room < 0 ? Component.empty() : Component.literal(font.plainSubstrByWidth(message.getString(), room) + "…");
    }

    /** Returns the total content height so owners can expose a scroll range or an expanded view. */
    public static int wrapped(GuiGraphicsExtractor g, Component message, int x, int y, int w, int h, int color) {
        if (w <= 0) return 0;
        var font = Minecraft.getInstance().font;
        var owner = Minecraft.getInstance().gui.screen();
        float scale = owner instanceof PanelScreen && !(owner instanceof com.myriad.client.gui.ClientOptionsScreen)
                ? com.myriad.client.state.ClientPreferences.Option.TEXT_SCALE.value() / 100f : 1f;
        int stride = font.lineHeight + 3;
        int foreground = color == MUTED && contrast() ? TEXT : color;
        // Retain all previously visible lines in fixed-height notices, with CJK Kinsoku line breaks.
        var lines = SkillTextFormatter.wrapComponent(font, message, Math.max(1, (int) (w / scale)), foreground);
        if (scale > 1 && (lines.size() * stride - 3) * scale > h) {
            scale = 1;
            lines = SkillTextFormatter.wrapComponent(font, message, w, foreground);
        }
        if (scale != 1) g.pose().pushMatrix().translate(x, y).scale(scale, scale).translate(-x, -y);
        for (int i = 0; i < lines.size() && (i * stride + font.lineHeight) * scale <= h; i++) {
            g.text(font, lines.get(i), x, y + i * stride, foreground, false);
        }
        if (scale != 1) g.pose().popMatrix();
        return Math.round(lines.size() * stride * scale);
    }

    /** Columns use the same measured widths for headers and data. Align numeric columns to the right. */
    public static void tableRow(GuiGraphicsExtractor g, int x, int y, int h, List<? extends Component> cells,
                                int[] widths, int numericFrom, boolean header) {
        if (cells.size() != widths.length) throw new IllegalArgumentException("Mismatched columns");
        var font = Minecraft.getInstance().font;
        if (h < font.lineHeight + 2) return;
        int cursor = x;
        for (int i = 0; i < widths.length; i++) {
            int span = Math.max(widths[i], 0);
            boolean right = i >= numericFrom;
            var cell = fit(font, cells.get(i), span - 2 * GAP);
            int left = right ? cursor + span - GAP - font.width(cell) : cursor + GAP;
            g.text(font, cell, left, y + (h - font.lineHeight) / 2, header ? GOLD : right ? TEXT : MUTED, false);
            cursor += span;
        }
        if (cursor > x) g.fill(x, y + h - 1, cursor, y + h, header ? EDGE : RULE);
    }

    static int extent(double fraction, int size) {
        return Double.isFinite(fraction) ? (int) Math.round(Math.clamp(fraction, 0, 1) * Math.max(0, size)) : 0;
    }

    static void horizontal(GuiGraphicsExtractor g, int x, int y, int w, int h, int start, int end) {
        g.pose().pushMatrix().translate(x, y + h).rotate(-(float) Math.PI / 2);
        g.fillGradient(0, 0, h, w, start, end);
        g.pose().popMatrix();
    }

    public static void progress(GuiGraphicsExtractor g, int x, int y, int w, int h, double fraction, int color) {
        if (w <= 0 || h <= 0 || !Double.isFinite(fraction)) return;
        g.fill(x, y, x + w, y + h, 0xff274056);
        int filled = extent(fraction, w);
        if (filled > 0) horizontal(g, x, y, filled, h, shade(color), color);
    }

    /** Missing samples leave gaps. Bucket to one peak per column when there are more samples than pixels. */
    public static void bars(GuiGraphicsExtractor g, int x, int y, int w, int h, double[] fractions, int color) {
        if (w <= 0 || h <= 0 || fractions.length == 0) return;
        int count = Math.min(w, fractions.length);
        int gap = w / count >= 3 ? 1 : 0;
        for (int i = 0; i < count; i++) {
            int left = x + i * w / count, right = x + (i + 1) * w / count - gap;
            int start = (int) ((long) i * fractions.length / count);
            int end = (int) ((long) (i + 1) * fractions.length / count);
            int height = 0;
            for (int j = start; j < end; j++) height = Math.max(height, extent(fractions[j], h));
            if (height > 0) g.fillGradient(left, y + h - height, right, y + h, color, shade(color));
        }
    }

    private static int shade(int color) {
        return color == JADE ? 0xff129998 : (color & 0xff000000) | ((color & 0xfefefe) >>> 1);
    }

    static void diamond(GuiGraphicsExtractor g, int cx, int cy, int color, boolean solid) {
        g.pose().pushMatrix().translate(cx, cy).rotate((float) Math.PI / 4);
        if (solid) g.fill(-2, -2, 2, 2, color);
        else g.outline(-2, -2, 4, 4, color);
        g.pose().popMatrix();
    }
}
