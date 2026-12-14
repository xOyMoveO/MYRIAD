package com.myriad.game.hero.shuo;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.game.ModState;
import com.myriad.game.Faction;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.lane.CombatChunks;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Isolate the complete Shuo playback from other heroes' global time fields. */
public final class ShuoEclipseChecks {
    private record Duel(ServerPlayer actor, ShuoWorldVfxChecks.Observer opponent, Vec3 start) {}
    public static void run(GameTestHelper h) {
        boolean enabled=ModState.isEnabled(),training=TrainingMode.isEnabled();
        boolean mana=TrainingMode.isNoMana(),cd=TrainingMode.isNoCooldown();
        var duels=new ArrayList<Duel>();
        Runnable cleanup=()->{
            for(var duel:duels){
                var p=duel.actor;var enemy=duel.opponent.player();
                AbilityRuntime.clear(p);AbilityRuntime.clear(enemy);
                ModShieldSystem.clearFor(p);
                com.myriad.combat.effect.SilenceSystem.clearFor(enemy.getUUID());
                h.getLevel().removePlayerImmediately(enemy,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                ShuoWorldVfxChecks.cleanup(duel.opponent);p.discard();
            }
            ModState.setEnabled(enabled);TrainingMode.setEnabled(training);
            TrainingMode.setNoMana(mana);TrainingMode.setNoCooldown(cd);
        };
        try {
            ModState.setEnabled(true);TrainingMode.setEnabled(true);
            TrainingMode.setNoMana(false);TrainingMode.setNoCooldown(false);
            ShuoChecks.verify(h);
            ShuoChecks.start(h);
            for(int i=0;i<7;i++){
                var start=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(112,100+9*i,24)));
                CombatChunks.prepare(h.getLevel(),BlockPos.containing(start));
                var actor=ShuoChecks.player(h,start,new ArrayList<>());
                var data=PlayerDataProvider.get(actor);
                data.setFaction(Faction.GUARDIAN);
                for(String name:List.of("cangfeng","nadao","qiaofan",i<2?"yishan":"duanliu","canyue"))
                    data.setSkillLevel("shuo_"+name,1);
                var observer=ShuoWorldVfxChecks.observe(h,start.add(i==1?.86:0,0,2.5));
                var enemy=observer.player();
                h.getLevel().players().remove(enemy);
                var other=PlayerDataProvider.get(enemy);
                other.setCharacterId("shuo");other.setFaction(Faction.DESTRUCTION);
                other.setModMaxHealth(1000);other.setModHealthInitialized(true);
                enemy.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000);enemy.setHealth(1000);
                h.getLevel().addNewPlayer(enemy);
                duels.add(new Duel(actor,observer,start));
            }
            projectile(h,duels.get(5));
            for(int n=1;n<=90;n++){
                int age=n;
                h.runAfterDelay(n,()->{
                    try {
                        for(int i=0;i<duels.size();i++)step(h,duels.get(i),i,age-15); // wait out vanilla player spawn protection
                        if(age==90){cleanup.run();h.succeed();}
                    } catch(Throwable failure){cleanup.run();throw failure;}
                });
            }
        } catch(Throwable failure){cleanup.run();throw failure;}
    }

    private static void projectile(GameTestHelper h,Duel duel){
        var front=UUID.randomUUID();var rear=UUID.randomUUID();
        var owner=duel.opponent.player();var p=duel.actor;
        int[] destroyed={0,0};
        try{
            AbilityRuntime.registerProjectile(front,owner,p.level(),duel.start.add(0,1,2),()->destroyed[0]++);
            AbilityRuntime.registerProjectile(rear,owner,p.level(),duel.start.add(0,1,-2),()->destroyed[1]++);
            ShuoCombat.basic(p);SkillSystem.cast(p,1);
            h.assertTrue(destroyed[0]==1 && destroyed[1]==0 && !AbilityRuntime.shatterProjectile(front),
                    "Drawn W shatters a forward tracked flight once, never a rear flight");
        }finally{AbilityRuntime.untrackProjectile(front);AbilityRuntime.untrackProjectile(rear);}
    }

    private static void step(GameTestHelper h,Duel duel,int i,int age){
        var p=duel.actor;var enemy=duel.opponent.player();var data=PlayerDataProvider.get(p);
        if(age==3){
            if(i<2){SkillSystem.cast(p,2);data.setCooldown("shuo_yishan",100);}
            else if(i<4){
                ShuoCombat.addGauge(p,100);
                SkillSystem.cast(p,2);data.setCooldown("shuo_duanliu",100);
            }else if(i==4||i==6)SkillSystem.cast(p,3);
        }
        if(age==10&&i==2){
            var context=AbilityRuntime.context(enemy,FirstGroupSkills.node("shuo",6));
            context.windup(14,0,()->{});
            h.assertTrue(AbilityRuntime.channeling(enemy),"Break fixture starts a cancellable windup");
        }
        if(i==6 && age==12)p.setYRot(180);
        if(i==6 && age==21)p.setYRot(0);
        if((i==4||i==6)&&(age==12||age==21))SkillSystem.cast(p,3);
        if(i==6 && age==27)h.assertTrue(ModShieldSystem.value(p)==0,"A missed middle cut denies Full Moon");
        if(i<2&&AbilityRuntime.moving(p))
            p.move(MoverType.SELF,AbilityTargeting.clampPrediction(p.position(),duel.start.add(0,0,8),p.getDeltaMovement()));
        AbilityRuntime.tick(p);
        if(age==16 && i<2){
            h.assertTrue(enemy.getHealth()<1000,"Both straight and glancing paths hit a hero, case "+i);
            h.assertTrue(data.getCooldown("shuo_yishan")== (i==0?85:100),"Cross refund requires crossing the body, case "+i);
        }
        if(age==16 && (i==2||i==3)){
            h.assertTrue(!AbilityRuntime.channeling(enemy) && data.getCooldown("shuo_duanliu")== (i==2?75:100),
                    "Only a real interrupted windup refunds the second cut, case "+i+" cd="+data.getCooldown("shuo_duanliu"));
        }
        if(i==4 && age==27)h.assertTrue(ModShieldSystem.value(p)>0,"Three hits on one hero grant Full Moon");
        if(i==4 && age==40)h.assertTrue(ShuoCombat.gauge(p)>=30,"Full Moon returns Edge on lock");
        if(i==5 && age==34){
            AbilityRuntime.clear(p);
            data.setMana(700);
            SkillSystem.cast(p,0);
            data.setCooldown("shuo_nadao",100);
            var center=p.getBoundingBox().getCenter();
            var from=center.add(-2,0,0);var to=center.add(2,0,0);
            p.level().players().add(p);
            try{
                ShuoCombat.missedSegment(enemy,from,to,.1);
                h.assertTrue(data.getCooldown("shuo_nadao")==100,"Occupied starting box is not a graze");
                p.setPos(duel.start.add(0,0,-1));
                int gauge=ShuoCombat.gauge(p);
                ShuoCombat.missedSegment(enemy,from,to,.1);
                ShuoCombat.missedSegment(enemy,from,to,.1);
                h.assertTrue(data.getCooldown("shuo_nadao")==80 && ShuoCombat.gauge(p)==gauge+15,
                        "Only one reward on a confirmed miss across the vacated body");
            }finally{p.level().players().remove(p);}
        }
    }
}
