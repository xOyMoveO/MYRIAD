package com.myriad.client.audio;

/** Match and results events are one-shots. A later screen can preempt an unplayed cue. */
public final class MusicSequence {
    public enum Review { MVP, RESULTS }

    private Review page;
    private boolean pending;
    private boolean finished;
    private long matchUntil;

    public void begin() {
        page = null;
        pending = false;
        finished = false;
        matchUntil = 0;
    }

    public void matched(long now) {
        begin();
        matchUntil = now + 2620;
    }

    public boolean matching(long now) { return !finished && now < matchUntil; }

    public boolean finish() {
        if (finished) return false;
        finished = true;
        return page == null;
    }

    public boolean finished() { return finished; }

    public boolean open(Review next) {
        if (page == next) return false;
        page = next;
        pending = true;
        return true;
    }

    public boolean close() {
        boolean wasOpen = page != null;
        page = null;
        pending = false;
        return wasOpen;
    }

    public boolean reviewing() { return page != null; }

    /** Consumed even while muted. Changing the volume must not replay a stale fanfare. */
    public Review poll() {
        if (!pending) return null;
        pending = false;
        return page;
    }
}
