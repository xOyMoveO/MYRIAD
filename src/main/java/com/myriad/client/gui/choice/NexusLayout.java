package com.myriad.client.gui.choice;

import com.myriad.client.gui.choice.SkillChoiceLayout.Box;

/** Common logical coordinates for scaled hit tests and painting. */
public record NexusLayout(int x, int y, int w, int h, float scale) {
    public static NexusLayout create(int width, int height, boolean quick, boolean branch) {
        int targetW = branch ? 310 : quick ? 396 : 608;
        int targetH = branch ? 128 : quick ? 276 : 338;
        // Keep native-size body text on a small GUI. Collapse the portrait column before scaling.
        int minW = quick || branch ? targetW : 388;
        int minH = quick || branch ? targetH : 246;
        float scale = Math.min((width - 8f) / targetW, (height - 8f) / targetH);
        if (scale >= 1) scale = Math.max(1f, scale * (branch ? .55f : quick ? .8f : .95f));
        else scale = Math.min(1f, Math.min((width - 6f) / minW, (height - 6f) / minH));
        scale = Math.max(.01f, scale);
        int w = Math.clamp((int) ((width - 6) / scale), minW, targetW);
        int h = Math.clamp((int) ((height - 6) / scale), minH, targetH);
        return new NexusLayout(Math.round((width - w * scale) / 2), Math.round((height - h * scale) / 2),
                w, h, scale);
    }

    public int localX(double screenX) { return (int) Math.floor((screenX - x) / scale); }
    public int localY(double screenY) { return (int) Math.floor((screenY - y) / scale); }
    public Box hero() { return new Box(0, 44, w < 470 ? 0 : Math.min(w * 23 / 100, w - 372), h - 44); }
    public Box details() {
        int width = Math.max(168, w * 33 / 100);
        return new Box(w - width, 44, width, h - 44);
    }
    public Box list() {
        int left = hero().w() == 0 ? 0 : hero().right() + 7;
        return new Box(left, 44, details().x() - left - 7, h - 44);
    }
    public static Box cell(int left, int top, int width, int height, int gap, int columns, int column) {
        int stride = (width + gap) / columns;
        return new Box(left + stride * column, top, stride - gap, height);
    }
    public Box quickItem(int row, int index) {
        return cell(86, 64 + row * 56, w - 106, row == 2 ? 50 : 43, 4, 2 * (row + 1), index);
    }
}
