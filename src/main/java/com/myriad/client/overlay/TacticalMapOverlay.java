package com.myriad.client.overlay;

import com.myriad.client.TeamSignalClient;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.input.TacticalMapGesture;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.render.MapDetails;
import com.myriad.client.hud.HudGeometry;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.render.MapPalette;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.signal.SignalChoice;
import com.myriad.client.input.TacticalStatus;
import com.myriad.network.payload.SignalAckRequest.Reply;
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
        int row() { return Math.clamp((mapHeight - 64) / 8, 10, 19); }
        int statusTop() { return y + mapHeight - 22 - 4 * row(); }
        public int statusRow(int px, int py) {
            if (px < x + mapWidth + 10 || px >= x + mapWidth + 10 + legend || py < statusTop()) return -1;
            return (py - statusTop()) / row();
        }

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
        int legend = Math.clamp(width / 3, 122, 176);
        int h = panelHeight(height);
        int w = Math.min(width - legend - 34, h * 4 / 3);
        if (w < 96 || h < 148) return null;
        int x = (width - w - legend - 10) / 2, y = (height - h) / 2;
        var hud = com.myriad.client.hud.CombatHudOverlay.activeBounds(width, height);
        if (hud != null && hud.y() >= height / 2 && hud.y() < y + h + 10) {
            h = Math.max(148, Math.min(h, hud.y() - 18));
            y = Math.max(8, hud.y() - h - 10);
        }
        var backdrop = MinimapClientState.backdrop();
        var area = MinimapOverlay.area(data, backdrop, x, y, w, h);
        return area == null ? null : new Layout(width, height, x, y, w, h, legend, backdrop, area);
    }

    public static void opening(GuiGraphicsExtractor gui, Layout layout, MinimapSnapshotPayload data, float progress) {
        var element = HudLayoutConfig.Element.MINIMAP;
        var state = HudLayoutConfig.state(element);
        var box = HudGeometry.at(element, state, layout.width, layout.height);
        float t = 1 - (float) Math.pow(1 - progress, 3);
        int startX = state.visible() ? box.x() : layout.width/2;
        int startY = state.visible() ? box.y() : layout.height/2;
        int w = Math.round((state.visible() ? box.w() : 0) * (1-t) + layout.mapWidth*t);
        int h = Math.round((state.visible() ? box.h() : 0) * (1-t) + layout.mapHeight*t);
        if (w < 32 || h < 32) return;
        int x = Math.round(startX*(1-t) + layout.x*t), y = Math.round(startY*(1-t) + layout.y*t);
        var area = MinimapOverlay.area(data, layout.backdrop, x, y, w, h);
        if (area != null) MinimapOverlay.renderMap(gui, Minecraft.getInstance().font, data, area);
    }

    public static void render(GuiGraphicsExtractor gui, Layout layout, TacticalMapGesture cursor, MinimapSnapshotPayload data) {
        var font = Minecraft.getInstance().font;
        int x = layout.x, y = layout.y, h = layout.mapHeight, panel = x + layout.mapWidth + 10;
        int w = panel - x + layout.legend;
        if (y >= 22) {
            var key = com.myriad.MyriadClient.KEY_TACTICAL_MAP.getTranslatedKeyMessage();
            gui.centeredText(font, Component.literal("[").append(key).append("]  ").append(text("title")),
                    x + w/2, y-19, LobbyTheme.GOLD);
        }
        gui.fill(x - 7, y - 7, x + w + 7, y + h + 7, 0xEE06131E);
        LobbyTheme.subpanel(gui, x - 6, y - 6, w + 12, h + 12, false);
        gui.fill(x - 1, y - 1, x + layout.mapWidth + 1, y + h + 1, 0xFF101B24);
        MinimapOverlay.renderMap(gui, font, data, layout.area);
        if (cursor.expanded()) {
            int line = y + 4;
            for (var status : TeamSignalClient.statuses().reversed()) {
                var message = Component.literal(status.name() + " · ").append(TacticalStatus.label(
                        new TacticalMapGesture.Share(status.status(), Math.ceilDiv(status.ticks(), 20))));
                int width = Math.min(font.width(message), layout.mapWidth - 16);
                if (cursor.x() < x + 10 + width && cursor.y() >= line - 5 && cursor.y() <= line + 13) continue;
                gui.fill(x + 4, line - 1, x + 10 + width, line + 10, 0xDC081423);
                label(gui, font, message, x + 7, line, width, LobbyTheme.JADE);
                line += 12;
                if (line > y + h / 4) break;
            }
        }
        var target = cursor.target();
        var command = cursor.preview();
        int selected = command == null ? -1 : command.kind();
        int accent = selected < 0 ? LobbyTheme.MUTED : MapPalette.intent(selected, SignalChoice.get(selected).color());
        boolean replies = cursor.menu() && cursor.replies();
        var action = cursor.submitted() ? text("submitted") : cursor.expired() ? text("expired")
                : cursor.share() != null ? Component.translatable("signal.myriad.map.confirm", TacticalStatus.label(cursor.share()))
                : command == null ? text(cursor.menu() ? "choose" : "cancel")
                : command.acknowledge() > 0 ? reply(command.reply())
                : selected > 6 ? shortName(selected) : target != null && target.facility() == 0 && selected == 3
                        ? text("protect") : text("order." + selected);
        label(gui, font, action, panel, y + 1, layout.legend, selected < 0 ? LobbyTheme.GOLD : accent);
        if (target != null && target.signal() != null) {
            var signal = target.signal();
            var counts = signal.replies();
            var detail = counts.mine() == null ? Component.empty() : Component.empty().append(reply(counts.mine())).append(" · ");
            detail.append(shortName(signal.kind())).append(" · ").append(signal.name());
            label(gui, font, detail, panel, y + 13, layout.legend, LobbyTheme.TEXT);
            label(gui, font, Component.translatable("signal.myriad.map.counts", counts.seen(), counts.coming(),
                    counts.unavailable()), panel, y + 24, layout.legend, LobbyTheme.JADE);
        } else {
            var detail = MapDetails.detail(data, layout.area, cursor.x(), cursor.y());
            if (detail != null) {
                int width = Math.min(layout.mapWidth - 8, font.width(detail));
                int top = cursor.y() > y + h/2 ? y + 3 : y + h - 13;
                gui.fill(x+2, top-1, x+width+6, top+10, 0xF0081520);
                label(gui, font, Component.literal(detail), x+4, top, width, LobbyTheme.TEXT);
            }
            if (target != null) label(gui, font, facility(target), panel, y + 13, layout.legend, LobbyTheme.TEXT);
            label(gui, font, text(cursor.expanded() ? "extra" : "title"), panel, y + 24, layout.legend, LobbyTheme.JADE);
        }
        LobbyTheme.divider(gui, panel, y + 35, layout.legend - 3);

        int row = layout.row();
        int columns = cursor.menu() && cursor.choices() <= 4 ? 1 : 2;
        int column = layout.legend / columns;
        for (int i = 0; i < cursor.choices(); i++) {
            int top = y + 37 + (i % 4) * row, left = panel + i / 4 * column;
            int kind = replies ? -1 : cursor.order(i);
            int color = replies ? LobbyTheme.JADE : MapPalette.intent(kind, SignalChoice.get(kind).color());
            var name = replies ? reply(Reply.values()[i]) : shortName(kind);
            if (cursor.selection() == i || !cursor.menu() && command != null && command.acknowledge() == 0 && selected == i) {
                gui.fill(left, top, left + column - 2, top + row, 0xB42B4658);
                gui.fill(left, top, left + 2, top + row, color);
            }
            int middle = top + row / 2;
            gui.text(font, Integer.toString(i + 1), left + 4, middle - 4, LobbyTheme.GOLD);
            if (!replies) TeamSignalClient.glyph(gui, left + 16, middle, color, 4, kind);
            int offset = replies ? 15 : 24;
            label(gui, font, name, left + offset, middle - 4, column - offset - 1, color);
        }
        if (cursor.expanded()) {
            var choices = TacticalStatus.choices();
            int hover = layout.statusRow(cursor.x(), cursor.y());
            LobbyTheme.divider(gui, panel, layout.statusTop() - 2, layout.legend - 3);
            for (int i = 0; i < choices.size(); i++) {
                var choice = choices.get(i);
                int top = layout.statusTop() + i * row;
                boolean focused = choice.equals(cursor.share());
                gui.fill(panel, top, panel + layout.legend - 3, top + row - 1,
                        focused ? 0xDC26544F : i == hover ? 0xDC33495A : 0xB016293A);
                label(gui, font, TacticalStatus.label(choice), panel + 5, top + (row - 8) / 2, layout.legend - 10,
                        focused ? LobbyTheme.GOLD : LobbyTheme.TEXT);
            }
        }
        label(gui, font, text("keys"), panel, y + h - 21, layout.legend, LobbyTheme.JADE);
        label(gui, font, text(cursor.expanded() ? "controls" : "mouse"), panel, y + h - 10, layout.legend, LobbyTheme.TEXT);

        if ((cursor.dragging() || cursor.menu()) && target != null) {
            var view = layout.area.view();
            int cx = target.point().x(view), cy = target.point().y(view);
            for (int i = 0; i < cursor.choices(); i++) {
                double angle = i * Math.PI * 2 / cursor.choices() - Math.PI / 2;
                int px = Math.clamp(cx + (int) Math.round(20 * Math.cos(angle)), 8, layout.width - 8);
                int py = Math.clamp(cy + (int) Math.round(20 * Math.sin(angle)), 8, layout.height - 8);
                int r = cursor.selection() == i ? 6 : 4;
                if (cursor.menu()) {
                    gui.fill(px - r - 1, py - r - 1, px + r + 2, py + r + 2, 0xF507121C);
                    gui.centeredText(font, Integer.toString(i + 1), px, py - 4,
                            r == 6 ? LobbyTheme.GOLD : LobbyTheme.TEXT);
                } else TeamSignalClient.glyph(gui, px, py, SignalChoice.get(i).color(), r, i);
            }
        }
        int px = cursor.x(), py = cursor.y();
        gui.fill(px - 5, py - 1, px + 6, py + 2, 0xFF040F1B);
        gui.fill(px - 1, py - 5, px + 2, py + 6, 0xFF040F1B);
        gui.fill(px - 5, py, px + 6, py + 1, 0xFFFFFFFF);
        gui.fill(px, py - 5, px + 1, py + 6, 0xFFFFFFFF);
        gui.fill(px - 1, py - 1, px + 2, py + 2, accent);
    }

    private static Component reply(Reply value) {
        return text(switch (value) {
            case SEEN -> "ack";
            case COMING -> "coming";
            case UNAVAILABLE -> "unavailable";
        });
    }

    private static Component shortName(int kind) {
        return Component.translatable(SignalChoice.get(kind).key() + ".short");
    }

    private static Component facility(TacticalMapGesture.Target target) {
        return text(switch (target.facility()) {
            case TacticalMapGesture.ENEMY -> "enemy";
            case 0 -> "ally";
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
        if (w <= 0) return;
        if (font.width(message) <= w) g.text(font, message, x, y, color);
        else com.myriad.client.gui.astral.Astral.label(g, message, x + w / 2, y + 4, w, 1, color);
    }
}
