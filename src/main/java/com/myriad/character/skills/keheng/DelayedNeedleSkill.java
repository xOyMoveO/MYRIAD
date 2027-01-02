package com.myriad.character.skills.keheng;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.player.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;
import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** 时间剥离. Lock the sector on release, then independently sample actors and existing flights. */
public final class DelayedNeedleSkill extends KehengSkill {
    public static final double RANGE=7;
    public static final int WINDUP_TICKS=3;
    private static final AbilityDamageFormula DAMAGE=AbilityDamageFormula.spellPower(MAGIC,80,40,.55f).withScaleGrowth(.10f);
    public DelayedNeedleSkill(Definition d){super(d);}
    @Override public List<AbilityDamageFormula> damageFormulas(){return List.of(DAMAGE);}
    public static double actionRate(int rank){return (45-5*rank)/100d;}
    @Override public void windupPose(Cast c,boolean active){WeaponPosePayload.windup(c,Move.NEEDLE_READY,3,active);}
    @Override public void release(Cast c){
        var origin=c.player.getEyePosition();
        AbilityVisuals.emit(c,AbilityVfxGeometry.CHARGE,origin,origin.add(c.forward(1)),7,100,3,false);
        c.windup(WINDUP_TICKS,1,()->{
            c.offensiveAction();
            var eye=c.player.getEyePosition();
            var dir=c.forward(1);
            WeaponPosePayload.play(c.player,Move.NEEDLE,6);
            sweep(c,eye,dir,1);
            EngravedEchoSkill.repeat(c,eye,DAMAGE.value(c),(id,pos)->inside(c,eye,dir,pos.add(0,.9,0)),
                    m->sweep(c,eye,dir,m));
        });
    }
    private static boolean inside(Cast c,Vec3 eye,Vec3 dir,Vec3 at) {
        var delta=at.subtract(eye).multiply(1,0,1);
        return delta.lengthSqr()<=49 && Math.abs(at.y-eye.y)<=3
                && delta.dot(dir)>=delta.length()*Math.cos(Math.toRadians(50))
                && KehengTimeFields.clear(c.player,eye,at);
    }
    private static void sweep(Cast c,Vec3 eye,Vec3 dir,float scale){
        if(scale==1)com.myriad.character.skills.yike.RefractionPrisms.onSkillCone(c,c.player.position(),dir,RANGE,100);
        KehengAudio.playAt(c.player.level(),eye,"peel",scale<1?.34f:.62f,scale<1?1.12f:1f);
        AbilityVisuals.emit(c,AbilityVfxGeometry.ARC,eye,eye.add(dir),RANGE,100,6,false);
        for (var t:c.player.level().getEntitiesOfClass(LivingEntity.class,new AABB(eye,eye).inflate(7,3,7),
                t->SkillTargets.enemy(c.player,t)&&inside(c,eye,dir,t.getBoundingBox().getCenter()))) {
            boolean hit=EngravedEchoSkill.hit(c,t,DAMAGE.value(c),scale);
            if(scale==1) KehengTimeFields.needle(c,t,actionRate(c.rank));
            if(hit) KehengVisuals.contact(c,t,eye,KehengVfx.PEEL_HIT,5);
        }
        if(scale<1)return;
        boolean slowedFlight=false;
        for(var flight:AbilityRuntime.trackedProjectiles(c.player.level())) {
            if(SkillTargets.hostile(c.player,flight.owner())&&inside(c,eye,dir,flight.position())){
                ActionTime.apply(flight.flightId(),c.player.getUUID(),"peel",.30,c.now()+30);
                KehengVisuals.hoverRing(c,flight.position());
                if(!slowedFlight){
                    slowedFlight=true;
                    KehengAudio.playAt(c.player.level(),flight.position(),"pulse",.36f,1.15f);
                }
            }
        }
    }
}
