package com.myriad.client.gui.lobby;

import com.myriad.client.gui.polish.PanelRequest;

/** One displayed invitation per connection. Neither repeated deliveries nor a held key select a replacement. */
final class InvitationState {
    private final PanelRequest joining = new PanelRequest();
    private long token, painted, ignored, deadline, submitted, announced;
    private int seconds = -1;
    private Object session;

    void clear() {
        session = null;
        token = painted = ignored = deadline = submitted = announced = 0;
        seconds = -1;
        joining.clear();
    }

    void observe(Object connection, long current, int remaining, long now) {
        if (session != connection) {
            clear();
            session = connection;
        }
        if (current != token) {
            token = current;
            painted = 0;
            seconds = -1;
            if (current != 0 && current != submitted) joining.clear();
        }
        if (remaining != seconds) {
            seconds = remaining;
            deadline = now + 1000L * Math.max(0, remaining);
        }
    }

    int left(long now) { return (int)Math.max(0, Math.ceilDiv(deadline - now, 1000L)); }
    boolean current(Object connection, long expected, long now) {
        return expected != 0 && session != null && session == connection && expected == token && left(now) > 0;
    }
    boolean visible(long now) { return token != 0 && token != ignored && left(now) > 0; }
    boolean paint(long now) {
        painted = visible(now) ? token : 0;
        if (painted == 0 || announced == painted) return false;
        announced = painted;
        return true;
    }
    void suspend() { painted = 0; }
    long actionable(long now) { return visible(now) && painted == token && !joining.pending() ? token : 0; }
    void ignore(long expected) {
        if (expected == token && expected != 0) {
            ignored = token;
            suspend();
        }
    }
    long join(Object connection, long expected, long now) {
        if (!current(connection, expected, now)) return 0;
        long id = joining.begin(connection, Long.toString(expected), now, 2500);
        if (id != 0) submitted = token;
        return id;
    }
    boolean pending() { return joining.pending(); }
    boolean refresh(long now) { return joining.needsRefresh(now); }
    boolean reply(Object connection, long expected, long id) {
        return joining.finish(connection, Long.toString(expected), id);
    }
}
