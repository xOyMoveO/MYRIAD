package com.myriad.client.gui.lobby;

import com.myriad.client.ClientAssertions;
import com.myriad.network.LobbyNetworking.Snapshot;
import java.util.List;

public final class QueueStripChecks {
    private QueueStripChecks() {}

    private static Snapshot snapshot(int position, boolean participant, String reason, long token) {
        return new Snapshot("5v5", "3v3", 2, 6, position, 66, -1, reason, false,
                participant, false, token, 11, "", false, false, 0, List.of(), "", 0, -1, -1, -1, "", false, false, false);
    }

    public static void verify(ClientAssertions h) {
        h.assertTrue(!QueueStrip.queued(null), "No state before acknowledgement");
        h.assertTrue(!QueueStrip.queued(snapshot(0, false, "", 5)), "Withdrawn client must hide queue");
        h.assertTrue(!QueueStrip.queued(snapshot(1, true, "", 5)), "Already in match");
        h.assertTrue(!QueueStrip.queued(snapshot(1, false, "realm_clear", 5)), "Realm released");
        var acknowledged = snapshot(2, false, "", 6);
        h.assertTrue(QueueStrip.canLeave(acknowledged, 6), "May leave current queue");
        h.assertTrue(!QueueStrip.canLeave(acknowledged, 5), "A stale button cannot withdraw a new entry");
        h.assertTrue(!QueueStrip.canLeave(snapshot(0, false, "", 6), 6), "Duplicate withdrawal");
    }
}
