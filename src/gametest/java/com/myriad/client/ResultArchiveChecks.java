package com.myriad.client;

import com.google.gson.JsonParser;
import com.myriad.client.gui.MatchResultsScreen;
import com.myriad.client.state.MatchHistory;
import com.myriad.client.state.MatchHistory.Game;
import com.myriad.game.duel.DuelReport;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.MatchReportPayload;
import com.myriad.network.payload.MatchReportPayload.Event;
import com.myriad.network.payload.MatchReportPayload.Kind;
import com.myriad.network.payload.MatchReportPayload.Sample;
import com.myriad.network.payload.MatchReportPayload.Seat;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Synthetic data for an isolated archive and opt-in visual probe. Never touches a real save. */
public final class ResultArchiveChecks {
    private static final UUID OWNER = UUID.randomUUID();
    private static Game game(long received) { return game(received, 4); }

    private static Game game(long received, int deaths) {
        String[] roles = {"tianxing", "qingluo", "rivet", "hanze", "luoxia", "shuo"};
        var rows = new ArrayList<MatchResultEntry>();
        var seats = new ArrayList<Seat>();
        for (int i = 0; i < roles.length; i++) {
            String faction = i < 3 ? "guardian" : "destruction";
            int gold = 7500 - i*300;
            rows.add(new MatchResultEntry("Fixture_" + i, faction, roles[i], 15-i,
                    9-i, i == 0 ? deaths : 4+i, 10-i, gold, 9000-i*500, 4500+i*250, 340+i*10));
            seats.add(new Seat(i == 0 ? OWNER : UUID.randomUUID(), i == 1 ? 2200 : 0,
                    30*i, 4*i, 2000-i*150, i+1, i+18, 3000-i*300, 6000-i*200,
                    List.of(new Sample(1, 500, 0), new Sample(180, 1800, 950),
                            new Sample(360, 3400, 2800), new Sample(540, 4600, 4200),
                            new Sample(720, 5200, 6100), new Sample(900, gold, 6500)),
                    switch (i) {
                        case 0 -> List.of("mvp", "damage");
                        case 1 -> List.of("heal");
                        case 3 -> List.of("svp");
                        default -> List.of();
                    }));
        }
        var sheet = new MatchResultsPayload("guardian", 940, rows);
        var report = new MatchReportPayload(UUID.randomUUID(), sheet.hashCode(), "cherry", 0, "S+",
                seats, List.of(), false);
        return new Game(received, sheet, report, null);
    }

    static MatchHistory sampleArchive(Path dir){
        var h=new MatchHistory(dir,"isolated.example",OWNER);
        for(int n=0;n<4;n++)h.save(game(1700000000000L+n*86400000L)).join();
        return h;
    }

    static MatchResultsScreen celebration() {
        var game = game(System.currentTimeMillis());
        return new MatchResultsScreen(game.sheet(), game.report(), null, new net.minecraft.client.gui.screens.TitleScreen(false), true);
    }

    public static MatchResultsScreen preview() {
        var game = game(System.currentTimeMillis());
        var r = game.report();
        // Visual fixture only. Keep a paid zero beside an unknown reward without changing the on-disk tests.
        var events = List.of(
                new Event(0, Kind.START, -1, -1, List.of(), 0, 0, "", -1),
                new Event(60, Kind.FIRST, 4, 0, List.of(3, 5), -34, 6, "luoxia_sunset_line", -1),
                new Event(95, Kind.RESOURCE, 2, -1, List.of(), 12, 9, "monster.myriad.cherry_frost_hare", 0),
                new Event(185, Kind.RESOURCE, 1, -1, List.of(), 35, 7, "monster.myriad.cherry_rift_crab", -1),
                new Event(game.sheet().durationSeconds(), Kind.END, -1, -1, List.of(), 0, 0, "", -1));
        var report = new MatchReportPayload(r.round(), r.sheetHash(), r.arena(), r.self(), r.privateGrade(),
                r.seats(), events, false);
        return new MatchResultsScreen(game.sheet(), report, null, null, false);
    }

    public static void verify(ClientAssertions test) {
        try {
            Path dir = Files.createTempDirectory("myriad-results-");
            try {
                check(dir, test);
                damagedRecords(dir.resolve("damaged"), test);
                privateRounds(dir.resolve("private"), test);
            }
            finally {
                try (var files = Files.walk(dir)) {
                    for (Path f : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
                }
            }
        } catch (IOException ex) { throw new IllegalStateException(ex); }
    }

    private static void check(Path dir, ClientAssertions test) throws IOException {
        var home = new MatchHistory(dir, "one.example", OWNER);
        var away = new MatchHistory(dir, "two.example", OWNER);
        var other = new MatchHistory(dir, "one.example", UUID.randomUUID());
        var first = game(1);
        var player=first.report().seats().get(1).id();
        var people=new com.myriad.client.state.PlayerContacts(home);
        test.assertTrue(people.toggle(player,"Original") && new com.myriad.client.state.PlayerContacts(home).favorite(player),
                "Favorites use a stable ID after a name change");
        test.assertTrue(!new com.myriad.client.state.PlayerContacts(away).favorite(player)
                && !new com.myriad.client.state.PlayerContacts(other).favorite(player), "Contact scope follows server and profile");
        test.assertTrue(people.block(player,"NewName") && new com.myriad.client.state.PlayerContacts(home).blocked(player)
                && !new com.myriad.client.state.PlayerContacts(away).blocked(player)
                && !new com.myriad.client.state.PlayerContacts(other).blocked(player)
                && people.favorite(player) && people.block(player,"NewName"),"Local blocks never modify favorites or other scopes");
        var second=game(2);
        var list=com.myriad.client.state.PlayerContacts.recent(List.of(first,second,first,game(3)));
        test.assertTrue(list.size()==10 && list.stream().map(com.myriad.client.state.PlayerContacts.Player::id).distinct().count()==10
                && list.stream().noneMatch(p->p.id().equals(OWNER)),"Ten unique humans, identical names do not collide");
        test.assertTrue(com.myriad.client.state.PlayerContacts.recent(List.of(first,first)).size()==5,"Duplicate match ignored");
        test.assertTrue(people.toggle(player,"Renamed") && !people.favorite(player),"Removing a renamed favorite");
        Files.writeString(home.contactFile(),"{\"version\":7}");
        var locked=new com.myriad.client.state.PlayerContacts(home);
        test.assertTrue(locked.readOnly() && !locked.toggle(player,"Preserve")
                && Files.readString(home.contactFile()).equals("{\"version\":7}"),"Newer contact format preserved");
        test.assertTrue(home.save(first).join() && !home.save(first).join(), "Duplicate round is saved only once");
        var duel = new DuelReport(first.report().round(), 1000L, 500,
                List.of(new DuelReport.Seat(OWNER, "A", "", 0, "", 100, 100),
                        new DuelReport.Seat(player, "B", "", 0, "", 100, 100)), 0, "disconnect", List.of());
        test.assertTrue(home.saveDuel(duel).join() && !home.saveDuel(duel).join()
                        && home.duels().join().equals(List.of(duel)) && home.read().join().equals(List.of(first))
                        && other.duels().join().isEmpty() && away.duels().join().isEmpty(),
                "A repeated duel delivery cannot overwrite a lane match, cross accounts or change server scope");
        test.assertTrue(away.read().join().isEmpty() && other.read().join().isEmpty() && !other.save(first).join(),
                "Separate addresses and player IDs have separate histories");
        test.assertTrue(new MatchHistory(dir, "one.example", OWNER).read().join().equals(List.of(first)),
                "Reopening a connection preserves the frozen history");
        test.assertTrue(first.matches("cherry", "tianxing", first.date()) && !first.matches("cherry_ai", null, null)
                && !first.matches(null, "rivet", null) && !first.matches(null, null, first.date().plusDays(1)),
                "Date, mode, AI and hero filters are conjunctive");
        test.assertTrue(away.save(first).join(), "The other server may use the same round identifier");
        for (int n = 2; n <= 101; n++) home.save(game(n)).join();
        var original=home.library().join();
        test.assertTrue(original.limit()==500&&original.games().size()==101,"Default migration to 500");
        test.assertTrue(home.star(first,true,"private").join()&&home.library().join().games().size()==101,
                "Starred and ordinary records deduplicate");
        test.assertTrue(home.retain(original,100).join()&&!home.retain(original,500).join(),"Capacity requires fresh preview");
        var recent = home.read().join();
        test.assertTrue(recent.size() == 100 && recent.getFirst().received() == 101 && recent.getLast().received() == 2,
                "Newest 100 results survive rotation");
        String csv = Files.readString(home.export(recent).join());
        test.assertTrue(csv.lines().count() == 101 && !csv.contains("Fixture_") && !csv.contains("one.example")
                && !csv.contains("S+") && !csv.contains(OWNER.toString()), "CSV export anonymizes all identifiers and grades");
        home.clear().join();
        test.assertTrue(home.library().join().games().equals(List.of(first))&&home.library().join().stars().contains(first.report().round())
                &&home.star(first,false,"").join()&&home.library().join().games().isEmpty(),"Favorites outlive normal rotation and clearing");
        test.assertTrue(home.read().join().isEmpty() && away.read().join().size() == 1, "Clear affects only current scope");
    }

    private static void privateRounds(Path dir, ClientAssertions test) throws IOException {
        var history = new MatchHistory(dir, "example", OWNER);
        var base = game(1, 32);
        var enemy = base.report().seats().get(3).id();
        var source = new DeathRecapPayload.Source(enemy, "Fixture_3", "hanze", "g1_hanze_q", 0, false);
        var hits = new ArrayList<DeathRecapPayload.Hit>();
        for (int i = 1; i <= 160; i++)
            hits.add(new DeathRecapPayload.Hit(160-i, source, 1, 5, 0, i == 160, i, 5*(160-i)));
        var lives = new ArrayList<DeathRecapPayload>();
        for (int i = 1; i <= 32; i++)
            lives.add(new DeathRecapPayload(true, false, hits, List.of(), null,
                    new DeathRecapPayload.Life(OWNER, i*500L, List.of())));
        var longGame = new Game(1, base.sheet(), base.report(), lives.getLast(), "Q5 W5", lives);
        var foreign = new DeathRecapPayload(true, false, hits, List.of(), null,
                new DeathRecapPayload.Life(enemy, 500, List.of()));
        test.assertTrue(!history.save(new Game(1, base.sheet(), base.report(), lives.getLast(), "",
                        List.of(foreign))).join(), "Another player's life cannot enter this player's archive");
        test.assertTrue(history.save(longGame).join(), "A full set of private lives is accepted");
        Path file = history.contactFile().resolveSibling(base.report().round() + ".json");
        test.assertTrue(Files.size(file) > 1_048_576 && history.read().join().equals(List.of(longGame)),
                "A game larger than the old single-recap cap keeps all 32 deaths in order");
        var next = game(2, 0);
        test.assertTrue(history.save(next).join() && history.read().join().equals(List.of(next, longGame)),
                "A subsequent deathless game with the same character has its own empty loadout and recap");
        test.assertTrue(history.star(longGame, true, "kept").join(), "The full round can be starred");
        history.clear().join();
        test.assertTrue(history.library().join().games().equals(List.of(longGame)),
                "After ordinary rotation the independent favorite still has all private receipts");
    }

    private static void damagedRecords(Path dir, ClientAssertions test) throws IOException {
        var history = new MatchHistory(dir, "example", OWNER);
        var neighbor = game(1);
        var base = game(2);
        var report = base.report();
        var source = new DeathRecapPayload.Source(OWNER, "Hero", "tianxing", "", 0, true);
        var recap = new DeathRecapPayload(true, false,
                List.of(new DeathRecapPayload.Hit(0, source, 3, 20, 0, true)),
                List.of(new DeathRecapPayload.Control(20, 12, source, 5)));
        var event = new MatchReportPayload.Event(0, MatchReportPayload.Kind.START, -1, -1, List.of(), 0, 0, "", -1);
        var sheet = new MatchReportPayload(report.round(), report.sheetHash(), report.arena(), report.self(),
                report.privateGrade(), report.seats(), List.of(event), false);
        var full = new Game(base.received(), base.sheet(), sheet, recap);
        history.save(neighbor).join();
        history.save(full).join();
        test.assertTrue(history.read().join().equals(List.of(full, neighbor)), "Valid nested recap and timeline survive a disk round trip");
        Path file;
        try (var paths = Files.walk(dir)) {
            file = paths.filter(f -> f.getFileName().toString().equals(report.round() + ".json")).findFirst().orElseThrow();
        }
        String original = Files.readString(file);
        var mapRecord = JsonParser.parseString(original).getAsJsonObject();
        var mapReport = mapRecord.getAsJsonObject("report");
        for (String arena : MatchReportPayload.ARENAS) {
            mapReport.addProperty("arena", arena);
            Files.writeString(file, mapRecord.toString());
            var restored = history.read().join();
            test.assertTrue(restored.size() == 2 && restored.getFirst().matches(arena, null, null)
                            && restored.get(1).equals(neighbor), "History round trip for " + arena);
        }
        mapReport.addProperty("arena", "unknown");
        Files.writeString(file, mapRecord.toString());
        test.assertTrue(history.read().join().equals(List.of(neighbor)), "Unknown arenas remain excluded");
        var badHit = JsonParser.parseString(original).getAsJsonObject();
        badHit.getAsJsonObject("recap").getAsJsonArray("hits").get(0).getAsJsonObject().addProperty("kind", 4);
        Files.writeString(file, badHit.toString());
        test.assertTrue(history.read().join().equals(List.of(new Game(base.received(), base.sheet(), sheet, null), neighbor)),
                "Out-of-range damage kinds discard the optional recap without losing the match");
        var badEvent = JsonParser.parseString(original).getAsJsonObject();
        badEvent.getAsJsonObject("report").getAsJsonArray("events").get(0).getAsJsonObject().addProperty("kind", "UNKNOWN");
        Files.writeString(file, badEvent.toString());
        test.assertTrue(history.read().join().equals(List.of(neighbor)) && Files.exists(file),
                "Unknown timeline event is isolated, preserving neighboring history and the original file");
    }

    public static void main(String[] args) {
        var test = new ClientAssertions();
        verify(test);
        System.out.println("[MYRIAD-RESULT-HISTORY] passed=" + test.count());
    }
}
