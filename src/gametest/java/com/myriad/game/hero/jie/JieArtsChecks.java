package com.myriad.game.hero.jie;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.jie.JieState;
import com.myriad.character.skills.jie.JieBlade;
import com.myriad.game.hero.shuo.ShuoChecks;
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
        com.myriad.client.firstperson.JieMotionChecks.verify(h);
        var training = new JieTrainingScope();
        var lanes = new ArrayList<Lane>();
        Runnable cleanup=()->{
            for (var lane : lanes) {
                AbilityRuntime.clear(lane.p);
                lane.p.discard();
                lane.dummy.discard();
            }
            training.close();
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
                p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,
                        com.myriad.registry.ModItems.QUEYUE.get().getDefaultInstance());
                h.assertTrue(FirstGroupSkills.spentPoints(data.getSkillLevels(),true)==20,"Eight branches at 20 points");
                lanes.add(new Lane(p,ShuoChecks.target(h,at.add(0,0,i==4?4:3)),at));
            }
            var whiff = lanes.getFirst().p;
            whiff.setYRot(180);
            JieBlade.swing(whiff);
            h.assertTrue(!whiff.isSwinging() && JieBlade.remaining(whiff) == 0,
                    "An empty scythe arc neither swings nor starts recovery");
            whiff.setYRot(0);
            JieBlade.swing(whiff);
            h.assertTrue(lanes.getFirst().dummy.getHealth() < 1000 && JieBlade.remaining(whiff) == JieBlade.total(whiff)
                    && PlayerDataProvider.get(whiff).getBuff("jie_third") == 0,
                    "Immediately turning back lands the first cut, not the second");
            lanes.getFirst().dummy.setHealth(1000);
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
            if(tick==14 && i==0) {
                loss(h,lane,346);
                target.setHealth(1000);
            }
            if(tick==14 && i==1)target.setPos(lane.origin.add(0,0,8));
            if(tick==16) SkillSystem.cast(p,2);
        }
        if(i==3 && tick==7) JieBlade.swing(p);
        if(i==2 && tick==7) JieBlade.swing(p);
        if(i==3 && tick==12) SkillSystem.cast(p,3);
        if(tick==10 && i==4) SkillSystem.cast(p,1);
        if(tick==20 && i==4) SkillSystem.cast(p,0);
        if(tick==11 && (i==5 || i==6))SkillSystem.cast(p,2);
        if(i==6 && tick==26) JieBlade.swing(p);
        if(tick==14 && i==7) {
            d.setCooldown("jie_ruxi",200);
            AbilityRuntime.onHeroKilled(p,other);
            h.assertTrue(d.getCooldown("jie_ruxi")==200,"Silver wake has no reset");
        }
        if(i==7 && tick==20) SkillSystem.cast(p,0);
        if(i==7 && tick==26) {
            h.assertTrue(d.getBuff("jie_hook_recast")>0,"MoonHook pins Moon Wedge recast");
            JieBlade.swing(p);
            SkillSystem.cast(p,0);
        }
        if(i==7 && tick==28) {
            h.assertTrue(d.getBuff("jie_hook_recast")==0 && d.getCooldown("jie_gouyue")==140
                    && com.myriad.combat.BasicAttackSystem.cooldownRemaining(p)==0,
                    "MoonHook Stage 2 backstab refreshes basic attack and starts Q cooldown");
            loss(h,lane,960.0);
        }
        // Two independent recast paths: a reserved W exit cannot be stolen, and an
        // accepted Q2 must survive the 8-tick exit even at the end of its mark.
        if (i == 1 || i == 2) {
            if (tick == 32) {
                target.setHealth(1000);
                target.setPos(p.position().add(0,0,3));
                p.setYRot(0);
                p.setXRot(0);
                d.setMana(700);
                SkillSystem.cast(p,0);
            }
            if (tick == 40) {
                h.assertTrue(d.getBuff("jie_hook_recast") > 0, "Q1 prepared before W");
                SkillSystem.cast(p,1);
            }
            if (tick == 53 && i == 2) {
                d.setCooldown("jie_hengguan",0);
                SkillSystem.cast(p,2);
            }
            if (tick == 55 && i == 2) SkillSystem.cast(p,0);
            if (tick == 64 && i == 2) {
                h.assertTrue(d.getBuff("jie_barrier_wave") > 0 && !JieState.outside(p)
                        && d.getBuff("jie_hook_recast") > 0, "Q2 preserves reserved W to E exit");
            }
            if ((tick == 81 || tick == 84) && i == 1) SkillSystem.cast(p,0);
            if (tick == 91 && i == 1) {
                h.assertTrue(!JieState.outside(p) && p.distanceTo(target) < 1.9
                        && d.getCooldown("jie_gouyue") > 0, "Late Q2 survives exit and cannot restart it");
            }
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
            loss(h,lane,728);
            h.assertTrue(d.getCooldown("jie_tanyue")==240 && d.getMana()==630,"E paid exactly once");
        }
        if(i==1 && tick==26)loss(h,lane,346);
        if(i==2 && tick==16) {
            loss(h,lane,342.0);
            h.assertTrue(d.getBuff("jie_barrier_wave")>0,"RiftBarrier wave stance active");
            var asMod = p.getAttribute(ModAttributes.ATTACK_SPEED).getModifier(
                    net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad","jie_hengguan_as"));
            h.assertTrue(asMod!=null && Math.abs(asMod.amount()-0.45)<1e-6,
                    "RiftBarrier rank 7 grants +45% attack speed (15% + 5%/rank)");
        }
        if(i==3 && tick==38)h.assertTrue(!target.isAlive() || target.getHealth()<=0,"FoldHeavens 0.3s faster windup kills target by tick 38, hp="+target.getHealth());
        if(i==3 && tick==44)h.assertTrue(!target.isAlive() || target.getHealth()<=0,"E wave and R resonance kill stationary target, hp="+target.getHealth());
        if(i==4 && tick==99)loss(h,lane,493.44);
        if(i==5 && tick==22) {
            loss(h,lane,207.6);
            h.assertTrue(!JieState.outside(p) && d.getBuff("jie_crescent")>0,"E departure rewards on return");
        }
        if(i==6 && tick==25)h.assertTrue(d.getBuff("jie_barrier_wave")>0 && d.getBuff("jie_crescent")>0,"W-to-E2 grants both wave stance and empowered strike");
        if(i==6 && tick==34)loss(h,lane,444.6);
    }

    private static void loss(GameTestHelper h,Lane lane,double expected) {
        double maxHp = lane.dummy.getMaxHealth();
        double actual=maxHp-lane.dummy.getHealth();
        h.assertTrue(Math.abs(actual-expected)<.15,"Expected loss "+expected+", got "+actual+" at "+lane.origin);
    }
}
