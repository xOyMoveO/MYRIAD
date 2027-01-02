package com.myriad.client.render;

import com.myriad.client.TeamSignalClient;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.arena.MapSystem;
import com.myriad.client.hud.CombatHudOverlay;
import com.myriad.client.hud.HudLayoutConfig;
import com.myriad.client.input.BattleControls;
import net.minecraft.world.phys.Vec3;
import com.myriad.client.state.MinimapClientState;
import com.myriad.network.NetworkSetup;
import com.myriad.network.MinimapProjection;
import com.myriad.network.RiftCrabMarker;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.data.AtlasIds;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerSkin;

/** 方块化战术小地图 HUD。 */
public final class MinimapOverlay {
    private MinimapOverlay() {}

    public static final int SIZE = 154;
    private static final int BORDER = 0xFFE4C56A;
    private static final int GUARDIAN = com.myriad.game.Faction.GUARDIAN.argb();
    private static final int DESTRUCTION = com.myriad.game.Faction.DESTRUCTION.argb();
    private static final Identifier MELEE_ICON = icon("melee_minion");
    private static final Identifier MELEE_ACCENT = icon("melee_minion_accent");
    private static final Identifier RANGED_ICON = icon("ranged_minion");
    private static final Identifier RANGED_ACCENT = icon("ranged_minion_accent");
    private static final Identifier MAGIC_ICON = icon("magic_minion");
    private static final Identifier MAGIC_ACCENT = icon("magic_minion_accent");
    private static final Identifier SIEGE_ICON = icon("siege_minion");
    private static final Identifier SIEGE_ACCENT = icon("siege_minion_accent");
    private static final Identifier TOWER_ICON = icon("tower");
    private static final Identifier TOWER_ACCENT = icon("tower_accent");
    private static final Identifier CRYSTAL_ICON = icon("crystal");
    private static final Identifier CRYSTAL_ACCENT = icon("crystal_accent");
    private static final Identifier FOUNTAIN_ICON = icon("fountain");
    private static final Identifier FOUNTAIN_ACCENT = icon("fountain_accent");
    private static final Identifier CAMP_ICON = icon("camp");
    private static final Identifier BOSS_ICON = icon("boss");
    private static final Identifier CRAB_ICON = icon("crab");
    private static final Identifier WARD_ICON = icon("ward");
    private static final Identifier RESPAWN_ICON = icon("respawn");
    private static final Identifier WAVE_MELEE_ICON = icon("wave_melee");
    private static final Identifier WAVE_RANGED_ICON = icon("wave_ranged");
    private static final Identifier WAVE_MAGIC_ICON = icon("wave_magic");
    private static final Identifier WAVE_SIEGE_ICON = icon("wave_siege");
    private static final Identifier HEADING_ICON = icon("heading");
    private static final Identifier SELF_ARROW_ICON = icon("self_arrow");

    public static void render(GuiGraphicsExtractor gui, Font font) {
        NetworkSetup.MinimapSnapshotPayload data = MinimapClientState.snapshot();
        if (data == null || !data.configured()) return;
        renderAt(gui, font, 0, 0, data, MinimapClientState.backdrop());
    }

    private static final MapFogLayer FOG = new MapFogLayer();
    private static Identifier checkedBackdrop, cachedTexture;

    public static void registerReloadListener() {
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath("myriad", "map_textures"), (ResourceManagerReloadListener) resources -> {
                    checkedBackdrop = cachedTexture = null;
                    com.myriad.client.overlay.CharacterPortrait.invalidate();
                    com.myriad.client.hud.SkillIcon.invalidateResources();
                });
    }

    private static double u, v;
    private static MinimapProjection pointer;
    private static float zoom;
    private static MinimapViewport pointerView;

    public static boolean isHeld() {
        return BattleControls.mapHeld() && Minecraft.getInstance().isWindowActive() && MinimapClientState.configured()
                && HudLayoutConfig.state(HudLayoutConfig.Element.MINIMAP).visible();
    }

    public static void releasePointer() { pointer = null; pointerView = null; }

    public static boolean movePointer(double dx, double dy) {
        if (!isHeld() || pointer == null || pointerView == null || !TeamSignalClient.available()) return false;
        var window = Minecraft.getInstance().getWindow();
        u = Math.clamp(u + dx * window.getGuiScaledWidth() / Math.max(1,window.getScreenWidth())
                / (zoom * (pointerView.width() - 1)), 0, 1);
        v = Math.clamp(v + dy * window.getGuiScaledHeight() / Math.max(1,window.getScreenHeight())
                / (zoom * (pointerView.height() - 1)), 0, 1);
        return true;
    }

    public static Vec3 signalPoint() {
        var eye = Minecraft.getInstance().getCameraEntity();
        if (!isHeld() || eye == null || pointer == null
                || !pointer.equals(MinimapProjection.of(MinimapClientState.snapshot()))) return null;
        var point = new MinimapViewport.Point(u, v);
        if (pointerView == null || !pointerView.contains(point.x(pointerView), point.y(pointerView))) return null;
        return pointer.unproject(u, v, eye.getEyePosition().y);
    }

    public static void enlarged(GuiGraphicsExtractor g, Font font) {
        if (!isHeld()) return;
        zoom = Math.max(.1f, Math.min(g.guiWidth(), g.guiHeight()) * .82f / SIZE);
        g.pose().pushMatrix();
        g.pose().translate((g.guiWidth() - SIZE * zoom) / 2, (g.guiHeight() - SIZE * zoom) / 2);
        g.pose().scale(zoom);
        renderAt(g, font, 0, 0, MinimapClientState.snapshot(), MinimapClientState.backdrop(), true);
        g.pose().popMatrix();
    }

    public static void renderPreview(GuiGraphicsExtractor gui, Font font, int x, int y) {
        // Never borrow live map or contact data for the settings preview.
        var data = new NetworkSetup.MinimapSnapshotPayload(true,
                    0, 0, 100, 0, 100, 100, 0, 100,
                    List.of(new NetworkSetup.MinimapPathPoint(0, 0, 5, 15),
                            new NetworkSetup.MinimapPathPoint(0, 1, 45, 22),
                            new NetworkSetup.MinimapPathPoint(0, 2, 95, 15),
                            new NetworkSetup.MinimapPathPoint(1, 0, 5, 50),
                            new NetworkSetup.MinimapPathPoint(1, 1, 95, 50),
                            new NetworkSetup.MinimapPathPoint(2, 0, 5, 85),
                            new NetworkSetup.MinimapPathPoint(2, 1, 55, 78),
                            new NetworkSetup.MinimapPathPoint(2, 2, 95, 85)),
                    List.of(new NetworkSetup.MinimapMarker(1, 1, 45, 54, new java.util.UUID(0, 1), 32),
                            new NetworkSetup.MinimapMarker(0, 1, 68, 32, new java.util.UUID(0, 2), 164),
                            new NetworkSetup.MinimapMarker(4, 1, 30, 66, new java.util.UUID(0, 0)),
                            new NetworkSetup.MinimapMarker(5, 2, 88, 50, new java.util.UUID(0, 0))), List.of());
        renderAt(gui, font, x, y, data, null);
    }

    private static void renderAt(GuiGraphicsExtractor gui, Font font, int x, int y,
            NetworkSetup.MinimapSnapshotPayload data, Identifier backdrop) {
        renderAt(gui, font, x, y, data, backdrop, false);
    }

    private static void renderAt(GuiGraphicsExtractor gui, Font font, int x, int y,
            NetworkSetup.MinimapSnapshotPayload data, Identifier backdrop, boolean enlarged) {
        var area = area(data, backdrop, x + 5, y + 5, SIZE - 10, SIZE - (enlarged ? 21 : 10));
        if (area == null) {
            if (enlarged) releasePointer();
            return;
        }
        var eye = Minecraft.getInstance().getCameraEntity();
        var layout = !enlarged && data.sightSession() > 0 && eye != null && Option.MAP_ROTATE.on()
                ? MapLayout.facing(area.view(), area.projection(), eye.getYRot()) : MapLayout.fixed(area.view());
        if (Option.MAP_FRAME.on()) {
            // Fit the classic plate to the calibrated terrain within the existing HUD slot.
            var v = layout.bounds();
            int a = enlarged ? x : v.left()-4, b = enlarged ? y : v.top()-4;
            int w = enlarged ? SIZE : v.width()+8, h = enlarged ? SIZE : v.height()+8;
            if (Option.MAP_OPACITY.value() == 100) CombatHudOverlay.plate(gui, a, b, w, h);
            else gui.fill(a, b, a+w, b+h, opacity(0xEE0D1D2B));
            if (layout.scale() < 1) gui.fill(a+2, b+2, a+w-2, b+h-2, opacity(0xFF0B1623));
        }
        renderMap(gui, font, data, area, layout, enlarged, !enlarged);
        if (enlarged) renderLegend(gui, font, x + 5, y + SIZE - 12);
    }

    public record Area(MinimapProjection projection, MinimapViewport view, Identifier texture) {}

    public static Area area(NetworkSetup.MinimapSnapshotPayload data, Identifier backdrop,
            int x, int y, int width, int height) {
        var projection = MinimapProjection.of(data);
        var texture = availableTexture(backdrop);
        var view = MinimapViewport.fit(x, y, width, height, projection, texture != null);
        return view == null ? null : new Area(projection, view, texture);
    }

    public static void renderMap(GuiGraphicsExtractor gui, Font font, NetworkSetup.MinimapSnapshotPayload data, Area area) {
        renderMap(gui, font, data, area, MapLayout.fixed(area.view()), false, false);
    }

    private static void renderMap(GuiGraphicsExtractor gui, Font font, NetworkSetup.MinimapSnapshotPayload data,
            Area area, MapLayout layout, boolean enlarged, boolean compact) {
        var projection = area.projection();
        var texture = area.texture();
        var view = area.view();
        int left = view.left(), top = view.top(), width = view.width(), height = view.height();
        var bounds = layout.bounds();
        gui.enableScissor(bounds.left(), bounds.top(), bounds.right()+1, bounds.bottom()+1);
        var intel = data.sightSession() > 0 ? MinimapClientState.intel() : null;
        var eye = Minecraft.getInstance().getCameraEntity();
        gui.pose().pushMatrix();
        layout.terrain(gui);
        if (texture != null) {
            gui.blit(RenderPipelines.GUI_TEXTURED, texture, left, top, 0, 0, width, height, width, height, opacity(0xFFFFFFFF));
        } else {
            renderSchematic(gui, left, top, width, height);
        }
        if (texture == null || data.sightSession() > 0) renderPaths(gui, data.paths(), projection, view);
        if (data.sightSession() > 0) FOG.draw(gui, view, intel, Option.MAP_LOW.on());
        gui.pose().popMatrix();
        var labels = compact ? layout.new Labels() : null;
        var portraits = compact ? MapDetails.resident(data, area, layout, labels, intel) : null;
        var camps = layout.campPins(projection, data.markers());
        // Anonymous minions never borrow another unit’s history. Facilities and portraits stay above the wave.
        for (int layer = 0; layer < 3; layer++) for (var marker : data.markers()) {
            int kind = marker.kind();
            if (kind <= 1 || data.sightSession() > 0 && kind == MapSystem.RESPAWNING) continue;
            boolean wave = kind == 2 || kind == 3 || kind == 6 || kind == 7;
            boolean fountain = kind == NetworkSetup.MinimapMarker.FOUNTAIN;
            if (layer != (wave ? 0 : fountain ? 2 : 1)) continue;
            var anchor = view.project(projection, marker.x(), marker.z());
            if (anchor == null) continue;
            var camp = kind == NetworkSetup.MinimapMarker.CAMP ? camps.get(marker) : null;
            var pos = camp == null ? layout.center(anchor) : camp.center();
            if (compact && !wave) {
                if (fountain) pos = label(gui, labels, pos, 5, MapPalette.side(marker.factionId()));
                else labels.reserve(pos, kind == 5 ? 7 : 6);
            }
            gui.pose().pushMatrix();
            gui.pose().translate(pos.x(), pos.y());
            if (wave && compact) renderWave(gui, kind, MapPalette.side(marker.factionId()));
            else renderMarker(gui, marker, projection, 0, 0, width, height);
            gui.pose().popMatrix();
        }
        CloudforgeOverlay.map(gui,area,layout,compact);
        SkyView.map(gui,area,layout);
        if (data.sightSession() > 0) MapDetails.layers(gui, font, data, area, layout, intel, labels, camps);
        else if (!compact) for (var marker : data.markers()) {
            if (marker.kind() > 1) continue;
            var anchor = view.project(projection, marker.x(), marker.z());
            if (anchor != null) renderMarker(gui, marker, projection, anchor.x(view), anchor.y(view), width, height);
        }
        if (Option.MAP_TIMERS.on()) for (RiftCrabMarker crab : data.crabs()) {
            renderCrabStatus(gui, font, crab, projection, left, top, width, height);
        }
        for (var signal : TeamSignalClient.mapSignals(data.mapVersion())) {
            var point = view.project(projection, signal.x(), signal.z());
            if (point == null) continue;
            int ticks = TeamSignalClient.remaining(signal);
            int color = MapPalette.intent(signal.kind(), com.myriad.game.signal.SignalChoice.get(signal.kind()).color());
            boolean motion = !Option.MAP_LOW.on() && Option.ANIMATIONS.on() && !com.myriad.client.LobbyClient.reducedMotion();
            int radius = (compact ? 6 : 4) + (motion && ticks > 92 ? (ticks-92)/2 : 0);
            var pos = compact ? label(gui, labels, layout.center(point), 9, color).rounded() : layout.pixel(point);
            int px = pos.x(), py = pos.y();
            if (motion && ticks < 20) color = (color & 0xFFFFFF) | (70 + ticks*9) << 24;
            TeamSignalClient.glyph(gui, px, py, color, radius, signal.kind());
            gui.fill(px-5, py+radius+1, px-5+Math.ceilDiv(ticks,10), py+radius+2, color);
            if (signal.acknowledgements() > 0) {
                String label = "✓ " + signal.acknowledgements();
                int span = font.width(label);
                int margin = radius + 3;
                int tx = px + margin + span <= bounds.right() ? px + margin : px - span - margin;
                int ty = Math.clamp(py - 4, bounds.top(), Math.max(bounds.top(), bounds.bottom() - font.lineHeight));
                gui.fill(tx - 1, ty - 1, tx + span + 1, ty + font.lineHeight, 0xEC071B26);
                gui.text(font, label, tx, ty, 0xFF95F9DF);
            }
        }
        if (compact) MapDetails.drawResident(gui, font, area, layout, labels, intel, portraits);
        if (enlarged && TeamSignalClient.available()) {
            if (eye != null) {
                if (!projection.equals(pointer)) {
                    var self = projection.project(eye.getX(), eye.getZ());
                    u = Math.clamp(self[0], 0, 1);
                    v = Math.clamp(self[1], 0, 1);
                    pointer = projection;
                }
                pointerView = view;
                int px = left + (int)Math.round(u * (width - 1));
                int py = top + (int)Math.round(v * (height - 1));
                Vec3 origin = eye.getEyePosition();
                int color = com.myriad.game.signal.TeamSignalRules.inRange(origin, signalPoint()) ? 0xFF83FFF0 : 0xFFFF856C;
                gui.fill(px - 4, py, px + 5, py + 1, color);
                gui.fill(px, py - 4, px + 1, py + 5, color);
            }
        }
        for (int i = 0; i < bounds.cut(); i++) {
            int inset = bounds.cut() - i;
            mask(gui, bounds, bounds.top() + i, inset);
            mask(gui, bounds, bounds.bottom() - i, inset);
        }
        gui.disableScissor();
    }

    static int opacity(int color) {
        return (color & 0xFFFFFF) | ((color >>> 24) * Option.MAP_OPACITY.value() / 100 << 24);
    }

    private static void mask(GuiGraphicsExtractor gui, MinimapViewport view, int y, int inset) {
        gui.fill(view.left(), y, view.left() + inset, y + 1, 0xFF101B24);
        gui.fill(view.right() + 1 - inset, y, view.right() + 1, y + 1, 0xFF101B24);
        gui.fill(view.left() + inset - 1, y, view.left() + inset, y + 1, BORDER);
        gui.fill(view.right() + 1 - inset, y, view.right() + 2 - inset, y + 1, BORDER);
    }

    private static Identifier availableTexture(Identifier backdrop) {
        if (backdrop == null) return null;
        if (!backdrop.equals(checkedBackdrop)) {
            Identifier texture = backdrop.withPath("textures/gui/" + backdrop.getPath() + ".png");
            cachedTexture = Minecraft.getInstance().getResourceManager().getResource(texture).isPresent() ? texture : null;
            checkedBackdrop = backdrop;
        }
        return cachedTexture;
    }

    private static MapLayout.Center label(GuiGraphicsExtractor gui, MapLayout.Labels labels, MapLayout.Center anchor,
            int radius, int color) {
        var pos = labels.place(anchor, radius);
        var a = anchor.rounded();
        var b = pos.rounded();
        if (!a.equals(b)) {
            drawLine(gui, a.x(), a.y(), b.x(), b.y(), 1, color);
            gui.fill(a.x()-1, a.y()-1, a.x()+2, a.y()+2, color);
        }
        return pos;
    }

    private static void renderWave(GuiGraphicsExtractor gui, int kind, int color) {
        Identifier pip = switch (kind) {
            case 3 -> WAVE_RANGED_ICON;
            case 6 -> WAVE_MAGIC_ICON;
            case 7 -> WAVE_SIEGE_ICON;
            default -> WAVE_MELEE_ICON;
        };
        if (sprite(gui, pip, 0, 0, kind == 7 ? 8 : 6, color)) return;
        int r = kind == 7 ? 3 : 2;
        gui.fill(-r-1, -r-1, r+1, r+1, 0xF2061320);
        gui.fill(-r, -r, r, r, color);
        if (kind == 3 || kind == 7) gui.fill(-1, -1, 1, 1, 0xFF071421);
        if (kind == 6) gui.fill(-1, -1, 1, 1, 0xFFFFFFFF);
    }

    private static void renderMarker(GuiGraphicsExtractor gui, NetworkSetup.MinimapMarker marker,
            MinimapProjection projection, int px, int py, int width, int height) {
        int color = MapPalette.side(marker.factionId());
        switch (marker.kind()) {
            case 0, 1 -> {
                boolean self = marker.kind() == 1;
                int size = self ? 10 : 8;
                renderPlayerFace(gui, marker, px, py, size, color, self);
                renderHeading(gui, projection, marker, px, py, size, width, height, self ? 0xFFFFEBB3 : color, 0, marker.yaw());
            }
            case MapSystem.WARD -> {
                if (!sprite(gui, WARD_ICON, px, py, 10, 0xFFFFFFFF)) {
                    gui.fill(px-3, py-2, px+4, py+3, 0xEE092238);
                    gui.fill(px-2, py-1, px+3, py+2, 0xFF8EEEDA);
                    gui.fill(px, py-1, px+1, py+2, 0xFF06131F);
                }
            }
            case MapSystem.RESPAWNING -> {
                if (!sprite(gui, RESPAWN_ICON, px, py - 8, 10, 0xFFFFFFFF)) {
                    for (int i=-2; i<=2; i++) {
                        gui.fill(px+i, py-8+i, px+i+1, py-7+i, 0xFFE6E8EB);
                        gui.fill(px-i, py-8+i, px-i+1, py-7+i, 0xFFE6E8EB);
                    }
                }
            }
            case 2 -> renderIcon(gui, MELEE_ICON, MELEE_ACCENT, px, py, 10, color);
            case 3 -> renderIcon(gui, RANGED_ICON, RANGED_ACCENT, px, py, 10, color);
            case 4 -> renderIcon(gui, TOWER_ICON, TOWER_ACCENT, px, py, 12, color);
            case 5 -> renderIcon(gui, CRYSTAL_ICON, CRYSTAL_ACCENT, px, py, 14, color);
            case 6 -> renderIcon(gui, MAGIC_ICON, MAGIC_ACCENT, px, py, 10, color);
            case 7 -> renderIcon(gui, SIEGE_ICON, SIEGE_ACCENT, px, py, 12, color);
            case NetworkSetup.MinimapMarker.CAMP -> renderCamp(gui, px, py, false, 10);
            case NetworkSetup.MinimapMarker.BOSS -> renderCamp(gui, px, py, true, 12);
            case NetworkSetup.MinimapMarker.FOUNTAIN -> renderFountain(gui, px, py, color, 12);
            default -> { }
        }
    }

    static void renderHeading(GuiGraphicsExtractor gui, MinimapProjection projection,
            NetworkSetup.MinimapMarker marker, int x, int y, int face, int width, int height, int color, double angle, float yaw) {
        if (marker.kind() == 1 && marker.heading() == NetworkSetup.MinimapMarker.NO_HEADING) {
            var player = Minecraft.getInstance().player;
            if (player == null || !player.isAlive() || player.isSpectator() || !player.getUUID().equals(marker.playerId())) return;
            yaw = player.getYRot();
        }
        if (!Float.isFinite(yaw)) return;
        double[] direction = projection.heading(marker.x(), marker.z(), yaw, width, height);
        double dx = direction[0], dy = direction[1];
        direction[0] = dx*Math.cos(angle) - dy*Math.sin(angle);
        direction[1] = dx*Math.sin(angle) + dy*Math.cos(angle);
        // A crowded self marker is the arrow itself. Its centre stays on the projected position.
        double offset = face == 0 ? 0 : (face * .5 + 2.5) / Math.max(Math.abs(direction[0]), Math.abs(direction[1]));
        gui.pose().pushMatrix();
        gui.pose().translate((float) (x + direction[0] * offset), (float) (y + direction[1] * offset));
        gui.pose().rotate((float) Math.atan2(-direction[0], direction[1]));
        int outline = 0xFF10151A;
        if (face == 0) {
            if (!sprite(gui, SELF_ARROW_ICON, 0, 0, 10, color)) {
                gui.fill(-4, -4, 4, 0, outline);
                gui.fill(-3, 0, 3, 2, outline);
                gui.fill(-2, 2, 2, 4, outline);
                gui.fill(-3, -3, 3, 0, color);
                gui.fill(-2, 0, 2, 2, color);
                gui.fill(-1, 2, 1, 4, color);
                gui.fill(-1, -3, 1, -1, outline);
            }
            gui.pose().popMatrix();
            return;
        }
        int pointerSize = marker.kind() == 1 ? 8 : 7;
        if (!sprite(gui, HEADING_ICON, 0, 3, pointerSize, color)) {
            int span = marker.kind() == 1 ? 3 : 2;
            gui.fill(-span - 1, 0, span + 1, 2, outline);
            gui.fill(-span, 2, span, 3, outline);
            gui.fill(-1, 3, 1, 5, outline);
            gui.fill(-span, 1, span, 2, color);
            gui.fill(1 - span, 2, span - 1, 3, color);
            gui.fill(-1, 3, 1, 4, color);
        }
        gui.pose().popMatrix();
    }

    private static void renderCrabStatus(GuiGraphicsExtractor gui, Font font, RiftCrabMarker crab,
            MinimapProjection projection, int left, int top, int width, int height) {
        double[] uv = projection.project(crab.x(), crab.z());
        if (uv[0] < 0 || uv[0] > 1 || uv[1] < 0 || uv[1] > 1) return;
        int x = left + (int) Math.round(uv[0] * (width - 1));
        int y = top + (int) Math.round(uv[1] * (height - 1));
        if (crab.status() == RiftCrabMarker.Status.ALIVE) {
            // Raised claws beside the boss marker distinguish a sighted crab from a static camp.
            int clawX = Math.clamp(x + 8, left + 5, Math.max(left + 5, left + width - 5));
            int clawY = Math.clamp(y - 2, top + 5, Math.max(top + 5, top + height - 5));
            if (!sprite(gui, CRAB_ICON, clawX, clawY, 10, 0xFFFFFFFF)) {
                gui.fill(clawX - 4, clawY - 3, clawX + 5, clawY + 4, 0xEE101811);
                gui.fill(clawX - 3, clawY - 2, clawX - 1, clawY + 1, 0xFFADF09A);
                gui.fill(clawX + 2, clawY - 2, clawX + 4, clawY + 1, 0xFFADF09A);
                gui.fill(clawX - 2, clawY, clawX + 3, clawY + 3, 0xFFADF09A);
            }
            return;
        }
        String label = "?";
        if (crab.status() == RiftCrabMarker.Status.WAITING) {
            var level = Minecraft.getInstance().level;
            if (level == null) return;
            long seconds = crab.secondsLeft(level.getGameTime());
            long minutes = seconds / 60, tail = seconds % 60;
            label = (minutes < 10 ? "0" : "") + minutes + ":" + (tail < 10 ? "0" : "") + tail;
        }
        int textWidth = font.width(label);
        int tx = x + 6 + textWidth < left + width ? x + 6 : x - 6 - textWidth;
        tx = Math.clamp(tx, left + 1, Math.max(left + 1, left + width - textWidth - 1));
        int ty = Math.clamp(y - 4, top + 1, Math.max(top + 1, top + height - font.lineHeight - 1));
        gui.fill(tx - 1, ty - 1, tx + textWidth + 1, ty + font.lineHeight, 0xEF141A1E);
        gui.text(font, label, tx, ty, crab.status() == RiftCrabMarker.Status.WAITING ? 0xFFFFE59D : 0xFFD5DADD);
    }

    private static void renderCamp(GuiGraphicsExtractor gui, int x, int y, boolean boss, int size) {
        if (sprite(gui, boss ? BOSS_ICON : CAMP_ICON, x, y, size, 0xFFFFFFFF)) return;
        gui.fill(x - 4, y - 4, x + 5, y + 5, 0xDD080B0D);
        int color = boss ? 0xFFFFD36C : 0xFF84E3CF;
        if (boss) {
            gui.fill(x - 3, y - 2, x - 1, y + 3, color);
            gui.fill(x + 2, y - 2, x + 4, y + 3, color);
            gui.fill(x, y - 3, x + 1, y + 3, color);
            gui.fill(x - 3, y + 1, x + 4, y + 4, color);
        } else {
            gui.fill(x - 3, y - 3, x - 1, y - 1, color);
            gui.fill(x, y - 4, x + 2, y - 2, color);
            gui.fill(x + 3, y - 2, x + 5, y, color);
            gui.fill(x - 2, y, x + 3, y + 3, color);
            gui.fill(x - 1, y + 3, x + 2, y + 4, color);
        }
    }

    private static void renderFountain(GuiGraphicsExtractor gui, int x, int y, int color, int size) {
        if (renderTeamIcon(gui, FOUNTAIN_ICON, FOUNTAIN_ACCENT, x, y, size, color)) return;
        gui.fill(x - 4, y - 4, x + 5, y + 5, 0xDD080B0D);
        gui.fill(x - 3, y + 1, x + 4, y + 3, color);
        gui.fill(x - 2, y + 3, x + 3, y + 4, color);
        gui.fill(x, y - 3, x + 1, y + 1, 0xFFDCF9FF);
        gui.fill(x - 2, y - 2, x + 3, y - 1, 0xFFDCF9FF);
    }

    private static void renderLegend(GuiGraphicsExtractor gui, Font font, int x, int y) {
        for (int kind : new int[]{8, 9, 10}) {
            if (kind == 10) renderFountain(gui, x + 4, y + 4, GUARDIAN, 10);
            else renderCamp(gui, x + 4, y + 4, kind == 9, 10);
            Component label = Component.translatable("hud.myriad.minimap_" + switch (kind) {
                case 8 -> "camp";
                case 9 -> "boss";
                default -> "fountain";
            });
            gui.text(font, label, x + 11, y, 0xFFD8E4DC);
            x += 17 + font.width(label);
        }
    }

    static void renderPlayerFace(GuiGraphicsExtractor gui, NetworkSetup.MinimapMarker marker,
            int centerX, int centerY, int size, int color, boolean self) {
        int x = centerX - size / 2;
        int y = centerY - size / 2;
        gui.fill(x - 2, y - 2, x + size + 2, y + size + 2, self ? 0xFFFFFFFF : 0xFF10151A);
        gui.fill(x - 1, y - 1, x + size + 1, y + size + 1, color);
        PlayerSkin skin = skin(marker.playerId());
        PlayerFaceExtractor.extractRenderState(gui, skin, x, y, size);
    }

    private static PlayerSkin skin(java.util.UUID id) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && minecraft.player.getUUID().equals(id)) return minecraft.player.getSkin();
        if (minecraft.getConnection() != null) {
            var info = minecraft.getConnection().getPlayerInfo(id);
            if (info != null && info.getSkin() != null) return info.getSkin();
        }
        return DefaultPlayerSkin.get(id);
    }

    static boolean sprite(GuiGraphicsExtractor gui, Identifier icon, int centerX, int centerY, int size, int color) {
        var atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.GUI);
        if (atlas.getSprite(icon) == atlas.missingSprite()) return false;
        gui.blitSprite(RenderPipelines.GUI_TEXTURED, icon, centerX - size / 2, centerY - size / 2, size, size, color);
        return true;
    }

    private static boolean renderTeamIcon(GuiGraphicsExtractor gui, Identifier base, Identifier accent,
            int centerX, int centerY, int size, int color) {
        if (!sprite(gui, base, centerX, centerY, size, color)) return false;
        if (accent != null) sprite(gui, accent, centerX, centerY, size, (color & 0xFF000000) | 0xFFFFFF);
        return true;
    }

    private static void renderIcon(GuiGraphicsExtractor gui, Identifier icon, Identifier accent, int centerX, int centerY,
            int size, int color) {
        if (renderTeamIcon(gui, icon, accent, centerX, centerY, size, color)) return;
        int x = centerX - size / 2;
        int y = centerY - size / 2;
        gui.fill(x - 1, y - 1, x + size + 1, y + size + 1, 0xDD080B0D);
        gui.fill(x, y, x + size, y + size, color);
    }

    /** 轻量战场示意底图：固定十余个矩形，不再逐像素绘制或扫描世界地形。 */
    private static void renderSchematic(GuiGraphicsExtractor gui, int left, int top, int width, int height) {
        gui.fill(left, top, left + width, top + height, opacity(0xE5222926));
        gui.fill(left, top, left + width, top + 1, 0xFFB99B5D);
        gui.fill(left, top + height - 1, left + width, top + height, 0xFFB99B5D);
        gui.fill(left, top, left + 1, top + height, 0xFFB99B5D);
        gui.fill(left + width - 1, top, left + width, top + height, 0xFFB99B5D);
        for (int i = 1; i < 4; i++) {
            int gx = left + width * i / 4;
            int gy = top + height * i / 4;
            gui.fill(gx, top + 1, gx + 1, top + height - 1, 0x287D917F);
            gui.fill(left + 1, gy, left + width - 1, gy + 1, 0x287D917F);
        }
    }

    private record Segment(int x, int y, int length, float angle) {}
    private record Lanes(MinimapProjection projection, MinimapViewport view,
            List<NetworkSetup.MinimapPathPoint> paths, List<Segment> lines) {}
    private static Lanes lanes;

    private static void renderPaths(GuiGraphicsExtractor gui, List<NetworkSetup.MinimapPathPoint> paths,
            MinimapProjection projection, MinimapViewport view) {
        if (paths.isEmpty()) return;
        if (lanes == null || !view.equals(lanes.view) || !projection.equals(lanes.projection) || !paths.equals(lanes.paths)) {
            var points = new ArrayList<>(paths);
            points.sort(Comparator.comparingInt(NetworkSetup.MinimapPathPoint::lane)
                    .thenComparingInt(NetworkSetup.MinimapPathPoint::order));
            var lines = new ArrayList<Segment>();
            for (int i = 1; i < points.size(); i++) {
                var a = points.get(i-1);
                var b = points.get(i);
                if (a.lane() != b.lane()) continue;
                var from = view.project(projection, a.x(), a.z());
                var to = view.project(projection, b.x(), b.z());
                if (from == null || to == null) continue;
                int x = from.x(view), y = from.y(view);
                lines.add(segment(x, y, to.x(view), to.y(view)));
            }
            lanes = new Lanes(projection, view, List.copyOf(paths), lines);
        }
        for (var line : lanes.lines) {
            poseLine(gui, line);
            gui.fill(0, -1, line.length+1, 2, opacity(0xB6182029));
            gui.fill(0, 0, line.length+1, 1, opacity(0xFFFFE3A0));
            gui.pose().popMatrix();
        }
    }

    private static Segment segment(int x, int y, int endX, int endY) {
        int dx = endX-x, dy = endY-y;
        return new Segment(x, y, (int)Math.round(Math.hypot(dx, dy)), (float)Math.atan2(dy, dx));
    }

    private static void poseLine(GuiGraphicsExtractor gui, Segment line) {
        gui.pose().pushMatrix();
        gui.pose().translate(line.x, line.y);
        gui.pose().rotate(line.angle);
    }

    static void drawLine(GuiGraphicsExtractor gui, int x1, int y1, int x2, int y2,
            int thickness, int color) {
        var line = segment(x1, y1, x2, y2);
        poseLine(gui, line);
        gui.fill(0, -thickness/2, line.length+1, (thickness+1)/2, color);
        gui.pose().popMatrix();
    }

    private static Identifier icon(String name) {
        return Identifier.fromNamespaceAndPath("myriad", "minimap/" + name);
    }

}
