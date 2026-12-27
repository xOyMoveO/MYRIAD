package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.TeamSignalClient.MapSignal;
import com.myriad.client.input.TacticalMapGesture;
import com.myriad.client.input.TacticalMapInput;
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
        bindings(a);
    }

    private static void gestures(ClientAssertions a) {
        var map = MinimapProjection.of(0, 0, 100, 0, 100, 100, 0, 100);
        var view = MinimapViewport.fit(10, 20, 201, 201, map, true);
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
        var teammate = new MapSignal(7, ALLY, "Ally", 6, 51, 51, 100, 1);
        var ack = new TacticalMapGesture(view, SELF);
        ack.targets(map, markers, List.of(teammate));
        ack.press();
        a.assertTrue(ack.confirm(true).acknowledge() == 7 && ack.confirm(false) == null, "E2 teammate before facility");
        for (int kind = 7; kind < com.myriad.game.signal.SignalChoice.COUNT; kind++) {
            var humanOnly = new TacticalMapGesture(view, SELF);
            humanOnly.targets(map, markers, List.of(new MapSignal(42, ALLY, "Ally", kind, 50, 50, 100, 0)));
            humanOnly.choose(kind);
            var reply = humanOnly.confirm(false);
            a.assertTrue(reply.acknowledge() == 42 && reply.kind() == kind,
                    "E2 extended wheel signals are reply targets, never remote orders");
        }
        var concurrent = new TacticalMapGesture(view, SELF);
        concurrent.targets(map, markers, List.of(teammate));
        concurrent.cycle();
        var ai = new MapSignal(8, new UUID(3, 3), "AI", 0, 51, 51, 100, 0);
        concurrent.targets(map, markers, List.of(new MapSignal(7, ALLY, "Ally", 6, 51, 51, 95, 2), ai));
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
        mine.targets(map, markers, List.of(new MapSignal(8, SELF, "Me", 6, 50, 50, 100, 1)));
        a.assertTrue(mine.confirm(false) == null, "E2 own signal is not a reply target");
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
