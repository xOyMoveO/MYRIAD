package com.myriad.game.realm.worlds;

import com.myriad.game.lane.VisionSystem;
import com.myriad.game.realm.RealmFrame;
import com.myriad.game.realm.RealmGate;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Eight bank doors and four lateral event doors. A published revision is never mutated. */
final class StationRoutes {
    private final List<RealmGate.Mouth> mouths = new ArrayList<>();
    private final RealmGate[] paired = new RealmGate[12];
    private final Site site;

    StationRoutes(Site site) {
        this.site = site;
        for (int z : new int[]{-8, 8}) for (int x : new int[]{-8, -3, 3, 8})
            add(x, z, z < 0 ? Direction.SOUTH : Direction.NORTH);
        for (int x : new int[]{-9, 9}) for (int z : new int[]{-4, 4})
            add(x, z, x < 0 ? Direction.EAST : Direction.WEST);
    }

    private void add(int x, int z, Direction normal) {
        mouths.add(new RealmGate.Mouth(site.center().add(x, 1.5, z),
                new RealmFrame(Direction.UP, normal), 1.5, 1.5));
    }

    void build(List<Cell> cells) {
        for (int n = 0; n < mouths.size(); n++) {
            var mouth = mouths.get(n);
            for (int i = -2; i <= 2; i++) for (int y = 0; y <= 3; y++) {
                if (y < 3 && Math.abs(i) < 2) continue;
                Vec3 d = mouth.center().add(mouth.frame().right().scale(i)).add(0, y - 1.5, 0);
                Tile tile = i == 0 ? Tile.LIGHT : y == 3 || y == 0 ? Tile.INLAY : n >= 8 ? Tile.LAPIS : Tile.TEAL;
                var p = BlockPos.containing(d);
                cells.add(new Cell(p.getX(), p.getY(), p.getZ(), tile));
            }
        }
    }

    void link(long revision, int pattern) {
        for (int i = 0; i < 4; i++) {
            int dest = switch (pattern) {
                case 1 -> 3 - i;
                case 2 -> i ^ 1;
                default -> i;
            };
            pair(i, dest + 4, revision);
        }
        pair(8, 11, revision);
        pair(9, 10, revision);
    }

    private void pair(int a, int b, long revision) {
        paired[a] = new RealmGate(revision, mouths.get(a), mouths.get(b));
        paired[b] = new RealmGate(revision, mouths.get(b), mouths.get(a));
    }

    RealmGate at(int n) { return paired[n]; }
    Vec3 platform(int n) { return platform(mouths.get(n)); }

    static Vec3 platform(RealmGate.Mouth mouth) {
        return mouth.center().add(mouth.frame().world(new Vec3(0, -1.5, 1)));
    }

    int nearby(Member m) {
        for (int i = 0; i < paired.length; i++) {
            var p = m.player();
            if (m.feet().distanceToSqr(platform(i)) <= 4 && paired[i].enter(m.feet(),
                    p.getBbWidth(), p.getBbHeight(), p.getYRot(), p.getDeltaMovement(), ignored -> true).isPresent())
                return i;
        }
        return -1;
    }

    static boolean travel(Site site, List<Member> members, Member m, RealmGate locked) {
        var p = m.player();
        var result = locked.enter(m.feet(), p.getBbWidth(), p.getBbHeight(), p.getYRot(), p.getDeltaMovement(),
                to -> FoldedHall.safe(site, members, p, to));
        return result.isPresent() && FoldedHall.move(p, result.get().feet(), result.get().yaw(), result.get().velocity());
    }

    private double clear(Member m, RealmGate.Flight ray) {
        var end = ray.start().add(ray.direction().scale(ray.remaining()));
        var block = site.level().clip(new ClipContext(ray.start(), end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, m.player()));
        return block.getType() == HitResult.Type.MISS ? ray.remaining() : ray.start().distanceTo(block.getLocation());
    }

    /** Crouched station beam. One tick's permission cannot authorize a different viewer, line or target. */
    Member aim(Member viewer, List<Member> actors, int door, long tick, boolean lateralOpen) {
        var p = viewer.player();
        var ray = new RealmGate.Flight(p.getEyePosition(), p.getLookAngle().normalize(), 20, 0);
        var permit = new RealmGate.Permission(viewer.id(), paired[door].revision(), tick + 1, true);
        var crossing = paired[door].preview(viewer.id(), permit, tick, ray, clear(viewer, ray),
                to -> site.level().getBlockState(BlockPos.containing(to)).isAir());
        while (crossing.isPresent()) {
            ray = crossing.get();
            double distance = clear(viewer, ray);
            crossing = java.util.Optional.empty();
            for (int n = 0; n < (lateralOpen ? 12 : 8); n++) {
                var result = paired[n].preview(viewer.id(), permit, tick, ray, distance,
                        to -> site.level().getBlockState(BlockPos.containing(to)).isAir());
                if (result.isPresent()) {
                    distance = ray.remaining() - result.get().remaining();
                    crossing = result;
                }
            }
            Member closest = null;
            for (Member other : actors) {
                var target = other.player();
                if (other.guardian() == viewer.guardian() || !target.isAlive() || target.isSpectator()
                        || target.isInvisibleTo(p) || FoldedHall.within(site, other.feet())
                        || !VisionSystem.personallySeesHero(p, target)) continue;
                var end = ray.start().add(ray.direction().scale(distance));
                var hit = target.getBoundingBox().clip(ray.start(), end);
                if (hit.isPresent()) {
                    distance = ray.start().distanceTo(hit.get());
                    closest = other;
                }
            }
            if (closest != null) return closest;
        }
        return null;
    }
}
