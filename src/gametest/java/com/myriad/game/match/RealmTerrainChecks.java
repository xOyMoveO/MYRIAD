package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.realm.RealmTerrain;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

import static com.myriad.game.realm.TerrainPatch.Result.*;

final class RealmTerrainChecks {
    private RealmTerrainChecks() {}

    static void run(ArenaFixtureChecks.Suite suite, List<BlockPos> points) throws Exception {
        var level = suite.server.overworld();
        var file = suite.world.resolve("rf-terrain.json");
        var id = new UUID(427, 1);
        var cells = points.stream().map(p -> new RealmTerrain.Cell(p.getX(), p.getY(), p.getZ(),
                p.getX() == -30 ? RealmTerrain.Tile.INLAY : RealmTerrain.Tile.MARBLE)).toList();
        var map = "24cabd84fdd1cf3735111622be245bc5344986fefb52c2386ca1785fa3ca37a6";
        var area = java.util.Set.copyOf(points);
        var patch = new RealmTerrain(file, level, id, map, cells, area::contains);
        var rider = suite.players.getFirst();
        var other = new RealmTerrain(file, level, new UUID(427, 2), map, cells, area::contains);
        var blocked = new RealmTerrain(file, level, id, map, cells, p -> !p.equals(points.getLast()));
        suite.check(blocked.install() == REJECTED && Files.notExists(file), "protected footprint");
        rider.setPos(-29.5, 94, -29.5);
        suite.check(patch.install() == REJECTED && Files.notExists(file), "actor in future deck");
        rider.setPos(0, 180, 0);
        suite.check(patch.install() == APPLIED && Files.exists(file), "write ahead");
        rider.setPos(-29.5, 95, -29.5);
        suite.check(patch.restore() == QUARANTINED && level.getBlockState(points.getFirst()).is(Blocks.QUARTZ_BLOCK),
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
    }
}
