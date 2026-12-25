package com.myriad.game.hero.jie;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.jie.JieState;
import com.myriad.game.ModState;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

public final class JieArtsChecks {
    private record Lane(ServerPlayer p, LivingEntity dummy, Vec3 origin) {}

    public static void run(GameTestHelper h) {
        boolean enabled=ModState.isEnabled(), training=TrainingMode.isEnabled();
        boolean mana=TrainingMode.isNoMana(), cd=TrainingMode.isNoCooldown();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        var lanes = new ArrayList<Lane>();
        Runnable cleanup=()->{
            for (var lane : lanes) {
                AbilityRuntime.clear(lane.p);
                lane.p.discard();
                lane.dummy.discard();
            }
            TrainingMode.setNoMana(mana);
            TrainingMode.setNoCooldown(cd);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        };
        try {
            for(int i=0;i<8;i++) {
                var at=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30,80+10*i,15)));
                var p=ShuoChecks.player(h,at,new ArrayList<>());
                var data=PlayerDataProvider.get(p);
                data.setCharacterId("jie");
                p.getAttribute(ModAttributes.PHYSICAL_ATTACK).setBaseValue(369);
                p.getAttribute(ModAttributes.MAX_MANA).setBaseValue(1076);
                for(int index:new int[]{i/4,2,3,4+(i%4)/2,6+i%2}) {
                    var skill=FirstGroupSkills.node("jie",index);
                    data.setSkillLevel(skill.getId(),skill.maxRank());
                }
                h.assertTrue(FirstGroupSkills.spentPoints(data.getSkillLevels(),true)==20,"Eight branches at 20 points");
                lanes.add(new Lane(p,ShuoChecks.target(h,at.add(0,0,i==4?4:3)),at));
            }
            boolean[] done={false};
            for(int n=1;n<=100;n++) {
                int tick=n;
                h.runAfterDelay(tick,()->{
                    if(done[0])return;
                    try {
                        for(int i=0;i<lanes.size();i++)test(h,lanes.get(i),i,tick,lanes.get(7).p);
                        if(tick==100){ done[0]=true;cleanup.run();h.succeed(); }
                    } catch(Throwable failure){done[0]=true;cleanup.run();throw failure;}
                });
            }
        } catch(Throwable failure){cleanup.run();throw failure;}
    }

    private static void test(GameTestHelper h,Lane lane,int i,int tick,ServerPlayer other) {
        var p=lane.p;
        var d=PlayerDataProvider.get(p);
        var target=lane.dummy;
        if(tick==1)SkillSystem.cast(p,i==4 || i==5 || i==6 ? 1 : 2);
        if(i==0 || i==1) {
            if(tick==9) {
                d.setBuff("g1_root",5);
                SkillSystem.cast(p,2);
            }
            if(tick==13)d.setBuff("g1_root",0);
            if(tick==14 && i==1)target.setPos(lane.origin.add(0,0,8));
            if(tick==16) SkillSystem.cast(p,2);
        }
        if(i==3 && tick==12) SkillSystem.cast(p,3);
        if(tick==10 && i==4) SkillSystem.cast(p,1);
        if(tick==20 && i==4) SkillSystem.cast(p,0);
        if(tick==11 && (i==5 || i==6))SkillSystem.cast(p,2);
        if(tick==14 && i==7) {
            d.setCooldown("jie_ruxi",200);
            AbilityRuntime.onHeroKilled(p,other);
            h.assertTrue(d.getCooldown("jie_ruxi")==200,"Silver wake has no reset");
        }
        if(tick==55 && i==0) {
            d.setCooldown("jie_gouyue",100);
            d.setCooldown("jie_ruxi",400);
            d.setCooldown("jie_gutian",1200);
            d.setMana(0);
            AbilityRuntime.onHeroKilled(p,other);
            h.assertTrue(d.getCooldown("jie_gouyue")==10 && d.getCooldown("jie_ruxi")==40
                    && d.getCooldown("jie_tanyue")==24 && d.getCooldown("jie_gutian")==1200
                    && Math.abs(d.getMana()-107.6)<.01,"Ten percent remaining, mana and unchanged ultimate");
            AbilityRuntime.onHeroKilled(p,other);
            h.assertTrue(d.getCooldown("jie_ruxi")==4 && Math.abs(d.getMana()-215.2)<.01,"Second kill compounds");
        }
        AbilityRuntime.tick(p);
        if(i==0 && tick==26) {
            loss(h,lane,510);
            h.assertTrue(d.getCooldown("jie_tanyue")==240 && d.getMana()==630,"E paid exactly once");
        }
        if(i==1 && tick==26)loss(h,lane,166);
        if(i==2 && tick==60)loss(h,lane,479.6);
        if(i==3 && tick==40) loss(h,lane,410.7);
        if(i==3 && tick==44)h.assertTrue(!target.isAlive() || target.getHealth()<=0,"E and R hit a stationary center, hp="+target.getHealth());
        if(i==4 && tick==99)loss(h,lane,409.44);
        if(i==5 && tick==22) {
            loss(h,lane,99.6);
            h.assertTrue(!JieState.outside(p) && d.getBuff("jie_crescent")>0,"E departure rewards on return");
        }
        if(i==6 && tick==25)loss(h,lane,0);
    }

    private static void loss(GameTestHelper h,Lane lane,double expected) {
        double actual=1000-lane.dummy.getHealth();
        h.assertTrue(Math.abs(actual-expected)<.15,"Expected loss "+expected+", got "+actual+" at "+lane.origin);
    }
}
