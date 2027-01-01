package com.myriad.client.gui.choice;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.hud.SkillHoverDetails;
import com.myriad.client.hud.SkillTextFormatter;
import com.myriad.client.hud.SkillTooltipDescriptions;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/**
 * Reusable scrollable rich-text layout for inline skill, attribute, and tactical supply details.
 * Mirrors the visual hierarchy of {@link SkillHoverCard} directly inside panels without popups.
 */
public final class StructuredDetailView {
    private static final int STRIP_BG = 0xAA0D1E2B;
    private static final int STRIP_EDGE = 0x556D9AA4;
    private static final int COST_BG = 0xAD0D222E;
    private static final int CAUTION_BG = 0x522E1E0F;
    private static final int CARD_BG = 0x990B1A28;
    private static final int ACTIVE_BG = 0xB811313D;

    private record Rect(int x, int y, int w, int h, int color) {}
    private record TextRow(int x, int y, FormattedCharSequence text) {}

    private final Font font;
    private final int width;
    private final List<Rect> rects = new ArrayList<>();
    private final List<TextRow> rows = new ArrayList<>();
    private int cursorY;

    public StructuredDetailView(Font font, int width) {
        this.font = font;
        this.width = Math.max(48, width);
    }

    public int totalHeight() { return cursorY; }

    public void gap(int pixels) { cursorY += pixels; }

    public void divider(int color) {
        rects.add(new Rect(0, cursorY, width, 1, color));
        cursorY += 4;
    }

    public void sectionTitle(String label, int color) {
        if (cursorY > 0) cursorY += 3;
        rects.add(new Rect(0, cursorY + 1, 2, 7, color));
        addComponent(Component.literal(label).withStyle(Style.EMPTY.withColor(color).withBold(true)), 6, width - 6, 1);
        cursorY += 1;
    }

    /** Highlighted key/value banner box with left accent bar (e.g. resource costs, stat delta, belt tip). */
    public void banner(Component content, int accentColor, int bgColor) {
        int top = cursorY;
        cursorY += 3;
        addComponent(content, 6, width - 8, 1);
        int h = cursorY - top + 2;
        rects.add(new Rect(0, top, width, h, bgColor));
        rects.add(new Rect(0, top, 2, h, accentColor));
        cursorY = top + h + 4;
    }

    /** Highlighted gain/comparison strip (e.g. "当前 120 → 下一点 135"). */
    public void gainStrip(String caption, String from, String to, String rightBadge, int accentColor) {
        int top = cursorY;
        cursorY += 3;
        var comp = Component.literal(caption + " ").withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED))
                .append(Component.literal(from).withStyle(Style.EMPTY.withColor(SkillTextFormatter.BASE_TEXT)))
                .append(Component.literal("  →  ").withStyle(Style.EMPTY.withColor(accentColor)))
                .append(Component.literal(to).withStyle(Style.EMPTY.withColor(SkillTextFormatter.NUMBER).withBold(true)));
        addComponent(comp, 6, width - 8, 1);
        if (rightBadge != null && !rightBadge.isBlank()) {
            addComponent(SkillTextFormatter.format(rightBadge, Astral.GOLD), 6, width - 8, 1);
        }
        int h = cursorY - top + 2;
        rects.add(new Rect(0, top, width, h, COST_BG));
        rects.add(new Rect(0, top, 2, h, accentColor));
        rects.add(new Rect(0, top, width, 1, STRIP_EDGE));
        rects.add(new Rect(0, top + h - 1, width, 1, STRIP_EDGE));
        cursorY = top + h + 5;
    }

    /** Semantically formatted paragraph or bulleted clause list. */
    public void formattedParagraph(String text, int baseColor, boolean bulletMulti) {
        if (text == null || text.isBlank()) return;
        var clauses = bulletMulti ? SkillTextFormatter.splitClauses(text) : List.of(text.trim());
        if (clauses.size() <= 1) {
            addFormatted(clauses.getFirst(), 0, width, baseColor);
        } else {
            for (int i = 0; i < clauses.size(); i++) {
                if (i > 0) cursorY += 2;
                addBulleted("▸", Astral.GOLD, clauses.get(i), 0, width, 8, baseColor);
            }
        }
        cursorY += 3;
    }

    /** Tinted caution/limit callout box with amber bar. */
    public void cautionBox(String header, String body) {
        if (body == null || body.isBlank()) return;
        int top = cursorY;
        cursorY += 3;
        if (header != null && !header.isBlank()) {
            addComponent(Component.literal(header).withStyle(Style.EMPTY.withColor(SkillTextFormatter.CAUTION).withBold(true)),
                    6, width - 8, 1);
        }
        var clauses = SkillTextFormatter.splitClauses(body);
        if (clauses.size() <= 1) {
            addFormatted(body, 6, width - 8, SkillTextFormatter.CAUTION_TEXT);
        } else {
            for (int i = 0; i < clauses.size(); i++) {
                if (i > 0) cursorY += 1;
                addBulleted("·", SkillTextFormatter.CAUTION, clauses.get(i), 6, width - 8, 7, SkillTextFormatter.CAUTION_TEXT);
            }
        }
        int h = cursorY - top + 2;
        rects.add(new Rect(0, top, width, h, CAUTION_BG));
        rects.add(new Rect(0, top, 2, h, SkillTextFormatter.CAUTION));
        cursorY = top + h + 4;
    }

    /** Tinted sub-card with bold title, optional tag, and semantically formatted body (e.g. specialization branch). */
    public void card(String title, String badge, String body, boolean active, int accentColor) {
        int top = cursorY;
        cursorY += 3;
        var head = Component.literal(title).withStyle(Style.EMPTY.withColor(active ? LobbyTheme.GOLD : Astral.WHITE).withBold(true));
        if (badge != null && !badge.isBlank()) {
            head.append(Component.literal("  ·  " + badge).withStyle(Style.EMPTY.withColor(active ? Astral.JADE : SkillTextFormatter.MUTED).withBold(false)));
        }
        addComponent(head, 6, width - 8, 1);
        if (body != null && !body.isBlank()) {
            cursorY += 1;
            addFormatted(body, 6, width - 8, SkillTextFormatter.SUBTLE_TEXT);
        }
        int h = cursorY - top + 2;
        rects.add(new Rect(0, top, width, h, active ? ACTIVE_BG : CARD_BG));
        rects.add(new Rect(0, top, 2, h, active ? accentColor : 0xFF5A7890));
        rects.add(new Rect(0, top, width, 1, active ? 0x88E8C17A : 0x337EC5DF));
        rects.add(new Rect(0, top + h - 1, width, 1, 0x3346647A));
        cursorY = top + h + 4;
    }

    /** Populate the full structured skill layout (same sections & color coding as SkillHoverCard). */
    public void addSkillDetails(SkillHoverDetails info, String nextRankHeader, List<String> nextRankLines) {
        // 1. Group & Rank meta bar
        int rankColor = info.locked() ? SkillTextFormatter.CAUTION
                : (info.rank().contains("已满") || info.rank().contains("Max")) ? LobbyTheme.GOLD : Astral.JADE;
        var meta = Component.literal(info.group()).withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED))
                .append(Component.literal("  ·  ").withStyle(Style.EMPTY.withColor(0xFF5D7688)))
                .append(Component.literal(info.rank()).withStyle(Style.EMPTY.withColor(rankColor).withBold(true)));
        addComponent(meta, 0, width, 1);
        cursorY += 3;

        // 2. Resource bar
        if (!info.costs().isBlank()) {
            banner(SkillTextFormatter.formatCostLine(info.costs()), SkillTextFormatter.MANA, COST_BG);
        }

        // 3. Core summary
        formattedParagraph(info.summary(), SkillTextFormatter.BASE_TEXT, true);

        // 4. Typed metrics & scaling strip
        var entries = info.metricEntries();
        if (!entries.isEmpty()) {
            int panelTop = cursorY;
            int rectMark = rects.size();
            cursorY += 3;
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) cursorY += 2;
                var entry = entries.get(i);
                int rowStart = cursorY;
                addMetric(entry.primary(), entry.secondary(), 6, width - 8, metricBaseColor(entry.kind()));
                rects.add(new Rect(2, rowStart + 1, 2, Math.max(6, cursorY - rowStart - 2), metricAccent(entry.kind())));
            }
            if (info.hasDamage()) {
                cursorY += 2;
                addComponent(Component.translatable("screen.myriad.hover.pre_mitigation_note")
                        .withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)), 6, width - 8, 1);
            }
            int h = cursorY - panelTop + 2;
            rects.add(rectMark, new Rect(0, panelTop, width, h, STRIP_BG));
            rects.add(rectMark + 1, new Rect(0, panelTop, width, 1, STRIP_EDGE));
            rects.add(rectMark + 2, new Rect(0, panelTop + h - 1, width, 1, STRIP_EDGE));
            cursorY = panelTop + h + 5;
        }

        // 5. Limits & caveats
        if (!info.condition().isBlank()) {
            cautionBox(Component.translatable("screen.myriad.hover.limit_header").getString(), info.condition());
        }

        // 6. Base form note
        if (!info.usual().isBlank()) {
            divider(0x44809C9A);
            addComponent(Component.translatable("screen.myriad.hover.base_form_header")
                    .withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED).withBold(true)), 0, width, 1);
            addFormatted(info.usual(), 0, width, SkillTextFormatter.SUBTLE_TEXT);
            cursorY += 3;
        }

        // 7. Next rank upgrade preview
        if (nextRankHeader != null && nextRankLines != null && !nextRankLines.isEmpty()) {
            divider(0x5551E6DA);
            sectionTitle(nextRankHeader, Astral.JADE);
            for (String line : nextRankLines) {
                if (line == null || line.isBlank()) continue;
                addBulleted("·", Astral.JADE, line, 2, width - 4, 7, SkillTextFormatter.SUBTLE_TEXT);
                cursorY += 1;
            }
        }
    }

    /** Render inside a clipped viewport with scroll offset in pixels and return maxScrollPx. */
    public int render(GuiGraphicsExtractor g, int x, int y, int viewW, int viewH, int scrollPx) {
        int maxScroll = Math.max(0, cursorY - viewH);
        int clamped = Math.clamp(scrollPx, 0, maxScroll);
        g.enableScissor(x, y, x + viewW, y + Math.max(1, viewH));
        for (var r : rects) {
            int ry = y + r.y - clamped;
            if (ry + r.h <= y || ry >= y + viewH) continue;
            g.fill(x + r.x, ry, x + r.x + r.w, ry + r.h, r.color);
        }
        for (var row : rows) {
            int ry = y + row.y - clamped;
            if (ry < y || ry + font.lineHeight > y + viewH) continue;
            g.text(font, row.text, x + row.x, ry, 0xFFFFFFFF);
        }
        g.disableScissor();
        if (maxScroll > 0) {
            LobbyTheme.scrollbar(g, x + viewW - 3, y, viewH, clamped, maxScroll, viewH);
            if (clamped < maxScroll) {
                int right = x + viewW - 3;
                g.fill(right - 2, y + viewH - 3, right + 3, y + viewH - 2, Astral.JADE);
                g.fill(right - 1, y + viewH - 2, right + 2, y + viewH - 1, Astral.JADE);
            }
        }
        return maxScroll;
    }

    private void addComponent(Component comp, int x, int maxW, int leading) {
        for (var line : font.split(comp, Math.max(16, maxW))) {
            rows.add(new TextRow(x, cursorY, line));
            cursorY += font.lineHeight + leading;
        }
    }

    private void addFormatted(String text, int x, int maxW, int baseColor) {
        for (var line : SkillTextFormatter.wrapFormatted(font, text, Math.max(16, maxW), baseColor)) {
            rows.add(new TextRow(x, cursorY, line));
            cursorY += font.lineHeight + 1;
        }
    }

    private void addBulleted(String glyph, int glyphColor, String text, int x, int maxW, int indent, int baseColor) {
        var wrapped = SkillTextFormatter.wrapFormatted(font, text, Math.max(16, maxW - indent), baseColor);
        for (int i = 0; i < wrapped.size(); i++) {
            if (i == 0) {
                rows.add(new TextRow(x, cursorY, Component.literal(glyph).withStyle(Style.EMPTY.withColor(glyphColor)).getVisualOrderText()));
            }
            rows.add(new TextRow(x + indent, cursorY, wrapped.get(i)));
            cursorY += font.lineHeight + 1;
        }
    }

    private void addMetric(String primary, String secondary, int x, int maxW, int baseColor) {
        if (secondary == null || secondary.isEmpty()) {
            addFormatted(primary, x, maxW, baseColor);
            return;
        }
        if (font.width(primary + secondary) <= maxW) {
            rows.add(new TextRow(x, cursorY, SkillTextFormatter.formatWithMutedTail(primary, secondary, baseColor).getVisualOrderText()));
            cursorY += font.lineHeight + 1;
            return;
        }
        addFormatted(primary, x, maxW, baseColor);
        String cleanTail = secondary.replaceFirst("^\\s*·\\s*", "");
        for (String line : SkillTextFormatter.wrapPlain(font, cleanTail, Math.max(16, maxW - 4))) {
            rows.add(new TextRow(x + 4, cursorY, Component.literal(line).withStyle(Style.EMPTY.withColor(SkillTextFormatter.MUTED)).getVisualOrderText()));
            cursorY += font.lineHeight + 1;
        }
    }

    public static int metricAccent(SkillTooltipDescriptions.MetricKind kind) {
        return switch (kind) {
            case PHYSICAL -> SkillTextFormatter.PHYSICAL;
            case MAGIC -> SkillTextFormatter.MAGIC;
            case TRUE -> SkillTextFormatter.TRUE_DMG;
            case HEAL -> SkillTextFormatter.HEAL;
            case SHIELD -> SkillTextFormatter.SHIELD;
            case TOTAL -> SkillChoiceTheme.GOLD_BRIGHT;
            case STAT -> SkillTextFormatter.STAT_ACCENT;
        };
    }

    public static int metricBaseColor(SkillTooltipDescriptions.MetricKind kind) {
        return switch (kind) {
            case PHYSICAL -> 0xFFFFD8C0;
            case MAGIC -> 0xFFCDE7FF;
            case TRUE -> SkillTextFormatter.TRUE_DMG;
            case HEAL -> 0xFFC5F5D6;
            case SHIELD -> 0xFFC6F3F8;
            case TOTAL -> SkillChoiceTheme.GOLD_BRIGHT;
            case STAT -> SkillTextFormatter.BASE_TEXT;
        };
    }
}
