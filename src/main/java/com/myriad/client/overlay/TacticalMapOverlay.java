package com.myriad.client.overlay;

import com.myriad.client.TeamSignalClient;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.input.TacticalMapGesture;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.NetworkSetup.MinimapSnapshotPayload;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Uses the same map renderer as the HUD. No world, entity or camp status queries for targeting. */
public final class TacticalMapOverlay {
    private TacticalMapOverlay() {}

    public record Layout(int width, int height, int x, int y, int mapWidth, int mapHeight,
            int legend, Identifier backdrop, MinimapOverlay.Area area) {
        public boolean matches(Minecraft mc, MinimapSnapshotPayload data) {
            return width == mc.getWindow().getGuiScaledWidth() && height == mc.getWindow().getGuiScaledHeight()
                    && Objects.equals(backdrop, MinimapClientState.backdrop())
                    && area.projection().equals(com.myriad.network.MinimapProjection.of(data));
        }
    }

    /** Allow a compact legend at high GUI scales, keeping the outer seven-pixel border onscreen. */
    public static int panelHeight(int height) {
        int normal = Math.min(height - 52, Math.clamp(height * 7 / 10, 168, 440));
        return Math.min(height - 16, Math.max(152, normal));
    }

    public static Layout layout(Minecraft mc, MinimapSnapshotPayload data) {
        int width = mc.getWindow().getGuiScaledWidth(), height = mc.getWindow().getGuiScaledHeight();
        int legend = Math.clamp(width / 4, 108, 160);
        int h = panelHeight(height);
        int w = Math.min(width - legend - 34, h * 4 / 3);
        if (w < 96 || h < 148) return null;
        int x = (width - w - legend - 10) / 2, y = (height - h) / 2;
        var backdrop = MinimapClientState.backdrop();
        var area = MinimapOverlay.area(data, backdrop, x, y, w, h);
        return area == null ? null : new Layout(width, height, x, y, w, h, legend, backdrop, area);
    }

    public static void render(GuiGraphicsExtractor gui, Layout layout, TacticalMapGesture cursor, MinimapSnapshotPayload data) {
        var font = Minecraft.getInstance().font;
        int x = layout.x, y = layout.y, h = layout.mapHeight, panel = x + layout.mapWidth + 10;
        int w = panel - x + layout.legend;
        gui.fill(x - 7, y - 7, x + w + 7, y + h + 7, 0xEE06131E);
        LobbyTheme.subpanel(gui, x - 6, y - 6, w + 12, h + 12, false);
        gui.fill(x - 1, y - 1, x + layout.mapWidth + 1, y + h + 1, 0xFF101B24);
        MinimapOverlay.renderMap(gui, font, data, layout.area);
        var target = cursor.target();
        var command = cursor.preview();
        int selected = command == null ? -1 : command.kind();
        int accent = selected < 0 ? LobbyTheme.MUTED : SignalChoice.get(selected).color();
        label(gui, font, text("title"), panel, y + 2, layout.legend, LobbyTheme.GOLD);
        LobbyTheme.divider(gui, panel, y + 15, layout.legend - 3);
        var action = cursor.submitted() ? text("submitted") : command == null ? text("cancel")
                : command.acknowledge() > 0 ? text("ack") : text("order." + selected);
        label(gui, font, action, panel, y + 22, layout.legend, accent);
        if (target != null) {
            Component description = target.signal() != null
                    ? Component.literal(target.signal().name() + " · ").append(shortName(target.signal().kind()))
                    : facility(target);
            label(gui, font, description, panel, y + 34, layout.legend, LobbyTheme.TEXT);
        }

        int row = Math.clamp((h - 72) / 7, 11, 20);
        int start = y + 48 + Math.max(0, h - 72 - row * 7) / 2;
        for (var kind : TeamSignalKind.values()) {
            int i = kind.ordinal(), top = start + i * row;
            if (selected == i) {
                gui.fill(panel, top, panel + layout.legend - 3, top + row, 0xB42B4658);
                gui.fill(panel, top, panel + 2, top + row, accent);
            }
            gui.text(font, Integer.toString(i + 1), panel + 6, top + (row - 8) / 2, LobbyTheme.GOLD);
            TeamSignalClient.glyph(gui, panel + 21, top + row / 2, kind.color, 4, i);
            label(gui, font, shortName(i), panel + 32, top + (row - 8) / 2, layout.legend - 36, kind.color);
        }
        label(gui, font, text("keys"), panel, y + h - 21, layout.legend, LobbyTheme.JADE);
        label(gui, font, text("mouse"), panel, y + h - 10, layout.legend, LobbyTheme.TEXT);

        if (cursor.dragging() && target != null) {
            var view = layout.area.view();
            int cx = target.point().x(view), cy = target.point().y(view);
            for (var kind : TeamSignalKind.values()) {
                double angle = kind.ordinal() * Math.PI * 2 / 7 - Math.PI / 2;
                int px = cx + (int) Math.round(20 * Math.cos(angle));
                int py = cy + (int) Math.round(20 * Math.sin(angle));
                int r = kind.ordinal() == selected ? 6 : 4;
                gui.fill(px - r - 1, py - r - 1, px + r + 2, py + r + 2, 0xF507121C);
                TeamSignalClient.glyph(gui, px, py, kind.color, r, kind.ordinal());
            }
        }
        int px = cursor.x(), py = cursor.y();
        gui.fill(px - 5, py - 1, px + 6, py + 2, 0xFF040F1B);
        gui.fill(px - 1, py - 5, px + 2, py + 6, 0xFF040F1B);
        gui.fill(px - 5, py, px + 6, py + 1, 0xFFFFFFFF);
        gui.fill(px, py - 5, px + 1, py + 6, 0xFFFFFFFF);
        gui.fill(px - 1, py - 1, px + 2, py + 2, accent);
    }

    private static Component shortName(int kind) {
        return Component.translatable(SignalChoice.get(kind).key() + ".short");
    }

    private static Component facility(TacticalMapGesture.Target target) {
        return text(switch (target.facility()) {
            case 4 -> "tower";
            case 5 -> "crystal";
            case MinimapMarker.CAMP -> "camp";
            case MinimapMarker.BOSS -> target.point().v() < .5 ? "upper_boss" : "lower_boss";
            case MinimapMarker.FOUNTAIN -> "fountain";
            default -> "point";
        });
    }

    private static Component text(String key) { return Component.translatable("signal.myriad.map." + key); }

    private static void label(GuiGraphicsExtractor g, Font font, Component message, int x, int y, int w, int color) {
        g.text(font, font.plainSubstrByWidth(message.getString(), w), x, y, color);
    }
}
