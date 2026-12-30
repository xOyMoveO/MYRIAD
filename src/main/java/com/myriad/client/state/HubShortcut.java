package com.myriad.client.state;

/** Each newly opened hub can accept at most one pair of physical presses. */
public final class HubShortcut {
    private long first;
    private boolean armed, released;

    public void arm(long now) {
        first = now;
        armed = true;
        released = false;
    }

    public void release() { released = true; }
    public void cancel() { armed = false; }

    public boolean press(long now) {
        boolean apply = armed && released && now >= first && now - first <= 350;
        cancel();
        return apply;
    }

    public static int restore(int last, int tabs, int fallback) {
        return last >= 0 && last < tabs ? last : fallback;
    }
}
