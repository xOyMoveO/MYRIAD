package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.realm.RealmClock;
import com.myriad.game.realm.RealmPlan;
import com.myriad.game.realm.RealmRun;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.SkyApproach;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.TerrainPatch.Result.*;

final class RealmTerrainChecks {
    private RealmTerrainChecks() {}

    static void run(ArenaFixtureChecks.Suite suite, List<BlockPos> points) throws Exception {
        var level = suite.server.overworld();
        var file = suite.world.resolve("rf-terrain.json");
        var id = new UUID(427, 1);
        var cells = points.stream().map(p -> new RealmTerrain.Cell(p.getX(), p.getY(), p.getZ(),
                p.getX() == -30 ? RealmTerrain.Tile.INLAY : RealmTerrain.Tile.MARBLE)).toList();
        var map = SkyApproach.CF1;
        var area = Set.copyOf(points);
        var patch = new RealmTerrain(file, level, id, map, cells, area::contains);
        var rider = suite.players.getFirst();
        var other = new RealmTerrain(file, level, new UUID(427, 2), map, cells, area::contains);
        var blocked = new RealmTerrain(file, level, id, map, cells, p -> !p.equals(points.getLast()));
        suite.check(blocked.install() == REJECTED && Files.notExists(file), "protected footprint");
        rider.setPos(-29.5, 94, -29.5);
        suite.check(patch.install() == REJECTED && Files.notExists(file), "actor in future deck");
        rider.setPos(0, 180, 0);
        // Withdraw permission at the 18th actual write, after both preflight scans.
        var denied = new java.util.concurrent.atomic.AtomicBoolean();
        var interrupted = new RealmTerrain(file, level, id, map, cells, p -> {
            if (p.equals(points.get(17)) && level.getBlockState(points.get(16)).is(Blocks.QUARTZ_BLOCK)
                    && denied.compareAndSet(false, true)) return false;
            return area.contains(p);
        });
        suite.check(interrupted.install() == CLEAN && denied.get()
                && points.stream().allMatch(p -> level.getBlockState(p).is(Blocks.AIR)), "partial commit rollback");
        suite.check(other.install() == REJECTED && suite.server.saveEverything(true, true, true), "rollback barrier");
        interrupted.releaseAfterSave();
        suite.check(patch.install() == APPLIED && Files.exists(file), "write ahead");
        suite.check(points.stream().allMatch(p -> RealmTerrain.supports(level, p))
                && !RealmTerrain.supports(level, points.getFirst().below()), "only committed supports");
        var altered = points.getFirst();
        level.setBlockAndUpdate(altered, Blocks.STONE.defaultBlockState());
        suite.check(!RealmTerrain.supports(level, altered), "foreign support");
        level.setBlockAndUpdate(altered, Blocks.QUARTZ_BLOCK.defaultBlockState());
        suite.check(!RealmTerrain.supports(level, altered), "lost ownership cannot reappear");
        var journal = Files.readString(file);
        var changed = new RealmTerrain(file, level, id, map, cells.reversed(), area::contains);
        suite.check(changed.restore() == QUARANTINED, "modified template cannot claim terrain");
        RealmRunChecks.rejected(changed::releaseAfterSave);
        Files.writeString(file, journal.substring(0, journal.length() / 2));
        try {
            RealmRunChecks.rejected(patch::restore);
            suite.check(other.install() == REJECTED && level.getBlockState(points.getFirst()).is(Blocks.QUARTZ_BLOCK),
                    "corrupt intent retains lock and blocks");
        } finally {
            Files.writeString(file, journal);
        }
        rider.setPos(-29.5, 95, -29.5);
        suite.check(patch.restore() == QUARANTINED && level.getBlockState(points.getFirst()).is(Blocks.QUARTZ_BLOCK)
                && points.stream().noneMatch(p -> RealmTerrain.supports(level, p)),
                "no removal under feet");
        rider.setPos(0, 180, 0);
        // Emulate a process exit with some chunk changes missing and one external modification.
        for (int i = 0; i < 17; i++) level.setBlockAndUpdate(points.get(i), Blocks.AIR.defaultBlockState());
        var external = points.getLast();
        level.setBlockAndUpdate(external, Blocks.STONE.defaultBlockState());
        suite.check(other.install() == REJECTED && other.restore() == QUARANTINED, "foreign owner");
        var recovered = new RealmTerrain(file, level, id, map, cells, area::contains);
        suite.check(recovered.restore() == QUARANTINED && level.getBlockState(external).is(Blocks.STONE),
                "preserve external block");
        suite.check(points.stream().limit(48).allMatch(p -> level.getBlockState(p).is(Blocks.AIR)), "partial cleanup");
        level.setBlockAndUpdate(external, Blocks.AIR.defaultBlockState());
        suite.check(recovered.restore() == CLEAN && other.install() == REJECTED, "pending save barrier");
        suite.check(suite.server.saveEverything(true, true, true), "flush test world");
        recovered.releaseAfterSave();
        suite.check(Files.notExists(file) && points.stream().allMatch(p -> level.getBlockState(p).is(Blocks.AIR)),
                "terrain release");
        Myriad.LOGGER.info("[realmfall] CF-1 occupancy, partial recovery, foreign edits, save and release verified");
        cycles(suite, cells, area);
    }

    private static void cycles(ArenaFixtureChecks.Suite suite, List<RealmTerrain.Cell> cells, Set<BlockPos> area)
            throws Exception {
        var level = suite.server.overworld();
        var rider = suite.players.getFirst();
        var gravity = rider.isNoGravity();
        var nav = AiArenaNavGrid.active();
        var state = suite.world.resolve("rf-cycles.json");
        var journal = suite.world.resolve("rf-cycle-deck.json");
        var map = SkyApproach.CF1;
        var receipt = new RealmRun.Receipt("ring", 1, rider.getUUID());
        var west = new Vec3(-31.5, 94, -29.5);
        var east = west.add(1, 0, 0);
        long started = System.nanoTime();
        for (int i = 0; i < 100; i++) {
            var id = new UUID(590, i);
            var next = new UUID(590, i + 1);
            int cut = i % 5;
            String label = "CF-1 cycle " + i + " cut " + cut;
            var run = RealmRun.open(state, id, map, 427 + i, true, RealmPlan.Pool.FULL).orElseThrow();
            var deck = new RealmTerrain(journal, level, id, map, cells, area::contains);
            var other = new RealmTerrain(journal, level, next, map, cells, area::contains);
            suite.check(run.receipts().isEmpty() && run.install(level, deck) == REJECTED, label + " draft");
            if (cut == 0) run = RealmRun.resume(state, id, map);
            run.playing(4200);
            suite.check(run.install(level, deck) == APPLIED && !AiArenaNavGrid.isPhysicsSweepClear(level, west, east)
                    && !AiArenaNavGrid.isPhysicsSweepClear(level, east, west), label + " collision");
            for (var cell : cells) {
                var block = cell.x() == -30 ? Blocks.GOLD_BLOCK : Blocks.QUARTZ_BLOCK;
                if (!level.getBlockState(cell.pos()).is(block)) throw new AssertionError(label + " " + cell);
            }
            if (cut == 1) {
                // Older chunk contents may return in any order. The middle of the deck need not lead.
                for (int k = 0; k < 17; k++)
                    level.setBlockAndUpdate(cells.get((k * 11) % 49).pos(), Blocks.AIR.defaultBlockState());
                run = RealmRun.resume(state, id, map);
            }
            var actor = EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.MOB_SUMMONED);
            if (actor == null) throw new AssertionError(label + " missing proxy");
            actor.setPos(-29.5, 95, -29.5);
            actor.setNoGravity(true);
            suite.check(run.spawn(level, actor) && level.getEntity(actor.getUUID()) == actor
                    && run.gravity(level, rider, !gravity) && rider.isNoGravity() != gravity
                    && run.award(receipt), label + " resources");
            if (cut == 2) run = RealmRun.resume(state, id, map);
            suite.check(!run.award(receipt) && other.install() == REJECTED, label + " occupied");
            run.freeze(true);
            if (cut == 3) run = RealmRun.resume(state, id, map);
            var frozen = run.snapshot();
            var history = run.history();
            run.freeze(false);
            suite.check(run.snapshot().equals(frozen) && run.history().equals(history) && !run.award(
                    new RealmRun.Receipt("ring", 2, rider.getUUID())), label + " frozen");
            if (cut == 4) {
                suite.check(!run.cleanup(level, List.of()), label + " missing template");
                run = RealmRun.resume(state, id, map);
                suite.check(run.snapshot().state() == RealmClock.State.QUARANTINED, label + " quarantined");
            }
            var owner = run;
            RealmRunChecks.rejected(() -> owner.cleanup(true));
            RealmRunChecks.rejected(() -> RealmRun.open(state, next, map, 1, true, RealmPlan.Pool.FULL));
            var recovered = new RealmTerrain(journal, level, id, map, cells, area::contains);
            suite.check(owner.cleanup(level, List.of(recovered)) && owner.snapshot().state() == RealmClock.State.RESTORED
                    && owner.cleanup(level, List.of(recovered)) && Files.notExists(journal), label + " release");
            suite.check(cells.stream().allMatch(c -> level.getBlockState(c.pos()).is(Blocks.AIR)
                    && !RealmTerrain.supports(level, c.pos()))
                    && actor.isRemoved() && rider.isNoGravity() == gravity && owner.receipts().equals(Set.of(receipt))
                    && AiArenaNavGrid.active() == nav && AiArenaNavGrid.isPhysicsSweepClear(level, west, east)
                    && AiArenaNavGrid.isPhysicsSweepClear(level, east, west), label + " residue");
        }
        Myriad.LOGGER.info("[realmfall] CF-1 100x49 journaled cycles, cuts=20/20/20/20/20, seed=427..526, "
                + "block/actor/gravity/receipt/sweep mismatches=0, {} ms", (System.nanoTime() - started) / 1000000);
    }
}
