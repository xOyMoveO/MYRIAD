package com.myriad.client.gui;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.server.packs.resources.ResourceProvider;

/** Only the selected public fields reach the worker. Never pass it the original report or a screenshot. */
record ResultCard(Format format, int edge, String result, String match, String allies, String opponents, List<Row> rows) {
    enum Format {
        TEAM("landscape"), PLAYER("portrait"), HONORS("square");
        final String label;
        Format(String key) { label = key; }
    }
    record Row(String role, String hero, String name, String kda, String awards, String stats, boolean ally) {}

    ResultCard {
        rows = List.copyOf(rows);
        if (rows.isEmpty() || rows.size()>10 || edge!=1920 && edge!=3840) throw new IllegalArgumentException();
    }

    private static final Color GOLD = new Color(0xf2d39c), JADE = new Color(0x82eee0);
    private static final Color WHITE = new Color(0xf5f1e5), ROSE = new Color(0xffae9f);
    private static final Color INK = new Color(0x061227), CLEAR = new Color(0x00061227, true);

    static Path save(Path game, BufferedImage preview) throws IOException {
        var root = Files.createDirectories(game.resolve("myriad/exports"));
        var path = Files.createTempFile(root, "myriad-", ".png");
        try {
            if (!ImageIO.write(preview, "png", path.toFile())) throw new IOException("PNG unsupported");
        } catch (IOException | RuntimeException failure) {
            Files.deleteIfExists(path);
            throw failure;
        }
        return path;
    }

    BufferedImage render(ResourceProvider resources, boolean uniform) throws IOException {
        int w = format == Format.TEAM ? 1600 : 900;
        int h = format == Format.PLAYER ? 1600 : 900;
        var image = new BufferedImage(w*edge/Math.max(w,h), h*edge/Math.max(w,h), BufferedImage.TYPE_INT_RGB);
        var font = new CardGlyphs(resources, uniform, "MYRIAD  · / KDA " + result + match + allies + opponents + rows);
        var g = image.createGraphics();
        try {
            double scale = (double)edge/Math.max(w,h);
            g.scale(scale, scale);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setPaint(new GradientPaint(0, 0, new Color(0x163957), w, h, INK));
            g.fillRect(0,0,w,h);
            if (format == Format.TEAM) team(g, font);
            else individual(g, font, rows.getFirst(), h);
            g.setColor(GOLD);
            g.drawRect(25, 25, w-50, h-50);
            g.drawRect(32, 32, w-64, h-64);
            for (int x : new int[]{29,w-29}) for (int y : new int[]{29,h-29}) {
                g.fillPolygon(new int[]{x-9,x,x+9,x},new int[]{y,y-9,y,y+9},4);
            }
            return image;
        } finally { g.dispose(); }
    }

    private void team(Graphics2D g, CardGlyphs f) {
        f.line(g, "M Y R I A D", 72, 70, 470, 38, GOLD);
        f.line(g, result, 555, 60, 460, 60, JADE);
        f.line(g, match, 1040, 79, 475, 28, WHITE);
        int friends = (int)rows.stream().filter(Row::ally).count();
        int count = Math.max(3, Math.max(friends, rows.size()-friends));
        int stride = 636/count, height = stride-12;
        for (boolean ally : new boolean[]{true,false}) {
            int x = ally ? 68 : 822;
            int size = ally ? friends : rows.size()-friends;
            var color = ally ? JADE : ROSE;
            f.line(g,ally ? allies : opponents,x,145,430,28,color);
            if (!rows.getFirst().kda.isEmpty()) f.line(g,"K / D / A",x+497,147,206,22,GOLD);
            g.setColor(color);
            g.fillRect(x,187,710,2);
            int y = 207+(count-size)*stride/2;
            for (var row : rows) if (row.ally == ally) {
                g.setColor(new Color(0xaf061327,true));
                g.fillRect(x,y,710,height);
                portrait(g,row.role,x+4,y,height);
                g.setColor(color);
                g.fillRect(x,y,4,height);
                int tx = x+height+23, label = Math.min(31, height/5+2);
                f.line(g, row.hero, tx,y+height/8,x+485-tx,label,color);
                f.line(g, row.kda, x+497,y+height/8,206,label,WHITE);
                f.line(g, row.name, tx,y+height*43/100,x+440-tx,label-3,WHITE);
                f.line(g, row.awards, x+454,y+height*43/100,247,label-4,GOLD);
                f.line(g, row.stats,tx,y+height*73/100,x+690-tx,label-5,WHITE);
                y+=stride;
            }
        }
    }

    private void individual(Graphics2D g, CardGlyphs f, Row row, int h) {
        portrait(g,row.role,0,0,900);
        int end = h==900 ? 720 : 900;
        g.setPaint(new GradientPaint(0,end-470,CLEAR,0,end,INK));
        g.fillRect(0,0,900,h);
        g.setPaint(new GradientPaint(0,0,INK,0,235,CLEAR));
        g.fillRect(0,0,900,235);
        f.line(g,"M Y R I A D",67,70,405,30,GOLD);
        f.line(g,match,493,73,341,23,WHITE);
        int y = h == 900 ? 484 : 825;
        f.line(g,result+"  ·  "+row.hero,68,y,762,h==900?46:74,JADE);
        f.line(g,row.name,70,y+(h==900?70:116),760,32,WHITE);
        if (h==900) {
            f.line(g,row.awards,66,634,769,62,GOLD);
            f.line(g,row.kda,70,732,756,34,WHITE);
            f.line(g,row.stats,70,800,758,25,JADE);
        } else {
            g.setColor(GOLD);
            g.drawLine(70,1025,830,1025);
            if (!row.kda.isBlank()) {
                f.line(g,"K / D / A",70,1080,756,30,JADE);
                f.line(g,row.kda,70,1156,756,82,WHITE);
            }
            f.line(g,row.awards,70,1330,756,46,GOLD);
            f.line(g,row.stats,70,1455,756,30,WHITE);
        }
    }

    private static void portrait(Graphics2D g, String role, int x, int y, int size) {
        if (!role.matches("[a-z0-9_]+")) return;
        String file = "tianxing".equals(role) ? "astral/thunder" : "sprites/portraits/" + role;
        try (var in = ResultCard.class.getResourceAsStream("/assets/myriad/textures/gui/"+file+".png")) {
            if (in == null) return;
            BufferedImage art = ImageIO.read(in);
            if (art == null) return;
            int n = Math.min(art.getWidth(), art.getHeight()), left = (art.getWidth()-n)/2;
            g.drawImage(art,x,y,x+size,y+size,left,0,left+n,n,null);
        } catch (IOException ignored) {
            // The underlying gradient keeps the card readable without a portrait.
        }
    }
}
