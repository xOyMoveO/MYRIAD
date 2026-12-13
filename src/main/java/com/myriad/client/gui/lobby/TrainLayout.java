package com.myriad.client.gui.lobby;

import com.myriad.client.gui.choice.SkillChoiceLayout.Box;

/** Scrollable training controls; title and close button never scroll. */
public record TrainLayout(Box panel, Box viewport, int scroll, int maximum) {
    public static final int ROWS = 17, STEP = 28;

    public static TrainLayout create(int width, int height, int requested) {
        int w = Math.max(1, Math.min(416, width - 24));
        int h = Math.max(1, Math.min(352, height - (height < 112 ? 4 : 20)));
        var p = new Box((width - w) / 2, (height - h) / 2, w, h);
        int header = h >= 144 ? 46 : h >= 107 ? 36 : 21;
        int footer = h >= 144 ? 32 : 28;
        var v = new Box(p.x() + 12, p.y() + header, Math.max(1, w - 28), Math.max(1, h - header - footer));
        int max = Math.max(0, ROWS * STEP - 4 - v.h());
        return new TrainLayout(p, v, Math.clamp(requested, 0, max), max);
    }

    public Box row(int index) {
        return new Box(viewport.x(), viewport.y() + index * STEP - scroll, viewport.w(), 24);
    }

    public Box actions(int index) {
        var b = row(index);
        int w = Math.min(138, b.w() / 2);
        return new Box(b.right() - w - 5, b.y() + 3, w, 18);
    }

    public Box label(int index) {
        var b = row(index);
        var a = actions(index);
        return new Box(b.x() + 10, b.y() + 8, Math.max(1, a.x() - b.x() - 16), 9);
    }
}
