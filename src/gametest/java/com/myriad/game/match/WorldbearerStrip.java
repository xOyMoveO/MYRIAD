package com.myriad.game.match;

import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import com.myriad.game.realm.SkyApproach;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.TerrainPatch;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import static com.myriad.game.realm.Worldbearer.CROSSING;

/** Disposable imported arenas only. No level, file or client supplies arbitrary write coordinates. */
final class WorldbearerStrip {
    private final Site site;
    private final RealmTerrain terrain;
    private final List<Cell> cells;
    private final Set<BlockPos> columns=new HashSet<>();

    WorldbearerStrip(Path root,Site site) {
        this.site=site;
        var blocks=new ArrayList<Cell>();
        for (int z=-242;z<=-233;z++) {
            for (int x=184;x<425;x++) {
                var material=z==-242 || z==-233 ? Tile.RIB : x==184 || x==272 || x==384 ? Tile.LIGHT
                        : z==-240 || z==-236 ? Tile.INLAY : Tile.TEAL;
                blocks.add(cell(x,15,z,material));
            }
            // Always inside the moving pad's vertical overlap, including maximum lift.
            for (int y=16;y<=19;y++) blocks.add(cell(183,y,z,Tile.TEAL));
        }
        for (int x=38;x<53;x++) for (int z=-40;z<=-30;z++)
            blocks.add(cell(x,239,z,x==48?Tile.INLAY:z==-40 || z==-30?Tile.LIGHT:Tile.CARVED));
        cells=List.copyOf(blocks);
        var positions=new HashSet<BlockPos>();
        for (var c:cells) {
            positions.add(c.pos());
            columns.add(new BlockPos(c.x()>>4,0,c.z()>>4));
        }
        terrain=new RealmTerrain(root.resolve("realm-crossing.json"),site.level(),site.session(),
                site.cherry()?SkyGarden.FRONTLINE:SkyApproach.CF1,cells,positions::contains);
    }

    private static Cell cell(int x,int y,int z,Tile tile) {
        var p=BlockPos.containing(CROSSING.anchor()).offset(x,y,z);
        return new Cell(p.getX(),p.getY(),p.getZ(),tile);
    }

    private void load() {
        for (var c:columns) site.level().getChunk(c.getX(),c.getZ());
    }
    int size() { return cells.size(); }
    int chunks() { return columns.size(); }

    void install() throws IOException {
        load();
        for (var c:cells) {
            if (!site.level().getWorldBorder().isWithinBounds(c.pos())
                    || !site.level().getBlockState(c.pos()).isAir())
                throw new IllegalStateException("Obstructed crossing "+c.pos()+" "+site.level().getBlockState(c.pos()));
        }
        if (terrain.install()!=TerrainPatch.Result.APPLIED) throw new IOException("Crossing reservation rejected");
    }

    void restore() throws IOException {
        load();
        if (terrain.restore()!=TerrainPatch.Result.CLEAN) throw new IOException("Crossing quarantined");
    }
    void releaseAfterSave() throws IOException {
        terrain.releaseAfterSave();
        for (var c:cells) if (!site.level().getBlockState(c.pos()).isAir() || RealmTerrain.supports(site.level(),c.pos()))
            throw new IOException("Crossing residue "+c.pos());
    }
}
