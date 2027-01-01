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
    private interface Attempt { void run() throws IOException; }

    private static void rejected(Attempt attempt) {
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
        check(Files.notExists(file), "classic path does not write");
        var draw = RealmPlan.draw(427, List.of(), sky.intersect(Pool.FULL)).orElseThrow();
        check(draw.ordinaryWeight() == 70 && draw.finaleDenominator() == 0, "renormalized");
        var a = RealmRun.open(file, id, "CF-1", 427, true, sky).orElseThrow();
        var receipt = new RealmRun.Receipt("core", 1, new UUID(0, 7));
        check(a.view().candidates().equals(List.of(World.SKY)) && !a.award(receipt), "designated draft");
        a.playing(0);
        a.playing(4200);
        var b = RealmRun.open(file, id, "CF-1", 999, false, bad).orElseThrow();
        check(a.snapshot().equals(b.snapshot()) && b.snapshot().plan().equals(draw.plan()), "no reroll");
        check(b.playing(4199).isEmpty() && b.award(receipt), "first receipt");
        rejected(() -> a.freeze(true));
        check(a.snapshot().state() == RealmClock.State.ACTIVE, "stale writer rolled back");
        var c = RealmRun.open(file, id, "CF-1", 1, true, sky).orElseThrow();
        check(!c.award(receipt) && c.receipts().size() == 1, "receipt replay");
        c.freeze(true);
        c.freeze(true);
        check(!c.award(new RealmRun.Receipt("core", 2, receipt.seat())), "award after result");
        c.cleanup(false);
        rejected(() -> RealmRun.open(file, next, "CF-1", 1, false, sky));
        rejected(() -> RealmRun.open(file, id, "wrong", 1, true, sky));
        c.cleanup(true);
        check(RealmRun.open(file, next, "CF-1", 1, true, sky).isEmpty(), "no repeat across restart");
        var d = RealmRun.open(file, next, "CF-1", 1, true, Pool.FULL).orElseThrow();
        d.playing(100);
        d.freeze(false);
        d.cleanup(true);
        check(d.history().equals(List.of(new Previous(draw.plan()))) && d.receipts().isEmpty(), "abort");
        var json = Files.readString(file);
        for (String invalid : List.of("null", "{", json.replace("\"version\":1", "\"version\":0"))) {
            Files.writeString(file, invalid);
            rejected(() -> RealmRun.open(file, next, "CF-1", 1, true, sky));
            check(Files.readString(file).equals(invalid), "preserve damaged file");
        }
    }
}
