package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.RealmClock;
import com.myriad.game.realm.RealmPlan;
import com.myriad.game.realm.RealmRun;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.myriad.game.realm.RealmPlan.*;

final class RealmRunChecks {
    private RealmRunChecks() {}

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }

    @FunctionalInterface
    interface Attempt { void run() throws IOException; }

    static void rejected(Attempt attempt) {
        try {
            attempt.run();
            throw new AssertionError("Expected refusal");
        } catch (IOException expected) { /* retained for recovery */ }
    }

    static void run() throws IOException {
        var dir = Files.createTempDirectory("realm-check");
        var file = dir.resolve("state.json");
        try {
            exercise(file);
        } finally {
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".occupied"));
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
        Myriad.LOGGER.info("[realmfall] pool intersection, locked draft, recovery, receipts and cleanup verified");
    }

    private static void exercise(Path file) throws IOException {
        var id = new UUID(427, 1);
        var next = new UUID(427, 2);
        var sky = new Pool(Set.of(World.SKY), Set.of(Tier.NORMAL), Set.of(Anomaly.STORM));
        var bad = new Pool(Set.of(World.SKY), Set.of(Tier.NORMAL), Set.of(Anomaly.GRAVITY));
        check(RealmRun.open(file, id, "CF-1", 1, false, sky).isEmpty(), "disabled");
        check(RealmRun.open(file, id, "CF-1", 1, true, bad).isEmpty(), "excluded anomaly");
        check(RealmPlan.draw(1, List.of(), sky.intersect(bad)).isEmpty(), "no common anomalies");
        rejected(() -> RealmRun.resume(file, id, "CF-1"));
        check(Files.notExists(file), "classic and failed recovery do not write");
        var draw = RealmPlan.draw(427, List.of(), sky.intersect(Pool.FULL)).orElseThrow();
        check(draw.ordinaryWeight() == 70 && draw.finaleDenominator() == 0, "renormalized");
        var a = RealmRun.open(file, id, "CF-1", 427, true, sky).orElseThrow();
        var receipt = new RealmRun.Receipt("core", 1, new UUID(0, 7));
        check(a.view().candidates().equals(List.of(World.SKY)) && !a.award(receipt), "designated draft");
        rejected(() -> RealmRun.resume(file, next, "CF-1"));
        rejected(() -> RealmRun.resume(file, id, "wrong"));
        try {
            a.cleanup(true);
            throw new AssertionError("cleanup before freeze");
        } catch (IllegalStateException expected) { /* active */ }
        check(a.playing(0).orElseThrow() == RealmClock.Stage.OPEN
                && a.playing(4200).orElseThrow() == RealmClock.Stage.ARRIVAL, "skip expired stages");
        var b = RealmRun.open(file, id, "CF-1", 999, false, bad).orElseThrow();
        check(a.snapshot().equals(b.snapshot()) && b.snapshot().plan().equals(draw.plan()), "no reroll");
        check(b.playing(4199).isEmpty() && b.playing(4200).isEmpty() && b.award(receipt), "first receipt");
        rejected(() -> a.freeze(true));
        check(a.snapshot().state() == RealmClock.State.ACTIVE, "stale writer rolled back");
        var c = RealmRun.open(file, id, "CF-1", 1, true, sky).orElseThrow();
        check(!c.award(receipt) && c.receipts().size() == 1, "receipt replay");
        var anotherSeat = new RealmRun.Receipt("core", 1, new UUID(0, 8));
        var anotherRound = new RealmRun.Receipt("core", 2, receipt.seat());
        check(c.award(anotherSeat) && c.award(anotherRound), "seat and round entitlements");
        var stale = RealmRun.resume(file, id, "CF-1");
        c.freeze(true);
        var frozen = Files.readString(file);
        rejected(() -> stale.award(new RealmRun.Receipt("core", 3, receipt.seat())));
        var resumed = RealmRun.resume(file, id, "CF-1");
        resumed.freeze(false);
        check(resumed.receipts().equals(Set.of(receipt, anotherSeat, anotherRound))
                && resumed.playing(14400).isEmpty() && resumed.history().size() == 1
                && frozen.equals(Files.readString(file)), "frozen result is immutable");
        c.freeze(true);
        check(!c.award(new RealmRun.Receipt("core", 3, receipt.seat())), "award after result");
        c.cleanup(false);
        rejected(() -> RealmRun.open(file, next, "CF-1", 1, false, sky));
        rejected(() -> RealmRun.open(file, id, "wrong", 1, true, sky));
        c.cleanup(true);
        check(RealmRun.open(file, next, "CF-1", 1, true, sky).isEmpty(), "no repeat across restart");
        var d = RealmRun.open(file, next, "CF-1", 1, true, Pool.FULL).orElseThrow();
        d.playing(100);
        var disk = Files.readString(file);
        Files.delete(file);
        rejected(() -> RealmRun.open(file, id, "CF-1", 7, true, Pool.FULL));
        rejected(() -> RealmRun.resume(file, next, "CF-1"));
        check(Files.notExists(file), "missing checkpoint must not unlock arena");
        Files.writeString(file, "{");
        rejected(() -> d.freeze(true));
        check(d.snapshot().state() == RealmClock.State.ACTIVE && Files.readString(file).equals("{"),
                "failed freeze cannot overwrite evidence");
        Files.writeString(file, disk);
        d.freeze(false);
        d.cleanup(true);
        check(d.history().equals(List.of(new Previous(draw.plan()))) && d.receipts().isEmpty(), "abort");
        d.cleanup(false);
        check(RealmRun.resume(file, next, "CF-1").snapshot().state() == RealmClock.State.RESTORED,
                "late quarantine cannot revoke release");
        var json = Files.readString(file);
        for (String invalid : List.of("null", "{", json.substring(0, json.length() / 2),
                json.replace("\"version\":2", "\"version\":1"), json.replace("\"version\":1", "\"version\":0"),
                json.replace("\"tick\":100,", ""), json.replace("\"pending\":", "\"unknown\":"))) {
            check(!invalid.equals(json), "failure injection must change the checkpoint");
            Files.writeString(file, invalid);
            rejected(() -> RealmRun.open(file, next, "CF-1", 1, true, sky));
            check(Files.readString(file).equals(invalid), "preserve damaged file");
        }
    }
}
