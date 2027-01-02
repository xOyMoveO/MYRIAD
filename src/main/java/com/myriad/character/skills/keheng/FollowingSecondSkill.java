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

/** 时隙. Placement and axes stay fixed even if the caster blinks. */
public final class FollowingSecondSkill extends KehengSkill {
    public static final double RANGE=13, RADIUS=4;
    private static final AbilityDamageFormula SLIT=AbilityDamageFormula.spellPower(MAGIC,60,9,.30f).segment("skill.myriad.damage.keheng_slit",3);
    public FollowingSecondSkill(Definition d){super(d);}
    @Override public boolean needsPoint(){return true;}
    @Override public double pointRange(Cast c){return RANGE;}
    @Override public double previewRadius(Cast c){return RADIUS;}
    @Override public List<AbilityDamageFormula> damageFormulas(){return List.of(SLIT);}
    @Override public void release(Cast c){
        c.offensiveAction();
        var center=c.point.add(0,.1,0);
        var dir=c.forward(1);
        var side=new Vec3(-dir.z,0,dir.x);
        WeaponPosePayload.play(c.player,Move.CLOSE_FIELD,8);
        var eye=c.player.getEyePosition();
        place(c,center,side,eye,1);
        EngravedEchoSkill.repeat(c,c.player.position(),SLIT.value(c),
                (id,pos)->center.distanceToSqr(pos)<.81,m->place(c,center,side,eye,m));
    }
    private static boolean intersects(AABB target, Vec3 start, Vec3 end) {
        var box = target.inflate(.6, 1, .6);
        // clip only reports entering faces; a target can already cover the starting tip.
        return box.contains(start) || box.contains(end) || box.clip(start, end).isPresent();
    }
    private static void place(Cast c,Vec3 center,Vec3 side,Vec3 eye,float scale){
        KehengAudio.playAt(c.player.level(),center,"rift_set",scale<1?.28f:.52f,scale<1?1.10f:1f);
        int delay=8;
        for(double angle:new double[]{0,Math.PI/4,-Math.PI/4}){
            var line=side.yRot((float)angle).scale(RADIUS);
            var start=center.subtract(line);
            var end=center.add(line);
            KehengVisuals.rift(c,start,end,delay,false);
            c.later(delay,false,()->{
                KehengVisuals.rift(c,start,end,7,true);
                for(var t:c.player.level().getEntitiesOfClass(LivingEntity.class,new AABB(start,end).inflate(1,2,1),
                        t->SkillTargets.enemy(c.player,t)&&intersects(t.getBoundingBox(),start,end)
                                &&KehengTimeFields.clear(c.player,center,t.getBoundingBox().getCenter())))
                    if(EngravedEchoSkill.hit(c,t,SLIT.value(c),scale))
                        KehengVisuals.contact(c,t,eye,scale<1?KehengVfx.RIFT_ECHO:KehengVfx.RIFT_HIT,5);
            });
            delay+=4;
        }
    }
}
