package com.myriad.client.gui.lobby;

import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.state.MatchScene;
import com.myriad.client.state.TacticalBeltPolicy;
import com.myriad.client.state.TwinClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** A HUD gesture. The point for Go remains the world position aimed at before opening. */
public final class TwinWheel {
    private static final int COUNT = 5;
    private static final int GOLD = 0xFFFFD584, JADE = 0xFF8BEBDD, MUTED = 0xFFA5B0B5;
    private static boolean open;
    private static double dx, dy;

    private TwinWheel() {}

    public static boolean available(Minecraft mc) {
        return mc.level != null && mc.player != null && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.gui.screen() == null && mc.isWindowActive() && !(open && mc.gui.hud.isHidden())
                && !RespawnSpectatorView.isActive() && !MatchScene.cinematic()
                && ClientDataHolder.modEnabled() && ClientDataHolder.syncedCounter("hero_respawn") <= 0
                && !TacticalMapInput.isOpen() && !TacticalSupplyWheel.isOpen() && !TeamSignalWheel.isOpen();
    }

    public static boolean isOpen() { return open; }
    public static void open() { dx = dy = 0; open = true; }
    public static void close() { open = false; dx = dy = 0; }

    private static int radius(Minecraft mc) {
        var window = mc.getWindow();
        return TacticalSupplyWheel.outerRadius(window.getGuiScaledWidth(), window.getGuiScaledHeight());
    }

    public static boolean move(Minecraft mc, double rawX, double rawY) {
        if (!open) return false;
        var w = mc.getWindow();
        dx += rawX * w.getGuiScaledWidth() / Math.max(1, w.getScreenWidth());
        dy += rawY * w.getGuiScaledHeight() / Math.max(1, w.getScreenHeight());
        double scale = (radius(mc) + 8) / Math.max(1, Math.hypot(dx, dy));
        if (scale < 1) {
            dx *= scale;
            dy *= scale;
        }
        return true;
    }

    public static int selection() {
        int inner = TacticalSupplyWheel.innerRadius(radius(Minecraft.getInstance()));
        int key = TwinRules.wheelKey(TacticalBeltPolicy.wheelSector(dx, dy, inner, COUNT));
        var view = TwinClient.view();
        return view != null && view.canOrder(orderOf(key)) ? key : TwinRules.DISMISS;
    }

    private static int orderOf(int key) {
        return key == TwinRules.STOP ? 4 : key == TwinRules.DISMISS ? -1 : key - 6;
    }

    private static Component text(String key) { return Component.translatable("opera." + key); }

    public static void render(GuiGraphicsExtractor g) {
        if (!open) return;
        var mc = Minecraft.getInstance();
        var view = TwinClient.view();
        if (view == null || !available(mc)) return;
        var font = mc.font;
        int cx = g.guiWidth()/2, cy = g.guiHeight()/2;
        int outer = radius(mc), inner = TacticalSupplyWheel.innerRadius(outer);
        int selected = TwinRules.wheelKey(TacticalBeltPolicy.wheelSector(dx, dy, inner, COUNT));
        boolean enabled = view.canOrder(orderOf(selected));
        TacticalSupplyWheel.drawRim(g, cx, cy, outer, inner, COUNT);
        for (int i = 0; i < COUNT; i++) {
            int key = TwinRules.wheelKey(i);
            int order = orderOf(key);
            boolean hover = key == selected, current = order == view.mode();
            int color = !view.canOrder(order) ? MUTED : hover ? GOLD : current ? JADE : 0xFFF0E8D6;
            double angle = i * Math.PI * 2 / COUNT;
            int x = cx + (int)Math.round(Math.sin(angle) * (outer+inner)/2);
            int y = cy - (int)Math.round(Math.cos(angle) * (outer+inner)/2);
            if (hover) {
                for (int j = -24; j <= 24; j++) {
                    double a = angle + j * .024;
                    int px = cx + (int)Math.round(Math.sin(a) * (outer-2));
                    int py = cy - (int)Math.round(Math.cos(a) * (outer-2));
                    g.fill(px-1, py-1, px+2, py+2, color);
                }
            }
            glyph(g, x, y-6, order, color);
            g.centeredText(font, text("cmd"+order), x, y+3, color);
            if (!view.canOrder(order)) {
                g.fill(x-9, y-7, x+10, y-5, 0xFFE16B61);
            } else if (current) g.fill(x-8, y+13, x+8, y+14, JADE);
        }
        if (selected == TwinRules.DISMISS) {
            g.centeredText(font, text("dismiss"), cx, cy-12, 0xFFE5E9EA);
        } else {
            int order = orderOf(selected);
            g.centeredText(font, text("cmd"+order), cx, cy-12, enabled ? GOLD : MUTED);
            g.centeredText(font, text(!enabled ? "busy" : view.mode()==order ? "current" : "confirm"), cx, cy+4, enabled ? JADE : MUTED);
        }
        // The combat panel occupies the space below the rim at GUI scales 3 and 4.
        var hint = text("hint");
        int half = (font.width(hint)+1)/2 + 5;
        int top = cy - outer - 29;
        g.fill(cx-half, top, cx+half, top+15, 0xE50B1A21);
        g.centeredText(font, hint, cx, top+3, 0xFFFFEACC);
        TacticalSupplyWheel.drawVirtualCursor(g, cx, cy, dx, dy, enabled ? GOLD : MUTED);
    }

    // Fixed pixel silhouettes remain independent of the language font's symbol coverage.
    private static void glyph(GuiGraphicsExtractor g, int x, int y, int order, int color) {
        switch (order) {
            case 0 -> {
                for (int offset : new int[]{-4, 2}) {
                    g.fill(x+offset-1, y-5, x+offset+3, y-1, color);
                    g.fill(x+offset-2, y+1, x+offset+4, y+5, color);
                }
            }
            case 1 -> {
                g.fill(x-5, y-6, x-3, y+7, color);
                g.fill(x-3, y-6, x+5, y-1, color);
                g.fill(x-3, y-1, x+2, y+1, color);
            }
            case 2 -> {
                g.outline(x-5, y-6, 10, 10, color);
                g.fill(x-2, y-3, x+2, y+1, color);
                g.fill(x-1, y+4, x+1, y+7, color);
            }
            case 3 -> {
                for (int j = 0; j < 5; j++) {
                    g.fill(x-6+j, y-j-1, x-3+j, y-j+1, color);
                    g.fill(x-6+j, y+j-1, x-3+j, y+j+1, color);
                }
                g.fill(x-4, y-1, x+6, y+1, color);
            }
            case 4 -> {
                g.outline(x-6, y-6, 13, 13, color);
                g.fill(x-3, y-3, x+4, y+4, color);
            }
        }
    }
}
