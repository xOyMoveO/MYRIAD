package com.myriad.client.gui.polish;

import com.myriad.client.ClientAssertions;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

public final class PanelRequestChecks {
    private PanelRequestChecks() {}
    public static void verify(ClientAssertions h) {
        var gate = new PanelRequest();
        var original = new Object();
        var next = new Object();
        long id = gate.begin(original, "offer.1", 500, 200);
        h.assertTrue(id > 0 && gate.pending(), "action has an id");
        h.assertTrue(gate.begin(original, "offer.1", 501, 200) == 0, "held key cannot duplicate pending action");
        h.assertTrue(!gate.finish(next, "offer.1", id), "old connection");
        h.assertTrue(!gate.finish(original, "offer.2", id), "different object");
        h.assertTrue(!gate.finish(original, "offer.1", id+1), "out-of-order receipt");
        h.assertTrue(!gate.needsRefresh(699) && gate.needsRefresh(700) && !gate.needsRefresh(701), "refresh only once");
        h.assertTrue(gate.pending() && gate.begin(original, "offer.1", 702, 200) == 0, "timeout is not a retry");
        h.assertTrue(gate.finish(original, "offer.1", id) && !gate.finish(original, "offer.1", id), "one commit");
        long fresh = gate.begin(next, "offer.1", 800, 200);
        h.assertTrue(fresh > id && !gate.finish(next, "offer.1", id), "sequence not reused");
        gate.clear();
        h.assertTrue(!gate.finish(next, "offer.1", fresh) && !gate.pending(), "expiry revokes pending action");

        var tasks = new ArrayDeque<Runnable>();
        var seen = new ArrayList<String>();
        var page = new PanelPage<String>();
        page.load(CompletableFuture.completedFuture("old"), tasks::add, seen::add, ex -> seen.add("stale"));
        page.load(CompletableFuture.completedFuture("latest"), tasks::add, seen::add, ex -> seen.add("failed"));
        tasks.removeLast().run();
        tasks.removeFirst().run();
        h.assertTrue(seen.equals(java.util.List.of("latest")) && !page.loading(), "old read cannot overwrite latest page");
        page.load(CompletableFuture.failedFuture(new IllegalStateException()), tasks::add, seen::add, ex -> seen.add("failed"));
        tasks.removeFirst().run();
        h.assertTrue(seen.getLast().equals("failed") && !page.loading(), "error releases loading state");
        var abandoned = new CompletableFuture<String>();
        page.load(abandoned, tasks::add, seen::add, ex -> seen.add("closed"));
        page.close();
        tasks.removeFirst().run();
        h.assertTrue(abandoned.isCancelled() && seen.size() == 2, "closed panel receives no late result");
    }
}
