package com.myriad.game.lane;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.PriorityQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Local, level-ground steering for authored flat lanes. NoAI mobs can have
 * onGround=false on a solid floor, so vanilla ground navigation may return no path. */
final class FlatLaneNavigation {
    // Half-block spacing finds the centre of a two-block passage even when
    // a 1.5-wide siege minion starts on a block centre.
    private static final double SPACING = .5;
    private static final int RADIUS = 24;
    private static final int WIDTH = 2 * RADIUS + 1;
    private static final int MAX_EXPANSIONS = 160;
    private static final int RETRY_TICKS = 10;

    private final ArrayDeque<Vec3> detour = new ArrayDeque<>();
    private Vec3 plannedGoal;
    private long retryAt;

    void clear() {
        detour.clear();
        plannedGoal = null;
        retryAt = 0;
    }

    Vec3 step(ServerLevel level, Mob mob, Vec3 goal, double speed) {
        Vec3 here = mob.position();
        if (plannedGoal != null && plannedGoal.distanceToSqr(goal) > 2.25) clear();
        while (!detour.isEmpty() && here.distanceToSqr(detour.getFirst()) < .01) detour.removeFirst();
        if (!detour.isEmpty()) {
            Vec3 next = detour.getFirst();
            Vec3 motion = toward(here, next, speed);
            if (here.distanceToSqr(next) <= 2.25 && walkable(level, mob, motion)) return motion;
            detour.clear(); // pushed off the route, or terrain changed
        }
        Vec3 direct = toward(here, goal, speed);
        if (direct.lengthSqr() == 0 || walkable(level, mob, direct)) return direct;

        // Only expensive searches are throttled. Try the normal step every tick
        // so even a one-tick obstruction can clear without a pause or catch-up.
        long now = level.getGameTime();
        if (now < retryAt) return Vec3.ZERO;
        retryAt = now + RETRY_TICKS;
        plannedGoal = goal;
        plan(level, mob, goal);
        if (detour.isEmpty()) return Vec3.ZERO;
        Vec3 motion = toward(here, detour.getFirst(), speed);
        return walkable(level, mob, motion) ? motion : Vec3.ZERO;
    }

    private static Vec3 toward(Vec3 here, Vec3 goal, double speed) {
        Vec3 delta = goal.subtract(here).multiply(1, 0, 1);
        double distance = delta.length();
        return distance < .01 ? Vec3.ZERO : delta.scale(Math.min(1, speed / distance));
    }

    // The leading edge steps up first and the trailing edge leaves last. A centre probe alone
    // strands wide siege units on the downslope. Never accept a full block or an unsupported drop.
    static Vec3 supported(ServerLevel level, Mob mob, Vec3 horizontal) {
        if (!com.myriad.game.arena.MatchArena.cloudforge()) return horizontal;
        AABB box = mob.getBoundingBox().move(horizontal);
        if (!level.hasChunkAt(BlockPos.containing(mob.position().add(horizontal)))
                || !level.getWorldBorder().isWithinBounds(box)) return Vec3.ZERO;
        for (double dy : new double[]{0, .5, -.5}) {
            AABB at = box.move(0,dy,0);
            if (!level.noCollision(mob,at) || !level.getBlockCollisions(mob,at.move(0,-.01,0)).iterator().hasNext()) continue;
            if (dy > 0 && !level.noCollision(mob,mob.getBoundingBox().move(0,dy,0))) continue;
            return horizontal.add(0,dy,0);
        }
        return Vec3.ZERO;
    }

    static boolean walkable(ServerLevel level, Mob mob, Vec3 offset) {
        if (com.myriad.game.arena.MatchArena.cloudforge()) return supported(level,mob,offset) != Vec3.ZERO;
        AABB box = mob.getBoundingBox().move(offset);
        Vec3 feet = mob.position().add(offset);
        if (!level.hasChunkAt(BlockPos.containing(feet)) || !level.getWorldBorder().isWithinBounds(box)
                || !level.noCollision(mob, box)) return false;
        // Probe directly under the feet. A wall beside the body is not a floor.
        AABB floor = new AABB(feet.x - .1, feet.y - .1, feet.z - .1, feet.x + .1, feet.y, feet.z + .1);
        return level.getBlockCollisions(mob, floor).iterator().hasNext();
    }

    private record Cell(int x, int z, int cost, double remaining, Cell parent) {
        double estimate() { return cost * SPACING + remaining; }
    }

    /** Search only when blocked. Axial edges cannot cut through a pedestal corner.
     * A partial route is useful only if its endpoint advances toward the goal. */
    private void plan(ServerLevel level, Mob mob, Vec3 goal) {
        Vec3 destination = toward(mob.position(), goal, RADIUS * SPACING);
        var open = new PriorityQueue<>(Comparator.comparingDouble(Cell::estimate).thenComparingDouble(Cell::remaining));
        boolean[] seen = new boolean[WIDTH * WIDTH];
        Cell best = new Cell(0, 0, 0, destination.length(), null);
        open.add(best);
        seen[WIDTH * RADIUS + RADIUS] = true;
        for (int i = 0; i < MAX_EXPANSIONS && !open.isEmpty(); i++) {
            Cell current = open.remove();
            if (current.remaining < best.remaining) best = current;
            if (best.remaining < .75 * SPACING) break;
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                int x = current.x + dir.getStepX(), z = current.z + dir.getStepZ();
                if (Math.abs(x) > RADIUS || Math.abs(z) > RADIUS) continue;
                int key = (z + RADIUS) * WIDTH + x + RADIUS;
                if (seen[key]) continue;
                seen[key] = true;
                Vec3 offset = new Vec3(x * SPACING, 0, z * SPACING);
                if (walkable(level, mob, offset))
                    open.add(new Cell(x, z, current.cost + 1, offset.distanceTo(destination), current));
            }
        }
        for (Cell at = best; at.parent != null; at = at.parent)
            detour.addFirst(mob.position().add(at.x * SPACING, 0, at.z * SPACING));
    }
}
