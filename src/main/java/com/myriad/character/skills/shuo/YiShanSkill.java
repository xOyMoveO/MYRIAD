package com.myriad.character.skills.shuo;
import com.myriad.character.ability.*;
import java.util.List;
public final class YiShanSkill extends AbilitySkill {
    public static final double SHEATHED_RANGE = 8, EMPOWERED_SHEATHED_RANGE = 10, DRAWN_RANGE = 6;
    public static final int WINDUP_TICKS = 6, SHEATHED_DASH_TICKS = 4, DRAWN_DASH_TICKS = 6, WOUND_DELAY = ShuoBladeMarks.MARK_DURATION_TICKS, SLOW_TICKS = 40;
    public static final float CROSS_REFUND=.15f;
    public static final float WOUND_SLOW = .35f, DRAWN_SLOW = .25f, EMPOWERED_WOUND_SCALE = 1.375f;
    private static final AbilityDamageFormula TAILWIND = AbilityDamageFormula.physicalFromSpell(65, 20.25f, .55f, .50f)
            .segment("skill.myriad.damage.tailwind", 1);
    private static final AbilityDamageFormula DASH = AbilityDamageFormula.bonusPhysical(71.4f, 15f, .50f)
            .segment("skill.myriad.damage.dash_hit", 1);
    private static final AbilityDamageFormula WOUND = AbilityDamageFormula.bonusPhysical(47.6f, 10f, .50f)
            .segment("skill.myriad.damage.wound", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(TAILWIND, DASH, WOUND);
    }

    public YiShanSkill(Definition d){super(d);}
    @Override public boolean hasOwnCastSound(){return true;}
    @Override public boolean canRelease(AbilityRuntime.Cast c){return c.data.getBuff("g1_root")==0;}
    @Override public void release(AbilityRuntime.Cast c){
        if(ShuoCombat.drawn(c.player)){
            c.offensiveAction();
            ShuoCombat.cut(c,com.myriad.network.payload.ShuoViewPayload.FLASH,7);
            float amount=TAILWIND.value(c);
            c.actionDash(c.forward(DRAWN_RANGE),DRAWN_DASH_TICKS,1.0,(t,first)->{if(ShuoCombat.physicalHit(c,t,amount)){ShuoVisuals.hit(c,t);c.slow(t,DRAWN_SLOW,SLOW_TICKS);ShuoBladeMarks.extend(c.player,t.getUUID(),true);}},()->{},false,false);
            ShuoVisuals.trackMotion(c,true);
            return;
        }
        int windup=ShuoCombat.effectiveWindup(c.player,WINDUP_TICKS);
        ShuoCombat.windup(c,windup,()->{
            float opening=DASH.value(c);
            var draw=ShuoCombat.drawEx(c.player,com.myriad.network.payload.ShuoViewPayload.FLASH,9);
            double range=draw.empowered()?EMPOWERED_SHEATHED_RANGE:SHEATHED_RANGE;
            float wound=WOUND.value(c)*(draw.empowered()?EMPOWERED_WOUND_SCALE:1.0f);
            var origin=c.player.position();
            var axis=c.forward(1);
            var crossings=new java.util.ArrayList<net.minecraft.world.phys.Vec3>();
            c.actionDash(c.forward(range),SHEATHED_DASH_TICKS,1.1,(t,first)->{
                if(ShuoCombat.physicalHit(c,t,opening+draw.bonus())){
                    ShuoVisuals.hit(c,t);
                    if(c.hero(t)&&t.getBoundingBox().getCenter().subtract(origin).dot(axis)>0)
                        crossings.add(t.getBoundingBox().getCenter());
                    ShuoBladeMarks.apply(c,t,wound,WOUND_SLOW,SLOW_TICKS);
                }
            },()->{
                if(!ShuoCombat.interrupted(c.player)&&crossings.stream().anyMatch(point->{
                    var end=c.player.position();
                    return end.subtract(point).dot(axis)>0 && net.minecraft.world.phys.AABB.ofSize(point,.7,2,.7)
                            .clip(origin.add(0,.9,0),end.add(0,.9,0)).isPresent();
                })){
                    ShuoCombat.refund(c.player,getId(),CROSS_REFUND);
                    ShuoVisuals.body(c.player,index(),ShuoSkillVfx.EMPOWER,6);
                }
            },false,false);
            ShuoVisuals.trackMotion(c,false);
        });
    }
}
