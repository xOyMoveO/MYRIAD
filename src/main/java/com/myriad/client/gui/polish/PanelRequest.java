package com.myriad.client.gui.polish;

import java.util.Objects;

/**
 * One in-flight action per owner. The caller supplies a monotonic clock and the connection instance.
 * A timeout only requests a fresh snapshot. It never replays the user's action.
 */
public final class PanelRequest {
    private long sequence;
    private Object session;
    private String object;
    private long deadline;
    private boolean refreshing;

    /** Returns zero if no new request should be sent. */
    public long begin(Object connection, String target, long nowMs, long timeoutMs) {
        if (connection == null || target == null || target.isBlank() || timeoutMs <= 0) return 0;
        if (session == connection) return 0;
        session = connection;
        object = target;
        deadline = nowMs + timeoutMs;
        refreshing = false;
        return ++sequence;
    }

    public boolean pending() { return session != null; }

    public boolean matches(Object connection, String target, long id) {
        return session != null && session == connection && sequence == id && Objects.equals(object, target);
    }

    public boolean finish(Object connection, String target, long id) {
        if (!matches(connection, target, id)) return false;
        clear();
        return true;
    }

    public boolean needsRefresh(long nowMs) {
        if (!pending() || refreshing || nowMs < deadline) return false;
        refreshing = true;
        return true;
    }

    /** Invalidate on close, object expiry or disconnection. Never reuse an old sequence. */
    public void clear() {
        session = null;
        object = null;
        refreshing = false;
    }
}
