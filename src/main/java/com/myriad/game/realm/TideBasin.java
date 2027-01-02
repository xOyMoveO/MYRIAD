package com.myriad.game.realm;

import java.util.Optional;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Bounded server-side water volume. Never schedules a vanilla fluid tick outside the tank. */
public record TideBasin(AABB limits, int shallow, int full) {
    public enum Phase { LOW, RISING, HIGH, FALLING, SLACK }
    public enum Band { NORMAL, WARNING, FATIGUED, CRITICAL }
    public record Tide(Phase phase, int blocks) {}

    /** Public waterline plus only the recipient's own depth and pressure. */
    public record View(boolean cherry,boolean strong,Phase phase,int shoal,int trench,int crossing,
                       int depth,int pressure) {
        public View {
            if (phase==null || shoal<1 || shoal>4 || trench<shoal || trench>(strong?14:12)
                    || crossing<0 || crossing>4 || depth<0 || depth>trench*10 || pressure<0 || pressure>1000)
                throw new IllegalArgumentException("Invalid tidal state");
        }
    }
    public record Diver(int pressureTicks, long tick) {
        public Diver {
            if (pressureTicks < 0 || pressureTicks > 1000 || tick < -1)
                throw new IllegalArgumentException("Diver state");
        }
        public Band band() {
            return pressureTicks <= 400 ? Band.NORMAL : pressureTicks <= 700 ? Band.WARNING
                    : pressureTicks <= 900 ? Band.FATIGUED : Band.CRITICAL;
        }
    }
    public record Swim(Diver diver, Vec3 velocity, boolean breathing, boolean damagePulse) {}

    public TideBasin {
        if (shallow < 0 || shallow >= full || full > 18 || full > limits.getYsize())
            throw new IllegalArgumentException("Invalid tide range");
    }

    public Tide tide(long elapsed) {
        if (elapsed < 0) throw new IllegalArgumentException("Not active");
        int t = Math.floorMod(elapsed,2400);
        if (t < 800) return new Tide(Phase.LOW,shallow);
        if (t < 1100) return new Tide(Phase.RISING,shallow + (full-shallow)*(t-800)/300);
        if (t < 1900) return new Tide(Phase.HIGH,full);
        if (t < 2200) return new Tide(Phase.FALLING,full - (full-shallow)*(t-1900)/300);
        return new Tide(Phase.SLACK,shallow);
    }

    /** No retrospective damage when a seat reconnects. Call once per authoritative tick. */
    public Optional<Swim> step(Diver before, long elapsed, Vec3 eye, Vec3 input, boolean sprint,
                               boolean vent, Vec3 current) {
        return step(before,elapsed,eye,input,sprint,vent,current,0);
    }

    /** A short-lived surge raises this volume only. Its expiry never restarts the tide clock. */
    public Optional<Swim> step(Diver before, long elapsed, Vec3 eye, Vec3 input, boolean sprint,
                               boolean vent, Vec3 current, int surge) {
        if (elapsed <= before.tick) return Optional.empty();
        if (surge < 0 || surge > limits.getYsize()) throw new IllegalArgumentException("Surge height");
        double depth = limits.minY + Math.max(tide(elapsed).blocks, surge) - eye.y;
        boolean submerged = limits.contains(eye) && depth > 0;
        boolean deep = submerged && depth >= 6 && !vent;
        int exposure = Math.clamp(before.pressureTicks + (deep ? 1 : vent ? -8 : -2),0,1000);
        var diver = new Diver(exposure,elapsed);
        if (!submerged) return Optional.of(new Swim(diver,Vec3.ZERO,false,false));
        double speed = sprint && exposure <= 700 ? .32 : .19;
        var horizontal = new Vec3(input.x,0,input.z).normalize().scale(speed);
        Vec3 flow = current.lengthSqr() > .01 ? current.normalize().scale(.1) : current;
        var velocity = horizontal.add(0,Math.clamp(input.y,-1,1)*.18,0).add(flow);
        return Optional.of(new Swim(diver,velocity,true,deep && exposure > 900 && elapsed % 20 == 0));
    }
}
