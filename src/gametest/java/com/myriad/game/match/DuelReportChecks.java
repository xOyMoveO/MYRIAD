package com.myriad.game.match;

import com.myriad.game.duel.DuelOutbox;
import com.myriad.game.duel.DuelReport;
import com.myriad.game.duel.DuelReport.Bout;
import com.myriad.game.duel.DuelReport.Seat;
import com.myriad.game.duel.DuelReport.Stats;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** T08, T11 and T14. Exercise what each recipient sees across actual checkpoint reloads. */
public final class DuelReportChecks {
    private DuelReportChecks() {}
    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void run() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var absent = UUID.randomUUID();
        var seats = List.of(new Seat(a, "alpha", "shuo", 1, "", 100, 100),
                new Seat(b, "beta", "shuo", 1, "", 100, 100));
        var stats = List.of(new Stats(1200, 400, 10, 30, 20, "shuo:043536040000000000000"),
                new Stats(400, 1200, 150, 2, 0, "shuo:143534060000000000000"));
        var bouts = List.of(new Bout(1, 320, 0, "death", stats), new Bout(2, 550, -1, "double_ko", stats),
                new Bout(2, 1800, 1, "timeout", stats), new Bout(3, 1800, -1, "tie", stats));
        var draw = new DuelReport(UUID.randomUUID(), 1000, 4900, seats, -1, "draw", bouts);
        var disconnect = new DuelReport(UUID.randomUUID(), 1100, 3000, seats, 0, "disconnect", bouts.subList(0,3));
        var surrender = new DuelReport(UUID.randomUUID(), 1200, 3000, seats, 1, "surrender", bouts.subList(0,3));
        var bot = new Seat(absent, "bot", "shuo", 1, "hard", 50, 200);
        var ai = new DuelReport(UUID.randomUUID(), 1300, 3000, List.of(seats.getFirst(), bot), 0, "surrender", bouts.subList(0,3));
        var log = List.of(draw, draw, disconnect, disconnect, surrender, ai);
        require(DuelReport.summarize(log, a, false).equals(new DuelReport.Summary(3, 1, 1, 1)), "One result per series");
        require(DuelReport.summarize(log, a, false).rate().equals("50.0%"), "Draws excluded from win rate");
        require(DuelReport.summarize(log, a, true).rate().equals("100.0%"), "Separate AI record");
        require(DuelReport.summarize(log, absent, true).games() == 0, "No AI profile");
        require(DuelReport.summarize(List.of(draw), b, false).rate().equals("—"), "No decided series");
        require(DuelOutbox.Delivery.decode("{}") == null, "Reject missing report");
        try {
            var dir = Files.createTempDirectory("myriad-duel-check");
            try { delivery(dir, draw, ai, a, b, absent); }
            finally {
                try (var files = Files.newDirectoryStream(dir)) {
                    for (Path file : files) Files.deleteIfExists(file);
                }
                Files.delete(dir);
            }
        } catch (IOException e) { throw new AssertionError("Duel persistence", e); }
    }

    private static void delivery(Path dir, DuelReport draw, DuelReport ai, UUID a, UUID b, UUID absent) {
        var outbox = new DuelOutbox(dir);
        outbox.freeze(draw);
        outbox.freeze(draw);
        var received = new ArrayList<String>();
        outbox.deliver(absent, true, received::add);
        require(received.isEmpty(), "Spectator cannot read a match");
        outbox.deliver(a, true, received::add);
        require(received.size() == 1 && received.getFirst().length() < 16384, "Bounded live delivery");
        var first = DuelOutbox.Delivery.decode(received.removeFirst());
        require(first != null && first.live() && first.report().equals(draw), "Four bouts and both mirror builds round-trip");
        outbox.ack(a, draw.id());
        outbox = new DuelOutbox(dir);
        outbox.ack(a, draw.id());
        outbox.ack(absent, draw.id());
        outbox.deliver(a, false, received::add);
        require(received.isEmpty(), "Acknowledgement survives restart");
        outbox.deliver(b, false, received::add);
        var late = DuelOutbox.Delivery.decode(received.removeFirst());
        require(late != null && !late.live() && late.report().equals(draw), "Offline account receives one historical report");
        outbox.ack(b, draw.id());
        outbox.freeze(ai);
        outbox.deliver(absent, false, received::add);
        outbox.deliver(b, false, received::add);
        require(received.isEmpty(), "AI never receives a report");
        outbox.ack(a, ai.id());
        new DuelOutbox(dir).deliver(a, false, received::add);
        require(received.isEmpty(), "All acknowledged results retired");
    }
}
