package com.myriad.game.realm;

import com.myriad.game.ai.AiHeroPlayer;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Strong Sky City. Only the two auxiliary wind terraces change places. The two permanent
 * approaches, central shrine and single Warden are not part of either moving footprint. */
public final class SkyAwakening {
    public static final int NOTICE = 160, INTERVAL = 900;
    private final ServerLevel level;
    private final RealmTerrain terrain;
    private final List<BlockPos> north, south;
    private final TerrainPatch.Surface<BlockPos,net.minecraft.world.level.block.state.BlockState> surface;
    private final Vec3 center;
    private long next, last = -1;
    private boolean active, northOpen, warned;

    public SkyAwakening(ServerLevel level, Path root, UUID session, boolean cherry, boolean northFirst) {
        this.level = level;
        this.center = SkyEncounter.layout(cherry).center();
        northOpen = northFirst;
        north = footprint(-1);
        south = footprint(1);
        var blocks = new ArrayList<RealmTerrain.Cell>();
        for (var half : List.of(north, south)) for (var p : half)
            blocks.add(new RealmTerrain.Cell(p.getX(),p.getY(),p.getZ(),RealmTerrain.Tile.MARBLE));
        var base = BlockPos.containing(center);
        terrain = new RealmTerrain(root.resolve("sky-awakening.json"),level,session,
                cherry ? SkyGarden.FRONTLINE : SkyApproach.CF1,blocks,p -> {
                    int x=Math.abs(p.getX()-base.getX()), z=Math.abs(p.getZ()-base.getZ());
                    return z>=5 && z<=15 && (z>=11 ? x<=4 : x==1 || x==2)
                            && p.getY()==base.getY()+Math.min(3,z-5);
                });
        surface = RealmTerrain.retractable(level,session);
    }

    private List<BlockPos> footprint(int sign) {
        var result = new ArrayList<BlockPos>();
        var base = BlockPos.containing(center);
        for (int z=5;z<=15;z++) for (int x=-4;x<=4;x++)
            if (z>=11 || Math.abs(x)==1 || Math.abs(x)==2)
                result.add(base.offset(x, Math.min(3,z-5), sign*z));
        return List.copyOf(result);
    }

    public List<Vec3> pads() {
        return List.of(center.add(-2,4,-13),center.add(2,4,-13),center.add(-2,4,13),center.add(2,4,13));
    }

    public boolean install(long elapsed) throws IOException {
        if (active || !(Boolean.getBoolean("myriad.combatTests") || com.myriad.game.GameManager.isLiveRealmfall())
                || elapsed<0
                || !RealmTerrain.supports(level,BlockPos.containing(center).below())) return false;
        for (var half : List.of(north,south)) for (var p : half)
            if (!level.isLoaded(p) || !level.isEmptyBlock(p.above()) || !level.isEmptyBlock(p.above(2))) return false;
        if (terrain.install()!=TerrainPatch.Result.APPLIED) return false;
        if (!toggle(northOpen ? south : north,false)) {
            if (!restore()) throw new IOException("Reserved terrace needs recovery");
            return false;
        }
        next = elapsed+INTERVAL;
        active = true;
        return true;
    }

    private boolean toggle(List<BlockPos> half,boolean open) {
        var tile = Blocks.QUARTZ_BLOCK.defaultBlockState();
        var empty = Blocks.AIR.defaultBlockState();
        var patch = new TerrainPatch<>(half,open ? empty : tile,open ? tile : empty,surface,p ->
                level.isLoaded(p) && level.getBlockEntity(p)==null
                        && level.getEntitiesOfClass(Entity.class,new AABB(p).expandTowards(0,open ? 2.0 : .1,0)).isEmpty());
        var result = patch.install();
        if (result==TerrainPatch.Result.QUARANTINED) throw new IllegalStateException("Isolate damaged terrace");
        return result==TerrainPatch.Result.APPLIED;
    }

    public void tick(long now, List<ServerPlayer> seats) {
        if (!active || now<=last) return;
        last = now;
        // A skipped warning must never turn a delayed change into an instant drop.
        if (!warned && now>=next-NOTICE) {
            next=now+NOTICE;
            warned=true;
            for (var p : seats) if (p.level()==level && !(p instanceof AiHeroPlayer))
                p.sendSystemMessage(Component.translatable(northOpen
                        ? "realmfall.sky.south_dock" : "realmfall.sky.north_dock"), true);
        }
        if (warned && now>=next) {
            boolean swapped=false;
            var before=northOpen ? north : south;
            var after=northOpen ? south : north;
            if (toggle(after,true)) {
                if (toggle(before,false)) {
                    northOpen=!northOpen;
                    swapped=true;
                } else if (!toggle(after,false)) throw new IllegalStateException("Failed to retract unused terrace");
            }
            warned=false;
            next=now+(swapped ? INTERVAL : NOTICE+20);
        }
        if (now%10==0) for (var p : pads()) {
            if (p.z<center.z != northOpen && !warned) continue;
            level.sendParticles(p.z<center.z == northOpen ? ParticleTypes.END_ROD : ParticleTypes.WAX_ON,
                    p.x,p.y+.25,p.z,6,.5,.12,.5,.02);
        }
    }

    public boolean northOpen() { return northOpen; }
    public boolean restore() throws IOException {
        active = false;
        return terrain.restore()==TerrainPatch.Result.CLEAN;
    }
    public void releaseAfterSave() throws IOException { terrain.releaseAfterSave(); }
}
