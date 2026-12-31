package com.myriad.game.realm;

import net.minecraft.world.phys.Vec3;

/** Linear P0 shuttle. Positions are sampled from the match clock, not accumulated per frame. */
public record IslandRoute(Vec3 west, Vec3 east, int travelTicks, int dockTicks) {
    public IslandRoute {
        if (travelTicks<=0 || dockTicks<=0 || west.equals(east)) throw new IllegalArgumentException("Invalid route");
    }
    public Vec3 at(long tick) {
        long half=(long)travelTicks+dockTicks;
        long t=Math.floorMod(tick,2*half);
        double fraction=Math.max(0,t%half-dockTicks)/(double)travelTicks;
        return t<half ? west.lerp(east,fraction) : east.lerp(west,fraction);
    }
    public Vec3 worldPoint(long tick, Vec3 local) { return at(tick).add(local); }
    public Vec3 localPoint(long tick, Vec3 world) { return world.subtract(at(tick)); }
    public Vec3 onDetach(long tick, Vec3 relativeVelocity) {
        return relativeVelocity.add(at(tick+1).subtract(at(tick)));
    }
}
