package com.myriad.client.render;

import com.myriad.client.render.MapLayout.Center;
import com.myriad.client.render.MapLayout.Pin;
import com.myriad.game.arena.MapSystem;
import java.util.ArrayList;
import java.util.List;

/** One resident-map frame. The interactive map keeps its own hit targets and layout. */
public record MapPortraits(List<Icon> icons, List<Group> groups) {
    public enum Form { PORTRAIT, SMALL, SYMBOL, ARROW, RESPAWN }

    public record Icon(Pin pin, Form form, int face) {
        int radius() {
            return switch (form) {
                case PORTRAIT -> face / 2 + 3;
                case SMALL -> face / 2 + 1;
                case SYMBOL -> 3;
                case ARROW -> 5;
                case RESPAWN -> 7;
            };
        }
    }

    public record Group(Center center, List<Pin> members, int allies) {
        public int enemies() { return members.size() - allies; }
    }

    private static final float OVERLAP = 5;
    // Absorb projection roundoff at an exact threshold, including rotated diagonals.
    private static final float EPSILON = .0001f;
    private static boolean self(Pin p) { return p.ally() != null && p.ally().kind() == 1; }
    private static boolean respawning(Pin p) { return p.ally() != null && p.ally().kind() == MapSystem.RESPAWNING; }

    private static float distance(Pin a, Pin b) {
        float dx = a.center().x() - b.center().x(), dy = a.center().y() - b.center().y();
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static boolean overlapsAll(Pin pin, List<Pin> members) {
        for (var other : members) if (distance(pin, other) + EPSILON >= OVERLAP) return false;
        return true;
    }

    public static MapPortraits arrange(List<Pin> pins, float scale) {
        var icons = new ArrayList<Icon>(pins.size());
        var groups = new ArrayList<Group>();
        int normal = 2 * Math.round(4 * scale), small = 2 * Math.round(3 * scale);
        // Use unrounded distances and the diagonal of each square. Turning the map cannot
        // turn a pair of stationary faces into a count just by changing their bearing.
        double fullGap = Math.sqrt(2) * (normal + 4);
        double smallGap = Math.sqrt(2) * (small + 2);
        var candidates = new ArrayList<Pin>();
        Pin owner = null;
        for (var pin : pins) {
            if (respawning(pin)) {
                icons.add(new Icon(pin, Form.RESPAWN, 0));
                continue;
            }
            float nearest = Float.POSITIVE_INFINITY;
            for (var other : pins) {
                if (pin != other && !respawning(other)) nearest = Math.min(nearest, distance(pin, other));
            }
            if (nearest + EPSILON >= fullGap) {
                icons.add(new Icon(pin, Form.PORTRAIT, normal + (self(pin) ? 2 : 0)));
            } else if (self(pin)) {
                owner = pin;
                icons.add(new Icon(pin, Form.ARROW, 0));
            } else if (nearest + EPSILON >= smallGap) {
                icons.add(new Icon(pin, Form.SMALL, small));
            } else if (nearest + EPSILON >= OVERLAP) {
                icons.add(new Icon(pin, Form.SYMBOL, 0));
            } else {
                candidates.add(pin);
            }
        }

        // Require pairwise overlap. A chain of heroes stretched down a lane is not one fight.
        // A lone contact directly under the gold arrow also needs a separate readable label.
        while (!candidates.isEmpty()) {
            var members = new ArrayList<Pin>();
            float x = 0, y = 0;
            int allies = 0;
            for (var it = candidates.iterator(); it.hasNext();) {
                var pin = it.next();
                if (!overlapsAll(pin, members)) continue;
                members.add(pin);
                it.remove();
                x += pin.center().x();
                y += pin.center().y();
                if (pin.ally() != null) allies++;
            }
            if (members.size() == 1 && (owner == null || distance(owner, members.getFirst()) + EPSILON >= OVERLAP)) {
                icons.add(new Icon(members.getFirst(), Form.SYMBOL, 0));
            } else {
                groups.add(new Group(new Center(x / members.size(), y / members.size()), members, allies));
            }
        }
        return new MapPortraits(icons, groups);
    }
}
