package com.myriad.game.hero.casters;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.sulan.GaleThrustSkill;
import com.myriad.character.skills.sulan.WindCastAnimation;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #236 focused checks for Gale Thrust and its manual three-stage recast chain:
 * first-eye detonation, 12-real-tick input window (0..11 accepted, 12 expired), 2-action-tick
 * interruptible locked windup, 20 mana + 30t cooldown floor, eye expiry before/after launch,
 * per-target 100%/65%/50% distinct-leg scaling, cleanup conditions and a real-planted combo.
 */
public final class SulanQChainChecks {
    private static final float BASE_HP = 10000f;
    private static final int WINDOW = GaleThrustSkill.RECAST_WINDOW_TICKS;
    private static final int MAX_TICKS = 164;
    private static final int FINAL_TICK = 164;
    private static final String Q_ID = "g1_sulan_n1";
    private static final String W_ID = "g1_sulan_n2";
    private static final String EB_ID = "g1_sulan_mb";
    private static final String BUFF = GaleThrustSkill.RECAST_BUFF_KEY;
    private static final String DASH1 = "sulan_dash1";
    private static final String DASH2 = "sulan_dash2";
    private static final String DASH3 = "sulan_dash3";
    private static final String EYE_DETONATE = "sulan_eye_detonate";
    private static final String REJECT = "sulan_reject";
    private static final String THROW = "sulan_throw";
    private static final String RETURN_THROW = "sulan_return_throw";

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<Stage> stages = new ArrayList<>();
    private int arenaIndex;
    private boolean failed;

    private SulanQChainChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void verify(GameTestHelper h) {
        new SulanQChainChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        try {
            triangleStage();
            tick11Stage();
            tick12Stage();
            windowCooldownZeroStage();
            rejectNoEyeStage();
            rejectWallStage();
            rejectManaStage();
            twoEyesSameLegStage();
            windupControlStage("windup_stun", "stun");
            windupControlStage("windup_silence", "silence");
            windupControlStage("windup_root", "root");
            halfSpeedWindupStage();
            expiryBeforeLaunchStage();
            expiryAfterLaunchStage();
            alternatingTargetsStage();
            duplicateInputsStage();
            cancelKeyStage();
            otherSkillClosesStage();
            wallStopLeg1Stage();
            wallStopRecastStage();
            basicAttackNoExtendStage();
            comboStage();
        } catch (Throwable failure) {
            cleanupAll();
            restoreSettings();
            throw failure;
        }
        h.runAfterDelay(FINAL_TICK, () -> {
            if (failed) return;
            try {
                for (Stage s : stages) {
                    h.assertTrue(s.done, "Stage did not finish before FINAL_TICK: " + s.name);
                }
                restoreSettings();
                System.out.println("[MYRIAD-SULAN-Q-CHAIN] PASS: triangle 3-leg chain + 80% refund + 20 mana/30t floor, "
                        + "tick 11/12 window boundary, invalid rejections keeping window, two-eyes single detonation, "
                        + "stun/silence/root + 0.5x windup, eye expiry before/after launch, 100/65/50 scaling, "
                        + "duplicate input, cancel, other skill, wall stop, basic-attack non-extension, combo W->Q->E-B->Q");
            } catch (Throwable failure) {
                failed = true;
                cleanupAll();
                restoreSettings();
                throw failure;
            }
        });
    }

    private void restoreSettings() {
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }

    // ------------------------------------------------------------------ scenarios

    private void triangleStage() {
        Stage s = newStage("triangle");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        ServerPlayer witness = hero(s, s.origin.add(-3, 0, -3), "shuo", Faction.DESTRUCTION);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var corner = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        var north = WindEyes.spawnAt(actor, s.origin.add(0, 0, -9));
        h.assertTrue(east != null && corner != null && north != null, "Triangle fixture eyes spawn");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(invulnerableTime(actor) == 0, "Triangle leg1 grants no i-frames");
            }
            if (t == 5) {
                near(actor.getX() - s.origin.x, 9.0, 0.12, "Triangle leg1 ends at East 9");
                near(actor.getZ() - s.origin.z, 0.0, 0.12, "Triangle leg1 stays on East line");
                assertWindowOpen(actor, WINDOW, 2, "Triangle leg1 opens 50t window for stage 2");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                && WindEyes.lastRemovedId(actor) == east.id(),
                        "Triangle leg1 detonates the East-6 eye");
                h.assertTrue(WindEyes.count(actor) == 2, "Triangle leg1 preserves the other two eyes");
                near(PlayerDataProvider.get(actor).getMana(), 630f, 0.01, "Triangle leg1 spends baseline 70 mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Triangle leg1 refunds 80% of 180t CD -> 36; actual="
                                + PlayerDataProvider.get(actor).getCooldown(Q_ID));
                h.assertTrue(countSound(s, actor, DASH1) == 1, "Triangle leg1 plays dash1 cue once");
                h.assertTrue(countSound(s, actor, EYE_DETONATE) == 1, "Triangle leg1 plays eye_detonate once");
            }
            if (t == 6) {
                actor.setYRot(180);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == corner.id(),
                        "Triangle recast1 locks the corner eye on the North path");
                near(PlayerDataProvider.get(actor).getMana(), 630f, 0.01,
                        "Triangle recast acceptance spends no mana yet");
                assertWindowInputClosed(actor, "Triangle recast1 consumes the input window");
                h.assertTrue(countTelegraphs(s, actor, witness) == 1,
                        "Triangle recast1 emits one enemy-visible danger telegraph");
            }
            if (t == 7) {
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 630f,
                        "Triangle recast1 windup tick 1 still unpaid");
            }
            if (t == 8) {
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01,
                        "Triangle recast1 spends 20 mana at launch");
                h.assertTrue(AbilityRuntime.moving(actor), "Triangle recast1 launches after 2 action ticks");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Triangle recast1 keeps max(36,30) cooldown floor");
                h.assertTrue(countSound(s, actor, DASH2) == 1, "Triangle recast1 plays dash2 on launch");
                h.assertTrue(hasOwnVfx(s, actor, AbilityVfxGeometry.CHARGE, WindCastAnimation.WINDUP),
                        "Triangle recast1 plays WINDUP pose cue");
                h.assertTrue(hasDashCue(s, actor, WindCastAnimation.DASH_START, 2f),
                        "Triangle recast1 dash cues carry stage 2");
            }
            if (t == 12) {
                near(actor.getX() - s.origin.x, 9.0, 0.12, "Triangle leg2 ends on x=9");
                near(actor.getZ() - s.origin.z, -9.0, 0.12, "Triangle leg2 ends at North 9");
                assertWindowOpen(actor, WINDOW, 3, "Triangle leg2 opens stage 3 window");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                && WindEyes.lastRemovedId(actor) == corner.id(),
                        "Triangle leg2 detonates the corner eye");
                h.assertTrue(WindEyes.count(actor) == 1, "Triangle leg2 leaves the North-9 eye");
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01, "Triangle recast1 mana stays 610");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Triangle recast1 detonation gives no second refund");
                actor.setYRot(90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(),
                        "Triangle recast2 locks the North-9 eye");
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01,
                        "Triangle recast2 acceptance spends no mana yet");
                assertWindowInputClosed(actor, "Triangle recast2 consumes the input window");
                h.assertTrue(countTelegraphs(s, actor, witness) == 2,
                        "Triangle recast2 emits the second danger telegraph");
            }
            if (t == 13) {
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 610f,
                        "Triangle recast2 windup tick 1 still unpaid");
            }
            if (t == 14) {
                near(PlayerDataProvider.get(actor).getMana(), 590f, 0.01,
                        "Triangle recast2 spends 20 mana at launch");
                h.assertTrue(AbilityRuntime.moving(actor), "Triangle recast2 launches after 2 action ticks");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Triangle recast2 keeps max(36,30) cooldown floor");
                h.assertTrue(countSound(s, actor, DASH3) == 1, "Triangle recast2 plays dash3 on launch");
                h.assertTrue(hasDashCue(s, actor, WindCastAnimation.DASH_START, 3f),
                        "Triangle recast2 dash cues carry stage 3");
            }
            if (t == 18) {
                near(actor.getX() - s.origin.x, 0.0, 0.12, "Triangle leg3 ends at North-9 x");
                near(actor.getZ() - s.origin.z, -9.0, 0.12, "Triangle leg3 ends at North-9 z");
                assertWindowCleared(actor, "Triangle leg3 never opens a window");
                h.assertTrue(WindEyes.count(actor) == 0, "Triangle detonates all three eyes");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                && WindEyes.lastRemovedId(actor) == north.id(),
                        "Triangle leg3 detonates the North-9 eye");
                near(PlayerDataProvider.get(actor).getMana(), 590f, 0.01, "Triangle total mana 700-70-20-20=590");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Triangle leg3 gives no refund and keeps floor");
                h.assertTrue(countSound(s, actor, DASH1) == 1 && countSound(s, actor, DASH2) == 1
                                && countSound(s, actor, DASH3) == 1,
                        "Triangle plays one dash1/dash2/dash3 cue each");
                h.assertTrue(countSound(s, actor, EYE_DETONATE) == 3, "Triangle plays eye_detonate once per leg");
                h.assertTrue(countSound(s, actor, REJECT) == 0, "Triangle valid chain never plays reject");
                h.assertTrue(hasDashCue(s, actor, WindCastAnimation.DASH_START, 1f),
                        "Triangle leg1 dash cues carry stage 1");
                h.assertTrue(hasDashCue(s, actor, WindCastAnimation.DASH_STOP, 3f),
                        "Triangle leg3 finish pose carries stage 3");
                h.assertTrue(countTelegraphs(s, actor, witness) == 2,
                        "Triangle witness received both danger telegraphs");
                complete(s);
            }
        });
    }

    private void tick11Stage() {
        Stage s = newStage("tick11");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(east != null && north != null, "Tick-11 fixture eyes spawn");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 5) {
                assertWindowOpen(actor, WINDOW, 2, "Tick-11 fixture leg1 window reaches tick 0");
            }
            if (t == 5 + WINDOW - 1) {
                assertWindowOpen(actor, 1, 2, "Real tick 49 after stop keeps 1 remaining window tick");
                actor.setYRot(180);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(),
                        "Recast accepted on final real tick of 2.5s window");
                assertWindowInputClosed(actor, "Tick-49 recast consumes input window");
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 630f,
                        "Tick-49 recast pays no mana at acceptance");
            }
            if (t == 5 + WINDOW) {
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 630f,
                        "Tick-49 recast windup still unpaid");
                h.assertTrue(GaleThrustSkill.hasOpenWindow(actor), "Tick-49 pending windup remains open state");
            }
            if (t == 5 + WINDOW + 1) {
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01,
                        "Tick-49 recast launches and spends 20 mana");
                h.assertTrue(AbilityRuntime.moving(actor), "Tick-49 recast dash started");
                h.assertTrue(countSound(s, actor, DASH2) == 1, "Tick-49 recast plays dash2");
                complete(s);
            }
        });
    }

    private void tick12Stage() {
        Stage s = newStage("tick12");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(east != null && north != null, "Tick-12 fixture eyes spawn");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 5) {
                assertWindowOpen(actor, WINDOW, 2, "Tick-50 fixture leg1 window opens");
            }
            if (t == 5 + WINDOW) {
                assertWindowCleared(actor, "Real tick 50 expires the 2.5s window and closes it");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Tick-12 hasOpenWindow is false");
                h.assertTrue(!AbilityRuntime.moving(actor), "Expired window did not start any dash");
                PlayerDataProvider.get(actor).setCooldown(Q_ID, 0);
                actor.setYRot(90); // West, away from the remaining North eye
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                near(PlayerDataProvider.get(actor).getMana(), 560f, 0.01,
                        "Tick-12 press performs fresh normal Q (70 mana), not recast (20)");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 180,
                        "Tick-12 fresh normal Q starts baseline 180t cooldown");
                h.assertTrue(AbilityRuntime.moving(actor), "Tick-12 fresh normal Q starts immediately");
                h.assertTrue(countSound(s, actor, DASH1) == 2 && countSound(s, actor, DASH2) == 0,
                        "Tick-12 fresh normal Q plays dash1, not dash2");
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == 0,
                        "Tick-12 fresh normal Q does not lock a recast eye");
                complete(s);
            }
        });
    }

    private void windowCooldownZeroStage() {
        Stage s = newStage("window_cd_zero");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(east != null && north != null, "Cooldown-zero fixture eyes spawn");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 10) {
                assertWindowOpen(actor, WINDOW - 5, 2, "Cooldown-zero fixture window reaches offset 5");
                PlayerDataProvider.get(actor).setCooldown(Q_ID, 0);
                actor.setYRot(180);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(),
                        "Open window recasts even when normal Q cooldown is 0");
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 630f,
                        "Recast with ready normal Q still pays only 20 at launch");
                assertWindowInputClosed(actor, "Recast consumes window even when Q ready");
            }
            if (t == 12) {
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01,
                        "Cooldown-zero recast spends 20 mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 30,
                        "Recast raises Q remaining cooldown to 30t floor from 0");
                h.assertTrue(AbilityRuntime.moving(actor), "Cooldown-zero recast launches");
            }
            if (t == 16) {
                near(actor.getZ() - s.origin.z, -9.0, 0.12, "Recast leg2 stops at North 9");
                assertWindowOpen(actor, WINDOW, 3, "Recast leg2 detonation opens stage 3 window");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 30,
                        "Recast leg2 detonation does not refund cooldown");
                h.assertTrue(WindEyes.count(actor) == 0, "Recast leg2 detonates the locked North eye");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                && WindEyes.lastRemovedId(actor) == north.id(),
                        "Recast leg2 records DETONATED for the locked eye");
                complete(s);
            }
        });
    }

    private void rejectNoEyeStage() {
        Stage s = newStage("reject_no_eye");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        h.assertTrue(east != null, "No-eye fixture leg1 eye spawns");
        WindEyes.Eye[] north = {null};
        double[] rejectPosX = {0}, rejectPosZ = {0};
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 7) {
                assertWindowOpen(actor, WINDOW - 2, 2, "No-eye reject window still open at offset 2");
                actor.setYRot(180);
                rejectPosX[0] = actor.getX();
                rejectPosZ[0] = actor.getZ();
                float mana = PlayerDataProvider.get(actor).getMana();
                int cd = PlayerDataProvider.get(actor).getCooldown(Q_ID);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(countSound(s, actor, REJECT) == 1, "Invalid direction plays personal reject cue");
                assertWindowOpen(actor, WINDOW - 2, 2, "Rejected recast keeps the remaining window");
                h.assertTrue(GaleThrustSkill.hasOpenWindow(actor), "Rejected recast keeps hasOpenWindow true");
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == mana,
                        "Rejected recast spends no mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == cd,
                        "Rejected recast leaves cooldown untouched");
                near(actor.getX(), rejectPosX[0], 0.01, "Rejected recast does not move x");
                near(actor.getZ(), rejectPosZ[0], 0.01, "Rejected recast does not move z");
                h.assertTrue(Math.abs(actor.getYRot() - 180f) < 0.01f, "Rejected recast does not auto-turn");
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == 0, "Rejected recast locks no eye");
                h.assertTrue(countSound(s, actor, DASH2) == 0, "Rejected recast launches no dash");
                h.assertTrue(countTelegraphsSelf(s, actor) == 0, "Rejected recast emits no telegraph");
            }
            if (t == 9) {
                north[0] = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
                h.assertTrue(north[0] != null, "No-eye fixture plants a valid eye after rejection");
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north[0].id(),
                        "Rejected window still accepts a later valid recast");
                assertWindowInputClosed(actor, "Accepted recovery recast consumes window");
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 630f,
                        "Recovery recast acceptance stays unpaid");
            }
            if (t == 11) {
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01,
                        "Recovery recast spends 20 mana at launch");
                h.assertTrue(AbilityRuntime.moving(actor), "Recovery recast launches");
                h.assertTrue(countSound(s, actor, DASH2) == 1, "Recovery recast plays dash2");
            }
            if (t == 15) {
                near(actor.getZ() - s.origin.z, -9.0, 0.12, "Recovery recast reaches North 9");
                assertWindowOpen(actor, WINDOW, 3, "Recovery recast detonation opens stage 3 window");
                h.assertTrue(WindEyes.lastRemovedId(actor) == north[0].id(), "Recovery recast detonates the new eye");
                complete(s);
            }
        });
    }

    private void rejectWallStage() {
        Stage s = newStage("reject_wall");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(east != null && north != null, "Wall-reject fixture eyes spawn");
        buildWall(s, 8, 10, -3, -3, 0, 2);
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 7) {
                assertWindowOpen(actor, WINDOW - 2, 2, "Wall-reject window open");
                actor.setYRot(180);
                float mana = PlayerDataProvider.get(actor).getMana();
                int cd = PlayerDataProvider.get(actor).getCooldown(Q_ID);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(countSound(s, actor, REJECT) == 1, "Wall-before-eye reject plays reject cue");
                assertWindowOpen(actor, WINDOW - 2, 2, "Wall-before-eye keeps remaining window");
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == mana
                                && PlayerDataProvider.get(actor).getCooldown(Q_ID) == cd,
                        "Wall-before-eye reject spends no mana and keeps cooldown");
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == 0, "Wall-before-eye reject locks no eye");
                h.assertTrue(countSound(s, actor, DASH2) == 0, "Wall-before-eye reject launches no dash");
                h.assertTrue(countTelegraphsSelf(s, actor) == 0, "Wall-before-eye reject emits no telegraph");
            }
            if (t == 8) {
                buildAir(s, 8, 10, -3, -3, 0, 2);
            }
            if (t == 9) {
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(),
                        "Removing the wall lets the kept window recast");
                assertWindowInputClosed(actor, "Wall-recovery recast consumes window");
            }
            if (t == 11) {
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01,
                        "Wall-recovery recast spends 20 mana");
                h.assertTrue(AbilityRuntime.moving(actor), "Wall-recovery recast launches");
            }
            if (t == 15) {
                near(actor.getZ() - s.origin.z, -9.0, 0.12, "Wall-recovery recast reaches North 9");
                h.assertTrue(WindEyes.count(actor) == 0, "Wall-recovery recast detonates locked eye");
                assertWindowOpen(actor, WINDOW, 3, "Wall-recovery recast opens stage 3 window");
                complete(s);
            }
        });
    }

    private void rejectManaStage() {
        Stage s = newStage("reject_mana");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(east != null && north != null, "Mana-reject fixture eyes spawn");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 7) {
                assertWindowOpen(actor, WINDOW - 2, 2, "Mana-reject window open");
                PlayerDataProvider.get(actor).setMana(19f);
                actor.setYRot(180);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(countSound(s, actor, REJECT) == 1, "Mana reject plays reject cue");
                assertWindowOpen(actor, WINDOW - 2, 2, "Mana reject keeps remaining window");
                near(PlayerDataProvider.get(actor).getMana(), 19f, 0.01, "Mana reject spends nothing");
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == 0, "Mana reject locks no eye");
                h.assertTrue(countSound(s, actor, DASH2) == 0, "Mana reject launches no dash");
            }
            if (t == 9) {
                PlayerDataProvider.get(actor).setMana(100f);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(),
                        "Mana restored recast accepted in kept window");
            }
            if (t == 11) {
                near(PlayerDataProvider.get(actor).getMana(), 80f, 0.01,
                        "Recast after restored mana spends exactly 20");
                h.assertTrue(AbilityRuntime.moving(actor), "Mana-restored recast launches");
                complete(s);
            }
        });
    }

    private void twoEyesSameLegStage() {
        Stage s = newStage("two_eyes_same_leg");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var first = WindEyes.spawnAt(actor, s.origin.add(0, 0, 3));
        var second = WindEyes.spawnAt(actor, s.origin.add(0, 0, 6));
        h.assertTrue(first != null && second != null, "Two-eyes fixture eyes spawn");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(0);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 5) {
                h.assertTrue(WindEyes.count(actor) == 1
                                && WindEyes.active(actor).getFirst().id() == second.id(),
                        "Leg1 detonates only the first of two eyes on the path");
                h.assertTrue(WindEyes.lastRemovedId(actor) == first.id()
                                && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                        "Leg1 removes exactly eye 1 by DETONATED");
                assertWindowOpen(actor, WINDOW, 2, "Two-eyes leg1 opens stage 2 window");
            }
            if (t == 6) {
                actor.setYRot(180);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == second.id(),
                        "Recast locks the preserved second eye");
                h.assertTrue(WindEyes.count(actor) == 1, "Accepting recast does not detonate the eye");
            }
            if (t == 12) {
                near(actor.getZ() - s.origin.z, 0.0, 0.12, "Reversed recast returns to origin z");
                h.assertTrue(WindEyes.count(actor) == 0, "Leg2 detonates the preserved second eye");
                h.assertTrue(WindEyes.lastRemovedId(actor) == second.id()
                                && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                        "Leg2 removes eye 2 by DETONATED");
                assertWindowOpen(actor, WINDOW, 3, "Two-eyes leg2 opens stage 3 window");
                complete(s);
            }
        });
    }

    private void windupControlStage(String name, String control) {
        Stage s = newStage(name);
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(east != null && north != null, name + " fixture eyes spawn");
        float[] manaAtPress = {0f};
        int[] cdAtPress = {0};
        double[] posAtPress = {0, 0};
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 6) {
                assertWindowOpen(actor, WINDOW - 1, 2, name + " leg1 window open");
                actor.setYRot(180);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(), name + " recast locked the eye");
                assertWindowInputClosed(actor, name + " recast consumes window");
                manaAtPress[0] = PlayerDataProvider.get(actor).getMana();
                cdAtPress[0] = PlayerDataProvider.get(actor).getCooldown(Q_ID);
                posAtPress[0] = actor.getX();
                posAtPress[1] = actor.getZ();
                switch (control) {
                    case "stun" -> PlayerDataProvider.get(actor).setBuff("g1_stun", 10);
                    case "silence" -> SilenceSystem.apply(actor, 10);
                    case "root" -> PlayerDataProvider.get(actor).setBuff("g1_root", 10);
                    default -> throw new IllegalArgumentException(control);
                }
            }
            if (t == 7) {
                assertWindowCleared(actor, name + " interrupted windup closes the window");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), name + " hasOpenWindow false after CC");
                h.assertTrue(!AbilityRuntime.moving(actor), name + " interrupted windup launches no dash");
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == manaAtPress[0],
                        name + " interrupted windup spends 0 mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == cdAtPress[0],
                        name + " interrupted windup leaves cooldown unchanged");
                near(actor.getX(), posAtPress[0], 0.01, name + " interrupted windup does not move x");
                near(actor.getZ(), posAtPress[1], 0.01, name + " interrupted windup does not move z");
                h.assertTrue(countSound(s, actor, DASH2) == 0, name + " interrupted windup plays no dash2");
                h.assertTrue(hasDashCue(s, actor, WindCastAnimation.CANCEL, 2f),
                        name + " interrupted windup plays CANCEL dash pose with stage 2");
                complete(s);
            }
        });
    }

    private void halfSpeedWindupStage() {
        Stage s = newStage("half_speed_windup");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(east != null && north != null, "Half-speed fixture eyes spawn");
        int[] pressTick = {-1};
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 6) {
                ActionTime.apply(actor.getUUID(), actor.getUUID(), "sulan_q_half", 0.5,
                        h.getLevel().getGameTime() + 100);
                actor.setYRot(180);
            }
            if (t == 5 + WINDOW - 1) {
                assertWindowOpen(actor, 1, 2, "Half-speed fixture presses at final tick of 2.5s window");
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                pressTick[0] = t;
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(), "Half-speed recast accepted");
                assertWindowInputClosed(actor, "Half-speed recast consumes window");
            }
            if (t >= 5 + WINDOW && t <= 5 + WINDOW + 2) {
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 630f,
                        "Half-speed windup is unpaid on real tick " + (t - pressTick[0])
                                + " (window has expired but accepted windup continues)");
                h.assertTrue(GaleThrustSkill.hasOpenWindow(actor), "Half-speed pending windup stays active past window end");
                h.assertTrue(!AbilityRuntime.moving(actor), "Half-speed windup has not launched early");
            }
            if (t == 5 + WINDOW + 3) {
                h.assertTrue(t - pressTick[0] == 4, "Half-speed 2-action-tick windup lasts 4 real ticks");
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01,
                        "Half-speed windup launches and spends 20 mana at real tick +4");
                h.assertTrue(AbilityRuntime.moving(actor), "Half-speed recast dash starts after crossing window end");
                h.assertTrue(countSound(s, actor, DASH2) == 1, "Half-speed recast plays dash2");
                complete(s);
            }
        });
    }

    private void expiryBeforeLaunchStage() {
        Stage s = newStage("expiry_before_launch");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var target = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(target != null, "Expiry-before fixture eye spawns at setup time");
        WindEyes.Eye[] legEye = {null};
        boolean[] pressed = {false};
        boolean[] checked = {false};
        runStage(s, t -> {
            if (t == 149) legEye[0] = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
            if (t == 150) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            long now = h.getLevel().getGameTime();
            if (!pressed[0] && now == target.expiresAt() - GaleThrustSkill.RECAST_WINDUP_TICKS) {
                h.assertTrue(GaleThrustSkill.hasOpenWindow(actor), "Expiry-before window open at press");
                actor.setYRot(180);
                pressed[0] = true;
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == target.id(), "Expiry-before locks the expiring eye");
                assertWindowInputClosed(actor, "Expiry-before acceptance consumes input window");
            }
            if (pressed[0] && !checked[0] && now >= target.expiresAt()) {
                checked[0] = true;
                assertWindowCleared(actor, "Expired-before-launch target closes the window");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Expired-before-launch hasOpenWindow false");
                h.assertTrue(!AbilityRuntime.moving(actor), "Expired-before-launch launches no dash");
                near(actor.getX() - s.origin.x, 9.0, 0.15, "Expired-before-launch actor stays at leg1 x");
                near(actor.getZ() - s.origin.z, 0.0, 0.15, "Expired-before-launch actor stays at leg1 z");
                near(PlayerDataProvider.get(actor).getMana(), 630f, 0.01,
                        "Expired-before-launch spends 0 recast mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Expired-before-launch leaves cooldown unchanged");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.EXPIRED
                                && WindEyes.lastRemovedId(actor) == target.id(),
                        "Expired-before-launch eye records EXPIRED");
                h.assertTrue(countSound(s, actor, DASH2) == 0, "Expired-before-launch plays no dash2");
                h.assertTrue(hasDashCue(s, actor, WindCastAnimation.CANCEL, 2f),
                        "Expired-before-launch plays CANCEL pose with stage 2");
                complete(s);
            }
        });
    }

    private void expiryAfterLaunchStage() {
        Stage s = newStage("expiry_after_launch");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        ServerPlayer enemy = hero(s, s.origin.add(9, 0, -4), "shuo", Faction.DESTRUCTION);
        learn(actor, 2);
        var locked = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(locked != null, "Expiry-after fixture locked eye spawns at setup time");
        WindEyes.Eye[] substitute = {null};
        WindEyes.Eye[] legEye = {null};
        boolean[] pressed = {false};
        boolean[] launched = {false};
        boolean[] checked = {false};
        long[] launchNow = {-1};
        runStage(s, t -> {
            if (t == 5) substitute[0] = WindEyes.spawnAt(actor, s.origin.add(9, 0, -9));
            if (t == 149) legEye[0] = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
            if (t == 150) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            long now = h.getLevel().getGameTime();
            if (!pressed[0] && substitute[0] != null && now == locked.expiresAt() - 3) {
                h.assertTrue(GaleThrustSkill.hasOpenWindow(actor), "Expiry-after window open at press");
                actor.setYRot(180);
                pressed[0] = true;
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == locked.id(), "Expiry-after locks the first eye");
                assertWindowInputClosed(actor, "Expiry-after acceptance consumes input window");
            }
            if (pressed[0] && !launched[0] && AbilityRuntime.moving(actor)) {
                launched[0] = true;
                launchNow[0] = now;
                h.assertTrue(now == locked.expiresAt() - 1,
                        "Expiry-after launch happens one real tick before eye expiry: now=" + now
                                + " expires=" + locked.expiresAt());
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01,
                        "Expiry-after launch spends 20 mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Expiry-after launch keeps max(36,30) cooldown floor");
            }
            if (launched[0] && !checked[0] && !AbilityRuntime.moving(actor)) {
                checked[0] = true;
                near(actor.getX() - s.origin.x, 9.0, 0.12, "Expiry-after dash keeps locked north line x");
                near(actor.getZ() - s.origin.z, -9.0, 0.12, "Expiry-after dash completes full 9-block path");
                assertWindowCleared(actor, "Expiry-after dash completes without opening a stage 3 window");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Expiry-after hasOpenWindow false on stop");
                h.assertTrue(WindEyes.count(actor) == 1
                                && WindEyes.active(actor).getFirst().id() == substitute[0].id(),
                        "Expiry-after dash never switches to the substitute eye");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.EXPIRED
                                && WindEyes.lastRemovedId(actor) == locked.id(),
                        "Expiry-after locked eye records EXPIRED");
                near(BASE_HP - enemy.getHealth(), 45.0, 0.1,
                        "Expiry-after dash resolves path damage only (no vortex)");
                near(speedRatio(enemy), 1.0, 0.02, "Expiry-after no vortex means no slow");
                h.assertTrue(countSound(s, actor, EYE_DETONATE) == 1,
                        "Expiry-after recast leg triggers no second eye_detonate");
                h.assertTrue(countSound(s, actor, DASH2) == 1, "Expiry-after recast plays dash2 once");
                complete(s);
            }
        });
    }

    private void alternatingTargetsStage() {
        Stage s = newStage("alternating_targets");
        s.warmup = 8;
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        ServerPlayer a = hero(s, s.origin.add(4.5, 0, 0), "shuo", Faction.DESTRUCTION);
        ServerPlayer b = hero(s, s.origin.add(5.0, 0, 2.2), "shuo", Faction.DESTRUCTION);
        learn(actor, 2);
        var west = WindEyes.spawnAt(actor, s.origin.add(2, 0, 0));
        var center = WindEyes.spawnAt(actor, s.origin.add(4, 0, 0));
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        h.assertTrue(west != null && center != null && east != null, "Alternating fixture eyes spawn");
        boolean[] slowChecked = {false};
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 5) {
                near(BASE_HP - a.getHealth(), 85.0, 0.2,
                        "Leg1 A takes path 45 + vortex 40 at 100%");
                near(BASE_HP - b.getHealth(), 0.0, 0.01, "Leg1 B is untouched before first hit");
                h.assertTrue(WindEyes.count(actor) == 2 && WindEyes.lastRemovedId(actor) == west.id(),
                        "Leg1 detonates only the west eye along the overlapping line");
                assertWindowOpen(actor, WINDOW, 2, "Alternating leg1 opens stage 2 window");
            }
            if (t == 6) {
                actor.setYRot(90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == east.id(),
                        "Leg2 locks the east eye (first on reverse path)");
            }
            if (t == 8) {
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01, "Alternating leg2 spends 20 mana");
                h.assertTrue(AbilityRuntime.moving(actor), "Alternating leg2 launches");
            }
            if (t == 12) {
                near(actor.getX() - s.origin.x, 0.0, 0.12, "Alternating leg2 returns to origin x");
                near(BASE_HP - a.getHealth(), 85.0 + 55.25, 0.25,
                        "Leg2 A takes path 45 + vortex 40 at 65% (shared leg multiplier)");
                near(BASE_HP - b.getHealth(), 40.0, 0.2,
                        "Leg2 new target B starts at 100% (vortex 40)");
                h.assertTrue(WindEyes.count(actor) == 1 && WindEyes.lastRemovedId(actor) == east.id(),
                        "Leg2 detonates the east eye and preserves the center eye");
                assertWindowOpen(actor, WINDOW, 3, "Alternating leg2 opens stage 3 window");
                near(speedRatio(a), 0.80, 0.03, "A slow stays 20% after refresh");
                near(speedRatio(b), 0.80, 0.03, "B slow stays 20% after refresh");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Alternating leg2 keeps max(36,30) without refund");
            }
            if (t == 13) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == center.id(),
                        "Leg3 locks the remaining center eye");
            }
            if (t == 15) {
                near(PlayerDataProvider.get(actor).getMana(), 590f, 0.01, "Alternating leg3 spends 20 mana");
                h.assertTrue(AbilityRuntime.moving(actor), "Alternating leg3 launches");
            }
            if (t == 19) {
                near(actor.getX() - s.origin.x, 9.0, 0.12, "Alternating leg3 ends at East 9");
                near(BASE_HP - a.getHealth(), 85.0 + 55.25 + 42.5, 0.3,
                        "Leg3 A takes path 45 + vortex 40 at 50% (shared leg multiplier)");
                near(BASE_HP - b.getHealth(), 40.0 + 26.0, 0.25,
                        "Leg3 B takes vortex 40 at 65%");
                h.assertTrue(WindEyes.count(actor) == 0 && WindEyes.lastRemovedId(actor) == center.id(),
                        "Leg3 detonates the last eye");
                assertWindowCleared(actor, "Leg3 never opens another window");
                near(speedRatio(a), 0.80, 0.03, "A slow refreshed without stacking (not 0.64)");
                near(speedRatio(b), 0.80, 0.03, "B slow refreshed without stacking (not 0.64)");
                near(PlayerDataProvider.get(actor).getMana(), 590f, 0.01,
                        "Alternating total mana 700-70-20-20=590");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Alternating recasts never refund cooldown");
            }
            if (t == 60 && !slowChecked[0]) {
                slowChecked[0] = true;
                near(speedRatio(a), 1.0, 0.02, "A 20-tick slow expires after its refreshed duration");
                near(speedRatio(b), 1.0, 0.02, "B 20-tick slow expires after its refreshed duration");
                complete(s);
            }
        });
    }

    private void duplicateInputsStage() {
        Stage s = newStage("duplicate_inputs");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -6));
        h.assertTrue(east != null && north != null, "Duplicate fixture eyes spawn");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 6) {
                assertWindowOpen(actor, WINDOW - 1, 2, "Duplicate fixture leg1 window open");
                actor.setYRot(180);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(), "First same-tick recast accepted");
                assertWindowInputClosed(actor, "First recast consumes window; duplicate blocked pending");
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 630f,
                        "Duplicate same-tick input spends no extra mana");
            }
            if (t == 7) {
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 630f,
                        "Duplicate during windup tick 1 spends nothing");
                h.assertTrue(countSound(s, actor, DASH2) == 0, "Duplicate windup input launches no extra leg");
            }
            if (t == 8) {
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01, "Single accepted recast spends 20 mana");
                h.assertTrue(AbilityRuntime.moving(actor), "Single recast leg launches");
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 610f,
                        "Duplicate during dash spends nothing");
            }
            if (t >= 9 && t <= 11 && AbilityRuntime.moving(actor)) {
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 610f,
                        "Repeated dash input never queues or spends mana at tick " + t);
            }
            if (t == 12) {
                near(actor.getZ() - s.origin.z, -9.0, 0.12, "Duplicate fixture single leg2 ends at North 9");
                h.assertTrue(countSound(s, actor, DASH2) == 1 && countSound(s, actor, DASH3) == 0,
                        "Duplicate inputs spawn exactly one leg2 and no leg3");
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01, "Duplicate total spend stays 20 mana");
                assertWindowOpen(actor, WINDOW, 3, "Single leg2 detonation opens stage 3 window normally");
                h.assertTrue(WindEyes.count(actor) == 0, "North eye detonated by the single leg2");
            }
            if (t == 15) {
                h.assertTrue(countSound(s, actor, DASH3) == 0 && !AbilityRuntime.moving(actor)
                                && PlayerDataProvider.get(actor).getMana() == 610f,
                        "Rapid inputs never auto-trigger a third leg");
                complete(s);
            }
        });
    }

    private void cancelKeyStage() {
        Stage s = newStage("cancel_key");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        h.assertTrue(east != null, "Cancel fixture leg1 eye spawns");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 6) {
                assertWindowOpen(actor, WINDOW - 1, 2, "Cancel fixture window open before cancel");
                CharacterActions.cancelPlacement(actor);
                assertWindowCleared(actor, "Cancel key closes the Q window immediately");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Cancel key clears hasOpenWindow");
                near(PlayerDataProvider.get(actor).getMana(), 630f, 0.01, "Cancel key spends no mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Cancel key leaves cooldown untouched");
                near(actor.getX() - s.origin.x, 9.0, 0.12, "Cancel key does not move actor");
            }
            if (t == 7) {
                PlayerDataProvider.get(actor).setCooldown(Q_ID, 0);
                actor.setYRot(90); // West, no eye on path
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Fresh Q after cancel is normal Q, not recast");
                near(PlayerDataProvider.get(actor).getMana(), 560f, 0.01,
                        "Fresh Q after cancel spends baseline 70 mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 180,
                        "Fresh Q after cancel sets baseline 180t cooldown");
                h.assertTrue(AbilityRuntime.moving(actor), "Fresh Q after cancel starts normal dash");
                h.assertTrue(countSound(s, actor, DASH1) == 2 && countSound(s, actor, DASH2) == 0,
                        "Fresh Q after cancel plays dash1, not dash2");
                complete(s);
            }
        });
    }

    private void otherSkillClosesStage() {
        Stage s = newStage("other_skill_closes");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2, 3);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        h.assertTrue(east != null, "Other-skill fixture leg1 eye spawns");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 6) {
                assertWindowOpen(actor, WINDOW - 1, 2, "Other-skill fixture window open");
                actor.setYRot(90);
                SkillSystem.cast(actor, CharacterType.SLOT_W);
                assertWindowCleared(actor, "Another active skill commit closes the Q window");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Other skill commit clears hasOpenWindow");
                near(PlayerDataProvider.get(actor).getMana(), 565f, 0.01,
                        "Leg1 70 + W 65 = 135 mana spent");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(W_ID) == 160,
                        "W committed with its 160t cooldown");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Q cooldown unaffected by other skill commit");
                h.assertTrue(countSound(s, actor, DASH2) == 0, "Window-closing W spawns no Q recast leg");
            }
            if (t == 7) {
                assertWindowCleared(actor, "Window stays closed after W commit");
                complete(s);
            }
        });
    }

    private void wallStopLeg1Stage() {
        Stage s = newStage("wall_stop_leg1");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var eye = WindEyes.spawnAt(actor, s.origin.add(3, 0, 0));
        h.assertTrue(eye != null, "Wall-stop leg1 eye spawns");
        buildWall(s, 6, 6, -2, 2, 0, 2);
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 3) {
                near(actor.getX() - s.origin.x, 4.5, 0.12, "Wall-stopped leg1 stops before wall at x=6");
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                && WindEyes.lastRemovedId(actor) == eye.id(),
                        "Wall-stopped leg1 still detonated the eye on its swept path");
                assertWindowCleared(actor, "Wall stop does not open recast window");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Wall stop hasOpenWindow false");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Leg1 real detonation still refunds 80% despite wall stop");
                near(PlayerDataProvider.get(actor).getMana(), 630f, 0.01, "Wall-stopped leg1 costs 70 mana");
                complete(s);
            }
        });
    }

    private void wallStopRecastStage() {
        Stage s = newStage("wall_stop_recast");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        learn(actor, 2);
        var east = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        var north = WindEyes.spawnAt(actor, s.origin.add(9, 0, -2));
        h.assertTrue(east != null && north != null, "Wall-stop recast fixture eyes spawn");
        buildWall(s, 8, 10, -4, -4, 0, 2);
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 6) {
                actor.setYRot(180);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == north.id(), "Wall-stop recast locks North eye");
            }
            if (t == 8) {
                near(PlayerDataProvider.get(actor).getMana(), 610f, 0.01, "Wall-stop recast spends 20 mana");
                h.assertTrue(AbilityRuntime.moving(actor), "Wall-stop recast launches");
            }
            if (t == 9) {
                near(actor.getZ() - s.origin.z, -2.25, 0.12, "Wall-stop recast stops before wall at z=-4");
                h.assertTrue(WindEyes.count(actor) == 0 && WindEyes.lastRemovedId(actor) == north.id(),
                        "Wall-stop recast detonates locked eye on swept path");
                assertWindowCleared(actor, "Wall-stopped recast leg2 does not open stage 3 window");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Wall-stop recast hasOpenWindow false");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 36,
                        "Wall-stop recast keeps floor and gives no refund");
                complete(s);
            }
        });
    }

    private void basicAttackNoExtendStage() {
        Stage s = newStage("basic_no_extend");
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        ServerPlayer enemy = hero(s, s.origin.add(9, 0, 2), "shuo", Faction.DESTRUCTION);
        learn(actor, 2);
        var eye = WindEyes.spawnAt(actor, s.origin.add(6, 0, 0));
        h.assertTrue(eye != null, "Basic-attack fixture eye spawns");
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(-90);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (t == 5) {
                assertWindowOpen(actor, WINDOW, 2, "Basic-attack fixture window opens at tick 0");
                actor.setYRot(0);
            }
            if (t == 7) {
                assertWindowOpen(actor, WINDOW - 2, 2, "Basic-attack fixture reaches offset 2");
                float loss = basic(actor, enemy);
                h.assertTrue(loss > 0, "Basic attack actually hit adjacent enemy");
                assertWindowOpen(actor, WINDOW - 2, 2, "Basic attack does not extend recast window");
                h.assertTrue(GaleThrustSkill.windowTicks(actor) == WINDOW - 2,
                        "Window remaining ticks unchanged by basic attack");
            }
            if (t == 8) {
                assertWindowOpen(actor, WINDOW - 3, 2, "Window keeps counting down after basic attack");
                near(PlayerDataProvider.get(actor).getMana(), 630f, 0.01,
                        "Basic attack does not spend or refund Q mana");
                complete(s);
            }
        });
    }

    private void comboStage() {
        Stage s = newStage("combo");
        s.warmup = 8;
        s.tickCooldowns = true;
        ServerPlayer actor = hero(s, s.origin, "sulan", Faction.GUARDIAN);
        ServerPlayer enemy = hero(s, s.origin.add(0, 0, 5), "shuo", Faction.DESTRUCTION);
        learn(actor, 2, 3, 5);
        buildWall(s, -2, 2, 14, 14, 0, 2);
        boolean[] wCast = {false};
        boolean[] q1Cast = {false};
        boolean[] leg1Checked = {false};
        boolean[] ebCast = {false};
        boolean[] ebEyeSeen = {false};
        boolean[] finalCast = {false};
        int[] ebCastTick = {-1};
        int[] finalCastTick = {-1};
        int[] ebEyeId = {0};
        runStage(s, t -> {
            if (t == 1) {
                actor.setYRot(0);
                SkillSystem.cast(actor, CharacterType.SLOT_W);
                wCast[0] = true;
                near(PlayerDataProvider.get(actor).getMana(), 635f, 0.01, "Combo W spends 65 mana");
            }
            if (wCast[0] && !q1Cast[0] && t >= 4 && WindEyes.count(actor) >= 1) {
                q1Cast[0] = true;
                actor.setYRot(0);
                near(BASE_HP - enemy.getHealth(), 35.0, 0.1, "Combo W hits planted target for 35");
                h.assertTrue(PlayerDataProvider.get(actor).getMana() == 635f,
                        "Combo Q starts after W spent 65 mana");
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                near(PlayerDataProvider.get(actor).getMana(), 565f, 0.01, "Combo Q leg1 spends 70 mana");
            }
            if (q1Cast[0] && !leg1Checked[0] && PlayerDataProvider.get(actor).getBuff(BUFF) > 0) {
                leg1Checked[0] = true;
                assertWindowOpen(actor, WINDOW, 2, "Combo Q leg1 opens recast window");
                near(actor.getZ() - s.origin.z, 9.0, 0.15, "Combo Q leg1 dashes 9 blocks to planted target side");
                near(BASE_HP - enemy.getHealth(), 120.0, 0.2,
                        "Combo Q leg1 path 45 + vortex 40 on W-planted target");
                int cd = PlayerDataProvider.get(actor).getCooldown(Q_ID);
                h.assertTrue(cd >= 10 && cd <= 36,
                        "Combo Q leg1 refunds ~80% cooldown: " + cd);
                h.assertTrue(countSound(s, actor, THROW) == 1, "Combo W plays throw cue");
                h.assertTrue(countSound(s, actor, EYE_DETONATE) == 1, "Combo Q leg1 plays eye_detonate");
                actor.setYRot(0);
                SkillSystem.cast(actor, CharacterType.SLOT_E);
                ebCast[0] = true;
                ebCastTick[0] = t;
                assertWindowCleared(actor, "Combo E-B cast closes Q recast window");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Combo E-B leaves Q window closed");
                near(PlayerDataProvider.get(actor).getMana(), 460f, 0.01, "Combo E-B spends 105 mana (565-105)");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(EB_ID) == 320,
                        "Combo E-B starts 320t cooldown");
                h.assertTrue(countSound(s, actor, RETURN_THROW) == 1, "Combo E-B plays return_throw cue");
            }
            if (ebCast[0] && !ebEyeSeen[0] && WindEyes.count(actor) == 1) {
                ebEyeSeen[0] = true;
                var eye = WindEyes.active(actor).getFirst();
                ebEyeId[0] = eye.id();
                h.assertTrue(eye.pos().z - s.origin.z > 12.0 && eye.pos().z - s.origin.z < 14.5,
                        "Combo E-B plants turnaround eye before the wall: relZ=" + (eye.pos().z - s.origin.z));
            }
            if (ebEyeSeen[0] && !finalCast[0] && PlayerDataProvider.get(actor).getCooldown(Q_ID) == 0
                    && t >= ebCastTick[0] + 12) {
                finalCast[0] = true;
                finalCastTick[0] = t;
                actor.setYRot(0);
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                near(PlayerDataProvider.get(actor).getMana(), 390f, 0.01,
                        "Combo final Q spends 70 mana (460-70=390)");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(Q_ID) == 180,
                        "Combo final Q starts a fresh 180t cooldown");
                h.assertTrue(countSound(s, actor, DASH1) == 2 && countSound(s, actor, DASH2) == 0,
                        "Combo has two normal Q legs and zero recasts");
            }
            if (finalCast[0] && t == finalCastTick[0] + 1) {
                near(actor.getZ() - s.origin.z, 11.25, 0.2, "Combo final Q wall-stops before z=14 wall");
                h.assertTrue(WindEyes.count(actor) == 0 && WindEyes.lastRemovedId(actor) == ebEyeId[0],
                        "Combo final Q detonates the E-B turnaround eye");
                assertWindowCleared(actor, "Combo final wall-stopped Q opens no window");
                h.assertTrue(!GaleThrustSkill.hasOpenWindow(actor), "Combo final Q hasOpenWindow false");
                int cd = PlayerDataProvider.get(actor).getCooldown(Q_ID);
                h.assertTrue(cd >= 10 && cd <= 40, "Combo final Q real detonation refunds ~80% cooldown: " + cd);
                near(PlayerDataProvider.get(actor).getMana(), 390f, 0.01,
                        "Combo total mana 700-65-70-105-70=390");
                near(BASE_HP - enemy.getHealth(), 120.0, 0.2,
                        "Combo enemy only damaged by W(35)+Q path(45)+vortex(40)=120");
                h.assertTrue(hasDashCueCount(s, actor, WindCastAnimation.DASH_START, 1f) == 2,
                        "Combo both normal Q dashes carry stage 1 cues");
                h.assertTrue(enemyNonPersonalVfx(s, actor, enemy) >= 1,
                        "Combo enemy receives Sulan non-personal warning visuals");
                h.assertTrue(hasOwnVfx(s, actor, AbilityVfxGeometry.CHARGE, WindCastAnimation.CAST),
                        "Combo W/E-B release cues reach the caster");
                complete(s);
            }
        });
    }

    // ------------------------------------------------------------------ stage plumbing

    private Stage newStage(String name) {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 64, 80 + (idx / 4) * 32, 806));
        CombatChunks.prepare(h.getLevel(), base);
        Stage stage = new Stage(name, Vec3.atBottomCenterOf(base));
        stages.add(stage);
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 16; z++) {
                for (int y = -1; y <= 2; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    stage.place(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return stage;
    }

    private void runStage(Stage stage, IntConsumer body) {
        for (int delay = 1; delay <= MAX_TICKS; delay++) {
            int tick = delay - stage.warmup;
            h.runAfterDelay(delay, () -> {
                if (stage.done || failed) return;
                if (tick < 1) return;
                try {
                    for (ServerPlayer p : new ArrayList<>(stage.actors)) {
                        if (stage.tickCooldowns) PlayerDataProvider.get(p).tickCooldowns();
                        if (AbilityRuntime.moving(p)) {
                            p.move(MoverType.SELF, p.getDeltaMovement());
                            p.setOnGround(true);
                        }
                        AbilityRuntime.tick(p);
                    }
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
                        restoreSettings();
                    }
                    throw failure;
                }
            });
        }
    }

    private ServerPlayer hero(Stage stage, Vec3 at, String role, Faction faction) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        List<SoundSeen> heard = new ArrayList<>();
        List<VfxSeen> seen = new ArrayList<>();
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSoundPacket sound) {
                    heard.add(new SoundSeen(sound.getSound().value().location().getPath(),
                            h.getLevel().getGameTime(), sound.getVolume(), sound.getPitch()));
                } else if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload vfx) {
                    seen.add(new VfxSeen(vfx.owner(), vfx.kind(), vfx.angle(), vfx.radius(),
                            vfx.personal(), vfx.variant(), vfx.from(), vfx.to()));
                }
            }
        };
        stage.sounds.put(p.getUUID(), heard);
        stage.vfx.put(p.getUUID(), seen);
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
        h.getLevel().addNewPlayer(p);
        stage.levelPlayers.add(p);
        stage.actors.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node("sulan", idx).getId(), 1);
        }
    }

    private static int invulnerableTime(ServerPlayer p) {
        try {
            Field field = Entity.class.getDeclaredField("invulnerableTime");
            field.setAccessible(true);
            return field.getInt(p);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private float basic(ServerPlayer actor, LivingEntity target) {
        try {
            Field ticker = LivingEntity.class.getDeclaredField("attackStrengthTicker");
            ticker.setAccessible(true);
            ticker.setInt(actor, 200);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        actor.setOnGround(true);
        actor.fallDistance = 0;
        actor.getRandom().setSeed(689L);
        target.damageCooldownTime = 0;
        float before = target.getHealth();
        actor.attack(target);
        return before - target.getHealth();
    }

    private long countSound(Stage s, ServerPlayer p, String path) {
        return s.sounds.getOrDefault(p.getUUID(), List.of()).stream()
                .filter(sound -> sound.path().equals(path)).count();
    }

    private boolean hasOwnVfx(Stage s, ServerPlayer p, int kind, int angle) {
        return s.vfx.getOrDefault(p.getUUID(), List.of()).stream()
                .anyMatch(v -> v.owner() == p.getId() && v.personal() && v.kind() == kind
                        && (int) v.angle() == angle);
    }

    private boolean hasDashCue(Stage s, ServerPlayer p, int angle, float stage) {
        return s.vfx.getOrDefault(p.getUUID(), List.of()).stream()
                .anyMatch(v -> v.owner() == p.getId() && v.personal() && v.kind() == AbilityVfxGeometry.CHARGE
                        && (int) v.angle() == angle && Math.abs(v.radius() - stage) < 0.001f);
    }

    private long hasDashCueCount(Stage s, ServerPlayer p, int angle, float stage) {
        return s.vfx.getOrDefault(p.getUUID(), List.of()).stream()
                .filter(v -> v.owner() == p.getId() && v.personal() && v.kind() == AbilityVfxGeometry.CHARGE
                        && (int) v.angle() == angle && Math.abs(v.radius() - stage) < 0.001f)
                .count();
    }

    private long countTelegraphsSelf(Stage s, ServerPlayer actor) {
        return s.vfx.getOrDefault(actor.getUUID(), List.of()).stream()
                .filter(v -> v.owner() == actor.getId() && !v.personal()
                        && v.kind() == AbilityVfxGeometry.CHARGE && (int) v.angle() == 359
                        && Math.abs(v.radius() - (float) GaleThrustSkill.PATH_RADIUS) < 0.001f)
                .count();
    }

    private long countTelegraphs(Stage s, ServerPlayer actor, ServerPlayer viewer) {
        if (viewer == actor) return countTelegraphsSelf(s, actor);
        return s.vfx.getOrDefault(viewer.getUUID(), List.of()).stream()
                .filter(v -> v.owner() == actor.getId() && !v.personal()
                        && v.kind() == AbilityVfxGeometry.CHARGE && (int) v.angle() == 359
                        && Math.abs(v.radius() - (float) GaleThrustSkill.PATH_RADIUS) < 0.001f
                        && v.from().distanceToSqr(v.to()) > 0.01)
                .count();
    }

    private long enemyNonPersonalVfx(Stage s, ServerPlayer actor, ServerPlayer viewer) {
        return s.vfx.getOrDefault(viewer.getUUID(), List.of()).stream()
                .filter(v -> v.owner() == actor.getId() && !v.personal()
                        && v.variant() == 2)
                .count();
    }

    private void assertWindowOpen(ServerPlayer p, int expectedRemaining, int expectedStage, String label) {
        PlayerData d = PlayerDataProvider.get(p);
        h.assertTrue(d.getBuff(BUFF) == expectedRemaining
                        && WindEyes.qWindowTicks(p) == expectedRemaining
                        && WindEyes.qStage(p) == expectedStage
                        && GaleThrustSkill.hasOpenWindow(p),
                label + " expected=" + expectedRemaining + "/" + expectedStage
                        + " actual buff=" + d.getBuff(BUFF) + " qWindow=" + WindEyes.qWindowTicks(p)
                        + " qStage=" + WindEyes.qStage(p) + " hasOpen=" + GaleThrustSkill.hasOpenWindow(p));
    }

    private void assertWindowCleared(ServerPlayer p, String label) {
        PlayerData d = PlayerDataProvider.get(p);
        h.assertTrue(d.getBuff(BUFF) == 0 && WindEyes.qWindowTicks(p) == 0
                        && WindEyes.qStage(p) == 0 && WindEyes.lockedFirstEyeId(p) == 0,
                label + " buff=" + d.getBuff(BUFF) + " qWindow=" + WindEyes.qWindowTicks(p)
                        + " qStage=" + WindEyes.qStage(p) + " lock=" + WindEyes.lockedFirstEyeId(p));
    }

    private void assertWindowInputClosed(ServerPlayer p, String label) {
        PlayerData d = PlayerDataProvider.get(p);
        h.assertTrue(d.getBuff(BUFF) == 0 && WindEyes.qWindowTicks(p) == 0 && WindEyes.qStage(p) == 0,
                label + " buff=" + d.getBuff(BUFF) + " qWindow=" + WindEyes.qWindowTicks(p)
                        + " qStage=" + WindEyes.qStage(p));
    }

    private void buildWall(Stage s, int xMin, int xMax, int zMin, int zMax, int yMin, int yMax) {
        BlockPos base = BlockPos.containing(s.origin);
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                for (int y = yMin; y <= yMax; y++) {
                    s.place(base.offset(x, y, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
    }

    private void buildAir(Stage s, int xMin, int xMax, int zMin, int zMax, int yMin, int yMax) {
        BlockPos base = BlockPos.containing(s.origin);
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                for (int y = yMin; y <= yMax; y++) {
                    s.place(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    private static double speedRatio(LivingEntity e) {
        var attr = e.getAttribute(Attributes.MOVEMENT_SPEED);
        return attr.getValue() / attr.getBaseValue();
    }

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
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
        for (ServerPlayer p : new ArrayList<>(stage.actors)) {
            AbilityRuntime.clear(p);
            ActionTime.clearTarget(p.getUUID());
            SilenceSystem.clearFor(p.getUUID());
            KnockbackBuffer.clear(p.getUUID());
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

    private void cleanupAll() {
        for (Stage s : stages) {
            if (!s.done) {
                s.done = true;
                cleanupStage(s);
            }
        }
    }

    private record SoundSeen(String path, long tick, float volume, float pitch) {}
    private record VfxSeen(int owner, int kind, float angle, float radius, boolean personal, int variant,
                           Vec3 from, Vec3 to) {}

    private final class Stage {
        final String name;
        final Vec3 origin;
        final List<ServerPlayer> actors = new ArrayList<>();
        final List<ServerPlayer> levelPlayers = new ArrayList<>();
        final List<Entity> extra = new ArrayList<>();
        final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
        final Map<UUID, List<SoundSeen>> sounds = new HashMap<>();
        final Map<UUID, List<VfxSeen>> vfx = new HashMap<>();
        int warmup;
        boolean tickCooldowns;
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
}
