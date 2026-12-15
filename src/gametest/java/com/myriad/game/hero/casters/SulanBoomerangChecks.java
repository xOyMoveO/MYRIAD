package com.myriad.game.hero.casters;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.sulan.ReturningWindBladeSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.game.Faction;
import com.myriad.game.lane.CombatChunks;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #238 focused checks for Returning Wind Blade: ordered clip/sweep, borrow-wind boost
 * (speed 145%, width 1.6 with ENTITY_PADDING, return damage 135%), non-consumption, non-stacking,
 * real-time return tracking, enemy-wall cut before/after the borrow point, solid-wall dissipation,
 * HUD buff sync clear, and layered audio receipts.
 */
public final class SulanBoomerangChecks {
    private static final float BASE_HP = 10000f;
    private static final int MAX_TICKS = 60;
    private static final int FINAL_TICK = 100;
    private static final String THROW = "sulan_return_throw";
    private static final String BOOST = "sulan_return_boost";
    private static final String CATCH = "sulan_return_catch";
    private static final String BUFF = ReturningWindBladeSkill.BOOST_BUFF_KEY;

    private final GameTestHelper h;
    private final List<Stage> stages = new ArrayList<>();
    private int arenaIndex;
    private boolean failed;

    private long baselineCatch = -1;
    private long boostCatch = -1;
    private long doubleCatch = -1;

    private SulanBoomerangChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void verify(GameTestHelper h) {
        new SulanBoomerangChecks(h).start();
    }

    private void start() {
        baselineStage();
        singleEyeBoostStage();
        doubleEyeStage();
        borrowPointSplitStage();
        lateralMoveStage();
        enemyWallBeforeBoostStage();
        enemyWallAfterBoostStage();
        outboundEnemyWallStage();
        returnSolidWallStage();
        outboundSolidWallBounceStage();
        h.runAfterDelay(FINAL_TICK, () -> {
            if (failed) return;
            try {
                h.assertTrue(baselineCatch > 0 && boostCatch > 0 && doubleCatch > 0,
                        "All key boomerang flights completed with catch/boost sound receipts: baseline="
                                + baselineCatch + " boost=" + boostCatch + " double=" + doubleCatch);
                h.assertTrue(boostCatch < baselineCatch,
                        "Boosted return arrives earlier than baseline: boosted=" + boostCatch
                                + " baseline=" + baselineCatch);
                h.assertTrue(baselineCatch - boostCatch >= 2,
                        "145% return saves at least 2 ticks over baseline: baseline=" + baselineCatch
                                + " boosted=" + boostCatch);
                h.assertTrue(doubleCatch >= boostCatch && doubleCatch <= boostCatch + 1,
                        "Second old eye does not stack speed: single=" + boostCatch + " double=" + doubleCatch);
            } catch (Throwable failure) {
                failed = true;
                throw failure;
            }
        });
    }

    // ------------------------------------------------------------------ scenarios

    private void baselineStage() {
        Stage s = newStage("baseline");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        ServerPlayer pathTarget = hero(s, s.origin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
        track(s, actor);
        boolean[] boosted = {false};
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (PlayerDataProvider.get(actor).getBuff(BUFF) > 0) boosted[0] = true;
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                h.assertTrue(!boosted[0], "Baseline turnaround eye never self-boosts");
                h.assertTrue(WindEyes.count(actor) == 1, "Baseline spawns exactly one turnaround Wind Eye");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.NONE,
                        "Baseline turnaround eye is not consumed or evicted");
                near(BASE_HP - pathTarget.getHealth(), 90.0, 0.1,
                        "Unboosted E-B deals 45 outbound + 45 return to the same target (once per leg)");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 0,
                        "Returning Wind Blade never triggers 掠风连刃");
                assertCue(s, actor, THROW, 1, 0.58f, 1.0f, "Baseline throw cue");
                assertCue(s, actor, BOOST, 0, 0f, 0f, "Baseline boost cue");
                assertCue(s, actor, CATCH, 1, 0.48f, 1.0f, "Baseline catch cue");
                baselineCatch = firstSoundTick(s, actor, CATCH);
                var stats = stepStats(s, actor);
                h.assertTrue(stats.normalCount > 3, "Baseline return sampled several unboosted ticks: " + stats);
                near(stats.maxNormalStep, 1.3, 0.03, "Unboosted return speed is 1.3 blocks/tick");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "Baseline g1_sulan_mb_boost is 0 after catch");
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Baseline E-B flight did not finish");
        });
    }

    private void singleEyeBoostStage() {
        Stage s = newStage("single_eye");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        ServerPlayer pathTarget = hero(s, s.origin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
        // Edge target: nearest hitbox edge sits 1.45 blocks off the flight line. Base radius 1.0 (padding 1.2)
        // misses, empowered radius 1.6 (padding 1.92) hits.
        ServerPlayer edgeTarget = hero(s, s.origin.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
        double edgeOffset = edgeTarget.getBbWidth() * 0.5 + 1.45;
        edgeTarget.setPos(s.origin.x + edgeOffset, s.origin.y, s.origin.z + 5);
        var oldEye = WindEyes.spawnAt(actor, s.origin.add(0, 0, 10));
        h.assertTrue(oldEye != null, "Single-eye boost fixture eye spawns");
        track(s, actor);
        boolean[] boosted = {false};
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (PlayerDataProvider.get(actor).getBuff(BUFF) > 0) boosted[0] = true;
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                h.assertTrue(boosted[0] && Boolean.TRUE.equals(s.boostSeen.get(actor.getUUID())),
                        "Sweeping an old eye on return triggers borrow-wind boost");
                h.assertTrue(WindEyes.active(actor).size() == 2
                                && WindEyes.active(actor).stream().anyMatch(e -> e.id() == oldEye.id()),
                        "Borrowed old eye is preserved (turn eye + old eye active)");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.NONE,
                        "Borrowing does not consume or detonate the swept eye");
                near(BASE_HP - pathTarget.getHealth(), 105.75, 0.15,
                        "Empowered return deals 135%: 45 outbound + 45*1.35 return");
                near(BASE_HP - edgeTarget.getHealth(), 45.0 * 1.35, 0.1,
                        "Edge target at 1.45 blocks beyond hitbox is hit only by the 1.6-radius empowered return");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 0,
                        "Borrow-wind boost never triggers 掠风连刃");
                assertCue(s, actor, THROW, 1, 0.58f, 1.0f, "Boost stage throw cue");
                assertCue(s, actor, BOOST, 1, 0.72f, 1.08f, "Borrow-wind cue");
                assertCue(s, actor, CATCH, 1, 0.48f, 1.0f, "Boost stage catch cue");
                boostCatch = firstSoundTick(s, actor, CATCH);
                var stats = stepStats(s, actor);
                h.assertTrue(stats.boostedCount > 2, "Empowered return sampled several boosted ticks: " + stats);
                near(stats.maxBoostedStep, 1.3 * 1.45, 0.03, "Empowered return speed is 145% of 1.3 blocks/tick");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "g1_sulan_mb_boost clears immediately when the blade returns");
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Single-eye E-B flight did not finish");
        });
    }

    private void doubleEyeStage() {
        Stage s = newStage("double_eye");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        ServerPlayer pathTarget = hero(s, s.origin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
        var oldEye1 = WindEyes.spawnAt(actor, s.origin.add(0, 0, 10));
        var oldEye2 = WindEyes.spawnAt(actor, s.origin.add(0, 0, 6));
        h.assertTrue(oldEye1 != null && oldEye2 != null, "Double-eye fixture eyes spawn");
        track(s, actor);
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                var active = WindEyes.active(actor);
                h.assertTrue(active.size() == 3
                                && active.stream().anyMatch(e -> e.id() == oldEye1.id())
                                && active.stream().anyMatch(e -> e.id() == oldEye2.id()),
                        "Both old eyes remain plus the turnaround eye after a double-eye sweep");
                near(BASE_HP - pathTarget.getHealth(), 105.75, 0.15,
                        "Second old eye does not stack damage: return remains 135% (45*1.35)");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 0,
                        "Double-eye sweep never triggers 掠风连刃");
                assertCue(s, actor, BOOST, 1, 0.72f, 1.08f, "Double-eye borrow cue plays once");
                assertCue(s, actor, CATCH, 1, 0.48f, 1.0f, "Double-eye catch cue");
                doubleCatch = firstSoundTick(s, actor, CATCH);
                var stats = stepStats(s, actor);
                h.assertTrue(stats.boostedCount > 2, "Double-eye boosted ticks sampled: " + stats);
                near(stats.maxBoostedStep, 1.3 * 1.45, 0.03,
                        "Double-eye return speed stays 145% and does not stack");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "g1_sulan_mb_boost clears after double-eye return");
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Double-eye E-B flight did not finish");
        });
    }

    private void borrowPointSplitStage() {
        Stage s = newStage("borrow_split");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        // Old eye sits 0.6 blocks inside the first return step, so the borrow point falls mid-segment.
        var oldEye = WindEyes.spawnAt(actor, s.origin.add(0, 0, 11.8));
        h.assertTrue(oldEye != null, "Split fixture eye spawns");
        ServerPlayer beforeTarget = hero(s, s.origin.add(0, 0, 11.6), "shuo", Faction.DESTRUCTION, true);
        ServerPlayer afterTarget = hero(s, s.origin.add(0, 0, 11.3), "shuo", Faction.DESTRUCTION, true);
        double afterOffset = afterTarget.getBbWidth() * 0.5 + 1.56;
        afterTarget.setPos(s.origin.x + afterOffset, s.origin.y, s.origin.z + 11.3);
        track(s, actor);
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                near(BASE_HP - beforeTarget.getHealth(), 90.0, 0.15,
                        "Target before the mid-segment borrow point takes unboosted 45 return damage (45+45)");
                near(BASE_HP - afterTarget.getHealth(), 45.0 * 1.35, 0.1,
                        "Target after the borrow point on the same tick takes empowered width and 135% damage");
                h.assertTrue(WindEyes.active(actor).stream().anyMatch(e -> e.id() == oldEye.id()),
                        "Split-stage borrowed eye is preserved");
                assertCue(s, actor, BOOST, 1, 0.72f, 1.08f, "Split-stage boost cue");
                assertCue(s, actor, CATCH, 1, 0.48f, 1.0f, "Split-stage catch cue");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "Split-stage g1_sulan_mb_boost clears after return");
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Split-stage E-B flight did not finish");
        });
    }

    private void lateralMoveStage() {
        Stage s = newStage("lateral_move");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        // Straight return at x=0 is 2.6 blocks away (> 2.2 trigger radius); sidestepping changes the return line.
        Vec3 sideEyePos = new Vec3(s.origin.x + 2.6, s.origin.y, s.origin.z + 5);
        var oldEye = WindEyes.spawnAt(actor, sideEyePos);
        h.assertTrue(oldEye != null, "Lateral fixture eye spawns");
        track(s, actor);
        boolean[] moveStarted = {false};
        int[] moveTicks = {0};
        int[] boostTick = {-1};
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (!moveStarted[0] && WindEyes.count(actor) >= 2) {
                moveStarted[0] = true;
            }
            if (moveStarted[0] && moveTicks[0] < 8) {
                actor.move(MoverType.PLAYER, new Vec3(0.5, 0, 0));
                actor.setOnGround(true);
                moveTicks[0]++;
            }
            if (boostTick[0] < 0 && PlayerDataProvider.get(actor).getBuff(BUFF) > 0) boostTick[0] = t;
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                h.assertTrue(moveStarted[0] && Math.abs(actor.getX() - (s.origin.x + 4.0)) < 0.05,
                        "Sidestep moved the caster 4 blocks before return: x=" + (actor.getX() - s.origin.x));
                h.assertTrue(boostTick[0] > 0,
                        "Return path bent by sidestep sweeps the side old eye and triggers borrow-wind boost");
                h.assertTrue(WindEyes.active(actor).stream().anyMatch(e -> e.id() == oldEye.id()),
                        "Side old eye remains after being borrowed");
                assertCue(s, actor, BOOST, 1, 0.72f, 1.08f, "Lateral-move boost cue");
                assertCue(s, actor, CATCH, 1, 0.48f, 1.0f, "Return catches at the moved caster position");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "g1_sulan_mb_boost clears after catching at moved position");
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Lateral-move E-B flight did not finish");
        });
    }

    private void enemyWallBeforeBoostStage() {
        Stage s = newStage("wall_before_boost");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        ServerPlayer target = hero(s, s.origin.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
        var oldEye = WindEyes.spawnAt(actor, s.origin.add(0, 0, 4.5));
        h.assertTrue(oldEye != null, "Wall-before-boost fixture eye spawns");
        ServerPlayer wallOwner = hero(s, s.origin.add(0, 0, 8), "sulan", Faction.DESTRUCTION, false);
        wallOwner.setYRot(180);
        learn(wallOwner, 4);
        track(s, actor);
        boolean[] wallCast = {false};
        boolean[] boosted = {false};
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (!wallCast[0] && WindEyes.count(actor) >= 2) {
                SkillSystem.cast(wallOwner, CharacterType.SLOT_E);
                wallCast[0] = true;
            }
            if (PlayerDataProvider.get(actor).getBuff(BUFF) > 0) boosted[0] = true;
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                h.assertTrue(wallCast[0], "Enemy wind wall was placed before the return reached the old eye");
                h.assertTrue(!boosted[0] && !Boolean.TRUE.equals(s.boostSeen.get(actor.getUUID())),
                        "Enemy wind wall before the eye prevents borrowing the eye behind it");
                near(BASE_HP - target.getHealth(), 45.0, 0.1,
                        "No post-intercept damage: target behind the wall keeps only the outbound 45");
                var active = WindEyes.active(actor);
                h.assertTrue(active.size() == 2 && active.stream().anyMatch(e -> e.id() == oldEye.id()),
                        "Intercept preserves the turnaround eye and the unreached old eye");
                assertCue(s, actor, THROW, 1, 0.58f, 1.0f, "Wall-before throw cue");
                assertCue(s, actor, BOOST, 0, 0f, 0f, "Wall-before has no borrow-wind cue");
                assertCue(s, actor, CATCH, 0, 0f, 0f, "Intercept plays no return_catch cue");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "g1_sulan_mb_boost stays 0 after interception");
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Wall-before-boost E-B flight did not finish");
        });
    }

    private void enemyWallAfterBoostStage() {
        Stage s = newStage("wall_after_boost");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        ServerPlayer preTarget = hero(s, s.origin.add(0, 0, 7), "shuo", Faction.DESTRUCTION, true);
        ServerPlayer postTarget = hero(s, s.origin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
        var oldEye = WindEyes.spawnAt(actor, s.origin.add(0, 0, 9));
        h.assertTrue(oldEye != null, "Wall-after-boost fixture eye spawns");
        ServerPlayer wallOwner = hero(s, s.origin.add(0, 0, 5), "sulan", Faction.DESTRUCTION, false);
        wallOwner.setYRot(180);
        learn(wallOwner, 4);
        track(s, actor);
        boolean[] wallCast = {false};
        boolean[] boosted = {false};
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (!wallCast[0] && WindEyes.count(actor) >= 2) {
                SkillSystem.cast(wallOwner, CharacterType.SLOT_E);
                wallCast[0] = true;
            }
            if (PlayerDataProvider.get(actor).getBuff(BUFF) > 0) boosted[0] = true;
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                h.assertTrue(wallCast[0], "Enemy wall was placed after boost along the return path");
                h.assertTrue(boosted[0], "Boost still triggers when the eye is swept before the wall");
                near(BASE_HP - preTarget.getHealth(), 45.0 + 45.0 * 1.35, 0.15,
                        "Pre-wall target keeps outbound 45 and takes 135% empowered return damage");
                near(BASE_HP - postTarget.getHealth(), 45.0, 0.1,
                        "Post-wall target takes only outbound 45 and no return damage after intercept");
                var active = WindEyes.active(actor);
                h.assertTrue(active.size() == 2 && active.stream().anyMatch(e -> e.id() == oldEye.id()),
                        "Intercept after boosting preserves both the turnaround eye and old eye");
                assertCue(s, actor, THROW, 1, 0.58f, 1.0f, "Wall-after throw cue");
                assertCue(s, actor, BOOST, 1, 0.72f, 1.08f, "Wall-after plays borrow-wind cue before intercept");
                assertCue(s, actor, CATCH, 0, 0f, 0f, "Intercept after boost plays no return_catch cue");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "g1_sulan_mb_boost clears immediately on intercept");
                Vec3 last = s.lastPos.get(actor.getUUID());
                h.assertTrue(last != null && last.z - s.origin.z > 4.5 && last.z - s.origin.z < 9.5,
                        "Blade stops at the enemy wall plane: relative z=" + (last == null ? "null" : last.z - s.origin.z));
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Wall-after-boost E-B flight did not finish");
        });
    }

    private void outboundEnemyWallStage() {
        Stage s = newStage("outbound_enemy_wall");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        ServerPlayer beforeTarget = hero(s, s.origin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
        ServerPlayer behindTarget = hero(s, s.origin.add(0, 0, 8), "shuo", Faction.DESTRUCTION, true);
        ServerPlayer wallOwner = hero(s, s.origin.add(0, 0, 6), "sulan", Faction.DESTRUCTION, false);
        wallOwner.setYRot(180);
        learn(wallOwner, 4);
        SkillSystem.cast(wallOwner, CharacterType.SLOT_E);
        track(s, actor);
        boolean[] boosted = {false};
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (PlayerDataProvider.get(actor).getBuff(BUFF) > 0) boosted[0] = true;
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                h.assertTrue(!boosted[0], "Outbound-intercepted blade never boosts");
                h.assertTrue(WindEyes.count(actor) == 0
                                && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.NONE,
                        "Enemy wall before turnaround terminates the outbound blade with no turnaround eye");
                near(BASE_HP - beforeTarget.getHealth(), 45.0, 0.1,
                        "Target before the interceptor keeps the outbound hit");
                near(BASE_HP - behindTarget.getHealth(), 0.0, 0.01,
                        "Target past the interceptor takes no damage");
                assertCue(s, actor, THROW, 1, 0.58f, 1.0f, "Outbound-wall throw cue");
                assertCue(s, actor, BOOST, 0, 0f, 0f, "Outbound-wall no boost cue");
                assertCue(s, actor, CATCH, 0, 0f, 0f, "Outbound-wall no return_catch cue");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "g1_sulan_mb_boost stays 0 after outbound interception");
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Outbound-wall E-B flight did not finish");
        });
    }

    private void returnSolidWallStage() {
        Stage s = newStage("return_solid_wall");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        ServerPlayer target = hero(s, s.origin.add(0, 0, 3), "shuo", Faction.DESTRUCTION, true);
        track(s, actor);
        boolean[] wallBuilt = {false};
        boolean[] boosted = {false};
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (!wallBuilt[0] && WindEyes.count(actor) >= 1) {
                buildWall(s, -1, 1, 6, 6, 0, 2);
                wallBuilt[0] = true;
            }
            if (PlayerDataProvider.get(actor).getBuff(BUFF) > 0) boosted[0] = true;
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                h.assertTrue(wallBuilt[0], "Solid wall was placed after turnaround on the return path");
                h.assertTrue(!boosted[0], "Solid-wall return never boosts");
                h.assertTrue(WindEyes.count(actor) == 1,
                        "Turnaround eye remains when the return dissipates on a solid wall");
                near(BASE_HP - target.getHealth(), 45.0, 0.1,
                        "Return stopped by solid wall deals no further damage to the target behind it");
                assertCue(s, actor, THROW, 1, 0.58f, 1.0f, "Solid-wall throw cue");
                assertCue(s, actor, CATCH, 0, 0f, 0f, "Solid-wall dissipation plays no return_catch cue");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "g1_sulan_mb_boost stays 0 after solid-wall dissipation");
                Vec3 last = s.lastPos.get(actor.getUUID());
                h.assertTrue(last != null && last.z - s.origin.z > 6.0 && last.z - s.origin.z < 9.5,
                        "Blade stops at the solid wall face: relative z=" + (last == null ? "null" : last.z - s.origin.z));
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Return-solid-wall E-B flight did not finish");
        });
    }

    private void outboundSolidWallBounceStage() {
        Stage s = newStage("outbound_solid_bounce");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN, true);
        learn(actor, 5, 1);
        actor.setYRot(0);
        ServerPlayer pathTarget = hero(s, s.origin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
        buildWall(s, -1, 1, 9, 9, 0, 2);
        track(s, actor);
        boolean[] boosted = {false};
        runStage(s, t -> {
            if (t == 1) SkillSystem.cast(actor, CharacterType.SLOT_E);
            if (PlayerDataProvider.get(actor).getBuff(BUFF) > 0) boosted[0] = true;
            if (finished(s, actor) && !s.checked) {
                s.checked = true;
                h.assertTrue(!boosted[0], "Wall-turnaround blade never self-boosts");
                var eyes = WindEyes.active(actor);
                h.assertTrue(eyes.size() == 1, "Solid wall outbound turnaround drops exactly one Wind Eye");
                h.assertTrue(Math.abs(eyes.getFirst().pos().z - (s.origin.z + 8.15)) < 0.8,
                        "Turnaround eye is planted near the solid wall bounce: relative z="
                                + (eyes.getFirst().pos().z - s.origin.z));
                near(BASE_HP - pathTarget.getHealth(), 90.0, 0.1,
                        "Wall-bounced blade hits the same target once outbound and once on return (45+45)");
                assertCue(s, actor, THROW, 1, 0.58f, 1.0f, "Bounce throw cue");
                assertCue(s, actor, CATCH, 1, 0.48f, 1.0f, "Bounce normal catch cue");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(BUFF) == 0,
                        "g1_sulan_mb_boost stays 0 after bounce catch");
                complete(s);
            }
            if (t == MAX_TICKS && !s.checked) h.assertTrue(false, "Outbound-solid-bounce E-B flight did not finish");
        });
    }

    // ------------------------------------------------------------------ stage plumbing

    private Stage newStage(String name) {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 32, 80 + (idx / 4) * 32, 406));
        CombatChunks.prepare(h.getLevel(), base);
        Stage stage = new Stage(name, Vec3.atBottomCenterOf(base));
        stages.add(stage);
        for (int x = -12; x <= 12; x++) {
            for (int z = -4; z <= 18; z++) {
                for (int y = -1; y <= 3; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    stage.place(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return stage;
    }

    private void runStage(Stage stage, IntConsumer body) {
        for (int delay = 1; delay <= MAX_TICKS; delay++) {
            int tick = delay;
            h.runAfterDelay(delay, () -> {
                if (stage.done || failed) return;
                try {
                    for (ServerPlayer p : new ArrayList<>(stage.actors)) {
                        if (AbilityRuntime.moving(p)) {
                            p.move(MoverType.SELF, p.getDeltaMovement());
                            p.setOnGround(true);
                        }
                        AbilityRuntime.tick(p);
                    }
                    sample(stage, tick);
                    body.accept(tick);
                } catch (Throwable failure) {
                    if (!failed) {
                        failed = true;
                        for (Stage other : stages) {
                            if (!other.done) {
                                other.done = true;
                                cleanupStage(other);
                            }
                        }
                    }
                    throw failure;
                }
            });
        }
    }

    private void sample(Stage stage, int tick) {
        ServerLevel level = h.getLevel();
        Map<UUID, Vec3> current = new HashMap<>();
        for (var snap : AbilityRuntime.trackedProjectiles(level)) {
            UUID id = snap.owner().getUUID();
            if (stage.tracked.contains(id)) current.put(id, snap.position());
        }
        for (ServerPlayer p : stage.actors) {
            UUID id = p.getUUID();
            if (!stage.tracked.contains(id)) continue;
            int buff = PlayerDataProvider.get(p).getBuff(BUFF);
            if (buff > 0) stage.boostSeen.put(id, true);
            Vec3 snapPos = current.get(id);
            if (snapPos != null) {
                stage.lastPos.put(id, snapPos);
                stage.samples.computeIfAbsent(id, k -> new ArrayList<>())
                        .add(new Sample(tick, snapPos, buff > 0, p.getEyePosition()));
            } else if (Boolean.TRUE.equals(stage.active.get(id))) {
                stage.finishTick.putIfAbsent(id, tick);
            }
            stage.active.put(id, snapPos != null);
        }
    }

    private void track(Stage stage, ServerPlayer actor) {
        stage.tracked.add(actor.getUUID());
    }

    private boolean finished(Stage stage, ServerPlayer actor) {
        return stage.finishTick.containsKey(actor.getUUID());
    }

    private StepStats stepStats(Stage stage, ServerPlayer actor) {
        List<Sample> samples = stage.samples.getOrDefault(actor.getUUID(), List.of());
        double maxNormal = 0, maxBoosted = 0;
        int normalCount = 0, boostedCount = 0;
        for (int i = 1; i < samples.size(); i++) {
            Sample cur = samples.get(i);
            Sample prev = samples.get(i - 1);
            double step = cur.pos().distanceTo(prev.pos());
            if (step < 1.0E-6) continue;
            double curDist = cur.pos().distanceTo(cur.eyePos());
            double prevDist = prev.pos().distanceTo(prev.eyePos());
            boolean returningFar = curDist > 3.5 && prevDist > 3.5 && curDist < prevDist;
            if (!returningFar) continue;
            boolean boostedBefore = i >= 2 && samples.get(i - 2).boosted();
            boolean unboosted = !prev.boosted() && (i < 2 || !samples.get(i - 2).boosted());
            if (boostedBefore) {
                maxBoosted = Math.max(maxBoosted, step);
                boostedCount++;
            } else if (unboosted) {
                maxNormal = Math.max(maxNormal, step);
                normalCount++;
            }
        }
        return new StepStats(maxNormal, maxBoosted, normalCount, boostedCount);
    }

    private long firstSoundTick(Stage stage, ServerPlayer p, String path) {
        long tick = -1;
        for (SoundSeen sound : stage.sounds.getOrDefault(p.getUUID(), List.of())) {
            if (sound.path().equals(path)) {
                tick = sound.tick();
                break;
            }
        }
        return tick;
    }

    private void assertCue(Stage stage, ServerPlayer p, String path, int expectedCount,
                           float volume, float pitch, String label) {
        List<SoundSeen> matching = stage.sounds.getOrDefault(p.getUUID(), List.of()).stream()
                .filter(sound -> sound.path().equals(path)).toList();
        h.assertTrue(matching.size() == expectedCount,
                label + " expected count=" + expectedCount + " actual=" + matching.size()
                        + " sounds=" + stage.sounds.getOrDefault(p.getUUID(), List.of()));
        if (expectedCount > 0 && !matching.isEmpty()) {
            near(matching.getFirst().volume(), volume, 0.001, label + " volume");
            near(matching.getFirst().pitch(), pitch, 0.001, label + " pitch");
        }
    }

    private ServerPlayer hero(Stage stage, Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        List<SoundSeen> heard = new ArrayList<>();
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSoundPacket sound) {
                    heard.add(new SoundSeen(sound.getSound().value().location().getPath(),
                            h.getLevel().getGameTime(), sound.getVolume(), sound.getPitch()));
                }
            }
        };
        stage.sounds.put(p.getUUID(), heard);
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(1);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        data.setModMaxHealth(BASE_HP);
        data.setModHealthInitialized(true);
        p.setHealth(BASE_HP);
        data.setMana(700);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        p.setNoGravity(true);
        p.setPos(at);
        p.setOnGround(true);
        p.setYRot(0);
        p.setXRot(0);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        if (addToLevel) {
            h.getLevel().addNewPlayer(p);
            stage.levelPlayers.add(p);
        }
        stage.actors.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node("sulan", idx).getId(), 1);
        }
    }

    private void complete(Stage stage) {
        if (stage.done) return;
        stage.done = true;
        cleanupStage(stage);
    }

    private void cleanupStage(Stage stage) {
        if (stage.cleaned) return;
        stage.cleaned = true;
        for (Entity e : stage.extra) {
            if (!e.isRemoved()) e.discard();
        }
        stage.extra.clear();
        for (ServerPlayer p : stage.actors) {
            AbilityRuntime.clear(p);
            ActionTime.clearTarget(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (stage.levelPlayers.contains(p) && h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else if (!p.isRemoved()) {
                p.discard();
            }
        }
        stage.actors.clear();
        stage.levelPlayers.clear();
        stage.savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        stage.savedBlocks.clear();
    }

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
    }

    private record Sample(int tick, Vec3 pos, boolean boosted, Vec3 eyePos) {}
    private record SoundSeen(String path, long tick, float volume, float pitch) {}
    private record StepStats(double maxNormalStep, double maxBoostedStep, int normalCount, int boostedCount) {}

    private final class Stage {
        final String name;
        final Vec3 origin;
        final List<ServerPlayer> actors = new ArrayList<>();
        final List<ServerPlayer> levelPlayers = new ArrayList<>();
        final List<Entity> extra = new ArrayList<>();
        final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
        final Map<UUID, List<SoundSeen>> sounds = new HashMap<>();
        final Map<UUID, List<Sample>> samples = new HashMap<>();
        final Map<UUID, Vec3> lastPos = new HashMap<>();
        final Map<UUID, Boolean> active = new HashMap<>();
        final Map<UUID, Boolean> boostSeen = new HashMap<>();
        final Map<UUID, Integer> finishTick = new HashMap<>();
        final Set<UUID> tracked = new HashSet<>();
        boolean checked;
        boolean done;
        boolean cleaned;

        Stage(String name, Vec3 origin) {
            this.name = name;
            this.origin = origin;
        }

        void place(BlockPos pos, BlockState state) {
            savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
            h.getLevel().setBlockAndUpdate(pos, state);
        }
    }

    private void buildWall(Stage stage, int xMin, int xMax, int zMin, int zMax, int yMin, int yMax) {
        BlockPos base = BlockPos.containing(stage.origin);
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                for (int y = yMin; y <= yMax; y++) {
                    stage.place(base.offset(x, y, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
    }
}
