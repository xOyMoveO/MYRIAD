package com.myriad.character.skills.jie;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Shared server/client wall-phasing collision rules for Jie's RiftWalk (W). */
public final class JieWallPhase {
    private static volatile Predicate<Player> clientActive = p -> false;
    private static volatile Predicate<Player> clientCanPhase = p -> false;

    private JieWallPhase() {}

    public interface TeleportSequence {
        int myriad$teleportSequence();
    }

    public static void bindClient(Predicate<Player> active, Predicate<Player> canPhase) {
        clientActive = active;
        clientCanPhase = canPhase;
    }

    /** True while player is inside RiftWalk or Inner Rift (including exit warning). */
    public static boolean active(Player player) {
        if (player instanceof ServerPlayer sp) return JieState.outside(sp);
        return player.level().isClientSide() && clientActive.test(player);
    }

    /** True while player may smoothly phase horizontally through ordinary solid walls. */
    public static boolean canPhase(Player player) {
        if (player instanceof ServerPlayer sp) return JieState.canPhase(sp);
        return player.level().isClientSide() && clientCanPhase.test(player);
    }

    /** Test the swept player box, including intermediate forbidden blocks on diagonal moves. */
    public static boolean blockedPath(Player player, AABB from, AABB to) {
        Vec3 delta = to.getCenter().subtract(from.getCenter());
        if (delta.lengthSqr() > 64 || forbiddenBox(player, to)) return true;
        var box = from.deflate(.001);
        var start = box.getCenter();
        for (var pos : BlockPos.betweenClosed(box.expandTowards(delta))) {
            if (!forbiddenBlock(player, pos)) continue;
            var expanded = new AABB(pos).inflate(box.getXsize() / 2, box.getYsize() / 2, box.getZsize() / 2);
            if (expanded.contains(start) || expanded.clip(start, start.add(delta)).isPresent()) return true;
        }
        return false;
    }

    private static boolean forbiddenBlock(Player player, BlockPos pos) {
        var block = player.level().getBlockState(pos);
        return block.is(Blocks.BARRIER) || block.is(Blocks.BEDROCK)
                || block.is(Blocks.END_PORTAL) || block.is(Blocks.NETHER_PORTAL);
    }

    public static boolean forbiddenBox(Player player, AABB box) {
        var level = player.level();
        var inner = box.deflate(.001);
        if (!level.getWorldBorder().isWithinBounds(inner)
                || inner.minY < level.getMinY()
                || inner.maxY > level.getMaxY() + 1) return true;
        if (player instanceof ServerPlayer sp) {
            Vec3 center = new Vec3((box.minX + box.maxX) * .5, box.minY, (box.minZ + box.maxZ) * .5);
            if (!SolitarySky.inside(sp, center)) return true;
        }
        for (var pos : BlockPos.betweenClosed(inner)) {
            if (forbiddenBlock(player, pos)) return true;
        }
        return false;
    }

    /**
     * Smooth horizontal wall phasing with floor support and 0.70x inside-wall damping.
     * Returns null to keep vanilla movement, including successful steps onto slabs and stairs.
     */
    public static Vec3 collide(Player player, Vec3 movement, Vec3 vanilla) {
        if (!canPhase(player)) return null;
        var level = player.level();
        var box = player.getBoundingBox();
        double dx = movement.x, dy = movement.y, dz = movement.z;
        boolean inWallNow = !level.noCollision(player, box.deflate(.001));
        // Vanilla already resolved the step and checked headroom. A level probe would mistake it for a wall.
        if (!inWallNow && vanilla.y > 0 && vanilla.y <= player.maxUpStep()
                && vanilla.x == dx && vanilla.z == dz) return null;
        boolean hitsAhead = (dx != 0 || dz != 0) && !level.noCollision(player, box.move(dx, 0, dz).deflate(.001));
        if (blockedPath(player, box, box.move(movement))) return null;
        if (!inWallNow && !hitsAhead) return null;
        if (forbiddenBox(player, box.move(dx, 0, dz))) return null;

        double hx = dx * .70, hz = dz * .70;
        if (forbiddenBox(player, box.move(hx, 0, hz))) {
            hx = 0;
            hz = 0;
        }

        double vy = dy;
        if (dy < 0) {
            // Preserve floor support beneath feet while passing horizontally through walls.
            AABB foot = new AABB(box.minX + hx + .02, box.minY + dy, box.minZ + hz + .02,
                    box.maxX + hx - .02, box.minY - .001, box.maxZ + hz - .02);
            double supportY = Double.NEGATIVE_INFINITY;
            for (VoxelShape shape : level.getBlockCollisions(player, foot)) {
                double maxY = shape.max(Direction.Axis.Y);
                if (maxY <= box.minY + .001 && maxY > supportY) supportY = maxY;
            }
            if (supportY > Double.NEGATIVE_INFINITY) {
                vy = Math.max(dy, supportY - box.minY);
            }
        } else if (dy > 0 && forbiddenBox(player, box.move(hx, dy, hz))) {
            vy = 0;
        }
        return new Vec3(hx, vy, hz);
    }
}
