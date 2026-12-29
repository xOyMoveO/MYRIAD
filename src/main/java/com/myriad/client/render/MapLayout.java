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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    public List<Pin> compactPins(MinimapProjection map, List<MinimapMarker> markers, MapKnowledge intel, double now, int gap) {
        var pins = new ArrayList<Pin>(10);
        for (int kind : new int[]{1, 0, MapSystem.RESPAWNING}) {
            for (var m : markers) if (m.kind() == kind) {
                var motion = MinimapClientState.position(m, now);
                compactPin(pins, map, m.playerId(), motion, m, null);
            }
        }
        if (intel != null) for (var enemy : intel.frame().enemies()) {
            var motion = intel.position(enemy, now);
            if (motion != null) compactPin(pins, map, enemy.id(), motion, null, enemy);
        }
        // Preserve the source order and true anchors. Earlier portraits must leave room for
        // approaching contacts, otherwise a crossing can flip a late portrait across the group.
        var portraits = new Labels();
        for (int i = 0; i < pins.size(); i++) {
            var pin = pins.get(i);
            var pos = portraits.place(pin.center(), gap / 2, pins, i + 1);
            if (!pos.equals(pin.center())) {
                pins.set(i, new Pin(pin.id(), pin.anchor(), pos, pin.ally(), pin.enemy(), pin.yaw()));
            }
        }
        return pins;
    }

    private void compactPin(List<Pin> pins, MinimapProjection map, UUID id, MapMotion motion, MinimapMarker ally,
            MapIntelPayload.Contact enemy) {
        var anchor = view.project(map, motion.x(), motion.z());
        if (anchor == null) return;
        pins.add(new Pin(id, anchor, center(anchor), ally, enemy, motion.yaw()));
    }

    public record CampPin(Center center, boolean badgeLeft) {
        public Pixel pixel() { return center.rounded(); }
    }

    /** Keep both paw symbols and their timers readable. Never move their server or command positions.
     * Each mark moves at most half its width, so the original point stays under its own symbol. */
    public Map<MinimapMarker, CampPin> campPins(MinimapProjection map, List<MinimapMarker> markers) {
        var camps = new LinkedHashMap<MinimapMarker, CampPin>();
        for (var marker : markers) {
            if (marker.kind() != MinimapMarker.CAMP) continue;
            var anchor = view.project(map, marker.x(), marker.z());
            if (anchor != null) camps.put(marker, new CampPin(center(anchor), false));
        }
        var anchors = List.copyOf(camps.values());
        for (var entry : camps.entrySet()) {
            var pin = entry.getValue();
            for (var other : anchors) {
                if (other == pin) continue;
                float dx = pin.center.x - other.center.x, dy = pin.center.y - other.center.y;
                float distance = Math.max(Math.abs(dx), Math.abs(dy));
                if (distance == 0 || distance >= 12) continue;
                float push = Math.max(0, 9 - distance) / (2 * distance);
                float x = pin.center.x + push * dx, y = pin.center.y + push * dy;
                if (x < bounds.left()+4 || y < bounds.top()+4 || x > bounds.right()-4 || y > bounds.bottom()-4) continue;
                entry.setValue(new CampPin(new Center(x, y), dx < 0 || dx == 0 && dy < 0));
                break;
            }
        }
        return camps;
    }

    /** Local to one render. Only the symbol is moved. A leader keeps the anchor visible. */
    final class Labels {
        private static final int[] HORIZONTAL = {-1, 1, 0, 0, -1, 1, -1, 1};
        private static final int[] VERTICAL = {0, 0, -1, 1, -1, -1, 1, 1};
        private record Label(Center pos, int radius) {}
        private final List<Label> used = new ArrayList<>();

        void reserve(Center p, int radius) { used.add(new Label(p, radius)); }

        /** Timer text is wider than a pin. Keep it beside its own camp, outside the portraits. */
        Pixel timer(Pixel anchor, int width, boolean left) {
            for (int side = 0; side < 4; side++) {
                boolean useLeft = side == 0 ? left : !left;
                int x = side >= 2 ? anchor.x - width/2 : useLeft ? anchor.x - width - 8 : anchor.x + 8;
                int y = anchor.y + (side < 2 ? -4 : side == 2 ? -16 : 8);
                int x0 = x-1, y0 = y-1, x1 = x+width+1, y1 = y+9;
                if (x0 < bounds.left() || y0 < bounds.top() || x1 > bounds.right()+1 || y1 > bounds.bottom()+1)
                    continue;
                boolean clear = true;
                for (var label : used) {
                    if (label.pos.x+label.radius > x0 && label.pos.x-label.radius < x1
                            && label.pos.y+label.radius > y0 && label.pos.y-label.radius < y1) {
                        clear = false;
                        break;
                    }
                }
                if (clear) {
                    reserve(new Center(x + width*.5f, y + 4), Math.max(5, (width+3)/2));
                    return new Pixel(x, y);
                }
            }
            return null;
        }

        Center place(Center p, int radius) {
            return place(p, radius, List.of(), 0);
        }

        private Center place(Center p, int radius, List<Pin> pins, int next) {
            radius = Math.min(radius, (Math.min(bounds.width(), bounds.height())-1)/2);
            float x = Math.clamp(p.x, bounds.left()+radius, bounds.right()-radius);
            float y = Math.clamp(p.y, bounds.top()+radius, bounds.bottom()-radius);
            var chosen = new Center(x, y);
            if (!free(x, y, radius)) {
                // Slide along an occupied edge. Do not rotate the displacement around the map origin.
                float best = Float.POSITIVE_INFINITY;
                for (var other : used) {
                    int gap = radius + other.radius;
                    for (int side = 0; side < (pins.isEmpty() ? 4 : HORIZONTAL.length); side++) {
                        int dx = HORIZONTAL[side], dy = VERTICAL[side];
                        float cx = dx == 0 ? x : other.pos.x + dx*gap;
                        float cy = dy == 0 ? y : other.pos.y + dy*gap;
                        // A subpixel overlap at the end of a slide should not force a different side.
                        if (!pins.isEmpty() && side < 4) {
                            for (var neighbor : used) {
                                float ax = cx - neighbor.pos.x, ay = cy - neighbor.pos.y;
                                if (Math.max(Math.abs(ax), Math.abs(ay)) >= gap) continue;
                                if (dx == 0 && Math.abs(ax) >= gap-1) cx = neighbor.pos.x + Math.copySign(gap, ax);
                                if (dy == 0 && Math.abs(ay) >= gap-1) cy = neighbor.pos.y + Math.copySign(gap, ay);
                            }
                        }
                        float cost = (cx-x)*(cx-x) + (cy-y)*(cy-y);
                        if (cost >= best || cx < bounds.left()+radius || cx > bounds.right()-radius
                                || cy < bounds.top()+radius || cy > bounds.bottom()-radius || !free(cx, cy, radius)) continue;
                        // Charge the minimum squared distance that a later pin would have to slide.
                        // No prior frame state: a lost contact can never displace a current portrait.
                        for (int i = next; i < pins.size(); i++) {
                            var future = pins.get(i).center();
                            float distance = Math.max(Math.abs(cx-future.x), Math.abs(cy-future.y));
                            float overlap = Math.max(0, 2*radius - distance);
                            cost += overlap*overlap;
                        }
                        if (cost < best) {
                            best = cost;
                            chosen = new Center(cx, cy);
                        }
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
