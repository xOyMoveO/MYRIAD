package com.myriad.game.realm;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController.MoveInput;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTerrain.Tile.*;

/** First CF-1 branch, mirrored around X=.5. Keep the centre of the ground path free.
 * The visible treads double as steering targets. Revalidate only the changed approach.
 */
public final class SkyApproach {
    public static final String CF1 = "24cabd84fdd1cf3735111622be245bc5344986fefb52c2386ca1785fa3ca37a6";
    public enum Entry { INNER, OUTER }
    public record Path(Entry entry, long revision, Vec3 destination) {}

    private final List<RealmTerrain.Cell> cells = new ArrayList<>();
    private final int side, z, floor;
    private final boolean north;
    private final long[] revision = new long[2];
    private final boolean[] open = new boolean[2];

    public SkyApproach(boolean north, boolean west) {
        this.north = north;
        side = west ? -1 : 1;
        z = north ? -28 : 29;
        floor = north ? 94 : 93;
        for (int x = 27; x <= 33; x++) {
            for (int dz = -3; dz <= 3; dz++) {
                int dx = Math.abs(x - 30), adz = Math.abs(dz);
                var tile = (dx == 3 && adz == 3) ? GOLD_LIGHT
                        : (dx == 0 && adz == 0) ? COPPER_GOLD
                        : (dx == 3 || adz == 3) ? ((dx + adz) % 2 == 0 ? COPPER_CHISEL : TEAL)
                        : dx == 0 ? CARVED
                        : adz == 0 ? RIB_X
                        : (dx == 1 && adz == 1) ? BRICK : CALCITE;
                cells.add(new RealmTerrain.Cell(side*x, floor, z+dz, tile));
            }
        }
        for (Entry entry : Entry.values()) {
            int dir = entry == Entry.INNER ? 1 : -1;
            int edge = dir == 1 ? 27 : 33;
            for (int x = edge-dir; x != foot(entry); x -= dir) {
                int y = floor + 1 - Math.abs(x-edge);
                for (int dz = -1; dz <= 1; dz++)
                    cells.add(new RealmTerrain.Cell(side*x, y, z+dz, side*dir == 1 ? EAST : WEST));
            }
        }
    }

    private int foot(Entry entry) {
        return entry == Entry.INNER ? 12 : north ? 46 : 48;
    }

    public boolean authorized(BlockPos pos) {
        int x = side * pos.getX();
        int y = pos.getY();
        return x >= 13 && x < foot(Entry.OUTER) && Math.abs(pos.getZ()-z) <= 3
                && y >= (north ? 81 : 80) && y <= floor;
    }

    public List<RealmTerrain.Cell> cells() { return List.copyOf(cells); }
    public Vec3 landing() { return new Vec3(side*30+.5, floor+1, z+.5); }
    public Vec3 ground(Entry entry) {
        return new Vec3(side*foot(entry)+.5, north ? entry == Entry.INNER ? 81 : 83 : 80, z+.5);
    }

    public void refresh(ServerLevel level, Entry entry) {
        int index = entry.ordinal();
        boolean passable = true;
        for (var cell : cells) {
            int x = side * cell.x();
            if (entry == Entry.INNER ? x > 33 : x < 27) continue;
            var pos = cell.pos();
            if (!level.isLoaded(pos) || !level.getBlockState(pos).equals(cell.tile().state)
                    || !level.isEmptyBlock(pos.above()) || !level.isEmptyBlock(pos.above(2))) {
                passable = false;
                break;
            }
        }
        if (passable != open[index]) revision[index]++;
        open[index] = passable;
    }

    public Path plan(Entry preferred, boolean retreat) {
        Entry entry = preferred;
        if (!open[entry.ordinal()] && retreat) entry = entry == Entry.INNER ? Entry.OUTER : Entry.INNER;
        if (!open[entry.ordinal()]) return null;
        return new Path(entry, revision[entry.ordinal()], retreat ? ground(entry) : landing());
    }

    /** A revoked route stays invalid after repair. Never move a player by writing its position. */
    public boolean steer(AiHeroPlayer hero, Path path, long tick) {
        int index = path.entry.ordinal();
        if (!open[index] || path.revision != revision[index]) return false;
        var difference = path.destination.subtract(hero.position());
        float yaw = (float)Math.toDegrees(Math.atan2(-difference.x, difference.z));
        var move = difference.horizontalDistanceSqr() > .16 ? new MoveInput(1, 0, false, false, false) : MoveInput.NONE;
        return hero.motion().submitNavigation(move, yaw, tick);
    }
}
