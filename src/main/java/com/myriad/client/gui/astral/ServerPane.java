package com.myriad.client.gui.astral;

/** In GUI units. The two native footer rows and the title remain outside this pane. */
public record ServerPane(int left, int top, int width, int height, float scale) {
    public static ServerPane of(int left, int top, int width, int height) {
        return new ServerPane(left, top, width, height, Math.clamp(Math.min(width / 222f, height / 238f), 1f, 5f));
    }

    public int center() { return left + width / 2; }
    public int unit(int logical) { return Math.round(logical * scale); }
    public int inset() { return unit(9); }
    public int room() { return width - 2 * inset(); }
    public int half() { return (room() - unit(4)) / 2; }
    public int joinY() { return top + height - unit(29); }
    public int actionsY() { return joinY() - unit(22); }
    public int emptyY() { return top + height * 73 / 100; }
    public int emptyIcon() { return Math.min(width * 2 / 5, height * 27 / 100); }
    public int banner() {
        int extra = Math.round((height - unit(169)) * .54f);
        return Math.clamp(extra, 0, Math.max(0, room() * 9 / 16 - unit(22)));
    }
    public int versionY() { return actionsY() - unit(24); }
}
