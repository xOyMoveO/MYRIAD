package com.myriad.client.gui.polish;

import com.myriad.client.ClientAssertions;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import java.util.ArrayList;
import java.util.List;

/** Exercise the actual edge strokes, independent of GUI scale, texture loading and frame rate. */
final class ButtonAccentChecks {
    private ButtonAccentChecks() {}

    private record Stroke(int left, int top, int right, int bottom, int color) {
        int width() { return right - left; }
    }

    private static List<Stroke> strokes(Face face, int w, int h, boolean enabled, float hover,
                                        boolean selected, boolean down, boolean focused) {
        var result = new ArrayList<Stroke>();
        ButtonAccent.paint((l, t, r, b, c) -> result.add(new Stroke(l - 7, t - 9, r - 7, b - 9, c)),
                face, 7, 9, w, h, enabled, hover, selected, down, focused);
        return result;
    }

    static void verify(ClientAssertions h) {
        for (var face : Face.values()) {
            for (int[] size : new int[][] {{8, 8}, {20, 10}, {39, 14}, {84, 19}, {105, 96}}) {
                int w = size[0], height = size[1];
                var marks = strokes(face, w, height, true, 1, true, true, true);
                h.assertTrue(!marks.isEmpty() && marks.stream().allMatch(s ->
                        s.left >= 0 && s.left < s.right && s.right <= w &&
                        s.top >= 0 && s.top < s.bottom && s.bottom <= height),
                        "All accents stay inside " + face + " " + w + "x" + height);
            }
        }
        var tab = strokes(Face.TAB, 73, 14, true, 1, true, false, true);
        h.assertTrue(tab.stream().allMatch(s -> s.bottom <= 2 || s.top >= 12),
                "Short tabs reserve ten units for the caption");
        var icon = strokes(Face.ICON, 40, 16, true, 1, true, false, true);
        h.assertTrue(icon.stream().allMatch(s -> s.left >= 12 && s.right <= 28),
                "Icon accents follow the centered medallion");
        var selected = strokes(Face.ROW, 120, 18, true, 0, true, false, false);
        var hovered = strokes(Face.ROW, 120, 18, true, 1, false, false, false);
        var both = strokes(Face.ROW, 120, 18, true, 1, true, false, true);
        h.assertTrue(!selected.isEmpty() && selected.stream().allMatch(s -> s.right <= 3)
                && !hovered.isEmpty() && hovered.stream().allMatch(s -> s.left >= 3),
                "Selection and hover use different edges and leave the portrait clear");
        h.assertTrue(both.containsAll(selected) && both.containsAll(hovered) &&
                both.stream().anyMatch(s -> s.color == PolishDraw.TEXT), "Focus preserves both cues");
        var pressed = strokes(Face.ROW, 120, 18, true, 1, true, true, false);
        h.assertTrue(pressed.containsAll(selected) && !pressed.containsAll(hovered)
                && pressed.size() > selected.size(), "Press replaces the reflection, retaining the selection");
        h.assertTrue(strokes(Face.TAB, 120, 18, false, 1, false, true, false).isEmpty()
                && strokes(Face.CARD, 120, 18, true, .22f, false, false, false).isEmpty(),
                "Disabled buttons and resting learned skills have no press or hover accent");

        var transition = new PolishMotion.Transition(PolishMotion.HOVER);
        transition.sample(true, 100, false);
        var entering = strokes(Face.ROW, 120, 18, true, transition.sample(true, 130, false), false, false, false);
        var reduced = strokes(Face.ROW, 120, 18, true, transition.sample(true, 131, true), false, false, false);
        h.assertTrue(entering.getFirst().width() < hovered.getFirst().width() && reduced.equals(hovered),
                "Reflection expands once and reduced motion jumps to its final position");
    }
}
