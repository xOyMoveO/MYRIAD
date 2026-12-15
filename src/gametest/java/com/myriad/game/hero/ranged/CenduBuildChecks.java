package com.myriad.game.hero.ranged;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.cendu.*;
import com.myriad.combat.DamageCalc;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.TideInputPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Every branch runs its own E -> full R -> W/Q against the same zero-defense fixture. */
public final class CenduBuildChecks {
    public static void run(GameTestHelper h) {
        boolean enabled=ModState.isEnabled(),training=TrainingMode.isEnabled();
        boolean free=TrainingMode.isNoMana(),noCd=TrainingMode.isNoCooldown();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        var level=h.getLevel();
        var p=CenduChecks.mockPlayer(h,v->{});
        var other=CenduChecks.mockPlayer(h,v->{});
        var origin=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(7,4,9)));
        for(int x=-4;x<=4;x++) for(int z=-6;z<=9;z++) level.setBlockAndUpdate(BlockPos.containing(origin).offset(x,-1,z),Blocks.STONE.defaultBlockState());
        p.setPos(origin);
        p.setNoGravity(true);
        p.setYRot(0);
        p.setXRot(0);
        other.setNoGravity(true);
        PlayerDataProvider.chooseCharacter(p,CharacterType.CENDU);
        PlayerDataProvider.chooseCharacter(other,CharacterType.CHIXIAO);
        var data=PlayerDataProvider.get(p);
        var skills=FirstGroupSkills.candidates("cendu");
        for(int index:new int[]{0,2,3}) data.setSkillLevel(skills.get(index).getId(),1);
        data.setMana(700);
        JiarenManager.create(p);
        var dummy=level.getEntitiesOfClass(Villager.class,new AABB(origin,origin.add(0,2,6)).inflate(2),
                v->JiarenManager.isJiaren(v.getUUID())).getFirst();
        dummy.setNoGravity(true);


        var rear=JiarenManager.createPracticeTarget(p);
        rear.setNoGravity(true);
        var q=skills.get(2);
        boolean[] done={false};
        Runnable cleanup=()->{
            done[0]=true;
            dummy.discard();
            rear.discard();
            if (level.players().contains(other)) level.removePlayerImmediately(other,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            for(var hero:new ServerPlayer[]{p,other}) {
                AbilityRuntime.clear(hero);
                ModShieldSystem.clearFor(hero);
                level.getServer().getPlayerList().getPlayersByUUID().remove(hero.getUUID());
            }
            TrainingMode.setEnabled(training);
            TrainingMode.setNoMana(free);
            TrainingMode.setNoCooldown(noCd);
            ModState.setEnabled(enabled);
        };
        float[] initial=new float[2];
        double[] support={0}, burst={0}, absorbed={0};
        int[] ttk={-1},nextBasic={50};
        for (int tick=1;tick<=1600;tick++) {
            int build=(tick-1)/200,age=(tick-1)%200;
            boolean brace=(build&4)!=0,side=(build&2)!=0,deep=(build&1)!=0;
            h.runAfterDelay(tick,()->{
                if(done[0]) return;
                try {
                    data.tickCooldowns();
                    data.tickBuffs();
                    AbilityRuntime.tick(p);
                    AbilityRuntime.tick(other);
                    switch(age) {
                        case 0 -> {
                            ttk[0]=-1;
                            nextBasic[0]=50;
                            absorbed[0]=0;
                            AbilityRuntime.clear(p);
                            AbilityRuntime.clear(other);
                            ModShieldSystem.clearFor(p);
                            com.myriad.combat.effect.KnockbackBuffer.clear(dummy.getUUID());
                            if (level.players().contains(other)) level.removePlayerImmediately(other,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                            dummy.getAttribute(com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0.0);
                            p.setPos(origin);
                            p.setYRot(0);
                            p.setXRot(0);
                            for (var node:skills) {
                                data.setSkillLevel(node.getId(),0);
                                data.setCooldown(node.getId(),0);
                            }
                            for (int i:new int[]{brace?1:0,2,3,side?5:4,deep?7:6}) data.setSkillLevel(skills.get(i).getId(),1);
                            data.setMana(700);
                            other.setPos(origin.add(0,0,5));
                            var enemy=PlayerDataProvider.get(other);
                            enemy.setBuff("g1_stun",0);
                            enemy.setBuff("g1_root",0);
                            other.setHealth(other.getMaxHealth());
                            rear.setPos(origin.add(4,0,5));
                            dummy.setPos(origin.add(0,0,brace?1.7:4.1));
                            initial[0]=JiarenManager.hp(dummy.getUUID());
                            initial[1]=JiarenManager.hp(rear.getUUID());
                            CenduTideCrests.onBasicHit(p,dummy);
                            support[0]=ModShieldSystem.value(p);
                            h.assertTrue(CenduTideCrests.crests(p)==1 && (brace?support[0]>0:data.getBuff("g1_cendu_foot")>0),
                                    "Passive opening "+build);
                            if (build==5) {
                                ModShieldSystem.consume(p,99,p.damageSources().playerAttack(other));
                                absorbed[0]=support[0]-ModShieldSystem.value(p);
                                h.assertTrue(data.getBuff("g1_cendu_shock")>0,"Countershock");
                            }
                            if (build==7) {
                                CenduTideCrests.clear(p);
                                other.setPos(origin.add(-3,0,4.2));
                                level.addNewPlayer(other);
                                dummy.setPos(origin.add(4,0,3));
                            } else {
                                dummy.setPos(side?origin.add(-3,0,4.2):origin.add(4,0,3));
                            }
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 2 -> {
                            if (build==7) {
                                AbilityRuntime.attackTrace(other,origin.add(0,1,4),origin.add(0,1,-1),.1);
                            }
                        }
                        case 7 -> {
                            if(!side) {
                                var dash=AbilityRuntime.context(other,FirstGroupSkills.node("chixiao",3));
                                dash.actionGroundDash(new Vec3(0,0,-4),5,false,false,v->{});
                                h.assertTrue(CenduTideCrests.hasTipWindow(p) && PlayerDataProvider.get(other).getBuff("g1_stun")==16,
                                        "Intercept "+build);
                            }
                            if (build==0) {
                                dummy.setPos(p.position().add(0,0,1.7));
                                h.assertTrue(Math.abs(CenduTideCrests.modifyBasicDamage(p,dummy,true,true,DamageCalc.Kind.PHYSICAL)-BridgeGuard.COUNTER_SCALE)<.001,
                                        "Build 0 counter-thrust multiplier");
                                CenduTideCrests.onBasicHit(p,dummy);
                                h.assertTrue(!CenduTideCrests.hasTipWindow(p),"Build 0 counter-thrust consumes tip window");
                            }
                            if (build==7) {
                                h.assertTrue(data.getCooldown(skills.get(5).getId())<=108,
                                        "Build 7 flank evade 40% refund cd="+data.getCooldown(skills.get(5).getId()));
                                if (level.players().contains(other)) level.removePlayerImmediately(other,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                                dummy.getAttribute(com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE).setBaseValue(25.0);
                            }
                            h.assertTrue(CenduTideCrests.crests(p)==3,"Full from E "+build+" stacks="+CenduTideCrests.crests(p));
                            dummy.setPos(p.position().add(0,0,deep?4:2));
                            rear.setPos(p.position().add(deep?0:1.5,0,deep?6:4));
                            h.assertTrue(data.getCooldown(q.getId())==0,"Q initially ready");
                            if (build==0) data.setCooldown(q.getId(),90);
                        }
                        case 10 -> SkillSystem.cast(p,CharacterType.SLOT_R);
                        case 21 -> {
                            if (build==0) {
                                // 90 set at age=7 -> 76 at release (age=21) -> halved to 38 by empowered CloseCrossing.
                                h.assertTrue(data.getCooldown(q.getId())==38,
                                        "Build 0 full R halves remaining Q cd 76->38 got "+data.getCooldown(q.getId()));
                            }
                        }
                        case 36 -> {
                            if (build==0) {
                                h.assertTrue(CenduTideCrests.crests(p)==0 && data.getCooldown(q.getId())==23,
                                        "Build 0 full R drained Q cd=23 got "+data.getCooldown(q.getId()));
                                data.setCooldown(q.getId(),0);
                            } else {
                                h.assertTrue(CenduTideCrests.crests(p)==0 && data.getCooldown(q.getId())==0,
                                        "Full R "+build+" Q="+data.getCooldown(q.getId()));
                            }
                            if (build==7) {
                                double def=dummy.getAttributeValue(com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE);
                                h.assertTrue(Math.abs(def-20.0)<.01,"Build 7 armor shred 25->20 got "+def);
                            }
                            h.assertTrue(data.getBuff(deep?"g1_cendu_flurry":"g1_cendu_pursuit")>0,"Follow-up "+build);
                            h.assertTrue(JiarenManager.hp(rear.getUUID())<initial[1],"Multi-target "+build);
                            if(!deep) h.assertTrue(Math.abs(dummy.getZ()-p.getZ()-dummy.getBbWidth()*.5-4)<.04,"Spacing "+build);
                            burst[0]=initial[0]-JiarenManager.hp(dummy.getUUID());

                            if(build==2 || build==6) {
                                dummy.setPos(p.position().add(0,0,.65));
                                SkillSystem.cast(p,CharacterType.SLOT_W);
                            } else SkillSystem.cast(p,CharacterType.SLOT_Q);
                        }
                        case 37 -> {
                            if (build==0) h.assertTrue(AbilityRuntime.channeling(p),"Build 0 pursuit Q has 2-tick windup");
                        }
                        case 38 -> {
                            if (build==0) h.assertTrue(!AbilityRuntime.channeling(p) && data.getBuff("g1_cendu_pursuit")==0,
                                    "Build 0 pursuit Q completes on tick 2");
                            if (build==2 || build==6) SkillSystem.cast(p,CharacterType.SLOT_Q);
                        }
                        case 50 -> {
                            double direct=initial[0]-JiarenManager.hp(dummy.getUUID());
                            double assist=initial[1]-JiarenManager.hp(rear.getUUID());
                            h.assertTrue(direct>burst[0] && !CenduTideCrests.hasTipWindow(p),"Q follow-up "+build+" damage="+direct);
                            if (build==2) h.assertTrue(data.getCooldown(skills.get(3).getId())<180,
                                    "Build 2 Keep Distance refunds W cd="+data.getCooldown(skills.get(3).getId()));
                            System.out.println("[CENDU-BUILD] "+build+" primary="+direct+" burst="+burst[0]+" rear="+assist+
                                    " shield="+support[0]+" stun="+(side?0:16)+" slow="+(deep?0:30));
                        }
                        case 199 -> {
                            double total=initial[0]-JiarenManager.hp(dummy.getUUID());
                            h.assertTrue(total>burst[0] && ttk[0]>0,"680 HP threshold "+build+" total="+total);
                            System.out.println("[CENDU-SUSTAIN] "+build+" total="+total+" dps="+total/10+
                                    " ttk="+ttk[0]/20.0+" absorbed="+absorbed[0]);
                            if(build==7) {cleanup.run(); h.succeed();}
                        }
                    }
                    if (age>=50 && age<199) {
                        // Maintain the same tip contact to isolate sustained output from enemy movement.
                        dummy.setPos(p.position().add(0,0,3.9+dummy.getBbWidth()*.5));
                        rear.setPos(p.position().add(4,0,0));
                        if (!AbilityRuntime.channeling(p)) {
                            if (data.getCooldown(q.getId())==0) SkillSystem.cast(p,CharacterType.SLOT_Q);
                            else if(age>=nextBasic[0]) {
                                double speed=p.getAttributeValue(com.myriad.registry.ModAttributes.ATTACK_SPEED);
                                float attack=(float)p.getAttributeValue(com.myriad.registry.ModAttributes.PHYSICAL_ATTACK);
                                DamageCalc.dealBasicDamage(p,dummy,attack,DamageCalc.Kind.PHYSICAL);
                                nextBasic[0]=age+(int)Math.ceil(20/Math.max(.1,speed));
                            }
                        }
                    }
                    if(ttk[0]<0 && initial[0]-JiarenManager.hp(dummy.getUUID())>=680) ttk[0]=age;
                } catch(Throwable e) { cleanup.run(); throw e; }
            });
        }
    }
}
