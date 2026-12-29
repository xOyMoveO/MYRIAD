package com.myriad.client.gui.lobby;

import com.myriad.client.gui.astral.Astral;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** A single route through a skill, laid out once per selection. Nodes indicate order, never range or time. */
record SkillDiagram(List<List<FormattedCharSequence>> steps, int width, int height, boolean stacked) {
    static final long DURATION_MS = 2500;
    private static final int HEADER = 15;
    private static final int NODE = 14;

    static String key(String id) { return "archive.myriad.flow." + id; }

    static SkillDiagram layout(Font font, int width, String id) {
        return layoutText(font, width, Language.getInstance().getOrDefault(key(id), ""));
    }

    static SkillDiagram layoutText(Font font, int width, String route) {
        String[] parts = route.split("\\|", -1);
        if (parts.length != 3 || width < 90) return null;
        int cell = width / 3;
        var steps = new ArrayList<List<FormattedCharSequence>>(3);
        int rows = 1;
        for (var part : parts) {
            if (part.isBlank()) return null;
            var lines = font.split(Astral.body(Component.literal(part.strip())), cell - 6);
            rows = Math.max(rows, lines.size());
            steps.add(lines);
        }
        if (width < 200 || rows > 2 && width < 330) {
            steps.clear();
            int height = 14;
            for (var part : parts) {
                var lines = font.split(Astral.body(Component.literal(part.strip())), width - 22);
                steps.add(lines);
                height += lines.size() * 10 + 2;
            }
            return new SkillDiagram(List.copyOf(steps), width, height, true);
        }
        return new SkillDiagram(List.copyOf(steps), cell * 3, HEADER + NODE + rows * 12 + 3, false);
    }

    /** The three beats show causal order only. They are never cast-time measurements or a seek bar. */
    static int activeStep(long elapsed) {
        return elapsed < 0 ? -1 : (int)(Math.min(elapsed, DURATION_MS - 1) * 3 / DURATION_MS);
    }

    static Component caption(long elapsed, boolean paused) {
        if (elapsed < 0) return SkillComparison.t("demoStatic");
        if (elapsed >= DURATION_MS) return SkillComparison.t("demoDone");
        return SkillComparison.t(paused ? "demoPaused" : "demoPlaying", activeStep(elapsed) + 1);
    }

    void draw(GuiGraphicsExtractor g, Font font, long elapsed, boolean paused) {
        int active = activeStep(elapsed);
        Astral.label(g, caption(elapsed, paused), width / 2, 6, width, 1, Astral.JADE);
        if (stacked) {
            drawRows(g, font, active);
            return;
        }
        int cell = width / 3;
        for (int i = 0; i < steps.size(); i++) {
            int x = i * cell, cx = x + cell / 2;
            boolean current = active == i;
            int accent = current ? Astral.GOLD : Astral.JADE;
            g.fill(x + 1, HEADER, x + cell - 1, height - 3, current ? 0xbd314854 : 0xa0163045);
            if (current) g.outline(x + 1, HEADER, cell - 2, height - 3 - HEADER, accent);
            g.fill(cx - 6, HEADER + 1, cx + 6, HEADER + 12, accent);
            g.text(font, Integer.toString(i + 1), cx - 3, HEADER + 3, Astral.INK, false);
            if (i > 0) {
                for (int d = -3; d <= 3; d++) {
                    int tip = x + 2 - Math.abs(d);
                    g.fill(tip - 1, HEADER + 6 + d, tip + 1, HEADER + 7 + d, Astral.WHITE);
                }
            }
            int y = HEADER + NODE;
            for (var line : steps.get(i)) {
                g.text(font, line, cx - font.width(line) / 2, y, current ? Astral.GOLD : Astral.WHITE, false);
                y += 12;
            }
        }
    }

    private void drawRows(GuiGraphicsExtractor g, Font font, int active) {
        int y = 13;
        for (int i = 0; i < steps.size(); i++) {
            var lines = steps.get(i);
            int bottom = y + lines.size() * 10 + 1;
            int accent = i == active ? Astral.GOLD : Astral.JADE;
            g.fill(0, y, width, bottom, i == active ? 0xbd314854 : 0xa0163045);
            g.fill(0, y, 12, bottom, accent);
            if (i == active) g.outline(0, y, width, bottom - y, accent);
            g.text(font, Integer.toString(i + 1), 3, y + 2, Astral.INK, false);
            for (var line : lines) {
                g.text(font, line, 16, y + 2, i == active ? Astral.GOLD : Astral.WHITE, false);
                y += 10;
            }
            y += 2;
        }
    }
}
