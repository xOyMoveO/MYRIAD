package com.myriad.game.match;

import com.myriad.game.MatchHonors;
import com.myriad.game.MatchReport;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MatchTempo;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.payload.MatchReportPayload;
import com.myriad.network.payload.MatchReportPayload.Praise;
import com.myriad.network.payload.MatchReportPayload.Sample;
import com.myriad.network.payload.MatchReportPayload.Seat;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.FriendlyByteBuf;

final class MatchReportChecks {
    static void run(GameTestHelper test) {
        var me = UUID.randomUUID();
        var enemy = UUID.randomUUID();
        var bot = UUID.randomUUID();
        var hero = new MatchResultEntry("Self", "guardian", "tianxing", 15, 6, 1, 3, 8200, 16000, 9000, 5000);
        var other = new MatchResultEntry("Other", "destruction", "shuo", 12, 1, 6, 0, 6600, 6000, 12000, 100);
        var ai = new MatchResultEntry("Bot", "guardian", "hanze", 10, 3, 0, 2, 6200, 3300, 9000, 0, true, "AI");
        var sheet = new MatchResultsPayload("guardian", 420, List.of(hero, other, ai), true, "AI 100%", false);
        var sample = List.of(new Sample(1, 500, 0), new Sample(315, 2300, 7000));
        var contributions = List.of(
                new Seat(me, 0, 130, 3, 1000, 7, 20, 14000, 2000, sample, List.of()),
                new Seat(enemy, 1200, 20, 2, 230, 5, 14, 4000, 2000, sample, List.of()),
                new Seat(bot, 0, 0, 0, 40, 1, 10, 3000, 300, sample, List.of()));
        var awards = MatchHonors.evaluate(sheet, contributions);
        test.assertTrue(awards.get(0).titles().contains("mvp") && !awards.get(0).titles().contains("heal")
                && awards.get(1).titles().contains("heal") && awards.get(2).titles().isEmpty(),
                "Only actual ally healing counts, AI receives no human title");
        test.assertTrue(MatchHonors.evaluate(new MatchResultsPayload("", 420, sheet.entries()), contributions)
                        .stream().allMatch(a -> a.titles().isEmpty() && a.grade().isEmpty()),
                "A draw never invents a winner or grade");
        test.assertTrue(MatchHonors.evaluate(sheet, List.of()).stream().allMatch(a -> a.titles().isEmpty()),
                "Missing observations suppress rating");
        var ledger = new MatchReport();
        ledger.begin(0);
        test.assertTrue(ledger.forPlayer(me) == null, "An aborted round that never freezes has no report");
        ledger.healed(enemy, 1200);
        var roster = List.of(me, enemy, bot);
        ledger.freeze(MatchTempo.CHERRY_V4, MatchArena.Mode.DUEL, roster, sheet);
        test.assertTrue(ledger.forPlayer(me).arena().equals("cherry"), "Cherry 3v3 retains its named map");
        var cloudforge = new MatchReport();
        cloudforge.begin(0);
        cloudforge.freeze(MatchTempo.CLOUDFORGE_V1, MatchArena.Mode.DUEL, roster, sheet);
        test.assertTrue(cloudforge.forPlayer(me).arena().equals("cloudforge"), "Cloudforge keeps its report and history key");
        var standard = new MatchReport();
        standard.begin(0);
        standard.freeze(MatchTempo.STANDARD, MatchArena.Mode.DUEL, roster, sheet);
        test.assertTrue(standard.forPlayer(me).arena().equals("3v3"), "Standard 3v3 never inherits the postgame Cherry fallback");
        var rift = new MatchReport();
        rift.begin(0);
        rift.freeze(MatchTempo.RIFT_V1, MatchArena.Mode.RIFT, roster, sheet);
        test.assertTrue(rift.forPlayer(me).arena().equals("5v5"), "5v5 is recorded as Rift even outside PLAYING");
        ledger.healed(enemy, 500);
        ledger = MatchProgress.JSON.fromJson(MatchProgress.JSON.toJson(ledger), MatchReport.class);
        var report = ledger.forPlayer(me);
        test.assertTrue(report != null && report.matches(sheet) && report.self() == 0 && report.seats().get(1).healing() == 1200
                && ledger.forPlayer(bot) == null && ledger.forPlayer(UUID.randomUUID()) == null,
                "Frozen report survives reload, ignores outro gains and is only addressed to human seats");
        var intent = new Praise(report.round(), enemy, 5);
        test.assertTrue(!ledger.accept(me, new Praise(report.round(), enemy, -1))
                && !ledger.accept(me, new Praise(report.round(), enemy, Praise.KINDS)), "Reject unknown commendations");
        test.assertTrue(ledger.accept(me, intent) && !ledger.accept(me, intent)
                        && !ledger.accept(me, new Praise(report.round(), enemy, 2)) && ledger.accept(enemy, new Praise(report.round(), me))
                        && !ledger.accept(bot, intent) && !ledger.accept(enemy, intent)
                        && !ledger.accept(me, new Praise(UUID.randomUUID(), enemy))
                        && !ledger.accept(me, new Praise(report.round(), bot)),
                "Praise is once per ordered human pair and round, without self or bot votes");
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var samples = new java.util.ArrayList<>(List.of(report, standard.forPlayer(me), rift.forPlayer(me),
                    cloudforge.forPlayer(me)));
            for (String arena : MatchReportPayload.ARENAS) {
                if (samples.stream().noneMatch(sampleReport -> sampleReport.arena().equals(arena))) {
                    samples.add(new MatchReportPayload(report.round(), report.sheetHash(), arena, report.self(),
                            report.privateGrade(), report.seats(), report.events(), report.truncated()));
                }
            }
            for (var detail : samples) {
                test.assertTrue(MatchReportPayload.ARENAS.contains(detail.arena()), "Known arena " + detail.arena());
                MatchReportPayload.CODEC.encode(buf, detail);
                var received = MatchReportPayload.CODEC.decode(buf);
                test.assertTrue(received.equals(detail) && received.matches(sheet) && !buf.isReadable(),
                        "Report codec round trip for " + detail.arena());
            }
            for (int i = 0; i < Praise.KINDS; i++) {
                var kind = new Praise(report.round(), enemy, i);
                Praise.CODEC.encode(buf, kind);
                test.assertTrue(Praise.CODEC.decode(buf).equals(kind), "Commendation " + i);
            }
            Praise.CODEC.encode(buf, intent);
            test.assertTrue(Praise.CODEC.decode(buf).equals(intent) && !buf.isReadable(), "Praise codec round trip");
        } finally { buf.release(); }
    }
}
