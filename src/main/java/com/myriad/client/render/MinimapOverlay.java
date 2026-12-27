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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.DefaultPlayerSkin;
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
    private static final Identifier RANGED_ICON = icon("ranged_minion");
    private static final Identifier MAGIC_ICON = icon("magic_minion");
    private static final Identifier SIEGE_ICON = icon("siege_minion");
    private static final Identifier TOWER_ICON = icon("tower");
    private static final Identifier CRYSTAL_ICON = icon("crystal");

    public static void render(GuiGraphicsExtractor gui, Font font) {
        NetworkSetup.MinimapSnapshotPayload data = MinimapClientState.snapshot();
        if (data == null || !data.configured()) return;
        renderAt(gui, font, 0, 0, data, MinimapClientState.backdrop());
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
        if (Option.MAP_FRAME.on()) {
            if (Option.MAP_OPACITY.value() == 100) CombatHudOverlay.plate(gui, x, y, SIZE, SIZE);
            else gui.fill(x, y, x+SIZE, y+SIZE, opacity(0xEE0D1D2B));
        }

        var area = area(data, backdrop, x + 5, y + 5, SIZE - 10, SIZE - (enlarged ? 21 : 10));
        if (area == null) {
            if (enlarged) releasePointer();
            return;
        }
        renderMap(gui, font, data, area, enlarged, !enlarged);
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
        renderMap(gui, font, data, area, false, false);
    }

    private static void renderMap(GuiGraphicsExtractor gui, Font font, NetworkSetup.MinimapSnapshotPayload data,
            Area area, boolean enlarged, boolean compact) {
        var projection = area.projection();
        var texture = area.texture();
        var view = area.view();
        int left = view.left(), top = view.top(), width = view.width(), height = view.height();
        gui.enableScissor(left, top, left + width, top + height);
        var intel = data.sightSession() > 0 ? MinimapClientState.intel() : null;
        var eye = Minecraft.getInstance().getCameraEntity();
        var layout = compact && data.sightSession() > 0 && eye != null
                && Option.MAP_ROTATE.on()
                ? MapLayout.facing(view, projection, eye.getYRot()) : MapLayout.fixed(view);
        gui.pose().pushMatrix();
        layout.terrain(gui);
        if (texture != null) {
            gui.blit(RenderPipelines.GUI_TEXTURED, texture, left, top, 0, 0, width, height, width, height, opacity(0xFFFFFFFF));
        } else {
            renderSchematic(gui, left, top, width, height);
            renderPaths(gui, data.paths(), projection, left, top, width, height);
        }
        if (data.sightSession() > 0) MapDetails.fog(gui, view, intel);
        gui.pose().popMatrix();
        // 建筑与兵线先画，玩家头像最后画，混战时仍能一眼找到队友。
        for (NetworkSetup.MinimapMarker marker : data.markers()) {
            if (marker.kind() <= 1 || data.sightSession() > 0 && marker.kind() == MapSystem.RESPAWNING) continue;
            var anchor = view.project(projection, marker.x(), marker.z());
            if (anchor == null) continue;
            var pos = layout.pixel(anchor);
            gui.pose().pushMatrix();
            gui.pose().translate(pos.x()-anchor.x(view), pos.y()-anchor.y(view));
            renderMarker(gui, marker, projection, left, top, width, height);
            gui.pose().popMatrix();
        }
        if (data.sightSession() > 0) MapDetails.layers(gui, font, data, area, layout, intel);
        else for (NetworkSetup.MinimapMarker marker : data.markers()) {
            if (marker.kind() > 1) continue;
            renderMarker(gui, marker, projection, left, top, width, height);
        }
        if (Option.MAP_TIMERS.on()) for (RiftCrabMarker crab : data.crabs()) {
            renderCrabStatus(gui, font, crab, projection, left, top, width, height);
        }
        for (var signal : TeamSignalClient.mapSignals(data.mapVersion())) {
            var point = view.project(projection, signal.x(), signal.z());
            if (point == null) continue;
            var pos = layout.pixel(point);
            int px = pos.x(), py = pos.y();
            int ticks = TeamSignalClient.remaining(signal);
            int color = MapPalette.intent(signal.kind(), com.myriad.game.signal.SignalChoice.get(signal.kind()).color());
            boolean motion = !Option.MAP_LOW.on() && Option.ANIMATIONS.on() && !com.myriad.client.LobbyClient.reducedMotion();
            int radius = motion && ticks > 92 ? 4 + (ticks-92)/2 : 4;
            if (motion && ticks < 20) color = (color & 0xFFFFFF) | (70 + ticks*9) << 24;
            TeamSignalClient.glyph(gui, px, py, color, radius, signal.kind());
            gui.fill(px-5, py+6, px-5+Math.ceilDiv(ticks,10), py+7, color);
            if (signal.acknowledgements() > 0) {
                String label = "✓ " + signal.acknowledgements();
                int span = font.width(label);
                int tx = px + 8 + span <= view.right() ? px + 7 : px - span - 7;
                int ty = Math.clamp(py - 4, top, Math.max(top, view.bottom() - font.lineHeight));
                gui.fill(tx - 1, ty - 1, tx + span + 1, ty + font.lineHeight, 0xEC071B26);
                gui.text(font, label, tx, ty, 0xFF95F9DF);
            }
        }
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
        for (int i = 0; i < view.cut(); i++) {
            int inset = view.cut() - i;
            mask(gui, view, top + i, inset);
            mask(gui, view, view.bottom() - i, inset);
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
        Identifier texture = backdrop.withPath("textures/gui/" + backdrop.getPath() + ".png");
        return Minecraft.getInstance().getResourceManager().getResource(texture).isPresent() ? texture : null;
    }

    private static void renderMarker(GuiGraphicsExtractor gui, NetworkSetup.MinimapMarker marker,
            MinimapProjection projection, int left, int top, int width, int height) {
            double[] uv = projection.project(marker.x(), marker.z());
            if (uv[0] < 0 || uv[0] > 1 || uv[1] < 0 || uv[1] > 1) return;
            int px = left + (int) Math.round(uv[0] * (width - 1));
            int py = top + (int) Math.round(uv[1] * (height - 1));
            int color = MapPalette.side(marker.factionId());
            switch (marker.kind()) {
                case 0, 1 -> {
                    boolean self = marker.kind() == 1;
                    int size = self ? 10 : 8;
                    renderPlayerFace(gui, marker, px, py, size, color, self);
                    renderHeading(gui, projection, marker, px, py, size, width, height, self ? 0xFFFFEBB3 : color, 0);
                }
                case MapSystem.WARD -> {
                    gui.fill(px-3, py-2, px+4, py+3, 0xEE092238);
                    gui.fill(px-2, py-1, px+3, py+2, 0xFF8EEEDA);
                    gui.fill(px, py-1, px+1, py+2, 0xFF06131F);
                }
                case MapSystem.RESPAWNING -> {
                    for (int i=-2; i<=2; i++) {
                        gui.fill(px+i, py-8+i, px+i+1, py-7+i, 0xFFE6E8EB);
                        gui.fill(px-i, py-8+i, px-i+1, py-7+i, 0xFFE6E8EB);
                    }
                }
                case 2 -> renderIcon(gui, MELEE_ICON, px, py, 7, color);
                case 3 -> renderIcon(gui, RANGED_ICON, px, py, 7, color);
                case 4 -> renderIcon(gui, TOWER_ICON, px, py, 10, color);
                case 5 -> renderIcon(gui, CRYSTAL_ICON, px, py, 12, color);
                case 6 -> renderIcon(gui, MAGIC_ICON, px, py, 8, color);
                case 7 -> renderIcon(gui, SIEGE_ICON, px, py, 9, color);
                case NetworkSetup.MinimapMarker.CAMP -> renderCamp(gui, px, py, false);
                case NetworkSetup.MinimapMarker.BOSS -> renderCamp(gui, px, py, true);
                case NetworkSetup.MinimapMarker.FOUNTAIN -> renderFountain(gui, px, py, color);
                default -> { }
            }
    }

    static void renderHeading(GuiGraphicsExtractor gui, MinimapProjection projection,
            NetworkSetup.MinimapMarker marker, int x, int y, int face, int width, int height, int color, double angle) {
        float yaw = marker.yaw();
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
        double offset = (face * .5 + 2.5) / Math.max(Math.abs(direction[0]), Math.abs(direction[1]));
        gui.pose().pushMatrix();
        gui.pose().translate((float) (x + direction[0] * offset), (float) (y + direction[1] * offset));
        gui.pose().rotate((float) Math.atan2(-direction[0], direction[1]));
        int outline = 0xFF10151A;
        int span = marker.kind() == 1 ? 3 : 2;
        gui.fill(-span - 1, 0, span + 1, 2, outline);
        gui.fill(-span, 2, span, 3, outline);
        gui.fill(-1, 3, 1, 5, outline);
        gui.fill(-span, 1, span, 2, color);
        gui.fill(1 - span, 2, span - 1, 3, color);
        gui.fill(-1, 3, 1, 4, color);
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
            int clawX = Math.clamp(x + 5, left + 2, Math.max(left + 2, left + width - 9));
            int clawY = Math.clamp(y - 2, top + 3, Math.max(top + 3, top + height - 5));
            gui.fill(clawX - 1, clawY - 3, clawX + 8, clawY + 4, 0xEE101811);
            gui.fill(clawX, clawY - 2, clawX + 2, clawY + 1, 0xFFADF09A);
            gui.fill(clawX + 5, clawY - 2, clawX + 7, clawY + 1, 0xFFADF09A);
            gui.fill(clawX + 1, clawY, clawX + 6, clawY + 3, 0xFFADF09A);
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

    /** Small code-drawn pixel symbols: no world scans, textures or extra render passes. */
    private static void renderCamp(GuiGraphicsExtractor gui, int x, int y, boolean boss) {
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

    private static void renderFountain(GuiGraphicsExtractor gui, int x, int y, int color) {
        gui.fill(x - 4, y - 4, x + 5, y + 5, 0xDD080B0D);
        gui.fill(x - 3, y + 1, x + 4, y + 3, color);
        gui.fill(x - 2, y + 3, x + 3, y + 4, color);
        gui.fill(x, y - 3, x + 1, y + 1, 0xFFDCF9FF);
        gui.fill(x - 2, y - 2, x + 3, y - 1, 0xFFDCF9FF);
    }

    private static void renderLegend(GuiGraphicsExtractor gui, Font font, int x, int y) {
        for (int kind : new int[]{8, 9, 10}) {
            if (kind == 10) renderFountain(gui, x + 4, y + 4, GUARDIAN);
            else renderCamp(gui, x + 4, y + 4, kind == 9);
            Component label = Component.translatable("hud.myriad.minimap_" + switch (kind) {
                case 8 -> "camp";
                case 9 -> "boss";
                default -> "fountain";
            });
            gui.text(font, label, x + 11, y, 0xFFD8E4DC);
            x += 17 + font.width(label);
        }
    }

    private static void renderPlayerFace(GuiGraphicsExtractor gui, NetworkSetup.MinimapMarker marker,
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

    private static void renderIcon(GuiGraphicsExtractor gui, Identifier icon, int centerX, int centerY,
            int size, int color) {
        int x = centerX - size / 2;
        int y = centerY - size / 2;
        gui.fill(x - 1, y - 1, x + size + 1, y + size + 1, 0xDD080B0D);
        gui.fill(x, y, x + size, y + size, color);
        gui.blitSprite(RenderPipelines.GUI_TEXTURED, icon, x, y, size, size);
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

    private static void renderPaths(GuiGraphicsExtractor gui, List<NetworkSetup.MinimapPathPoint> paths,
            MinimapProjection projection, int left, int top, int width, int height) {
        for (int lane = 0; lane < 3; lane++) {
            List<NetworkSetup.MinimapPathPoint> points = new ArrayList<>();
            for (NetworkSetup.MinimapPathPoint point : paths) if (point.lane() == lane) points.add(point);
            points.sort(Comparator.comparingInt(NetworkSetup.MinimapPathPoint::order));
            for (int i = 1; i < points.size(); i++) {
                double[] from = projection.project(points.get(i - 1).x(), points.get(i - 1).z());
                double[] to = projection.project(points.get(i).x(), points.get(i).z());
                int x1 = left + (int) Math.round(from[0] * (width - 1));
                int y1 = top + (int) Math.round(from[1] * (height - 1));
                int x2 = left + (int) Math.round(to[0] * (width - 1));
                int y2 = top + (int) Math.round(to[1] * (height - 1));
                drawLine(gui, x1, y1, x2, y2, 3, 0xB52B342D);
                drawLine(gui, x1, y1, x2, y2, 1, 0xFFD0B36B);
            }
        }
    }

    static void drawLine(GuiGraphicsExtractor gui, int x1, int y1, int x2, int y2,
            int thickness, int color) {
        int dx = x2 - x1;
        int dy = y2 - y1;
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        if (steps == 0) steps = 1;
        int half = thickness / 2;
        for (int i = 0; i <= steps; i++) {
            int x = Math.round(x1 + dx * (i / (float) steps));
            int y = Math.round(y1 + dy * (i / (float) steps));
            gui.fill(x - half, y - half, x - half + thickness, y - half + thickness, color);
        }
    }

    private static Identifier icon(String name) {
        return Identifier.fromNamespaceAndPath("myriad", "minimap/" + name);
    }

}
