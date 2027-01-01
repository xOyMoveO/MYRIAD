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

/** 千瞬. Only the living caster's sequence can be interrupted by control or rewind. */
public final class DelayedBoundarySkill extends KehengSkill {
    public static final double RANGE=5.5;
    private static final AbilityDamageFormula CUT=AbilityDamageFormula.spellPower(MAGIC,26,5,.13f).segment("skill.myriad.damage.keheng_cut",5);
    private static final AbilityDamageFormula LAST=AbilityDamageFormula.spellPower(MAGIC,65,10,.35f).segment("skill.myriad.damage.keheng_last",1);
    public DelayedBoundarySkill(Definition d){super(d);}
    @Override public List<AbilityDamageFormula> damageFormulas(){return List.of(CUT,LAST);}
    @Override public boolean canRelease(Cast c){return KehengBasic.pick(c.player,false)!=null;}
    @Override public void release(Cast c){
        var target=KehengBasic.pick(c.player,false);
        var eye=c.player.getEyePosition();
        c.offensiveAction();
        WeaponPosePayload.play(c.player,Move.FOLLOW,16);
        KehengState.of(c.player).cutting=true;
        sequence(c,target,eye,1);
        EngravedEchoSkill.repeat(c,eye,5*CUT.value(c)+LAST.value(c),
                (id,pos)->id.equals(target.getUUID())&&eye.distanceToSqr(pos)<49,m->sequence(c,target,eye,m));
    }
    private static void sequence(Cast c,LivingEntity t,Vec3 origin,float scale){
        boolean body=scale==1;
        var state=KehengState.of(c.player);
        int[] times={0,2,4,6,8,15};
        int[] index={0};
        java.util.function.DoublePredicate step=age->{
            var from=body?c.player.getEyePosition():origin;
            var at=t.getBoundingBox().getCenter();
            if(!SkillTargets.enemy(c.player,t)||from.distanceToSqr(at)>64||!KehengTimeFields.clear(c.player,from,at)
                    ||body&&(!state.cutting||KehengState.interrupted(c.player))){
                if(body)state.cutting=false;
                return false;
            }
            if(age+1e-6<times[index[0]])return true;
            int i=index[0]++;
            EngravedEchoSkill.hit(c,t,(i==5?LAST:CUT).value(c),scale);
            KehengVisuals.cut(c,at,at.subtract(from),i,!body);
            if(i==5&&body)state.cutting=false;
            return i<5;
        };
        if (!step.test(0))return;
        if(body)c.actionWhile(15,step);
        else c.whileActive(15,age->step.test(age));
    }
}
