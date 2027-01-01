package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import com.myriad.game.realm.TerrainPatch;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Whale ribs and vines are subsets of the arena's already installed dry template.
 * The outer journal owns both possible states (tile or original air), including after
 * a crash or an occupied shutdown. Only that owner restores the arena at close.
 */
final class LivingSpan {
    private final List<BlockPos> cells;
    private final BlockState tile;
    private boolean visible = true;

    LivingSpan(List<Cell> template) {
        Tile material = template.getFirst().tile();
        tile = switch (material) {
            case RIB -> Blocks.QUARTZ_PILLAR.defaultBlockState();
            case TEAL -> Blocks.DARK_PRISMARINE.defaultBlockState();
            default -> throw new IllegalArgumentException("Unknown span material");
        };
        if (template.stream().anyMatch(c -> c.tile() != material)) throw new IllegalArgumentException("Mixed span");
        cells = template.stream().map(Cell::pos).toList();
    }

    boolean visible() { return visible; }

    // A fresh probe can reuse the installed court after detachment. If a seat or
    // foreign state blocks the reset, keep the gap for the outer journal to verify.
    void reset(RealmScene.Site site) {
        if (!visible) toggle(new RealmScene.Frame(site,0,List.of(),java.util.Set.of()),true);
    }

    private boolean clear(RealmScene.Frame frame, BlockPos at) {
        var world = frame.site().level();
        if (!world.isLoaded(at) || world.getBlockEntity(at) != null) return false;
        var occupied = new AABB(at).expandTowards(0,.1,0);
        for (var m : frame.members()) if (occupied.intersects(m.player().getBoundingBox())) return false;
        return world.getEntitiesOfClass(Entity.class, occupied).isEmpty();
    }

    boolean toggle(RealmScene.Frame frame, boolean show) {
        if (visible == show) return true;
        var world = frame.site().level();
        var air = Blocks.AIR.defaultBlockState();
        var surface = new TerrainPatch.Surface<BlockPos, BlockState>() {
            public BlockState read(BlockPos at) { return world.getBlockState(at); }
            public void set(BlockPos at, BlockState state) { world.setBlockAndUpdate(at, state); }
        };
        var patch = new TerrainPatch<>(cells, show ? air : tile, show ? tile : air,
                surface, at -> clear(frame, at));
        var result = patch.install();
        if (result == TerrainPatch.Result.QUARANTINED) throw new IllegalStateException("Unrecoverable span");
        if (result != TerrainPatch.Result.APPLIED) return false;
        visible = show;
        return true;
    }
}
