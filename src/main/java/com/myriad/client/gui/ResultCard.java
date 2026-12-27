package com.myriad.client.gui;

import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;

/** Strict allow-list: this renderer never receives an account, roster, server, chat or grade. */
record ResultCard(String role, String hero, String result, String map, String time,
                  String kda, String honor, String contribution) {
    private static final Color GOLD = new Color(0xf2d39c);
    private static final Color JADE = new Color(0x82eee0);
    private static final Color WHITE = new Color(0xf5f1e5);

    CompletableFuture<Path> save(Path game, boolean portrait) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                var root = Files.createDirectories(game.resolve("myriad/exports"));
                var image = render(portrait);
                var path = Files.createTempFile(root, "myriad-", ".png");
                try {
                    if (!ImageIO.write(image, "png", path.toFile())) throw new IOException("PNG unsupported");
                } catch (IOException failure) { Files.deleteIfExists(path); throw failure; }
                return path;
            } catch (Exception ex) { throw new IllegalStateException("Could not export result image", ex); }
        });
    }

    BufferedImage render(boolean portrait) throws Exception {
        int width = portrait ? 900 : 1600, height = portrait ? 1600 : 900;
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setPaint(new GradientPaint(0, 0, new Color(0x163957), width, height, new Color(0x040c1f)));
            g.fillRect(0,0,width,height);
            int art = portrait ? 900 : 790;
            if (role.matches("[a-z0-9_]+")) {
                String resource = "tianxing".equals(role) ? "astral/thunder" : "sprites/portraits/" + role;
                try (var stream = ResultCard.class.getResourceAsStream("/assets/myriad/textures/gui/" + resource + ".png")) {
                    if (stream != null) {
                        var texture = ImageIO.read(stream);
                        int sourceHeight = texture.getHeight();
                        int sourceWidth = Math.min(texture.getWidth(), sourceHeight * art / 900);
                        int from = Math.clamp(Math.round(texture.getWidth()*.46f)-sourceWidth/2,
                                0, texture.getWidth()-sourceWidth);
                        g.drawImage(texture, 0, 0, art, 900, from, 0, from+sourceWidth, sourceHeight, null);
                    }
                }
            }
            Color ink = new Color(0x061227), clear = new Color(0x00061227, true);
            if (portrait) g.setPaint(new GradientPaint(0, 500, clear, 0, 900, ink));
            else g.setPaint(new GradientPaint(500, 0, clear, 790, 0, ink));
            g.fillRect(0, 0, width, height);
            g.setColor(GOLD);
            g.drawRect(25, 25, width-50, height-50);
            g.drawRect(32, 32, width-64, height-64);
            Font body, heading;
            try (var a = ResultCard.class.getResourceAsStream("/assets/myriad/font/astral_body.ttf");
                 var b = ResultCard.class.getResourceAsStream("/assets/myriad/font/astral_heading.ttf")) {
                body = a == null ? new Font("SansSerif", 0, 1) : Font.createFont(Font.TRUETYPE_FONT, a);
                heading = b == null ? body : Font.createFont(Font.TRUETYPE_FONT, b);
            }
            int x = portrait ? 75 : 820, y = portrait ? 850 : 150, w = width-x-70;
            draw(g, body, "M Y R I A D    /    " + map + "     " + time, x, y, w, 32, JADE);
            draw(g, heading, result + "   " + hero, x, y+157, w, 108, GOLD);
            g.setColor(GOLD); g.drawLine(x, y+214, width-75, y+214);
            draw(g, body, "K / D / A", x, y+284, w, 28, JADE);
            draw(g, body, kda, x, y+390, w, 86, WHITE);
            draw(g, body, honor, x, y+500, w, 45, GOLD);
            draw(g, body, contribution, x, y+605, w, 34, WHITE);
            return image;
        } finally { g.dispose(); }
    }
    private static void draw(Graphics2D g, Font font, String text, int x, int y, int w, int size, Color color) {
        Font base = font.canDisplayUpTo(text) < 0 ? font : new Font("SansSerif", 0, 1);
        int needed = g.getFontMetrics(base.deriveFont((float)size)).stringWidth(text);
        g.setFont(base.deriveFont(size * Math.min(1f, w/(float)Math.max(1, needed))));
        g.setColor(color);
        g.drawString(text, x, y);
    }
}
