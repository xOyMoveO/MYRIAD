package com.myriad.game.realm;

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
