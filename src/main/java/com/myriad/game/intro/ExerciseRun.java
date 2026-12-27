package com.myriad.game.intro;

import com.myriad.character.CharacterActions;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.arena.*;
import com.myriad.game.lane.*;
import com.myriad.game.signal.*;
import com.myriad.player.*;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.intro.Island.*;

abstract class ExerciseRun {
    final Lesson lesson;
    final Exercise card;
    final ServerPlayer p;
    final PlayerData data;
    final Exercise.Mode mode;
    int age, ticks, stage, points, streak, longest, towers;
    boolean assisted, finished, resetWave;
    String detail="";
    Escort team;
    LivingEntity target;
    long signal;

    ExerciseRun(Lesson lesson,Exercise card,Exercise.Mode mode) {
        this.lesson=lesson;
        this.card=card;
        this.p=lesson.player;
        this.mode=mode;
        data=PlayerDataProvider.get(p);
        data.setLevel(8);
        data.ensureLevelRewards(8);
        data.setGold(10000);
        CharacterActions.upgradeSkill(p,lesson.course.skill());
        CharacterActions.upgradeSkill(p,lesson.course.ultimate());
        CharacterActions.applyChosenCharacter(p,data);
    }
    abstract void update();
    abstract String hint();
    void hit(LivingEntity who,boolean basic,String source) {}
    void cast(String skill) {}
    void arrow(com.myriad.character.skills.luoxia.LuoxiaBow.ShotContext shot) {}
    void heal(LivingEntity who) {}
    boolean farm(LivingEntity minion,ServerPlayer hitter) { return false; }
    void death(ServerPlayer victim,Entity killer) { if (victim==p) finish(false); }
    void towerHit() {}
    boolean canBreak(boolean core) { return false; }
    void destroyed(boolean core) { if (!core) towers++; }
    void action(String action) {}
    void tick() {
        if (finished) return;
        ticks++;
        age++;
        update();
    }
    void close() {
        if (team!=null) team.close();
        if (target!=null && !target.isRemoved()) target.discard();
        if (card.id().equals("p04")) VisionSystem.activateBrushes(java.util.Map.of());
        if (card.id().equals("p05")) MonsterManager.clearGenerated(p.level().getServer());
        if (card.id().equals("p07")) com.myriad.combat.effect.DeathRecaps.clear(p);
    }
    void finish(boolean terminal) {
        if (finished) return;
        finished=true;
        int score=card.challenge()?RecordBook.score(points,terminal):terminal?100:Math.min(59,stage*30);
        lesson.finish(this,score);
    }
    void note(String value) { p.sendSystemMessage(Component.literal(value),true); }
    void teleport(double z) { p.teleportTo(p.level(),.5,Y,z,Set.of(),0,9,true); p.setDeltaMovement(Vec3.ZERO); }
    void spawnWave(boolean newBuildings) {
        LaneSystem.trialWave(p.level(),new BlockPos(0,Y,28),new BlockPos(0,Y,TOWER),new BlockPos(0,Y,CORE),newBuildings);
    }
    void lane() {
        if (age%200==0) spawnWave(false);
        LaneSystem.trialTick(p.level(),false);
    }
    void spawnFarm() { target=LaneSystem.trialMinion(p.level(),new BlockPos(0,Y,13)); }
    void ally() { if (team==null) team=new Escort(p); }
    void rival(Vec3 pos) { ally(); if (team.enemy==null) team.enemy=team.spawn(false,pos); }
    boolean closeTo(Vec3 point, double range) { return p.position().distanceToSqr(point)<=range*range; }
    com.myriad.network.payload.TeamSignalsPayload.Entry order() {
        for (var entry:TeamSignals.activeSignalsFor(Faction.GUARDIAN,p.level())) {
            if (entry.serial()<=signal || !entry.sender().equals(p.getUUID())) continue;
            signal=entry.serial();
            return entry;
        }
        return null;
    }
}
