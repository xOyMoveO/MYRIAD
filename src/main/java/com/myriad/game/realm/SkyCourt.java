package com.myriad.game.realm;

import com.myriad.network.payload.SkyBattlePayload.Action;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** A personal, non-combat visit. Walk the three seals in either direction, then approach the sentinel. */
public final class SkyCourt {
    public static final int VISIT = 300;
    public enum Seal {
        ENGINE(-3,0), MURAL(0,-3), FALL(3,0), SENTINEL(0,3);
        public final int x,z;
        Seal(int x,int z) { this.x=x; this.z=z; }
        public int bit() { return 1 << ordinal(); }
        public boolean ready(int seen) { return (seen & bit())==0 && (this!=SENTINEL || (seen&7)==7); }
    }

    /** All three levers are in contested space. A visit never extends a previous grant. */
    public enum Lever {
        ROUTE(Action.CHART,-5,0), WIND(Action.UPWIND,5,0), RELIC(Action.RELIC,-3,-3);
        public final Action action;
        private final int x,z;
        Lever(Action action,int x,int z) { this.action=action; this.x=x; this.z=z; }
        public int bit() { return 1<<ordinal(); }
        public Vec3 at(SkyEncounter.Layout map) { return map.center().add(x,0,z); }
    }

    static final class Permissions {
        private final Map<UUID,Integer> unused=new HashMap<>();
        boolean grant(UUID seat) { return unused.putIfAbsent(seat,7)==null; }
        int mask(UUID seat) { return unused.getOrDefault(seat,0); }
        Lever near(UUID seat,SkyEncounter.Layout map,Vec3 feet) {
            int mask=mask(seat);
            if (mask!=0) for (var lever:Lever.values())
                if ((mask&lever.bit())!=0 && feet.distanceToSqr(lever.at(map))<=1) return lever;
            return null;
        }
        void consume(UUID seat,Lever lever) { unused.computeIfPresent(seat,(id,bits)->bits&~lever.bit()); }
        void clear() { unused.clear(); }
    }

    private final long until;
    private int seen;

    SkyCourt(long tick) { until=tick+VISIT; }
    long until() { return until; }
    int seen() { return seen; }

    Seal visit(Vec3 local) {
        for (var seal:Seal.values()) {
            if (!seal.ready(seen) || local.distanceToSqr(seal.x,0,seal.z)>1.44) continue;
            seen |= seal.bit();
            return seal;
        }
        return null;
    }
}
