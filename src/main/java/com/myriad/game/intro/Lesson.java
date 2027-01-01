package com.myriad.game.intro;

import static com.myriad.game.intro.Exercise.intro;
import com.myriad.Myriad;
import com.myriad.game.BaseRules;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.signal.TeamSignals;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.CharacterActions;
import com.myriad.game.Faction;
import com.myriad.game.arena.JiarenManager;
import com.myriad.network.BattleSnapshots;
import com.myriad.player.*;
import java.io.IOException;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import static com.myriad.game.intro.Course.Step.*;

final class Lesson {
    static final int Y = 128;
    final ServerPlayer player;
    final Course course;
    private final TrialStore store;
    private final TrialStore.Progress progress;
    private Course.Cursor cursor;
    private LivingEntity dummy;
    private Escort escort;
    private boolean bought, drank, advanceWave, respawn;
    private int waveTicks, ultToken;
    private final boolean repeat;
    private double retreat;
    private boolean debug, assisted, protectedAlly;
    private int phaseTicks;
    ExerciseRun run;
    private String outcome;
    private String lastHint;
    private boolean support() { return course.hero().equals("qingluo"); }
    private boolean archer() { return course.hero().equals("luoxia"); }
    private String pendingSave;

    Lesson(ServerPlayer player, Course course, TrialStore store, TrialStore.Progress progress) {
        this.player = player;
        this.course = course;
        this.store = store;
        this.progress = progress;
        this.repeat = progress.practised.contains(course.id());
        var level = player.level();
        Island.build(level);
        Trial.stage(intro("preparing_hero"));
        reset(safeCheckpoint(progress.checkpoint));
        if (!Trial.aborting()) {
            progress.started=true;
            save(safeCheckpoint(progress.checkpoint));
        }
        publish();
    }

    private String safeCheckpoint(String id) {
        if (!Set.of("LEARN","CAST","POWER","GATHER").contains(id)) return "";
        return course.steps().contains(Course.Step.valueOf(id)) ? id : "";
    }

    void close() {
        if (run!=null) run.close();
        run=null;
        if (escort!=null) escort.close();
        escort=null;
        LaneSystem.trialTick(player.level(),true);
        TacticalSupplySystem.clearPlayer(player);
        TeamSignals.clear();
        JiarenManager.clearOwned(player);
        PlayerLifecycleSystem.clearMatchPlayerState(player);
    }

    void reset(String checkpoint) {
        close();
        bought=drank=advanceWave=respawn=false;
        waveTicks=ultToken=phaseTicks=0;
        protectedAlly=false;
        retreat=0;
        dummy=null;
        PlayerLifecycleSystem.resetForHostSession(player);
        var data = PlayerDataProvider.get(player);
        data.setCharacterId(course.hero());
        data.setFaction(Faction.GUARDIAN);
        data.setLevel(support() ? 4 : 2);
        data.ensureLevelRewards(data.getLevel());
        data.setGold(800);
        CharacterActions.applyChosenCharacter(player, data);
        CharacterActions.upgradeSkill(player, course.prelearn());
        cursor = new Course.Cursor(course, checkpoint);
        if (step()==DRILL) {
            var card=Exercise.all().get(course.id());
            outcome=null;
            returnToPath();
            run=card.challenge()?new Challenge(this,card,progress.mode)
                    :card.id().equals("p06")?new Cooperation(this,card,progress.mode):new Chapter(this,card,progress.mode);
            if (run instanceof Cooperation) run.assisted=assisted;
            BattleSnapshots.syncPlayerHud(player,true);
            publish();
            return;
        }
        if (support()) { CharacterActions.upgradeSkill(player,course.skill()); CharacterActions.upgradeSkill(player,"g2_qingluo_ma"); }
        else if (step() == CAST || step() == POWER || step()==GATHER) CharacterActions.upgradeSkill(player, course.skill());
        if (step()==GATHER) FirstGroupGrowth.buy(player,data,"strength");
        returnToPath();
        if (support()) {
            escort=new Escort(player);
            if (step()!=GATHER) escort.patients();
        } else {
            dummy = JiarenManager.createPracticeTarget(player);
            if (dummy == null) throw new IllegalStateException("No trial target");
            dummy.setPos(.5,Y,12.5);
            dummy.setNoGravity(true);
        }
        BattleSnapshots.syncPlayerHud(player,true);
        publish();
    }

    private void returnToPath() {
        player.teleportTo(player.level(),.5,Y,step()==MOVE ? .5 : 10,Set.of(),0,8,true);
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
    }

    Course.Step step() { return cursor.current(); }
    void tick() {
        if (respawn) { reset(safeCheckpoint(progress.checkpoint)); return; }
        BaseRules.tick(player);
        boolean branch = run instanceof Cooperation coop && coop.onBranch(player);
        if (player.getY()<Y-2 || !branch && Math.abs(player.getX())>Island.width(player.getBlockZ())+.4
                || player.getZ() < -5 || player.getZ()>78) returnToPath();
        if (run!=null) {
            if (step()==DRILL) {
                run.tick();
                if (!run.finished && !run.hint().equals(lastHint)) publish();
            }
            return;
        }
        if (player.getZ() >= 8) advance(MOVE,0);
        if (PlayerDataProvider.get(player).skillLevel(course.skill())>0) advance(LEARN,0);
        if (PlayerDataProvider.get(player).firstGroupAttribute("strength")>0) advance(POWER,0);
        if (bought) advance(BUY,0);
        if (drank) advance(DRINK,0);
        phaseTicks++;
        if (assisted && phaseTicks%40==0) PlayerDataProvider.get(player).clearSkillCooldowns();
        if (support() && escort!=null && escort.second!=null) {
            escort.attend();
            if (step()==RESCUE) {
                if (phaseTicks==1) escort.second.setHealth(escort.second.getMaxHealth()*.18f);
                if (phaseTicks%60==0) escort.second.setHealth(Math.min(escort.second.getHealth(),escort.second.getMaxHealth()*.28f));
            } else if (phaseTicks%50==0) escort.ally.setHealth(Math.min(escort.ally.getHealth(),escort.ally.getMaxHealth()*.55f));
            if (step()==GATHER) escort.depart();
        }
        if (step()==GATHER && escort==null) {
            JiarenManager.clearOwned(player);
            dummy=null;
            escort=new Escort(player);
        }
        if (step()==GATHER && escort.ordered()) advance(GATHER,0);
        if (step()==ARRIVE) {
            if (escort.arrive()) {
                advance(ARRIVE,0);
                var data=PlayerDataProvider.get(player);
                data.setLevel(4);
                data.ensureLevelRewards(4);
                if (data.skillLevel(course.ultimate())==0) CharacterActions.upgradeSkill(player,course.ultimate());
                CharacterActions.applyChosenCharacter(player,data);
                if (course.steps().contains(TOWER)) wave(true);
                if (support()) escort.ally.setHealth(escort.ally.getMaxHealth()*.4f);
            } else if (escort.stuck()) {
                reset("GATHER");
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(intro("ally_blocked_rally_again")),true);
            }
        }
        if (step()==BACKSTEP || step()==KILL || step()==PROTECT) {
            escort.fight(false);
            if (assisted && phaseTicks%60==0) PlayerHealthSystem.fill(player);
            if (step()==BACKSTEP && retreat>0 && player.distanceTo(escort.enemy)>retreat+1.5) advance(BACKSTEP,0);
            if (step()==PROTECT && !protectedAlly && phaseTicks%60==0) escort.ally.setHealth(escort.ally.getMaxHealth()*.45f);
        }
        if (step()==ULT || step()==TOWER || step()==CORE) {
            if (advanceWave && escort.enemy!=null) escort.removeEnemy();
            escort.fight(advanceWave);
            if (++waveTicks%220==0) wave(false);
            LaneSystem.trialTick(player.level(),false);
        }
        if (dummy != null) {
            double x=.5+(step()==TRACK ? 3*Math.sin(phaseTicks*(assisted?.018:phaseTicks<100?.035:.06)) : 0);
            double z=archer() ? (step()==NEAR || step()==MOVE ? 14.5 : 23.5) : 12.5;
            if (dummy.distanceToSqr(x,Y,z)>.001) {
                dummy.setDeltaMovement(Vec3.ZERO);
                dummy.setPos(x,Y,z);
            }
        }
    }

    private void wave(boolean siege) {
        LaneSystem.trialWave(player.level(),new BlockPos(0,Y,28),new BlockPos(0,Y,Island.TOWER),new BlockPos(0,Y,Island.CORE),siege);
    }
    void pill(boolean used) { if (used) drank=true; else bought=true; }
    void destroyed(boolean core) { advance(core ? CORE : TOWER,0); }
    void defeated(ServerPlayer p, net.minecraft.world.entity.Entity killer) {
        if (run!=null) { run.death(p,killer); return; }
        if (p==player || escort!=null && p==escort.ally) respawn=true;
        if (escort==null || p!=escort.enemy || killer!=player) return;
        if (step()==KILL && player.distanceTo(p)>=6
                && com.myriad.character.skills.luoxia.LuoxiaBow.resolvingArrow()) advance(KILL,0);
        if (step()==PROTECT && protectedAlly && escort.ally.isAlive()) advance(PROTECT,0);
    }
    void healed(LivingEntity target,boolean bloom) {
        if (run!=null) { run.heal(target); return; }
        if (escort==null || !support()) return;
        if (target==escort.ally) {
            if (step()==PROTECT) protectedAlly=true;
            advance(bloom ? BLOOM : HEAL,0);
        } else if (target==escort.second && !bloom) advance(RESCUE,0);
    }

    void commit(String id, int token) {
        if (run!=null) { run.cast(id); return; }
        if (step()==BACKSTEP && id.equals(course.prelearn()) && escort.enemy!=null) retreat=player.distanceTo(escort.enemy);
        if (step()==ULT && course.ultimate().equals(id)) ultToken=token;
        if (course.skill().equals(id)) {
            if (PlayerDataProvider.get(player).skillLevel(id) <= 0) return;
            advance(LEARN,0);
            advance(CAST,token);
        }
    }
    void hit(LivingEntity target, boolean basic, String source, int token) {
        if (run!=null) { run.hit(target,basic,source); return; }
        if (step()==ULT && escort!=null && target==escort.enemy && token==ultToken && token>0 && course.ultimate().equals(source)) {
            advanceWave=true;
            advance(ULT,token);
        }
        if (step()==PROTECT && escort!=null && target==escort.enemy && protectedAlly && escort.ally.isAlive()) advance(PROTECT,0);
        if (target != dummy) return;
        if (basic && archer() && com.myriad.character.skills.luoxia.LuoxiaBow.resolvingArrow()) {
            switch(step()) {
                case NEAR -> { if (player.distanceTo(target)<9) advance(NEAR,0); }
                case FAR -> { if (player.distanceTo(target)>=10) advance(FAR,0); }
                case SWEET -> { if (com.myriad.character.skills.luoxia.LuoxiaBow.currentShot().sweetSpot()) advance(SWEET,0); }
                case TRACK -> advance(TRACK,0);
                default -> {}
            }
            return;
        }
        if (basic) advance(BASIC,0);
        else if (course.skill().equals(source)) advance(HIT,token);
    }

    private void advance(Course.Step fact, int instance) {
        if (!cursor.accept(fact,instance)) return;
        phaseTicks=0;
        if (step() == LEARN || step() == CAST || step() == POWER || step() == GATHER) save(step().name());
        if (step()==DONE && !debug) {
            if ("intro.thunder".equals(course.id())) progress.completed=true;
            progress.practised.add(course.id());
            progress.book.unlock(progress);
            save("");
        }
        publish();
    }

    private void save(String checkpoint) {
        if (debug) return;
        try {
            progress.checkpoint = checkpoint;
            if (checkpoint.isEmpty()) progress.checkpoints.remove(course.id());
            else progress.checkpoints.put(course.id(),checkpoint);
            store.save(progress);
            pendingSave = null;
        } catch (IOException error) {
            pendingSave = checkpoint;
            Myriad.LOGGER.warn("Cannot checkpoint trial", error);
        }
    }

    void finish(ExerciseRun finished,int score) {
        if (finished!=run || step()!=DRILL) return;
        cursor.accept(DRILL,0);
        outcome=RecordBook.displayGrade(score)+" · "+score+intro("pts")
                +(finished.assisted?intro("assisted_short"):"")+" · "+finished.ticks/20+intro("s");
        if (!debug) {
            progress.book.record(course,finished.mode,finished.assisted,score,finished.ticks,finished.longest,
                    finished instanceof Cooperation coop ? coop.facts() : null);
            boolean title=progress.book.badges.contains(2);
            if (!(finished instanceof Cooperation) || !finished.assisted && finished.mode!=Exercise.Mode.GUIDED && score==100)
                progress.book.unlock(progress);
            if (!title && progress.book.badges.contains(2)) outcome+=intro("starwalker_unlocked");
            save("");
        }
        publish();
    }

    void action(String action) {
        if (run!=null) {
            run.action(action);
            if ("assist".equals(action)) {
                // An easier window must not inherit a partially completed standard run.
                reset("");
                run.assisted=true;
            }
        }
        if ("retry".equals(action) && pendingSave != null) save(pendingSave);
        if ("reset".equals(action)) { if (pendingSave!=null) save(pendingSave); else reset(safeCheckpoint(progress.checkpoint)); }
        if ("restart".equals(action)) {
            if (pendingSave!=null) { save(pendingSave); if (pendingSave!=null) return; }
            debug=assisted=false;
            save("");
            reset("");
        }
        if ("assist".equals(action)) assisted=true;
        if ("skip".equals(action)) {
            if (run instanceof Cooperation cooperation) cooperation.stopMap();
            debug=true;
            if (step()==GATHER || step()==ARRIVE) { if (escort==null) escort=new Escort(player); }
            if (step()==ARRIVE) { if (course.steps().contains(TOWER)) wave(true); }
            if (step()==ULT) advanceWave=true;
            // A skipped tower still protects the core. End as observation instead of forging a kill.
            if (step()==TOWER) cursor.skip();
            cursor.skip();
            phaseTicks=0;
        }
        publish();
    }

    private void publish() {
        lastHint=run==null ? intro(step().hint) : step()==DONE ? outcome==null?intro("observation_only"):outcome : run.hint();
        Trial.publish(new Trial.View(step(),pendingSave!=null?intro("save_failed_pause_and_retry"):lastHint,debug,repeat,pendingSave==null,
                run instanceof Cooperation coop ? coop.flag() : null));
    }
}
