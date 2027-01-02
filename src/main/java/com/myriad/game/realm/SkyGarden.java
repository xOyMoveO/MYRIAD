package com.myriad.game.realm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTerrain.Tile.*;

/** Cherry's crab court sits southeast of mid. A rotated copy of the Cloudforge spans would miss it.
 * Keep the two last approaches separate and equal in length. Never rely on the distant scenery for support.
 */
public final class SkyGarden {
    public static final String FRONTLINE="28944c8891348900c1e58f1fe5f9ecf77601d9048c30b959d85d760c8273fe6c";
    public static final Vec3 ALTAR=feet(29,103,46);
    private static final java.util.Map<net.minecraft.server.level.ServerLevel,FerryHost> ACTIVE_FERRY=new java.util.IdentityHashMap<>();
    private final LinkedHashMap<BlockPos,RealmTerrain.Cell> blocks=new LinkedHashMap<>();

    /** Live Cherry cross-span shuttle registry, mirroring SkyCity's ferry lifecycle. */
    public static final class FerryHost {
        private final net.minecraft.server.level.ServerLevel level;
        private final SkyShuttle ferry;
        private final java.util.Map<java.util.UUID,SkyShuttle.Seat> absent=new java.util.HashMap<>();
        private boolean active;

        private FerryHost(net.minecraft.server.level.ServerLevel level, SkyShuttle ferry) {
            this.level=level;
            this.ferry=ferry;
        }

        public SkyShuttle ferry() { return ferry; }

        public boolean begin() throws java.io.IOException {
            if (active || !ferry.begin()) return false;
            ACTIVE_FERRY.put(level,this);
            active=true;
            return true;
        }

        void disconnect(net.minecraft.server.level.ServerPlayer p) {
            var seat=ferry.disconnect(p);
            if (seat!=null && p.isAlive() && !p.isSpectator() && ferry.carries(p.position()))
                absent.put(p.getUUID(),seat);
        }

        void sail(List<net.minecraft.server.level.ServerPlayer> players) {
            if (!active) return;
            for (var p:players) {
                var old=absent.remove(p.getUUID());
                if (old!=null) ferry.resume(old,p);
                if (!ferry.riding(p) && p.getDeltaMovement().y<=.08) ferry.board(p);
            }
            if (!ferry.unobstructed()) return;
            if (!ferry.step(ferry.tick()+1)) {
                active=false;
                com.myriad.Myriad.LOGGER.error("[realmfall-garden] ferry cell blocked or unauthorized, route stopped");
            }
        }

        boolean nearFerry(Vec3 feet) {
            if (!active || ferry.state()==SkyShuttle.State.CRASHED) return false;
            double d2=ferry.world(Vec3.ZERO).distanceToSqr(feet);
            return (ferry.state()==SkyShuttle.State.SAILING && d2<=72*72)
                    || (Math.abs(feet.y-103)<=3 && d2<=36);
        }

        public boolean cleanup() throws java.io.IOException {
            active=false;
            absent.clear();
            ACTIVE_FERRY.remove(level,this);
            return ferry.cleanup()==TerrainPatch.Result.CLEAN;
        }

        public void releaseAfterSave() throws java.io.IOException {
            if (active) throw new java.io.IOException("Garden ferry still active");
            ferry.releaseAfterSave();
        }
    }

    public static FerryHost createFerry(java.nio.file.Path root, net.minecraft.server.level.ServerLevel level,
                                        java.util.UUID match) {
        return new FerryHost(level, SkyShuttle.gardenFerry(root, level, match));
    }

    public static FerryHost activeFerry(net.minecraft.server.level.ServerLevel level) {
        return ACTIVE_FERRY.get(level);
    }

    public SkyGarden() {
        for (int s:new int[]{-1,1}) {
            garden(s);
            var path=route(s);
            for (int j=3;j<path.size();j++) bridge(path.get(j-1),path.get(j));
            campDecks(s);
        }
        // Open both Z=32..36 ferry dock entries (west span X=-6, east span X=35) for the Cherry shuttle.
        for (int z=32;z<=36;z++) for (int y=102;y<=104;y++) {
            blocks.remove(new BlockPos(-6,y,z));
            blocks.remove(new BlockPos(35,y,z));
        }
        // The long western leg runs parallel to the Guardian tower. Shade that face only.
        for (int z=10;z<=44;z++) {
            at(-10,102,z,TEAL);
            at(-10,103,z,TRIM);
            if (z%10!=0) {
                at(-10,104,z,z%5==1?LIGHT:RIB);
                at(-10,105,z,TEAL);
                at(-10,106,z,INLAY);
            }
        }
        court();
        for (var c:SkyFortress.court(SkyEncounter.layout(true).court())) blocks.put(c.pos(),c);
    }

    private static Vec3 feet(int x,int y,int z) { return new Vec3(x+.5,y,z+.5); }

    public static List<Vec3> route(int s) {
        if (Math.abs(s)!=1) throw new IllegalArgumentException("Unknown garden");
        var path=new ArrayList<>(List.of(feet(s*12,81,s*12),feet(s*30,95,s*12),
                feet(s*30,103,0),feet(s*8,103,0)));
        if (s<0) path.add(feet(-8,103,46));
        else path.addAll(List.of(feet(8,103,26),feet(37,103,26),feet(37,103,46)));
        path.add(ALTAR);
        return List.copyOf(path);
    }

    public static Vec3 campPad(int side, int slot) {
        if (Math.abs(side) != 1 || slot < 0 || slot > 2) throw new IllegalArgumentException("Unknown garden camp pad");
        return switch (slot) {
            case 0 -> feet(side * 25, 103, 5);
            case 1 -> feet(side * 15, 103, 5);
            default -> feet(side * 21, 103, -5);
        };
    }

    public List<RealmTerrain.Cell> cells() { return List.copyOf(blocks.values()); }
    public static boolean authorized(BlockPos pos) {
        if (SkyFortress.courtSpace(SkyEncounter.layout(true).court(),pos)) return true;
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        if (y<81 || y>110) return false;
        if (y>=102) return x>=-33 && x<=40 && z>=-8 && z<=54;
        if (y>=99 && Math.abs(x-29)<=7 && Math.abs(z-46)<=7) return true;
        int side=Integer.signum(x);
        int u=x*side,v=z*side;
        return u>=13 && u<=26 && Math.abs(v-12)<=1 && y==u+68
                || u>=27 && u<=33 && v>=9 && v<=15 && y>=91
                || u>=29 && u<=31 && v>=1 && v<=8 && y==103-v;
    }

    private void at(int x,int y,int z,RealmTerrain.Tile tile) {
        var cell=new RealmTerrain.Cell(x,y,z,tile);
        blocks.put(cell.pos(),cell);
    }

    private void garden(int s) {
        for (int i=1;i<=14;i++) for (int d=-1;d<=1;d++)
            at(s*(12+i),80+i,s*12+d,s>0?EAST:WEST);
        for (int a=-3;a<=3;a++) for (int b=-3;b<=3;b++) {
            int x=s*(30+a),z=s*(12+b);
            int r=Math.abs(a)+Math.abs(b);
            at(x,94,z,r==6 ? LIGHT : r==3 ? INLAY : a*b==0 ? CARVED : TRIM);
            if (r<=2) at(x,93,z,TEAL);
            if (r<=1) at(x,92,z,INLAY);
            if (r==0) at(x,91,z,LIGHT);
            if (a==3 || b==3 && a!=-3) {
                at(x,95,z,RIB);
                if (r==6) at(x,96,z,LIGHT);
            }
        }
        for (int i=1;i<=8;i++) for (int d=-1;d<=1;d++)
            at(s*30+d,94+i,s*(9-i),s>0?NORTH:SOUTH);
    }

    private void bridge(Vec3 from,Vec3 to) {
        int dx=Double.compare(to.x,from.x),dz=Double.compare(to.z,from.z);
        int distance=(int)from.distanceTo(to);
        for (int i=0;i<=distance;i++) {
            int x=(int)Math.floor(from.x)+i*dx,z=(int)Math.floor(from.z)+i*dz;
            for (int w=-1;w<=1;w++) {
                int bx=x+w*dz,bz=z+w*dx;
                if (Math.abs(bx)>=29 && Math.abs(bx)<=31 && bz==Integer.signum(bx)) continue;
                at(bx,102,bz,i%8==0 ? INLAY : w==0?CARVED:MARBLE);
                if (w==0 || i<3 || i>distance-3 || i%8>=5) continue;
                int ex=x+w*dz*2,ez=z+w*dx*2;
                // End the bridge rail at the circular court. A railing carried through the
                // court cuts the west ring off from melee and leaves asymmetric cover.
                if ((ex-29)*(ex-29)+(ez-46)*(ez-46)<=49) continue;
                at(ex,102,ez,TEAL);
                at(ex,103,ez,i%8==0?INLAY:TRIM);
                if (i%8==0) at(ex,104,ez,LIGHT);
            }
        }
    }

    /** Three mirrored 5x5 ecology terraces per wing, joined cleanly to the elevated Z=0 spans. */
    private void campDecks(int side) {
        int[][] centers = {{side * 25, 5, 1}, {side * 15, 5, 1}, {side * 21, -5, -1}};
        for (int[] c : centers) {
            int cx = c[0], cz = c[1], dir = c[2];
            int neckZ = dir * 2;
            for (int dx = -1; dx <= 1; dx++) {
                // Open the bridge railing at the 3-wide terrace entry so units walk across unobstructed.
                blocks.remove(new BlockPos(cx + dx, 103, neckZ));
                blocks.remove(new BlockPos(cx + dx, 104, neckZ));
                at(cx + dx, 102, neckZ, dx == 0 ? CARVED : MARBLE);
            }
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                int x = cx + dx, z = cz + dz;
                int edge = Math.max(Math.abs(dx), Math.abs(dz));
                at(x, 102, z, edge == 2 ? (Math.abs(dx) == 2 && Math.abs(dz) == 2 ? LIGHT : TEAL)
                        : dx == 0 && dz == 0 ? INLAY : TRIM);
            }
        }
    }

    private void court() {
        for (int a=-7;a<=7;a++) for (int b=-7;b<=7;b++) {
            int x=29+a,z=46+b,r=a*a+b*b;
            if (r>49) continue;
            at(x,102,z,r>=36 ? TEAL : r>=25 || r<=2 ? INLAY : a*b==0 ? RIB : TRIM);
            if (r<=25) at(x,101,z,CARVED);
            if (r<=9) at(x,100,z,TEAL);
            if (r<=2) at(x,99,z,LIGHT);
            if (Math.abs(b)>=5 && r>=36) at(x,103,z,MARBLE);
            if (Math.abs(a)==3 && Math.abs(b)==5) {
                for (int y=103;y<=108;y++) at(x,y,z,y==103 || y==108 ? INLAY : RIB);
                at(x,109,z,LIGHT);
                for (int w=-1;w<=1;w++) at(x+w,110,z,w==0 ? CARVED : TEAL);
            }
        }
    }
}
