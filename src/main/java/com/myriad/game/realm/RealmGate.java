package com.myriad.game.realm;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Immutable, directed connection. An accepted crossing keeps its original exit during rewiring. */
public record RealmGate(long revision, Mouth entry, Mouth exit) {
    public record Mouth(Vec3 center, RealmFrame frame, double halfWidth, double halfHeight) {
        public Mouth {
            if (!(halfWidth > 0 && halfWidth <= 32 && halfHeight > 0 && halfHeight <= 32))
                throw new IllegalArgumentException("Gate size");
        }
        boolean fits(Vec3 local, double radius) {
            return Math.abs(local.x) + radius <= halfWidth && Math.abs(local.y) + radius <= halfHeight;
        }
    }

    /** The public station footprint, used on both sides of the connection. */
    public static Mouth station(Vec3 origin,int index) {
        if (index<0 || index>=12) throw new IllegalArgumentException("Unknown gate");
        int x=index<8 ? switch (index%4) {case 0->-8; case 1->-3; case 2->3; default->8;}
                : index<10?-9:9;
        int z=index<8 ? index<4?-8:8 : index%2==0?-4:4;
        var normal=index<8 ? z<0 ? net.minecraft.core.Direction.SOUTH : net.minecraft.core.Direction.NORTH
                : x<0 ? net.minecraft.core.Direction.EAST : net.minecraft.core.Direction.WEST;
        return new Mouth(origin.add(x,1.5,z),new RealmFrame(net.minecraft.core.Direction.UP,normal),1.5,1.5);
    }

    /** An aperture image in 1/80-block units. No target identity or world position is sent. */
    public record Window(boolean cherry,int entry,int exit,int hops,int x,int y,int height) {
        public Window {
            if (entry<0 || entry>=12 || exit<0 || exit>=12 || entry==exit || hops<1 || hops>2
                    || x< -120 || x>120 || y< -120 || y>120 || height<0 || height>240
                    || height==0 && (x!=0 || y!=0)) throw new IllegalArgumentException("Invalid gate image");
        }
    }

    public record Flight(Vec3 start, Vec3 direction, double remaining, int crossings) {
        public Flight {
            if (!(remaining >= 0 && remaining <= 4096) || crossings < 0 || crossings > 2
                    || !(Math.abs(direction.lengthSqr()-1)<1e-6)) throw new IllegalArgumentException("Invalid ray");
        }
    }

    public record Permission(UUID viewer, long revision, long expires, boolean visible) {
        boolean allows(UUID observer, long current, long tick) {
            return visible && tick >= 0 && tick < expires && viewer.equals(observer) && revision == current;
        }
    }

    private static Vec3 halfTurn(Vec3 v) { return new Vec3(-v.x, v.y, -v.z); }

    public Vec3 rotate(Vec3 velocity) {
        return exit.frame.world(halfTurn(entry.frame.local(velocity)));
    }

    public record Arrival(Vec3 feet, Vec3 velocity, float yaw) {}

    /** Grounded gates. Test the entire standing body at both rims, keeping lateral and vertical offset. */
    public Optional<Arrival> enter(Vec3 feet, double width, double height, float yaw,
                                   Vec3 velocity, Predicate<Vec3> clearExit) {
        if (entry.frame.up() != net.minecraft.core.Direction.UP
                || exit.frame.up() != net.minecraft.core.Direction.UP
                || !(width > 0 && height > 0) || !Float.isFinite(yaw) || !Double.isFinite(velocity.lengthSqr()))
            return Optional.empty();
        var center = feet.add(0, height / 2, 0);
        var local = entry.frame.local(center.subtract(entry.center));
        if (!(local.z >= -.001 && local.z <= 1.75
                && Math.abs(local.x) + width / 2 <= Math.min(entry.halfWidth, exit.halfWidth)
                && Math.abs(local.y) + height / 2 <= Math.min(entry.halfHeight, exit.halfHeight) + 1e-6))
            return Optional.empty();
        Vec3 landing = exit.center.add(exit.frame.world(new Vec3(-local.x, local.y, width / 2 + .35)))
                .add(0, -height / 2, 0);
        if (!clearExit.test(landing)) return Optional.empty();
        var look = rotate(new Vec3(-Math.sin(Math.toRadians(yaw)), 0, Math.cos(Math.toRadians(yaw))));
        float facing = (float)Math.toDegrees(Math.atan2(-look.x, look.z));
        return Optional.of(new Arrival(landing, rotate(velocity), facing));
    }

    /** A caller clips the source ray to the nearest occluder. Reject back faces, rims and blocked exits. */
    public Optional<Flight> through(Flight ray, double radius, double unobstructed,
                                    Predicate<Vec3> clearExit) {
        if (ray.crossings >= 2 || !(radius >= 0)) return Optional.empty();
        Vec3 from = entry.frame.local(ray.start.subtract(entry.center));
        Vec3 dir = entry.frame.local(ray.direction);
        if (!(from.z > 0 && dir.z < -1e-8)) return Optional.empty();
        double distance = -from.z/dir.z;
        if (!(distance <= Math.min(unobstructed, ray.remaining))) return Optional.empty();
        Vec3 local = from.add(dir.scale(distance));
        if (!entry.fits(local,radius) || !exit.fits(local,radius)) return Optional.empty();
        Vec3 target = exit.center.add(exit.frame.world(halfTurn(local)));
        if (!clearExit.test(target)) return Optional.empty();
        return Optional.of(new Flight(target, rotate(ray.direction), ray.remaining-distance, ray.crossings+1));
    }

    /** Revoke immediately on sight loss. No fallback to a stale remote view. */
    public Optional<Flight> preview(UUID viewer, Permission permission, long tick, Flight ray,
                                    double unobstructed, Predicate<Vec3> clearExit) {
        if (!permission.allows(viewer,revision,tick)) return Optional.empty();
        return through(ray,0,unobstructed,clearExit);
    }
}
