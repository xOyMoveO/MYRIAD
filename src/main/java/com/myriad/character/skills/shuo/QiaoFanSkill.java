package com.myriad.character.skills.shuo;
import com.myriad.character.ability.*;
import java.util.List;
public final class QiaoFanSkill extends AbilitySkill {
    public static final double DRAWN_RANGE = 3.5, COUNTER_RANGE = 4;
    public static final int COUNTER_SHIELD_TICKS = 60, COUNTER_STUN_TICKS = 16, DRAWN_SLOW_TICKS = 20;
    public static final float DRAWN_SLOW = .30f;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.BONUS_PHYSICAL,
            57.5f, 12.5f, .40f);

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }

    private static final AbilityDamageFormula SWEEP = AbilityDamageFormula.physicalFromSpell(65, 22.5f, .45f, .50f)
            .segment("skill.myriad.damage.flowing_cut", 1);
    private static final AbilityDamageFormula COUNTER = AbilityDamageFormula.physicalFromSpell(50, 18.75f, .40f, .50f)
            .segment("skill.myriad.damage.riposte", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(SWEEP, COUNTER);
    }

    public QiaoFanSkill(Definition d){super(d);}
    @Override public boolean hasOwnCastSound(){return true;}
    @Override public void release(AbilityRuntime.Cast c){
        c.memory().until=0;c.buff(getId()+"_recast",0);
        if(!ShuoCombat.drawn(c.player)){ShuoCombat.guard(c);return;}
        c.offensiveAction();
        ShuoCombat.cut(c,com.myriad.network.payload.ShuoViewPayload.CUT_RIGHT,7);
        ShuoVisuals.slash(c,DRAWN_RANGE,120,1);
        var hits=ShuoCombat.coneAt(c,c.player.position(),c.forward(1),DRAWN_RANGE,120,SWEEP.value(c),0,DRAWN_SLOW,DRAWN_SLOW_TICKS);
        for(var id:hits) ShuoBladeMarks.extend(c.player,id,false);
        var center=c.player.position().add(0,1,0);
        for(var flight:AbilityRuntime.trackedProjectiles(c.player.level())){
            if(!(flight.owner() instanceof net.minecraft.world.entity.LivingEntity source)||!c.enemy(source))continue;
            var delta=flight.position().subtract(center);
            if(Math.abs(delta.y)>1 || delta.lengthSqr()>DRAWN_RANGE*DRAWN_RANGE ||
                    delta.multiply(1,0,1).normalize().dot(c.forward(1))<.5)continue;
            if(c.player.level().clip(new net.minecraft.world.level.ClipContext(center,flight.position(),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,c.player))
                    .getType()!=net.minecraft.world.phys.HitResult.Type.MISS)continue;
            if(AbilityRuntime.shatterProjectile(flight.flightId())){
                ShuoAudio.play(c.player,"break_arrow");
                var at=flight.position();
                ShuoVisuals.send(c.player,ShuoVisuals.recipe(c.player.getId(),-1,index(),ShuoSkillVfx.SHATTER,
                        at,at.add(c.forward(1)),.5f,5,c.wallTime()));
            }
        }
    }
    @Override public boolean recastAvailable(AbilityRuntime.Cast c){return c.memory().until>c.now();}
    @Override public void recast(AbilityRuntime.Cast c){
        c.memory().until=0;c.buff(getId()+"_recast",0);
        c.offensiveAction();
        var facing=c.forward(1);
        double step=0;
        for(int i=1;i<=15;i++){
            var delta=facing.scale(i*.1);
            if(!AbilityTargeting.clearSweep(c.player,delta)||!c.player.level().getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class,c.player.getBoundingBox().move(delta).inflate(.38,0,.38),c::enemy).isEmpty())break;
            step=i*.1;
        }
        if(step>0){
            var end=c.player.position().add(facing.scale(step));
            c.player.connection.teleport(end.x,end.y,end.z,c.player.getYRot(),c.player.getXRot());
        }
        ShuoVisuals.slash(c,COUNTER_RANGE-step,80,0);
        var hits=ShuoCombat.coneAt(c,c.player.position(),facing,COUNTER_RANGE-step,80,COUNTER.value(c)*(ShuoCombat.perfect(c.player)?ShuoCombat.PERFECT_DAMAGE:1),COUNTER_STUN_TICKS,0,0);
        boolean landed=!hits.isEmpty();
        // A successful defence must still land its counter; empty counters grant no shield and leave blade drawn.
        if(landed)c.shield(c.player,SHIELD.value(c),COUNTER_SHIELD_TICKS);
        ShuoCombat.completeCounter(c.player,com.myriad.network.payload.ShuoViewPayload.CUT_LEFT,7,landed);
    }
}
