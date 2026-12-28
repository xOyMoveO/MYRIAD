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
record SkillDiagram(List<List<FormattedCharSequence>> steps, int cell, int height) {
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
        return new SkillDiagram(List.copyOf(steps), cell, 17 + rows * 12);
    }

    void draw(GuiGraphicsExtractor g, Font font) {
        draw(g,font,-1);
    }
    void draw(GuiGraphicsExtractor g, Font font, double phase) {
        int end = cell * 3;
        g.fillGradient(0, 1, end, height - 3, 0x5B123F54, 0x37153856);
        g.fill(cell / 2, 6, end - cell / 2, 7, 0xFF6498AA);
        if (phase>=0) {
            int cx=cell/2+(int)Math.round(phase*2*cell);
            g.fill(cell/2,5,cx+1,8,0xc67bfadf);
            g.outline(cx-5,1,11,11,Astral.GOLD);
        }
        for (int i = 0; i < steps.size(); i++) {
            int cx = i * cell + cell / 2;
            int color = i == 2 ? Astral.GOLD : Astral.JADE;
            for (int d = -3; d <= 3; d++) {
                int r = 3 - Math.abs(d);
                g.fill(cx - r, 6 + d, cx + r + 1, 7 + d, color);
                if (i > 0) g.fill(i * cell + r - 1, 6 + d, i * cell + r + 1, 7 + d, Astral.WHITE);
            }
            g.fill(cx - 1, 5, cx + 2, 8, Astral.INK);
            int y = 13;
            for (var line : steps.get(i)) {
                g.text(font, line, cx - font.width(line) / 2, y, i == 2 ? Astral.GOLD : Astral.WHITE, false);
                y += 12;
            }
        }
    }
}
