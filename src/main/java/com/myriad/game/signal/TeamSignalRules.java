package com.myriad.game.signal;

import com.myriad.game.GameManager;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Shared client/server admission policy; training does not require a running match. */
public final class TeamSignalRules {
    public static final double RANGE = 18.0;
    private TeamSignalRules() {}
    public static boolean inRange(Vec3 origin, Vec3 point) {
        return com.myriad.network.payload.TeamSignalRequest.finite(origin) && com.myriad.network.payload.TeamSignalRequest.finite(point)
                && origin.distanceToSqr(point) <= RANGE * RANGE + 1.0e-6;
    }
    /** No height search. Both ends must see an unobstructed full block on the observer's own plane. */
    public static Vec3 localFloor(Entity eye, double x, double z) {
        if (eye == null || !eye.onGround()) return null;
        var origin = eye.getEyePosition();
        var point = new Vec3(x, eye.getY() + .08, z);
        if (!inRange(origin, point) || Math.abs(eye.getY() - Math.rint(eye.getY())) > .01) return null;
        var level = eye.level();
        var feet = BlockPos.containing(point);
        if (!level.hasChunksAt(BlockPos.containing(origin), feet)
                || !level.getBlockState(feet).isAir()
                || !level.getBlockState(feet.below()).isCollisionShapeFullBlock(level, feet.below())) return null;
        var clip = level.clip(new ClipContext(origin, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, eye));
        return clip.getType() == HitResult.Type.MISS ? point : null;
    }

    public static boolean allowed(boolean enabled,boolean training,GameManager.Phase phase) {
        return enabled&&(training||phase==GameManager.Phase.PLAYING);
    }
}
