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

/** Server-owned movement, cast timing and one-shot rewards. */
public final class CenduMotionChecks {
    public static void run(GameTestHelper h) {
        boolean enabled=ModState.isEnabled(),training=TrainingMode.isEnabled();
        boolean free=TrainingMode.isNoMana(),noCd=TrainingMode.isNoCooldown();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        var level=h.getLevel();
        var cues = new java.util.ArrayList<com.myriad.network.payload.AbilityVfxPayload>();
        var p=CenduChecks.mockPlayer(h,cues::add);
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

        var second = CenduChecks.mockPlayer(h,v->{});
        PlayerDataProvider.chooseCharacter(second, CharacterType.CHIXIAO);
        second.setNoGravity(true);
        var w = skills.get(3);
        var q = skills.get(2);
        var guard = skills.get(4);
        var side = skills.get(5);
        var dash = FirstGroupSkills.node("chixiao",3);
        var incoming = new Vec3(0,0,-4);
        var ray = origin.add(0,1,0);
        var enemy = PlayerDataProvider.get(other);
        Villager[] slowTarget={null};
        boolean[] done={false};
        Runnable cleanup=()->{
            done[0]=true;
            dummy.discard();
            if (slowTarget[0]!=null) slowTarget[0].discard();
            if (level.players().contains(other)) level.removePlayerImmediately(other,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            for(var hero:new ServerPlayer[]{p,other,second}) {
                AbilityRuntime.clear(hero);
                level.getServer().getPlayerList().getPlayersByUUID().remove(hero.getUUID());
            }
            TrainingMode.setEnabled(training);
            TrainingMode.setNoMana(free);
            TrainingMode.setNoCooldown(noCd);
            ModState.setEnabled(enabled);
        };
        double[] strafeX={0};
        for (int tick=1; tick<=295; tick++) {
            int age=tick;
            h.runAfterDelay(age,()->{
                if(done[0]) return;
                try {
                    AbilityRuntime.tick(p);
                    AbilityRuntime.tick(other);
                    AbilityRuntime.tick(second);
                    switch(age) {
                        case 1 -> {
                            other.setPos(origin.add(4,0,0));
                            dummy.setPos(origin.add(0,0,3.4));
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                            AbilityRuntime.attackTrace(other,ray.add(-3,0,2),ray.add(3,0,2),.1);
                            h.assertTrue(CenduTideCrests.crests(p)==0,"Original miss cannot grant evasion");
                            for(int i=0;i<2;i++) AbilityRuntime.attackTrace(other,ray.add(-3,0,0),ray.add(3,0,0),.1);
                            h.assertTrue(CenduTideCrests.crests(p)==1 && data.getMana()==665,"Dodge +1 once, no duplicate costs");
                        }
                        case 2 -> h.assertTrue(Math.abs(p.getZ()-origin.z+1)<.01 && AbilityRuntime.channeling(p),
                                "Brake at 1 and queue from four ticks remaining");
                        case 4 -> {
                            h.assertTrue(data.getMana()==630 && CenduTideCrests.crests(p)==3,
                                    "Two ticks to Q, +1 dodge +2 tip: mana="+data.getMana()+" stacks="+CenduTideCrests.crests(p));
                            CenduTideCrests.clear(p);
                            p.setPos(origin);
                            dummy.setPos(origin.add(4,0,4));
                        }
                        case 9 -> {
                            data.setSkillLevel(guard.getId(),1);
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 14 -> {
                            other.setPos(origin.add(0,0,3));
                            AbilityRuntime.context(other,dash).actionGroundDash(incoming,5,false,false,x->{});
                            h.assertTrue(AbilityRuntime.moving(other) && CenduTideCrests.crests(p)==0,"Started inside");
                            AbilityRuntime.clear(other);
                        }
                        case 15 -> {
                            other.setPos(origin.add(.7,0,5));
                            enemy.setBuff("g1_unstoppable",10);
                            AbilityRuntime.context(other,dash).actionGroundDash(incoming,5,false,false,x->{});
                            h.assertTrue(AbilityRuntime.moving(other) && CenduTideCrests.crests(p)==0,"Immune dash passes");
                            AbilityRuntime.clear(other);
                            enemy.setBuff("g1_unstoppable",0);
                        }
                        case 17 -> {
                            p.setYRot(180);
                            other.setPos(origin.add(.7,0,5));
                            second.setPos(origin.add(-.6,0,5));
                            AbilityRuntime.context(other,dash).actionGroundDash(incoming,5,false,false,x->{});
                            AbilityRuntime.context(second,dash).actionGroundDash(incoming,5,false,false,x->{});
                            h.assertTrue(!AbilityRuntime.moving(other) && AbilityRuntime.moving(second)
                                    && enemy.getBuff("g1_stun")==16 && CenduTideCrests.crests(p)==3
                                    && data.getBuff("g1_cendu_tip_window")==60 && data.getCooldown(q.getId())==0,
                                    "Perfect at +3, only first stopped, fixed direction, stun="+enemy.getBuff("g1_stun")
                                            +" stacks="+CenduTideCrests.crests(p)+" window="+data.getBuff("g1_cendu_tip_window"));
                            dummy.setPos(origin.add(0,0,-2));
                            h.assertTrue(Math.abs(CenduTideCrests.modifyBasicDamage(p,dummy,true,true,DamageCalc.Kind.PHYSICAL)-1.4)<.001,
                                    "Counter replaces shaft multiplier");
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                            h.assertTrue(!CenduTideCrests.hasTipWindow(p) && CenduTideCrests.crests(p)==0
                                    && !AbilityRuntime.channeling(p),"Instant full Q consumes both");
                        }
                        case 24 -> {
                            p.setYRot(0);
                            data.setCooldown(q.getId(),0);
                            data.setSkillLevel(guard.getId(),0);
                            data.setSkillLevel(side.getId(),1);
                            dummy.setPos(origin.add(-3,0,-4.25));
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 28 -> {
                            p.setYRot(180);
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                        }
                        case 29 -> h.assertTrue(CenduTideCrests.crests(p)==2 && AbilityRuntime.channeling(p)
                                && data.getCooldown(side.getId())==126,"180 degree thrust before Q, 30% refund, stacks="
                                +CenduTideCrests.crests(p)+" cooldown="+data.getCooldown(side.getId()));
                        case 32 -> h.assertTrue(AbilityRuntime.channeling(p),"Side follow-up has ordinary windup");
                        case 33 -> h.assertTrue(!AbilityRuntime.channeling(p) && CenduTideCrests.crests(p)==3,"Normal Q adds one");
                        case 39 -> {
                            p.setYRot(0);
                            p.setPos(origin);
                            CenduTideCrests.clear(p);
                            data.setCooldown(w.getId(),0);
                            data.setCooldown(q.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                            MeasureTide.input(p,new TideInputPayload(10,TideInputPayload.Edge.PRESS));
                            MeasureTide.input(p,new TideInputPayload(9,TideInputPayload.Edge.CANCEL));
                            h.assertTrue(data.getBuff("g1_cendu_queue")>0,"Stale cancellation ignored");
                            MeasureTide.input(p,new TideInputPayload(10,TideInputPayload.Edge.CANCEL));
                            MeasureTide.input(p,new TideInputPayload(10,TideInputPayload.Edge.PRESS));
                            h.assertTrue(data.getBuff("g1_cendu_queue")==0,"Duplicate press cannot restore cancelled queue");
                            MeasureTide.input(p,new TideInputPayload(11,TideInputPayload.Edge.PRESS));
                            data.setMana(0);
                        }
                        case 46 -> {
                            h.assertTrue(!AbilityRuntime.channeling(p) && data.getCooldown(q.getId())==0
                                    && data.getBuff("g1_cendu_queue")==0,"Insufficient mana discards queue");
                            data.setMana(700);
                            p.setPos(origin);
                            data.setCooldown(w.getId(),0);
                            level.setBlockAndUpdate(BlockPos.containing(origin).offset(0,0,-1),Blocks.STONE_SLAB.defaultBlockState());
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                            h.assertTrue(p.getY()>origin.y+.49,"Step onto slab");
                        }
                        case 52 -> {
                            h.assertTrue(Math.abs(p.getZ()-origin.z+4)<.01 && Math.abs(p.getY()-origin.y)<.01,"Descend slab");
                            level.setBlockAndUpdate(BlockPos.containing(origin).offset(0,0,-1),Blocks.AIR.defaultBlockState());
                            p.setPos(origin);
                            data.setCooldown(w.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                            AbilityRuntime.clear(p);
                            h.assertTrue(!AbilityRuntime.moving(p) && data.getBuff("g1_cendu_queue")==0,"Reset clears queue");
                        }
                        case 60 -> {
                            h.assertTrue(data.getCooldown(q.getId())==0 && CenduTideCrests.crests(p)==0,"No late release");
                            p.setPos(origin);
                            dummy.setPos(origin.add(4,0,4));
                            other.setPos(origin.add(-3,0,4.25));
                            enemy.setBuff("g1_stun",0);
                            enemy.setBuff("g1_root",0);
                            level.addNewPlayer(other);
                            data.setCooldown(side.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 62 -> {
                            AbilityRuntime.attackTrace(other,ray.add(0,0,4),ray.add(0,0,-1),.1);
                            h.assertTrue(CenduTideCrests.crests(p)==0,"No E reward before counter");
                        }
                        case 65 -> {
                            h.assertTrue(CenduTideCrests.crests(p)==3 && data.getCooldown(side.getId())==108,
                                    "Same attacker tip grants +3 and 40% refund, stacks="+CenduTideCrests.crests(p)
                                            +" remaining="+data.getCooldown(side.getId()));
                            CenduTideCrests.clear(p);
                            dummy.setPos(p.position().add(0,0,1.5));
                            CenduTideCrests.openTipWindow(p,50);
                            CenduTideCrests.onBasicHit(p,dummy);
                            CenduTideCrests.onBasicHit(p,dummy);
                            h.assertTrue(!CenduTideCrests.hasTipWindow(p) && CenduTideCrests.crests(p)==1,"Basic spends window once");
                        }
                        case 70 -> {
                            data.setSkillLevel(side.getId(),0);
                            data.setSkillLevel(guard.getId(),1);
                            data.setCooldown(guard.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 76 -> {
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                            h.assertTrue(!AbilityRuntime.channeling(p),"Manual guard cancel");
                            p.setPos(origin);
                            dummy.setPos(origin.add(5,0,5));
                            other.setPos(origin.add(5,0,6));
                            CenduTideCrests.clear(p);
                            PlayerDataProvider.chooseCharacter(second,CharacterType.SHUO);
                            second.setPos(origin.add(0,0,5));
                        }
                        case 81 -> {
                            data.setCooldown(guard.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 86 -> com.myriad.character.ability.ActionTime.apply(p.getUUID(),other.getUUID(),
                                "slow",.5,level.getGameTime()+10);
                        case 92 -> {
                            boolean[] cancelled={false};
                            var chase = AbilityRuntime.context(second,FirstGroupSkills.node("shuo",7));
                            chase.actionApproach(incoming,4,1,()->{throw new AssertionError("No pursuit finisher");},()->cancelled[0]=true);
                            h.assertTrue(cancelled[0] && CenduTideCrests.crests(p)==3,"Half speed guard perfect after 6 world ticks");
                            CenduTideCrests.clear(p);
                            AbilityRuntime.clear(second);
                            PlayerDataProvider.chooseCharacter(second,CharacterType.RIVET);
                            second.setPos(origin.add(0,0,5));
                            PlayerDataProvider.get(second).setBuff("g1_stun",0);
                            PlayerDataProvider.get(second).setBuff("g1_root",0);
                        }
                        case 98 -> {
                            data.setCooldown(guard.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 108 -> {
                            dummy.setPos(second.position());
                            var charge=AbilityRuntime.context(second,FirstGroupSkills.node("rivet",7));
                            boolean[] released={false};
                            charge.actionDashCarrying(incoming,4,.45,0,0,(victim,heading,carrying)->new AbilityRuntime.DashEscort(){
                                public Vec3 limit(Vec3 step){return step;}
                                public void move(Vec3 step){throw new AssertionError("No extra carried step");}
                                public void finish(boolean wall){released[0]=!wall;}
                            },step->false,(heading,left)->{});
                            h.assertTrue(released[0] && !AbilityRuntime.moving(second) && CenduTideCrests.crests(p)==2,
                                    "Breach releases cargo without wall impact, stacks="+CenduTideCrests.crests(p));
                        }
                        case 114,135 -> {
                            CenduTideCrests.clear(p);
                            data.setMana(700);
                            data.setCooldown(guard.getId(),0);
                            h.assertTrue(TideDrill.start(p,age==114?"perfect":"charge",4,1)==1,"Training dummy");
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 131,152 -> {
                            h.assertTrue(CenduTideCrests.crests(p)==(age==131?3:2),"Practice timing "+age+" stacks="+CenduTideCrests.crests(p));
                            JiarenManager.removeOwned(p);
                        }
                        case 155 -> {
                            p.setPos(origin);
                            p.setYRot(0);
                            p.setXRot(0);
                            dummy.setPos(origin.add(4,0,4));
                            h.assertTrue(TideDrill.start(p,"range",3.9,1.4)==1,"TideDrill range mode");
                            var ranged=level.getEntitiesOfClass(Villager.class,new AABB(origin,origin.add(0,2,8)).inflate(4),
                                    v->v!=dummy && JiarenManager.ownedBy(p,v));
                            h.assertTrue(ranged.size()==1 && Math.abs(ranged.getFirst().getBbWidth()-0.6*1.4)<.05,
                                    "Range drill spawns single scaled dummy");
                            h.assertTrue(TideDrill.start(p,"strafe",3.8,0.8)==1,"TideDrill strafe mode");
                            var strafing=level.getEntitiesOfClass(Villager.class,new AABB(origin,origin.add(0,2,8)).inflate(4),
                                    v->v!=dummy && JiarenManager.ownedBy(p,v));
                            h.assertTrue(strafing.size()==1,"Strafe drill replaces prior drill dummy");
                            strafeX[0]=strafing.getFirst().getX();
                        }
                        case 163 -> {
                            var strafing=level.getEntitiesOfClass(Villager.class,new AABB(origin,origin.add(0,2,8)).inflate(4),
                                    v->v!=dummy && JiarenManager.ownedBy(p,v));
                            h.assertTrue(strafing.size()==1 && Math.abs(strafing.getFirst().getX()-strafeX[0])>.2,
                                    "Strafe dummy moves laterally");
                            h.assertTrue(TideDrill.start(p,"group",1.7,1.0)==1,"TideDrill group mode");
                            var grouped=level.getEntitiesOfClass(Villager.class,new AABB(origin,origin.add(0,2,8)).inflate(5),
                                    v->v!=dummy && JiarenManager.ownedBy(p,v));
                            h.assertTrue(grouped.size()==3,"Group drill spawns 3 targets");
                        }
                        case 166 -> {
                            var blk=BlockPos.containing(origin).offset(-1,0,5);
                            level.setBlockAndUpdate(blk,Blocks.STONE.defaultBlockState());
                            level.setBlockAndUpdate(blk.above(),Blocks.STONE.defaultBlockState());
                            h.assertTrue(TideDrill.start(p,"group",1.7,1.0)==0,"Blocked group drill fails");
                            var leaked=level.getEntitiesOfClass(Villager.class,new AABB(origin,origin.add(0,2,8)).inflate(5),
                                    v->v!=dummy && JiarenManager.ownedBy(p,v));
                            h.assertTrue(leaked.isEmpty(),"Failed group drill rolls back without leaking dummies");
                            level.setBlockAndUpdate(blk,Blocks.AIR.defaultBlockState());
                            level.setBlockAndUpdate(blk.above(),Blocks.AIR.defaultBlockState());
                        }
                        case 170 -> {
                            p.setPos(origin);
                            p.setYRot(0);
                            data.setMana(700);
                            data.setCooldown(w.getId(),0);
                            var base=BlockPos.containing(origin);
                            level.setBlockAndUpdate(base.offset(0,0,-2),Blocks.STONE.defaultBlockState());
                            level.setBlockAndUpdate(base.offset(0,1,-2),Blocks.STONE.defaultBlockState());
                            level.setBlockAndUpdate(base.offset(-1,0,-1),Blocks.STONE.defaultBlockState());
                            level.setBlockAndUpdate(base.offset(-1,1,-1),Blocks.STONE.defaultBlockState());
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                        }
                        case 177 -> {
                            h.assertTrue(!AbilityRuntime.moving(p) && p.getZ()>origin.z-2.0,"Diagonal wall corner stops YieldShore at "+p.position());
                            var base=BlockPos.containing(origin);
                            for (var off : new BlockPos[]{base.offset(0,0,-2),base.offset(0,1,-2),base.offset(-1,0,-1),base.offset(-1,1,-1)})
                                level.setBlockAndUpdate(off,Blocks.AIR.defaultBlockState());
                        }
                        case 180 -> {
                            p.setPos(origin);
                            data.setCooldown(w.getId(),0);
                            var base=BlockPos.containing(origin);
                            level.setBlockAndUpdate(base.offset(0,-1,-2),Blocks.AIR.defaultBlockState());
                            level.setBlockAndUpdate(base.offset(0,-1,-3),Blocks.AIR.defaultBlockState());
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                        }
                        case 187 -> {
                            h.assertTrue(!AbilityRuntime.moving(p) && p.getZ()>origin.z-2.1 && Math.abs(p.getY()-origin.y)<.05,
                                    "Cliff stops YieldShore cleanly at "+p.position());
                            var base=BlockPos.containing(origin);
                            level.setBlockAndUpdate(base.offset(0,-1,-2),Blocks.STONE.defaultBlockState());
                            level.setBlockAndUpdate(base.offset(0,-1,-3),Blocks.STONE.defaultBlockState());
                        }
                        case 190 -> {
                            p.setPos(origin);
                            data.setCooldown(w.getId(),0);
                            level.setBlockAndUpdate(BlockPos.containing(origin).offset(0,0,-1),Blocks.STONE_STAIRS.defaultBlockState());
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                        }
                        case 197 -> {
                            h.assertTrue(!AbilityRuntime.moving(p) && p.getY()>=origin.y-.01,"Stairs YieldShore remains stable at "+p.position());
                            level.setBlockAndUpdate(BlockPos.containing(origin).offset(0,0,-1),Blocks.AIR.defaultBlockState());
                        }
                        case 205 -> {
                            p.setPos(origin);
                            p.setYRot(0);
                            CenduTideCrests.clear(p);
                            data.setMana(700);
                            data.setCooldown(w.getId(),0);
                            com.myriad.character.ability.ActionTime.apply(p.getUUID(),other.getUUID(),"cendu-slow",.5,level.getGameTime()+120);
                            SkillSystem.cast(p,CharacterType.SLOT_W);
                        }
                        case 210 -> h.assertTrue(AbilityRuntime.moving(p) && p.getZ()>origin.z-3.9,"Slow-time stretches YieldShore");
                        case 216 -> h.assertTrue(!AbilityRuntime.moving(p) && Math.abs(p.getZ()-(origin.z-4))<.05,"Slow-time YieldShore completes 4 blocks");
                        case 220 -> {
                            p.setPos(origin);
                            slowTarget[0]=JiarenManager.createPracticeTarget(p);
                            slowTarget[0].setNoGravity(true);
                            slowTarget[0].setPos(origin.add(0,0,4.2));
                            data.setCooldown(q.getId(),0);
                            MeasureTide.input(p,new TideInputPayload(500,TideInputPayload.Edge.PRESS));
                        }
                        case 221 -> MeasureTide.input(p,new TideInputPayload(500,TideInputPayload.Edge.RELEASE));
                        case 225 -> h.assertTrue(AbilityRuntime.channeling(p),"Slow-time stretches MeasureTide windup");
                        case 230 -> h.assertTrue(!AbilityRuntime.channeling(p) && CenduTideCrests.crests(p)==1,
                                "Slow-time MeasureTide releases once: ch="+AbilityRuntime.channeling(p)+" crests="+CenduTideCrests.crests(p));
                        case 235 -> {
                            p.setPos(origin);
                            slowTarget[0].setPos(origin.add(-3,0,4.2));
                            data.setSkillLevel(guard.getId(),0);
                            data.setSkillLevel(side.getId(),1);
                            data.setCooldown(side.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 241 -> h.assertTrue(AbilityRuntime.moving(p),"Slow-time stretches SidestepThrust");
                        case 250 -> h.assertTrue(!AbilityRuntime.moving(p) && CenduTideCrests.crests(p)==3,
                                "Slow-time SidestepThrust fires once: mv="+AbilityRuntime.moving(p)+" crests="+CenduTideCrests.crests(p));
                        case 255 -> {
                            p.setPos(origin);
                            slowTarget[0].setPos(origin.add(0,0,2.0));
                            data.setSkillLevel(skills.get(6).getId(),1);
                            data.setCooldown(skills.get(6).getId(),0);
                            data.setMana(700);
                            SkillSystem.cast(p,CharacterType.SLOT_R);
                        }
                        case 270 -> h.assertTrue(AbilityRuntime.channeling(p) && CenduTideCrests.crests(p)==3,"Slow-time CloseCrossing reserves crests");
                        case 282 -> h.assertTrue(!AbilityRuntime.channeling(p) && CenduTideCrests.crests(p)==0 && data.getBuff("g1_cendu_pursuit")>0,
                                "Slow-time CloseCrossing completes cleanly");
                        case 290 -> {
                            PlayerDataProvider.chooseCharacter(p,CharacterType.CHIXIAO);
                            h.assertTrue(data.getBuff("g1_cendu_guard")==0 && !CenduTideCrests.hasTipWindow(p),"Role reset");
                            cleanup.run();
                            h.succeed();
                        }
                    }
                } catch(Throwable error) { cleanup.run(); throw error; }
            });
        }
    }
}
