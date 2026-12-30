package com.myriad.client.gui.lobby;

import com.myriad.client.TeamSignalClient;
import com.myriad.game.signal.SignalWheelGeometry;
import com.myriad.game.signal.SignalChoice;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.network.payload.TeamSignalRequest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * Non-blocking HUD radial team-signal wheel opened by holding middle-click / bound key.
 * Keeps movement and skill keys active while mouse movement steers a virtual radial pointer.
 */
public final class TeamSignalWheel {
    private static boolean open;
    private static Vec3 point;
    private static double cursorX;
    private static double cursorY;
    private static int selected = -1;
    private static ClientLevel world;

    private TeamSignalWheel() {}

    public static boolean isOpen() {
        return open;
    }

    public static void open() {
        var mc = Minecraft.getInstance();
        if (mc.gui.screen() != null || !TeamSignalClient.available()) return;
        var camera = mc.getCameraEntity();
        if (camera == null || mc.level == null) return;
        com.myriad.client.state.TwinClient.cancel();
        TacticalSupplyWheel.cancel();
        Vec3 origin = camera.getEyePosition();
        Vec3 onMap = MinimapOverlay.signalPoint();
        if (MinimapOverlay.isHeld() && onMap == null) return;
        Vec3 end = com.myriad.game.signal.TeamSignalTargeting.end(origin, camera.getLookAngle());
        var hit = mc.level.clip(new net.minecraft.world.level.ClipContext(origin, end,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, camera));
        point = onMap != null ? onMap : com.myriad.game.signal.TeamSignalTargeting.select(origin, camera.getLookAngle(), hit, mc.hitResult);
        open = true;
        cursorX = 0.0;
        cursorY = 0.0;
        selected = -1;
        world = mc.level;
    }

    public static int sector(double dx, double dy) {
        return SignalWheelGeometry.sector(dx, dy);
    }

    public static void cancel() {
        if (!open) return;
        open = false;
        point = null;
        cursorX = 0.0;
        cursorY = 0.0;
        selected = -1;
        world = null;
    }

    public static void confirmAndClose() {
        if (!open) return;
        var mc = Minecraft.getInstance();
        int chosen = selected;
        Vec3 target = point;
        ClientLevel openedWorld = world;
        cancel();
        if (chosen >= 0 && target != null && openedWorld == mc.level
                && mc.isWindowActive() && TeamSignalClient.available()) {
            com.myriad.network.Packets.sendToServer(new TeamSignalRequest(chosen, target));
        }
    }

    public static void tick(Minecraft mc) {
        if (!open) return;
        if (!TeamSignalClient.available() || !mc.isWindowActive()
                || mc.gui.screen() != null || world != mc.level) {
            cancel();
        }
    }

    /** Routes grabbed mouse movement into the signal wheel's virtual cursor without turning the camera. */
    public static boolean consumeMouseDelta(double rawDx, double rawDy) {
        if (!open) return MinimapOverlay.movePointer(rawDx, rawDy);
        var mc = Minecraft.getInstance();
        var win = mc.getWindow();
        double scaleX = win.getGuiScaledWidth() / (double) Math.max(1, win.getScreenWidth());
        double scaleY = win.getGuiScaledHeight() / (double) Math.max(1, win.getScreenHeight());
        cursorX += rawDx * scaleX;
        cursorY += rawDy * scaleY;
        int outer = radius(win.getGuiScaledWidth(), win.getGuiScaledHeight());
        double maxR = outer + 8.0;
        double distSq = cursorX * cursorX + cursorY * cursorY;
        if (distSq > maxR * maxR) {
            double scale = maxR / Math.sqrt(distSq);
            cursorX *= scale;
            cursorY *= scale;
        }
        selected = SignalWheelGeometry.sector(cursorX, cursorY, outer / 2.0);
        return true;
    }

    private static int radius(int width, int height) {
        return Math.max(40, Math.min(82, Math.min(width / 2 - 40, height / 2 - 32)));
    }

    public static void renderOverlay(GuiGraphicsExtractor gui) {
        if (!open) return;
        var mc = Minecraft.getInstance();
        if (!TeamSignalClient.available() || mc.gui.screen() != null || world != mc.level) {
            cancel();
            return;
        }
        int width = mc.getWindow().getGuiScaledWidth();
        int height = mc.getWindow().getGuiScaledHeight();
        int cx = width / 2, cy = height / 2;
        int outer = radius(width, height), inner = outer / 2;
        selected = SignalWheelGeometry.sector(cursorX, cursorY, outer / 2.0);
        for (int dy = -outer; dy <= outer; dy += 2) {
            int a = (int) Math.sqrt(Math.max(0, outer * outer - dy * dy));
            int b = Math.abs(dy) < inner ? (int) Math.sqrt(inner * inner - dy * dy) : 0;
            gui.fill(cx - a, cy + dy, cx - b, cy + dy + 2, 0xA91A2635);
            gui.fill(cx + b, cy + dy, cx + a, cy + dy + 2, 0xA91A2635);
        }
        var font = mc.font;
        for (int i = 0; i < SignalChoice.COUNT; i++) {
            double angle = i * Math.PI * 2 / SignalChoice.COUNT - Math.PI / 2;
            int color = SignalChoice.get(i).color();
            if (i == selected) {
                for (double a = angle - Math.PI / SignalChoice.COUNT + .03; a < angle + Math.PI / SignalChoice.COUNT - .03; a += .055) {
                    for (int r = inner + 2; r < outer; r += 4) {
                        int x = cx + (int) (Math.cos(a) * r), y = cy + (int) (Math.sin(a) * r);
                        gui.fill(x - 2, y - 2, x + 2, y + 2, 0x806D849A);
                    }
                }
            }
            int x = cx + (int) (Math.cos(angle) * (inner + outer) * .5);
            int y = cy + (int) (Math.sin(angle) * (inner + outer) * .5);
            TeamSignalClient.glyph(gui, x, y - 5, color, i == selected ? 6 : 4, i);
            String label = Component.translatable(SignalChoice.get(i).key() + ".short").getString();
            gui.text(font, label, x - font.width(label) / 2, y + 5, color);
        }
        String center = Component.translatable(
                selected < 0 ? "signal.myriad.cancel" : SignalChoice.get(selected).key() + ".short").getString();
        gui.text(font, center, cx - font.width(center) / 2, cy - 4, 0xFFFFFFFF);
        int accent = selected >= 0 ? (0xFF000000 | (SignalChoice.get(selected).color() & 0x00FFFFFF)) : 0xFFE3EDF5;
        TacticalSupplyWheel.drawVirtualCursor(gui, cx, cy, cursorX, cursorY, accent);
        int hintY = cy + outer + 8;
        for (var line : font.split(Component.translatable("signal.myriad.hold_hint"), Math.max(80, width - 12))) {
            gui.text(font, line, cx - font.width(line) / 2, hintY, 0xFFE3EDF5);
            hintY += 10;
        }
    }
}
