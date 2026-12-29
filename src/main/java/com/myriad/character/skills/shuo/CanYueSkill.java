package com.myriad.character.skills.shuo;
import com.myriad.character.ability.*;
import java.util.List;
public final class CanYueSkill extends AbilitySkill {
    public static final double DRAWN_RANGE = 5, FIRST_RANGE = 4, LAST_RANGE = 4.5, CHASE_RANGE = 4, EMPOWERED_CHASE_RANGE = 5.5;
    public static final int DRAWN_WINDUP = 6, SHEATHED_WINDUP = 4, RECAST_WINDOW = 40,
            FINAL_ROOT_TICKS = 10, OPENING_SLOW_TICKS = 20, FOLLOW_TICKS = 6;
    public static final float OPENING_SLOW = .25f, EMPOWERED_THIRD_MARK_RATIO = .35f;
    private static final AbilityDamageFormula DRAWN = AbilityDamageFormula.physicalFromSpell(280, 112.5f, 1.35f, .80f)
            .segment("skill.myriad.damage.moon_final", 1);
    private static final AbilityDamageFormula FIRST_TWO = AbilityDamageFormula.physicalFromSpell(100, 46, .60f, .80f * 2 / 7)
            .segment("skill.myriad.damage.moon_first_two", 2);
    private static final AbilityDamageFormula THIRD = AbilityDamageFormula.physicalFromSpell(160, 69, .90f, .80f * 3 / 7)
            .segment("skill.myriad.damage.moon_third", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DRAWN, FIRST_TWO, THIRD);
    }

    public CanYueSkill(Definition d){super(d);}
    static void display(AbilityRuntime.Cast c, int completed, int ticks) {
        if(completed<0)c.buff("g1_shuo_moon_gold",0);
        for (int i = 0; i <= 3; i++) c.buff("g1_shuo_moon_" + i, i == completed ? ticks : 0);
    }
    @Override public void windupPose(AbilityRuntime.Cast c, boolean winding) {
        if (!winding) { CrescentGesture.cancel(c.player); ShuoCombat.discardInput(c.player); display(c, -1, 0); }
    }
    @Override public boolean hasOwnCastSound(){return true;}
    @Override public void release(AbilityRuntime.Cast c){
        ShuoCombat.discardInput(c.player);
        c.memory().count=0;c.memory().until=0;c.memory().targets.clear();c.buff(getId()+"_recast",0);
        if(ShuoCombat.drawn(c.player)){
            c.memory().tag="drawn";
            ShuoCombat.windup(c,DRAWN_WINDUP,()->{
                ShuoCombat.cut(c,com.myriad.network.payload.ShuoViewPayload.RETURNING_MOON,8);
                ShuoVisuals.slash(c,DRAWN_RANGE,140,2);
                ShuoCombat.cone(c,DRAWN_RANGE,140,DRAWN.value(c),0);
                ShuoCombat.follow(c,FOLLOW_TICKS,()->ShuoCombat.sheathe(c.player));
            });return;
        }
        c.memory().tag="sheathed";cut(c);
    }
    @Override public boolean recastAvailable(AbilityRuntime.Cast c){return (c.memory().tag.equals("sheathed")||c.memory().tag.equals("sheathed_empowered"))&&c.memory().count>0&&c.memory().count<3&&c.memory().until>c.now();}
    @Override public void recast(AbilityRuntime.Cast c){cut(c);}
    private void cut(AbilityRuntime.Cast c){
        var m=c.memory();int step=m.count++;m.until=0;c.buff(getId()+"_recast",0);
        var gesture = step > 0 ? CrescentGesture.prepare(c.player) : null;
        display(c, step, 24);
        int windup = step == 0 ? ShuoCombat.effectiveWindup(c.player, SHEATHED_WINDUP) : SHEATHED_WINDUP;
        ShuoCombat.windup(c,windup,()->{
            if(gesture==null) strike(c,step);
            else gesture.decide(c,chase->{if(chase) pursue(c,step); else strike(c,step);});
        });
    }
    private void pursue(AbilityRuntime.Cast c,int step) {
        ShuoCombat.discardInput(c.player);
        ShuoCombat.cut(c,com.myriad.network.payload.ShuoViewPayload.PURSUIT,5);
        double chaseRange = c.memory().tag.equals("sheathed_empowered") ? EMPOWERED_CHASE_RANGE : CHASE_RANGE;
        c.actionApproach(c.forward(chaseRange), 4, 1, () -> {
            if (!AbilityRuntime.controlled(c.player)) strike(c, step);
        }, () -> {
            display(c,-1,0);
            ShuoCombat.cue(c.player,com.myriad.network.payload.ShuoViewPayload.CANCEL,0);
        });
        ShuoVisuals.trackMotion(c,true);
    }
    private void strike(AbilityRuntime.Cast c,int step){
            var m=c.memory();
            var draw=ShuoCombat.drawEx(c.player,com.myriad.network.payload.ShuoViewPayload.MOON_FIRST + step,7);
            if(step==0&&draw.empowered())m.tag="sheathed_empowered";
            boolean empoweredCombo=m.tag.equals("sheathed_empowered");
            ShuoVisuals.slash(c,step==2?LAST_RANGE:FIRST_RANGE,step==2?90:110,step);
            float baseDamage=step==2?THIRD.value(c):FIRST_TWO.value(c);
            c.buff("g1_shuo_moon_gold",empoweredCombo?(step==2?6:46):0);
            var hits=ShuoCombat.coneAt(c,c.player.position(),c.forward(1),step==2?LAST_RANGE:FIRST_RANGE,step==2?90:110,
                baseDamage+draw.bonus(),0,step==0?OPENING_SLOW:0,OPENING_SLOW_TICKS);
            boolean fullMoon=false;
            for(var id:hits){
                long prior=m.targets.getOrDefault(id,0L);
                if(c.player.level().getEntity(id) instanceof net.minecraft.world.entity.LivingEntity t){
                    if(prior==(1L<<step)-1){
                        var at=t.getBoundingBox().getCenter();
                        com.myriad.network.Packets.sendToPlayer(c.player,new com.myriad.network.payload.AbilityVfxPayload(
                                c.player.getId(),t.getId(),10,step,AbilityVfxGeometry.SHIELD,at,at,0,
                                ShuoSkillVfx.CHAIN,step==2?6:40,c.wallTime(),true));
                    }
                    if(step==2&&prior==3){c.root(t,FINAL_ROOT_TICKS,false);fullMoon|=c.hero(t);}
                    if(step==2&&empoweredCombo)ShuoBladeMarks.apply(c,t,baseDamage*EMPOWERED_THIRD_MARK_RATIO,0,0);
                }
                m.targets.put(id,prior|(1L<<step));
            }
            if(fullMoon)ShuoCombat.fullMoon(c);
            display(c, step+1, step==2?6:40);
            if(step==2){m.count=0;m.targets.clear();ShuoCombat.follow(c,FOLLOW_TICKS,()->ShuoCombat.sheathe(c.player));}
            else {m.until=c.now()+RECAST_WINDOW;c.buff(getId()+"_recast",RECAST_WINDOW);long window=m.until;
                c.later(RECAST_WINDOW + 1,false,()->{if(m.until==window&&m.count>0){m.count=0;m.until=0;m.targets.clear();c.buff(getId()+"_recast",0);ShuoCombat.sheathe(c.player);}});
            }
    }
}
