package com.myriad.game.ai.engine;

import net.minecraft.world.phys.Vec3;

/** A public warning frozen at the observed pose. No caster, target or world references. */
public final class AiDangerZone {
    private enum Shape { CIRCLE, RING, STRIP, CAPSULE, SECTOR }

    private final Shape shape;
    private final Vec3 from;
    private final double dx, dz, rise, length, radius, sin, cos;

    private AiDangerZone(Shape shape, Vec3 from, Vec3 to, double radius, double angle) {
        this.shape = shape;
        this.from = from;
        this.radius = radius;
        double x = to.x - from.x, z = to.z - from.z;
        length = Math.sqrt(x * x + z * z);
        dx = length > .001 ? x / length : 0;
        dz = length > .001 ? z / length : 0;
        rise = length > .001 ? (to.y - from.y) / length : 0;
        sin = Math.sin(Math.toRadians(angle / 2));
        cos = Math.cos(Math.toRadians(angle / 2));
    }

    static AiDangerZone circle(Vec3 center, double radius) {
        return new AiDangerZone(Shape.CIRCLE, center, center, radius, 0);
    }

    static AiDangerZone ring(Vec3 center, double radius) {
        return new AiDangerZone(Shape.RING, center, center, radius, 0);
    }

    static AiDangerZone strip(Vec3 from, Vec3 to, double halfWidth) {
        return new AiDangerZone(Shape.STRIP, from, to, halfWidth, 0);
    }

    static AiDangerZone capsule(Vec3 from, Vec3 to, double halfWidth) {
        return new AiDangerZone(Shape.CAPSULE, from, to, halfWidth, 0);
    }

    AiDangerZone follow(Vec3 pos) {
        return shape == Shape.CIRCLE && !pos.equals(from) ? circle(pos, radius) : this;
    }

    /** Silver Wake punishes crossing in either direction. Keep the safe side already occupied. */
    boolean crossesRing(Vec3 start, Vec3 end) {
        if (shape != Shape.RING || Math.abs(start.y - from.y) > 1.25) return false;
        double x = start.x - from.x, z = start.z - from.z;
        double u = end.x - start.x, v = end.z - start.z;
        double d2 = u * u + v * v;
        if (d2 < 1e-8) return false;
        boolean inside = x * x + z * z < radius * radius;
        double t = inside ? 1 : Math.clamp(-(x * u + z * v) / d2, 0, 1);
        double px = x + t * u, pz = z + t * v;
        return inside != (px * px + pz * pz < radius * radius);
    }

    static AiDangerZone sector(Vec3 from, Vec3 facing, double reach, double degrees) {
        return new AiDangerZone(Shape.SECTOR, from, facing, reach, degrees);
    }

    /** Negative inside. Compare a beam with the body at the closest point along its finite path. */
    public double clearance(Vec3 feet) {
        double x = feet.x - from.x, z = feet.z - from.z;
        double along = x * dx + z * dz;
        double across = Math.abs(x * dz - z * dx);
        if (shape == Shape.CAPSULE) {
            var closest = closest(feet);
            double u = feet.x - closest.x, v = feet.z - closest.z;
            return Math.max(Math.sqrt(u * u + v * v) - radius, Math.abs(feet.y - closest.y) - 2.2);
        }
        if (shape == Shape.STRIP) {
            if (length < .001) return Double.POSITIVE_INFINITY;
            double y = from.y + rise * Math.clamp(along, 0, length);
            double vertical = Math.max(feet.y - y, y - feet.y - 1.8);
            return Math.max(Math.max(-along, along - length), Math.max(across, vertical) - radius);
        }
        double edge = Math.sqrt(x * x + z * z) - radius;
        if (shape == Shape.RING) return Math.max(Math.abs(edge), Math.abs(feet.y - from.y) - 1.25);
        if (shape == Shape.SECTOR) edge = Math.max(edge, across * cos - along * sin);
        return Math.max(edge, Math.abs(feet.y - from.y) - Math.max(2, radius));
    }

    /** Used only to check local visibility and range, including a long tell crossing the viewer. */
    Vec3 closest(Vec3 feet) {
        if (shape != Shape.STRIP && shape != Shape.CAPSULE) return from;
        double along = Math.clamp((feet.x - from.x) * dx + (feet.z - from.z) * dz, 0, length);
        return from.add(dx * along, rise * along, dz * along);
    }
}
