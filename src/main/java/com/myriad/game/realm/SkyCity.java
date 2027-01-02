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
        if (x>36 || z>34 || y<88 || y>126) return false;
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
                            stairs ? bank<0 ? SOUTH : NORTH
                                    : w==0 ? (i%4==0 ? COPPER_CHISEL : CARVED)
                                    : (i%4==0 ? BRICK : CALCITE));
                    // Sculpted arched bridge ribs under the flat flank spans (away from boarding deck lip)
                    if (!stairs && i%4==0 && i<=10) {
                        b.at(x,y-1,i*bank,TEAL);
                        b.at(x-side,y-1,i*bank,side>0 ? TEAL_CORBEL_E : TEAL_CORBEL_W);
                        b.at(x+side,y-1,i*bank,side>0 ? TEAL_CORBEL_W : TEAL_CORBEL_E);
                    }
                    // Ferry boarding bay edge with warm beacon & bronze deck inlay
                    if (i>=16 && i<=20) b.at(side*28,y,i*bank,i==18 ? GOLD_LIGHT : i%2==0 ? COPPER_GOLD : COPPER_CHISEL);
                    if (i==7 || i==16 || i==20) {
                        b.at(side*32,y,i*bank,TEAL);
                        b.at(side*32,y+1,i*bank,GOLD_LIGHT);
                    }
                }
                // Tapered floating spire underside beneath each of the four sub-islands.
                int center = bank<0 ? -28 : 29;
                for (int layer=1;layer<=3;layer++) {
                    int radius=3-layer;
                    for (int i=-radius;i<=radius;i++) for (int j=-radius;j<=radius;j++) {
                        int m = Math.abs(i)+Math.abs(j);
                        if (m<=radius+1) {
                            var tile = layer==3 ? GOLD_LIGHT
                                    : layer==2 ? (m==0 ? AMETHYST : COPPER_CHISEL)
                                    : (m>=radius+1 ? TEAL : PRISM_BRICK);
                            b.at(x+i,floor-layer,center+j,tile);
                        }
                    }
                }
                b.at(x,floor-4,center,PENDANT);
                // Ornate outer parapet & slender celestial spires framing each sub-island.
                for (int w=-2; w<=2; w++) {
                    b.at(x+w,floor,center+4*bank,w==0 ? COPPER_GOLD : Math.abs(w)==2 ? COPPER_CHISEL : TEAL);
                    if (w==0) b.at(x,floor+1,center+4*bank,QUARTZ_CAP);
                    else if (Math.abs(w)==1) b.at(x+w,floor+1,center+4*bank,POST_TEAL);
                    else {
                        b.at(x+w,floor+1,center+4*bank,RIB);
                        b.at(x+w,floor+2,center+4*bank,GOLD_LIGHT);
                        b.at(x+w,floor+3,center+4*bank,SPIRE);
                    }
                }
                // Entrance pylons cleanly framing both upper stair mouths (outside the 3-wide stairs).
                for (int ex : new int[]{26, 34}) for (int dz : new int[]{-2, 2}) {
                    b.at(side*ex,floor-1,center+dz,TEAL_SOFFIT);
                    b.at(side*ex,floor,center+dz,COPPER_CHISEL);
                    b.at(side*ex,floor+1,center+dz,RIB);
                    b.at(side*ex,floor+2,center+dz,GOLD_LIGHT);
                    b.at(side*ex,floor+3,center+dz,SPIRE);
                }
            }
            // The turn at each end shields both outer towers from direct shots down the lane.
            // Sculpted colonnade facade keeps identical solid occlusion with layered architectural relief.
            for (int z=-21;z<=21;z++) {
                int floor=Math.clamp(113-Math.abs(z),98,102);
                int bay=Math.abs(z);
                for (int y=floor;y<=floor+4;y++) {
                    if ((bay==7 || bay==16 || bay==20) && y<=floor+1) continue;
                    var tile = y==floor ? (bay%4==0 ? COPPER_CHISEL : TEAL)
                            : y==floor+4 ? (bay%4==0 ? GOLD_LIGHT : bay%2==0 ? COPPER_GOLD : BRICK)
                            : bay%4==0 ? RIB
                            : y==floor+2 && bay%4==2 ? CARVED
                            : y==floor+3 ? COPPER_OX : CALCITE;
                    b.at(side*32,y,z,tile);
                }
                if (bay%4==0) b.at(side*32,floor+5,z,SPIRE);
                else if (bay%4==2) b.at(side*32,floor+5,z,QUARTZ_CAP);
            }
            // Width three central skybridges; arched underside ribs and beveled shooting-window parapets.
            for (int i=10;i<=31;i++) {
                for (int w=-1;w<=1;w++) {
                    var floorTile = i%5==0 ? (w==0 ? COPPER_GOLD : COPPER_CHISEL)
                            : w==0 ? (i%2==0 ? CARVED : BRICK) : CALCITE;
                    b.at(side*i,102,w,floorTile);
                }
                if (i>=11 && i<=28) {
                    if (i%4==0) {
                        b.at(side*i,101,0,TEAL);
                        b.at(side*i,101,-1,TEAL_CORBEL_S);
                        b.at(side*i,101,1,TEAL_CORBEL_N);
                        if (i==16 || i==24) b.at(side*i,100,0,PENDANT);
                    } else if (i%2==0) {
                        b.at(side*i,101,0,QUARTZ_SOFFIT);
                    }
                }
                if (i<28) for (int bank : new int[]{-1,1}) {
                    b.at(side*i,102,bank*2,i%6==0 ? COPPER_CHISEL : TEAL);
                    // Preserve low parapet at |X|=17..19 (no Y104/finials) for Awakened relay bridge links.
                    boolean relayMouth = i>=17 && i<=19;
                    b.at(side*i,103,bank*2,i%6==0 ? (relayMouth ? BRICK : GOLD_LIGHT)
                            : i%6==3 ? CARVED : CALCITE);
                    if (i%6==0 && !relayMouth) b.at(side*i,104,bank*2,SPIRE);
                    if (i%6>=2 && i%6<=4) {
                        b.at(side*i,104,bank*2,i%6==3 ? COPPER_OX : RIB);
                        if (i%6==3) b.at(side*i,105,bank*2,QUARTZ_CAP);
                    }
                }
            }
        }
        // Central Octagonal Acropolis Temple: compass mosaic floor, tapered crystal spire underside,
        // four fluted sanctuary columns with corbelled capitals, and dual celestial astrolabe rings.
        for (int x=-9;x<=9;x++) for (int z=-9;z<=9;z++) {
            int radius=Math.max(Math.max(Math.abs(x),Math.abs(z)),(Math.abs(x)+Math.abs(z)+4)/2);
            if (radius>9) continue;
            var tile = switch (radius) {
                case 9 -> (Math.abs(x)+Math.abs(z))%2==0 ? COPPER_CHISEL : TEAL;
                case 8 -> Math.abs(x)==Math.abs(z) ? GOLD_LIGHT : COPPER_OX;
                case 4 -> PRISM_BRICK;
                case 3 -> x==0 || z==0 ? COPPER_GOLD : CARVED_SAND;
                case 2 -> AMETHYST;
                case 0 -> GOLD_LIGHT;
                default -> x==0 || z==0 ? (Math.abs(x+z)%2==0 ? CARVED : BRICK) : CALCITE;
            };
            b.at(x,102,z,tile);
            if (radius==9 && Math.abs(z)>1 && !(Math.abs(x)==4 && Math.abs(z)==8)) {
                b.at(x,103,z,Math.abs(x)%2==0 ? BRICK : CALCITE);
                b.at(x,104,z,Math.abs(x)%4==0 ? GOLD_LIGHT : Math.abs(x)%2==0 ? COPPER_CHISEL : TEAL);
                // Keep |x|<=2, |z|=9 clear above Y=104 for Awakened ceremonial causeway clearance.
                if (Math.abs(x)>2 && Math.abs(x)%4==0) b.at(x,105,z,SPIRE);
                else if (Math.abs(x)>2 && Math.abs(x)%2==0) b.at(x,105,z,QUARTZ_CAP);
            }
            if (radius<=7 && radius>=6) b.at(x,101,z,radius==7 ? TEAL : PRISM_BRICK);
            if (radius<=5 && radius>=4) b.at(x,100,z,radius==5 ? COPPER_OX : SMOOTH_SAND);
            if (radius<=3 && radius>=2) b.at(x,99,z,radius==3 ? TEAL : AMETHYST);
            if (radius<=1) b.at(x,98,z,radius==0 ? GOLD_LIGHT : COPPER_CHISEL);
        }
        b.at(0,97,0,PENDANT);
        for (int side : new int[]{-1,1}) for (int bank : new int[]{-1,1}) {
            int x=4*side,z=8*bank;
            for (int y=103;y<=113;y++) b.at(x,y,z,switch(y) {
                case 103 -> COPPER_CHISEL;
                case 104,109 -> COPPER_GOLD;
                case 110 -> CARVED;
                case 112 -> GOLD_LIGHT;
                case 113 -> TEAL_CAP;
                default -> RIB;
            });
            b.at(x,114,z,SPIRE);
            for (int w=-1;w<=1;w++) for (int v=-1;v<=1;v++) {
                if (w==0 && v==0) continue;
                boolean corner = Math.abs(w)+Math.abs(v)==2;
                b.at(x+w,110,z+v,corner ? TEAL_SOFFIT : (w<0 ? TEAL_CORBEL_E : w>0 ? TEAL_CORBEL_W
                        : v<0 ? TEAL_CORBEL_S : TEAL_CORBEL_N));
                b.at(x+w,111,z+v,corner ? COPPER_GOLD : BRICK);
                if (corner) b.at(x+w,112,z+v,QUARTZ_CAP);
            }
        }
        for (int x=-9;x<=9;x++) for (int z=-9;z<=9;z++) {
            double r=Math.hypot(x,z);
            if (r>=7.55 && r<8.55) {
                boolean diag = Math.abs(x)==Math.abs(z);
                b.at(x,123,z,diag ? GOLD_LIGHT : (Math.abs(x)+Math.abs(z))%3==0 ? AMETHYST : COPPER_GOLD);
                if (diag) b.at(x,124,z,SPIRE);
            }
            if (r>=4.5 && r<5.5) b.at(x,125,z,x*z==0 ? LIGHT : (Math.abs(x)+Math.abs(z))%2==0 ? COPPER_CHISEL : TEAL);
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

    public RealmTerrain.Step stepProgressive(int budget) {
        return masonry.stepProgressive(budget);
    }

    public boolean install() throws IOException {
        if (owned || Files.exists(root.resolve("sky-north.json")) || Files.exists(root.resolve("sky-south.json")))
            return false;
        if (masonry.install()!=APPLIED) return false;
        owned = true;
        return activate();
    }

    /** Only publish the ferries and navigation once both terrain and the arrival clock are ready. */
    boolean activate() throws IOException {
        if (!owned || active) return false;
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
