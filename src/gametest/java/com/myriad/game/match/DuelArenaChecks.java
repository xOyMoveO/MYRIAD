package com.myriad.game.match;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.lane.VisionSystem;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** Run only in a disposable flat GameTest world. Never reuse a pre-existing arena. */
public final class DuelArenaChecks {
    private DuelArenaChecks() {}

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError("duel arena: " + message);
    }

    private static BlockPos offset(JsonArray v) {
        return new BlockPos(v.get(0).getAsInt(), v.get(1).getAsInt(), v.get(2).getAsInt());
    }

    private static void removeIfEmpty(Path folder) throws IOException {
        try {
            Files.deleteIfExists(folder);
        } catch (DirectoryNotEmptyException occupied) {
            // Another test owns files in this parent.
        }
    }

    public static void run(GameTestHelper helper) {
        withCourt(helper, null);
    }

    /** Reuse the same verified, empty-site-only setup and teardown for the online journey. */
    public static void withCourt(GameTestHelper helper, Runnable exercise) {
        var server = helper.getLevel().getServer();
        var level = DuelArena.level(server);
        var path = server.getWorldPath(LevelResource.ROOT).resolve("myriad_arenas/duel/arena.json");
        boolean removeSubdir = Files.notExists(path.getParent());
        boolean removeParent = Files.notExists(path.getParent().getParent());
        check(level == server.overworld(), "ordinary 26.3 overworld");
        check(Files.notExists(path) && !DuelArena.verify(server) && DuelArena.issue(server).equals("missing"),
                "no automatic installation");
        var selected = MatchArena.active();
        var center = DuelArena.center();
        var origin = BlockPos.containing(center);
        try (var stream = DuelArenaChecks.class.getResourceAsStream("/data/myriad/duel/arena.json")) {
            var spec = JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(stream),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            var min = origin.offset(offset(spec.getAsJsonArray("origin")));
            var max = min.offset(offset(spec.getAsJsonArray("size"))).offset(-1, -1, -1);
            for (var pos : BlockPos.betweenClosed(min, max))
                if (!level.isEmptyBlock(pos)) throw new AssertionError("Occupied GameTest site at " + pos);
            try {
                if (exercise != null) {
                    check(DuelArena.create(server) && DuelArena.verify(server), "journey arena admission");
                    exercise.run();
                    return;
                }
                level.setBlock(min, Blocks.DIAMOND_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                check(!DuelArena.create(server) && !Files.exists(path) && level.getBlockState(min).is(Blocks.DIAMOND_BLOCK),
                        "a single pre-existing block prevents writing");
                level.setBlock(min, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                check(DuelArena.create(server) && DuelArena.verify(server), "explicit placement and admission");
                check(!DuelArena.create(server), "second placement refused");
                check(MatchArena.active() == selected, "host selection unchanged");
                var blue = DuelArena.spawn(true);
                var red = DuelArena.spawn(false);
                check(blue.distanceTo(red) == 36 && blue.lerp(red, .5).equals(center), "mirrored starts");
                check(!VisionSystem.clearSight(level, blue.add(0, 1.62, 0), red.add(0, 1.62, 0)),
                        "cover blocks the opening shot");
                check(VisionSystem.clearSight(level, blue.add(0, 1.62, 5), red.add(0, 1.62, 5)),
                        "flank remains open");
                check(DuelArena.inside(center.add(24, 10, 0)) && !DuelArena.inside(center.add(24.01, 0, 0))
                        && !DuelArena.allowed(DuelArena.stands()), "horizontal arena boundary");
                for (int sign : new int[]{-1, 1}) {
                    check(DuelArena.allowed(center.add(sign * 12, 3, 0)), "walkable wall tops");
                    check(!DuelArena.allowed(center.add(0, 6, sign * 11))
                            && DuelArena.allowed(center.add(0, 7, sign * 11)), "no landing on a crystal");
                }
                check(DuelArena.brushId(center.add(0, 1, -16)) == 1 && DuelArena.brushId(center.add(0, 1, 16)) == 2,
                        "separate tactical patches");
                for (var patch : DuelArena.brushes()) {
                    check(DuelArena.brush(Vec3.atBottomCenterOf(patch.min()))
                            && DuelArena.brush(Vec3.atBottomCenterOf(patch.max()))
                            && !DuelArena.brush(Vec3.atBottomCenterOf(patch.max().above())), "brush bounds");
                }
                var config = Files.readString(path);
                Files.writeString(path, "{}");
                check(!DuelArena.verify(server) && DuelArena.issue(server).equals("config"), "reject stale definition");
                Files.writeString(path, config);
                level.setBlock(origin.below(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                check(!DuelArena.verify(server) && DuelArena.issue(server).equals("terrain"), "reject missing floor");
            } finally {
                for (var p : BlockPos.betweenClosed(min, max)) {
                    if (!level.isEmptyBlock(p)) level.setBlock(p, Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
                Files.deleteIfExists(path);
                if (removeSubdir) removeIfEmpty(path.getParent());
                if (removeParent) removeIfEmpty(path.getParent().getParent());
                DuelArena.verify(server);
            }
        } catch (IOException e) {
            throw new AssertionError("duel arena fixture IO", e);
        }
    }
}
