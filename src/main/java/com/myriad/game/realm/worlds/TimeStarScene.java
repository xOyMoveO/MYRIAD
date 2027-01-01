package com.myriad.game.realm.worlds;

import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.TerrainPatch;
import net.minecraft.world.level.block.state.BlockState;
import com.myriad.game.realm.RealmTerrain.Tile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Common bounds and temporary openings for the two clock-driven encounters. */
abstract class TimeStarScene implements RealmScene {
    Site site;
    long now = -1;
    boolean closed;
    boolean skipped;
    List<Member> members = List.of();
    private final Set<BlockPos> open = new HashSet<>();
    private Set<BlockPos> permitted = Set.of();

    boolean begin(Frame f) {
        if (closed || now >= f.tick() || site != null && !site.equals(f.site())) return false;
        if (site == null) {
            site = f.site();
            var positions = new HashSet<BlockPos>();
            for (var c : layout(site)) if (c.tile() == Tile.CARVED) positions.add(c.pos());
            permitted = Set.copyOf(positions);
        }
        skipped = now + 1 != f.tick();
        now = f.tick();
        members = f.members();
        return true;
    }

    static Cell cell(Site s, int x, int y, int z, Tile tile) {
        var pos = BlockPos.containing(s.center()).offset(x, y, z);
        return new Cell(pos.getX(), pos.getY(), pos.getZ(), tile);
    }

    Vec3 point(double x, double z) { return site.center().add(x, 0, z); }

    boolean onDeck(Vec3 p) {
        Vec3 d = p.subtract(site.center());
        return Math.abs(d.x) <= 10 && Math.abs(d.z) <= 10 && d.y >= -.1 && d.y <= 9;
    }

    static int team(Member m) { return m.guardian() ? 1 : 2; }

    boolean ready(Member m) {
        return !closed && m.canAct() && !m.interrupted() && m.player().isAlive()
                && m.player().level() == site.level() && onDeck(m.feet());
    }

    boolean present(UUID id) {
        for (var m : members) if (m.id().equals(id) && m.player().isAlive()) return true;
        return false;
    }

    UUID successor(int side, UUID holder) {
        if (present(holder)) return holder;
        for (var m : members) if (team(m) == side && m.player().isAlive()) return m.id();
        return null;
    }

    boolean contested(Member m, Vec3 p) {
        for (var other : members) if (team(other) != team(m) && ready(other)
                && other.feet().distanceToSqr(p) <= 2.25) return true;
        return false;
    }

    Hint offer(Member m, String key, Vec3 p, double reach, long deadline) {
        return new Hint(key, p, (int)Math.max(0, deadline - now),
                reach > 0 && ready(m) && m.feet().distanceToSqr(p) <= reach * reach);
    }

    void mote(ParticleOptions kind, Vec3 p) {
        site.level().sendParticles(kind, p.x, p.y, p.z, 1, 0, 0, 0, 0);
    }

    void damage(Member m, float percent) {
        if (!closed && m.player().isAlive() && onDeck(m.feet()) && m.player().level() == site.level())
            NpcCombat.environmentHit(m.player(), m.player().getMaxHealth() * percent, DamageCalc.Kind.MAGIC);
    }

    boolean transfer(Member m, Vec3 target) {
        if (!ready(m) || !onDeck(target)) return false;
        var pos = BlockPos.containing(target);
        var level = site.level();
        var box = m.player().getBoundingBox().move(target.subtract(m.feet()));
        if (!level.isLoaded(pos) || !level.getBlockState(pos.below()).isCollisionShapeFullBlock(level, pos.below())
                || !level.noCollision(m.player(), box)
                || !level.getEntitiesOfClass(Entity.class, box, e -> e != m.player() && !e.isSpectator()).isEmpty())
            return false;
        m.player().teleportTo(target.x, target.y, target.z);
        return true;
    }

    // Every aperture is preinstalled and journaled as CARVED. Air is already an accepted
    // recovery state. No writes outside the journal or into a stranger's replacement.
    boolean aperture(List<BlockPos> group, boolean remove) {
        var changed = new ArrayList<BlockPos>();
        var level = site.level();
        for (var pos : group) {
            if (!permitted.contains(pos) || !level.isLoaded(pos)) return false;
            if (open.contains(pos) == remove) continue;
            changed.add(pos);
        }
        if (changed.isEmpty()) return true;
        var surface = new TerrainPatch.Surface<BlockPos, BlockState>() {
            public BlockState read(BlockPos p) { return level.getBlockState(p); }
            public void set(BlockPos p, BlockState state) { level.setBlockAndUpdate(p, state); }
        };
        var air = Blocks.AIR.defaultBlockState();
        var tile = Blocks.CHISELED_QUARTZ_BLOCK.defaultBlockState();
        var patch = new TerrainPatch<>(changed, remove ? tile : air, remove ? air : tile, surface, p -> {
            if (!level.isLoaded(p) || level.getBlockEntity(p) != null) return false;
            var bounds = new AABB(p).expandTowards(0,.1,0);
            for (var m : members) if (bounds.intersects(m.player().getBoundingBox())) return false;
            return level.getEntitiesOfClass(Entity.class, bounds).isEmpty();
        });
        var result = patch.install();
        if (result == TerrainPatch.Result.QUARANTINED) throw new IllegalStateException("Aperture requires recovery");
        if (result != TerrainPatch.Result.APPLIED) return false;
        if (remove) open.addAll(changed);
        else open.removeAll(changed);
        return true;
    }

    @Override public void close(Site s) {
        if (closed || site != null && !s.equals(site)) return;
        closed = true;
        // Leave occupied holes to the enclosing arena rollback.
        for (var p : List.copyOf(open)) aperture(List.of(p), false);
        members = List.of();
    }
}
