package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.render.MapLayout;
import com.myriad.client.render.MapPalette;
import com.myriad.client.render.MapPortraits;
import com.myriad.client.render.MapPortraits.Form;
import com.myriad.game.arena.MapSystem;
import com.myriad.client.state.SignalFilter;
import com.myriad.client.state.MapKnowledge;
import com.myriad.client.state.MapMotion;
import com.myriad.network.payload.MapIntelPayload;
import com.myriad.client.TeamSignalClient.MapSignal;
import com.myriad.client.input.TacticalMapGesture;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.input.TacticalMapKeys;
import com.myriad.client.overlay.SignalGuidance;
import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.SignalStatus;
import com.myriad.network.payload.SignalAckRequest.Reply;
import com.myriad.network.payload.TeamSignalsPayload.Replies;
import java.util.Set;
import com.myriad.client.overlay.TacticalMapOverlay;
import com.myriad.client.render.MinimapViewport;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.network.MinimapProjection;
import com.myriad.network.NetworkSetup.MinimapMarker;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/** GUI-pixel and input rules on the physical client. No synthetic world or private entity list. */
final class TacticalMapChecks {
    private static final UUID SELF = new UUID(3, 1);
    private static final UUID ALLY = new UUID(3, 2);

    static void verify(ClientAssertions a) {
        for (int height : new int[]{168, 180, 200, 240, 320, 480, 1080}) {
            int panel = TacticalMapOverlay.panelHeight(height);
            a.assertTrue(panel >= 152 && panel <= height - 16 && panel <= 440,
                    "E1 all seven rows and outer frame fit at GUI height " + height);
        }
        a.assertTrue(TacticalMapOverlay.panelHeight(320) == 224 && TacticalMapOverlay.panelHeight(160) < 148,
                "E1 preserve normal projection and reject unusably small windows");
        var three = MinimapProjection.of(-145.5, -112.5, 146.5, -112.5, 146.5, 110.5, -145.5, 110.5);
        var five = MinimapProjection.of(4096, -256, 4608, -256, 4608, 256, 4096, 256);
        var mirror = MinimapProjection.of(80, 0, -80, 0, -80, 40, 80, 40);
        var rotated = MinimapProjection.of(1, 1, 61, 81, 21, 111, -39, 31);
        for (var map : List.of(three, five, mirror, rotated)) {
            for (boolean terrain : new boolean[]{true, false}) {
                for (int scale = 1; scale <= 4; scale++) {
                    int w = 740 / scale, h = 480 / scale;
                    var view = MinimapViewport.fit(11, 27, w, h, map, terrain);
                    a.assertTrue(terrain || view.width() == w && view.height() == h, "E1 missing texture fills schematic");
                    a.assertTrue(view.point(view.left(), view.top()) == null && view.point(view.right(), view.bottom()) == null,
                            "E1 chamfered corners are not map pixels");
                    a.assertTrue(view.point(view.left() - 1, 27 + h / 2) == null && view.point(11 + w / 2, view.bottom() + 1) == null,
                            "E1 letterbox and outside rejected");
                    for (int x : new int[]{view.left(), view.left() + view.cut(), 11 + w / 2, view.right() - view.cut(), view.right()}) {
                        for (int y : new int[]{view.top(), view.top() + view.cut(), 27 + h / 2, view.bottom() - view.cut(), view.bottom()}) {
                            var point = view.point(x, y);
                            if (point == null) continue;
                            var world = map.unproject(point.u(), point.v());
                            var result = view.project(map, world[0], world[1]);
                            a.assertTrue(result != null && Math.abs(result.x(view) - x) <= 1 && Math.abs(result.y(view) - y) <= 1,
                                    "E1 projection round trip " + x + "," + y);
                        }
                    }
                }
            }
        }
        a.assertTrue(MinimapProjection.of(0, 0, 1, 0, 2, 0, 3, 0) == null
                        && MinimapProjection.of(0, 0, 100, 0, Double.NaN, 55, 0, 55) == null
                        && MinimapViewport.fit(0, 0, 1, 8, five, true) == null
                        && MinimapViewport.fit(0, 0, 2, 100, mirror, true) == null
                        && five.unproject(-.01, 0) == null && five.unproject(0, 1.01) == null
                        && five.unproject(.5, Double.NaN) == null && five.unproject(Double.POSITIVE_INFINITY, .5) == null,
                "E1 invalid calibration, coordinates and subpixel map fail closed");
        gestures(a);
        expanded(a);
        sight(a);
        motion(a);
        frontline(a, three);
        portraitDensity(a);
        var old = new MapSignal(31, SELF, "X", 0, 10, 20, 80, new Replies(1, 0, 0, null));
        var fresh = new MapSignal(32, ALLY, "X", 0, 14, 20, 100, new Replies(0, 1, 0, null));
        var far = new MapSignal(33, ALLY, "X", 0, 18.1, 20, 100, Replies.NONE);
        var merged = SignalFilter.merge(List.of(old, fresh, far));
        a.assertTrue(merged.equals(List.of(fresh, far)) && merged.getFirst().acknowledgements() == 1,
                "E7 same-name contributors merge to one serial with its own counts");
        for (int mode = 0; mode < 5; mode++) {
            a.assertTrue(MapPalette.color(mode,true,0x123456,0x765432) != MapPalette.color(mode,false,0x123456,0x765432),
                    "E7 distinct team color " + mode);
        }
        a.assertTrue(MapPalette.color(4,true,0x123456,0) == 0xFF123456, "E7 custom colors preserve RGB");
        a.assertTrue(com.myriad.client.audio.SignalAudio.priority(5) > com.myriad.client.audio.SignalAudio.priority(3)
                && com.myriad.client.audio.SignalAudio.priority(3) > com.myriad.client.audio.SignalAudio.priority(0),
                "E6 danger precedes support and ordinary orders");
        bindings(a);
    }

    private static void gestures(ClientAssertions a) {
        var map = MinimapProjection.of(0, 0, 100, 0, 100, 100, 0, 100);
        var view = MinimapViewport.fit(10, 20, 201, 201, map, true);
        var ramp = new TacticalMapGesture(view, SELF);
        ramp.targets(map,List.of(new MinimapMarker(MinimapMarker.CAMP,0,53,50,SELF)),List.of());
        a.assertTrue(ramp.target().facility()==MinimapMarker.CAMP,"nearby camp without a world layer");
        ramp.terrainDistance(point->0);
        a.assertTrue(ramp.target().facility()==-1,"direct hit on the ramp beats a nearby camp");
        ramp.move(6,0,320,240);
        a.assertTrue(ramp.target().facility()==MinimapMarker.CAMP,"exact facility tie stays with the facility");
        var click = new TacticalMapGesture(view, SELF);
        click.press();
        click.move(4, 0, 320, 240);
        var gather = click.confirm(true);
        a.assertTrue(gather.kind() == TeamSignalKind.GATHER.ordinal() && gather.point().u() == .5
                && click.confirm(false) == null && click.confirm(true) == null, "E3 single click, one submission per hold");
        var cancel = new TacticalMapGesture(view, SELF);
        cancel.press();
        cancel.move(0, -5, 320, 240);
        a.assertTrue(cancel.dragging(), "E3 five GUI pixels begin selection");
        cancel.move(0, 5, 320, 240);
        a.assertTrue(cancel.confirm(true) == null && !cancel.submitted(), "E3 returning to center cancels");
        cancel.move(-200, 0, 320, 240);
        cancel.press();
        a.assertTrue(cancel.confirm(true) == null && cancel.confirm(false) == null, "E3 outside map sends nothing");
        for (var kind : TeamSignalKind.values()) {
            var drag = new TacticalMapGesture(view, SELF);
            drag.press();
            double angle = kind.ordinal() * Math.PI * 2 / 7;
            drag.move(25 * Math.sin(angle), -25 * Math.cos(angle), 320, 240);
            var command = drag.confirm(true);
            a.assertTrue(command.kind() == kind.ordinal() && command.point().u() == .5 && command.point().v() == .5,
                    "E3 drag locks press location " + kind);
        }
        var markers = List.of(new MinimapMarker(1, 1, 50, 50, SELF),
                new MinimapMarker(MinimapMarker.BOSS, 0, 50, 50, MinimapMarker.NO_PLAYER));
        var teammate = new MapSignal(7, ALLY, "Ally", 6, 51, 51, 100, new Replies(1, 0, 0, null));
        var ack = new TacticalMapGesture(view, SELF);
        ack.targets(map, markers, List.of(teammate));
        ack.press();
        a.assertTrue(ack.confirm(true).acknowledge() == 7 && ack.confirm(false) == null, "E2 teammate before facility");
        for (int kind = 7; kind < com.myriad.game.signal.SignalChoice.COUNT; kind++) {
            var humanOnly = new TacticalMapGesture(view, SELF);
            humanOnly.targets(map, markers, List.of(new MapSignal(42, ALLY, "Ally", kind, 50, 50, 100, Replies.NONE)));
            humanOnly.choose(kind);
            var reply = humanOnly.confirm(false);
            a.assertTrue(reply.acknowledge() == 42 && reply.kind() == kind,
                    "E2 extended wheel signals are reply targets, never remote orders");
        }
        var concurrent = new TacticalMapGesture(view, SELF);
        concurrent.targets(map, markers, List.of(teammate));
        concurrent.cycle();
        var ai = new MapSignal(8, new UUID(3, 3), "AI", 0, 51, 51, 100, Replies.NONE);
        concurrent.targets(map, markers, List.of(new MapSignal(7, ALLY, "Ally", 6, 51, 51, 95, new Replies(2, 0, 0, null)), ai));
        a.assertTrue(concurrent.confirm(false).acknowledge() == 7, "E2 later AI wheel ping cannot steal a Tab selection");
        var expired = new TacticalMapGesture(view, SELF);
        expired.targets(map, markers, List.of(teammate));
        expired.press();
        expired.targets(map, markers, List.of());
        a.assertTrue(expired.confirm(true) == null, "E2 expired reply cannot turn into a new ping");
        var keyboard = new TacticalMapGesture(view, SELF);
        keyboard.targets(map, markers, List.of(teammate));
        keyboard.cycle();
        a.assertTrue(keyboard.preview().acknowledge() == 7, "E2 Tab reaches a signal");
        keyboard.cycle();
        keyboard.choose(6);
        var order = keyboard.confirm(false);
        a.assertTrue(order.acknowledge() == 0 && order.kind() == 6 && order.point().u() == .5, "E3 Tab, 7, Enter on boss");
        var mine = new TacticalMapGesture(view, SELF);
        mine.targets(map, markers, List.of(new MapSignal(8, SELF, "Me", 6, 50, 50, 100, new Replies(1, 0, 0, null))));
        a.assertTrue(mine.confirm(false) == null, "E2 own signal is not a reply target");
    }

    private static void expanded(ClientAssertions a) {
        var map = MinimapProjection.of(0, 0, 100, 0, 100, 100, 0, 100);
        var view = MinimapViewport.fit(10, 20, 201, 201, map, true);
        long[] now = {0};
        var g = new TacticalMapGesture(view, SELF, true, () -> now[0]);
        for (int faction : new int[]{1, 2}) {
            g.targets(map, List.of(new MinimapMarker(4, faction, 50, 50, MinimapMarker.NO_PLAYER)),
                    List.of(), 1, Set.of());
            a.assertTrue(g.preview().kind() == (faction == 1 ? SignalChoice.DEFEND : 0), "E5 public towers");
        }
        var boss = List.of(new MinimapMarker(MinimapMarker.BOSS, 0, 50, 50, MinimapMarker.NO_PLAYER));
        g.targets(map, boss, List.of());
        a.assertTrue(g.preview().kind() == 6, "E5 boss default");
        g.press();
        g.move(0, -8, 320, 240);
        now[0] += 301;
        a.assertTrue(!g.menu() && g.confirm(true).kind() == 0, "E5 drag wins before timeout");
        g.rearm();
        g.move(0, 8, 320, 240);
        g.targets(map, List.of(new MinimapMarker(0, 2, 50, 50, ALLY)), List.of(), 1, Set.of(ALLY));
        a.assertTrue(g.preview().kind() == 2, "E2 no enemy hero targeting");
        var low = List.of(new MinimapMarker(0, 1, 50, 50, ALLY));
        g.targets(map, low, List.of(), 1, Set.of(ALLY));
        g.press();
        g.targets(map, List.of(new MinimapMarker(0, 1, 80, 80, ALLY)), List.of(), 1, Set.of(ALLY));
        a.assertTrue(g.preview().point().u() == .5 && g.preview().kind() == 3, "E5 low ally, frozen point");
        g.targets(map, low, List.of(), 1, Set.of());
        a.assertTrue(g.confirm(true) == null && g.expired(), "E5 recovery cancels instead of gathering");
        g.cancelDraft();
        for (int action : new int[]{9, 10, 8, 7, 11}) {
            g.openMenu();
            g.choose(List.of(9, 10, 8, 7, 11).indexOf(action));
            a.assertTrue(g.confirm(false).kind() == action, "E5 context " + action);
            g.rearm();
        }
        var ally = new MapSignal(12, ALLY, "Ally", 6, 50, 50, 90, Replies.NONE);
        g.targets(map, boss, List.of(ally));
        g.press();
        now[0] += 300;
        g.move(12, 8, 320, 240);
        a.assertTrue(g.menu() && g.confirm(true).reply() == Reply.COMING, "E5 long hold reply");
        g.rearm();
        for (var reply : Reply.values()) {
            g.cycle();
            g.openMenu();
            g.choose(reply.ordinal());
            a.assertTrue(g.confirm(false).reply() == reply, "E5 keyboard reply " + reply);
            g.rearm();
        }
        var first = new TacticalMapGesture.Share(SignalStatus.COOLDOWN, 2);
        var changed = new TacticalMapGesture.Share(SignalStatus.COOLDOWN, 1);
        a.assertTrue(g.status(first, true) == null && g.status(changed, true) == null && changed.equals(g.share())
                && g.status(changed, true).status() == SignalStatus.COOLDOWN && g.status(changed, true) == null,
                "E5 changed preview requires another confirmation");
        var legacy = new TacticalMapGesture(view, SELF, false, () -> now[0]);
        legacy.targets(map, boss, List.of());
        legacy.openMenu();
        a.assertTrue(!legacy.menu() && legacy.preview().kind() == 2, "E3 fallback");
        a.assertTrue(SignalGuidance.direction(0, 10, 0) == 0 && SignalGuidance.direction(-10, 0, 0) == 2
                && SignalGuidance.direction(10, 0, 0) == 6 && SignalGuidance.direction(0, 10, 180) == 4,
                "E5 camera-relative horizontal bearings");
    }

    private static void sight(ClientAssertions a) {
        var map = MinimapProjection.of(0, 0, 100, 0, 100, 100, 0, 100);
        var view = MinimapViewport.fit(10, 20, 201, 201, map, true);
        var state = new MapKnowledge();
        var enemy = new MapIntelPayload.Contact(ALLY, "shuo", 50, 50);
        var seen = new MapIntelPayload(4, 8, "dim", 1, 5, 100, -1, -1,
                java.util.Collections.nCopies(32, -1), List.of(enemy), List.of(), List.of());
        a.assertTrue(state.accept(seen, 100) && !state.accept(seen, 101), "E2 reject replay");
        var self = List.of(new MinimapMarker(1, 1, 50, 50, SELF));
        var pin = MapLayout.fixed(view).pins(map, self, seen).getLast();
        a.assertTrue(pin.pixel().x() != 110 || pin.pixel().y() != 120, "E1 separate overlapping pins");
        var g = new TacticalMapGesture(view, SELF);
        g.terrainDistance(point->0);
        g.targets(map, self, List.of(), 1, Set.of(), seen);
        g.move(pin.pixel().x()-g.x(), pin.pixel().y()-g.y(), 320, 240);
        g.press();
        a.assertTrue(g.preview().session() == 8 && g.preview().kind() == 0 && g.preview().point().u() == .5,
                "E2 displaced avatar sends only real anchor");
        for (long tick = 105; tick <= 140; tick += 5) {
            var hidden = new MapIntelPayload(4, 8, "dim", 1, 5, tick, tick-5, 1, List.of(0),
                    List.of(), List.of(), List.of());
            state.accept(hidden, tick);
            g.targets(map, self, List.of(), 1, Set.of(), hidden);
            a.assertTrue(state.row(0) == 0 && state.row(1) == -1 && state.memory(tick).size() == (tick < 140 ? 1 : 0),
                    "E2 memory measured from last authorization " + tick);
        }
        a.assertTrue(g.confirm(true) == null && !state.fresh(153), "E2 lost target cancels and stale fog expires");
        var gap = new MapIntelPayload(4, 8, "dim", 1, 5, 155, 150, 0, List.of(), List.of(), List.of(), List.of());
        a.assertTrue(!state.accept(gap, 155) && state.frame() == null, "E2 missing predecessor fails closed");
        for (int yaw = -180; yaw < 180; yaw += 15) {
            var rotated = MapLayout.facing(view, map, yaw);
            var center = rotated.pixel(new MinimapViewport.Point(.5, .5));
            a.assertTrue(center.x() == 110 && center.y() == 120 && rotated.scale() <= 1, "E1 stable rotation center");
        }
    }

    private static void frontline(ClientAssertions a, MinimapProjection map) {
        var view = MinimapViewport.fit(5, 5, 144, 144, map, true);
        var layout = MapLayout.fixed(view);
        var moving = new UUID(7, 3);
        for (float scale : new float[]{.75f, 1, 1.25f}) {
            var state = new MapKnowledge();
            MapLayout.Center prior = null;
            // Reproduce the six-seat crossing at every portrait scale. A lost portrait may not
            // occupy space (or bias a neighbour's placement) in the following frame.
            for (int i = 0; i <= 60; i++) {
                float dx = .4f * i - 12;
                var allies = List.of(new MinimapMarker(1, 1, .5f, .5f, SELF),
                        new MinimapMarker(0, 1, dx-59.5f, -17.5f, ALLY),
                        new MinimapMarker(0, 1, -4.5f, 2.5f, new UUID(7, 2)));
                state.accept(frame(100+i, 5, new MapIntelPayload.Contact(moving, "shuo", .5-dx, 27.5),
                        new MapIntelPayload.Contact(new UUID(7, 4), "hanze", 22.5, 3.5),
                        new MapIntelPayload.Contact(new UUID(7, 5), "yingxiao", 24.5, 6.5)), 100+i);
                var pins = layout.compactPins(map, allies, state, 100+i);
                var visible = MapPortraits.arrange(pins, scale);
                var enemy = pins.get(3);
                a.assertTrue(pins.size() == 6 && enemy.id().equals(moving)
                        && visible.icons().size() + visible.groups().stream().mapToInt(g -> g.members().size()).sum() == 6
                        && pins.stream().allMatch(p -> p.center().equals(layout.center(p.anchor())))
                        && enemy.anchor().equals(view.project(map, .5-dx, 27.5))
                        && (prior == null || Math.hypot(enemy.center().x()-prior.x(), enemy.center().y()-prior.y()) < 2),
                        "Frontline moving portrait must not jump across the crowd at scale " + scale);
                prior = enemy.center();
                if (i == 60) {
                    state.accept(frame(161, 5), 161);
                    var hidden = MapPortraits.arrange(layout.compactPins(map, allies, state, 161), scale);
                    a.assertTrue(hidden.equals(MapPortraits.arrange(layout.compactPins(map, allies, null, 161), scale)),
                            "Lost enemies cannot affect sizes, anchors or counts");
                }
            }
        }
        var pair = List.of(new MinimapMarker(MinimapMarker.CAMP, 0, -45.5f, -22.5f, MinimapMarker.NO_PLAYER),
                new MinimapMarker(MinimapMarker.CAMP, 0, -50.5f, -16.5f, MinimapMarker.NO_PLAYER));
        for (int width : new int[]{144, 220, 298, 480}) {
            var panel = MinimapViewport.fit(5, 5, width, width, map, true);
            var paired = MapLayout.fixed(panel).campPins(map, pair);
            var first = paired.get(pair.getFirst()).pixel();
            var second = paired.get(pair.getLast()).pixel();
            a.assertTrue(Math.max(Math.abs(first.x()-second.x()), Math.abs(first.y()-second.y())) >= 9,
                    "Separate both camp paws at width " + width);
            for (var m : pair) {
                var gesture = new TacticalMapGesture(panel, SELF);
                gesture.targets(map, pair, List.of());
                var pos = paired.get(m).pixel();
                gesture.move(pos.x()-gesture.x(), pos.y()-gesture.y(), width+10, width+10);
                gesture.press();
                var command = gesture.confirm(true);
                a.assertTrue(command != null && command.point().equals(panel.project(map, m.x(), m.z())),
                        "Camp click resolves to the real block centre");
            }
        }
    }

    private static void portraitDensity(ClientAssertions a) {
        var map = MinimapProjection.of(0, 0, 144, 0, 144, 144, 0, 144);
        var view = MinimapViewport.fit(0, 0, 145, 145, map, true);
        var layout = MapLayout.fixed(view);
        var self = new MinimapMarker(1, 1, 72, 72, SELF);
        var ally = new MinimapMarker(0, 1, 72, 72, ALLY);
        var far = new MinimapMarker(0, 1, 120, 72, new UUID(3, 3));
        var dead = new MinimapMarker(MapSystem.RESPAWNING, 1, 72, 72, new UUID(3, 4));
        var alone = MapPortraits.arrange(layout.compactPins(map, List.of(self, far, dead), null, 0), 1);
        a.assertTrue(alone.icons().getFirst().face() == 10 && alone.icons().get(1).face() == 8
                && alone.icons().getLast().form() == Form.RESPAWN && alone.groups().isEmpty(),
                "Respawn timers do not cause crowding");
        for (int distance : new int[]{14, 8, 3, 0}) {
            var other = new MinimapMarker(0, 1, 72 + distance, 72, new UUID(3, 5));
            var pins = layout.compactPins(map, List.of(ally, other, far), null, 0);
            var result = MapPortraits.arrange(pins, 1);
            a.assertTrue(result.icons().getLast().face() == 8, "A distant hero is unaffected");
            if (distance < 5) {
                a.assertTrue(result.groups().size() == 1 && result.groups().getFirst().allies() == 2
                        && result.groups().getFirst().center().x() == 72 + distance / 2f, "Only overlapping allies merge");
            } else {
                var icon = result.icons().getFirst();
                a.assertTrue(result.groups().isEmpty() && (distance == 14
                        ? icon.form() == Form.SMALL && icon.face() == 6 : icon.form() == Form.SYMBOL),
                        "Shrink before switching to symbols");
            }
        }
        var intel = new MapKnowledge();
        var enemy = new MapIntelPayload.Contact(new UUID(4, 1), "shuo", 72, 72);
        intel.accept(frame(100, 5, enemy, new MapIntelPayload.Contact(new UUID(4, 2), "hanze", 73, 72)), 100);
        var group = List.of(self, ally, dead, far);
        for (int yaw = 0; yaw < 360; yaw += 15) {
            var rotated = MapLayout.facing(view, map, yaw);
            var pins = rotated.compactPins(map, group, intel, 100);
            var result = MapPortraits.arrange(pins, 1);
            a.assertTrue(result.icons().getFirst().form() == Form.ARROW
                    && result.icons().getFirst().pin().center().equals(rotated.center(pins.getFirst().anchor()))
                    && result.groups().size() == 1 && result.groups().getFirst().allies() == 1
                    && result.groups().getFirst().enemies() == 2, "Mixed count excludes self and respawn at yaw " + yaw);
        }
        intel.accept(frame(105, 5, enemy), 105);
        var contact = MapPortraits.arrange(layout.compactPins(map, List.of(self), intel, 105), 1);
        a.assertTrue(contact.icons().getFirst().form() == Form.ARROW && contact.groups().getFirst().enemies() == 1,
                "Even a single enemy behind the arrow remains visible");
        intel.accept(frame(110, 5), 110);
        var restored = MapPortraits.arrange(layout.compactPins(map, List.of(self), intel, 110), 1);
        a.assertTrue(!intel.memory(110).isEmpty() && restored.icons().getFirst().face() == 10 && restored.groups().isEmpty(),
                "Memory cannot hold the self arrow in crowded mode");
        var team = new java.util.ArrayList<MinimapMarker>();
        team.add(self);
        var enemies = new MapIntelPayload.Contact[5];
        for (int i = 0; i < 5; i++) {
            if (i > 0) team.add(new MinimapMarker(0, 1, 72, 72, new UUID(5, i)));
            enemies[i] = new MapIntelPayload.Contact(new UUID(6, i), "shuo", 72, 72);
        }
        intel.accept(frame(115, 5, enemies), 115);
        for (float scale : new float[]{.75f, 1, 1.25f}) {
            var ten = MapPortraits.arrange(layout.compactPins(map, team, intel, 115), scale);
            a.assertTrue(ten.icons().size() == 1 && ten.icons().getFirst().form() == Form.ARROW
                    && ten.groups().size() == 1 && ten.groups().getFirst().allies() == 4
                    && ten.groups().getFirst().enemies() == 5, "Ten contacts at one pixel count each non-self seat once");
            var normal = MapPortraits.arrange(layout.compactPins(map, List.of(self, far), null, 0), scale);
            a.assertTrue(normal.icons().getFirst().face() == 2 * Math.round(4 * scale) + 2
                    && normal.icons().getLast().face() == 2 * Math.round(4 * scale), "Respect portrait scale " + scale);
        }
        var line = List.of(ally, new MinimapMarker(0, 1, 76, 72, new UUID(3, 6)),
                new MinimapMarker(0, 1, 80, 72, new UUID(3, 7)));
        var chain = MapPortraits.arrange(layout.compactPins(map, line, null, 0), 1);
        a.assertTrue(chain.groups().size() == 1 && chain.groups().getFirst().allies() == 2
                && chain.icons().getFirst().form() == Form.SYMBOL, "No transitive merging down a lane");
    }

    private static void motion(ClientAssertions a) {
        var from = new MapMotion(10, 4, 350);
        var to = new MapMotion(11, 3, 10);
        var mid = MapMotion.between(from, to, .5, 1);
        a.assertTrue(mid.x() == 10.5 && mid.z() == 3.5 && mid.yaw() % 360 == 0, "E1 shortest heading across north");
        var far = new MapMotion(50, 20, 10);
        a.assertTrue(MapMotion.between(from, far, .1, 1) == far && MapMotion.between(from, to, 3, 1) == to,
                "E1 no teleport trail or extrapolation");
        var state = new MapKnowledge();
        var first = new MapIntelPayload.Contact(ALLY, "shuo", 48, 50);
        var second = new MapIntelPayload.Contact(ALLY, "shuo", 50, 50);
        state.accept(frame(100, 5, first), 200);
        state.accept(frame(105, 5, second), 205);
        a.assertTrue(state.position(second, 207.5).x() == 49 && state.position(first, 207.5) == null
                && state.position(second, 211).x() == 50, "E2 only the current contact may move between grants");
        state.accept(frame(110, 5), 210);
        a.assertTrue(state.position(second, 210) == null && state.memory(210).equals(List.of(new MapKnowledge.Last(50, 50, 105))),
                "E2 loss drops portrait immediately, memory is the last grant");
        state.accept(frame(115, 5, first), 215);
        a.assertTrue(state.position(first, 215).x() == 48, "E2 reacquired contact never crosses a hidden interval");
        state.accept(frame(120, 6, second), 220);
        a.assertTrue(state.position(second, 220).x() == 50, "E2 no segment across camera change");
        state.accept(frame(130, 6, first), 230);
        a.assertTrue(state.position(first, 230).x() == 48 && state.position(first, 243) == null,
                "E2 missing update and stale grant invalidate motion");
        var map = MinimapProjection.of(0, 0, 100, 0, 100, 100, 0, 100);
        var view = MinimapViewport.fit(0, 0, 101, 101, map, true);
        var rotated = MapLayout.facing(view, map, 45);
        a.assertTrue(rotated.scale() == MapLayout.facing(view, map, 0).scale(),
                "E1 heading changes do not change the resident scale");
        var wide = new MinimapViewport(5, 22, 144, 110, 5);
        for (int yaw = -180; yaw < 180; yaw += 15) {
            var layout = MapLayout.facing(wide, map, yaw);
            var corner = layout.center(new MinimapViewport.Point(0, 0));
            a.assertTrue(layout.bounds().width() == 144 && layout.bounds().height() == 144
                    && corner.x() >= 5 && corner.y() >= 5 && corner.x() <= 148 && corner.y() <= 148,
                    "E1 rotation stays inside the classic slot " + yaw);
        }
        var center = rotated.center(new MinimapViewport.Point(.5, .5));
        var moved = rotated.center(new MinimapViewport.Point(.501, .5));
        a.assertTrue(center.x() != moved.x() && center.y() != moved.y(), "E1 rotate before pixel rounding");
    }

    private static MapIntelPayload frame(long tick, int eye, MapIntelPayload.Contact... contacts) {
        return new MapIntelPayload(4, 8, "dim", 1, eye, tick, -1, -1, java.util.Collections.nCopies(32, -1),
                List.of(contacts), List.of(), List.of());
    }

    private static void bindings(ClientAssertions a) {
        a.assertTrue(InputConstants.getKey("key.keyboard.enter").getValue() == InputConstants.KEY_RETURN
                        && InputConstants.getKey("key.keyboard.keypad.enter").getValue() == InputConstants.KEY_NUMPADENTER
                        && InputConstants.getKey("key.keyboard.tab").getValue() == InputConstants.KEY_TAB
                        && InputConstants.getKey("key.keyboard.7").getValue() == InputConstants.KEY_7,
                "E3 native keyboard names route to the tactical map controls");
        var options = Minecraft.getInstance().options;
        var map = MyriadClient.KEY_TACTICAL_MAP;
        var before = KeyMappingHelper.getBoundKeyOf(map);
        var free = TacticalMapInput.recommend(options);
        for (var binding : options.keyMappings) {
            a.assertTrue(binding == map || free == null || !binding.matches(free), "E3 recommendation avoids " + binding.getName());
        }
        a.assertTrue(before.equals(KeyMappingHelper.getBoundKeyOf(map)), "E3 recommendation does not modify a binding");
        try {
            var zoom = java.util.Arrays.stream(options.keyMappings).filter(k -> k.getName().equals("key.myriad.map_zoom"))
                    .findFirst().orElseThrow();
            var savedZoom = KeyMappingHelper.getBoundKeyOf(zoom);
            var m = InputConstants.getKey("key.keyboard.m");
            try {
                a.assertTrue(map.getDefaultKey().equals(m) && zoom.getDefaultKey().equals(InputConstants.UNKNOWN),
                        "E3 fresh default M only");
                map.setKey(InputConstants.UNKNOWN);
                zoom.setKey(m);
                a.assertTrue(TacticalMapKeys.legacy() && TacticalMapKeys.conflict(options, m, false) != null,
                        "E3 retain legacy zoom until confirmed");
                zoom.setKey(InputConstants.UNKNOWN);
                a.assertTrue(!TacticalMapKeys.legacy() && map.isUnbound(), "E3 respect explicit clear");
                map.setKey(KeyMappingHelper.getBoundKeyOf(options.keyUp));
                a.assertTrue(TacticalMapKeys.warning(options) != null && map.same(options.keyUp),
                        "E3 conflicting key remains assigned");
            } finally { zoom.setKey(savedZoom); }
            var mouse = InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_5);
            map.setKey(mouse);
            KeyMapping.resetMapping();
            a.assertTrue(!TacticalMapInput.handle(mouse, InputConstants.PRESS)
                    && !TacticalMapInput.handle(mouse, InputConstants.RELEASE)
                    && !TacticalMapInput.isOpen(), "E3 no match or foreground settings cannot steal input");
        } finally {
            map.setKey(before);
            KeyMapping.resetMapping();
        }
    }
}
