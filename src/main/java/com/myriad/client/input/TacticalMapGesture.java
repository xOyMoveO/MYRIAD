package com.myriad.client.input;

import com.myriad.client.TeamSignalClient.MapSignal;
import com.myriad.client.render.MinimapViewport;
import com.myriad.client.render.MinimapViewport.Point;
import com.myriad.game.signal.SignalWheelGeometry;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.network.MinimapProjection;
import com.myriad.network.NetworkSetup.MinimapMarker;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One map-key hold owns at most one submission. Coordinates here are GUI pixels. */
public final class TacticalMapGesture {
    public record Target(Point point, int facility, MapSignal signal) {}
    public record Command(Point point, int kind, long acknowledge) {}

    private static final int DRAG = 5;
    private final MinimapViewport view;
    private final UUID player;
    private List<Target> targets = List.of();
    private double x, y, pressX, pressY;
    private Target pressed, tabbed;
    private boolean dragged, submitted;
    private int selected = -1;

    public TacticalMapGesture(MinimapViewport view, UUID player) {
        this.view = view;
        this.player = player;
        x = (view.left() + view.right()) / 2.0;
        y = (view.top() + view.bottom()) / 2.0;
    }

    public int x() { return (int) Math.round(x); }
    public int y() { return (int) Math.round(y); }
    public boolean submitted() { return submitted; }
    public boolean dragging() { return pressed != null && dragged; }

    /** Read solely the already delivered public facility positions and own team's signals. */
    public void targets(MinimapProjection projection, List<MinimapMarker> markers, List<MapSignal> signals) {
        var next = new ArrayList<Target>();
        for (var signal : signals.reversed()) {
            var point = view.project(projection, signal.x(), signal.z());
            if (point != null) next.add(new Target(point, -1, signal));
        }
        for (var marker : markers) {
            switch (marker.kind()) {
                case 4, 5, MinimapMarker.CAMP, MinimapMarker.BOSS, MinimapMarker.FOUNTAIN -> {
                    var point = view.project(projection, marker.x(), marker.z());
                    if (point != null) next.add(new Target(point, marker.kind(), null));
                }
            }
        }
        targets = next;
    }

    public void move(double dx, double dy, int width, int height) {
        if (submitted || !Double.isFinite(dx) || !Double.isFinite(dy) || dx == 0 && dy == 0) return;
        x = Math.clamp(x + dx, 0, width - 1);
        y = Math.clamp(y + dy, 0, height - 1);
        tabbed = null;
        if (pressed != null && sector() >= 0) dragged = true;
    }

    private int sector() { return SignalWheelGeometry.mapSector(x - pressX, y - pressY, DRAG); }

    /** Keep an explicit selection tied to the same serial through snapshot refreshes. */
    private int indexOf(Target target) {
        if (target != null) for (int i = 0; i < targets.size(); i++) {
            Target candidate = targets.get(i);
            if (target.signal == null ? target.equals(candidate)
                    : candidate.signal != null && candidate.signal.serial() == target.signal.serial()) return i;
        }
        return -1;
    }

    public void cycle() {
        if (targets.isEmpty() || pressed != null || submitted) return;
        tabbed = targets.get((indexOf(tabbed) + 1) % targets.size());
        x = tabbed.point.x(view);
        y = tabbed.point.y(view);
    }

    public void choose(int kind) {
        if (pressed == null && !submitted && TeamSignalKind.valid(kind)) selected = kind;
    }

    public Target target() {
        Target locked = pressed == null ? tabbed : pressed;
        if (locked != null) {
            if (locked.signal == null && locked.facility == -1) return locked;
            int index = indexOf(locked);
            return index < 0 ? null : targets.get(index);
        }
        Point point = view.point(x(), y());
        if (point == null) return null;
        Target best = null;
        int distance = 50;
        for (var candidate : targets) {
            if (best != null && best.signal != null && candidate.signal == null) break;
            int dx = candidate.point.x(view) - x(), dy = candidate.point.y(view) - y();
            int squared = dx * dx + dy * dy;
            if (squared < distance) {
                best = candidate;
                distance = squared;
            }
        }
        return best == null ? new Target(point, -1, null) : best;
    }

    public void press() {
        if (submitted || pressed != null) return;
        pressed = target();
        pressX = x;
        pressY = y;
        dragged = false;
    }

    public Command preview() {
        if (submitted) return null;
        Target target = target();
        if (target == null) return null;
        if (dragging()) {
            int kind = sector();
            return kind < 0 ? null : new Command(pressed.point, kind, 0);
        }
        if (selected < 0 && target.signal != null) {
            return target.signal.sender().equals(player) ? null
                    : new Command(target.point, target.signal.kind(), target.signal.serial());
        }
        return new Command(target.point, selected < 0 ? TeamSignalKind.GATHER.ordinal() : selected, 0);
    }

    public Command confirm(boolean mouseRelease) {
        if (mouseRelease != (pressed != null)) return null;
        Command command = preview();
        pressed = null;
        submitted |= command != null;
        return command;
    }
}
