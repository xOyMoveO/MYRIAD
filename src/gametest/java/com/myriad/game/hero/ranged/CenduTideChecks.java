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

import static com.myriad.character.skills.cendu.TideRange.Zone.*;
import static com.myriad.network.payload.TideInputPayload.Edge.*;

/** Fixed rank-one, zero purchase fixture. Place the front surface, never the center, at the boundary. */
public final class CenduTideChecks {
    private static void at(ServerPlayer p, LivingEntity target,double distance) {
        target.setPos(p.position().add(0,0,distance+target.getBbWidth()*.5));
    }

    private static void boundaries(GameTestHelper h,ServerPlayer p,LivingEntity t) {
        for (double boundary:new double[]{2.5,3.2,3.6,4,4.2,3.4,3.9,4.4,4.8,3.1,4.1,4.5}) {
            for (double delta:new double[]{-.001,0,.001}) {
                double d=boundary+delta;
                at(p,t,d);
                var from=p.getEyePosition();
                var hit=TideRange.surface(p,t.getBoundingBox(),from,from.add(0,0,5),.4);
                h.assertTrue(hit!=null && Math.abs(from.distanceTo(hit)-d)<1e-6,"Contact "+d);
                var zone=TideRange.basic(from.distanceTo(hit),false);
                var q=TideRange.thrust(from.distanceTo(hit),false,false);
                var e=TideRange.thrust(from.distanceTo(hit),true,false);
                h.assertTrue(zone==(d>4.2?MISS:d<2.5?SHAFT:d<3.2?NORMAL:d>=3.6 && d<=4?PERFECT:TIP),"Basic "+d);
                h.assertTrue(q==(d>4.8?MISS:d<3.4?SHAFT:d>=3.9 && d<=4.4?PERFECT:TIP),"Q "+d);
                h.assertTrue(e==(d>4.5?MISS:d<3.1?SHAFT:d>=3.6 && d<=4.1?PERFECT:TIP),"E "+d);
                double scale=CenduTideCrests.modifyBasicDamage(p,t,true,true,DamageCalc.Kind.PHYSICAL);
                h.assertTrue(Math.abs(scale-(d>4.2?0:d<2.5?.9:d<3.2?1:1.15))<1e-5,"Basic damage "+d+" got "+scale);
                System.out.println("[TIDE-RANGE] "+t.getType()+" "+d+" "+zone+" x"+scale+" Q="+q+" E="+e);
            }
        }
        h.assertTrue(TideRange.thrust(1,false,true)==TIP && TideRange.basic(1,true)==TIP,"Forced tip is not perfect");
    }

    private static void scaledBoundaries(GameTestHelper h,ServerPlayer p,LivingEntity t,double scale) {
        var attr=t.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.SCALE);
        attr.setBaseValue(scale);
        t.refreshDimensions();
        var from=p.getEyePosition();
        double targetY=p.getY()+t.getBbHeight()*.5;
        double dy=from.y-targetY;
        for (double boundary:new double[]{2.5,3.4,4.0,4.2,4.8}) {
            for (double delta:new double[]{-.001,0,.001}) {
                double d=boundary+delta;
                double horiz=Math.sqrt(Math.max(0,d*d-dy*dy));
                t.setPos(p.getX(),p.getY(),p.getZ()+horiz+t.getBbWidth()*.5);
                var aim=new Vec3(0,targetY-from.y,horiz).normalize();
                var hit=TideRange.surface(p,t.getBoundingBox(),from,from.add(aim.scale(5.2)),.4);
                h.assertTrue(hit!=null && Math.abs(from.distanceTo(hit)-d)<1e-6,"Scale "+scale+" contact "+d);
                h.assertTrue(TideRange.basic(from.distanceTo(hit),false)==(d>4.2?MISS:d<2.5?SHAFT:d<3.2?NORMAL:d>=3.6 && d<=4?PERFECT:TIP),"Scale "+scale+" basic "+d);
                h.assertTrue(TideRange.thrust(from.distanceTo(hit),false,false)==(d>4.8?MISS:d<3.4?SHAFT:d>=3.9 && d<=4.4?PERFECT:TIP),"Scale "+scale+" Q "+d);
            }
        }
        attr.setBaseValue(1.0);
        t.refreshDimensions();
    }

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
        for(int z=-1;z<=9;z++) level.setBlockAndUpdate(BlockPos.containing(origin).offset(0,-1,z),Blocks.STONE.defaultBlockState());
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
        Villager[] extra={null};
        var minion=new com.myriad.game.lane.LaneMinionEntity(com.myriad.registry.ModEntities.LANE_MINION.get(),level);
        minion.configure(com.myriad.game.Faction.DESTRUCTION,0);
        minion.setNoGravity(true);
        minion.setPos(origin.add(3,0,0));
        level.addFreshEntity(minion);
        var q=skills.get(2);
        var w=skills.get(3);
        float[] hp={0};
        boolean[] done={false};
        Runnable cleanup=()->{
            done[0]=true;
            IceBarriers.clear(other);
            RivetBarricades.remove(other,false);
            WindWallSystem.clearFor(other.getUUID());
            minion.discard();
            if (extra[0]!=null) extra[0].discard();
            dummy.discard();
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
        for(int tick=1;tick<=430;tick++) {
            int age=tick;
            h.runAfterDelay(age,()->{
                if(done[0]) return;
                try {
                    AbilityRuntime.tick(p);
                    switch(age) {
                        case 1 -> {
                            boundaries(h,p,dummy);
                            boundaries(h,p,other);
                            scaledBoundaries(h,p,dummy,.6);
                            scaledBoundaries(h,p,dummy,1.5);
                            dummy.setPos(p.position());
                            var overlap=TideRange.surface(p,dummy.getBoundingBox(),p.getEyePosition(),p.getEyePosition().add(0,0,5),.4);
                            h.assertTrue(overlap!=null && overlap.distanceTo(p.getEyePosition())<1e-6
                                    && TideRange.basic(0,false)==SHAFT && TideRange.thrust(0,false,false)==SHAFT
                                    && Math.abs(CenduTideCrests.modifyBasicDamage(p,dummy,true,true,DamageCalc.Kind.PHYSICAL)-.9)<1e-5,
                                    "Zero-distance overlapping AABB point-blank");
                            var stairPos=BlockPos.containing(origin).offset(0,0,4);
                            level.setBlockAndUpdate(stairPos,Blocks.STONE_STAIRS.defaultBlockState());
                            dummy.setPos(origin.add(0,1,4));
                            h.assertTrue(TideRange.basicPoint(p,dummy)!=null
                                    && TideRange.surface(p,dummy.getBoundingBox(),p.getEyePosition(),p.getEyePosition().add(0,0,5),.4)!=null,
                                    "Actual STONE_STAIRS elevation contact");
                            level.setBlockAndUpdate(stairPos,Blocks.AIR.defaultBlockState());
                            at(p,dummy,2);
                            at(p,other,3.8);
                            h.assertTrue(!TideRange.first(p,other),"Front row blocks a basic");
                            var block=BlockPos.containing(origin).offset(0,1,1);
                            level.setBlockAndUpdate(block,Blocks.STONE.defaultBlockState());
                            h.assertTrue(TideRange.basicPoint(p,dummy)==null,"Wall blocks a basic");
                            level.setBlockAndUpdate(block,Blocks.AIR.defaultBlockState());
                            dummy.setPos(origin.add(0,.5,4));
                            h.assertTrue(TideRange.basicPoint(p,dummy)!=null,"Slab height");
                            dummy.setPos(origin.add(0,3,4));
                            h.assertTrue(TideRange.basicPoint(p,dummy)==null,"Above ray");
                            at(p,dummy,3.7);
                            data.setCooldown(w.getId(),100);
                            CenduTideCrests.onBasicHit(p,dummy);
                            CenduTideCrests.onBasicHit(p,dummy);
                            h.assertTrue(CenduTideCrests.crests(p)==1 && data.getCooldown(w.getId())==91,"Shared basic interval");
                            System.out.println("[TIDE-REWARD] perfect basic x2 in same tick, crests=1 W=100->91");
                        }
                        case 31 -> {
                            data.setCooldown(w.getId(),100);
                            at(p,dummy,3.3);
                            CenduTideCrests.onBasicHit(p,dummy);
                            h.assertTrue(CenduTideCrests.crests(p)==2 && data.getCooldown(w.getId())==94,"Basic interval endpoint");
                            at(p,dummy,4.1);
                            hp[0]=JiarenManager.hp(dummy.getUUID());
                            data.setCooldown(w.getId(),100);
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                        }
                        case 36 -> {
                            float damage=hp[0]-JiarenManager.hp(dummy.getUUID());
                            h.assertTrue(CenduTideCrests.crests(p)==3 && Math.abs(damage-105)<.1 && data.getCooldown(w.getId())==85,
                                    "Perfect Q does not retroactively empower "+damage+" W="+data.getCooldown(w.getId()));
                            System.out.println("[TIDE-REWARD] perfect Q damage="+damage+" crests=3 W=100->85");
                        }
                        case 46,54,152 -> {
                            data.setCooldown(q.getId(),0);
                            MeasureTide.input(p,new TideInputPayload(age,PRESS));
                            h.assertTrue(AbilityRuntime.channeling(p),"Hold begins "+age);
                        }
                        case 51,59,158 -> {
                            MeasureTide.input(p,new TideInputPayload(age==158?152:age-5,CANCEL));
                            h.assertTrue(!AbilityRuntime.channeling(p) && data.getMana()==665,"Cancel without payment");
                            h.assertTrue(CenduTideCrests.crests(p)==(age==158?2:3),"Cancel restores original decay deadline");
                        }
                        case 156 -> h.assertTrue(CenduTideCrests.crests(p)==3,"Reserve across deadline");
                        case 194 -> h.assertTrue(CenduTideCrests.crests(p)==2,"Before second decay");
                        case 195 -> h.assertTrue(CenduTideCrests.crests(p)==1,"Second decay");
                        case 235 -> {
                            h.assertTrue(CenduTideCrests.crests(p)==0,"Third decay");
                            CenduTideCrests.dodge(p,1,1);
                            CenduTideCrests.dodge(p,1,1);
                            h.assertTrue(CenduTideCrests.crests(p)==1,"Distinct dodge event");
                            CenduTideCrests.add(p,2);
                            at(p,dummy,5.4);
                            hp[0]=JiarenManager.hp(dummy.getUUID());
                            MeasureTide.input(p,new TideInputPayload(300,PRESS));
                        }
                        case 245 -> {
                            h.assertTrue(data.getMana()==665,"No charge before release");
                            MeasureTide.input(p,new TideInputPayload(300,RELEASE));
                            p.setYRot(90);
                        }
                        case 248 -> {
                            p.setYRot(0);
                            float loss=hp[0]-JiarenManager.hp(dummy.getUUID());
                            h.assertTrue(Math.abs(loss-33.75)<.1 && CenduTideCrests.crests(p)==0,"Wave only, locked aim "+loss);
                            System.out.println("[TIDE-REWARD] contact=5.4 wave="+loss+" crests=0");
                            data.setSkillLevel(skills.get(0).getId(),0);
                            data.setSkillLevel(skills.get(1).getId(),1);
                            at(p,dummy,1.8);
                            CenduTideCrests.onBasicHit(p,dummy);
                            h.assertTrue(Math.abs(ModShieldSystem.value(p)-31.5)<.1 && CenduTideCrests.crests(p)==1,"Basic 60% shield");
                            ModShieldSystem.grantMaxSource(p,"unrelated",2,2);
                            double speed=dummy.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
                            var hit=p.damageSources().playerAttack(other);
                            ModShieldSystem.consume(p,3,hit);
                            h.assertTrue(dummy.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)==speed,"Other shield and partial hit");
                            ModShieldSystem.consume(p,40,hit);
                            h.assertTrue(dummy.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED)<speed,"Enemy breaks own shield");
                            CenduTideCrests.onBasicHit(p,dummy);
                            h.assertTrue(CenduTideCrests.crests(p)==1 && ModShieldSystem.value(p)>31,"Shield refresh during ICD");
                        }
                        case 260 -> {
                            at(p,dummy,4);
                            hp[0]=JiarenManager.hp(dummy.getUUID());
                            CenduTideCrests.add(p,3);
                            data.setCooldown(q.getId(),0);
                            level.setBlockAndUpdate(BlockPos.containing(origin).offset(0,1,2),Blocks.STONE.defaultBlockState());
                            MeasureTide.input(p,new TideInputPayload(301,PRESS));
                        }
                        case 289 -> h.assertTrue(AbilityRuntime.channeling(p),"Hold to 29 ticks");
                        case 290 -> {
                            h.assertTrue(!AbilityRuntime.channeling(p) && data.getMana()==595 && CenduTideCrests.crests(p)==0
                                    && JiarenManager.hp(dummy.getUUID())==hp[0],"Auto release at 30, wall blocks body and wave");
                            level.setBlockAndUpdate(BlockPos.containing(origin).offset(0,1,2),Blocks.AIR.defaultBlockState());
                        }
                        case 296,306,316 -> {
                            var wall=origin.add(0,0,2);
                            var facing=new Vec3(0,0,1);
                            other.setPos(wall);
                            other.setYRot(0);
                            other.setXRot(0);
                            if (age==296) {
                                PlayerDataProvider.chooseCharacter(other,CharacterType.HANZE);
                                h.assertTrue(IceBarriers.spawnWall(AbilityRuntime.context(other,FirstGroupSkills.node("hanze",3)),
                                        wall,facing)!=null,"Spawn hostile ice");
                            } else if (age==306) {
                                PlayerDataProvider.chooseCharacter(other,CharacterType.RIVET);
                                RivetBarricades.spawn(other,wall,facing,level.getGameTime()+80);
                            } else {
                                PlayerDataProvider.chooseCharacter(other,CharacterType.SULAN);
                                WindWallSystem.createWall(other,PlayerDataProvider.get(other),60,false);
                            }
                            other.setPos(origin.add(3,0,2));
                            CenduTideCrests.add(p,3);
                            data.setCooldown(q.getId(),0);
                            hp[0]=JiarenManager.hp(dummy.getUUID());
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                        }
                        case 302,312,322 -> {
                            float loss=hp[0]-JiarenManager.hp(dummy.getUUID());
                            h.assertTrue(CenduTideCrests.crests(p)==0 && Math.abs(loss-(age==322?105:0))<.1,
                                    "Obstacle at "+age+" damage="+loss);
                            System.out.println("[TIDE-BLOCK] "+(age==302?"ice":age==312?"barricade":"wind")+" damage="+loss);
                            IceBarriers.clear(other);
                            RivetBarricades.remove(other,false);
                            WindWallSystem.clearFor(other.getUUID());
                        }
                        case 325 -> {
                            at(p,dummy,4.1);
                            at(p,minion,2.1);
                            hp[0]=JiarenManager.hp(dummy.getUUID());
                            data.setCooldown(q.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                        }
                        case 332 -> {
                            float loss=hp[0]-JiarenManager.hp(dummy.getUUID());
                            float minionLoss=minion.getMaxHealth()-minion.getHealth();
                            h.assertTrue(loss>104.9 && loss<105.1 && Math.abs(minionLoss-37.5)<.1 && CenduTideCrests.crests(p)==1,
                                    "One tip reward after minion: "+loss+" minion="+minionLoss+" crests="+CenduTideCrests.crests(p));
                            System.out.println("[TIDE-PIERCE] hero="+loss+" minion="+minionLoss+" crests=1");
                        }
                        case 338 -> {
                            minion.discard();
                            at(p,dummy,4.1);
                            JiarenManager.create(p);
                            var front=level.getEntitiesOfClass(Villager.class,new AABB(origin,origin.add(0,2,6)).inflate(2),
                                    v->v!=dummy && JiarenManager.isJiaren(v.getUUID())).getFirst();
                            extra[0]=front;
                            front.setNoGravity(true);
                            at(p,front,3.45);
                            hp[0]=JiarenManager.hp(dummy.getUUID());
                            data.setCooldown(q.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                        }
                        case 344 -> {
                            h.assertTrue(JiarenManager.hp(dummy.getUUID())==hp[0] && CenduTideCrests.crests(p)==2,
                                    "Front dummy stops physical thrust before second hero");
                            CenduTideCrests.clear(p);
                            at(p,extra[0],3.75);
                            data.setSkillLevel(skills.get(6).getId(),1);
                            data.setMana(700);
                            SkillSystem.cast(p,CharacterType.SLOT_R);
                        }
                        case 358 -> {
                            h.assertTrue(CenduTideCrests.crests(p)==1 && hp[0]>JiarenManager.hp(dummy.getUUID()),
                                    "Sweep rewards the outer contact");
                            System.out.println("[TIDE-MULTI] physical stopped by front, two outer targets, crests=1");
                        }
                        case 365 -> {
                            CenduTideCrests.clear(p);
                            CenduTideCrests.add(p,1);
                            h.assertTrue(data.getBuff(CenduTideCrests.BUFF_CREST_TIME)==CenduTideCrests.CREST_DURATION_TICKS,
                                    "Initial crest timer");
                        }
                        case 385 -> {
                            h.assertTrue(data.getBuff(CenduTideCrests.BUFF_CREST_TIME)<110,"Timer ticking down");
                            at(p,dummy,1.8);
                            CenduTideCrests.onBasicHit(p,dummy);
                            h.assertTrue(data.getBuff(CenduTideCrests.BUFF_CREST_TIME)==CenduTideCrests.CREST_DURATION_TICKS,
                                    "Shaft hit refreshes active crest timer");
                            CenduTideCrests.add(p,2);
                        }
                        case 400 -> {
                            h.assertTrue(CenduTideCrests.crests(p)==3 && data.getBuff(CenduTideCrests.BUFF_CREST_TIME)<115,
                                    "Full crests timer ticking");
                            at(p,dummy,3.8);
                            CenduTideCrests.onBasicHit(p,dummy);
                            h.assertTrue(CenduTideCrests.crests(p)==3 && data.getBuff(CenduTideCrests.BUFF_CREST_TIME)==CenduTideCrests.CREST_DURATION_TICKS,
                                    "Full-crest basic tip refreshes crest timer");
                        }
                        case 408 -> {
                            CenduTideCrests.clear(p);
                            dummy.setPos(origin.add(4,0,0));
                            if (extra[0]!=null) extra[0].setPos(origin.add(4,0,2));
                            other.setPos(origin.add(0,0,4.0));
                            other.setHealth(1.0f);
                            level.addNewPlayer(other);
                            data.setMana(700);
                            data.setCooldown(q.getId(),0);
                            SkillSystem.cast(p,CharacterType.SLOT_Q);
                        }
                        case 416 -> {
                            h.assertTrue(CenduTideCrests.crests(p)==1,"Lethal hero hit still grants crest: "+CenduTideCrests.crests(p));
                            if (level.players().contains(other)) level.removePlayerImmediately(other,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                        }
                        case 425 -> { cleanup.run(); h.succeed(); }
                    }
                } catch(Throwable error) { cleanup.run(); throw error; }
            });
        }
    }
}
