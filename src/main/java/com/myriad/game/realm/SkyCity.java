package com.myriad.game.realm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTerrain.Tile.*;
import static com.myriad.game.realm.TerrainPatch.Result.*;

/** CF-1 construction study. Separate bridge spans and two nonintersecting moving volumes. */
public final class SkyCity {
    private static final java.util.Map<ServerLevel,SkyCity> ACTIVE=new java.util.IdentityHashMap<>();
    private final ServerLevel level;
    private final UUID match;
    private final RealmTerrain masonry;
    private final List<RealmTerrain.Cell> cells;
    private final List<SkyShuttle> ferries;
    private final List<SkyApproach> islands = new ArrayList<>();
    private final Path root;
    private final java.util.Map<UUID,ReturnSeat> absent=new java.util.HashMap<>();
    private record ReturnSeat(SkyShuttle ferry,SkyShuttle.Seat seat) {}
    private boolean active;
    private boolean owned;

    public SkyCity(Path root, ServerLevel level, UUID match) {
        this.root = root;
        this.level=level;
        this.match=match;
        var blocks = new LinkedHashMap<BlockPos,RealmTerrain.Cell>();
        for (boolean north : new boolean[]{true,false}) for (boolean west : new boolean[]{true,false}) {
            var access = new SkyApproach(north,west);
            islands.add(access);
            for (var c : access.cells()) put(blocks,c);
        }
        build(blocks);
        for (var c:SkyFortress.court(SkyEncounter.layout(false).court())) put(blocks,c);
        cells = List.copyOf(blocks.values());
        masonry = new RealmTerrain(root.resolve("sky-stone.json"),level,match,SkyApproach.CF1,cells,
                p -> islands.stream().anyMatch(a -> a.authorized(p)) || airspace(p));
        ferries = List.of(SkyShuttle.ferry(root.resolve("sky-north.json"),level,match,true),
                SkyShuttle.ferry(root.resolve("sky-south.json"),level,match,false));
    }

    private static boolean airspace(BlockPos p) {
        if (SkyFortress.courtSpace(SkyEncounter.layout(false).court(),p)) return true;
        int x = Math.abs(p.getX()), z = Math.abs(p.getZ()), y = p.getY();
        if (x>35 || z>34 || y<89 || y>126) return false;
        if (x<=27 && Math.abs(z-18)<=2 && y==98) return false;
        return (x>=25 && z>=3) || z<=3 || x<=10 && z<=10;
    }

    public static SkyCity active(ServerLevel level) { return ACTIVE.get(level); }

    void refresh() {
        for (var island:islands) for (var entry:SkyApproach.Entry.values()) island.refresh(level,entry);
    }

    /** Continuous attachments need support at every sub-block phase of the trip. */
    public static boolean canMount(ServerLevel level,Vec3 point) {
        var city=active(level);
        if (city!=null) {
            for (var ship:city.ferries)
                if (ship.owns(point)) return ship.carries(point);
        }
        var gardenFerry=SkyGarden.activeFerry(level);
        if (gardenFerry!=null && gardenFerry.ferry().owns(point)) return gardenFerry.ferry().carries(point);
        return true;
    }

    public List<RealmTerrain.Cell> cells() { return cells; }
    public List<SkyApproach> islands() { return List.copyOf(islands); }
    public List<SkyShuttle> ferries() { return ferries; }

    private static void put(LinkedHashMap<BlockPos,RealmTerrain.Cell> out, RealmTerrain.Cell c) {
        var prior = out.putIfAbsent(c.pos(),c);
        if (prior!=null && !prior.equals(c)) throw new IllegalArgumentException("Overlap " + prior + " " + c);
    }

    private static void build(LinkedHashMap<BlockPos,RealmTerrain.Cell> out) {
        class Stone {
            void at(int x,int y,int z,RealmTerrain.Tile t) { put(out,new RealmTerrain.Cell(x,y,z,t)); }
        }
        var b = new Stone();
        // The two flanks retain a level boarding bay despite the one-block difference on the ground.
        for (int side : new int[]{-1,1}) {
            int x = 30*side;
            for (int bank : new int[]{-1,1}) {
                int start = bank<0 ? 24 : 25;
                int floor = bank<0 ? 94 : 93;
                for (int i=start;i>=2;i--) {
                    boolean stairs = i>=21 || i<=14 && i>=11;
                    int y = i>=21 ? floor+start-i+1 : i>=15 ? 98 : Math.min(102,113-i);
                    for (int w=-1;w<=1;w++) b.at(x+w,y,i*bank,
                            stairs ? bank<0 ? SOUTH : NORTH : w==0 ? CARVED : TRIM);
                    if (i>=16 && i<=20) b.at(side*28,y,i*bank,i==18 ? LIGHT : INLAY);
                    if (i==7 || i==16 || i==20) {
                        b.at(side*32,y,i*bank,TEAL);
                        b.at(side*32,y+1,i*bank,LIGHT);
                    }
                }
                // Taper the underside. Leave the original ground corridor and both stair mouths open.
                int center = bank<0 ? -28 : 29;
                for (int layer=1;layer<=3;layer++) {
                    int radius=3-layer;
                    for (int i=-radius;i<=radius;i++) for (int j=-radius;j<=radius;j++) {
                        if (Math.abs(i)+Math.abs(j)<=radius+1)
                            b.at(x+i,floor-layer,center+j,layer==3 ? LIGHT : layer==2 ? INLAY : TEAL);
                    }
                }
                for (int w=-2; w<=2; w++) {
                    b.at(x+w,floor,center+4*bank,w==0 ? CARVED : TEAL);
                    if (w!=0) b.at(x+w,floor+1,center+4*bank,Math.abs(w)==2 ? INLAY : RIB);
                    if (Math.abs(w)==2) b.at(x+w,floor+2,center+4*bank,LIGHT);
                }
            }
            // The turn at each end used to give a direct shot down the lane at both outer towers.
            // Solid returns face the towers. The approach and the lateral shooting windows stay open.
            for (int z=-21;z<=21;z++) {
                int floor=Math.clamp(113-Math.abs(z),98,102);
                for (int y=floor;y<=floor+4;y++) {
                    int bay=Math.abs(z);
                    if ((bay==7 || bay==16 || bay==20) && y<=floor+1) continue;
                    b.at(side*32,y,z,y==floor ? TEAL : y==floor+4 ? (bay%4==0 ? LIGHT : INLAY)
                            : bay%4==0 ? RIB : y==floor+2 && bay%4==2 ? CARVED : TRIM);
                }
            }
            // Width three; alternating opaque parapets leave short, symmetric shooting windows.
            for (int i=10;i<=31;i++) {
                for (int w=-1;w<=1;w++) b.at(side*i,102,w,i%5==0 ? INLAY : w==0 ? CARVED : MARBLE);
                if (i<28) for (int bank : new int[]{-1,1}) {
                    b.at(side*i,102,bank*2,TEAL);
                    b.at(side*i,103,bank*2,i%6==0 ? LIGHT : TRIM);
                    if (i%6>=2 && i%6<=4) b.at(side*i,104,bank*2,RIB);
                }
            }
        }
        // Three stepped rings, open east and west gates. Solid shoulders shield the lane below.
        for (int x=-9;x<=9;x++) for (int z=-9;z<=9;z++) {
            int radius=Math.max(Math.max(Math.abs(x),Math.abs(z)),(Math.abs(x)+Math.abs(z)+4)/2);
            if (radius>9) continue;
            var tile = switch (radius) {
                case 9,4 -> TEAL;
                case 8,3 -> INLAY;
                case 2 -> CARVED;
                default -> x==0 || z==0 ? RIB : TRIM;
            };
            b.at(x,102,z,tile);
            if (radius==9 && Math.abs(z)>1 && !(Math.abs(x)==4 && Math.abs(z)==8)) {
                b.at(x,103,z,TRIM);
                b.at(x,104,z,Math.abs(x)%4==0 ? LIGHT : TEAL);
            }
            if (radius<=7 && radius>=6) b.at(x,101,z,TEAL);
            if (radius<=5 && radius>=4) b.at(x,100,z,SAND);
        }
        for (int side : new int[]{-1,1}) for (int bank : new int[]{-1,1}) {
            int x=4*side,z=8*bank;
            for (int y=103;y<=113;y++) b.at(x,y,z,switch(y) {
                case 103,109 -> INLAY;
                case 104,110 -> CARVED;
                case 112 -> LIGHT;
                case 113 -> TEAL;
                default -> RIB;
            });
            for (int w=-1;w<=1;w++) for (int v=-1;v<=1;v++) {
                if (w==0 && v==0) continue;
                b.at(x+w,110,z+v,TEAL);
                b.at(x+w,111,z+v,Math.abs(w)+Math.abs(v)==2 ? INLAY : TRIM);
            }
        }
        for (int x=-9;x<=9;x++) for (int z=-9;z<=9;z++) {
            double r=Math.hypot(x,z);
            if (r>=7.55 && r<8.55) b.at(x,123,z,Math.abs(x)==Math.abs(z) ? LIGHT : INLAY);
            if (r>=4.5 && r<5.5) b.at(x,125,z,x*z==0 ? LIGHT : TEAL);
        }
    }

    /** Start bottom-to-top progressive installation for smooth live-match arrival without single-tick stutter. */
    public boolean beginProgressive() throws IOException {
        if (owned || Files.exists(root.resolve("sky-north.json")) || Files.exists(root.resolve("sky-south.json")))
            return false;
        if (!masonry.beginProgressive()) return false;
        owned = true;
        return true;
    }

    public float buildProgress() { return masonry.progress(); }
    public BlockPos lastPlacedPos() { return masonry.lastPlacedPos(); }

    public RealmTerrain.Step stepProgressive(int budget) throws IOException {
        var step = masonry.stepProgressive(budget);
        if (step == RealmTerrain.Step.WORKING) return step;
        if (step == RealmTerrain.Step.FAILED) {
            cleanup();
            return RealmTerrain.Step.FAILED;
        }
        boolean complete = false;
        try {
            for (var ferry : ferries) {
                if (!ferry.begin()) return RealmTerrain.Step.FAILED;
            }
            refresh();
            ACTIVE.put(level, this);
            active = true;
            complete = true;
            com.myriad.game.ai.engine.AiArenaNavGrid.skyTerrainChanged(level);
            return RealmTerrain.Step.DONE;
        } finally {
            if (!complete) cleanup();
        }
    }

    public boolean install() throws IOException {
        if (owned || Files.exists(root.resolve("sky-north.json")) || Files.exists(root.resolve("sky-south.json")))
            return false;
        if (masonry.install()!=APPLIED) return false;
        owned = true;
        boolean complete = false;
        try {
            for (var ferry : ferries) {
                if (!ferry.begin()) return false;
            }
            refresh();
            ACTIVE.put(level,this);
            active = true;
            complete = true;
            com.myriad.game.ai.engine.AiArenaNavGrid.skyTerrainChanged(level);
            return true;
        } finally {
            if (!complete) cleanup();
        }
    }

    void disconnect(ServerPlayer player) {
        for (var ferry:ferries) {
            var seat=ferry.disconnect(player);
            if (seat!=null && player.isAlive() && !player.isSpectator() && ferry.carries(player.position()))
                absent.put(player.getUUID(),new ReturnSeat(ferry,seat));
        }
    }

    /** Called once for an accepted battle tick. A skipped tick must never sweep an entire route. */
    void sail(List<ServerPlayer> players) {
        if (!active) return;
        for (var p:players) {
            var old=absent.remove(p.getUUID());
            if (old!=null) old.ferry.resume(old.seat,p);
            for (var ferry:ferries) if (!ferry.riding(p) && p.getDeltaMovement().y<=.08) ferry.board(p);
        }
        for (var ferry:ferries) if (!ferry.unobstructed()) return;
        if (!advance(ferries.getFirst().tick()+1))
            com.myriad.Myriad.LOGGER.error("[realmfall-city] unauthorized or missing ferry cell, route stopped");
    }

    public SkyShuttle ferryAt(Vec3 feet) {
        if (!active) return null;
        for (var ferry : ferries) if (ferry.carries(feet)) return ferry;
        return null;
    }

    boolean nearFerry(Vec3 feet) {
        if (!active) return false;
        for (var ferry:ferries) {
            if (ferry.state()==SkyShuttle.State.CRASHED) continue;
            double d2=ferry.world(Vec3.ZERO).distanceToSqr(feet);
            if (ferry.state()==SkyShuttle.State.SAILING && d2<=72*72) return true;
            if (Math.abs(feet.y-99)<=3 && d2<=36) return true;
        }
        return false;
    }

    public boolean advance(long tick) {
        if (!active) return false;
        for (var ferry : ferries) if (!ferry.step(tick)) {
            active=false;
            return false;
        }
        return true;
    }

    public boolean cleanup() throws IOException {
        active=false;
        absent.clear();
        var owner=ACTIVE.get(level);
        if (owner!=null && owner.match.equals(match)) ACTIVE.remove(level);
        boolean clean=SkyFortress.recover(root,level,match,false,false);
        // On restart use the trusted route footprints, including a ferry interrupted mid-column.
        for (int i=ferries.size()-1;i>=0;i--) {
            var file = root.resolve(i==0 ? "sky-north.json" : "sky-south.json");
            var wreck = root.resolve(i==0 ? "sky-north-wreck.json" : "sky-south-wreck.json");
            if (!Files.notExists(file) || !Files.notExists(wreck)) clean &= ferries.get(i).cleanup()==CLEAN;
        }
        boolean restored = masonry.restore()==CLEAN && clean;
        com.myriad.game.ai.engine.AiArenaNavGrid.skyTerrainChanged(level);
        return restored;
    }

    public void releaseAfterSave() throws IOException {
        if (active) throw new IOException("Sky city still active");
        for (int i=0;i<ferries.size();i++) {
            var file = root.resolve(i==0 ? "sky-north.json" : "sky-south.json");
            var wreck = root.resolve(i==0 ? "sky-north-wreck.json" : "sky-south-wreck.json");
            if (!Files.notExists(file) || !Files.notExists(wreck)) ferries.get(i).releaseAfterSave();
        }
        SkyFortress.recover(root,level,match,false,true);
        masonry.releaseAfterSave();
        owned=false;
    }
}
