package com.myriad.character.skills.qinuo;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.world.phys.Vec3;

/** Presentation follows the owning body for escort only. Hit tests always use Drone.pos. */
public final class OrbitPose {
    public static final int NEAR_QUADS=1536;
    private OrbitPose() {}

    /** Keep a distant operator visible, but never render the inside of our own head or gear. */
    public static boolean renderOperator(net.minecraft.world.phys.AABB body, Vec3 camera) {
        return !body.inflate(.16).contains(camera);
    }

    public static Vec3 shoulder(Vec3 eye,float yaw,int side) {
        Vec3 f=Vec3.directionFromRotation(0,yaw);
        double offset=side==0?.84:-.84;
        return eye.add(f.z*offset,.26,-f.x*offset);
    }

    public static boolean drone(AbilityVfxPayload p) {
        return p.theme()==17 && p.kind()==AbilityVfxGeometry.PILLAR && p.variant()==3
                && (p.angle()==0 || p.angle()==1);
    }

    /** Server-authorized detached gun, fortress core or fired projectile. Never follow a hidden shoulder. */
    public static boolean independent(AbilityVfxPayload p) {
        return p.theme() == 17 && p.anchor() < 0 && !p.personal()
                && (drone(p) && (p.radius() == .72f || p.radius() == .52f)
                || p.variant() == 7 && p.kind() == AbilityVfxGeometry.PILLAR && p.radius() == .85f
                || p.kind() == AbilityVfxGeometry.FLIGHT);
    }

    public static boolean same(AbilityVfxPayload a,AbilityVfxPayload b) {
        return drone(a) && drone(b) && a.owner()==b.owner() && a.angle()==b.angle();
    }

    public static AbilityVfxPayload sample(AbilityVfxPayload p,AbilityVfxPayload previous,
            Vec3 eye,float yaw,Vec3 look,float fraction) {
        Vec3 from=p.from(),dir=p.to().subtract(from);
        if (p.anchor()==p.owner()) {
            from=shoulder(eye,yaw,(int)p.angle());
            if (p.radius()<.4f) from=from.add(0,-.36,0);
            // An idle cannon follows the interpolated view. A locked cannon keeps the server aim.
            if (dir.lengthSqr()<1e-8) dir=look;
        } else if (previous!=null && previous.anchor()<0 && same(p,previous)
                && p.started()==previous.started()+1 && from.distanceToSqr(previous.from())<=4) {
            // One tick of interpolation only on a continuous deployment/return segment.
            from=previous.from().lerp(from,Math.clamp(fraction,0,1));
        }
        return new AbilityVfxPayload(p.owner(),p.anchor(),p.theme(),p.variant(),p.kind(),from,from.add(dir),
                p.radius(),p.angle(),p.life(),p.started(),p.personal(),p.instance());
    }
}
