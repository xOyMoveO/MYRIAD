package com.myriad.client.gui;

import com.myriad.client.LobbyClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Selection (feather-toss wind ring) and victory (three feathers merging into blade) showcase emblem for Sulan. */
public final class SulanEmblem {
    private SulanEmblem() {}

    public static void draw(GuiGraphicsExtractor g, int x, int y, int size, boolean victory) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || size < 12) return;
        float tick = mc.player.tickCount + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        double phase = LobbyClient.reducedMotion() ? 0.0 : tick * 0.12;

        // Hollow celadon wind ring at the base (pure cosmetic showcase, never spawns a combat Wind Eye)
        int cy = y + (victory ? size / 3 : size / 4);
        int rx = Math.max(4, (int) (size * (victory ? 0.36 : 0.40 + 0.08 * Math.sin(phase))));
        g.fill(x - rx, cy, x - rx / 3, cy + 1, 0xCC8BDAC5);
        g.fill(x + rx / 3, cy, x + rx, cy + 1, 0xCC8BDAC5);
        g.fill(x - rx + 1, cy + 2, x + rx - 1, cy + 3, 0x99287C77);

        // Orbiting / merging three porcelain-jade feather accents
        for (int i = 0; i < 3; i++) {
            double a = phase + i * (Math.PI * 2 / 3);
            double r = victory ? size * (0.14 + 0.16 * (0.5 + 0.5 * Math.cos(phase * 0.6))) : size * 0.32;
            int fx = x + (int) Math.round(Math.cos(a) * r);
            int fy = y + (int) Math.round(Math.sin(a) * r * 0.52) - 2;
            g.fill(fx - 1, fy - 1, fx + 2, fy + 1, i == 0 ? 0xFFF1F5EA : 0xDD8BDAC5);
        }

        var pose = g.pose();
        pose.pushMatrix();
        try {
            float sway = (float) Math.sin(phase);
            pose.translate(x + (victory ? 0f : sway * size * 0.08f), y - Math.abs(sway) * 1.4f);
            pose.rotate((float) (victory ? -0.42 : 0.55 + 0.18 * sway));
            pose.scale(size / 16f);
            g.item(ModItems.FENGREN.get().getDefaultInstance(), -8, -8);
        } finally {
            pose.popMatrix();
        }
    }
}
