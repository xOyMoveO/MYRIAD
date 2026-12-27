package com.myriad.client.hud;

import com.myriad.character.CharacterType;
import com.myriad.client.gui.astral.Astral;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Native pixel trim. All dimensions are in the unscaled combat panel's GUI units. */
final class CombatHudTrim {
    private CombatHudTrim() {}

    // Seven by five inlays, kept as legible rows. Each run is submitted as a single stroke.
    private record Crest(int tint, String... rows) {}
    private static final Map<CharacterType, Crest> CRESTS = Map.ofEntries(
            Map.entry(CharacterType.CENDU,    new Crest(0xFF78F4DE, "....##.", "...#..#", "..#....", ".#..##.", "#.##..#")),
            Map.entry(CharacterType.CHIXIAO,  new Crest(0xFFFFA46F, "#..#..#", ".#.#.#.", ".#####.", "..###..", "...#...")),
            Map.entry(CharacterType.FENJUE,   new Crest(0xFFFF9950, "...#...", "..##.#.", ".##.##.", ".#.###.", "..###..")),
            Map.entry(CharacterType.HANZE,    new Crest(0xFFABECFF, ".#.#.#.", "..###..", "##.#.##", "..###..", ".#.#.#.")),
            Map.entry(CharacterType.HUZUO,    new Crest(0xFFFFB8A0, "###.###", "#.#.###", "###.#.#", ".#..###", ".....#.")),
            Map.entry(CharacterType.JIE,      new Crest(0xFFE2B6FF, "...#...", ".#..##.", "#..#..#", ".##..#.", "...#...")),
            Map.entry(CharacterType.KEHENG,   new Crest(0xFFFFDE98, ".#####.", "..#.#..", "...#...", "..###..", ".#####.")),
            Map.entry(CharacterType.LINGYUAN, new Crest(0xFF93F9F4, "...#...", ".#.#.#.", ".#.#.#.", "..###..", "...#...")),
            Map.entry(CharacterType.LUOXIA,   new Crest(0xFFFFBF81, "....#..", ".#...#.", "#######", ".#...#.", "....#..")),
            Map.entry(CharacterType.QINGLUO,  new Crest(0xFFACF397, "...#...", "#.#.#.#", "##.#.##", ".#####.", "...#...")),
            Map.entry(CharacterType.QINUO,    new Crest(0xFF9DE1FF, "#.....#", "##.#.##", ".#.#.#.", "..###..", "..#.#..")),
            Map.entry(CharacterType.RIVET,    new Crest(0xFFFFCC7B, ".#####.", "##.#.##", ".#####.", "...#...", "...#...")),
            Map.entry(CharacterType.SHUO,     new Crest(0xFFFFEDBA, "..###..", ".##....", ".#...#.", ".##....", "..###..")),
            Map.entry(CharacterType.SULAN,    new Crest(0xFF83E8C9, "....###", "..####.", ".##.#..", "..##...", ".#.....")),
            Map.entry(CharacterType.TIANXING, new Crest(0xFFA2CBFF, "...###.", "..##...", ".#####.", "...##..", "..#....")),
            Map.entry(CharacterType.XUANCHEN, new Crest(0xFFFBE7B0, "#######", ".#...#.", "..###..", "...#...", "..###..")),
            Map.entry(CharacterType.YIKE,     new Crest(0xFFCFACFF, "...#...", "..#.#..", ".#.#.#.", "..#.#..", "...#...")),
            Map.entry(CharacterType.YINGXIAO, new Crest(0xFFD1ABFF, "..##.##", ".##.##.", "##.##..", "#..#...", "..#....")),
            Map.entry(CharacterType.YINZHE,   new Crest(0xFF84FFB5, ".#...#.", "..###..", "##.#.##", ".#####.", "#..#..#")),
            Map.entry(CharacterType.YUNSHENG, new Crest(0xFFFFD9AB, "#.....#", ".##.##.", "..###..", "...#...", "..#.#.."))
    );

    static void portrait(GuiGraphicsExtractor g, CharacterType hero, int x, int y, int size, boolean detailed) {
        var crest = CRESTS.get(hero);
        int tint = crest == null ? Astral.JADE : crest.tint();
        g.fill(x + 4, y, x + size - 4, y + 1, tint);
        if (!detailed || crest == null) return;
        int cx = x + size / 2;
        g.fill(cx - 7, y - 2, cx + 8, y + 3, Astral.INK);
        g.fill(cx - 5, y - 3, cx + 6, y + 4, Astral.INK);
        g.fill(cx - 4, y - 4, cx + 5, y - 3, Astral.GOLD);
        g.fill(cx - 4, y + 4, cx + 5, y + 5, Astral.GOLD);
        for (int row = 0; row < crest.rows().length; row++) {
            String line = crest.rows()[row];
            for (int i = 0; i < line.length();) {
                if (line.charAt(i) == '.') { i++; continue; }
                int start = i++;
                while (i < line.length() && line.charAt(i) == '#') i++;
                g.fill(cx - 3 + start, y - 2 + row, cx - 3 + i, y - 1 + row, tint);
            }
        }
    }

    static void frame(GuiGraphicsExtractor g, int x, int y, int size, boolean ultimate,
                      boolean ready, boolean flash, boolean detailed) {
        int light = flash ? 0xFFFFFDE2 : ready ? 0xFFFFE0A5 : 0xFFC4A56C;
        int shade = flash ? Astral.JADE : ready ? 0xFFC49854 : 0xFF806B49;
        int cut = ultimate && detailed ? 3 : 2;
        bevel(g, x, y, size, cut, light, shade);
        if (ready) g.fill(x + 4, y + 1, x + size - 4, y + 2, flash ? Astral.WHITE : Astral.JADE);
        if (!ultimate) return;
        // One unit of clearance up to the XP track, rank pips and attack slot.
        int rim = flash ? Astral.WHITE : ready ? Astral.GOLD : 0xFF77603D;
        bevel(g, x - 1, y - 1, size + 2, cut + 1, rim, rim);
        if (ready && detailed) {
            int cy = y + size / 2;
            g.fill(x - 1, cy - 2, x + 1, cy + 3, Astral.WHITE);
            g.fill(x + size - 1, cy - 2, x + size + 1, cy + 3, Astral.WHITE);
        }
    }

    private static void bevel(GuiGraphicsExtractor g, int x, int y, int size, int cut, int light, int shade) {
        int r = x + size, b = y + size;
        g.fill(x + cut, y, r - cut, y + 1, light);
        g.fill(x, y + cut, x + 1, b - cut, light);
        g.fill(r - 1, y + cut, r, b - cut, shade);
        g.fill(x + cut, b - 1, r - cut, b, shade);
        for (int i = 1; i < cut; i++) {
            int j = cut - i;
            g.fill(x + i, y + j, x + i + 1, y + j + 1, light);
            g.fill(r - i - 1, y + j, r - i, y + j + 1, light);
            g.fill(x + i, b - j - 1, x + i + 1, b - j, shade);
            g.fill(r - i - 1, b - j - 1, r - i, b - j, shade);
        }
    }

    static void learn(GuiGraphicsExtractor g, int x, int y, boolean learned) {
        g.fill(x - 1, y - 1, x + 6, y + 6, 0xFA081427);
        if (learned) {
            g.fill(x + 2, y, x + 3, y + 5, Astral.GOLD);
            g.fill(x + 1, y + 1, x + 4, y + 2, Astral.GOLD);
            g.fill(x, y + 2, x + 5, y + 3, Astral.GOLD);
        } else {
            g.fill(x + 2, y, x + 3, y + 5, Astral.JADE);
            g.fill(x, y + 2, x + 5, y + 3, Astral.JADE);
        }
    }

    static int badgeTop(int size) {
        return size / 2 - (size < 23 ? 3 : 4);
    }

    /** Keep the centre readable between a charge count and the key cap even at 21 GUI units. */
    static void badge(GuiGraphicsExtractor g, Font font, String text, int x, int y, int size, int color) {
        int width = font.width(text);
        float scale = Math.min(size < 23 ? .75F : 1F, (size - 4F) / Math.max(1, width));
        int cy = y + size / 2, top = badgeTop(size);
        g.fill(x + 1, y + top, x + size - 1, y + size - top, 0xDF041022);
        g.pose().pushMatrix().translate(x + size * .5F, cy).scale(scale);
        g.text(font, text, -width / 2, -4, color, false);
        g.pose().popMatrix();
    }
}
