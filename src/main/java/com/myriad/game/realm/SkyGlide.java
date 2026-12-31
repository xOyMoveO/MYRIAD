package com.myriad.game.realm;

import net.minecraft.world.phys.Vec3;

/** One charge. Separate the eligibility window from the engine's collision and landing resolver. */
public record SkyGlide(boolean charged, long endExclusive) {
    public static final SkyGlide EMPTY=new SkyGlide(false,-1);
    public static final int DURATION=60;
    public static final double SPEED=.4;
    public boolean active(long tick) {
        return tick>=0 && tick>=endExclusive-DURATION && tick<endExclusive;
    }
    public SkyGlide wind(long tick) { return active(tick) ? this : new SkyGlide(true,-1); }
    public SkyGlide launch(long tick, boolean airborne) {
        if (!charged || !airborne || tick<0) return this;
        return new SkyGlide(false,Math.addExact(tick,DURATION));
    }
    public Vec3 steer(long tick, Vec3 heading, Vec3 motion) {
        if (!active(tick)) return motion;
        var horizontal = new Vec3(heading.x,0,heading.z).normalize().scale(SPEED);
        return new Vec3(horizontal.x,Math.max(motion.y,-.08),horizontal.z);
    }
    public SkyGlide cancel() { return charged ? this : EMPTY; }
}
