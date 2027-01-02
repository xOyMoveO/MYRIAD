package com.myriad.client.input;

import com.myriad.client.TeamSignalClient.MapSignal;
import com.myriad.client.render.MinimapViewport;
import com.myriad.client.render.MapLayout;
import com.myriad.network.payload.MapIntelPayload;
import com.myriad.client.render.MinimapViewport.Point;
import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.SignalStatus;
import com.myriad.game.signal.SignalWheelGeometry;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.network.MinimapProjection;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.payload.SignalAckRequest.Reply;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.util.Util;

/** One frozen target per draft. Refreshes can invalidate a target but cannot move a submitted point. */
public final class TacticalMapGesture {
    public static final int ENEMY = -2;
    public record Target(Point point, int facility, MapSignal signal, UUID ally, int order,
            MapLayout.Pixel pixel, long session, long observed) {
        Target(Point point, int facility, MapSignal signal, UUID ally, int order) {
            this(point, facility, signal, ally, order, null, 0, 0);
        }
        int x(MinimapViewport view) { return pixel == null ? point.x(view) : pixel.x(); }
        int y(MinimapViewport view) { return pixel == null ? point.y(view) : pixel.y(); }
    }
    public record Command(Point point, int kind, long acknowledge, Reply reply, SignalStatus status,
            long session, long observed) {
        Command(Point point, int kind, long acknowledge, Reply reply, SignalStatus status) {
            this(point, kind, acknowledge, reply, status, 0, 0);
        }
    }
    public record Share(SignalStatus status, int seconds) {}

    private static final int DRAG = 5;
    private static final int[] CONTEXT = {SignalChoice.VISION, SignalChoice.SUSPECTED_WARD, SignalChoice.DEFEND,
            SignalChoice.MOVING, SignalChoice.RECALL};
    private final MinimapViewport view;
    private final UUID player;
    private final boolean expanded;
    private final LongSupplier clock;
    private List<Target> targets = List.of();
    private java.util.function.ToIntFunction<Point> terrainDistance = point -> Integer.MAX_VALUE;

    /** Squared GUI distance to a public floor marker. A contact, reply or explicit focus
     * remains protected even when another layer overlaps its icon. */
    public void terrainDistance(java.util.function.ToIntFunction<Point> distance) {
        terrainDistance=distance;
    }
    private double x, y, pressX, pressY;
    private Target pressed, tabbed;
    private long started;
    private boolean dragged, submitted, menu, invalid;
    private int selected = -1;
    private Share share;

    public TacticalMapGesture(MinimapViewport view, UUID player) {
        this(view, player, true, Util::getMillis);
    }

    public TacticalMapGesture(MinimapViewport view, UUID player, boolean expanded, LongSupplier clock) {
        this.view = view;
        this.player = player;
        this.expanded = expanded;
        this.clock = clock;
        x = (view.left() + view.right()) / 2.0;
        y = (view.top() + view.bottom()) / 2.0;
    }

    public int x() { return (int) Math.round(x); }
    public int y() { return (int) Math.round(y); }
    public boolean expanded() { return expanded; }
    public boolean submitted() { return submitted; }
    public boolean dragging() { return pressed != null && dragged; }
    public boolean expired() { return invalid; }
    public Share share() { return share; }
    // Latch once per input or preview, so the sector count cannot change halfway through a draw.
    private void updateHold() {
        if (pressed != null && expanded && !dragged && !menu && clock.getAsLong() - started >= 300
                && (pressed.signal == null || !pressed.signal.sender().equals(player))) menu = true;
    }

    public boolean menu() { return menu; }
    public boolean replies() {
        Target locked = pressed != null ? pressed : tabbed;
        return locked != null && locked.signal != null;
    }
    public int choices() { return !menu() ? 7 : replies() ? Reply.values().length : CONTEXT.length; }
    public int order(int i) { return !menu ? i : CONTEXT[i]; }
    public int selection() { return pressed != null && (dragged || menu()) ? sector() : selected; }

    public void targets(MinimapProjection projection, List<MinimapMarker> markers, List<MapSignal> signals) {
        targets(projection, markers, signals, 0, Set.of());
    }

    public void targets(MinimapProjection projection, List<MinimapMarker> markers, List<MapSignal> signals,
            int faction, Set<UUID> lowAllies) {
        targets(projection, markers, signals, faction, lowAllies, null);
    }

    public void targets(MinimapProjection projection, List<MinimapMarker> markers, List<MapSignal> signals,
            int faction, Set<UUID> lowAllies, MapIntelPayload intel) {
        var next = new ArrayList<Target>();
        for (var signal : signals.reversed()) {
            var point = view.project(projection, signal.x(), signal.z());
            if (point != null) next.add(new Target(point, -1, signal, null, -1));
        }
        if (expanded && intel != null) {
            for (var pin : MapLayout.fixed(view).pins(projection, markers, intel)) {
                if (pin.enemy() != null) {
                    next.add(new Target(pin.anchor(), ENEMY, null, pin.id(), TeamSignalKind.ATTACK.ordinal(),
                            pin.pixel(), intel.session(), intel.tick()));
                } else if (pin.ally().kind() == 0 && pin.ally().factionId() == faction && lowAllies.contains(pin.id())) {
                    next.add(new Target(pin.anchor(), 0, null, pin.id(), TeamSignalKind.HELP.ordinal(), pin.pixel(), 0, 0));
                }
            }
        }
        var camps = MapLayout.fixed(view).campPins(projection, markers);
        for (var marker : markers) {
            int order = TeamSignalKind.GATHER.ordinal();
            UUID ally = null;
            switch (marker.kind()) {
                case 0 -> {
                    if (intel != null || !expanded || faction <= 0 || marker.factionId() != faction || marker.playerId().equals(player)
                            || !lowAllies.contains(marker.playerId())) continue;
                    ally = marker.playerId();
                    order = TeamSignalKind.HELP.ordinal();
                }
                case 4 -> {
                    if (expanded && faction > 0 && marker.factionId() != 0)
                        order = marker.factionId() == faction ? SignalChoice.DEFEND : TeamSignalKind.ATTACK.ordinal();
                }
                case MinimapMarker.BOSS -> { if (expanded) order = TeamSignalKind.OBJECTIVE.ordinal(); }
                case 5, MinimapMarker.CAMP, MinimapMarker.FOUNTAIN -> {}
                default -> { continue; }
            }
            var point = view.project(projection, marker.x(), marker.z());
            if (point != null) {
                var camp = camps.get(marker);
                next.add(new Target(point, marker.kind(), null, ally, order, camp == null ? null : camp.pixel(), 0, 0));
            }
        }
        targets = next;
        var locked = pressed != null ? pressed : tabbed;
        if (locked != null && !blank(locked) && indexOf(locked) < 0) invalid = true;
    }

    public void move(double dx, double dy, int width, int height) {
        if (submitted || !Double.isFinite(dx) || !Double.isFinite(dy) || dx == 0 && dy == 0) return;
        x = Math.clamp(x + dx, 0, width - 1);
        y = Math.clamp(y + dy, 0, height - 1);
        if (pressed == null && !menu) {
            tabbed = null;
            invalid = false;
        }
        updateHold();
        if (pressed != null && !menu() && sector() >= 0) dragged = true;
    }

    private int sector() {
        return SignalWheelGeometry.sector(x - pressX, y - pressY, DRAG, choices());
    }

    private static boolean blank(Target t) { return t.signal == null && t.facility == -1; }

    private int indexOf(Target target) {
        if (target != null) for (int i = 0; i < targets.size(); i++) {
            Target candidate = targets.get(i);
            if (target.ally != null ? target.ally.equals(candidate.ally) && target.session == candidate.session
                    : target.signal == null ? target.equals(candidate)
                    : candidate.signal != null && candidate.signal.serial() == target.signal.serial()) return i;
        }
        return -1;
    }

    public void cycle() {
        if (pressed != null || submitted || !menu && targets.isEmpty()) return;
        if (menu) selected = (selected + 1) % choices();
        else {
            share = null;
            invalid = false;
            tabbed = targets.get((indexOf(tabbed) + 1) % targets.size());
            x = tabbed.x(view);
            y = tabbed.y(view);
        }
    }

    public void choose(int kind) {
        if (pressed == null && !submitted && kind >= 0 && kind < choices()) {
            share = null;
            selected = kind;
        }
    }

    public void openMenu() {
        if (!expanded || submitted || pressed != null) return;
        if (menu) { cancelDraft(); return; }
        var current = target();
        if (current == null || current.signal != null && current.signal.sender().equals(player)) return;
        share = null;
        selected = -1;
        tabbed = current;
        menu = true;
    }

    public Target target() {
        if (invalid) return null;
        Target locked = pressed == null ? tabbed : pressed;
        if (locked != null) {
            if (blank(locked)) return locked;
            int index = indexOf(locked);
            return index < 0 ? null : targets.get(index);
        }
        Point point = view.point(x(), y());
        if (point == null) return null;
        Target best = null;
        int distance = 50;
        for (var candidate : targets) {
            if (best != null && best.signal != null && candidate.signal == null) break;
            int dx = candidate.x(view) - x(), dy = candidate.y(view) - y();
            int squared = dx * dx + dy * dy;
            if (squared < distance) {
                best = candidate;
                distance = squared;
            }
        }
        if (best!=null && best.facility>0 && best.signal==null && best.ally==null
                && terrainDistance.applyAsInt(point)<distance) best=null;
        return best == null ? new Target(point, -1, null, null, TeamSignalKind.GATHER.ordinal()) : best;
    }

    public void press() {
        if (submitted || pressed != null || menu) return;
        share = null;
        pressed = target();
        pressX = x;
        pressY = y;
        started = clock.getAsLong();
        dragged = false;
    }

    public Command preview() {
        if (submitted || share != null) return null;
        updateHold();
        Target target = target();
        if (target == null) return null;
        int index = selection();
        if ((dragging() || menu()) && index < 0) return null;
        Point point = pressed == null ? target.point : pressed.point;
        if (target.signal != null && (menu() || index < 0)) {
            return target.signal.sender().equals(player) ? null : new Command(point, target.signal.kind(),
                    target.signal.serial(), menu() ? Reply.values()[index] : Reply.SEEN, null);
        }
        int kind = index < 0 ? target.order : order(index);
        var anchor = pressed == null ? target : pressed;
        return new Command(point, kind, 0, null, null, anchor.session, anchor.observed);
    }

    public Command confirm(boolean mouseRelease) {
        if (mouseRelease != (pressed != null)) return null;
        Command command = preview();
        if (mouseRelease) menu = false;
        pressed = null;
        dragged = false;
        submitted |= command != null;
        return command;
    }

    public Command status(Share current, boolean confirm) {
        if (!expanded || submitted || pressed != null) return null;
        if (confirm && current != null && current.equals(share)) {
            submitted = true;
            return new Command(null, -1, 0, null, share.status);
        }
        cancelDraft();
        share = current;
        return null;
    }

    public boolean cancelDraft() {
        boolean draft = pressed != null || menu || selected >= 0 || share != null || invalid;
        pressed = tabbed = null;
        dragged = menu = invalid = false;
        selected = -1;
        share = null;
        return draft;
    }

    public void rearm() {
        if (submitted) {
            cancelDraft();
            submitted = false;
        }
    }
}
