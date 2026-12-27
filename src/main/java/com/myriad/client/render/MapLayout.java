package com.myriad.client.render;

import com.myriad.client.render.MinimapViewport.Point;
import com.myriad.game.arena.MapSystem;
import com.myriad.network.MinimapProjection;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.payload.MapIntelPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Only terrain rotates. Pins are projected afterwards, keeping portraits, labels and hit tests upright. */
public record MapLayout(MinimapViewport view, double angle, double scale) {
    public record Pixel(int x, int y) {}
    public record Pin(UUID id, Point anchor, Pixel pixel, MinimapMarker ally, MapIntelPayload.Contact enemy) {}

    public static MapLayout fixed(MinimapViewport view) { return new MapLayout(view, 0, 1); }

    public static MapLayout facing(MinimapViewport view, MinimapProjection projection, float yaw) {
        if (!Float.isFinite(yaw)) return fixed(view);
        var d = projection.heading(projection.originX(), projection.originZ(), yaw, view.width(), view.height());
        double angle = -Math.PI / 2 - Math.atan2(d[1], d[0]);
        double c = Math.abs(Math.cos(angle)), s = Math.abs(Math.sin(angle));
        int w = view.width(), h = view.height();
        return new MapLayout(view, angle, Math.min(w / (w*c + h*s), h / (w*s + h*c)));
    }

    public void terrain(GuiGraphicsExtractor gui) {
        float cx = view.left() + view.width() * .5f, cy = view.top() + view.height() * .5f;
        gui.pose().translate(cx, cy);
        gui.pose().rotate((float) angle);
        gui.pose().scale((float) scale, (float) scale);
        gui.pose().translate(-cx, -cy);
    }

    public Pixel pixel(Point p) {
        int x = p.x(view), y = p.y(view);
        if (angle == 0) return new Pixel(x, y);
        double cx = (view.left() + view.right()) * .5, cy = (view.top() + view.bottom()) * .5;
        double dx = (x - cx) * scale, dy = (y - cy) * scale;
        return new Pixel((int) Math.round(cx + dx*Math.cos(angle) - dy*Math.sin(angle)),
                (int) Math.round(cy + dx*Math.sin(angle) + dy*Math.cos(angle)));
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
            if (pins.stream().noneMatch(p -> Math.abs(x - p.pixel.x) < 14 && Math.abs(y - p.pixel.y) < 14)) {
                chosen = new Pixel(x, y);
                break;
            }
        }
        pins.add(new Pin(id, anchor, chosen, ally, enemy));
    }
}
