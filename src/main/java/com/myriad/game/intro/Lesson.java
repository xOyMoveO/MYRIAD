package com.myriad.game.intro;

import com.myriad.Myriad;
import com.myriad.game.BaseRules;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.signal.TeamSignals;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.CharacterActions;
import com.myriad.character.ability.AbilityRuntime;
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
    private boolean debug;
    private String pendingSave;

    Lesson(ServerPlayer player, Course course, TrialStore store, TrialStore.Progress progress) {
        this.player = player;
        this.course = course;
        this.store = store;
        this.progress = progress;
        this.repeat = progress.completed;
        var level = player.level();
        Island.build(level);
        reset(safeCheckpoint(progress.checkpoint));
    }

    private String safeCheckpoint(String id) {
        return Set.of("LEARN","CAST","POWER","GATHER").contains(id) ? id : "";
    }

    void close() {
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
        waveTicks=ultToken=0;
        PlayerLifecycleSystem.resetForHostSession(player);
        var data = PlayerDataProvider.get(player);
        data.setCharacterId(course.hero());
        data.setFaction(Faction.GUARDIAN);
        data.setLevel(2);
        data.ensureLevelRewards(2);
        data.setGold(800);
        CharacterActions.applyChosenCharacter(player, data);
        CharacterActions.upgradeSkill(player, course.prelearn());
        cursor = new Course.Cursor(course, checkpoint);
        if (step() == CAST || step() == POWER || step()==GATHER) CharacterActions.upgradeSkill(player, course.skill());
        if (step()==GATHER) FirstGroupGrowth.buy(player,data,"strength");
        returnToPath();
        dummy = JiarenManager.createPracticeTarget(player);
        if (dummy == null) throw new IllegalStateException("No trial target");
        dummy.setPos(.5,Y,12.5);
        dummy.setNoGravity(true);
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
        if (respawn) { reset("GATHER"); return; }
        BaseRules.tick(player);
        if (player.getY()<Y-2 || Math.abs(player.getX())>Island.width(player.getBlockZ())+.4
                || player.getZ() < -5 || player.getZ()>78) returnToPath();
        if (player.getZ() >= 8) advance(MOVE,0);
        if (PlayerDataProvider.get(player).skillLevel(course.skill())>0) advance(LEARN,0);
        if (PlayerDataProvider.get(player).firstGroupAttribute("strength")>0) advance(POWER,0);
        if (bought) advance(BUY,0);
        if (drank) advance(DRINK,0);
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
                wave(true);
            } else if (escort.stuck()) {
                reset("GATHER");
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal("队友受阻，请重新集合"),true);
            }
        }
        if (step()==ULT || step()==TOWER || step()==CORE) {
            if (advanceWave && escort.enemy!=null) escort.removeEnemy();
            escort.fight(advanceWave);
            if (++waveTicks%220==0) wave(false);
            LaneSystem.trialTick(player.level(),false);
        }
        if (dummy != null && dummy.distanceToSqr(.5,Y,12.5)>.01) {
            dummy.setDeltaMovement(Vec3.ZERO);
            dummy.setPos(.5,Y,12.5);
        }
    }

    private void wave(boolean siege) {
        LaneSystem.trialWave(player.level(),new BlockPos(0,Y,28),new BlockPos(0,Y,Island.TOWER),new BlockPos(0,Y,Island.CORE),siege);
    }
    void pill(boolean used) { if (used) drank=true; else bought=true; }
    void destroyed(boolean core) { advance(core ? CORE : TOWER,0); }
    void defeated(ServerPlayer p, net.minecraft.world.entity.Entity killer) {
        if (p==player) respawn=true;
    }

    void commit(String id, int token) {
        if (step()==ULT && course.ultimate().equals(id)) ultToken=token;
        if (course.skill().equals(id)) {
            if (PlayerDataProvider.get(player).skillLevel(id) <= 0) return;
            advance(LEARN,0);
            advance(CAST,token);
        }
    }
    void hit(LivingEntity target, boolean basic, String source, int token) {
        if (step()==ULT && escort!=null && target==escort.enemy && token==ultToken && token>0 && course.ultimate().equals(source)) {
            advanceWave=true;
            advance(ULT,token);
        }
        if (target != dummy) return;
        if (basic) advance(BASIC,0);
        else if (course.skill().equals(source)) advance(HIT,token);
    }

    private void advance(Course.Step fact, int instance) {
        if (!cursor.accept(fact,instance)) return;
        if (step() == LEARN || step() == CAST || step() == POWER || step() == GATHER) save(step().name());
        if (step()==DONE && !debug) { progress.completed = true; save(""); }
        publish();
    }

    private void save(String checkpoint) {
        if (debug) return;
        try {
            progress.checkpoint = checkpoint;
            store.save(progress);
            pendingSave = null;
        } catch (IOException error) {
            pendingSave = checkpoint;
            Myriad.LOGGER.warn("Cannot checkpoint trial", error);
        }
    }

    void action(String action) {
        if ("retry".equals(action) && pendingSave != null) save(pendingSave);
        if ("reset".equals(action)) { if (pendingSave!=null) save(pendingSave); else reset(safeCheckpoint(progress.checkpoint)); }
        if ("restart".equals(action)) { save(""); reset(""); }
        if ("skip".equals(action)) { debug = true; advance(step(),1); }
        publish();
    }

    private void publish() {
        Trial.publish(new Trial.View(step(), pendingSave != null ? "保存失败，请暂停后重试" : step().hint, debug,repeat,pendingSave==null));
    }
}
