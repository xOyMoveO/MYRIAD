package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.GameManager;
import com.myriad.game.GlobalBalance;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiDuelTactics;
import com.myriad.game.ai.tactics.AiBranches;
import com.myriad.game.arena.CherryRiftMonsterEntity;
import com.myriad.game.arena.MatchBalance;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.duel.DuelBots;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Exercise actual inputs against another seat, including the counterplay windows. */
final class TwinControlChecks {
    private static final int W=1, E=2, R=3;
    private static AiHeroPlayer setup(AiPolicyFixture f,int mask,double range) {
        var choices=AiBranches.fromMask(mask);
        var plan=DuelBots.loadout(CharacterType.HUZUO,CharacterType.LUOXIA,
                new AiDuelTactics(AiDifficulty.HARD,null),choices);
        return f.fixedTwins(choices,range,plan,AiDifficulty.HARD);
    }

    private static CherryRiftMonsterEntity hare(AiHeroPlayer p, BlockPos at) {
        MonsterManager.spawn(p.level(),at,MonsterType.CHERRY_FROST_HARE);
        return p.level().getEntitiesOfClass(CherryRiftMonsterEntity.class,new AABB(at).inflate(.5),
                t->MonsterManager.typeOf(t)==MonsterType.CHERRY_FROST_HARE).getFirst();
    }

    private static void clearCamp(AiPolicyFixture f,AiHeroPlayer p,CherryRiftMonsterEntity mob) {
        var data=PlayerDataProvider.get(p);
        var tempo=GameManager.combatTempo();
        var type=MonsterManager.typeOf(mob);
        int gold=data.getGold(), xp=data.getXp();
        int reward=GlobalBalance.goldIncome(MatchBalance.farmReward(p,tempo.supply().campGold(type.goldFor(tempo)),false));
        int experience=MatchBalance.farmReward(p,tempo.supply().campXp(type.xpFor(tempo)),true);
        for (int tick=0;tick<360 && mob.isAlive();tick++) {
            f.face(mob.getBoundingBox().getCenter());
            if (TwinControls.read(p).canAttack()) TwinControls.press(p,5);
            f.drive(1);
        }
        f.check(!mob.isAlive() && !MonsterManager.isMonster(mob),"Clear a registered camp by real attacks, distance="+p.distanceTo(mob));
        f.check(data.getGold()-gold==reward && data.getXp()-xp==experience,
                "Single camp settlement " + (data.getGold()-gold) + "/" + (data.getXp()-xp)
                        + " vs " + reward + "/" + experience);
    }

    /** Two real camps on a flat fixture. Drive both routes with the same player tick and ordinary reward rules. */
    private static void camps(AiPolicyFixture f,boolean stage) {
        var p=f.setup("huzuo",false,6);
        var data=PlayerDataProvider.get(p);
        data.setLevel(4);
        data.setXp(0);
        data.setGold(500);
        data.resetMatchGoldEarned(500);
        data.setMana(400);
        data.refundAllSkillPointsForTraining();
        data.setSkillLevel("huzuo_duet",2);
        data.setSkillLevel("huzuo_dart",2);
        data.setSkillLevel("huzuo_double",1);
        data.setSkillLevel("huzuo_bridge",1);
        data.setSkillPoints(0);
        for (String key:FirstGroupGrowth.ATTRIBUTES) {
            data.setFirstGroupAttribute(key,0);
            data.setSpecialization(key,0);
        }
        FirstGroupGrowth.initialize(p,data);
        p.setHealth(p.getMaxHealth());
        f.target().setPos(403.5,64,92.5);
        p.setPos(318.5,64,92.5);
        f.drive(1);
        var t=TwinControls.read(p);
        long start=f.now();
        if (stage) {
            f.face(new Vec3(349.5,64,92.5));
            f.check(TwinControls.order(p,4),"Open the command wheel");
            f.drive(TwinRules.HOLD_TICKS);
            f.check(TwinControls.order(p,TwinRules.wheelKey(1)),"Send Hu Wei to the second camp");
        }
        var first=hare(p,new BlockPos(322,64,92));
        var second=hare(p,new BlockPos(351,64,92));
        f.face(first.getBoundingBox().getCenter());
        f.check(TwinControls.press(p,W),"Open with a runner");
        f.drive(10);
        f.check(TwinControls.press(p,W) && MonsterManager.modHealth(first)<MonsterManager.modMaxHealth(first),
                "The same landing pulse damages a neutral target");
        clearCamp(f,p,first);
        long cleared=f.now();
        if (stage) {
            for (int tick=0;tick<160 && t.positioning();tick++) f.drive(1);
            f.check(t.partner().distanceTo(second.position())<3 && MonsterManager.modHealth(second)==MonsterManager.modMaxHealth(second),
                    "A staged partner never attacks " + t.partner());
            int cooldown=data.getCooldown("huzuo_double");
            f.check(cooldown>0 && TwinControls.press(p,4),"Start manual remote handoff");
            f.drive(9);
            f.check(!t.wei(),"Wait for the full transfer");
            f.drive(1);
            f.check(t.wei() && data.getCooldown("huzuo_double")==0
                    && data.getCooldown("huzuo_double_reserve")==cooldown-10,
                    "Hu Wei has a separate W and inherits no reset");
        } else {
            f.face(second.getEyePosition());
            for (int tick=0;tick<160 && p.distanceTo(second)>5.5;tick++) {
                p.motion().submitMove(new MoveInput(1,0,true,true,false),f.now());
                f.drive(1);
            }
            f.check(p.distanceTo(second)<=5.5,"Sprint into dart range");
        }
        long ready=f.now();
        clearCamp(f,p,second);
        com.myriad.Myriad.LOGGER.info("[twin-camps] staged={} first={} transfer={} total={} gold={} xp={}",
                stage,cleared-start,ready-cleared,f.now()-start,data.getGold()-500,data.getXp());
    }

    private static void farTransfer(AiPolicyFixture f) {
        var p=setup(f,0,6);
        var t=TwinControls.read(p);
        f.face(new Vec3(356.5,64,92.5));
        f.check(TwinControls.order(p,4),"Open wheel for far handoff");
        f.advance(TwinRules.HOLD_TICKS);
        f.check(TwinControls.order(p,TwinRules.wheelKey(1)),"Stage reserve at the far end");
        for (int tick=0;tick<150 && t.positioning();tick++) f.advance(1);
        p.setPos(315.5,64,92.5);
        f.check(p.position().distanceTo(t.partner())>40 && TwinControls.press(p,4),"Far handoff");
        f.advance(10);
        var data=PlayerDataProvider.get(p);
        data.setBuff("g1_stun",2);
        f.advance(1);
        f.check(t.free() && !t.wei(),"Crowd control interrupts the transfer");
        data.setBuff("g1_stun",0);
        f.check(TwinControls.press(p,4),"Restart after interruption");
        f.advance(29);
        f.check(!t.wei(),"Far warning has to finish");
        f.advance(1);
        f.check(t.wei() && !t.canSwap() && !t.canUlt(),"No immediate swap back or ultimate");
        f.advance(40);
        f.check(t.canUlt() && !t.canSwap(),"Ultimate lock ends before the transfer cooldown");
    }

    private static void piercingDart(AiPolicyFixture f) {
        var p=setup(f,0,6);
        var first=f.target();
        var second=f.hero("hanze");
        var start=p.position();
        second.setPos(start.add(8,0,0));
        float a=first.getHealth(), b=second.getHealth();
        f.check(TwinControls.press(p,0),"Cast through two opponents");
        f.advance(12);
        f.check(first.getHealth()<a && second.getHealth()<b,"Both targets on the line are hit");
        f.check(TwinControls.press(p,0),"One rope after piercing");
        f.advance(6);
        f.check(Math.abs(p.distanceTo(first)-4)<.2 && Math.abs(p.distanceTo(second)-8)<.2,
                "Only the first hero is pulled");
        f.check(!TwinControls.press(p,0),"Later hits cannot grant a third cast");
    }

    static void run(AiPolicyFixture f) {
        piercingDart(f);
        farTransfer(f);
        camps(f,false);
        camps(f,true);
        var p=setup(f,0,4);
        float hp=f.target().getHealth();
        f.check(TwinControls.press(p,W),"Launch paper");
        f.advance(12);
        float mana=PlayerDataProvider.get(p).getMana();
        f.check(f.target().getHealth()==hp && TwinControls.press(p,W),"Only a manual exchange attacks");
        f.check(PlayerDataProvider.get(p).getMana()==mana && f.target().getHealth()<hp
                && AbilityRuntime.isSlowed(f.target()),"Free W exchange hits and slows at landing");

        p=setup(f,0,4);
        hp=f.target().getHealth();
        f.check(TwinControls.press(p,W),"Launch breakable paper");
        f.advance(8);
        var runner=TwinState.actors(p).stream().filter(a->!TwinState.isPartner(a)).findFirst().orElseThrow();
        TwinState.hurtActor(runner,f.target(),1);
        f.check(!TwinControls.press(p,W) && f.target().getHealth()==hp,"Broken paper cannot detonate");

        p=setup(f,0,6);
        f.check(TwinControls.press(p,E),"Enemy can anchor the bridge on open ground");
        f.drive(12);
        var victim=PlayerDataProvider.get(f.target());
        f.check(victim.getBuff("g1_root")>0,"Trip on arrival " + p.position() + " vs " + f.target().position() + " line " + TwinControls.read(p).bridgeEnd());
        AbilityRuntime.cleanseRoot(f.target());
        f.advance(4);
        f.check(victim.getBuff("g1_root")==0,"A cleansed target cannot trip twice on one line");

        p=setup(f,2,3);
        int rank=PlayerDataProvider.get(p).skillLevel("huzuo_masks");
        hp=f.target().getHealth();
        f.check(TwinControls.press(p,E) && f.target().getHealth()<hp
                && SilenceSystem.remaining(f.target())==TwinRules.silence(rank),"Close mask pulse silences");
        SilenceSystem.cleanse(f.target());
        p=setup(f,2,4);
        hp=f.target().getHealth();
        f.check(TwinControls.press(p,E) && f.target().getHealth()==hp
                && !SilenceSystem.isSilenced(f.target()),"Stay outside the mask pulse");

        for (boolean escape:new boolean[]{false,true}) {
            p=setup(f,0,4);
            f.check(TwinControls.press(p,R),"Start single-target opening");
            f.advance(9);
            f.check(PlayerDataProvider.get(f.target()).getBuff("g1_stun")==0,"Warning before stun");
            if (escape) f.target().setPos(f.target().position().add(3.5,0,0));
            f.advance(1);
            f.check((PlayerDataProvider.get(f.target()).getBuff("g1_stun")>0)!=escape,"Dodge first beat by leaving");

            p=setup(f,4,3);
            f.check(TwinControls.press(p,R),"Start paper stage");
            f.advance(7);
            f.check(AbilityRuntime.isSlowed(f.target()),"Stage opens with a slow");
            if (escape) f.target().setPos(p.position().add(5,0,0));
            f.advance(19);
            f.check(PlayerDataProvider.get(f.target()).getBuff("g1_root")==0,"A full second to escape");
            f.advance(1);
            f.check((PlayerDataProvider.get(f.target()).getBuff("g1_root")>0)!=escape,"Second beat rechecks the area");
        }
    }
}
