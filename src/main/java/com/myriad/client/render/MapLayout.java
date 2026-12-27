package com.myriad.client.render;

import com.myriad.client.render.MinimapViewport.Point;
import com.myriad.client.state.MapKnowledge;
import com.myriad.client.state.MapMotion;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.arena.MapSystem;
import com.myriad.network.MinimapProjection;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.payload.MapIntelPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Only terrain rotates. Pins are projected afterwards, keeping portraits, labels and hit tests upright. */
public record MapLayout(MinimapViewport view, MinimapViewport bounds, double angle, double scale) {
    public record Pixel(int x, int y) {}
    public record Center(float x, float y) {
        Pixel rounded() { return new Pixel(Math.round(x), Math.round(y)); }
    }
    public record Pin(UUID id, Point anchor, Center center, MinimapMarker ally, MapIntelPayload.Contact enemy, float yaw) {
        public Pixel pixel() { return center.rounded(); }
    }

    public static MapLayout fixed(MinimapViewport view) { return new MapLayout(view, view, 0, 1); }

    public static MapLayout facing(MinimapViewport view, MinimapProjection projection, float yaw) {
        if (!Float.isFinite(yaw)) return fixed(view);
        var d = projection.heading(projection.originX(), projection.originZ(), yaw, view.width(), view.height());
        double angle = -Math.PI / 2 - Math.atan2(d[1], d[0]);
        // The resident slot is square. Fit the diagonal once so a turn never pumps the zoom.
        int w = view.width(), h = view.height(), size = Math.max(w, h);
        var bounds = new MinimapViewport(view.left() - (size-w)/2, view.top() - (size-h)/2, size, size, view.cut());
        return new MapLayout(view, bounds, angle, size / Math.hypot(w, h));
    }

    public void terrain(GuiGraphicsExtractor gui) {
        float cx = view.left() + view.width() * .5f, cy = view.top() + view.height() * .5f;
        gui.pose().translate(cx, cy);
        gui.pose().rotate((float) angle);
        gui.pose().scale((float) scale, (float) scale);
        gui.pose().translate(-cx, -cy);
    }

    public Pixel pixel(Point p) {
        return angle == 0 && scale == 1 ? new Pixel(p.x(view), p.y(view)) : center(p).rounded();
    }

    public Center center(Point p) {
        double x = view.left() + p.u() * (view.width() - 1);
        double y = view.top() + p.v() * (view.height() - 1);
        if (angle == 0 && scale == 1) return new Center((float)x, (float)y);
        double cx = (view.left() + view.right()) * .5, cy = (view.top() + view.bottom()) * .5;
        double dx = (x - cx) * scale, dy = (y - cy) * scale;
        return new Center((float)(cx + dx*Math.cos(angle) - dy*Math.sin(angle)),
                (float)(cy + dx*Math.sin(angle) + dy*Math.cos(angle)));
    }

    /** The resident HUD can move between samples. The interactive map below always targets the latest snapshot. */
    List<Pin> compactPins(MinimapProjection map, List<MinimapMarker> markers, MapKnowledge intel, double now, int gap) {
        var pins = new ArrayList<Pin>(10);
        var portraits = new Labels();
        for (int kind : new int[]{1, 0, MapSystem.RESPAWNING}) {
            for (var m : markers) if (m.kind() == kind) {
                var motion = MinimapClientState.position(m, now);
                compactPin(pins, portraits, map, m.playerId(), motion, m, null, gap);
            }
        }
        if (intel != null) for (var enemy : intel.frame().enemies()) {
            var motion = intel.position(enemy, now);
            if (motion != null) compactPin(pins, portraits, map, enemy.id(), motion, null, enemy, gap);
        }
        return pins;
    }

    private void compactPin(List<Pin> pins, Labels portraits, MinimapProjection map, UUID id, MapMotion motion, MinimapMarker ally,
            MapIntelPayload.Contact enemy, int gap) {
        var anchor = view.project(map, motion.x(), motion.z());
        if (anchor == null) return;
        var chosen = portraits.place(center(anchor), gap / 2);
        pins.add(new Pin(id, anchor, chosen, ally, enemy, motion.yaw()));
    }

    /** Local to one render. Only the symbol is moved. A leader keeps the anchor visible. */
    final class Labels {
        private record Label(Center pos, int radius) {}
        private final List<Label> used = new ArrayList<>();

        void reserve(Center p, int radius) { used.add(new Label(p, radius)); }

        Center place(Center p, int radius) {
            radius = Math.min(radius, (Math.min(bounds.width(), bounds.height())-1)/2);
            float x = Math.clamp(p.x, bounds.left()+radius, bounds.right()-radius);
            float y = Math.clamp(p.y, bounds.top()+radius, bounds.bottom()-radius);
            var chosen = new Center(x, y);
            if (!free(x, y, radius)) {
                // Slide along an occupied edge. Do not rotate the displacement around the map origin.
                float best = Float.POSITIVE_INFINITY;
                for (var other : used) {
                    int gap = radius + other.radius;
                    for (int side = 0; side < 4; side++) {
                        float cx = side < 2 ? other.pos.x + (side == 0 ? -gap : gap) : x;
                        float cy = side >= 2 ? other.pos.y + (side == 2 ? -gap : gap) : y;
                        float cost = (cx-x)*(cx-x) + (cy-y)*(cy-y);
                        if (cost >= best || cx < bounds.left()+radius || cx > bounds.right()-radius
                                || cy < bounds.top()+radius || cy > bounds.bottom()-radius || !free(cx, cy, radius)) continue;
                        best = cost;
                        chosen = new Center(cx, cy);
                    }
                }
            }
            reserve(chosen, radius);
            return chosen;
        }

        private boolean free(float x, float y, int radius) {
            for (var label : used) {
                float gap = radius+label.radius-.001f;
                if (Math.abs(x-label.pos.x) < gap && Math.abs(y-label.pos.y) < gap) return false;
            }
            return true;
        }
    }

    public List<Pin> pins(MinimapProjection map, List<MinimapMarker> markers, MapIntelPayload intel) {
        var pins = new ArrayList<Pin>();
        for (int kind : new int[]{1, 0, MapSystem.RESPAWNING}) {
            for (var m : markers) if (m.kind() == kind)
                place(pins, m.playerId(), view.project(map, m.x(), m.z()), m, null);
        }
        if (intel != null) for (var enemy : intel.enemies())
            place(pins, enemy.id(), view.project(map, enemy.x(), enemy.z()), null, enemy);
        return pins;
    }

    private void place(List<Pin> pins, UUID id, Point anchor, MinimapMarker ally, MapIntelPayload.Contact enemy) {
        if (anchor == null) return;
        var pos = pixel(anchor);
        var chosen = pos;
        double tangent = Math.atan2(pos.y - view.top() - view.height() * .5,
                pos.x - view.left() - view.width() * .5) + Math.PI / 2;
        for (int i = 0; i < 25; i++) {
            int radius = i == 0 ? 0 : i <= 8 ? 16 : 30;
            double a = tangent + (i - 1) * Math.PI / (i <= 8 ? 4 : 8);
            int x = pos.x + (int) Math.round(radius * Math.cos(a));
            int y = pos.y + (int) Math.round(radius * Math.sin(a));
            if (x < view.left() + 6 || y < view.top() + 6 || x > view.right() - 6 || y > view.bottom() - 6) continue;
            if (pins.stream().noneMatch(p -> Math.abs(x - p.center.x) < 14 && Math.abs(y - p.center.y) < 14)) {
                chosen = new Pixel(x, y);
                break;
            }
        }
        pins.add(new Pin(id, anchor, new Center(chosen.x, chosen.y), ally, enemy, ally == null ? Float.NaN : ally.yaw()));
    }
}
