package com.myriad.game.hero.ranged;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.cendu.*;
import com.myriad.game.ModState;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Rank one, zero purchases. Both ultimates start with 90 ticks of a 110-tick Q left. */
public final class CenduUltimateChecks {
    private static double contact(ServerPlayer p,Villager target) {
        var from = p.getEyePosition().add(0,-.12,0);
        Vec3 dir = target.position().subtract(p.position()).multiply(1,0,1).normalize();
        var at = TideRange.surface(p,target.getBoundingBox(),from,from.add(dir.scale(7.0)),.4);
        return at == null ? -1 : at.distanceTo(from);
    }

    public static void run(GameTestHelper h) {
        boolean enabled=ModState.isEnabled(), training=TrainingMode.isEnabled();
        boolean free=TrainingMode.isNoMana(), noCd=TrainingMode.isNoCooldown();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        var level=h.getLevel();
        var chat = new java.util.ArrayList<String>();
        var p=CenduChecks.mockPlayer(h,v->{},msg->{
            if (msg.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc) chat.add(tc.getKey());
        });
        var origin=Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(7,4,6)));
        for(int z=-1;z<=10;z++) for(int x=-5;x<=5;x++)
            level.setBlockAndUpdate(BlockPos.containing(origin).offset(x,-1,z),Blocks.STONE.defaultBlockState());
        p.setPos(origin);
        p.setNoGravity(true);
        p.setYRot(0);
        p.setXRot(0);
        PlayerDataProvider.chooseCharacter(p,CharacterType.CENDU);
        var data=PlayerDataProvider.get(p);
        var skills=FirstGroupSkills.candidates("cendu");
        for(int index:new int[]{0,2,5,6}) data.setSkillLevel(skills.get(index).getId(),1);
        var dummies=new java.util.ArrayList<Villager>();
        for(int i=0;i<3;i++) {
            JiarenManager.create(p);
            var v=level.getEntitiesOfClass(Villager.class,new AABB(origin,origin.add(0,2,6)).inflate(2),
                    e->JiarenManager.isJiaren(e.getUUID()) && !dummies.contains(e)).getFirst();
            v.setNoGravity(true);
            dummies.add(v);
        }
        var first=dummies.getFirst();
        var second=dummies.get(1);
        var last=dummies.getLast();
        var q=MeasureTide.ID;
        double speed=p.getAttributeValue(ModAttributes.ATTACK_SPEED);
        double armor=50;
        var other=CenduChecks.mockPlayer(h,v->{});
        other.setNoGravity(true);
        other.setPos(origin.add(4,0,4));
        PlayerDataProvider.chooseCharacter(other,CharacterType.CHIXIAO);
        var wall=BlockPos.containing(origin).offset(0,0,3);
        var ledge=BlockPos.containing(origin).offset(0,-1,3);
        Runnable reset=()->{
            p.setPos(origin);
            p.setYRot(0);
            data.setMana(700);
            data.setCooldown(q,90);
            data.setCooldown(CloseCrossing.ID,0);
            data.setCooldown(BreakTide.ID,0);
            CenduTideCrests.clear(p);
            for(var v:dummies) v.setPos(origin.add(5,0,-1));
        };
        Runnable full=()->{
            CenduTideCrests.add(p,3);
            SkillSystem.cast(p,CharacterType.SLOT_R);
        };
        boolean[] done={false};
        float[] hp={0,0};
        Runnable cleanup=()->{
            done[0]=true;
            AbilityRuntime.clear(p);
            AbilityRuntime.clear(other);
            com.myriad.combat.effect.WindWallSystem.clearFor(other.getUUID());
            com.myriad.character.skills.hanze.IceBarriers.clear(other);
            com.myriad.character.skills.rivet.RivetBarricades.remove(other,false);
            if(level.players().contains(other)) level.removePlayerImmediately(other,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            level.getServer().getPlayerList().getPlayersByUUID().remove(other.getUUID());
            for(var v:dummies) v.discard();
            level.getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            TrainingMode.setEnabled(training);
            TrainingMode.setNoMana(free);
            TrainingMode.setNoCooldown(noCd);
            ModState.setEnabled(enabled);
        };
        for(int i=1;i<=620;i++) {
            int age=i;
            h.runAfterDelay(age,()->{
                if(done[0]) return;
                try {
                    AbilityRuntime.tick(p);
                    switch(age) {
                        case 1 -> {
                            reset.run();
                            first.setPos(origin.add(0,0,2));
                            second.setPos(origin.add(0,0,3.6+second.getBbWidth()*.5));
                            SkillSystem.cast(p,CharacterType.SLOT_R);
                        }
                        case 8 -> p.setYRot(180);
                        case 13 -> {
                            double inner=JiarenManager.MAX_HP-JiarenManager.hp(first.getUUID());
                            double edge=JiarenManager.MAX_HP-JiarenManager.hp(second.getUUID());
                            // Outer edge (tip) scales by KeepDistance Lv.1 TIP (1.06): 145 * 1.15 * 1.06 = 176.755
                            h.assertTrue(Math.abs(inner-145)<.1 && Math.abs(edge-176.755)<.2 && data.getCooldown(q)==90,
                                    "Locked sweep inner="+inner+" edge="+edge);
                        }
                        case 24 -> {
                            reset.run();
                            first.setPos(origin.add(0,0,1.8));
                            second.getAttribute(Attributes.SCALE).setBaseValue(1.5);
                            second.refreshDimensions();
                            second.setPos(origin.add(3.6,0,4.4));
                            last.setPos(origin.add(-2.2,0,3.2));
                            full.run();
                        }
                        case 46 -> {
                            for(var target:dummies) {
                                double value=contact(p,target);
                                System.out.println("[CENDU-R] width="+target.getBbWidth()+" Q="+value+" error="+Math.abs(value-CloseCrossing.PERFECT_TIP_LINE));
                                h.assertTrue(Math.abs(value-CloseCrossing.PERFECT_TIP_LINE)<.05,"Distance after sweep "+value);
                            }
                            h.assertTrue(data.getCooldown(q)==45 && data.getBuff("g1_cendu_pursuit")>0,"Remaining 90 -> 45 once");
                            data.setCooldown(q,0);
                            hp[0]=JiarenManager.hp(first.getUUID());
                            SkillSystem.cast(p,CharacterType.SLOT_E);
                        }
                        case 47 -> h.assertTrue(AbilityRuntime.channeling(p),"Pursuit still winding after 1");
                        case 48 -> h.assertTrue(!AbilityRuntime.channeling(p) && data.getBuff("g1_cendu_pursuit")==0
                                && Math.abs(hp[0]-JiarenManager.hp(first.getUUID())-115.5)<.2,"Pursuit MeasureTide actually contacts perfect (105*1.10=115.5)");
                        case 55,80 -> {
                            reset.run();
                            first.setPos(origin.add(0,0,1.8));
                            if (age==55) level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                            else level.setBlockAndUpdate(ledge,Blocks.AIR.defaultBlockState());
                            full.run();
                        }
                        case 77,102 -> {
                            h.assertTrue(first.getZ()-origin.z<2.51,"Wall or cliff stops push: "+(first.getZ()-origin.z));
                            level.setBlockAndUpdate(wall,Blocks.AIR.defaultBlockState());
                            level.setBlockAndUpdate(ledge,Blocks.STONE.defaultBlockState());
                        }
                        case 107 -> { reset.run(); full.run(); }
                        case 120 -> {
                            h.assertTrue(data.getCooldown(q)==90 && data.getBuff("g1_cendu_pursuit")==0
                                    && CenduTideCrests.crests(p)==0,"No hit no pursuit");
                            data.setSkillLevel(CloseCrossing.ID,0);
                            data.setSkillLevel(BreakTide.ID,1);
                            second.getAttribute(Attributes.SCALE).setBaseValue(1);
                            second.refreshDimensions();
                        }
                        case 125,155,185 -> {
                            first.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(armor);
                            reset.run();
                            first.setPos(origin.add(0,0,4));
                            if(age>=155) second.setPos(origin.add(0,0,6));
                            if(age>=185) last.setPos(origin.add(0,0,6));
                            full.run();
                        }
                        case 139,169,199 -> p.setYRot(180);
                        case 150,180,210 -> {
                            int remaining=data.getCooldown(q);
                            int expected=age==150?35:age==180?18:2;
                            double defense=first.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE);
                            System.out.println("[CENDU-R] heroes="+((age-120)/30)+" Q=90->"+remaining+" armor="+defense);
                            h.assertTrue(remaining==expected && data.getBuff("g1_cendu_flurry")>0
                                    && Math.abs(p.getAttributeValue(ModAttributes.ATTACK_SPEED)/speed-1.2)<.001,
                                    "Distinct heroes, full Q refund and attack speed, Q="+remaining);
                            h.assertTrue(Math.abs(defense-armor*.8)<.001 && p.getZ()-origin.z<4,"Stop at first, shred once");
                            CenduTideCrests.applyArmorShred(p,first);
                            h.assertTrue(Math.abs(first.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE)-defense)<.001,"Refresh only");
                        }
                        case 259 -> h.assertTrue(Math.abs(p.getAttributeValue(ModAttributes.ATTACK_SPEED)-speed)<.001
                                && first.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE)<armor,"Flurry ends before refreshed shred");
                        case 270 -> h.assertTrue(Math.abs(first.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE)-armor)<.001,"Shred expiry");
                        case 275 -> {
                            reset.run();
                            first.setPos(origin.add(0,0,4));
                            hp[0]=JiarenManager.hp(first.getUUID());
                            full.run();
                        }
                        case 289 -> data.setBuff("g1_stun",10);
                        case 300 -> {
                            h.assertTrue(JiarenManager.hp(first.getUUID())==hp[0] && data.getCooldown(q)==90,"No thrust after interruption");
                            data.setBuff("g1_stun",0);
                        }
                        case 305 -> {
                            reset.run();
                            ActionTime.apply(p.getUUID(),p.getUUID(),"r-test",.5,level.getGameTime()+60);
                            full.run();
                        }
                        case 329 -> h.assertTrue(AbilityRuntime.channeling(p) && CenduTideCrests.crests(p)==3,"Slow windup reserves crests");
                        case 339 -> h.assertTrue(AbilityRuntime.moving(p) && p.getZ()-origin.z<4,"Slow dash");
                        case 352 -> h.assertTrue(Math.abs(p.getZ()-origin.z-6)<.02 && data.getCooldown(q)==90
                                && data.getBuff("g1_cendu_flurry")==0,"Missed rush no refund");
                        case 370 -> {
                            reset.run();
                            first.setPos(origin.add(0,0,5));
                            hp[1]=JiarenManager.hp(first.getUUID());
                            level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                            level.setBlockAndUpdate(wall.above(),Blocks.STONE.defaultBlockState());
                            full.run();
                        }
                        case 399 -> {
                            h.assertTrue(JiarenManager.hp(first.getUUID())==hp[1] && data.getCooldown(q)==90,"Solid wall blocks both hits");
                            level.setBlockAndUpdate(wall,Blocks.AIR.defaultBlockState());
                            level.setBlockAndUpdate(wall.above(),Blocks.AIR.defaultBlockState());
                        }
                        case 405,435,465 -> {
                            reset.run();
                            first.setPos(origin.add(0,0,4));
                            second.setPos(origin.add(0,0,7));
                            hp[0]=JiarenManager.hp(first.getUUID());
                            hp[1]=JiarenManager.hp(second.getUUID());
                            var at=origin.add(0,0,2);
                            other.setPos(at);
                            other.setXRot(0);
                            other.setYRot(0);
                            if (age==405) {
                                PlayerDataProvider.chooseCharacter(other,CharacterType.HANZE);
                                com.myriad.character.skills.hanze.IceBarriers.spawnWall(
                                        AbilityRuntime.context(other,FirstGroupSkills.node("hanze",3)),at,new Vec3(0,0,1));
                            } else if (age==435) {
                                PlayerDataProvider.chooseCharacter(other,CharacterType.RIVET);
                                com.myriad.character.skills.rivet.RivetBarricades.spawn(other,at,new Vec3(0,0,1),level.getGameTime()+60);
                            } else {
                                PlayerDataProvider.chooseCharacter(other,CharacterType.SULAN);
                                // Wall lies between the actual impact and the rear hero, not behind the rush.
                                other.setPos(origin.add(0,0,5));
                                com.myriad.combat.effect.WindWallSystem.createWall(other,PlayerDataProvider.get(other),60,false);
                            }
                            other.setPos(origin.add(5,0,4));
                            full.run();
                        }
                        case 431,461,491 -> {
                            double loss=hp[0]-JiarenManager.hp(first.getUUID());
                            double back=hp[1]-JiarenManager.hp(second.getUUID());
                            if (age==491) h.assertTrue(com.myriad.combat.effect.WindWallSystem.firstEnemyHit(
                                    p,p.getEyePosition(),second.getEyePosition())!=null,"Wind wall in outgoing wave path");
                            System.out.println("[CENDU-R] barrier="+age+" loss="+loss+" back="+back);
                            h.assertTrue((age==491?loss>0:loss==0) && back==0,"Ice, barricade, wind at "+age+" damage="+loss+" back="+back);
                            com.myriad.character.skills.hanze.IceBarriers.clear(other);
                            com.myriad.character.skills.rivet.RivetBarricades.remove(other,false);
                            com.myriad.combat.effect.WindWallSystem.clearFor(other.getUUID());
                        }
                        case 500 -> {
                            reset.run();
                            data.setSkillLevel(BreakTide.ID,0);
                            data.setSkillLevel(CloseCrossing.ID,1);
                            other.setPos(origin.add(0,0,2));
                            level.addNewPlayer(other);
                            PlayerDataProvider.get(other).setBuff("g1_control_immune",80);
                            full.run();
                        }
                        case 522 -> {
                            h.assertTrue(Math.abs(other.getZ()-origin.z-2)<.02 && data.getCooldown(q)==45,
                                    "Control immunity prevents displacement without denying contact");
                            if(level.players().contains(other)) level.removePlayerImmediately(other,net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
                        }
                        case 525 -> {
                            reset.run();
                            chat.clear();
                            first.setPos(origin.add(0,0,2.0));
                            SkillSystem.cast(p,CharacterType.SLOT_R);
                        }
                        case 552 -> {
                            h.assertTrue(!chat.contains("message.myriad.cendu_error"),
                                    "Non-empowered CloseCrossing must not log distance-setting error: "+chat);
                            reset.run();
                            chat.clear();
                            first.setPos(origin.add(0,0,2.0));
                            full.run();
                        }
                        case 582 -> {
                            h.assertTrue(chat.contains("message.myriad.cendu_error"),
                                    "Empowered CloseCrossing logs distance-setting error: "+chat);
                            reset.run();
                            data.setSkillLevel(CloseCrossing.ID,0);
                            data.setSkillLevel(BreakTide.ID,1);
                            first.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(armor);
                            first.setPos(origin.add(0,0,4.0));
                            full.run();
                        }
                        case 612 -> {
                            h.assertTrue(Math.abs(p.getAttributeValue(ModAttributes.ATTACK_SPEED)/speed-1.2)<.001
                                    && Math.abs(first.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE)-armor*.8)<.01,
                                    "Flurry and armor shred active before training reset");
                            com.myriad.game.training.TrainingActions.apply(p,"reset_skills",false);
                            h.assertTrue(CenduTideCrests.crests(p)==0
                                    && Math.abs(p.getAttributeValue(ModAttributes.ATTACK_SPEED)-speed)<.001
                                    && Math.abs(first.getAttributeValue(ModAttributes.PHYSICAL_DEFENSE)-armor)<.01
                                    && data.getBuff("g1_cendu_flurry")==0 && data.getBuff("g1_cendu_pursuit")==0
                                    && data.getBuff("g1_cendu_guard")==0,
                                    "Training reset clears crests, flurry AS modifier, shred modifier, and all Cendu buffs");
                            cleanup.run();
                            h.succeed();
                        }
                    }
                } catch(Throwable e) { cleanup.run(); throw e; }
            });
        }
    }
}
