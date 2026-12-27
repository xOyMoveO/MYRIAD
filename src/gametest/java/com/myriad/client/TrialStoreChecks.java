package com.myriad.client;

import com.myriad.game.intro.Exercise;
import com.myriad.game.intro.RecordBook;
import com.myriad.game.intro.TrialStore;
import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;

final class TrialStoreChecks {
    static void verify(ClientAssertions check) {
        var cutoffs=new int[]{0,59,60,69,70,79,80,89,90,94,95,99,100};
        var expected=new String[]{"未通过","未通过","C","C","B","B","A","A","S","S","SS","SS","SSS"};
        for(int i=0;i<cutoffs.length;i++) check.assertTrue(com.myriad.game.intro.RecordBook.grade(cutoffs[i]).equals(expected[i]),"Trial score "+cutoffs[i]);
        check.assertTrue(com.myriad.game.intro.RecordBook.score(20,false)==59,"Required goal failed");
        check.assertTrue(com.myriad.game.intro.Exercise.all().size()==16,"Exercise coverage");
        for(var card:com.myriad.game.intro.Exercise.all().values()) {
            for (var role:com.myriad.character.CharacterType.playableValues()) {
                var course=card.asCourse(role.getId());
                check.assertTrue(course.hero().equals(card.fixedHero()?card.hero():role.getId()),"Mapped exercise "+card.id());
            }
        }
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
            cooperation(check,game);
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
            var doc=store.read();
            var score=doc.book;
            var shooting=com.myriad.game.intro.Exercise.all().get("s3").asCourse("luoxia");
            score.record(shooting,com.myriad.game.intro.Exercise.Mode.STANDARD,true,100,120,20);
            score.unlock(doc);
            check.assertTrue(score.badges.isEmpty(),"No assisted honours");
            for(int i=0;i<12;i++) score.record(shooting,com.myriad.game.intro.Exercise.Mode.STANDARD,false,100,120-i,20);
            score.unlock(doc);
            score.unlock(doc);
            check.assertTrue(score.badges.size()==2 && score.records.size()==2,"Separate boards and idempotent honours");
            var best=score.records.get("s3/luoxia/STANDARD/1/normal");
            check.assertTrue(best.recent.size()==10 && best.best.ticks()==109 && !best.firstPerfect.isBlank(),"Top ten and tie break");
            store.save(doc);
            store.exportProfile();
            var file=game.resolve("myriad-intro").resolve(owner.toString()).resolve("import.json");
            Files.writeString(file,"{invalid");
            boolean rejected=false;
            try { store.preview(false); } catch(IOException expectedFailure) { rejected=true; }
            check.assertTrue(rejected && store.read().book.records.size()==2,"Broken import preserves records");
            Files.copy(file.resolveSibling("export.json"),file,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            store.replace(new TrialStore.Progress());
            check.assertTrue(store.preview(true).book.records.size()==2 && store.preview(false).book.records.size()==2,"Backup and export");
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

    private static void cooperation(ClientAssertions check, java.nio.file.Path game) throws IOException {
        var owner = UUID.randomUUID();
        var store = new TrialStore(game,owner);
        var p = store.read();
        p.course="p06";
        p.courseVersion=1;
        p.checkpoints.put("intro.thunder","POWER");
        store.save(p);
        check.assertTrue(store.read().book.records.isEmpty(),"Legacy practice never becomes a P06 score");
        var course=Exercise.all().get("p06").asCourse("tianxing");
        p.courseVersion=course.version();
        boolean blocked=false;
        try { p.book.record(course,Exercise.Mode.STANDARD,false,100,200,0); }
        catch (IllegalArgumentException expected) { blocked=true; }
        check.assertTrue(blocked && p.book.records.isEmpty(),"P06 cannot be scored without server facts");
        var file=game.resolve("myriad-intro").resolve(owner.toString()).resolve("import.json");
        var gson=new com.google.gson.Gson();
        p.book.badges.add(2);
        reject(check,store,file,gson.toJson(p),"Bare title");
        p.book.badges.clear();
        for (int n=1;n<=7;n++) if (n!=6) {
            var card=Exercise.all().get("p0"+n);
            p.book.record(card.asCourse("tianxing"),Exercise.Mode.STANDARD,false,100,400,0);
        }
        var run=new RecordBook.Run(100,350,0,"2026-12-27",new RecordBook.CooperationFacts(3,201,4,234,6,350));
        var history=new RecordBook.History();
        history.attempts=1;
        history.fastest=350;
        history.best=run;
        history.recent.add(run);
        String key="p06/tianxing/STANDARD/2/normal";
        p.book.records.put(key,history);
        p.book.unlock(p);
        check.assertTrue(!p.book.badges.contains(2),"P06 alone cannot replace P08");
        p.book.record(Exercise.all().get("p08").asCourse("tianxing"),Exercise.Mode.CHALLENGE,false,100,400,0);
        p.book.records.remove(key);
        p.book.records.put("p06/tianxing/STANDARD/2/assist",history);
        p.book.records.put("p06/tianxing/GUIDED/2/normal",history);
        p.book.unlock(p);
        check.assertTrue(!p.book.badges.contains(2),"Assisted and guided practice do not count");
        var partial=new RecordBook.History();
        partial.attempts=1;
        partial.best=new RecordBook.Run(59,240,0,"2026-12-27",new RecordBook.CooperationFacts(3,201,4,234,0,0));
        partial.recent.add(partial.best);
        p.book.records.put(key,partial);
        p.book.unlock(p);
        check.assertTrue(!p.book.badges.contains(2),"A reply without a regroup cannot complete P06");
        store.save(p);
        check.assertTrue(store.read().book.records.get(key).best.score()==59,"Partial results survive reload");
        p.book.records.put(key,history);
        p.book.unlock(p);
        p.book.unlock(p);
        check.assertTrue(p.book.badges.equals(java.util.Set.of(2,3,4)),"Eight completed chapters unlock the title exactly once");
        var json=gson.toJson(p);
        reject(check,store,file,json.replace("STANDARD/2/normal","STANDARD/1/normal"),"Legacy P06 score");
        reject(check,store,file,json.replace("\"courseVersion\":2","\"courseVersion\":3"),"Future P06 course");
        reject(check,store,file,json.replace("\"retreat\":6","\"retreat\":4"),"Replayed serial");
        reject(check,store,file,json.replace("\"reunited\":350","\"reunited\":0"),"Forged completion");
        reject(check,store,file,json.replace("\"cooperation\":","\"unknown\":"),"Missing facts");
        Files.writeString(file,json);
        store.replace(store.preview(false));
        var restored=store.read();
        check.assertTrue(restored.book.badges.contains(2) && restored.book.records.get(key).best.equals(run)
                && "POWER".equals(restored.checkpoints.get("intro.thunder"))
                && !store.preview(true).book.badges.contains(2),"P06 import preserves facts, other checkpoints and backup");
    }

    private static void reject(ClientAssertions check, TrialStore store, java.nio.file.Path file,
            String json, String reason) throws IOException {
        Files.writeString(file,json);
        boolean rejected=false;
        try { store.preview(false); }
        catch (IOException expected) { rejected=true; }
        check.assertTrue(rejected && !store.read().book.badges.contains(2),reason);
    }
}
