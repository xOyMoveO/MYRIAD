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
    private final int y, centerZ, west, east;
    private final IslandRoute line;
    public record Seat(UUID match, UUID actor, Vec3 local) {}
    private final UUID match;
    private final Path journal;
    private final ServerLevel level;
    private final RealmTerrain terrain;
    private final Map<UUID, Entity> attached = new HashMap<>();
    private record Boarding(Seat seat,long resolve) {}
    private final Map<UUID,Boarding> boarding=new HashMap<>();
    private long tick = -1;
    private boolean failed;

    public long tick() { return tick; }

    /** Only the supporting material inside the translating platform can own an attachment. */
    boolean owns(Vec3 feet) {
        return match.equals(RealmTerrain.owner(level,BlockPos.containing(feet).below(),journal));
    }

    public boolean carries(Vec3 feet) {
        if (failed || tick<0) return false;
        var local=line.localPoint(tick,feet);
        return Math.abs(local.y)<.08 && Math.abs(local.x)<=1.5 && Math.abs(local.z)<=1.5
                && owns(feet);
    }

    public boolean riding(Entity entity) { return attached.get(entity.getUUID())==entity; }

    public SkyShuttle(Path journal, ServerLevel level, UUID match) {
        this(journal, level, match, 96, -40, 19, false);
    }

    static SkyShuttle ferry(Path journal, ServerLevel level, UUID match, boolean north) {
        return new SkyShuttle(journal,level,match,98,north ? -18 : 18,25,!north);
    }

    private SkyShuttle(Path journal, ServerLevel level, UUID match, int y, int centerZ, int extent, boolean reverse) {
        this.journal=journal;
        this.y = y;
        this.centerZ = centerZ;
        this.west = -extent;
        this.east = extent;
        int from = reverse ? east : west;
        line = new IslandRoute(new Vec3(from+.5,y+1,centerZ+.5),
                new Vec3(-from+.5,y+1,centerZ+.5),extent*10,160);
        this.level = level;
        this.match = match;
        var cells = new ArrayList<RealmTerrain.Cell>();
        for (int x = west-2; x <= east+2; x++)
            for (int z = centerZ-2; z <= centerZ+2; z++)
                cells.add(new RealmTerrain.Cell(x,y,z, RealmTerrain.Tile.MARBLE));
        terrain = new RealmTerrain(journal, level, match, SkyApproach.CF1, cells,
                p -> p.getY()==y && Math.abs(p.getZ()-centerZ)<=2 && p.getX()>=west-2 && p.getX()<=east+2);
    }

    public boolean begin() throws IOException {
        if (tick >= 0 || failed || !terrain.reserveMoving()) return false;
        tick = 0;
        int dock = BlockPos.containing(line.at(tick)).getX();
        for (int x = dock-2; x <= dock+2; x++) if (!column(x, true)) return fail();
        return true;
    }

    /** Hold both vessels before either writes a column if a falling body crosses the leading edge. */
    boolean unobstructed() {
        int x=BlockPos.containing(line.at(tick)).getX();
        int direction=BlockPos.containing(line.at(tick+1)).getX()-x;
        if (direction==0) return true;
        return openColumn(x+3*direction) && openColumn(x-2*direction);
    }

    private boolean openColumn(int x) {
        var region=new AABB(x,y,centerZ-2,x+1,y+1,centerZ+3);
        return level.getEntitiesOfClass(Entity.class, region).isEmpty();
    }

    private boolean column(int x, boolean put) {
        var before = (put ? Blocks.AIR : Blocks.QUARTZ_BLOCK).defaultBlockState();
        var after = (put ? Blocks.QUARTZ_BLOCK : Blocks.AIR).defaultBlockState();
        var surface=RealmTerrain.retractable(level,match);
        if (!openColumn(x)) return false;
        for (int z = centerZ-2; z <= centerZ+2; z++) {
            var pos = new BlockPos(x,y,z);
            if (!level.isLoaded(pos) || !level.getBlockState(pos).equals(before)) return false;
            surface.set(pos, after);
            if (!level.getBlockState(pos).equals(after)) return false;
        }
        return true;
    }

    private boolean fail() {
        failed = true;
        return false;
    }

    public Vec3 world(Vec3 local) { return line.worldPoint(tick, local); }

    private boolean supported(Entity entity) {
        return entity.level()==level && entity.isAlive() && !entity.isSpectator() && !entity.isPassenger()
                && Math.abs(entity.getY()-y-1)<.01 && carries(entity.position());
    }

    public boolean board(Entity entity) {
        return !failed && tick >= 0 && supported(entity)
                && attached.putIfAbsent(entity.getUUID(), entity) == null;
    }

    public Seat disconnect(Entity entity) {
        if (!attached.remove(entity.getUUID(), entity)) return null;
        boarding.remove(entity.getUUID());
        return new Seat(match, entity.getUUID(), line.localPoint(tick, entity.position()));
    }

    public Vec3 rejoinPoint(Seat seat, Entity actor) {
        if (failed || tick < 0 || !match.equals(seat.match) || !actor.getUUID().equals(seat.actor)
                || actor.level() != level || attached.containsKey(seat.actor)) return null;
        return clearSeat(seat,actor);
    }

    private Vec3 clearSeat(Seat seat,Entity actor) {
        Vec3 p = world(seat.local);
        var box=actor.getBoundingBox().move(p.subtract(actor.position()));
        if (!(Math.abs(seat.local.x)<=1.5 && Math.abs(seat.local.z)<=1.5 && Math.abs(seat.local.y)<.01)
                || !carries(p) || !actor.isAlive() || actor.isSpectator()
                || !level.noCollision(actor,box) || !level.getEntitiesOfClass(Entity.class,box,
                        other->other!=actor && other.isAlive() && !other.isSpectator()).isEmpty()) return null;
        return p;
    }

    void resume(Seat seat,net.minecraft.server.level.ServerPlayer p) {
        var at=rejoinPoint(seat,p);
        if (at==null) return;
        p.teleportTo(at.x,at.y,at.z);
        p.resetFallDistance();
        p.setDeltaMovement(Vec3.ZERO);
        p.syncVelocity=true;
        if (board(p)) boarding.put(p.getUUID(),new Boarding(seat,tick+16));
    }

    // A new connection can receive its initial map version after the first few deck steps.
    // Reconcile once, only while still idle on this ferry, never across an impulse or input.
    private void settle(Entity actor) {
        var target=boarding.get(actor.getUUID());
        if (target==null || !(actor instanceof net.minecraft.server.level.ServerPlayer p)) return;
        var keys=p.getLastClientInput();
        if (keys.forward() || keys.backward() || keys.left() || keys.right() || keys.jump()
                || p.hurtTime>0 || p.getDeltaMovement().horizontalDistanceSqr()>.0001) {
            boarding.remove(p.getUUID());
        } else if (tick>=target.resolve) {
            boarding.remove(p.getUUID());
            var at=clearSeat(target.seat,p);
            if (at!=null && p.position().distanceToSqr(at)>.0025 && p.position().distanceToSqr(at)<1.44)
                p.teleportTo(at.x,at.y,at.z);
        }
    }

    public boolean launch(Entity entity, Vec3 relativeVelocity) {
        if (failed || !supported(entity) || !attached.remove(entity.getUUID(), entity)) return false;
        boarding.remove(entity.getUUID());
        entity.setDeltaMovement(line.onDetach(tick, relativeVelocity));
        entity.setOnGround(false);
        entity.syncVelocity = true;
        return true;
    }

    public boolean step(long next) {
        if (failed || tick < 0 || next != tick+1) return false;
        var delta = line.at(next).subtract(line.at(tick));
        int x = BlockPos.containing(line.at(tick)).getX();
        int direction = BlockPos.containing(line.at(next)).getX()-x;
        if (direction != 0 && !column(x + 3*direction, true)) return fail();
        for (var actor : List.copyOf(attached.values())) {
            if (!supported(actor) || actor.getDeltaMovement().y>.08) {
                attached.remove(actor.getUUID());
                boarding.remove(actor.getUUID());
                // The first airborne sample is also the last frame in deck space.
                if (actor.level()==level && actor.isAlive() && !actor.isPassenger() && !actor.isSpectator()
                        && actor.getY()>y+.99 && actor.getY()<y+2 && actor.getDeltaMovement().y>.08
                        && actor.position().distanceToSqr(line.at(tick))<=8) {
                    actor.setDeltaMovement(actor.getDeltaMovement().add(delta));
                    actor.syncVelocity=true;
                }
                continue;
            }
            settle(actor);
            Vec3 goal = actor.position().add(delta);
            if (delta.lengthSqr() > 0) actor.move(MoverType.SELF, delta);
            if (actor.position().distanceToSqr(goal) > 1e-8) disconnect(actor);
        }
        if (direction != 0 && !column(x - 2*direction, false)) return fail();
        tick = next;
        if (delta.lengthSqr()>0)
            com.myriad.character.skills.qinuo.OrbitDevices.carry(level,this,delta);
        return true;
    }

    public void releaseAfterSave() throws IOException { terrain.releaseAfterSave(); }

    public TerrainPatch.Result cleanup() throws IOException {
        failed = true;
        com.myriad.character.skills.qinuo.OrbitDevices.carry(level,this,Vec3.ZERO);
        boarding.clear();
        attached.clear();
        return terrain.restore();
    }
}
