package com.myriad.game.realm;

import com.myriad.Myriad;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTerrain.Tile.*;
import static com.myriad.game.realm.SkyEncounter.*;
import static com.myriad.game.realm.TerrainPatch.Result.*;

/** Extra airspace of an installed trial. The closed upper court belongs to the parent patch.
 * Only a deployed fortress writes its site. Recover from known templates, never from saved cells. */
public final class SkyFortress {
    private final RealmTerrain terrain;
    private final Site site;
    private final Layout layout;

    private SkyFortress(Path root,ServerLevel level,UUID match,boolean cherry,Site site) {
        layout=SkyEncounter.layout(cherry);
        this.site=site;
        var deck=BlockPos.containing(layout.deck(site)).below();
        var cells=new ArrayList<RealmTerrain.Cell>();
        for (int x=-4;x<=4;x++) for (int z=-4;z<=4;z++) {
            int r=x*x+z*z;
            if (r>18) continue;
            var floor=deck.offset(x,0,z);
            var tile = r<=1 ? (r==0 ? GOLD_LIGHT : AMETHYST)
                    : r>=16 ? ((x+z)%2==0 ? COPPER_CHISEL : TEAL)
                    : x*z==0 ? COPPER_GOLD : (r%2==0 ? BRICK : CALCITE);
            add(cells,floor,tile);
            if (r<=8) add(cells,floor.below(),r<=1 ? AMETHYST : r<=4 ? PRISM_BRICK : TEAL);
            if (r==18) {
                add(cells,floor.above(),RIB);
                add(cells,floor.above(2),GOLD_LIGHT);
                add(cells,floor.above(3),SPIRE);
            }
        }
        add(cells,deck.below(2),PENDANT);
        terrain=new RealmTerrain(journal(root,cherry,site),level,match,
                cherry ? SkyGarden.FRONTLINE : SkyApproach.CF1,cells,p ->
                        Math.abs(p.getX()-deck.getX())<=4 && Math.abs(p.getZ()-deck.getZ())<=4
                        && p.getY()>=deck.getY()-2 && p.getY()<=deck.getY()+3);
    }

    private static Path journal(Path root,boolean cherry,Site site) {
        return root.resolve((cherry?"garden-fortress-":"sky-fortress-")+site.ordinal()+".json");
    }

    /** The parent trial keeps the child journal until its own save barrier. */
    public static boolean recover(Path root,ServerLevel level,UUID owner,boolean cherry,boolean afterSave)
            throws IOException {
        for (Site site:Site.values()) if (!Files.notExists(journal(root,cherry,site))) {
            var fort=new SkyFortress(root,level,owner,cherry,site);
            if (afterSave) fort.terrain.releaseAfterSave();
            else if (fort.terrain.restore()!=CLEAN) return false;
        }
        return true;
    }

    static SkyFortress deploy(ServerLevel level,boolean cherry,Site site) {
        Path root=level.getServer().getWorldPath(LevelResource.ROOT);
        try {
            Path record=root.resolve(cherry?"sky-garden.json":"sky-stone.json");
            var altar=BlockPos.containing(SkyEncounter.layout(cherry).center()).below();
            var owner=RealmTerrain.owner(level,altar,record);
            if (owner==null) return null;
            var fort=new SkyFortress(root,level,owner,cherry,site);
            return fort.terrain.install()==APPLIED ? fort : null;
        } catch (IOException failure) {
            Myriad.LOGGER.error("Fortress could not deploy. Keep the arena journal for recovery.",failure);
            return null;
        }
    }

    boolean restore() {
        try {
            return terrain.restore()==CLEAN;
        } catch (IOException failure) {
            Myriad.LOGGER.error("Fortress needs recovery",failure);
            return false;
        }
    }

    /** Never move a ground player who happens to be under the platform. */
    boolean onDeck(ServerPlayer p) {
        var delta=p.position().subtract(layout.deck(site));
        return delta.y>=-.5 && delta.y<7 && delta.horizontalDistanceSqr()<=36;
    }

    boolean descend(ServerPlayer p) { return land(p,layout.site(site)); }
    boolean ascend(ServerPlayer p) { return land(p,layout.deck(site).add(2,0,0)); }

    static boolean land(ServerPlayer p,Vec3 center) {
        ServerLevel level=p.level();
        for (int radius=0;radius<=2;radius++) for (int x=-radius;x<=radius;x++) for (int z=-radius;z<=radius;z++) {
            if (Math.max(Math.abs(x),Math.abs(z))!=radius) continue;
            var at=center.add(x,0,z);
            var pos=BlockPos.containing(at);
            var box=p.getBoundingBox().move(at.subtract(p.position()));
            if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)
                    || center.y>85 && !RealmTerrain.supports(level,pos.below())
                    || !level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),net.minecraft.core.Direction.UP)
                    || !level.noCollision(p,box)
                    || !level.getEntitiesOfClass(ServerPlayer.class,box,q->q!=p && q.isAlive() && !q.isSpectator()).isEmpty()) continue;
            if (!p.teleportTo(level,at.x,at.y,at.z,java.util.Set.of(),p.getYRot(),p.getXRot(),true)) continue;
            p.setDeltaMovement(Vec3.ZERO);
            p.resetFallDistance();
            var sky=com.myriad.game.GameManager.skyBattle();
            if (sky!=null) sky.landed(p);
            return true;
        }
        return false;
    }

    private static void add(List<RealmTerrain.Cell> out,BlockPos p,RealmTerrain.Tile tile) {
        out.add(new RealmTerrain.Cell(p.getX(),p.getY(),p.getZ(),tile));
    }

    static boolean courtSpace(Vec3 center,BlockPos pos) {
        var offset=pos.subtract(BlockPos.containing(center));
        return Math.abs(offset.getX())<=5 && Math.abs(offset.getZ())<=5
                && offset.getY()>=-1 && offset.getY()<=6;
    }

    /** The sealed gallery cannot be used to shoot down onto either lane. */
    static List<RealmTerrain.Cell> court(Vec3 center) {
        var cells=new ArrayList<RealmTerrain.Cell>();
        var base=BlockPos.containing(center);
        for (int x=-5;x<=5;x++) for (int z=-5;z<=5;z++) {
            int r=Math.max(Math.abs(x),Math.abs(z));
            var p=base.offset(x,0,z);
            add(cells,p.below(),r==0 ? GOLD_LIGHT : r==1 ? AMETHYST : r==2 ? COPPER_CHISEL
                    : (x==0 || z==0) ? CARVED : CALCITE);
            add(cells,p.above(6),r==3 ? GOLD_LIGHT : r<=1 ? AMETHYST : (x+z)%2==0 ? COPPER_OX : TEAL);
            if (r==5) for (int y=0;y<6;y++)
                add(cells,p.above(y),y==1 || y==4 ? COPPER_GOLD
                        : (y==2 && (Math.abs(x)==2 || Math.abs(z)==2)) ? AMETHYST
                        : (x+z)%3==0 && y==3 ? GOLD_LIGHT : y==0 || y==5 ? TEAL : RIB);
            if (Math.abs(x)==3 && Math.abs(z)==3) for (int y=0;y<6;y++)
                add(cells,p.above(y),y==0 || y==5 ? COPPER_CHISEL : y==3 ? GOLD_LIGHT : RIB);
            if (r<=1) add(cells,p.above(5),r==0 ? GOLD_LIGHT : COPPER_GOLD);
        }
        return List.copyOf(cells);
    }
}
