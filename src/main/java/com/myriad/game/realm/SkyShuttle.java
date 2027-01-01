package com.myriad.game.realm;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** CF-1 test shuttle. Only the advancing and trailing columns change on the block grid.
 * Riders travel continuously within the supported inner three blocks of a five-wide deck.
 */
public final class SkyShuttle {
    private static final int Y = 96, Z = -40;
    private static final int WEST = -19, EAST = 19;
    private static final IslandRoute LINE = new IslandRoute(new Vec3(WEST+.5,Y+1,Z+.5),
            new Vec3(EAST+.5,Y+1,Z+.5), 190, 160);
    public record Seat(UUID match, UUID actor, Vec3 local) {}
    private final UUID match;
    private final ServerLevel level;
    private final RealmTerrain terrain;
    private final Map<UUID, Entity> attached = new HashMap<>();
    private long tick = -1;
    private boolean failed;

    public SkyShuttle(Path journal, ServerLevel level, UUID match) {
        this.level = level;
        this.match = match;
        var cells = new ArrayList<RealmTerrain.Cell>();
        for (int x = WEST-2; x <= EAST+2; x++)
            for (int z = Z-2; z <= Z+2; z++)
                cells.add(new RealmTerrain.Cell(x,Y,z, RealmTerrain.Tile.MARBLE));
        terrain = new RealmTerrain(journal, level, match, SkyApproach.CF1, cells,
                p -> p.getY()==Y && Math.abs(p.getZ()-Z)<=2 && p.getX()>=WEST-2 && p.getX()<=EAST+2);
    }

    public boolean begin() throws IOException {
        if (tick >= 0 || failed || !terrain.reserve()) return false;
        tick = 0;
        for (int x = WEST-2; x <= WEST+2; x++) if (!column(x, true)) return fail();
        return true;
    }

    private boolean column(int x, boolean put) {
        var before = (put ? Blocks.AIR : Blocks.QUARTZ_BLOCK).defaultBlockState();
        var after = (put ? Blocks.QUARTZ_BLOCK : Blocks.AIR).defaultBlockState();
        var region = new AABB(x,Y,Z-2,x+1,Y+1.01,Z+3);
        if (!level.getEntitiesOfClass(Entity.class, region).isEmpty()) return false;
        for (int z = Z-2; z <= Z+2; z++) {
            var pos = new BlockPos(x,Y,z);
            if (!level.isLoaded(pos) || !level.getBlockState(pos).equals(before)) return false;
            level.setBlockAndUpdate(pos, after);
            if (!level.getBlockState(pos).equals(after)) return false;
        }
        return true;
    }

    private boolean fail() {
        failed = true;
        return false;
    }

    public Vec3 world(Vec3 local) { return LINE.worldPoint(tick, local); }

    private boolean supported(Entity entity) {
        var local = LINE.localPoint(tick, entity.position());
        return entity.level() == level && entity.isAlive() && Math.abs(local.y) < .01
                && Math.abs(local.x) <= 1.5 && Math.abs(local.z) <= 1.5
                && level.getBlockState(entity.blockPosition().below()).is(Blocks.QUARTZ_BLOCK);
    }

    public boolean board(Entity entity) {
        return !failed && tick >= 0 && supported(entity)
                && attached.putIfAbsent(entity.getUUID(), entity) == null;
    }

    public Seat disconnect(Entity entity) {
        if (!attached.remove(entity.getUUID(), entity)) return null;
        return new Seat(match, entity.getUUID(), LINE.localPoint(tick, entity.position()));
    }

    public Vec3 rejoinPoint(Seat seat, Entity actor) {
        if (failed || tick < 0 || !match.equals(seat.match) || !actor.getUUID().equals(seat.actor)
                || actor.level() != level || attached.containsKey(seat.actor)) return null;
        Vec3 p = world(seat.local);
        if (!(Math.abs(seat.local.x)<=1.5 && Math.abs(seat.local.z)<=1.5 && Math.abs(seat.local.y)<.01)
                || !level.getBlockState(BlockPos.containing(p).below()).is(Blocks.QUARTZ_BLOCK)
                || !level.noCollision(actor, actor.getBoundingBox().move(p.subtract(actor.position())))) return null;
        return p;
    }

    public boolean launch(Entity entity, Vec3 relativeVelocity) {
        if (failed || !supported(entity) || !attached.remove(entity.getUUID(), entity)) return false;
        entity.setDeltaMovement(LINE.onDetach(tick, relativeVelocity));
        entity.setOnGround(false);
        entity.syncVelocity = true;
        return true;
    }

    public boolean step(long next) {
        if (failed || tick < 0 || next != tick+1) return false;
        var delta = LINE.at(next).subtract(LINE.at(tick));
        int x = BlockPos.containing(LINE.at(tick)).getX();
        int direction = BlockPos.containing(LINE.at(next)).getX()-x;
        if (direction != 0 && !column(x + 3*direction, true)) return fail();
        for (var actor : List.copyOf(attached.values())) {
            if (!supported(actor)) {
                attached.remove(actor.getUUID());
                continue;
            }
            Vec3 goal = actor.position().add(delta);
            if (delta.lengthSqr() > 0) actor.move(MoverType.SELF, delta);
            if (actor.position().distanceToSqr(goal) > 1e-8) return fail();
        }
        if (direction != 0 && !column(x - 2*direction, false)) return fail();
        tick = next;
        return true;
    }

    public TerrainPatch.Result cleanup() throws IOException {
        failed = true;
        attached.clear();
        return terrain.restore();
    }
}
