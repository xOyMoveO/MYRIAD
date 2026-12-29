package com.myriad.character.skills.shuo;
import com.myriad.character.ability.*;
import java.util.List;
public final class NaDaoSkill extends AbilitySkill {
    public static final double RETREAT_RANGE = 3, CUT_RANGE = 3;
    public static final int RETREAT_TICKS = 6, RECOVERY_TICKS = 8, RETURN_TICKS = 7, SLOW_TICKS = 20, HASTE_TICKS = 30;
    public static final int SHEATHED_GAUGE_BONUS = 35;
    public static final float SLOW = .30f, HASTE = .20f, MARK_RATIO = .50f;
    private static final AbilityDamageFormula OPENING = AbilityDamageFormula.bonusPhysical(40.2f, 30f, .60f)
            .segment("skill.myriad.damage.opening_slash", 1);
    private static final AbilityDamageFormula RETURN = AbilityDamageFormula.bonusPhysical(26.8f, 20f, .70f)
            .segment("skill.myriad.damage.return_slash", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(OPENING, RETURN);
    }

    public NaDaoSkill(Definition d){super(d);}
    @Override public boolean hasOwnCastSound(){return true;}
    @Override public boolean canRelease(AbilityRuntime.Cast c){return c.data.getBuff("g1_root")==0;}
    @Override public void release(AbilityRuntime.Cast c){
        boolean exposed=ShuoCombat.drawn(c.player);
        ShuoCombat.motion(c.player,RECOVERY_TICKS);
        if(exposed){
            c.offensiveAction();
            var origin=c.player.position();var facing=c.forward(1);
            ShuoCombat.cut(c,com.myriad.network.payload.ShuoViewPayload.CUT_RIGHT,6);
            ShuoVisuals.slash(c,CUT_RANGE,90,1);
            ShuoCombat.cone(c,CUT_RANGE,90,OPENING.value(c),0);
            // The after-cut stays where the retreat began; moving out is real counterplay.
            c.actionWhile(RETURN_TICKS,age->{
                if(ShuoCombat.interrupted(c.player)){ShuoVisuals.cancel(c.player,index());return false;}
                if(age<RETURN_TICKS)return true;
                ShuoVisuals.slashAt(c,origin,facing,CUT_RANGE,90,0);
                float returnDamage=RETURN.value(c);
                var returnHits=ShuoCombat.coneAt(c,origin,facing,CUT_RANGE,90,returnDamage,0,SLOW,SLOW_TICKS);
                for(var id:returnHits)if(c.player.level().getEntity(id) instanceof net.minecraft.world.entity.LivingEntity t){
                    ShuoBladeMarks.apply(c,t,returnDamage*MARK_RATIO,0,0);
                }
                return false;
            });
        }
        var forward=c.forward(1);var side=new net.minecraft.world.phys.Vec3(forward.z,0,-forward.x);
        var input=c.player.getLastClientInput();
        int lateral=(input.left()?1:0)-(input.right()?1:0);
        boolean advance=input.forward()&&!input.backward();
        var delta=advance ? forward.scale(1.5) : forward.scale(input.backward()||lateral==0?-1:0)
                .add(side.scale(lateral)).normalize().scale(RETREAT_RANGE);
        c.actionDash(delta,RETREAT_TICKS,.2,(t,first)->{},()->{if(exposed&&!ShuoCombat.interrupted(c.player))ShuoCombat.sheathe(c.player);else if(!exposed&&!ShuoCombat.interrupted(c.player)){c.haste(HASTE,HASTE_TICKS);ShuoCombat.addGauge(c.player,SHEATHED_GAUGE_BONUS);}},false,false);
        ShuoVisuals.trackMotion(c,exposed);
    }
}
