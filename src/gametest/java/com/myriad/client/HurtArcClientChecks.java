package com.myriad.client;

import com.myriad.client.hud.CombatHudLayout.Bounds;
import com.myriad.client.hud.HurtArcs;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import java.io.IOException;
import java.nio.file.Files;
import com.myriad.combat.HurtDirection;
import com.myriad.combat.HurtDirection.Octant;
import com.myriad.combat.HurtDirection.Source;
import com.myriad.combat.HurtDirection.Weight;

final class HurtArcClientChecks {
    static void verify(ClientAssertions h) {
        legacyPreference(h);
        var state = new HurtArcs.Timeline();
        var east = new HurtDirection(Octant.EAST, Source.HERO, Weight.NORMAL);
        var shield = new HurtDirection(Octant.EAST, Source.PROJECTILE, Weight.SHIELD);
        var heavy = new HurtDirection(Octant.EAST, Source.TOWER, Weight.HEAVY);
        var west = new HurtDirection(Octant.WEST, Source.HERO, Weight.NORMAL);
        var north = new HurtDirection(Octant.NORTH, Source.HERO, Weight.NORMAL);
        for (int i = 0; i < 8; i++) {
            var direction = Octant.values()[i];
            for (int yaw = 0; yaw < 8; yaw++) {
                double angle = yaw * Math.PI / 4;
                double screen = HurtArcs.angle(direction, Math.sin(angle), -Math.cos(angle));
                h.assertTrue(Math.abs(Math.IEEEremainder(screen - (i - yaw) * 45, 360)) < .001,
                        "World octant " + i + " relative to camera " + yaw);
            }
        }
        h.assertTrue(HurtArcs.angle(Octant.EAST, 0, -1) == 90 && HurtArcs.angle(Octant.EAST, 1, 0) == 0,
                "An eastern hit is right while facing north, then up while facing east");
        state.accept(east, 0);
        state.accept(heavy, 10);
        state.accept(shield, 130);
        state.accept(west, 135);
        state.accept(HurtDirection.UNKNOWN, 140);
        h.assertTrue(has(state, heavy, 140) && has(state, west, 140), "120 ms merge, opposing arcs and unknown input");
        state.accept(north, 145);
        h.assertTrue(has(state, north, 145) && has(state, heavy, 145) && !has(state, west, 145),
                "A third signal keeps the heavy arc and newest normal arc");
        state.accept(new HurtDirection(Octant.SOUTH, Source.HERO, Weight.SHIELD), 150);
        h.assertTrue(has(state, north, 150) && has(state, heavy, 150), "A shield tap cannot replace stronger cues");
        h.assertTrue(has(state, heavy, 459) && !has(state, heavy, 460) && has(state, north, 464) && !has(state, north, 465),
                "Heavy and ordinary arcs expire at 450 and 320 milliseconds, respectively");
        state.accept(east, 500);
        state.accept(west, 500);
        state.accept(north, 500);
        h.assertTrue(has(state, north, 500) && has(state, west, 500) && !has(state, east, 500),
                "Arrival order breaks same-millisecond ties");
        state.clear();
        h.assertTrue(state.get(0, 501) == null && state.get(1, 501) == null, "Reset drops all stale directions");
        var arc = new HurtArcs.Arc(heavy, 1);
        var right = HurtArcs.place(arc, 1, 90, 800, 450);
        h.assertTrue(right.x() == 712 && right.y() == 225, "Unobstructed placement is 78% of distance to edge");
        var up = HurtArcs.place(arc, 1, 0, 800, 450);
        var down = HurtArcs.place(arc, 1, 180, 800, 450, new Bounds(280, 360, 240, 90));
        var left = HurtArcs.place(arc, 1, -90, 800, 450, new Bounds(0, 80, 150, 230));
        h.assertTrue(up.y() < 225 && down.y() < 349 && down.y() > 225 && left.x() > 161 && left.x() < 400,
                "Combat panel, minimap and team area move cues inward without mirroring them");
    }

    private static void legacyPreference(ClientAssertions h) {
        try {
            var dir = Files.createTempDirectory("myriad-hurt-");
            var file = dir.resolve("myriad-client.json");
            try {
                Files.writeString(file, """
                        {"hudVersion":2,"hud":{},"options":{"HURT":0,"ANIMATIONS":0}}
                        """);
                var old = new ClientPreferences(dir, 800, 450);
                h.assertTrue(old.value(Option.HURT) == 0 && old.value(Option.HURT_DIRECTION) == 0
                        && old.value(Option.ANIMATIONS) == 0, "An old disabled flash never enables the new direction");
                old.change(Option.HURT, 1);
                var reopened = new ClientPreferences(dir, 320, 180);
                h.assertTrue(reopened.value(Option.HURT) == 1 && reopened.value(Option.HURT_DIRECTION) == 0,
                        "Direction can remain disabled independently after reopening and rescaling");
            } finally {
                Files.deleteIfExists(file);
                try (var backups = Files.newDirectoryStream(dir, "myriad-client.before-settings-*.json")) {
                    for (var backup : backups) Files.deleteIfExists(backup);
                }
                Files.deleteIfExists(dir);
            }
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static boolean has(HurtArcs.Timeline t, HurtDirection hit, long now) {
        for (int i = 0; i < 2; i++) if (t.get(i, now) != null && t.get(i, now).hit().equals(hit)) return true;
        return false;
    }
}
