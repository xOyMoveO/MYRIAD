package com.myriad.client.state;

/** Delay opening until a second physical press is no longer possible. */
public final class HubShortcut {
    private long first;
    private boolean armed, released;

    public void arm(long now) {
        first = now;
        armed = true;
        released = false;
    }

    public boolean armed() { return armed; }
    public boolean expired(long now) { return armed && (now < first || now - first > 350); }

    public void release() { released = true; }
    public void cancel() { armed = false; }

    public boolean press(long now) {
        boolean apply = armed && released && !expired(now);
        cancel();
        return apply;
    }

    public static int restore(int last, int tabs, int fallback) {
        return last >= 0 && last < tabs ? last : fallback;
    }
}
