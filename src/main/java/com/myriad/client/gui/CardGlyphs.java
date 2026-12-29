package com.myriad.client.gui;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;

/**
 * Local PNG writer. Use the game's default ASCII sheet and Unicode glyphs, without
 * shipping a font, grabbing a framebuffer or accessing render-thread objects on the worker.
 * Keep only the glyphs present in this particular sanitized card.
 */
final class CardGlyphs {
    private record Glyph(int[] rows, int width, int advance) {}
    private final Map<Integer, Glyph> glyphs = new HashMap<>();
    private static final Glyph MISSING = new Glyph(new int[]{255,129,129,129,129,129,129,255}, 8, 9);

    CardGlyphs(ResourceProvider resources, boolean uniform, String content) throws IOException {
        Set<Integer> needed = new HashSet<>();
        (content + "…").codePoints().forEach(needed::add);
        glyphs.put(32, new Glyph(new int[8], 0, 4));
        if (!uniform) {
            try (var in = resources.open(Identifier.parse("minecraft:textures/font/ascii.png"))) {
                var sheet = ImageIO.read(in);
                if (sheet != null && sheet.getWidth() == 128 && sheet.getHeight() == 128) {
                    for (int cp : needed) if (cp >= 33 && cp < 127) {
                        int[] rows = new int[8];
                        int width = 0;
                        for (int y = 0; y < 8; ++y) for (int x = 0; x < 8; ++x) {
                            if (sheet.getRGB((cp % 16)*8+x, (cp / 16)*8+y) >>> 24 != 0) {
                                rows[y] |= 128 >> x;
                                width = Math.max(x+1, width);
                            }
                        }
                        if (width != 0) glyphs.put(cp, new Glyph(rows, 8, width+1));
                    }
                }
            } catch (IOException ignored) {
                // The Unicode source also contains Latin letters.
            }
        }
        needed.removeAll(glyphs.keySet());
        try (var in = new ZipInputStream(resources.open(Identifier.parse("minecraft:font/unifont.zip")))) {
            for (var zip = in.getNextEntry(); zip != null && !needed.isEmpty(); zip = in.getNextEntry()) {
                if (!zip.getName().endsWith(".hex")) continue;
                var lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII));
                for (String line; !needed.isEmpty() && (line = lines.readLine()) != null;) {
                    int split = line.indexOf(':');
                    if (split < 4 || split > 6) continue;
                    int cp = Integer.parseInt(line, 0, split, 16);
                    if (!needed.remove(cp)) continue;
                    int stride = (line.length()-split-1)/16;
                    if (stride < 2 || stride > 8) continue;
                    int[] rows = new int[16];
                    for (int i = 0; i < rows.length; i++) {
                        int from = split+1+i*stride;
                        rows[i] = Integer.parseUnsignedInt(line, from, from+stride, 16);
                    }
                    glyphs.put(cp, new Glyph(rows, stride*4, stride*2+1));
                }
            }
        }
    }

    void line(Graphics2D g, String text, int x, int top, int width, int size, Color color) {
        if (text.isBlank()) return;
        var run = text.codePoints().mapToObj(cp -> glyphs.getOrDefault(cp, MISSING)).toList();
        int total = run.stream().mapToInt(Glyph::advance).sum();
        double scale = Math.max(size / 18.0, Math.min(size / 8.0, (width-1.0)/total));
        boolean overflow = total * scale > width;
        g.setColor(color);
        double pen = x;
        for (int i = 0; i < run.size(); ++i) {
            var glyph = run.get(i);
            boolean truncate = overflow && pen + (glyph.advance + (i+1 < run.size() ? 9 : 0)) * scale > x + width;
            if (truncate) glyph = glyphs.getOrDefault(0x2026, MISSING);
            double step = scale * 8 / glyph.rows.length;
            for (int y = 0; y < glyph.rows.length; y++) {
                int pixels = glyph.rows[y];
                for (int col = 0; col < glyph.width; col++) {
                    if ((pixels & (1 << (glyph.width-1-col))) != 0) {
                        int left = (int)Math.round(pen+col*step), yy = (int)Math.round(top+y*step);
                        g.fillRect(left, yy, (int)Math.round(pen+(col+1)*step)-left,
                                (int)Math.round(top+(y+1)*step)-yy);
                    }
                }
            }
            if (truncate) break;
            pen += glyph.advance * scale;
        }
    }
}
