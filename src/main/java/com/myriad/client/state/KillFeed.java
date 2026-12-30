package com.myriad.client.state;

import com.myriad.network.payload.KillAnnouncementPayload;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Consumer;

/** Client-thread state. Times are monotonic milliseconds, independent of paused or stalled world ticks. */
public final class KillFeed {
    private static final int MERGE_MS = 100, COOLDOWN_MS = 750, MAX_WAIT_MS = 1_000;
    private static final int ROW_MS = 4_000, FOCUS_MS = 1_600, SINGLE_MS = 2_000;

    public record Entry(KillAnnouncementPayload kill, long at, boolean ownKill, boolean involved, boolean upgrade) {
        private int priority() {
            if ((kill.flags() & KillAnnouncementPayload.WIPE) != 0) return 40;
            if (kill.multiKill() >= 3) return 30 + kill.multiKill();
            if (kill.firstBlood()) return 31;
            if (kill.multiKill() == 2) return 22;
            if ((kill.flags() & KillAnnouncementPayload.SHUTDOWN) != 0) return 21;
            return ownKill ? 20 : 10;
        }

        private int highlightPriority() {
            if ((kill.flags() & KillAnnouncementPayload.WIPE) != 0) return 40;
            if (kill.firstBlood() || kill.multiKill() >= 2) return priority();
            return (kill.flags() & KillAnnouncementPayload.SHUTDOWN) != 0 ? 15 : 0;
        }

        private boolean beats(Entry other) {
            return other == null || priority() > other.priority()
                    || priority() == other.priority() && ownKill && !other.ownKill;
        }
    }

    private UUID round;
    private long lastSequence;
    private final ArrayList<Entry> rows = new ArrayList<>(3);
    private Entry focus, pending;
    private long playAt, quietUntil;
    private int playingPriority;

    public void begin(UUID id, long completed) {
        if (id.equals(round)) {
            lastSequence = Math.max(lastSequence, completed);
            return;
        }
        clear();
        round = id;
        lastSequence = completed;
    }

    public void clear() {
        round = null;
        lastSequence = 0;
        clearPresentation();
    }

    public void clearPresentation() {
        rows.clear();
        focus = null;
        pending = null;
        quietUntil = 0;
        playingPriority = 0;
    }

    public int size() { return rows.size(); }
    public Entry row(int index) { return rows.get(index); }
    public Entry focus() { return focus; }

    /** Fabric play packets are ordered. Consume once, including events hidden by local preferences. */
    public void receive(KillAnnouncementPayload kill, UUID viewer, long now, int capacity, boolean audible,
                        Consumer<KillAnnouncementPayload> onKill) {
        if (!kill.round().equals(round) || kill.sequence() <= lastSequence) return;
        lastSequence = kill.sequence();
        onKill.accept(kill);
        expire(now, capacity);
        int replace = -1;
        if (kill.multiKill() >= 2) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).kill.killerId().equals(kill.killerId())) {
                    replace = i;
                    break;
                }
            }
        }
        boolean own = viewer.equals(kill.killerId());
        var entry = new Entry(kill, now, own, own || viewer.equals(kill.victimId()), replace >= 0);
        if (capacity > 0) {
            if (replace >= 0) rows.set(replace, entry);
            else {
                if (rows.size() == capacity) evictOldest();
                rows.addFirst(entry);
            }
            if (capacity > 1 && entry.highlightPriority() > 0 && (focus == null
                    || entry.highlightPriority() > focus.highlightPriority()
                    || entry.highlightPriority() == focus.highlightPriority() && own && !focus.ownKill()
                    || entry.upgrade() && focus.kill.killerId().equals(kill.killerId()))) focus = entry;
        }
        if (!audible) { pending = null; return; }
        if (now < quietUntil && playingPriority == Integer.MAX_VALUE) return;
        // Keep at most one fresh follow-up. A chain upgrade can take the earlier
        // merge deadline without waiting behind its own lower-tier announcement.
        if (pending == null || now - pending.at > MAX_WAIT_MS) {
            pending = entry;
            playAt = now + MERGE_MS;
        } else if (entry.beats(pending)) {
            pending = entry;
        }
    }

    private void evictOldest() {
        int oldest = 0;
        for (int i = 1; i < rows.size(); i++)
            if (rows.get(i).kill.sequence() < rows.get(oldest).kill.sequence()) oldest = i;
        rows.remove(oldest);
    }

    public void expire(long now, int capacity) {
        int duration = capacity == 1 ? SINGLE_MS : ROW_MS;
        for (int i = rows.size() - 1; i >= 0; i--)
            if (now - rows.get(i).at >= duration) rows.remove(i);
        while (rows.size() > capacity) evictOldest();
        if (capacity <= 1 || focus != null && now - focus.at >= FOCUS_MS) focus = null;
    }

    /** Safety cues interrupt a playing sound in the adapter. Never defer a kill until the alert ends. */
    public void interrupt(long now) {
        pending = null;
        quietUntil = now + MAX_WAIT_MS;
        playingPriority = Integer.MAX_VALUE;
    }

    public Entry poll(long now, boolean audible) {
        if (!audible) pending = null;
        if (pending == null || now < playAt) return null;
        if (now < quietUntil && pending.priority() <= playingPriority) return null;
        var next = pending;
        pending = null;
        if (now - next.at > MAX_WAIT_MS) return null;
        playingPriority = next.priority();
        quietUntil = now + COOLDOWN_MS;
        return next;
    }
}
