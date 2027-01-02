package com.myriad.client.gui.realm;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.game.realm.exploration.RealmJournal;
import com.myriad.game.realm.exploration.RealmJournal.World;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import static com.myriad.client.gui.polish.PolishDraw.*;
import static com.myriad.game.realm.exploration.RealmJournal.WORLDS;

/** Project the ten law seats around a central garden. The same projection serves hit testing. */
final class RealmChart {
    private static final int[] COLORS = {0xff9bdfff,0xff51d1d8,0xffc49bf5,0xffffb75d,0xffff7585,
            0xfff5daa9,0xff8fe281,0xffacaaff,0xffbad6ff,0xffcabb86,0xffffe299};
    // Seven-pixel seals for the ring, crystal, ticket, gear, lantern, watch, seed, star, orbits, scale and heart.
    private static final int[][] SEALS = {
            {8,28,34,107,34,28,8},{8,20,42,42,42,20,8},{127,65,93,22,93,65,127},
            {8,42,54,99,54,42,8},{28,62,85,85,62,28,8},{28,8,62,73,77,34,28},
            {1,31,50,36,42,28,32},{8,8,28,119,28,8,8},{28,34,77,73,89,34,28},
            {8,28,54,99,54,28,8},{54,73,73,65,34,20,8}
    };
    private static final int SALT = java.util.concurrent.ThreadLocalRandom.current().nextInt();
    private int radius;
    private double yaw, pitch = .72, zoom = 1;
    private final int[] x = new int[11], y = new int[11];

    static int color(World w) { return COLORS[w.ordinal()]; }
    static void seal(GuiGraphicsExtractor g, World w, int cx, int cy, int size, boolean visible) {
        int unit = Math.max(1, size / 7);
        int color = visible ? color(w) : 0xff50667d;
        for (int r = 0; r < 7; r++) {
            int bits = SEALS[w.ordinal()][r];
            for (int c = 0; c < 7; c++) {
                if ((bits & (64 >> c)) == 0) continue;
                int left = cx + (c - 3) * unit, top = cy + (r - 3) * unit;
                g.fill(left, top, left + unit, top + unit, color);
            }
        }
    }

    void turn(double dx, double dy) {
        yaw += dx * .014;
        pitch = Math.clamp(pitch + dy * .012, .22, 1);
    }
    void zoom(double dy) { zoom = Math.clamp(zoom + dy * .06, .55, 1.06); }
    World hit(double mx, double my) {
        if (radius <= 0) return null;
        for (World w : WORLDS)
            if (Math.hypot(mx - x[w.ordinal()], my - y[w.ordinal()]) < 10) return w;
        return null;
    }
    void draw(GuiGraphicsExtractor g, int cx, int cy, int radius, RealmJournal j, World world, World compare) {
        this.radius = radius;
        int r = (int)(radius * zoom);
        for (int i = 0; i < 100; i++) {
            double a = yaw + i * Math.PI / 50;
            int u = cx + (int)Math.round(Math.sin(a) * r), v = cy - (int)Math.round(Math.cos(a) * r * pitch);
            g.fill(u, v, u + 1, v + 1, RULE);
            if (i % 10 == 0) {
                x[i / 10] = u;
                y[i / 10] = v;
            }
        }
        x[10] = cx;
        y[10] = cy;
        int primary = world.ordinal(), secondary = compare == null ? 10 : compare.ordinal();
        for (int i = 0; i < r; i += 3) {
            int u = x[primary] + (x[secondary] - x[primary]) * i / r;
            int v = y[primary] + (y[secondary] - y[primary]) * i / r;
            g.fill(u, v, u+1, v+1, GOLD);
        }
        for (World w : WORLDS) {
            int i = w.ordinal(), u = x[i], v = y[i];
            int d = Math.clamp(radius / 8, 5, 12);
            g.fill(u-d, v-d, u+d+1, v+d+1, INK);
            if (w == world || w == compare) g.outline(u-d-1, v-d-1, d*2+3, d*2+3, w == world ? GOLD : JADE);
            seal(g, w, u, v, d * 2 - 1, j.progress(w) != 0 || w == world);
        }
    }

    static void backdrop(GuiGraphicsExtractor g, int width, int height) {
        var j = RealmJournalClient.file().journal();
        if (j.snapshot().background() == RealmJournal.Background.DEFAULT) return;
        World w = j.background(SALT);
        if (w == null) return;
        int x = width * 73 / 100, y = height / 2, r = Math.min(width / 5, height / 3);
        g.fillGradient(width / 2, 0, width, height, color(w) & 0x55ffffff, 0x90051228);
        double angle = Astral.motion() && !PageArt.lightweight() ? (System.nanoTime() / 70000000L % 600) * Math.PI / 300 : 0;
        for (int i = 0; i < 10; i++) {
            double a = angle + i * Math.PI / 5;
            int u = x + (int)(r * Math.cos(a)), v = y + (int)(r * .78 * Math.sin(a));
            seal(g, WORLDS.get(i), u, v, r/6, j.progress(WORLDS.get(i)) != 0);
        }
        seal(g, w, x, y, r * 2 / 3, true);
        boolean wonder = j.snapshot().background() == RealmJournal.Background.WONDER;
        Astral.label(g, RealmJournalScreen.t((wonder ? "wonder" : "world") + w.ordinal()), x, y+r/2, r*2, 1, GOLD);
    }
}
