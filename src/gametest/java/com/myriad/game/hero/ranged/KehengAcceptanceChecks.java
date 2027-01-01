package com.myriad.game.hero.ranged;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.skills.keheng.*;
import com.myriad.client.firstperson.KehengViewChecks;
import com.myriad.combat.*;
import com.myriad.game.ModState;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import static com.myriad.game.hero.ranged.KehengChecks.*;

public final class KehengAcceptanceChecks {
    public static void run(GameTestHelper h){
        KehengViewChecks.run(h);
        KehengVisualChecks.verify(h);
        boolean mod=ModState.isEnabled(),training=TrainingMode.isEnabled(),mana=TrainingMode.isNoMana(),cd=TrainingMode.isNoCooldown();
        ModState.setEnabled(true);TrainingMode.setEnabled(true);TrainingMode.setNoMana(false);TrainingMode.setNoCooldown(false);
        var savedGame=GameManager.snapshot();
        GameManager.create();
        GameManager.get().setServer(h.getLevel().getServer());
        var fs=new java.util.ArrayList<Fixture>();
        Runnable clean=()->{
            for(var f:fs){
                for(var p:f.players){
                    AbilityRuntime.clear(p);ModShieldSystem.clearFor(p);
                    h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
                    h.getLevel().removePlayerImmediately(p,Entity.RemovalReason.DISCARDED);
                }
                f.blocks.forEach((pos,state)->h.getLevel().setBlockAndUpdate(pos,state));
            }
            GameManager.restore(savedGame,h.getLevel().getServer());
            ModState.setEnabled(mod);TrainingMode.setEnabled(training);TrainingMode.setNoMana(mana);TrainingMode.setNoCooldown(cd);
        };
        try{
            for(int i=0;i<23;i++){
                var f=fixture(h,i);fs.add(f);
                learn(f,2,5);learn(f,3,5);learn(f,i==3||i>=21?6:7,3);
                PlayerDataProvider.get(f.p).setFaction(Faction.GUARDIAN);
                PlayerDataProvider.get(f.t).setFaction(Faction.DESTRUCTION);
                if(i==16||i==17)f.p.setPos(fs.get(15).origin.add(i-15,0,0));
                if(i>=18 && i<=20){
                    f.p.setShiftKeyDown(true);
                    for(int z=1;z<=i-17;z++)for(int y=1;y<=3;y++)wall(f,h,0,y,z);
                    SkillSystem.cast(f.p,1);
                    boolean blocked=i==20;
                    h.assertTrue(KehengState.charges(f.p)==(blocked?2:1)
                            && (!blocked || PlayerDataProvider.get(f.p).getMana()==700)
                            && f.p.position().distanceTo(f.origin)==(blocked?0:6),"Wall depth "+(i-17));
                }
                if(i==15||i==16||i<3||i==6||i==8||i==9||i==10)SkillSystem.cast(f.p,3);
                if(i==11||i==12){
                    learn(f,4,7);learn(f,0,5);
                    SkillSystem.cast(f.p,2);
                }
                if(i==13){
                    learn(f,0,5);SkillSystem.cast(f.p,0);
                    AbilityRuntime.clear(f.p);
                }
                if(i==14){
                    learn(f,0,5);SkillSystem.cast(f.p,0);
                }
                if(i==3 || i>=21)f.p.setHealth(1800);
                if(i==4){SkillSystem.cast(f.p,0);SkillSystem.cast(f.p,1);}
                if(i==5){
                    learn(f,1,5);f.p.setHealth(80);
                    DamageCalc.dealUncriticalSkillDamage(f.t,f.p,10,DamageCalc.Kind.MAGIC,0);
                    h.assertTrue(f.p.getHealth()==70&&!KehengState.hidden(f.p),"Non-lethal damage passes");
                    DamageCalc.dealUncriticalSkillDamage(f.t,f.p,100,DamageCalc.Kind.MAGIC,0);
                    h.assertTrue(f.p.getHealth()==70&&KehengState.hidden(f.p),"Lethal damage evaded without healing");
                }
                if(i==7){
                    PlayerDataProvider.get(f.p).setBuff("g1_root",20);
                    SkillSystem.cast(f.p,1);
                    h.assertTrue(KehengState.charges(f.p)==2&&PlayerDataProvider.get(f.p).getMana()==700,"Root rejects blink before payment");
                }
            }
            for(int tick=1;tick<=170;tick++){
                int age=tick;
                h.runAfterDelay(tick,()->{
                    try{
                        for(var f:fs){AbilityRuntime.tick(f.p);PlayerDataProvider.get(f.p).tickCooldowns();KehengTimeFields.refreshActor(f.t);}
                        var blink=fs.get(4);
                        if(age==1){
                            PlayerDataProvider.get(fs.get(11).p).setBuff("g1_stun",10);
                            fs.get(12).t.setPos(fs.get(12).origin.add(0,0,10));
                        }
                        if(age==4)fs.get(14).p.setPos(fs.get(14).origin.add(0,0,12));
                        if(age==1)PlayerDataProvider.get(fs.get(1).p).setBuff("g1_stun",10);
                        if(age==4){
                            var d=PlayerDataProvider.get(fs.get(1).p);
                            h.assertTrue(d.getMana()==628&&d.getCooldown("keheng_zhongke")<=420&&d.getCooldown("keheng_zhongke")>410,"Startup interrupted once");
                            h.assertTrue(KehengState.charges(blink.p)==1,"Buffered blink executes once");
                        }
                        if(age==9){
                            SkillSystem.cast(blink.p,1);
                            h.assertTrue(KehengState.charges(blink.p)==1,"Minimum blink interval");
                            for(int i:new int[]{0,2,6,8,9,10}){
                                var f=fs.get(i);
                                DamageCalc.dealUncriticalSkillDamage(f.p,f.t,700,DamageCalc.Kind.MAGIC,0);
                                h.assertTrue(f.t.getHealth()==10000,"Damage remains pending");
                            }
                            var shared=fs.get(15);
                            var second=fs.get(16).p;
                            var ally=fs.get(17).p;
                            DamageCalc.dealUncriticalSkillDamage(shared.p,shared.t,200,DamageCalc.Kind.MAGIC,0);
                            DamageCalc.dealUncriticalSkillDamage(second,shared.t,300,DamageCalc.Kind.MAGIC,0);
                            DamageCalc.dealUncriticalSkillDamage(ally,shared.t,100,DamageCalc.Kind.MAGIC,0);
                            h.assertTrue(shared.t.getHealth()==9950
                                    && KehengTimeFields.pending(shared.p,shared.t.getUUID())==200
                                    && KehengTimeFields.pending(second,shared.t.getUUID())==300,
                                    "Overlapping fields keep independent owners and halve allied damage just once");
                            var due=new java.util.HashMap<String,Integer>();
                            var leaving=fs.get(8);
                            KehengTimeFields.appendPreview(leaving.p,due);
                            h.assertTrue(due.size()==1 && Float.intBitsToFloat(due.values().iterator().next())==700,"Owner sees pending hit");
                            var other=new java.util.HashMap<String,Integer>();
                            KehengTimeFields.appendPreview(leaving.t,other);
                            h.assertTrue(other.isEmpty(),"Victim has no private forecast");
                            leaving.t.setPos(leaving.origin.add(0,0,10));
                            KehengTimeFields.refreshActor(leaving.t);
                            h.assertTrue(ActionTime.multiplier(leaving.t.getUUID(),leaving.p.level().getGameTime())==1,"Exit immediately restores action");
                            DamageCalc.dealUncriticalSkillDamage(leaving.p,leaving.t,100,DamageCalc.Kind.MAGIC,0);
                            h.assertTrue(leaving.t.getHealth()==9900,"Outside hit settles immediately");
                            AbilityRuntime.clearAfterDeath(fs.get(9).t);
                            var future=fs.get(10);
                            var victim=PlayerDataProvider.get(future.t);
                            victim.setCharacterId("keheng");
                            victim.setSkillLevel("keheng_hengbu",5);
                            future.t.setHealth(800);
                            DamageCalc.dealUncriticalSkillDamage(future.p,future.t,200,DamageCalc.Kind.MAGIC,0);
                            DamageCalc.dealUncriticalSkillDamage(future.p,future.t,200,DamageCalc.Kind.MAGIC,0);
                            ModShieldSystem.grant(fs.get(0).t,"rescue",300,100);
                            AbilityRuntime.clearAfterDeath(fs.get(2).p);
                            h.assertTrue(fs.get(2).t.getHealth()==9300,"Caster death settles immediately");
                            AbilityRuntime.cleanseControls(fs.get(6).t);
                        }
                        if(age==12){
                            blink.p.setShiftKeyDown(true);
                            SkillSystem.cast(blink.p,1);
                            h.assertTrue(KehengState.charges(blink.p)==0,"Second independent use");
                        }
                        if(age==49){
                            h.assertTrue(fs.get(15).t.getHealth()==9450,"Overlapping fields settle each hit exactly once");
                            h.assertTrue(fs.get(8).t.getHealth()==9200,"Exit preserves earlier receipts");
                            h.assertTrue(fs.get(9).t.getHealth()==10000,"Old receipts cannot hit a new life");
                            h.assertTrue(fs.get(10).t.getHealth()==100&&KehengState.hidden(fs.get(10).t),"Ordered settlement triggers preview once after 700");
                            h.assertTrue(fs.get(11).t.getHealth()<fs.get(12).t.getHealth(),"Stun stops the caster while a valid echo continues");
                            h.assertTrue(fs.get(13).t.getHealth()==10000,"Cleanup cancels pending work");
                            h.assertTrue(Math.abs(fs.get(14).t.getHealth()-9570.4)<.1,"Echo retains original sector after movement");
                            h.assertTrue(fs.get(0).t.getHealth()==9600,"New shields protect against recorded damage");
                            h.assertTrue(fs.get(6).t.getHealth()==9300,"Cleanse cannot erase recorded damage");
                        }
                        if(age==62)for(int i=21;i<=22;i++){
                            var f=fs.get(i);
                            f.p.setPos(f.origin.add(0,0,5));
                            int width=i==21?2:0;
                            for(int x=-width;x<=width;x++)for(int z=-width;z<=width;z++)
                                for(int y=1;y<=3;y++)wall(f,h,x,y,z);
                            var landing=BeyondOneSecondSkill.landing(f.p);
                            h.assertTrue(i==21?landing==null:landing!=null && landing.distanceTo(f.origin)>.5,
                                    "Rewind checks current terrain and searches nearby only");
                            SkillSystem.cast(f.p,3);
                        }
                        if(age==72){
                            var blocked=fs.get(21).p;
                            var fallback=fs.get(22);
                            h.assertTrue(PlayerDataProvider.get(blocked).getMana()==700
                                    && PlayerDataProvider.get(blocked).getCooldown("keheng_yimiao")==0,
                                    "Blocked rewind cannot spend mana or cooldown");
                            h.assertTrue(fallback.p.position().distanceTo(fallback.origin)<=1.5
                                    && AbilityTargeting.canStand(fallback.p,fallback.p.position()),
                                    "Rewind resolves a safe point next to a newly blocked position");
                        }
                        var rewind=fs.get(3);
                        if(age==62){rewind.p.setHealth(400);rewind.p.setPos(rewind.origin.add(0,0,5));SkillSystem.cast(rewind.p,3);}
                        if(age==72)h.assertTrue(Math.abs(rewind.p.getHealth()-1380)<.01&&rewind.p.position().distanceTo(rewind.origin)<.1,"Rewind path and net recovery");
                        if(age==170){
                            h.assertTrue(KehengState.charges(blink.p)==1,"Recharge one at a time");
                            clean.run();h.succeed();
                        }
                    }catch(Throwable failure){clean.run();throw failure;}
                });
            }
        }catch(Throwable failure){clean.run();throw failure;}
    }
}
