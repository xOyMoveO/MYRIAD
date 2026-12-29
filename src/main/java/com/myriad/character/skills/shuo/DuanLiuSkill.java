package com.myriad.character.skills.shuo;
import com.myriad.character.ability.*;
import java.util.List;
public final class DuanLiuSkill extends AbilitySkill {
    public static final double SHEATHED_RANGE = 7, DRAWN_RANGE = 3.5;
    public static final int WINDUP_TICKS = 9, SHEATHED_FOLLOW_TICKS = 6, EMPOWERED_FOLLOW_TICKS = 4, DRAWN_FOLLOW_TICKS = 4,
            SHEATHED_ROOT_TICKS = 8, DRAWN_ROOT_TICKS = 6, SLOW_TICKS = 20, EMPOWERED_SILENCE_TICKS = 10;
    public static final float SLOW = .35f, BREAK_REFUND=.25f, BREAK_HASTE=.15f;
    private static final AbilityDamageFormula SHEATHED = AbilityDamageFormula.physicalFromSpell(110, 27.5f, .85f, .50f);
    private static final AbilityDamageFormula DOUBLE_SLASH = AbilityDamageFormula.physicalFromSpell(45, 12.5f, .35f, .25f)
            .segment("skill.myriad.damage.double_slash", 2);
    private static final AbilityDamageFormula OPENING = SHEATHED.scaled(.60f)
            .segment("skill.myriad.damage.first_cut", 1);
    private static final AbilityDamageFormula RETURN = AbilityDamageFormula.bonusPhysical(54.2f, 11f, .80f)
            .segment("skill.myriad.damage.second_cut", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DOUBLE_SLASH, OPENING, RETURN);
    }

    public DuanLiuSkill(Definition d){super(d);}
    @Override public boolean hasOwnCastSound(){return true;}
    @Override public void release(AbilityRuntime.Cast c){
        if(ShuoCombat.drawn(c.player)){
            c.offensiveAction();
            ShuoCombat.cut(c,com.myriad.network.payload.ShuoViewPayload.CUT_LEFT,5);
            ShuoVisuals.slash(c,DRAWN_RANGE,100,0);
            var first=ShuoCombat.coneAt(c,c.player.position(),c.forward(1),DRAWN_RANGE,100,DOUBLE_SLASH.value(c),0,0,0);
            ShuoCombat.follow(c,DRAWN_FOLLOW_TICKS,()->{
                ShuoCombat.cut(c,com.myriad.network.payload.ShuoViewPayload.CUT_RIGHT,5);
                ShuoVisuals.slash(c,DRAWN_RANGE,100,1);
                var second=ShuoCombat.coneAt(c,c.player.position(),c.forward(1),DRAWN_RANGE,100,DOUBLE_SLASH.value(c),0,0,0);
                for(var id:second)if(c.player.level().getEntity(id) instanceof net.minecraft.world.entity.LivingEntity t){
                    if(first.contains(id))c.root(t,DRAWN_ROOT_TICKS,false);
                    if(ShuoBladeMarks.countOnTarget(c.player,id)>0)ShuoVisuals.contact(c.player,index(),t,.92f);
                }
            });return;
        }
        int windup=ShuoCombat.effectiveWindup(c.player,WINDUP_TICKS);
        ShuoCombat.windup(c,windup,()->{
        var draw=ShuoCombat.drawEx(c.player,com.myriad.network.payload.ShuoViewPayload.CUT_LEFT,7);
        var origin=c.player.position();var facing=c.forward(1);
        ShuoVisuals.rift(c,origin,facing,SHEATHED_RANGE,1.2);
        var first=ShuoCombat.line(c,origin,facing,SHEATHED_RANGE,1.2,OPENING.value(c)+draw.bonus());
        for(var id:first)if(c.player.level().getEntity(id) instanceof net.minecraft.world.entity.LivingEntity t){
            c.slow(t,SLOW,SLOW_TICKS);
            ShuoVisuals.impact(c.player,t,ShuoSkillVfx.HALF_MARK);
        }
        int followTicks=draw.empowered()?EMPOWERED_FOLLOW_TICKS:SHEATHED_FOLLOW_TICKS;
        ShuoCombat.follow(c,followTicks,()->{
            ShuoCombat.cut(c,com.myriad.network.payload.ShuoViewPayload.CUT_RIGHT,5);
            ShuoVisuals.rift(c,origin,facing,SHEATHED_RANGE,1.2);
            var second=ShuoCombat.line(c,origin,facing,SHEATHED_RANGE,1.2,RETURN.value(c));
            boolean broken=false;
            for(var id:second)if(first.contains(id)&&c.player.level().getEntity(id) instanceof net.minecraft.world.entity.LivingEntity t){
                ShuoVisuals.impact(c.player,t,ShuoSkillVfx.CROSS_MARK);
                c.root(t,SHEATHED_ROOT_TICKS,false);
                if(draw.empowered()){
                    if(t instanceof net.minecraft.server.level.ServerPlayer enemy && AbilityRuntime.channeling(enemy)){
                        AbilityRuntime.cancel(enemy);
                        broken |= !AbilityRuntime.channeling(enemy);
                    }
                    com.myriad.combat.effect.SilenceSystem.apply(t,EMPOWERED_SILENCE_TICKS);
                }
            }
            if(broken){
                ShuoCombat.refund(c.player,getId(),BREAK_REFUND);
                c.haste(BREAK_HASTE,40);ShuoAudio.play(c.player,"interrupt");
                ShuoVisuals.body(c.player,index(),ShuoSkillVfx.EMPOWER,7);
            }
        });
    });}
}
