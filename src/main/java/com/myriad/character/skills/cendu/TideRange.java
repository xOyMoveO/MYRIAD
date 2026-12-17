package com.myriad.character.skills.cendu;

import com.myriad.combat.BasicAttackAssist;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Shared camera/server contact rule. Padding allows grazes but cannot extend the physical reach. */
public final class TideRange {
    public enum Zone { SHAFT, NORMAL, TIP, PERFECT, MISS }
    public static final double NORMAL=2.5, TIP=4.0, PERFECT=4.0, PERFECT_END=6.0, REACH=7.0;
    public static final float SHAFT_SCALE=.90f, TIP_SCALE=1.15f;
    public static final double SIDE_PERFECT=4.0, SIDE_PERFECT_END=6.0;
    private static final double EPS=1e-7;
    private TideRange() {}

    public static Zone basic(double distance, boolean forced) {
        if (!Double.isFinite(distance) || distance<0 || distance>REACH+EPS) return Zone.MISS;
        if (distance>=PERFECT-EPS && distance<=PERFECT_END+EPS) return Zone.PERFECT;
        if (forced || distance>=TIP-EPS) return Zone.TIP;
        return distance>=NORMAL-EPS ? Zone.NORMAL : Zone.SHAFT;
    }

    public static Zone thrust(double distance, boolean side, boolean forced) {
        return thrust(distance, side ? SidestepThrust.STRIKE_RANGE : MeasureTide.RANGE, forced);
    }

    public static Zone thrust(double distance, double maxRange, boolean forced) {
        if (!Double.isFinite(distance) || distance<0 || distance>maxRange+EPS)
            return Zone.MISS;
        double perfectEnd = Math.max(PERFECT, maxRange - 1.0);
        if (distance>=PERFECT-EPS && distance<=perfectEnd+EPS) return Zone.PERFECT;
        if (forced || distance>=TIP-EPS) return Zone.TIP;
        return distance>=NORMAL-EPS ? Zone.NORMAL : Zone.SHAFT;
    }

    public static float scale(Zone zone) {
        return switch(zone) {
            case SHAFT -> SHAFT_SCALE;
            case NORMAL -> 1;
            case TIP, PERFECT -> TIP_SCALE;
            case MISS -> 0;
        };
    }

    public static Vec3 surface(Player p, AABB box, Vec3 from, Vec3 end, double pad) {
        Vec3 ray=end.subtract(from);
        if (ray.lengthSqr()<1e-12) return null;
        Vec3 limit=end.add(ray.normalize().scale(EPS));
        Vec3 at=box.contains(from) ? from : box.clip(from,limit).orElse(null);
        if (at==null && pad>0) {
            var expanded=box.inflate(pad);
            Vec3 graze=expanded.contains(from) ? from : expanded.clip(from,limit).orElse(null);
            if (graze!=null) at=new Vec3(Math.clamp(graze.x,box.minX,box.maxX),
                    Math.clamp(graze.y,box.minY,box.maxY),Math.clamp(graze.z,box.minZ,box.maxZ));
        }
        if (at==null || at.distanceToSqr(from)>ray.lengthSqr()+EPS*12) return null;
        return clear(p,from,at) ? at : null;
    }

    public static boolean clear(Player p,Vec3 from,Vec3 at) {
        return p.level().clip(new ClipContext(from,at,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;
    }

    public static Vec3 basicPoint(Player player,LivingEntity target) {
        Vec3 eye=player.getEyePosition(),look=player.getLookAngle().normalize(),end=eye.add(look.scale(REACH));
        var box=target.getBoundingBox();
        Vec3 point=surface(player,box,eye,end,target.getPickRadius());
        if (point!=null) return point;
        var profile=BasicAttackAssist.meleeSweepProfile(com.myriad.character.CharacterType.CENDU);
        var graze=BasicAttackAssist.meleeSweepContact(eye,look,end,false,REACH,box,profile);
        return graze!=null && clear(player,eye,graze.originalPoint()) ? graze.originalPoint() : null;
    }

    public static boolean canBasicReach(net.minecraft.server.level.ServerPlayer p, LivingEntity target) {
        Vec3 at = basicPoint(p, target), eye = p.getEyePosition();
        return at != null && SpearCombat.blocker(p, eye, at, 0) == null;
    }

    public static boolean first(net.minecraft.server.level.ServerPlayer p,LivingEntity target) {
        Vec3 at=basicPoint(p,target), eye=p.getEyePosition();
        if (at==null || SpearCombat.blocker(p,eye,at,0)!=null) return false;
        for (var other:p.level().getEntitiesOfClass(LivingEntity.class,new AABB(eye,at).inflate(.32),
                e -> e!=p && e!=target && e.isPickable() && !e.isSpectator() && e.isAlive() && !e.isInvisibleTo(p)
                        && com.myriad.combat.SkillTargets.hostile(p, e))) {
            Vec3 hit=surface(p,other.getBoundingBox(),eye,eye.add(p.getLookAngle().scale(REACH)),other.getPickRadius());
            if (hit!=null && eye.distanceToSqr(hit)<eye.distanceToSqr(at)-EPS) return false;
        }
        return true;
    }
}
