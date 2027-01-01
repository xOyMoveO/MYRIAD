package com.myriad.game.realm.worlds;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import com.myriad.game.realm.TerrainPatch;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Q311–314. The two ends of each bridge share the same lane progress. Never recreate a player. */
final class ConvergenceCourt {
    private record Move(Member member, Vec3 from, Vec3 to, AABB box) {}
    private static final List<Integer> WIDTH = List.of(10, 7, 5, 3, 2);
    private final Site site;
    private final List<Cell> cells;
    private final Set<UUID> mapped = new HashSet<>();
    private final List<TerrainPatch<BlockPos, BlockState>> removed = new ArrayList<>();
    private int step;
    private boolean transferred;

    ConvergenceCourt(Site site) {
        this.site = site;
        cells = bridges(site);
    }

    /** Neutral scaffolding. No seed, tier, hidden law, or randomized resource loads before reveal. */
    static List<Cell> bridges(Site site) {
        var center = BlockPos.containing(site.center());
        var list = new ArrayList<Cell>();
        for (int sign : new int[]{1, -1}) {
            for (int z = 3; z <= 9; z++) for (int x = -7; x <= 7; x++) {
                int edge = site.cherry() ? 5 : 4;
                if (z < 6 && Math.abs(x) != edge || z > 7 && Math.abs(x) > 2) continue;
                var p = center.offset(x, 3, sign * z);
                list.add(new Cell(p.getX(), p.getY(), p.getZ(), Tile.CARVED));
            }
        }
        return List.copyOf(list);
    }

    boolean inside(Member m) {
        var d = m.feet().subtract(site.center());
        return m.player().level() == site.level() && !m.player().isRemoved() && m.player().isAlive()
                && Math.abs(d.x) <= 10.2 && Math.abs(d.z) <= 10.2 && d.y >= -.1 && d.y < 12;
    }

    boolean transferred() { return transferred; }
    int width() { return WIDTH.get(step); }
    long next() { return step == 4 ? Long.MAX_VALUE : 14400L + 2400L * step; }
    boolean outside(Member m, int width) { return Math.abs(m.feet().z - site.center().z) > width + .25; }

    private Move reserve(Member m, Vec3 dst, List<Move> pending) {
        var level = site.level();
        var support = BlockPos.containing(dst).below();
        var d = dst.subtract(site.center());
        if (!inside(m) || m.player().isPassenger() || Math.abs(d.x) > 10 || Math.abs(d.z) > width()
                || !level.isLoaded(support) || !level.getBlockState(support).isCollisionShapeFullBlock(level, support))
            return null;
        var box = m.player().getBoundingBox().move(dst.subtract(m.feet()));
        if (!level.noCollision(m.player(), box) || pending.stream().anyMatch(move -> move.box.intersects(box))
                || !level.getEntitiesOfClass(Entity.class, box,
                e -> e != m.player() && !e.isSpectator() && e.isAlive() && e.isPickable()).isEmpty()) return null;
        return new Move(m, m.feet(), dst, box);
    }

    private static void move(Member m, Vec3 target) {
        var p = m.player();
        var motion = p.getDeltaMovement();
        boolean sprint = p.isSprinting();
        if (p.connection == null || p instanceof AiHeroPlayer) p.setPos(target);
        else p.teleportTo(target.x, target.y, target.z);
        p.setSprinting(sprint);
        p.setDeltaMovement(motion);
        p.syncVelocity = true;
        p.fallDistance = 0;
    }

    boolean transit(Member m, Vec3 dst) {
        if (reserve(m, dst, List.of()) == null) return false;
        move(m, dst);
        return m.feet().distanceToSqr(dst) < 1e-5;
    }

    /** Preflight every destination before moving anyone. Keep X, hence lane side and tower order. */
    private boolean evacuate(List<Member> moving, int edge) {
        var pending = new ArrayList<Move>();
        for (Member m : moving.stream().sorted(Comparator.comparing(Member::id)).toList()) {
            if (!inside(m) || !outside(m, edge)) continue;
            int sign = m.feet().z < site.center().z ? -1 : 1;
            Move destination = null;
            for (int z = edge; z >= -edge && destination == null; z--) {
                var dst = new Vec3(m.feet().x, site.center().y, site.center().z + sign * z);
                destination = reserve(m, dst, pending);
            }
            if (destination == null) return false;
            pending.add(destination);
        }
        for (var item : pending) {
            move(item.member, item.to);
            if (item.member.feet().distanceToSqr(item.to) > 1e-5) {
                for (var prior : pending) {
                    if (prior == item) break;
                    move(prior.member, prior.from);
                }
                return false;
            }
        }
        return true;
    }

    boolean transfer(List<Member> members) {
        var fresh = members.stream().filter(m -> !mapped.contains(m.id())).toList();
        if (!evacuate(fresh, site.cherry() ? 3 : 4)) return false;
        for (var m : fresh) mapped.add(m.id());
        transferred = true;
        return true;
    }

    /** Removing only registered chiseled quartz also leaves an idempotent journal before-image (air). */
    boolean shrink(List<Member> members) {
        if (step == 4) return false;
        int width = WIDTH.get(step + 1);
        int z = BlockPos.containing(site.center()).getZ();
        var segment = cells.stream().map(Cell::pos)
                .filter(p -> Math.abs(p.getZ() - z) > width && Math.abs(p.getZ() - z) <= width()).toList();
        if (!evacuate(members, width)) return false;
        var level = site.level();
        var surface = new TerrainPatch.Surface<BlockPos, BlockState>() {
            public BlockState read(BlockPos p) { return level.getBlockState(p); }
            public void set(BlockPos p, BlockState state) { level.setBlockAndUpdate(p, state); }
        };
        if (!segment.isEmpty()) {
            var patch = new TerrainPatch<>(segment, Blocks.CHISELED_QUARTZ_BLOCK.defaultBlockState(),
                    Blocks.AIR.defaultBlockState(), surface, p -> {
                if (!level.isLoaded(p) || level.getBlockEntity(p) != null) return false;
                var area = new AABB(p).expandTowards(0, .1, 0);
                return level.getEntitiesOfClass(Entity.class, area).isEmpty();
            });
            var result = patch.install();
            if (result == TerrainPatch.Result.QUARANTINED) throw new IllegalStateException("Unverified world bridge");
            if (result != TerrainPatch.Result.APPLIED) return false;
            removed.add(patch);
        }
        step++;
        return true;
    }

    boolean returnToLane(Member m) { return evacuate(List.of(m), Math.min(width(), 2)); }

    void close() {
        // Empty cells are already safe for the outer terrain rollback. Do not recreate a span
        // through a player or over a changed block just to remove it again.
        for (var patch : removed.reversed()) patch.restore();
        removed.clear();
    }
}
