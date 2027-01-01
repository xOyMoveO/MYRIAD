package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.AbilityTargeting;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server-side space for the bud core. Players and other buds do not block planting. */
final class BudPlacement {
    private static final double CLEARANCE = .35;
    private static final double STEP = .25;

    private BudPlacement() {}

    private static boolean clear(ServerPlayer owner, Vec3 pos) {
        var level = owner.level();
        AABB bud = new AABB(pos, pos.add(0, 1, 0)).inflate(CLEARANCE, 0, CLEARANCE);
        return level.hasChunkAt(BlockPos.containing(pos)) && level.getWorldBorder().isWithinBounds(bud)
                && level.noBlockCollision(null, bud, true);
    }

    // Even a legal ground target or a unit's feet can be too close to a wall for the bud.
    static Vec3 nearby(ServerPlayer owner, Vec3 pos) {
        if (pos == null || clear(owner, pos)) return pos;
        for (int i = 1; i <= 4; i++) {
            double distance = i * CLEARANCE;
            double[] offsets = {0, distance, -distance};
            for (double dx : offsets) for (double dz : offsets) {
                if (dx == 0 && dz == 0) continue;
                Vec3 near = pos.add(dx, 0, dz);
                if (clear(owner, near) && AbilityTargeting.supported(owner, near)) return near;
            }
        }
        return null;
    }

    // Walk from the field center or caster so a clear endpoint beyond a thin wall cannot bypass it.
    static Vec3 offset(ServerPlayer owner, Vec3 center, Vec3 delta) {
        Vec3 origin = nearby(owner, center);
        if (origin == null) return null;
        Vec3 target = center.add(delta);
        if (!origin.equals(center) && !clear(owner, target)) target = origin.add(delta);
        Vec3 last = origin;
        int steps = (int) Math.ceil(origin.distanceTo(target) / STEP);
        for (int i = 1; i <= steps; i++) {
            Vec3 next = origin.lerp(target, (double) i / steps);
            if (!clear(owner, next) || !AbilityTargeting.supported(owner, next)) break;
            last = next;
        }
        return last;
    }

    // A projectile already travelled to impact. Back up on its incoming side only if obstructed.
    static Vec3 impact(ServerPlayer owner, Vec3 launch, Vec3 end) {
        Vec3 ground = new Vec3(end.x, launch.y, end.z);
        int steps = (int) Math.ceil(ground.distanceTo(launch) / STEP);
        for (int i = 0; i < steps; i++) {
            Vec3 next = ground.lerp(launch, (double) i / steps);
            if (clear(owner, next)) return next;
        }
        return launch;
    }
}
