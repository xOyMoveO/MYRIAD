package com.myriad.game.intro;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.Faction;
import com.myriad.game.arena.*;
import com.myriad.game.lane.*;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.player.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import static com.myriad.game.intro.Island.*;

final class Chapter extends ExerciseRun {
    private boolean lock, involved, rally, recalled, recap, down;
    private int sharedGold, sharedXp;

    Chapter(Lesson lesson,Exercise card,Exercise.Mode mode) {
        super(lesson,card,mode);
        switch (card.id()) {
            case "p01" -> {
                ally();
                team.ally.snapTo(-1,Y,12,0,0);
                sharedGold=data.getGold();
                sharedXp=data.getXp();
                spawnFarm();
            }
            case "p03" -> {
                teleport(20);
                LaneSystem.trialOuter(p.level(),new BlockPos(0,Y,39));
                LaneSystem.trialWave(p.level(),new BlockPos(0,Y,28),new BlockPos(0,Y,TOWER),new BlockPos(0,Y,CORE),true);
            }
            case "p04" -> {
                rival(at(0,21));
                VisionSystem.trialBrush(p.level(),new BlockPos(-3,Y-1,13),new BlockPos(3,Y+3,17));
                for(int x=-3;x<=3;x++) for(int z=13;z<=17;z++)
                    p.level().setBlock(new BlockPos(x,Y-1,z),Blocks.MOSS_BLOCK.defaultBlockState(),2);
                TacticalSupplySystem.buy(p,"scout_totem");
            }
            case "p05","p06","p08" -> ally();
            case "p07" -> { ally(); p.setHealth(p.getMaxHealth()*.6f); }
        }
    }

    @Override String hint() {
        return (stage+1)+"/3  "+(detail.isEmpty()?card.goals().get(stage):detail);
    }
    private void next() {
        if (stage==2) { finish(true); return; }
        stage++;
        age=0;
        detail="";
    }
    @Override void update() {
        switch(card.id()) {
            case "p01" -> farm();
            case "p02" -> {
                int n=data.firstGroupAttribute("strength");
                if (stage==0 && n>0 || stage==1 && n>=4 && data.specialization("strength")!=0 || stage==2 && n>=8) next();
                if (stage==1) detail="力量 "+n+" 阶 · 下阶 "+FirstGroupGrowth.price("strength",n)+" 金，四阶选专精";
            }
            case "p03" -> push();
            case "p04" -> vision();
            case "p05" -> jungle();
            case "p06" -> signals();
            case "p07" -> survival();
            case "p08" -> combat();
        }
    }

    private void farm() {
        if (stage==0 && target!=null && target.isAlive()) {
            team.move(team.ally,target.position(),2.1);
            if (age>20 && p.distanceTo(target)<11 && team.ally.distanceTo(target)<2.6)
                VanillaMeleeAttack.tryAuthoritativeMelee(team.ally);
        } else if (stage==1 && age==1) {
            note("共享收益  "+(data.getGold()-sharedGold)+" 金  "+(data.getXp()-sharedXp)+" 经验");
            sharedGold=data.getGold();
            sharedXp=data.getXp();
            team.move(team.ally,at(-4,12),.5);
            spawnFarm();
        } else if (stage==2) {
            detail="补刀 +"+(data.getGold()-sharedGold)+" 金 +"+(data.getXp()-sharedXp)+" 经验 · 走到青旗";
            if (closeTo(at(0,FLAG),4)) next();
        }
        if (stage<2 && age>4 && (target==null || !target.isAlive())) spawnFarm();
    }
    @Override boolean farm(LivingEntity mob,ServerPlayer hitter) {
        if (mob!=target || !card.id().equals("p01")) return false;
        if (stage==0 && hitter==team.ally && p.distanceTo(mob)<=12 || stage==1 && hitter==p) {
            next();
            return true;
        }
        return false;
    }

    private void push() {
        if (stage==0) {
            lock|=LaneSystem.trialLock(p);
            if (lock) {
                detail="塔已锁定你，退回青旗前";
                if (p.getZ()<22) next();
            }
        }
        if (stage==0) LaneSystem.trialTick(p.level(),false);
        else {
            if (stage==1 && age==1) spawnWave(false);
            lane();
        }
    }
    @Override boolean canBreak(boolean core) {
        return switch(card.id()) {
            case "p03" -> core ? stage==2 : stage==1;
            case "p08" -> stage==2 && (!core || towers>=1);
            default -> false;
        };
    }
    @Override void destroyed(boolean core) {
        super.destroyed(core);
        if (core || card.id().equals("p03") && towers==2) next();
    }

    private void vision() {
        var level=p.level();
        boolean inside=VisionSystem.brushAt(p.position())!=null;
        if (stage==0 && inside && !VisionSystem.personallySeesHero(team.enemy,p)) next();
        if (stage==1 && TacticalSupplySystem.wardPositions(level,Faction.GUARDIAN).stream()
                .anyMatch(pos -> VisionSystem.brushAt(pos)!=null)) {
            next();
            team.enemy.snapTo(.5,Y,15.5,0,0);
            TacticalSupplySystem.clearPlayer(p);
        }
        if (stage==2 && !inside && TacticalSupplySystem.hasActiveTrueSight(p)
                && VisionSystem.personallySeesHero(p,team.enemy)) next();
    }

    private void jungle() {
        if (target!=null) MonsterManager.tick(p.level());
        if (stage==0 && target==null && p.getZ()>=22) {
            var pos=new BlockPos(0,Y,32);
            MonsterManager.spawn(p.level(),pos,MonsterType.FROST_HARE);
            for (var entity:p.level().getAllEntities()) if (entity instanceof LivingEntity mob && MonsterManager.isMonster(mob)) target=mob;
        }
        if (stage==0 && target!=null && VisionSystem.personallySeesPoint(p,target.position()) && p.hasLineOfSight(target)) next();
        else if (stage==1) {
            if (target==null || !target.isAlive()) { target=null; stage=0; return; }
            var cmd=order();
            if (cmd!=null && cmd.kind()==TeamSignalKind.OBJECTIVE.ordinal() && cmd.position().distanceToSqr(target.position())<25) next();
        } else if (stage==2) {
            if (!target.isAlive()) { if (involved) next(); else { stage=0; target=null; } return; }
            team.move(team.ally,target.position(),2);
            if (involved && team.ally.distanceTo(target)<3 && age%20==0) VanillaMeleeAttack.tryAuthoritativeMelee(team.ally);
        }
    }

    private void signals() {
        if (stage==0 && team.ordered()) { next(); note("守星者 · 正在前往"); }
        if (stage==1 && team.arrive()) next();
        if (stage==2) {
            var cmd=order();
            if (cmd!=null && cmd.kind()==TeamSignalKind.RETREAT.ordinal() && cmd.position().z<FLAG) rally=true;
            if (rally) {
                team.move(team.ally,at(-1,11),1);
                if (team.ally.getZ()<14 && p.getZ()<15) next();
            }
        }
    }

    void recalled() { recalled=true; }
    @Override void action(String action) { if ("recap".equals(action) && down) recap=true; }
    private void survival() {
        if (stage==0 && recalled) next();
        if (stage==1 && !down && p.getZ()>=15) {
            rival(at(1,17));
            DamageCalc.dealBasicDamage(team.enemy,p,5000,DamageCalc.Kind.PHYSICAL);
        }
        if (stage==1 && down && recap) next();
        if (stage==2) {
            team.move(team.ally,at(0,4),1);
            if (team.ally.getZ()<7 && p.distanceTo(team.ally)<4) next();
        }
    }

    private void combat() {
        if (stage==0 && data.firstGroupAttribute("strength")>0) next();
        if (stage==1 && !rally) {
            rally=team.ordered();
            if (rally) note("守星者 · 已收到集合");
            return;
        }
        if (!rally) return;
        if (team.enemy==null) {
            if (!team.arrive()) return;
            rival(at(-2,35));
            team.second=team.spawn(false,at(2,35));
            spawnWave(true);
        }
        team.fight(stage==2);
        team.move(team.second,p.position(),2);
        if (team.second.distanceTo(p)<3 && ticks%(mode==Exercise.Mode.CHALLENGE?24:48)==0)
            VanillaMeleeAttack.tryAuthoritativeMelee(team.second);
        lane();
    }
    @Override void hit(LivingEntity who,boolean basic,String source) {
        if (card.id().equals("p08") && stage==1 && rally && (who==team.enemy || who==team.second)) next();
        if (card.id().equals("p05") && stage==2 && who==target) involved=true;
    }
    @Override void death(ServerPlayer victim,Entity killer) {
        if (victim!=p) return;
        if (card.id().equals("p07") && stage==1) {
            down=true;
            detail="按 {recap} 查看本次死亡回顾";
            teleport(15);
        } else finish(false);
    }
}
