package com.myriad.client;

import com.myriad.game.intro.TrialStore;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

final class TrialStoreChecks {
    static void verify(ClientAssertions check) {
        var thunder = com.myriad.game.intro.Course.load().get("intro.thunder");
        var steps = new com.myriad.game.intro.Course.Cursor(thunder, "CAST");
        check.assertTrue(!steps.accept(com.myriad.game.intro.Course.Step.HIT, 1), "Hit before commit");
        check.assertTrue(steps.accept(com.myriad.game.intro.Course.Step.CAST, 5), "Paid cast");
        steps.accept(com.myriad.game.intro.Course.Step.CAST, 6);
        check.assertTrue(!steps.accept(com.myriad.game.intro.Course.Step.HIT, 5), "Stale cast");
        check.assertTrue(steps.accept(com.myriad.game.intro.Course.Step.HIT, 6)
                && !steps.accept(com.myriad.game.intro.Course.Step.HIT, 6), "Single receipt");
        try {
            var game = Files.createTempDirectory("myriad-trial-test").toRealPath();
            var owner = UUID.randomUUID();
            var store = new TrialStore(game, owner);
            var other = new TrialStore(game, UUID.randomUUID());
            var normal = Files.writeString(Files.createDirectories(game.resolve("saves/example")).resolve("level.dat"), "keep");
            for (int i = 0; i < 3; i++) {
                var p = store.read();
                check.assertTrue(p.ask(), "First three offers");
                p.offers++;
                store.save(p);
            }
            check.assertTrue(!store.read().ask() && other.read().ask(), "Profile offer cap");
            var skipped = other.read();
            skipped.skipped = true;
            other.save(skipped);
            check.assertTrue(!other.read().ask() && !other.read().completed, "Skip is not completion");
            var lease = store.create();
            var world = Files.createDirectory(lease.world());
            check.assertTrue(store.recover() == 1 && Files.exists(world), "An open trial survives recovery");
            lease.close();
            check.assertTrue(other.recover() == 0 && Files.exists(world), "Never collect another account");
            var mark = lease.root().resolve("owner");
            var token = Files.readString(mark);
            Files.writeString(mark, "corrupt");
            check.assertTrue(store.recover() == 1 && Files.exists(world), "Unidentified trial retained");
            Files.writeString(mark, token);
            if (!System.getProperty("os.name").startsWith("Windows")) {
                var link = Files.createSymbolicLink(world.resolve("escape"), normal.getParent());
                check.assertTrue(store.recover() == 1 && Files.exists(link), "Linked trial retained");
                Files.delete(link);
            }
            check.assertTrue(store.recover() == 0 && !Files.exists(world) && Files.readString(normal).equals("keep"),
                    "Collect abandoned world without touching ordinary saves");
            try (var tree = Files.walk(game)) {
                for (var p : tree.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        } catch (IOException error) { throw new AssertionError(error); }
    }
}
