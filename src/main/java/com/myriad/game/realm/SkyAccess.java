package com.myriad.game.realm;

import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Published only after the matching physical routes have committed. */
public enum SkyAccess {
    NORTH, SOUTH, GARDENS, OUTER, TEMPLE;

    // Match time, excluding picking and preparation. Other worlds keep their own RealmClock.
    public static final int FIRST_TICK = 300 * 20;
    public static final int OUTER_TICK = 480 * 20;
    public static final int TEMPLE_TICK = 600 * 20;
    public static final int CHARGE_TICK = 720 * 20;
    public static final int WARDEN_TICK = 840 * 20;

    public boolean outer() { return this == OUTER || this == TEMPLE; }
    public boolean bank(boolean north) { return outer() || this == (north ? NORTH : SOUTH); }

    public record Well(Vec3 foot, Vec3 landing) {}
    private static final class Wells {
        static final List<Well> CLOUD=java.util.stream.IntStream.range(0,4).mapToObj(i->{
            var ramp=new SkyApproach(i<2,i%2==0);
            return new Well(ramp.ground(SkyApproach.Entry.INNER),ramp.landing());
        }).toList();
        static final List<Well> CHERRY=java.util.stream.IntStream.of(-1,1).mapToObj(side->{
            var path=SkyGarden.route(side);
            return new Well(path.getFirst(),path.get(1));
        }).toList();
    }

    private static final class Passes {
        static final List<Well> CLOUD=java.util.stream.IntStream.range(0,4).mapToObj(i->new Well(
                Vec3.atBottomCenterOf(com.myriad.game.arena.CloudforgeLayout.GATES.get(i)),
                Wells.CLOUD.get(i).landing())).toList();
    }

    /** Only a committed open pass can connect to its own bank's stair landing. */
    public Well gateWell(int index,int gates) {
        if (index<0 || index>=4 || (gates & (1<<(index/2)))==0 || !bank(index<2)) return null;
        return Passes.CLOUD.get(index);
    }

    public List<Well> wells(boolean cherry) {
        if (cherry) return Wells.CHERRY;
        if (outer()) return Wells.CLOUD;
        return this==NORTH ? Wells.CLOUD.subList(0,2) : Wells.CLOUD.subList(2,4);
    }

    /** Keep the whole camp footprint and both teams' approaches in the same batch.
     * Cherry's east approach comes from the south, so a Z half-plane would cut it off. */
    static SkyAccess batch(RealmTerrain.Cell c, boolean cherry, boolean northFirst) {
        int x = c.x(), z = c.z();
        if (cherry) {
            if (z <= 8 || (x >= 26 && x <= 33 && z <= 15)
                    || (x >= 13 && x <= 26 && z <= 13 && c.y() < 102)) return GARDENS;
            // Leave both ferry berths through Z=36 open; the altar starts at Z=39.
            return z >= 38 ? TEMPLE : OUTER;
        }
        if (Math.abs(x) < 28 && Math.abs(z) <= 10) return TEMPLE;
        if (Math.abs(z) >= 16 && (z < 0) == northFirst) return northFirst ? NORTH : SOUTH;
        return OUTER;
    }
}
