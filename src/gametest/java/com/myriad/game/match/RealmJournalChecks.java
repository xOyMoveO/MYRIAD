package com.myriad.game.match;

import com.myriad.game.realm.exploration.JournalFile;
import com.myriad.game.realm.exploration.RealmJournal;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;

import static com.myriad.game.realm.exploration.RealmJournal.*;

final class RealmJournalChecks {
    private RealmJournalChecks() {}

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void reject(Runnable attempt) {
        try {
            attempt.run();
            throw new AssertionError("Untrusted journal accepted");
        } catch (IllegalArgumentException expected) { }
    }

    static void run() throws IOException {
        var root = Files.createTempDirectory("realm-journal");
        var owner = UUID.randomUUID();
        var other = UUID.randomUUID();
        var file = root.resolve("config/myriad-journeys/" + owner + ".json");
        try {
            var store = new JournalFile(root, owner);
            var j = store.journal();
            check(j.level() == 1 && !j.available(World.END), "Private start");
            reject(() -> j.theme(World.WHALE));
            reject(() -> j.backdrop(Background.WONDER, World.WHALE));
            reject(j::visit);
            check(!j.study(World.SKY, Topic.WONDER), "Cannot jump to finale");
            j.record(false);
            var e = new Entry(UUID.randomUUID(), 7, World.SKY, Observation.WARDEN);
            check(!j.observe(e), "Disabled observations");
            j.record(true);
            check(j.observe(e) && !j.observe(e) && j.progress(World.SKY) == 0, "Separate observations");
            check(!j.observe(new Entry(e.session(), 5, World.SKY, Observation.ARRIVAL)), "Stale replay");
            for (int i = 0; i < LIMIT; i++)
                j.observe(new Entry(UUID.randomUUID(), 100, World.END, Observation.ARRIVAL));
            check(j.snapshot().entries().size() == LIMIT && !j.snapshot().entries().contains(e), "Bounded journal");
            j.remove(j.snapshot().entries().getFirst());
            check(j.snapshot().entries().size() == LIMIT - 1, "Remove observation");
            for (var world : List.of(World.GATES, World.MACHINE, World.WHALE, World.SKY, World.TIME,
                    World.GHOST, World.TREE, World.STAR, World.INVERSION, World.BEARER, World.END)) {
                int sum = 0;
                for (Topic topic : Topic.values()) {
                    check(j.study(world, topic) && !j.study(world, topic), "One study credit");
                    sum += topic.weight;
                    check(j.progress(world) == sum, "Weights");
                }
                check(sum == 100, "Study completion");
                if (world == World.MACHINE) check(j.chapter(2) && !j.chapter(1), "Out of order");
            }
            j.visit();
            for (int i = 0; i < 10; i++) check(j.chapter(i), "All chapters");
            check(j.level() == 60 && j.rank() == 6 && j.fragments() == 10, "Paper album complete");
            j.pin(World.SKY);
            j.pin(World.WHALE);
            j.pin(World.END);
            j.visibility(0, Visibility.SERVER);
            j.visibility(2, Visibility.FRIENDS);
            check(j.preview(Visibility.FRIENDS).equals(List.of(World.SKY, World.END)), "Friend preview");
            j.pin(World.SKY);
            check(j.preview(Visibility.SERVER).isEmpty(), "Private items retain their own permissions");
            j.theme(World.END);
            j.place(World.SKY, 4);
            j.place(World.WHALE, 4);
            j.follow(World.WHALE);
            j.feed();
            j.backdrop(Background.WONDER, World.SKY);
            reject(() -> RealmJournal.restore(other, j.snapshot()));
            check(store.save() && new JournalFile(root, owner).journal().snapshot().equals(j.snapshot()), "Round trip");
            check(new JournalFile(root, other).journal().level() == 1, "Owner isolation");
            String corrupt = Files.readString(file).replaceFirst("SKY", "END");
            Files.writeString(file, corrupt);
            var damaged = new JournalFile(root, owner);
            check(damaged.readOnly() && !damaged.save() && damaged.journal().level() == 1
                    && Files.readString(file).equals(corrupt), "Do not overwrite damaged data");
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.getParent());
            Files.deleteIfExists(root.resolve("config"));
            Files.deleteIfExists(root);
        }
    }
}
