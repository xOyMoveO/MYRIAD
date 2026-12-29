package com.myriad.game.ai.tactics;

import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import net.minecraft.world.phys.Vec3;

/** Read an existing navigation field or bound the detour using the static walkable tiles.
 * No field creation, new path search or world lookup. Missing an obstruction leaves the
 * estimate optimistic, so the navigator still validates the selected route. */
final class AiRouteEstimate {
    private static final int LATERAL_LIMIT = 64;
    private static final int MAX_CUTS = 2;

    private AiRouteEstimate() {}

    static boolean disconnected(Vec3 from, Vec3 target) {
        var grid = AiArenaNavGrid.active();
        // The short-range API checks a bounded local search, not full component membership.
        return grid != null && (Math.abs(from.x - target.x) > 5 || Math.abs(from.z - target.z) > 5)
                && grid.isFineTileWalkable(from) && grid.isFineTileWalkable(target)
                && !grid.isPointFineConnected(from, target);
    }

    static double distance(AiObservation obs, Vec3 from, Vec3 target, double range) {
        var grid = AiArenaNavGrid.active();
        double direct = from.distanceTo(target);
        if (grid == null) return direct;
        if (disconnected(from, target)) return Double.POSITIVE_INFINITY;
        double estimate = Math.max(direct, grid.estimateWalkDistance(from, target, obs));
        return bound(grid, from, target, range, estimate);
    }

    static double returnToLane(AiObservation obs, Vec3 camp) {
        double projection = AiMacroPlanner.distanceToLane(obs, camp);
        var grid = AiArenaNavGrid.active();
        if (grid == null || obs.scouting().brushes().isEmpty()) return projection;
        return grid.returnDistance(camp, projection);
    }

    private static double bound(AiArenaNavGrid grid, Vec3 start, Vec3 target, double range, double estimate) {
        double dx = target.x - start.x, dz = target.z - start.z;
        boolean acrossX = Math.abs(dx) > Math.abs(dz);
        double u = acrossX ? start.x : start.z, v = acrossX ? start.z : start.x;
        double du = acrossX ? dx : dz, dv = acrossX ? dz : dx;
        if (Math.abs(du) < 10 || estimate > start.distanceTo(target) + 1
                || !grid.contains(start) || !grid.contains(target)) return estimate;
        int cuts = 0;
        // Bisect the segment, then sample quarter and eighth points. Any path must cross
        // each transverse section separating start and goal, unless already inside range.
        for (int k = 2; k <= 8; k *= 2) {
            for (int i = 1; i < k; i += 2) {
                double row = Math.floor(u + du * i / k) + .5;
                double front = row - u, back = du - front;
                if (Math.abs(back) <= range + .5 || Math.abs(front) < 1) continue;
                double col = Math.floor(v + dv * front / du) + .5;
                if (open(grid, acrossX, row, col)) continue;
                // At a fixed section, two-leg length is convex and minimized on the
                // direct ray. Test the near edge of each first unblocked cell. At the
                // scan limit assume an opening in the next cell, never infer no route.
                double low = leg(grid, acrossX, row, col, -1, front, back, v, dv);
                double high = leg(grid, acrossX, row, col, 1, front, back, v, dv);
                estimate = Math.max(estimate, Math.min(low, high));
                if (++cuts >= MAX_CUTS) return estimate;
            }
        }
        return estimate;
    }

    private static double leg(AiArenaNavGrid grid, boolean acrossX, double row, double col, int dir,
                              double front, double back, double v, double dv) {
        int j = 1;
        while (j <= LATERAL_LIMIT && !open(grid, acrossX, row, col + j * dir)) j++;
        double side = col + (j - .5) * dir - v;
        double remaining = dv - side;
        return Math.sqrt(front * front + side * side) + Math.sqrt(back * back + remaining * remaining);
    }

    private static boolean open(AiArenaNavGrid grid, boolean acrossX, double row, double col) {
        return grid.isFineTileWalkable(acrossX ? new Vec3(row, 0, col) : new Vec3(col, 0, row));
    }
}
