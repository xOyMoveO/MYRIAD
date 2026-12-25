package com.myriad.game.hero.jie;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.jie.JieState;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.SkillTargets;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

public final class JieDuelChecks {
    private record Arena(ServerPlayer owner,ServerPlayer target,ServerPlayer outsider,int rank,Vec3 at) {}

    private static ServerPlayer actor(GameTestHelper h,Vec3 at,Faction team) {
        CombatChunks.prepare(h.getLevel(),BlockPos.containing(at));
        var p=ShuoChecks.player(h,at,new ArrayList<>());
        var d=PlayerDataProvider.get(p);
        d.setCharacterId("jie");
        d.setFaction(team);
        FirstGroupGrowth.initialize(p,d);
        d.setMana(700);
        p.setHealth(p.getMaxHealth());
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(),p);
        return p;
    }

    public static void run(GameTestHelper h) {
        boolean enabled=ModState.isEnabled(), training=TrainingMode.isEnabled();
        boolean mana=TrainingMode.isNoMana(), cd=TrainingMode.isNoCooldown();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        var arenas=new ArrayList<Arena>();
        Runnable cleanup=()->{
            for (var a:arenas) for(var p:List.of(a.owner,a.target,a.outsider)){
                AbilityRuntime.clear(p);
                h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
                p.discard();
            }
            TrainingMode.setNoMana(mana);
            TrainingMode.setNoCooldown(cd);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        };
        try {
            for (int i=1;i<=3;i++) {
                var at=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(30,65+24*i,15)));
                var owner=actor(h,at,Faction.GUARDIAN);
                var target=actor(h,at.add(0,0,3),Faction.DESTRUCTION);
                var other=actor(h,at.add(0,0,6),Faction.GUARDIAN);
                other.setYRot(180);
                arenas.add(new Arena(owner,target,other,i,at));
                h.getLevel().addNewPlayer(target);
                var d=PlayerDataProvider.get(owner);
                d.setSkillLevel("jie_gutian",i);
                d.setSkillLevel("jie_tinggu",5);
                d.setSkillLevel("jie_ruxi",5);
                d.setCooldown("jie_ruxi",320);
                PlayerDataProvider.get(other).setSkillLevel("jie_gutian",1);
            }
            boolean[] done={false};
            for(int n=1;n<=135;n++){
                int tick=n;
                h.runAfterDelay(tick,()->{
                    if(done[0])return;
                    try {
                        for(var a:arenas) verify(h,a,tick);
                        if(tick==135){done[0]=true;cleanup.run();h.succeed();}
                    }catch(Throwable ex){done[0]=true;cleanup.run();throw ex;}
                });
            }
        }catch(Throwable ex){cleanup.run();throw ex;}
    }

    private static void verify(GameTestHelper h,Arena a,int t) {
        var p=a.owner;
        var d=PlayerDataProvider.get(p);
        int end=10+60+20*a.rank;
        if(t==1) {
            SkillSystem.cast(p,3);
            SkillSystem.cast(a.outsider,3);
        }
        if (a.rank == 1 && t == 103) {
            d.setSkillLevel("jie_gouyue",5);
            p.setYRot(0);
            p.setXRot(0);
            a.target.setPos(p.position().add(0,0,3));
            a.target.setHealth(1);
            SkillSystem.cast(p,0);
        }
        if (a.rank == 1 && t == 110) {
            h.assertTrue(d.getCooldown("jie_gouyue") == 14 && d.getBuff("jie_hook_recast") == 0,
                    "Lethal first hook banks 90% of its own cooldown, got " + d.getCooldown("jie_gouyue"));
        }
        if (a.rank == 2 && t == 112) {
            d.setSkillLevel("jie_tinggu",0);
            d.setSkillLevel("jie_liubai",5);
            d.setCooldown("jie_ruxi",0);
            a.target.setPos(p.position().add(0,0,2.3));
            SkillSystem.cast(p,1);
        }
        if (a.rank == 2 && t == 120) SkillSystem.cast(p,1);
        if (a.rank == 2 && t == 130) {
            a.target.teleportTo(p.getX(),p.getY(),p.getZ()+3.1);
        }
        if (a.rank == 2 && (t == 132 || t == 134)) {
            var id = net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad","ability_slow_jie_liubai_"+p.getUUID());
            var move = a.target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
            h.assertTrue((move.getModifier(id) != null) == (t == 134),
                    "A short blink skips the ring without consuming its next walking trigger");
            if (t == 132) a.target.setPos(p.position().add(0,0,2.3));
        }
        if(t==17)a.target.setPos(a.at.add(0,0,15));
        if(t==(a.rank==3 ? end-6 : 25)) SkillSystem.cast(p,1);
        if(a.rank!=3 && (t==30 || t==39))SkillSystem.cast(p,1);
        AbilityRuntime.tick(p);
        AbilityRuntime.tick(a.outsider);
        if(t==12) {
            h.assertTrue(JieState.isolated(p) && JieState.together(p,a.target)
                    && !JieState.together(a.outsider,a.target) && !SkillTargets.enemy(a.outsider,a.target),
                    "Isolated pair, competing caster rejected; cd="+d.getCooldown("jie_gutian")+" disconnected="+p.hasDisconnected());
            h.assertTrue(d.getMana()==560 && PlayerDataProvider.get(a.outsider).getMana()==630,"Single winner, partial refund");
            a.target.setHealth(a.target.getMaxHealth()*.34f);
            double scale=AbilityRuntime.modifyDamage(p,a.target,100,false,"jie_gouyue",true,DamageCalc.Kind.PHYSICAL);
            h.assertTrue(Math.abs(scale - 1.20*(a.rank==1?1.10:a.rank==2?1.12:1.15))<.0001,"Duel bonus and low health");
        }
        if(t==18)h.assertTrue(a.target.distanceTo(p)<10,"Boundary enforced");
        if(t==(a.rank==3 ? end-5 : 26))
            h.assertTrue(JieState.outside(p) && !JieState.together(p,a.target),"Independent W");
        if(t==42 && a.rank!=3)h.assertTrue(!JieState.outside(p) && d.getBuff("jie_crescent")>0,"One inner pass");
        if(t==end-1)h.assertTrue(JieState.isolated(p),"Full duel duration");
        if(t==end)h.assertTrue(!JieState.isolated(p) && !JieState.isolated(a.target)
                && d.getCooldown("jie_ruxi")==320 && d.getBuff("jie_master")==0 && d.getBuff("jie_crescent")>0,
                "Synchronized exit preserves original W cooldown");
    }
}
