package com.myriad.character.skills.huzuo;

import com.myriad.game.lane.NpcNavigation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/** Walking route for the NoAI reserve. Keep partial paths so long trips can continue in stages. */
final class PartnerRoute {
    private static final int[] TURNS = {0, 1, -1, 2, -2, 3, -3, 4};
    private Path path;
    private Vec3 target;
    private int retry;

    void clear() {
        path = null;
        target = null;
        retry = 0;
    }

    // Prefer the rear slot, then fan out to either side. A valid floor on the
    // opposite side of a thin wall is not a useful place to wait for the owner.
    static Vec3 slot(TwinState s, int distance) {
        var back = s.forward().scale(-distance);
        for (int turn : TURNS) {
            var at = s.p.position().add(back.yRot((float)(turn * Math.PI / 4)));
            if (!s.legal(at) || !s.clear(s.p.getEyePosition(), at.add(0, 1, 0))
                    || !s.clear(s.p.position().add(0, .3, 0), at.add(0, .3, 0))) continue;
            if (connected(s, at, distance)) return at;
        }
        return null;
    }

    private static boolean connected(TwinState s, Vec3 at, int distance) {
        // A safe-looking slot across a gap can strand the reserve on a different island.
        for (int i = 1; i < distance; i++) {
            if (!s.legal(s.p.position().lerp(at, (double)i / distance))) return false;
        }
        // Crouching changes the owner's hitbox, but the reserve always stands upright.
        var box = s.actor.getBoundingBox().move(at.subtract(s.actor.position()));
        return s.level.noCollision(s.actor, box) && !s.level.containsAnyLiquid(box);
    }

    Vec3 next(ActorEntity actor, Vec3 goal) {
        if (retry > 0) retry--;
        var here = actor.position();
        if (here.distanceToSqr(goal) <= 16 && Math.abs(here.y - goal.y) < .05
                && NpcNavigation.clearWalk(actor, goal)) {
            clear();
            return goal;
        }
        if (path != null && !path.isDone() && path.getNextEntityPos(actor).distanceToSqr(here) > 16) clear();
        if (retry == 0 && (path == null || path.isDone() || target.distanceToSqr(goal) > 4)) {
            // Vanilla ground navigation requires onGround even for a newly placed NoAI body.
            actor.setOnGround(true);
            path = actor.getNavigation().createPath(java.util.Set.of(BlockPos.containing(goal)), 0);
            target = goal;
            retry = 8;
            if (path != null && path.getNodeCount() > 1 && path.getNode(0).asBlockPos().equals(actor.blockPosition()))
                path.advance();
        }
        while (path != null && !path.isDone()) {
            var node = path.getNextEntityPos(actor);
            if (here.subtract(node).horizontalDistanceSqr() > .025) return node;
            path.advance();
        }
        return null;
    }
}
