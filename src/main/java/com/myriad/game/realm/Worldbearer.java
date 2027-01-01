package com.myriad.game.realm;

import java.util.Optional;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** WBR-CR-001. One distant model unit represents eight blocks. Authoritative volumes do not depend on LOD. */
public record Worldbearer(Vec3 anchor, Vec3 stableCity) {
    public enum Detail { DISTANT, SEGMENT, LOCAL }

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
