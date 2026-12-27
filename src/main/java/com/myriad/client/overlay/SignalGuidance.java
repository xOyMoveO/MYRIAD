package com.myriad.client.overlay;

import com.myriad.client.TeamSignalClient;
import com.myriad.client.input.TacticalMapGesture.Share;
import com.myriad.client.input.TacticalStatus;
import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.TeamSignalRules;
import com.myriad.network.payload.TeamSignalsPayload.MapEntry;
import com.myriad.network.payload.TeamSignalsPayload.StatusEntry;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/** Horizontal bearing from the current camera. A remote ping never supplies a height. */
public final class SignalGuidance {
    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

    private SignalGuidance() {}

    public static int direction(double dx, double dz, float yaw) {
        double angle = Math.atan2(-dx, dz) - Math.toRadians(yaw);
        return Math.floorMod((int) Math.round(angle * 4 / Math.PI), 8);
    }

    public static void render(GuiGraphicsExtractor gui, Font font, List<MapEntry> points, List<StatusEntry> statuses, long age) {
        var mc = Minecraft.getInstance();
        var eye = mc.getCameraEntity();
        if (eye == null) return;
        var camera = mc.gameRenderer.mainCamera();
        int width = gui.guiWidth(), height = gui.guiHeight();
        int y = height / 2 - 21, count = 0;
        for (var e : points.reversed()) {
            if (e.remaining() <= age) continue;
            int color = com.myriad.client.render.MapPalette.intent(e.kind(), SignalChoice.get(e.kind()).color());
            double dx = e.x() - camera.position().x, dz = e.z() - camera.position().z;
            int dir = direction(dx, dz, camera.yRot());
            double distance = Math.hypot(dx, dz);
            String title = Component.translatable(SignalChoice.get(e.kind()).key() + ".short").getString();
            // Never outlive the ping or retain local authorization past the next server heartbeat.
            var floor = e.localCue() && age <= 5
                    ? TeamSignalRules.localFloor(eye, e.x(), e.z()) : null;
            if (floor != null && floor.subtract(camera.position()).dot(new net.minecraft.world.phys.Vec3(camera.forwardVector())) > 0) {
                var screen = mc.gameRenderer.projectPointToScreen(floor);
                int x = (int) ((1 + screen.x) * width * .5), py = (int) ((1 - screen.y) * height * .5);
                if (x >= 14 && x <= width - 14 && py >= 22 && py < height - 44) {
                    TeamSignalClient.glyph(gui, x, py, color, 5, e.kind());
                    gui.centeredText(font, title, x, py - 16, color);
                    continue;
                }
            }
            if (count++ >= 3) continue;
            String label = ARROWS[dir] + " " + title + "  " + Math.round(distance) + "m";
            edge(gui, font, width, y, color, label);
            int life = (int) Math.ceil((e.remaining() - age) * .30);
            gui.fill(width - 5 - life, y + 9, width - 5, y + 10, color);
            y += 13;
        }
        for (var status : statuses.reversed()) {
            if (y > height - 45) break;
            String text = TacticalStatus.label(new Share(status.status(), Math.ceilDiv(status.ticks(), 20))).getString();
            edge(gui, font, width, y, 0xFF9FEEDF, text + " · " + status.name());
            y += 13;
        }
    }

    private static void edge(GuiGraphicsExtractor gui, Font font, int width, int y, int color, String label) {
        String fit = font.plainSubstrByWidth(label, Math.min(152, width / 3));
        int x = width - font.width(fit) - 9;
        gui.fill(x - 4, y - 2, width - 3, y + 10, 0xDD081423);
        gui.fill(width - 5, y - 2, width - 3, y + 10, color);
        gui.text(font, fit, x, y, color);
    }
}
