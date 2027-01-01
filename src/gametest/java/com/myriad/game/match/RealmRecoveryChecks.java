package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.RealmChannel;
import com.myriad.game.realm.RealmClock;
import com.myriad.game.realm.RealmPlan;
import com.myriad.game.realm.RealmRun;
import com.myriad.game.realm.RealmSchedule;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.TerrainPatch;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;

import static com.myriad.game.realm.RealmChannel.Result.*;
import static com.myriad.game.realm.RealmSchedule.Channel.*;
import static com.myriad.game.realm.RealmSchedule.Kind.*;

final class RealmRecoveryChecks {
    private RealmRecoveryChecks() {}

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    /** A synthetic GameTest fallback for machines without a dedicated fixture. No imported run is reused. */
    static boolean restartOnly(MinecraftServer server) throws IOException {
        String stage = System.getenv("MYRIAD_REALMFALL_RESTART");
        if (stage == null || stage.isBlank()) return false;
        var suite = new ArenaFixtureChecks.Suite(server);
        Path directory = Path.of("").toAbsolutePath().normalize();
        check(Boolean.getBoolean("myriad.combatTests") && Boolean.getBoolean("fabric-api.gametest")
                && System.getProperty("myriad.aiMapRun") == null && directory.endsWith("run-fabric-gametest")
                && suite.world.toRealPath().equals(directory.resolve("world")), "isolated synthetic GameTest only");
        restart(suite, stage);
        return true;
    }

    /** Dedicated entry uses ArenaFixtureChecks' synthetic-only manifest check. Each stage is a fresh JVM. */
    static void restart(ArenaFixtureChecks.Suite suite, String stage) throws IOException {
        var level = suite.server.overworld();
        String token = System.getenv().getOrDefault("MYRIAD_REALMFALL_RESTART_ID", "first");
        check(token.matches("[a-z0-9]{1,16}"), "invalid restart token");
        Path root = suite.world.resolve("realm-restart-" + token);
        var pid = Long.toString(ProcessHandle.current().pid());
        if (stage.equals("realm-write")) Files.createDirectory(root);
        check(Files.isDirectory(root) && !Files.isSymbolicLink(root), "missing synthetic restart directory");
        var id = new UUID(427, 590);
        var other = new UUID(427, 591);
        var map = "synthetic-restart-v1";
        Path game = root.resolve("run.json"), journal = root.resolve("platform.json");
        var cells = new ArrayList<RealmTerrain.Cell>();
        for (BlockPos p : BlockPos.betweenClosed(-45, 218, -45, -39, 218, -39)) {
            level.getChunk(p.getX() >> 4, p.getZ() >> 4);
            cells.add(new RealmTerrain.Cell(p.getX(), p.getY(), p.getZ(), RealmTerrain.Tile.MARBLE));
        }
        var patch = new RealmTerrain(journal, level, id, map, cells, p -> p.getY() == 218
                && p.getX() >= -45 && p.getX() <= -39 && p.getZ() >= -45 && p.getZ() <= -39);
        var receipt = new RealmRun.Receipt("ring", 1, new UUID(427, 7));
        var expected = RealmPlan.draw(427, List.of());
        var external = cells.getLast().pos();
        switch (stage) {
            case "realm-write" -> {
                var run = RealmRun.open(game, id, map, 427, true, RealmPlan.Pool.FULL).orElseThrow();
                run.playing(4200);
                check(run.install(level, patch) == TerrainPatch.Result.APPLIED && run.award(receipt), "checkpoint");
                run.freeze(true);
                // Emulate an older chunk reaching disk. Preserve an unrelated edit until explicit repair.
                for (int i = 17; i < cells.size(); i++)
                    level.setBlockAndUpdate(cells.get(i).pos(), Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(external, Blocks.STONE.defaultBlockState());
                check(suite.server.saveEverything(true, true, true), "flush partial platform");
            }
            case "realm-recover" -> {
                check(!pid.equals(Files.readString(root.resolve("realm-write"))), "expected second JVM");
                var run = RealmRun.resume(game, id, map);
                check(run.snapshot().state() == RealmClock.State.FROZEN && run.snapshot().plan().equals(expected)
                        && run.snapshot().tick() == 4200 && run.receipts().equals(Set.of(receipt)), "frozen reload");
                run.freeze(false);
                check(!run.award(new RealmRun.Receipt("ring", 2, receipt.seat()))
                        && run.history().equals(List.of(new RealmPlan.Previous(expected))), "immutable result");
                for (int i = 0; i < cells.size(); i++) {
                    var block = i < 17 ? Blocks.QUARTZ_BLOCK : i == 48 ? Blocks.STONE : Blocks.AIR;
                    check(level.getBlockState(cells.get(i).pos()).is(block), "disk block " + i);
                }
                check(!run.cleanup(level, List.of(patch)) && run.snapshot().state() == RealmClock.State.QUARANTINED
                        && level.getBlockState(external).is(Blocks.STONE), "blocked by foreign edit");
                RealmRunChecks.rejected(() -> RealmRun.open(game, other, map, 1, true, RealmPlan.Pool.FULL));
                check(cells.stream().limit(48).allMatch(c -> level.getBlockState(c.pos()).is(Blocks.AIR)),
                        "recover owned cells");
                level.setBlockAndUpdate(external, Blocks.AIR.defaultBlockState());
                check(run.cleanup(level, List.of(patch)), "verified recovery");
            }
            case "realm-verify" -> {
                check(!pid.equals(Files.readString(root.resolve("realm-recover"))), "expected third JVM");
                var run = RealmRun.resume(game, id, map);
                check(run.snapshot().state() == RealmClock.State.RESTORED && run.receipts().equals(Set.of(receipt))
                        && run.history().equals(List.of(new RealmPlan.Previous(expected))) && Files.notExists(journal)
                        && cells.stream().allMatch(c -> level.getBlockState(c.pos()).is(Blocks.AIR)), "clean disk");
                var next = RealmRun.open(game, other, map, 428, true, RealmPlan.Pool.FULL).orElseThrow();
                check(next.receipts().isEmpty() && !next.snapshot().plan().worlds().getFirst()
                        .equals(expected.worlds().getFirst()), "no reward or world repeat");
                next.freeze(false);
                next.cleanup(true);
            }
            default -> throw new IllegalArgumentException("Unknown realm restart stage " + stage);
        }
        Files.writeString(root.resolve(stage), pid, java.nio.file.StandardOpenOption.CREATE_NEW);
        suite.check(true, "realm restart " + stage + " verified, pid=" + pid);
        Myriad.LOGGER.info("[realmfall-restart] stage={} pid={} token={} seed=427 cells=49 verified", stage, pid, token);
    }

    static void run() throws IOException {
        var dir = Files.createTempDirectory("realm-cycles");
        var path = dir.resolve("game.json");
        long started = System.nanoTime();
        try {
            for (int i=0; i<100; i++) {
                var id = new UUID(427,i);
                var run = RealmRun.open(path,id,"CF-1",427+i,true,RealmPlan.Pool.FULL).orElseThrow();
                check(run.receipts().isEmpty(), "receipt leak");
                var plan = run.snapshot().plan();
                var receipt = new RealmRun.Receipt("ring",1,new UUID(2,0));
                int cut = i%5;
                if (cut>0) run.playing(4200);
                if (cut>1) check(run.award(receipt),"first receipt");
                if (cut>2) run.freeze(true);
                if (cut>3) run.cleanup(false);
                var restored = RealmRun.open(path,id,"CF-1",1,false,RealmPlan.Pool.FULL).orElseThrow();
                check(restored.snapshot().plan().equals(plan) && restored.snapshot().equals(run.snapshot()),"cut "+cut);
                if (cut>1) check(!restored.award(receipt),"duplicate receipt");
                restored.freeze(false);
                restored.cleanup(true);
                check(restored.snapshot().state()==RealmClock.State.RESTORED && restored.history().size()<=3,"release");
            }
        } finally {
            Files.deleteIfExists(path.resolveSibling(path.getFileName() + ".occupied"));
            Files.deleteIfExists(path);
            Files.deleteIfExists(dir);
        }
        Myriad.LOGGER.info("[realmfall] 100 boundary reloads, 5 cut points in {} ms", (System.nanoTime()-started)/1000000);
        channel();
        schedule();
    }

    private static void channel() {
        var match = new UUID(427,30);
        var viewer = new UUID(427,31);
        var audience = new RealmChannel.Audience(match,viewer,7,1);
        var none = new RealmChannel.PublicState(3600,0,600,0);
        var sky = new RealmChannel.PublicState(4200,3,0,1);
        var update = new RealmChannel.PublicState(4205,3,0,1);
        var full = RealmChannel.encode(audience,1,null,none);
        var delta = RealmChannel.encode(audience,2,none,sky);
        var clock = RealmChannel.encode(audience,3,sky,update);
        var correction = RealmChannel.encode(audience,4,null,update);
        check(full.length==69 && clock.length==65,"wire budget");
        var stream = new RealmChannel(audience);
        check(stream.receive(full)==ACCEPTED && stream.receive(clock)==NEED_FULL && stream.visible()==null,
                "pause after a gap");
        var lateDelta = stream.receive(delta);
        var lateFull = stream.receive(RealmChannel.encode(audience,2,null,sky));
        check((lateDelta==NEED_FULL || lateDelta==STALE) && (lateFull==NEED_FULL || lateFull==STALE)
                && stream.visible()==null, "late data cannot reopen a gapped stream");
        check(stream.receive(correction)==ACCEPTED && stream.receive(delta)==STALE && stream.visible().equals(update),
                "recovery");
        check(stream.receive(RealmChannel.encode(audience,5,null,none))==STALE && stream.visible().equals(update),
                "new serial cannot rewind the match clock");
        for (var foreign : java.util.List.of(new RealmChannel.Audience(viewer,viewer,7,1),
                new RealmChannel.Audience(match,match,7,1), new RealmChannel.Audience(match,viewer,8,1),
                new RealmChannel.Audience(match,viewer,7,2)))
            check(new RealmChannel(foreign).receive(full)==STALE, "foreign stream");
        for (int i=0; i<full.length; i++)
            check(new RealmChannel(audience).receive(java.util.Arrays.copyOf(full,i))==INVALID,"truncated "+i);
        record Delivery(int arrival, byte[] bytes) {}
        for (int rtt : new int[]{0,80,150,250}) {
            var ordered = new java.util.ArrayList<Delivery>();
            var channel = new RealmChannel(audience);
            var random = new java.util.Random(427);
            for (int i=1; i<=200; i++) {
                int arrival = i*50+rtt/2+random.nextInt(0,81);
                var next = new RealmChannel.PublicState(i, i%8,0,i%4);
                byte[] bytes = RealmChannel.encode(audience,i,i%20==1 ? null
                        : new RealmChannel.PublicState(i-1,(i-1)%8,0,(i-1)%4),next);
                if (i<65 || i>85) ordered.add(new Delivery(arrival,bytes));
                if (i%19==0) ordered.add(new Delivery(arrival+80,bytes));
            }
            ordered.sort(java.util.Comparator.comparingInt(Delivery::arrival));
            long seen = -1;
            for (var packet : ordered) {
                if (channel.receive(packet.bytes)==ACCEPTED) {
                    check(channel.visible().elapsed()>seen,"duplicate or rollback");
                    seen = channel.visible().elapsed();
                }
            }
            check(channel.receive(RealmChannel.encode(audience,201,null,update))==ACCEPTED
                    && channel.visible().equals(update),"full after reconnect");
        }
        Myriad.LOGGER.info("[realmfall] isolated trace RTT 0/80/150/250 ms + jitter, full={} clock={}",full.length,clock.length);
    }

    private static void schedule() {
        var schedule = new RealmSchedule();
        var tide = new RealmSchedule.Event("tide",ANOMALY,LOCAL,0,200,20,20,true);
        var sky = new RealmSchedule.Event("sky",REBUILD,MAIN,0,200,60,20,true);
        var stars = new RealmSchedule.Event("stars",BOSS,MAIN,0,110,20,100,false);
        var supply = new RealmSchedule.Event("box",SUPPLY,LOCAL,0,50,15,20,false);
        check(schedule.offer(tide) && schedule.offer(stars) && schedule.offer(sky)
                && schedule.offer(supply) && !schedule.offer(sky),"unique events");
        var opening = schedule.step(0).advertised();
        check(opening.size()==2 && opening.getFirst().event()==sky && opening.getLast().event()==supply,"priority");
        check(schedule.step(60).expired().equals(java.util.List.of("box")) && schedule.step(60).committed().isEmpty(),
                "skip expired effects");
        check(schedule.step(80).advertised().size()==2 && schedule.step(99).committed().isEmpty()
                && schedule.step(100).committed().size()==2 && schedule.step(100).committed().isEmpty(),"full warnings");
        schedule.freeze();
        check(!schedule.offer(tide) && schedule.step(300).committed().isEmpty(),"schedule freeze");
        Myriad.LOGGER.info("[realmfall] one main, one local, single writer and simultaneous deadlines verified");
    }
}
