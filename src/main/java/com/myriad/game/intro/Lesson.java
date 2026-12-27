package com.myriad.game.intro;

import com.myriad.Myriad;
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
import net.minecraft.world.level.block.Blocks;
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
    private boolean debug;
    private String pendingSave;

    Lesson(ServerPlayer player, Course course, TrialStore store, TrialStore.Progress progress) {
        this.player = player;
        this.course = course;
        this.store = store;
        this.progress = progress;
        var level = player.level();
        for (int z=-4; z<=18; z++) for (int x=-5; x<=5; x++)
            level.setBlockAndUpdate(new BlockPos(x,Y-1,z), (x==0 ? Blocks.SEA_LANTERN : Blocks.SMOOTH_QUARTZ).defaultBlockState());
        reset(progress.checkpoint);
    }

    void reset(String checkpoint) {
        AbilityRuntime.clear(player);
        JiarenManager.clearOwned(player);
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
        if (step() == CAST || step() == DONE) CharacterActions.upgradeSkill(player, course.skill());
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
        if (player.getY()<Y-2 || Math.abs(player.getX())>6 || player.getZ() < -4 || player.getZ()>19) returnToPath();
        if (player.getZ() >= 8) advance(MOVE,0);
        if (PlayerDataProvider.get(player).skillLevel(course.skill())>0) advance(LEARN,0);
        if (dummy != null && dummy.distanceToSqr(.5,Y,12.5)>.01) {
            dummy.setDeltaMovement(Vec3.ZERO);
            dummy.setPos(.5,Y,12.5);
        }
    }

    void commit(String id, int token) {
        if (course.skill().equals(id)) {
            if (PlayerDataProvider.get(player).skillLevel(id) <= 0) return;
            advance(LEARN,0);
            advance(CAST,token);
        }
    }
    void hit(LivingEntity target, boolean basic, String source, int token) {
        if (target != dummy) return;
        if (basic) advance(BASIC,0);
        else if (course.skill().equals(source)) advance(HIT,token);
    }

    private void advance(Course.Step fact, int instance) {
        if (!cursor.accept(fact,instance)) return;
        if (step() == LEARN || step() == CAST || step() == DONE) save(step().name());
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
        if ("reset".equals(action)) reset(progress.checkpoint);
        if ("restart".equals(action)) { save(""); reset(""); }
        if ("skip".equals(action)) { debug = true; advance(step(),1); }
        publish();
    }

    private void publish() {
        Trial.publish(new Trial.View(step(), pendingSave != null ? "保存失败，请暂停后重试" : step().hint, debug));
    }
}
