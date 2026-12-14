package com.myriad.game.hero.shuo;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.shuo.*;
import com.myriad.combat.DamageCalc;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.CrescentInputPayload.Edge;
import com.myriad.network.payload.ShuoViewPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/** Real casts and deterministic movement acknowledgements in separate lanes. */
public final class ShuoSequenceChecks {
    private record Lane(ServerPlayer actor, LivingEntity target, Vec3 origin,List<ShuoViewPayload> cues){}
    public static void run(GameTestHelper h){
        boolean enabled=ModState.isEnabled(),training=TrainingMode.isEnabled();
        boolean mana=TrainingMode.isNoMana(),cd=TrainingMode.isNoCooldown();
        var lanes=new ArrayList<Lane>();
        ModState.setEnabled(true);TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);TrainingMode.setNoCooldown(false);
        Runnable cleanup=()->{
            for(var lane:lanes){
                AbilityRuntime.clear(lane.actor);
                ModShieldSystem.clearFor(lane.actor);
                lane.actor.discard();lane.target.discard();
            }
            ModState.setEnabled(enabled);TrainingMode.setEnabled(training);
            TrainingMode.setNoMana(mana);TrainingMode.setNoCooldown(cd);
        };
        try{
            for(int i=0;i<13;i++){
                var at=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30,90+i*8,15)));
                var cues=new ArrayList<ShuoViewPayload>();
                var p=ShuoChecks.player(h,at,cues);
                var data=PlayerDataProvider.get(p);
                for(String name:List.of(i==1?"jianqie":"cangfeng","qiaofan","nadao",
                        i==3?"duanliu":"yishan",i==2||i==11?"wusheng":"canyue"))
                    data.setSkillLevel("shuo_"+name,1);
                lanes.add(new Lane(p,ShuoChecks.target(h,at.add(0,0,i==0?5:2.5)),at,cues));
            }
            boolean[] done={false};
            for(int n=1;n<=65;n++){
                int tick=n;
                h.runAfterDelay(tick,()->{
                    if(done[0])return;
                    try {
                        for(int i=0;i<lanes.size();i++)check(h,lanes.get(i),i,tick);
                        if(tick==65){cleanup.run();h.succeed();}
                    }catch(Throwable failure){done[0]=true;cleanup.run();throw failure;}
                });
            }
        }catch(Throwable failure){cleanup.run();throw failure;}
    }

    private static void check(GameTestHelper h,Lane lane,int i,int tick){
        var p=lane.actor;var t=lane.target;var d=PlayerDataProvider.get(p);
        if(tick==2){
            switch(i){
                case 0,2,4 -> { ShuoCombat.addGauge(p,100);SkillSystem.cast(p,2); }
                case 1,9,10,11 -> SkillSystem.cast(p,1);
                case 3 -> { ShuoCombat.basic(p);SkillSystem.cast(p,2); }
                default -> SkillSystem.cast(p,3);
            }
        }
        if(i==12 && tick==9){
            ShuoCombat.sheathe(p);
        }
        if(i==12 && tick==15){
            SkillSystem.cast(p,1);
            p.setHealth(0);
        }
        if(i==12 && tick==20){
            h.assertTrue(d.getCooldown("shuo_qiaofan")==0 && d.getBuff("shuo_canyue_recast")==0
                    && ShuoBladeMarks.count(p)==0,"Death clears pending links, marks and combo state");
        }
        if(i==0){
            if(tick==11){p.setYRot(180);SkillSystem.cast(p,1);}
            if(tick==16)SkillSystem.cast(p,0);
            if(tick==34)h.assertTrue(d.getCooldown("shuo_nadao")>0&&d.getCooldown("shuo_qiaofan")>0
                    && !ShuoCombat.drawn(p)&&ShuoBladeMarks.count(p)==0,"Full Edge, Flash, sweep, Q and lock");
        }
        if((i==1||i==11)&&tick==3){
            h.assertTrue(ShuoCombat.parry(p,p.damageSources().mobAttack(t),DamageCalc.Kind.PHYSICAL),"Perfect guard");
            SkillSystem.cast(p,1);
            h.assertTrue(lane.cues.stream().anyMatch(q->q.action()==ShuoViewPayload.RIPOSTE)
                    && !ShuoCombat.drawn(p),"Successful riposte uses a dedicated closed ending");
        }
        if((i==1||i==11)&&tick==6){
            SkillSystem.cast(p,i==1?2:3);
            h.assertTrue(AbilityRuntime.moving(p)&&!AbilityRuntime.channeling(p),
                    "Pursuit skips the next windup in lane "+i);
        }
        if(i==1&&tick==14)h.assertTrue(ShuoCombat.requestSheathe(p),"Manual lock after counter and Flash");
        if(i==11&&tick==25)h.assertTrue(!ShuoCombat.drawn(p)&&t.getHealth()<800,"Counter to Silent Line resolves after lock");
        if((i==2||i==4)&&tick==10)SkillSystem.cast(p,3);
        if(i==2&&tick==19)h.assertTrue(ShuoCombat.drawn(p)&&p.position().distanceTo(lane.origin)>15
                && d.getBuff("g1_shuo_eclipse")==0,"Flash into drawn Empty Break stays drawn");
        if(i==4&&tick==33)h.assertTrue(!ShuoCombat.drawn(p)&&ShuoBladeMarks.count(p)==0
                && d.getCooldown("shuo_canyue")>0,"Flash mark resolves at Returning Moon lock");
        if(i==3){
            if(tick==9)SkillSystem.cast(p,1);
            if(tick==13)h.assertTrue(ShuoCombat.requestSheathe(p),"Reverse cut into sweep permits manual lock");
            if(tick==23)h.assertTrue(!ShuoCombat.drawn(p)&&t.getHealth()<840,"Two cuts and sweep hit before lock");
        }
        if(i==5){
            if(tick==9)ShuoCombat.basic(p);
            if(tick==13)SkillSystem.cast(p,1);
            if(tick==20)h.assertTrue(AbilityRuntime.context(p,FirstGroupSkills.node("shuo",7)).memory().until
                    ==p.level().getGameTime()+26,"Basic and W do not renew the 40 tick link");
            if(tick==22)h.assertTrue(ShuoCombat.requestSheathe(p),"Early manual lock");
            if(tick==35)h.assertTrue(!ShuoCombat.drawn(p)&&d.getBuff("shuo_canyue_recast")==0,"Lock closes the chain");
        }
        if((i==6||i==7||i==8)&&tick==10)CrescentGesture.input(p,10,Edge.PRESS);
        if(i==6&&tick==15){
            CrescentGesture.input(p,11,Edge.PRESS);
            CrescentGesture.input(p,10,Edge.HOLD);
        }
        if(i==6&&tick==16)CrescentGesture.input(p,10,Edge.TAP);
        if(i==6&&tick==23)h.assertTrue(p.position().distanceTo(lane.origin)>.5,
                "Delayed hold still belongs to the prepared cut; duplicate tap cannot undo it");
        if(i==7&&tick==15){AbilityRuntime.cancel(p);CrescentGesture.input(p,10,Edge.HOLD);}
        if(i==8&&tick==15){AbilityRuntime.clear(p);d.setCharacterId("sulan");CrescentGesture.input(p,10,Edge.HOLD);}
        if((i==7||i==8)&&tick==24)h.assertTrue(p.position().equals(lane.origin)
                && lane.cues.stream().noneMatch(q->q.action()==ShuoViewPayload.MOON_SECOND),
                "Cancel or role switch rejects a late hold");
        if((i==9||i==10)&&tick==5){
            double angle=Math.toRadians(i==9?64.99:65.01);
            t.setPos(lane.origin.add(2*Math.sin(angle),0,2*Math.cos(angle)));
            int before=ShuoCombat.gauge(p);
            boolean success=ShuoCombat.parry(p,p.damageSources().mobAttack(t),DamageCalc.Kind.PHYSICAL);
            h.assertTrue(success==(i==9),"Guard angle respects the 65 degree half-angle");
            if(success)h.assertTrue(ShuoCombat.gauge(p)==before+30,"Fourth tick is a normal parry");
        }
        // Each server motion sample already clamps its final step. Counters move the origin first.
        if(AbilityRuntime.moving(p))p.move(MoverType.SELF,p.getDeltaMovement());
        AbilityRuntime.tick(p);
    }
}
