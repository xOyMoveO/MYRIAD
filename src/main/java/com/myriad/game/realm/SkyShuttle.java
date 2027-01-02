package com.myriad.game.realm;

import java.io.IOException;
import java.nio.file.Files;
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

/** CF-1 shuttle with Q64 console rerouting (never reverses mid-flight) and Q65 core destruction,
 * 5-second warning, authorized ground wreck cover, and core-reformation relaunch.
 * Only the advancing and trailing deck columns change on the block grid.
 */
public final class SkyShuttle {
    public enum Stop {
        WEST, MID, EAST;
        int x(int west, int east) {
            return switch (this) {
                case WEST -> west;
                case MID -> (west + east) / 2;
                case EAST -> east;
            };
        }
        int units(int west, int east) { return x(west, east) * 5; }
    }

    public enum State { DOCKED, SAILING, FALLING, CRASHED }

    public static final int DOCK_TICKS = 160;
    public static final int FALL_WARNING_TICKS = 100;
    public static final int WRECK_TICKS = 300;
    public static final int MAX_CORE = 3;

    public record Seat(UUID match, UUID actor, Vec3 local) {}
    private record Boarding(Seat seat, long resolve) {}

    private final int y, centerZ, west, east;
    private final UUID match;
    private final Path journal;
    private final Path wreckJournal;
    private final BlockPos wreckOrigin;
    private final ServerLevel level;
    private final RealmTerrain terrain;
    private final RealmTerrain wreckTerrain;
    private final List<RealmTerrain.Cell> wreckCells;
    private final Map<UUID, Entity> attached = new HashMap<>();
    private final Map<UUID, Boarding> boarding = new HashMap<>();

    private State state = State.DOCKED;
    private Stop currentStop;
    private Stop nextStop;
    private Stop queuedStop;
    private int posUnits;
    private int lastDirection;
    private int stateTicks;
    private int coreHealth = MAX_CORE;
    private long rerouteReady = Long.MIN_VALUE;
    private long damageReady = Long.MIN_VALUE;
    private boolean deckInstalled;
    private boolean wreckReserved;
    private boolean wreckActive;
    private boolean shiftHold;
    private boolean midStopEnabled;
    private long tick = -1;
    private boolean failed;

    public long tick() { return tick; }
    public State state() { return state; }
    public boolean shiftHeld() { return shiftHold; }
    public void setShiftHold(boolean hold) { shiftHold = hold; }
    public boolean midStopEnabled() { return midStopEnabled; }
    public void setMidStopEnabled(boolean enabled) {
        if (midStopEnabled == enabled) return;
        midStopEnabled = enabled;
        if (enabled && state == State.DOCKED && (currentStop == Stop.WEST || currentStop == Stop.EAST)) {
            nextStop = Stop.MID;
            queuedStop = null;
        } else if (!enabled && state == State.DOCKED && nextStop == Stop.MID && currentStop != Stop.MID) {
            nextStop = currentStop == Stop.WEST ? Stop.EAST : Stop.WEST;
            queuedStop = null;
        }
    }
    public Stop currentStop() { return currentStop; }
    public Stop nextStop() { return nextStop; }
    public Stop queuedStop() { return queuedStop; }
    public Stop publishedNextStop() { return state == State.SAILING && queuedStop != null ? queuedStop : nextStop; }
    public int coreHealth() { return coreHealth; }
    public boolean wreckActive() { return wreckActive; }
    public Vec3 wreckCenter() {
        return wreckOrigin == null ? null : new Vec3(wreckOrigin.getX() + .5, wreckOrigin.getY(), wreckOrigin.getZ() + .5);
    }

    public int countdown() {
        return switch (state) {
            case DOCKED -> Math.max(0, DOCK_TICKS - stateTicks);
            case FALLING -> Math.max(0, FALL_WARNING_TICKS - stateTicks);
            case CRASHED -> Math.max(0, WRECK_TICKS - stateTicks);
            case SAILING -> 0;
        };
    }

    /** Compact 16-bit wire summary: state(2) | nextStop(2) | coreHealth(2) | countdown(10). */
    public int packState() {
        return (state.ordinal() & 3)
                | ((publishedNextStop().ordinal() & 3) << 2)
                | ((Math.clamp(coreHealth, 0, 3) & 3) << 4)
                | ((Math.clamp(countdown(), 0, 1023) & 1023) << 6);
    }

    public static State unpackState(int packed) { return State.values()[packed & 3]; }
    public static Stop unpackNextStop(int packed) { return Stop.values()[Math.min(2, (packed >> 2) & 3)]; }
    public static int unpackCore(int packed) { return (packed >> 4) & 3; }
    public static int unpackCountdown(int packed) { return (packed >> 6) & 1023; }

    /** Only the supporting material inside the translating platform can own an attachment. */
    boolean owns(Vec3 feet) {
        return deckInstalled && match.equals(RealmTerrain.owner(level, BlockPos.containing(feet).below(), journal));
    }

    public boolean carries(Vec3 feet) {
        if (failed || tick < 0 || !deckInstalled || state == State.CRASHED) return false;
        var local = feet.subtract(deckCenter());
        return Math.abs(local.y) < .08 && Math.abs(local.x) <= 1.5 && Math.abs(local.z) <= 1.5
                && owns(feet);
    }

    public boolean riding(Entity entity) { return attached.get(entity.getUUID()) == entity; }

    public SkyShuttle(Path journal, ServerLevel level, UUID match) {
        this(journal, null, level, match, SkyApproach.CF1, 96, -40, -19, 19, false, null);
    }

    static SkyShuttle ferry(Path journal, ServerLevel level, UUID match, boolean north) {
        int z = north ? -18 : 18;
        Path wreck = journal.resolveSibling(north ? "sky-north-wreck.json" : "sky-south-wreck.json");
        return new SkyShuttle(journal, wreck, level, match, SkyApproach.CF1, 98, z, -25, 25, !north, new BlockPos(0, 81, z));
    }

    /** Q83: Cherry Frontline cross-span ferry linking the west bridge (X=-6) and east bridge (X=35) at Z=34, Y=102.
     * Leaves the underlying river/water untouched (no dry ground wreck). */
    public static SkyShuttle gardenFerry(Path root, ServerLevel level, UUID match) {
        return new SkyShuttle(root.resolve("garden-ferry.json"), null, level, match,
                SkyGarden.FRONTLINE, 102, 34, -4, 33, false, null);
    }

    private SkyShuttle(Path journal, Path wreckJournal, ServerLevel level, UUID match, String mapHash,
                       int y, int centerZ, int west, int east, boolean reverse, BlockPos wreckOrigin) {
        this.journal = journal;
        this.wreckJournal = wreckJournal;
        this.wreckOrigin = wreckOrigin;
        this.y = y;
        this.centerZ = centerZ;
        this.west = west;
        this.east = east;
        this.currentStop = reverse ? Stop.EAST : Stop.WEST;
        this.nextStop = reverse ? Stop.WEST : Stop.EAST;
        this.posUnits = currentStop.units(west, east);
        this.lastDirection = reverse ? -1 : 1;
        this.level = level;
        this.match = match;
        var cells = new ArrayList<RealmTerrain.Cell>();
        for (int x = west - 2; x <= east + 2; x++)
            for (int z = centerZ - 2; z <= centerZ + 2; z++)
                cells.add(new RealmTerrain.Cell(x, y, z, RealmTerrain.Tile.DECK));
        terrain = new RealmTerrain(journal, level, match, mapHash, cells,
                p -> p.getY() == y && Math.abs(p.getZ() - centerZ) <= 2 && p.getX() >= west - 2 && p.getX() <= east + 2);
        if (wreckJournal != null && wreckOrigin != null) {
            int wx = wreckOrigin.getX(), wy = wreckOrigin.getY(), wz = wreckOrigin.getZ();
            wreckCells = List.of(
                    new RealmTerrain.Cell(wx, wy, wz, RealmTerrain.Tile.COPPER_CHISEL),
                    new RealmTerrain.Cell(wx - 1, wy, wz, RealmTerrain.Tile.PRISM_BRICK),
                    new RealmTerrain.Cell(wx + 1, wy, wz, RealmTerrain.Tile.PRISM_BRICK),
                    new RealmTerrain.Cell(wx, wy, wz - 1, RealmTerrain.Tile.BRICK),
                    new RealmTerrain.Cell(wx, wy, wz + 1, RealmTerrain.Tile.BRICK),
                    new RealmTerrain.Cell(wx, wy + 1, wz, RealmTerrain.Tile.GOLD_LIGHT),
                    new RealmTerrain.Cell(wx - 1, wy + 1, wz, RealmTerrain.Tile.TEAL_CAP),
                    new RealmTerrain.Cell(wx + 1, wy + 1, wz, RealmTerrain.Tile.TEAL_CAP));
            wreckTerrain = new RealmTerrain(wreckJournal, level, match, mapHash, wreckCells,
                    p -> Math.abs(p.getX() - wx) <= 1 && Math.abs(p.getZ() - wz) <= 1
                            && p.getY() >= wy && p.getY() <= wy + 1);
        } else {
            wreckCells = List.of();
            wreckTerrain = null;
        }
    }

    private Vec3 deckCenter() { return new Vec3(posUnits * .2 + .5, y + 1, centerZ + .5); }

    private int currentColumn() { return (int) Math.floor(posUnits * .2 + .5); }

    private int plannedDeltaUnits() {
        if (shiftHold) return 0;
        if (state == State.DOCKED) {
            if (stateTicks < DOCK_TICKS) return 0;
            return Integer.compare(nextStop.units(west, east), posUnits);
        }
        if (state == State.SAILING) {
            return Integer.compare(nextStop.units(west, east), posUnits);
        }
        return 0;
    }

    public boolean begin() throws IOException {
        if (tick >= 0 || failed || !terrain.reserveMoving()) return false;
        tick = 0;
        int dock = currentColumn();
        for (int x = dock - 2; x <= dock + 2; x++) if (!column(x, true)) return fail();
        deckInstalled = true;
        return true;
    }

    /** Q64: Claim the route console to change only the next stop. Never reverse mid-flight. */
    public boolean reroute(long battleTick) {
        if (failed || tick < 0 || state == State.FALLING || state == State.CRASHED
                || battleTick < rerouteReady) return false;
        rerouteReady = battleTick + 20;
        if (state == State.DOCKED) {
            nextStop = alternateStop(currentStop, nextStop);
            queuedStop = null;
        } else {
            Stop baseline = queuedStop != null ? queuedStop : defaultAfter(nextStop, lastDirection);
            queuedStop = alternateStop(nextStop, baseline);
        }
        return true;
    }

    private static Stop alternateStop(Stop origin, Stop currentChoice) {
        return switch (origin) {
            case WEST -> currentChoice == Stop.MID ? Stop.EAST : Stop.MID;
            case EAST -> currentChoice == Stop.MID ? Stop.WEST : Stop.MID;
            case MID -> currentChoice == Stop.EAST ? Stop.WEST : Stop.EAST;
        };
    }

    private Stop defaultAfter(Stop arrival, int heading) {
        if (midStopEnabled) {
            return switch (arrival) {
                case WEST, EAST -> Stop.MID;
                case MID -> heading >= 0 ? Stop.EAST : Stop.WEST;
            };
        }
        return switch (arrival) {
            case WEST -> Stop.EAST;
            case EAST -> Stop.WEST;
            case MID -> heading >= 0 ? Stop.EAST : Stop.WEST;
        };
    }

    /** Q65: Damage the shuttle core. At zero health, start the 5-second fall warning in place. */
    public boolean damageCore(long battleTick) {
        if (failed || tick < 0 || (state != State.DOCKED && state != State.SAILING)
                || coreHealth <= 0 || battleTick < damageReady) return false;
        damageReady = battleTick + 16;
        if (--coreHealth == 0) {
            state = State.FALLING;
            stateTicks = 0;
        }
        return true;
    }

    /** Hold both vessels before either writes a column if a falling body crosses the leading edge. */
    boolean unobstructed() {
        int moveUnits = plannedDeltaUnits();
        if (moveUnits == 0) return true;
        int x = currentColumn();
        int nextCol = (int) Math.floor((posUnits + moveUnits) * .2 + .5);
        int direction = nextCol - x;
        if (direction == 0) return true;
        return openColumn(x + 3 * direction) && openColumn(x - 2 * direction);
    }

    private boolean openColumn(int x) {
        var region = new AABB(x, y, centerZ - 2, x + 1, y + 1, centerZ + 3);
        return level.getEntitiesOfClass(Entity.class, region).isEmpty();
    }

    private boolean column(int x, boolean put) {
        var before = (put ? Blocks.AIR : Blocks.BARRIER).defaultBlockState();
        var after = (put ? Blocks.BARRIER : Blocks.AIR).defaultBlockState();
        var surface = RealmTerrain.retractable(level, match);
        if (!openColumn(x)) return false;
        for (int z = centerZ - 2; z <= centerZ + 2; z++) {
            var pos = new BlockPos(x, y, z);
            if (!level.isLoaded(pos) || !level.getBlockState(pos).equals(before)) return false;
            surface.set(pos, after);
            if (!level.getBlockState(pos).equals(after)) return false;
        }
        return true;
    }

    private boolean retractDeck() {
        int x = currentColumn();
        for (int col = x - 2; col <= x + 2; col++) {
            if (!openColumn(col)) return false;
        }
        for (int col = x - 2; col <= x + 2; col++) {
            if (!column(col, false)) return false;
        }
        deckInstalled = false;
        return true;
    }

    private boolean deployDeckAt(int dockCol) {
        for (int col = dockCol - 2; col <= dockCol + 2; col++) {
            if (!openColumn(col)) return false;
        }
        for (int col = dockCol - 2; col <= dockCol + 2; col++) {
            if (!column(col, true)) return false;
        }
        deckInstalled = true;
        return true;
    }

    private boolean canTouchWreck(boolean place) {
        if (wreckTerrain == null) return false;
        for (var cell : wreckCells) {
            var pos = cell.pos();
            if (!level.isLoaded(pos) || level.getBlockEntity(pos) != null) return false;
            var expected = place ? Blocks.AIR.defaultBlockState() : cell.tile().state;
            if (!level.getBlockState(pos).equals(expected)) return false;
            var box = new AABB(pos).expandTowards(0, .1, 0);
            if (!level.getEntitiesOfClass(Entity.class, box).isEmpty()) return false;
        }
        return true;
    }

    private void tryDeployWreck() {
        if (wreckTerrain == null || wreckActive) return;
        try {
            if (!wreckReserved) {
                if (!wreckTerrain.reserveMoving()) return;
                wreckReserved = true;
            }
            if (!canTouchWreck(true)) return;
            var surface = RealmTerrain.retractable(level, match);
            for (var cell : wreckCells) surface.set(cell.pos(), cell.tile().state);
            wreckActive = wreckCells.stream().allMatch(c -> level.getBlockState(c.pos()).equals(c.tile().state));
        } catch (IOException ignored) {
            wreckActive = false;
        }
    }

    private boolean tryRetractWreck() {
        if (!wreckActive) return true;
        if (!canTouchWreck(false)) return false;
        var surface = RealmTerrain.retractable(level, match);
        for (var cell : wreckCells.reversed()) surface.set(cell.pos(), Blocks.AIR.defaultBlockState());
        wreckActive = !wreckCells.stream().allMatch(c -> level.getBlockState(c.pos()).is(Blocks.AIR));
        return !wreckActive;
    }

    private boolean fail() {
        failed = true;
        return false;
    }

    public Vec3 world(Vec3 local) { return deckCenter().add(local); }

    private boolean supported(Entity entity) {
        return entity.level() == level && entity.isAlive() && !entity.isSpectator() && !entity.isPassenger()
                && Math.abs(entity.getY() - y - 1) < .01 && carries(entity.position());
    }

    public boolean board(Entity entity) {
        return !failed && tick >= 0 && supported(entity)
                && attached.putIfAbsent(entity.getUUID(), entity) == null;
    }

    public Seat disconnect(Entity entity) {
        if (!attached.remove(entity.getUUID(), entity)) return null;
        boarding.remove(entity.getUUID());
        return new Seat(match, entity.getUUID(), entity.position().subtract(deckCenter()));
    }

    public Vec3 rejoinPoint(Seat seat, Entity actor) {
        if (failed || tick < 0 || !deckInstalled || state == State.CRASHED
                || !match.equals(seat.match) || !actor.getUUID().equals(seat.actor)
                || actor.level() != level || attached.containsKey(seat.actor)) return null;
        return clearSeat(seat, actor);
    }

    private Vec3 clearSeat(Seat seat, Entity actor) {
        Vec3 p = world(seat.local);
        var box = actor.getBoundingBox().move(p.subtract(actor.position()));
        if (!(Math.abs(seat.local.x) <= 1.5 && Math.abs(seat.local.z) <= 1.5 && Math.abs(seat.local.y) < .01)
                || !carries(p) || !actor.isAlive() || actor.isSpectator()
                || !level.noCollision(actor, box) || !level.getEntitiesOfClass(Entity.class, box,
                        other -> other != actor && !(other instanceof SkyCombat)
                                && other.isAlive() && !other.isSpectator()).isEmpty()) return null;
        return p;
    }

    void resume(Seat seat, net.minecraft.server.level.ServerPlayer p) {
        var at = rejoinPoint(seat, p);
        if (at == null) return;
        p.teleportTo(at.x, at.y, at.z);
        p.resetFallDistance();
        p.setDeltaMovement(Vec3.ZERO);
        p.syncVelocity = true;
        if (board(p)) boarding.put(p.getUUID(), new Boarding(seat, tick + 16));
    }

    // A new connection can receive its initial map version after the first few deck steps.
    // Reconcile once, only while still idle on this ferry, never across an impulse or input.
    private void settle(Entity actor) {
        var target = boarding.get(actor.getUUID());
        if (target == null || !(actor instanceof net.minecraft.server.level.ServerPlayer p)) return;
        var keys = p.getLastClientInput();
        if (keys.forward() || keys.backward() || keys.left() || keys.right() || keys.jump()
                || p.hurtTime > 0 || p.getDeltaMovement().horizontalDistanceSqr() > .0001) {
            boarding.remove(p.getUUID());
        } else if (tick >= target.resolve) {
            boarding.remove(p.getUUID());
            var at = clearSeat(target.seat, p);
            if (at != null && p.position().distanceToSqr(at) > .0025 && p.position().distanceToSqr(at) < 1.44)
                p.teleportTo(at.x, at.y, at.z);
        }
    }

    public boolean launch(Entity entity, Vec3 relativeVelocity) {
        if (failed || !supported(entity) || !attached.remove(entity.getUUID(), entity)) return false;
        boarding.remove(entity.getUUID());
        int moveUnits = plannedDeltaUnits();
        entity.setDeltaMovement(relativeVelocity.add(moveUnits * .2, 0, 0));
        entity.setOnGround(false);
        entity.syncVelocity = true;
        return true;
    }

    public boolean step(long next) {
        if (failed || tick < 0 || next != tick + 1) return false;
        if (state == State.FALLING) {
            if (++stateTicks >= FALL_WARNING_TICKS) {
                com.myriad.character.skills.qinuo.OrbitDevices.carry(level, this, Vec3.ZERO);
                boarding.clear();
                attached.clear();
                if (retractDeck()) {
                    state = State.CRASHED;
                    stateTicks = 0;
                    tryDeployWreck();
                } else {
                    stateTicks = FALL_WARNING_TICKS;
                }
            }
            tick = next;
            return true;
        }
        if (state == State.CRASHED) {
            if (++stateTicks >= WRECK_TICKS) {
                int dockCol = currentStop.x(west, east);
                if (tryRetractWreck() && deployDeckAt(dockCol)) {
                    posUnits = currentStop.units(west, east);
                    coreHealth = MAX_CORE;
                    state = State.DOCKED;
                    stateTicks = 0;
                } else {
                    stateTicks = WRECK_TICKS;
                }
            }
            tick = next;
            return true;
        }

        int moveUnits = plannedDeltaUnits();
        if (state == State.DOCKED && moveUnits == 0) {
            stateTicks++;
            tick = next;
            return true;
        }
        if (state == State.DOCKED) {
            state = State.SAILING;
            stateTicks = 0;
        }
        if (moveUnits != 0) lastDirection = moveUnits;

        int x = currentColumn();
        int nextPosUnits = posUnits + moveUnits;
        int nextCol = (int) Math.floor(nextPosUnits * .2 + .5);
        int direction = nextCol - x;
        var delta = new Vec3(moveUnits * .2, 0, 0);

        if (direction != 0 && !column(x + 3 * direction, true)) return fail();
        for (var actor : List.copyOf(attached.values())) {
            if (!supported(actor) || actor.getDeltaMovement().y > .08) {
                attached.remove(actor.getUUID());
                boarding.remove(actor.getUUID());
                // The first airborne sample is also the last frame in deck space.
                if (actor.level() == level && actor.isAlive() && !actor.isPassenger() && !actor.isSpectator()
                        && actor.getY() > y + .99 && actor.getY() < y + 2 && actor.getDeltaMovement().y > .08
                        && actor.position().distanceToSqr(deckCenter()) <= 8) {
                    actor.setDeltaMovement(actor.getDeltaMovement().add(delta));
                    actor.syncVelocity = true;
                }
                continue;
            }
            settle(actor);
            Vec3 goal = actor.position().add(delta);
            if (delta.lengthSqr() > 0) actor.move(MoverType.SELF, delta);
            if (actor.position().distanceToSqr(goal) > 1e-8) disconnect(actor);
        }
        if (direction != 0 && !column(x - 2 * direction, false)) return fail();
        posUnits = nextPosUnits;
        tick = next;
        if (posUnits == nextStop.units(west, east)) {
            currentStop = nextStop;
            state = State.DOCKED;
            stateTicks = 0;
            if (queuedStop != null && queuedStop != currentStop) {
                nextStop = queuedStop;
                queuedStop = null;
            } else {
                nextStop = defaultAfter(currentStop, lastDirection);
                queuedStop = null;
            }
        }
        if (delta.lengthSqr() > 0)
            com.myriad.character.skills.qinuo.OrbitDevices.carry(level, this, delta);
        return true;
    }

    public void releaseAfterSave() throws IOException {
        if (wreckTerrain != null && !Files.notExists(wreckJournal)) wreckTerrain.releaseAfterSave();
        wreckReserved = false;
        wreckActive = false;
        terrain.forDeckRecovery().releaseAfterSave();
    }

    public TerrainPatch.Result cleanup() throws IOException {
        failed = true;
        deckInstalled = false;
        com.myriad.character.skills.qinuo.OrbitDevices.carry(level, this, Vec3.ZERO);
        boarding.clear();
        attached.clear();
        boolean wreckClean = true;
        if (wreckTerrain != null && !Files.notExists(wreckJournal)) {
            wreckClean = wreckTerrain.restore() == TerrainPatch.Result.CLEAN;
        }
        wreckActive = false;
        wreckReserved = false;
        var deckResult = terrain.forDeckRecovery().restore();
        return wreckClean ? deckResult : TerrainPatch.Result.QUARANTINED;
    }
}
