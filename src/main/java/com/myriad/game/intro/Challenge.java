package com.myriad.game.intro;

import static com.myriad.game.intro.Exercise.intro;
import com.myriad.player.PlayerHealthSystem;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.signal.TeamSignalKind;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.intro.Island.*;

/** Twenty scoring opportunities. Each new round retires the last target or its event window. */
final class Challenge extends ExerciseRun {
    private int round, node, window;
    private boolean rescueFailed;
    private boolean protectedNow, fired, struck, eligible, hitTower, towerFell, clean, terminal;
    private Vec3 warning, destination;
    private LuoxiaBow.ShotContext pending;
    private static final TeamSignalKind[] QUESTIONS={TeamSignalKind.GATHER,TeamSignalKind.ATTACK,
            TeamSignalKind.RETREAT,TeamSignalKind.HELP,TeamSignalKind.OBJECTIVE};

    Challenge(Lesson lesson, Exercise card, Exercise.Mode mode) {
        super(lesson,card,mode);
        switch (card.id()) {
            case "s1" -> spawnFarm();
            case "s3","s4" -> {
                target=JiarenManager.createPracticeTarget(p);
                target.setPos(at(0,card.id().equals("s3")?21:12));
                target.setNoGravity(true);
            }
            case "s5" -> { rival(at(3,18)); team.ally.snapTo(.5,Y,16.5,180,0); }
            case "s6" -> rival(at(0,16));
            case "s7" -> { teleport(29); spawnWave(true); }
            case "s8" -> { ally(); teleport(17); }
        }
    }

    private void mark(boolean pass) {
        if (pass) { points++; longest=Math.max(longest,++streak); }
        else streak=0;
    }
    private void round(int max,boolean end) {
        age=0;
        if (++round==max) finish(end);
    }
    @Override String hint() {
        String task=switch(card.id()) {
            case "s1" -> intro("last_hit")+Math.max(0,(limit(100)-age+19)/20)+intro("s");
            case "s2" -> intro("stay_on_the_platform_and_dodge_the");
            case "s3" -> intro("hit_the_near_target_sweet_spot_earns");
            case "s4" -> (node%2==0?intro("hit_the_dummy_with_a_basic_attack"):intro("cast_an_active_skill"))+" · "+(node+1)+"/4";
            case "s5" -> intro("heal_the_wounded_warden_and_survive");
            case "s6" -> intro("dodge_keep_distance_and_counterattack");
            case "s7" -> intro("wait_for_minions_take_the_tower_without");
            default -> destination!=null?intro("follow_your_ally_to_the_marker"):new String[]{intro("rally"),intro("attack_short"),intro("retreat"),intro("help"),intro("objective")}[Math.min(4,round)]+intro("ping_the_blue_flag");
        };
        return intro("round")+(round+1)+intro("separator")+points+"/20  "+task;
    }
    private int limit(int base) {
        return assisted || mode==Exercise.Mode.GUIDED ? base*3/2 : mode==Exercise.Mode.CHALLENGE ? base*4/5 : base;
    }
    @Override void update() {
        switch(card.id()) {
            case "s1" -> {
                if (age==1 && round>0) spawnFarm();
                if (age>=limit(100)) {
                    mark(false);
                    LaneSystem.trialTick(p.level(),true);
                    round(20,true);
                }
            }
            case "s2" -> {
                if (!closeTo(at(0,10),5)) { age=0; warning=null; return; }
                if (age==1) warning=p.position();
                circle();
                if (age>=limit(35)) {
                    boolean safe=!closeTo(warning,2);
                    mark(safe);
                    if (!safe) p.setHealth(Math.max(1,p.getHealth()-20));
                    round(20,true);
                }
            }
            case "s3" -> {
                if (fired && --window<=0) {
                    mark(false); mark(false);
                    fired=false;
                    round(10,true);
                }
            }
            case "s4" -> {
                if (age==1) data.clearSkillCooldowns();
                if (age>=limit(180)) { node=0; streak=0; round(5,true); }
            }
            case "s5" -> {
                team.move(team.ally,at(0,16),.3);
                if (age==1) {
                    data.clearSkillCooldowns();
                    team.ally.setHealth(team.ally.getMaxHealth()*.2f);
                    rescueFailed=protectedNow=false;
                }
                if (age>=limit(95)) {
                    DamageCalc.dealBasicDamage(team.enemy,team.ally,team.ally.getMaxHealth()*.28f,DamageCalc.Kind.TRUE);
                    boolean survived=!rescueFailed && team.ally.isAlive();
                    mark(protectedNow);
                    mark(survived);
                    round(10,survived);
                }
            }
            case "s6" -> duel();
            case "s7" -> tower();
            case "s8" -> orders();
        }
    }
    private void circle() {
        if (warning==null || age%3!=0) return;
        for (int i=0;i<16;i++) p.level().sendParticles(ParticleTypes.FLAME,warning.x+2*Math.sin(i*Math.PI/8),
                Y+.1,warning.z+2*Math.cos(i*Math.PI/8),1,0,0,0,0);
    }
    private void duel() {
        if (age==1) {
            teleport(10);
            warning=at(0,9.5);
            p.setHealth(p.getMaxHealth()*.3f);
            team.enemy.snapTo(.5,Y,16.5,180,0);
            team.enemy.setHealth(team.enemy.getMaxHealth()*.24f);
            data.clearSkillCooldowns();
            struck=eligible=false;
        }
        int start=limit(35);
        if (age<=start) circle();
        if (age==start) {
            eligible=true;
            boolean safe=!closeTo(warning,2);
            mark(safe);
            if (!safe) p.setHealth(Math.max(1,p.getHealth()-90));
            mark(team.enemy.distanceTo(p)>=3 && team.enemy.distanceTo(p)<=12);
        } else if (age>start) {
            team.move(team.enemy,p.position(),2);
            if (team.enemy.distanceTo(p)<3 && age%limit(35)==0) VanillaMeleeAttack.tryAuthoritativeMelee(team.enemy);
        }
        if (age>=limit(220)) { mark(struck); mark(false); round(5,terminal); }
    }
    private void tower() {
        if (resetWave) {
            resetWave=false;
            LaneSystem.trialTick(p.level(),true);
            teleport(29);
            PlayerHealthSystem.fill(p);
            spawnWave(true);
        }
        if (towerFell || age>=limit(340)) {
            mark(eligible); mark(hitTower); mark(!struck && hitTower); mark(towerFell);
            terminal|=towerFell && hitTower && !struck && eligible;
            towerFell=eligible=hitTower=struck=false;
            resetWave=true;
            round(5,terminal);
            return;
        }
        lane();
    }
    private void orders() {
        if (destination==null) {
            var message=order();
            if (message==null) return;
            clean=message.position().distanceToSqr(at(2,FLAG))<=25;
            eligible=message.kind()==QUESTIONS[round].ordinal();
            destination=at(round%2==0?-1:1,FLAG);
            if (clean && eligible) note(intro("warden_on_it_follow_me_to_the"));
            else { mark(clean); mark(eligible); mark(false); mark(false); destination=null; round(5,true); }
            age=0;
            return;
        }
        team.move(team.ally,destination,.7);
        boolean arrived=team.ally.distanceToSqr(destination)<3;
        if (arrived && (closeTo(destination,4) || age>limit(150))) {
            mark(clean); mark(eligible); mark(true); mark(closeTo(destination,4));
            destination=null;
            team.ally.snapTo(-4,Y,16,0,0);
            round(5,true);
        } else if (!arrived && age>180) {
            note(intro("path_blocked_try_again"));
            destination=null;
            team.ally.snapTo(-4,Y,16,0,0);
        }
    }

    @Override boolean farm(LivingEntity minion,ServerPlayer hitter) {
        if (finished || !card.id().equals("s1") || minion!=target) return false;
        mark(hitter==p);
        target=null;
        round(20,true);
        return false;
    }
    @Override void arrow(LuoxiaBow.ShotContext shot) {
        if (finished || !card.id().equals("s3")) return;
        if (fired) { mark(false); mark(false); round(10,true); }
        pending=shot;
        fired=true;
        window=40;
    }
    @Override void hit(LivingEntity who,boolean basic,String source) {
        if (finished) return;
        switch(card.id()) {
            case "s3" -> {
                if (who==target && fired && basic && pending==LuoxiaBow.currentShot()) {
                    mark(true); mark(LuoxiaBow.currentShot().sweetSpot());
                    fired=false;
                    round(10,true);
                }
            }
            case "s4" -> { if (basic && who==target && node%2==0) combo(); }
            case "s6" -> { if (eligible && who==team.enemy) struck=true; }
            case "s7" -> {
                if (!LaneSystem.isTower(who)) return;
                if (!hitTower) eligible=LaneSystem.hasEscort(p,who);
                hitTower=true;
            }
        }
    }
    private void combo() { mark(true); if (++node==4) { node=0; round(5,true); } }
    @Override void cast(String skill) { if (!finished && card.id().equals("s4") && node%2==1) combo(); }
    @Override void heal(LivingEntity who) { if (team!=null && who==team.ally && !rescueFailed) protectedNow=true; }
    @Override void towerHit() { struck=true; }
    @Override void death(ServerPlayer victim,Entity killer) {
        if (finished) return;
        if (card.id().equals("s5") && victim==team.ally) { rescueFailed=true; return; }
        if (card.id().equals("s6") && eligible && victim==team.enemy && killer==p) {
            mark(true); mark(true);
            terminal=true;
            eligible=false;
            round(5,true);
        } else if (victim==p || team!=null && victim==team.ally) finish(false);
    }
    @Override boolean canBreak(boolean core) { return card.id().equals("s7") && !core; }
    @Override void destroyed(boolean core) { if (!core) towerFell=true; }
}
