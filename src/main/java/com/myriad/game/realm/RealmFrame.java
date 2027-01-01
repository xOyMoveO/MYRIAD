package com.myriad.game.realm;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** A right-handed basis. Local positive Y goes from the soles to the eyes. */
public record RealmFrame(Direction up, Direction forward) {
    public RealmFrame {
        if (up.getAxis() == forward.getAxis()) throw new IllegalArgumentException("Collinear axes");
    }

    public Vec3 right() { return up.getUnitVec3().cross(forward.getUnitVec3()); }

    public Vec3 local(Vec3 world) {
        return new Vec3(world.dot(right()), world.dot(up.getUnitVec3()), world.dot(forward.getUnitVec3()));
    }

    public Vec3 world(Vec3 local) {
        return right().scale(local.x).add(up.getUnitVec3().scale(local.y)).add(forward.getUnitVec3().scale(local.z));
    }

    public Vec3 eye(Vec3 feet, double height) { return feet.add(up.getUnitVec3().scale(height)); }

    public AABB box(Vec3 feet, double width, double height) {
        if (!(width>0 && width<=8 && height>0 && height<=8)) throw new IllegalArgumentException("Body size");
        var corner = world(new Vec3(width/2,0,width/2));
        return new AABB(feet.subtract(corner), eye(feet,height).add(corner));
    }

    /** Return the legal displacement in local coordinates. Shares vanilla block shape resolution. */
    public Vec3 sweep(ServerLevel level, AABB body, Vec3 desired) {
        var displacement = world(desired);
        if (!(displacement.lengthSqr() <= 256)) throw new IllegalArgumentException("Invalid step");
        return local(Entity.collideBoundingBox(CollisionContext.empty(), displacement, body, level, List.of()));
    }
}
