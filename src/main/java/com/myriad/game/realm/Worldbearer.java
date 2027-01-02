package com.myriad.game.realm;

import java.util.Optional;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** WBR-CR-001. One distant model unit represents eight blocks. Authoritative volumes do not depend on LOD. */
public record Worldbearer(Vec3 anchor, Vec3 stableCity) {
    /** Isolated one-to-one east forefoot, outside both maps. The back-city threshold
     * coincides with the projected lake so entrance does not warp the participant. */
    public static final Worldbearer CROSSING=new Worldbearer(new Vec3(0,26,512),new Vec3(0,266,512));

    public static double lift(long battleTick) {
        return 2-2*Math.cos(Math.floorMod(battleTick,80)*Math.PI/40);
    }

    public AABB forefoot(long battleTick) {
        return foot(false,true).move(0,lift(battleTick),0);
    }

    public enum Detail { DISTANT, SEGMENT, LOCAL }

    /** One public pose and this viewer's own detail level. No other seat influences it. */
    public record Pose(boolean cherry,boolean bowed,int lit,Detail detail,boolean fullScale,boolean passage) {
        public Pose(boolean cherry,boolean bowed,int lit,Detail detail,boolean fullScale) {
            this(cherry,bowed,lit,detail,fullScale,false);
        }
        public Pose(boolean cherry,boolean bowed,int lit,Detail detail) {
            this(cherry,bowed,lit,detail,false);
        }
        public Pose {
            if (lit<0 || lit>6 || detail==null || passage && !fullScale) throw new IllegalArgumentException("Invalid worldbearer pose");
        }
        public int packed() { return (cherry?1:0) | (bowed?2:0) | lit<<2 | detail.ordinal()<<5 | (fullScale?128:0) | (passage?256:0); }
        public static Pose unpack(int code) {
            if (code<0 || code>511 || (code>>5&3)>=Detail.values().length) throw new IllegalArgumentException("Invalid detail");
            return new Pose((code&1)!=0,(code&2)!=0,code>>2&7,Detail.values()[code>>5&3],(code&128)!=0,(code&256)!=0);
        }
    }

    // Four local contacts project from model space. Neither hull nor display geometry
    // participates in physics. Boundary-only contact and the city above are safe.
    public AABB landing(boolean west,boolean fore) {
        var box=foot(west,fore).move(anchor.scale(-1));
        return new AABB(box.minX/32,0,box.minZ/32,box.maxX/32,box.maxY/32,box.maxZ/32).move(anchor);
    }

    public Detail detail(Vec3 observer, Detail prior) {
        double distance = hull().distanceToSqr(observer);
        int local = prior == Detail.LOCAL ? 56 : 48;
        int segment = prior == Detail.DISTANT ? 160 : 176;
        if (distance <= local*local) return Detail.LOCAL;
        return distance <= segment*segment ? Detail.SEGMENT : Detail.DISTANT;
    }

    /** Broad-phase extent only. Never treat the full body as solid. */
    public AABB hull() { return new AABB(-224,0,-640,224,408,792).move(anchor); }

    public AABB foot(boolean west, boolean fore) {
        double x = west ? -128 : 128;
        double z = fore ? -200 : 184;
        return new AABB(x-56,0,z-64,x+56,32,z+64).move(anchor);
    }

    public Vec3 projected(Vec3 inCity) {
        return anchor.add(0,240,0).add(inCity.subtract(stableCity));
    }

    public Optional<Vec3> enter(Vec3 projectedPoint) {
        Vec3 offset = projectedPoint.subtract(anchor).subtract(0,240,0);
        if (Math.abs(offset.x)<=60 && Math.abs(offset.z)<=80 && Math.abs(offset.y)<=.5)
            return Optional.of(stableCity.add(offset.x,0,offset.z));
        return Optional.empty();
    }
}
