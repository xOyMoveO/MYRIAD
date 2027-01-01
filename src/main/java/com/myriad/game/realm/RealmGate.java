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
