package com.myriad.game.hero.casters;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.sulan.WindComboBladeSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.character.skills.sulan.WindWalkingBladeSkill;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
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
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #235 GameTest helper: Wind Walking Blade and Wind Combo Blade passives.
 * Exercises real movement/cast/detonation/basic-hit paths and checks synced state keys.
 */
public final class SulanPassiveChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINISH_TICK = 230;
    private static final String PASSIVE_RETURN = "sulan_passive_return";
    private static final String W_SKILL = WindComboBladeSkill.W_SKILL_ID;

    private record SoundCue(String cue, float volume, float pitch) {}

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final Map<UUID, List<SoundCue>> sounds = new HashMap<>();
    private int arenaIndex;
    private boolean done;

    private ServerPlayer pa1, paEnemy, paCtrl, paCtrlEnemy, paKb, paDash, paSwitch, paRole, paRoleEnemy;
    private ServerPlayer pbQ, pbQEnemy, pbRb, pbRbEnemy, pbRefresh, pbRefreshEnemy, pbNoTrigger,
            pbBorrow, pbBorrowEnemy, pbBranch, pbRole, pbClear, pbCtrl, pbCtrlEnemy;
    private WindEyes.Eye paFirstEye, pbBorrowPreEye, pbRefreshEye1, pbRefreshEye2, pbNoTriggerExpireEye;

    private float paLoss1, paCtrlLoss1, paLoss2, paCtrlLoss2, paLoss3, paCtrlLoss3;
    private float paRoleLoss, paRoleCtrlLoss, pbQLoss, pbQCtrlLoss;
    private float pbRbLoss1, pbRbCtrlLoss1, pbRbLoss2, pbRbCtrlLoss2;
    private float pbRefreshLoss, pbRefreshCtrlLoss;
    private long paSpawnNow, paRoleSpawnNow, pbRefreshNow1, pbRefreshNow2;
    private int paFirstEyeId, pbRefreshEye2Id;
    private int pbQSoundBefore, pbQSoundAfter, pbRbSoundBefore, pbRbSoundAfter1, pbRbSoundAfter2;
    private boolean pbQStopped, pbQHitDone, pbQHasteObserved;
    private boolean pbBorrowReadySeen, pbBorrowHasteSeen;
    private boolean pbRefreshSecondOk, pbRefreshRepeatDetonate, pbClearImmediateOk;
    private int pbQHitAge = -1;

    private SulanPassiveChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        new SulanPassiveChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        try {
            setup();
            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                int age = tick;
                h.runAfterDelay(tick, () -> step(age));
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void setup() {
        // PA main: boundary walking, teleport exclusion, miss, hero slow/eye, 8s ICD, expiry and re-spawn.
        Vec3 paOrigin = arena();
        pa1 = hero(paOrigin, "sulan", Faction.GUARDIAN, false);
        paEnemy = hero(paOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
        paCtrl = hero(paOrigin.add(4, 0, 0), "sulan", Faction.GUARDIAN, false);
        paCtrlEnemy = hero(paOrigin.add(4, 0, 2), "shuo", Faction.DESTRUCTION, true);
        learn(pa1, 0);
        learn(paCtrl, 0);

        Vec3 kbOrigin = arena();
        paKb = hero(kbOrigin, "sulan", Faction.GUARDIAN, false);
        learn(paKb, 0);

        Vec3 dashOrigin = arena();
        paDash = hero(dashOrigin, "sulan", Faction.GUARDIAN, false);
        learn(paDash, 0, 2);

        Vec3 paSwitchOrigin = arena();
        paSwitch = hero(paSwitchOrigin, "sulan", Faction.GUARDIAN, false);
        learn(paSwitch, 0);

        Vec3 paRoleOrigin = arena();
        paRole = hero(paRoleOrigin, "sulan", Faction.GUARDIAN, false);
        paRoleEnemy = hero(paRoleOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
        learn(paRole, 0);

        // PB Q: real Q dash detonation, W 20 -> 0 refund, damage/slow/audio.
        Vec3 pbQOrigin = arena();
        pbQ = hero(pbQOrigin, "sulan", Faction.GUARDIAN, false);
        pbQEnemy = hero(pbQOrigin.add(0, 0, 10), "shuo", Faction.DESTRUCTION, true);
        learn(pbQ, 1, 2, 3);

        // PB R-B: two eyes detonated in the same tick by domain recast, W 60 -> 30, single stored hit.
        Vec3 pbRbOrigin = arena();
        pbRb = hero(pbRbOrigin, "sulan", Faction.GUARDIAN, false);
        pbRbEnemy = hero(pbRbOrigin.add(0, 0, 12), "shuo", Faction.DESTRUCTION, true);
        learn(pbRb, 1, 3, 7);

        // PB refresh/expiry: unspent re-detonation only refreshes; whiff/expiry no refund/audio.
        Vec3 pbRefreshOrigin = arena();
        pbRefresh = hero(pbRefreshOrigin, "sulan", Faction.GUARDIAN, false);
        pbRefreshEnemy = hero(pbRefreshOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
        learn(pbRefresh, 1, 3);

        // PB eviction/expiry: neither triggers.
        Vec3 pbNoTriggerOrigin = arena();
        pbNoTrigger = hero(pbNoTriggerOrigin, "sulan", Faction.GUARDIAN, false);
        learn(pbNoTrigger, 1);

        // PB borrow boost: E-B returning over another own eye does not trigger PB or consume the eye.
        Vec3 pbBorrowOrigin = arena();
        pbBorrow = hero(pbBorrowOrigin, "sulan", Faction.GUARDIAN, false);
        pbBorrowEnemy = hero(pbBorrowOrigin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
        learn(pbBorrow, 1, 5);
        pbBorrowPreEye = WindEyes.spawnAt(pbBorrow, pbBorrowOrigin.add(0, 0, 8));
        h.assertTrue(pbBorrowPreEye != null, "PB borrow fixture eye spawned");

        Vec3 pbBranchOrigin = arena();
        pbBranch = hero(pbBranchOrigin, "sulan", Faction.GUARDIAN, false);
        learn(pbBranch, 1);

        Vec3 pbRoleOrigin = arena();
        pbRole = hero(pbRoleOrigin, "sulan", Faction.GUARDIAN, false);
        learn(pbRole, 1);

        Vec3 pbClearOrigin = arena();
        pbClear = hero(pbClearOrigin, "sulan", Faction.GUARDIAN, false);
        learn(pbClear, 1);

        Vec3 pbCtrlOrigin = arena();
        pbCtrl = hero(pbCtrlOrigin, "sulan", Faction.GUARDIAN, false);
        pbCtrlEnemy = hero(pbCtrlOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
        learn(pbCtrl, 1);
    }

    private void actionBeforeTick(int age) {
        // PA1: teleport (single step > STEP_LIMIT) is ignored; then 24 qualified blocks in 0.5 steps.
        if (age == 2) {
            pa1.setPos(pa1.position().add(0, 0, -3));
            pa1.setOnGround(true);
        }
        if (age == 3) {
            pa1.setPos(pa1.position().add(0, 0, 3));
            pa1.setOnGround(true);
        }
        if (age >= 4 && age <= 51) walkAlternating(pa1, age, 0.5);
        if (age == 52) pa1.swing(InteractionHand.MAIN_HAND, pa1.getMainHandItem().getAttackAnimation(), false);
        if (age == 53) {
            paLoss1 = basic(pa1, paEnemy);
            paCtrlLoss1 = basic(paCtrl, paCtrlEnemy);
            paSpawnNow = h.getLevel().getGameTime();
        }
        if (age >= 54 && age <= 101) walkAlternating(pa1, age, 0.5);
        if (age == 102) {
            paLoss2 = basic(pa1, paEnemy);
            paCtrlLoss2 = basic(paCtrl, paCtrlEnemy);
        }
        if (age >= 103 && age <= 150) walkAlternating(pa1, age, 0.5);
        if (age == 214) {
            paLoss3 = basic(pa1, paEnemy);
            paCtrlLoss3 = basic(paCtrl, paCtrlEnemy);
        }

        // PA knockback window: forced movement never charges; a normal step after the buffer does.
        if (age == 2) {
            KnockbackBuffer.apply(paKb, new Vec3(0.5, 0, 0));
        }
        if (age >= 3 && age <= 22) walkAlternating(paKb, age, 0.5);

        // PA slowed Q dash: 23.75 blocks + 9-block dash (final short step included) never crosses 24.
        if (age >= 2 && age <= 96) walkAlternating(paDash, age, 0.25);
        if (age == 97) {
            ActionTime.apply(paDash.getUUID(), paDash.getUUID(), "sulan_passive_dash", 0.5,
                    h.getLevel().getGameTime() + 40);
            SkillSystem.cast(paDash, CharacterType.SLOT_Q);
        }
        if (age == 106) {
            paDash.move(MoverType.PLAYER, new Vec3(0.25, 0, 0));
            paDash.setOnGround(true);
        }

        // PA branch switch: charge then switch to PB clears PA state; switching back starts fresh.
        if (age >= 2 && age <= 25) walkAlternating(paSwitch, age, 1.0);
        if (age == 26) {
            PlayerData d = PlayerDataProvider.get(paSwitch);
            d.setSkillLevel("g1_sulan_pa", 0);
            d.setSkillLevel("g1_sulan_pb", 1);
        }
        if (age == 27) {
            PlayerData d = PlayerDataProvider.get(paSwitch);
            d.setSkillLevel("g1_sulan_pa", 1);
            d.setSkillLevel("g1_sulan_pb", 0);
        }
        if (age == 28) walkAlternating(paSwitch, age, 0.5);

        // PA character switch: active charge + ICD cleared by role change.
        if (age >= 2 && age <= 25) walkAlternating(paRole, age, 1.0);
        if (age == 26) {
            paRoleLoss = basic(paRole, paRoleEnemy);
            paRoleCtrlLoss = basic(paCtrl, paCtrlEnemy);
            paRoleSpawnNow = h.getLevel().getGameTime();
        }
        if (age >= 27 && age <= 50) walkAlternating(paRole, age, 1.0);
        if (age == 51) PlayerDataProvider.get(paRole).setCharacterId("yingxiao");

        // PB Q: fixture eye on the dash line, real Q detonation, then hit with W remaining 20.
        if (age == 1) WindEyes.spawnAt(pbQ, pbQ.position().add(0, 0, 3));
        if (age == 2) SkillSystem.cast(pbQ, CharacterType.SLOT_Q);
        if (pbQStopped && !pbQHitDone) {
            PlayerDataProvider.get(pbQ).setCooldown(W_SKILL, 20);
            pbQSoundBefore = countCue(pbQ, PASSIVE_RETURN);
            pbQLoss = basic(pbQ, pbQEnemy);
            pbQCtrlLoss = basic(pbCtrl, pbCtrlEnemy);
            pbQSoundAfter = countCue(pbQ, PASSIVE_RETURN);
            pbQHitDone = true;
            pbQHitAge = age;
        }

        // PB R-B: opening spawns 2 eyes; recast at 10+t detonates both same tick.
        if (age == 1) SkillSystem.cast(pbRb, CharacterType.SLOT_R);
        if (age == 12) SkillSystem.cast(pbRb, CharacterType.SLOT_R);
        if (age == 13) {
            PlayerData d = PlayerDataProvider.get(pbRb);
            pbRbEnemy.setPos(pbRb.position().add(0, 0, 2));
            pbRbEnemy.setOnGround(true);
            d.setCooldown(W_SKILL, 60);
            pbRbSoundBefore = countCue(pbRb, PASSIVE_RETURN);
            pbRbLoss1 = basic(pbRb, pbRbEnemy);
            pbRbCtrlLoss1 = basic(pbCtrl, pbCtrlEnemy);
            pbRbSoundAfter1 = countCue(pbRb, PASSIVE_RETURN);
        }
        if (age == 14) {
            pbRbLoss2 = basic(pbRb, pbRbEnemy);
            pbRbCtrlLoss2 = basic(pbCtrl, pbCtrlEnemy);
            pbRbSoundAfter2 = countCue(pbRb, PASSIVE_RETURN);
        }

        // PB refresh: detonate at 1, whiff at 5, re-detonate at 31 (only refresh), expiry at 91, hit at 92.
        if (age == 1) {
            PlayerDataProvider.get(pbRefresh).setCooldown(W_SKILL, 60);
            pbRefreshEye1 = WindEyes.spawnAt(pbRefresh, pbRefresh.position().add(0, 0, 4));
            if (pbRefreshEye1 != null) WindEyes.detonate(pbRefresh, pbRefreshEye1.id());
        }
        if (age == 5) {
            pbRefresh.swing(InteractionHand.MAIN_HAND, pbRefresh.getMainHandItem().getAttackAnimation(), false);
        }
        if (age == 31) {
            pbRefreshEye2 = WindEyes.spawnAt(pbRefresh, pbRefresh.position().add(0, 0, 6));
            pbRefreshSecondOk = pbRefreshEye2 != null && WindEyes.detonate(pbRefresh, pbRefreshEye2.id());
            pbRefreshEye2Id = pbRefreshEye2 == null ? 0 : pbRefreshEye2.id();
        }
        if (age == 32) pbRefreshRepeatDetonate = WindEyes.detonate(pbRefresh, pbRefreshEye2Id);
        if (age == 92) {
            pbRefreshLoss = basic(pbRefresh, pbRefreshEnemy);
            pbRefreshCtrlLoss = basic(pbCtrl, pbCtrlEnemy);
        }

        // PB eviction and natural expiry never trigger.
        if (age == 2) {
            WindEyes.spawnAt(pbNoTrigger, pbNoTrigger.position().add(0, 0, 2));
            WindEyes.spawnAt(pbNoTrigger, pbNoTrigger.position().add(2, 0, 2));
            WindEyes.spawnAt(pbNoTrigger, pbNoTrigger.position().add(-2, 0, 2));
            WindEyes.spawnAt(pbNoTrigger, pbNoTrigger.position().add(0, 0, 4));
        }
        if (age == 4) {
            pbNoTriggerExpireEye = WindEyes.spawnAt(pbNoTrigger, pbNoTrigger.position().add(0, 0, 6));
        }

        // PB borrow: E-B return sweeps the pre-existing eye.
        if (age == 1) SkillSystem.cast(pbBorrow, CharacterType.SLOT_E);

        // PB branch/character/clear cleanup.
        if (age == 1) {
            WindEyes.Eye eye = WindEyes.spawnAt(pbBranch, pbBranch.position().add(0, 0, 2));
            if (eye != null) WindEyes.detonate(pbBranch, eye.id());
        }
        if (age == 2) {
            PlayerData d = PlayerDataProvider.get(pbBranch);
            d.setSkillLevel("g1_sulan_pb", 0);
            d.setSkillLevel("g1_sulan_pa", 1);
        }
        if (age == 1) {
            WindEyes.Eye eye = WindEyes.spawnAt(pbRole, pbRole.position().add(0, 0, 2));
            if (eye != null) WindEyes.detonate(pbRole, eye.id());
        }
        if (age == 2) {
            WindEyes.spawnAt(pbRole, pbRole.position().add(0, 0, 4));
            PlayerDataProvider.get(pbRole).setCharacterId("yingxiao");
        }
        if (age == 1) {
            WindEyes.Eye eye = WindEyes.spawnAt(pbClear, pbClear.position().add(0, 0, 2));
            if (eye != null) WindEyes.detonate(pbClear, eye.id());
        }
        if (age == 2) {
            AbilityRuntime.clear(pbClear);
            PlayerData pbClearData = PlayerDataProvider.get(pbClear);
            pbClearImmediateOk = pbClearData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                    && pbClearData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                    && pbClearData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0
                    && Math.abs(speedRatio(pbClear) - 1.0) < 0.001;
        }
    }

    private void step(int age) {
        if (done) return;
        try {
            actionBeforeTick(age);
            for (ServerPlayer p : actors) {
                if (AbilityRuntime.moving(p)) {
                    p.move(MoverType.SELF, p.getDeltaMovement());
                    p.setOnGround(true);
                }
                AbilityRuntime.tick(p);
            }
            checkAfterTick(age);
            if (age == FINISH_TICK) {
                cleanup();
                System.out.println("[MYRIAD-SULAN-PASSIVE] PASS: PA 24b/step/dash/teleport/knockback/miss/slow/eye/8s ICD/expiry + PB Q/R-B detonation/haste/refresh/single-hit/W refund/slow/audio/miss/expiry/evict/borrow/switch cleanup");
                h.succeed();
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void checkAfterTick(int age) {
        PlayerData pa1Data = PlayerDataProvider.get(pa1);
        PlayerData paKbData = PlayerDataProvider.get(paKb);
        PlayerData paDashData = PlayerDataProvider.get(paDash);
        PlayerData paSwitchData = PlayerDataProvider.get(paSwitch);
        PlayerData paRoleData = PlayerDataProvider.get(paRole);
        PlayerData pbqData = PlayerDataProvider.get(pbQ);
        PlayerData pbrbData = PlayerDataProvider.get(pbRb);
        PlayerData pbrefData = PlayerDataProvider.get(pbRefresh);
        PlayerData pbnData = PlayerDataProvider.get(pbNoTrigger);
        PlayerData pbbData = PlayerDataProvider.get(pbBorrow);
        PlayerData pbbranchData = PlayerDataProvider.get(pbBranch);
        PlayerData pbRoleData = PlayerDataProvider.get(pbRole);
        PlayerData pbClearData = PlayerDataProvider.get(pbClear);

        // --- PA1 boundary / exclusions / ICD ---
        if (age == 50) {
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 235
                            && pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0,
                    "PA progress reports 235 at 23.5 blocks and is not ready: "
                            + pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF));
        }
        if (age == 51) {
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1,
                    "PA reaches exactly 24 blocks, fixes progress at 240 and primes: "
                            + pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF));
        }
        if (age == 52) {
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1,
                    "PA whiff keeps the stored charge and progress");
        }
        if (age == 53) {
            near(paLoss1 - paCtrlLoss1, 35.0, 0.05, "PA rank-1 bonus physical damage on a valid hit");
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0
                            && pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF) == 160,
                    "PA consumes charge, resets progress and starts 160t eye ICD: "
                            + pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF));
            near(speedRatio(paEnemy), 0.80, 0.02, "PA slows an enemy hero by 20% at rank 1");
            var eyes = WindEyes.active(pa1);
            h.assertTrue(eyes.size() == 1, "PA spawns one Wind Eye on the hero hit: " + eyes);
            paFirstEye = eyes.getFirst();
            paFirstEyeId = paFirstEye.id();
            Vec3 away = paFirstEye.pos().subtract(paEnemy.position()).multiply(1, 0, 1);
            near(away.length(), 1.0, 0.35, "PA eye is about 1 block behind the target");
            h.assertTrue(paFirstEye.pos().z > paEnemy.position().z, "PA eye lands on the far side of the target");
        }
        if (age == 101) {
            long now = h.getLevel().getGameTime();
            int expectedIcd = (int) Math.max(0L, WindWalkingBladeSkill.EYE_COOLDOWN_TICKS - (now - paSpawnNow));
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF) == expectedIcd
                            && expectedIcd > 0,
                    "PA re-charges during eye ICD with remaining ticks exposed: expected=" + expectedIcd
                            + " actual=" + pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF));
        }
        if (age == 102) {
            near(paLoss2 - paCtrlLoss2, 35.0, 0.05, "PA bonus damage still applies during eye ICD");
            near(speedRatio(paEnemy), 0.80, 0.02, "PA slow still applies during eye ICD");
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0,
                    "PA second valid hit consumes the charge during eye ICD");
            h.assertTrue(WindEyes.active(pa1).size() == 1 && WindEyes.active(pa1).getFirst().id() == paFirstEyeId,
                    "PA does not spawn a second eye while its 8s eye ICD is active");
            long now = h.getLevel().getGameTime();
            int expectedIcd = (int) Math.max(0L, WindWalkingBladeSkill.EYE_COOLDOWN_TICKS - (now - paSpawnNow));
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF) == expectedIcd && expectedIcd > 0,
                    "PA eye ICD keeps counting down without being reset: expected=" + expectedIcd
                            + " actual=" + pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF));
        }
        if (age == 150) {
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF) > 0,
                    "PA holds a full charge while waiting for the eye ICD to end");
        }
        if (age == 212) {
            long now = h.getLevel().getGameTime();
            int expectedIcd = (int) Math.max(0L, WindWalkingBladeSkill.EYE_COOLDOWN_TICKS - (now - paSpawnNow));
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF) == expectedIcd && expectedIcd == 1
                            && pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && WindEyes.active(pa1).size() == 1,
                    "PA eye ICD is at 1 tick and the first eye is still active one tick before expiry");
        }
        if (age == 213) {
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF) == 0
                            && pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && WindEyes.active(pa1).isEmpty(),
                    "PA eye ICD ends at 160 real ticks and the old eye expires");
        }
        if (age == 214) {
            near(paLoss3 - paCtrlLoss3, 35.0, 0.05, "PA bonus damage after eye ICD ends");
            near(speedRatio(paEnemy), 0.80, 0.02, "PA slow refreshes after eye ICD ends");
            var eyes = WindEyes.active(pa1);
            h.assertTrue(eyes.size() == 1 && eyes.getFirst().id() != paFirstEyeId,
                    "PA spawns a fresh Wind Eye once the eye ICD is ready");
            h.assertTrue(pa1Data.getBuff(WindWalkingBladeSkill.ICD_BUFF) == 160
                            && pa1Data.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pa1Data.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0,
                    "PA restarts the 160t eye ICD after spawning the second eye");
        }

        // --- PA knockback ---
        if (age >= 3 && age <= 21) {
            h.assertTrue(paKbData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0
                            && paKbData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0,
                    "PA ignores movement while KnockbackBuffer is forced at age " + age);
        }
        if (age == 22) {
            h.assertTrue(paKbData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 5,
                    "PA counts a normal 0.5-block step after forced knockback ends: "
                            + paKbData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF));
        }

        // --- PA slowed Q dash final step ---
        if (age == 96) {
            h.assertTrue(paDashData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 238
                            && paDashData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0,
                    "PA at 23.75 blocks reports 238 and is not ready");
        }
        if (age == 97) {
            h.assertTrue(AbilityRuntime.moving(paDash), "PA slowed Q dash actually started");
        }
        if (age == 100) {
            h.assertTrue(paDashData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 238
                            && paDashData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0,
                    "PA does not credit distance during a dash");
        }
        if (age == 105) {
            h.assertTrue(!AbilityRuntime.moving(paDash)
                            && paDashData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 238
                            && paDashData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0,
                    "PA dash (including its final short step) never pushes progress over 24");
        }
        if (age == 106) {
            h.assertTrue(paDashData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && paDashData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1,
                    "PA reaches 24 blocks after the dash only via the following ordinary 0.25-block step");
        }

        // --- PA branch switch ---
        if (age == 25) {
            h.assertTrue(paSwitchData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && paSwitchData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1,
                    "PA switch fixture is fully charged before branch change");
        }
        if (age == 26) {
            h.assertTrue(paSwitchData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0
                            && paSwitchData.getBuff(WindWalkingBladeSkill.ICD_BUFF) == 0
                            && paSwitchData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && paSwitchData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && paSwitchData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0,
                    "Switching PA -> PB clears PA progress, ICD and ready flag with no PB residue");
        }
        if (age == 27) {
            h.assertTrue(paSwitchData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0
                            && paSwitchData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0,
                    "Switching PB -> PA starts with no stale charge");
        }
        if (age == 28) {
            h.assertTrue(paSwitchData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 5,
                    "PA starts counting fresh after returning to its branch: "
                            + paSwitchData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF));
        }

        // --- PA character switch ---
        if (age == 25) {
            h.assertTrue(paRoleData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && paRoleData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1,
                    "PA role fixture charges before hitting the hero");
        }
        if (age == 26) {
            near(paRoleLoss - paRoleCtrlLoss, 35.0, 0.05, "PA role fixture consumes its charge for bonus damage");
            h.assertTrue(paRoleData.getBuff(WindWalkingBladeSkill.ICD_BUFF) == 160
                            && WindEyes.active(paRole).size() == 1,
                    "PA role fixture spawns an eye and starts ICD");
        }
        if (age == 50) {
            long now = h.getLevel().getGameTime();
            int expectedIcd = (int) Math.max(0L, WindWalkingBladeSkill.EYE_COOLDOWN_TICKS - (now - paRoleSpawnNow));
            h.assertTrue(paRoleData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 240
                            && paRoleData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && paRoleData.getBuff(WindWalkingBladeSkill.ICD_BUFF) == expectedIcd
                            && expectedIcd > 0,
                    "PA role fixture has progress, ready flag and active ICD before switch");
        }
        if (age == 51) {
            h.assertTrue(paRoleData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0
                            && paRoleData.getBuff(WindWalkingBladeSkill.ICD_BUFF) == 0
                            && paRoleData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && WindEyes.count(paRole) == 0,
                    "Character switch clears PA progress, ICD, ready flag and eyes");
        }

        // --- PB Q detonation ---
        if (age == 3) {
            h.assertTrue(pbqData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1,
                    "Q dashing through a Wind Eye triggers PB on the real detonation");
            near(speedRatio(pbQ), 1.15, 0.02, "PB grants +15% movement speed after detonation");
            h.assertTrue(pbqData.getBuff(WindComboBladeSkill.READY_BUFF) == 60,
                    "PB exposes full 60-tick ready remaining at detonation: "
                            + pbqData.getBuff(WindComboBladeSkill.READY_BUFF));
        }
        if (pbqData.getBuff(WindWalkingBladeSkill.READY_BUFF) > 0 && speedRatio(pbQ) > 1.10) {
            pbQHasteObserved = true;
        }
        if (!pbQStopped && age >= 3 && !AbilityRuntime.moving(pbQ)
                && pbqData.getBuff(WindWalkingBladeSkill.READY_BUFF) > 0) {
            pbQStopped = true;
        }
        if (pbQHitDone && age == pbQHitAge) {
            near(pbQLoss - pbQCtrlLoss, 35.0, 0.05, "PB rank-1 bonus physical damage on an empowered hit");
            h.assertTrue(pbqData.getCooldown(W_SKILL) == 0,
                    "PB hit with W remaining 20 clamps W cooldown to 0: " + pbqData.getCooldown(W_SKILL));
            h.assertTrue(pbqData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbqData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && pbqData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0,
                    "PB hit consumes ready flag and window state");
            near(speedRatio(pbQEnemy), 0.85, 0.02, "PB empowered hit slows by 15%");
            h.assertTrue(pbQSoundAfter - pbQSoundBefore == 1,
                    "PB empowered hit plays exactly one passive_return cue");
            SoundCue cue = lastCue(pbQ, PASSIVE_RETURN);
            h.assertTrue(cue != null && Math.abs(cue.volume() - 0.52f) < 0.001f
                            && Math.abs(cue.pitch() - 1.0f) < 0.001f,
                    "PB passive_return cue uses 0.52 volume and 1.0 pitch: " + cue);
        }

        // --- PB R-B multi-eye same-tick detonation ---
        if (age == 1) {
            h.assertTrue(WindEyes.count(pbRb) == 2, "R-B opening spawns 2 Wind Eyes");
            h.assertTrue(pbrbData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbrbData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && Math.abs(speedRatio(pbRb) - 1.0) < 0.001,
                    "Casting R-B without detonation does not prime PB");
        }
        if (age == 12) {
            h.assertTrue(WindEyes.count(pbRb) == 0, "R-B recast detonates both eyes in the same tick");
            h.assertTrue(pbrbData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pbrbData.getBuff(WindComboBladeSkill.READY_BUFF) == 60
                            && pbrbData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 60,
                    "Multi-eye same-tick detonation refreshes one 60-tick PB window");
            near(speedRatio(pbRb), 1.15, 0.02, "Multi-eye same-tick detonation does not stack haste");
            h.assertTrue(speedRatio(pbRb) < 1.20, "PB haste stays one +15% source");
        }
        if (age == 13) {
            near(pbRbLoss1 - pbRbCtrlLoss1, 35.0, 0.05, "Multi-eye detonation stores only one bonus hit");
            h.assertTrue(pbrbData.getCooldown(W_SKILL) == 30,
                    "PB hit with W remaining 60 reduces W cooldown to 30: " + pbrbData.getCooldown(W_SKILL));
            near(speedRatio(pbRbEnemy), 0.85, 0.02, "PB empowered hit slows the target by 15%");
            h.assertTrue(pbrbData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbrbData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && pbrbData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0,
                    "PB window is consumed on the first effective hit");
            h.assertTrue(pbRbSoundAfter1 - pbRbSoundBefore == 1, "PB hit plays one passive_return cue");
        }
        if (age == 14) {
            near(pbRbLoss2 - pbRbCtrlLoss2, 0.0, 0.05, "A second basic hit gets no stacked second PB bonus");
            h.assertTrue(pbrbData.getCooldown(W_SKILL) == 30 && pbRbSoundAfter2 == pbRbSoundAfter1,
                    "Second unempowered hit neither refunds W nor plays passive_return");
        }

        // --- PB refresh / whiff / expiry ---
        if (age == 1) {
            pbRefreshNow1 = h.getLevel().getGameTime();
            h.assertTrue(pbrefData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pbrefData.getBuff(WindComboBladeSkill.READY_BUFF) == 60
                            && pbrefData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 60
                            && pbrefData.getCooldown(W_SKILL) == 60,
                    "PB detonation primes the window and leaves W cooldown untouched");
            near(speedRatio(pbRefresh), 1.15, 0.02, "PB detonation grants +15% haste");
            h.assertTrue(countCue(pbRefresh, PASSIVE_RETURN) == 0, "Detonation alone plays no passive_return cue");
        }
        if (age == 5) {
            h.assertTrue(pbrefData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pbrefData.getBuff(WindComboBladeSkill.READY_BUFF) > 0
                            && pbrefData.getCooldown(W_SKILL) == 60
                            && countCue(pbRefresh, PASSIVE_RETURN) == 0,
                    "PB whiff keeps the window, does not refund W and plays no passive_return cue");
        }
        if (age == 31) {
            pbRefreshNow2 = h.getLevel().getGameTime();
            h.assertTrue(pbRefreshSecondOk, "PB refresh fixture detonates the second eye");
            h.assertTrue(pbrefData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pbrefData.getBuff(WindComboBladeSkill.READY_BUFF) == 60
                            && pbrefData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 60
                            && pbrefData.getCooldown(W_SKILL) == 60
                            && countCue(pbRefresh, PASSIVE_RETURN) == 0,
                    "Unspent re-detonation refreshes only the 60-tick PB window");
        }
        if (age == 32) {
            int expected = (int) Math.max(0L, WindComboBladeSkill.READY_TICKS
                    - (h.getLevel().getGameTime() - pbRefreshNow2));
            h.assertTrue(!pbRefreshRepeatDetonate, "Detonating an already removed eye fails");
            h.assertTrue(pbrefData.getBuff(WindComboBladeSkill.READY_BUFF) == expected && expected < 60,
                    "Failed detonation does not refresh the PB window: expected=" + expected
                            + " actual=" + pbrefData.getBuff(WindComboBladeSkill.READY_BUFF));
        }
        if (age == 50) {
            h.assertTrue(speedRatio(pbRefresh) > 1.10,
                    "Re-detonation refreshes haste duration (still active past the first 2s): "
                            + speedRatio(pbRefresh));
        }
        if (age == 81) {
            near(speedRatio(pbRefresh), 1.0, 0.01, "PB haste expires after its refreshed 2s duration");
        }
        if (age == 90) {
            int expected = (int) Math.max(0L, WindComboBladeSkill.READY_TICKS
                    - (h.getLevel().getGameTime() - pbRefreshNow2));
            h.assertTrue(pbrefData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pbrefData.getBuff(WindComboBladeSkill.READY_BUFF) == 1
                            && pbrefData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 1
                            && expected == 1,
                    "PB window exposes 1 remaining tick before expiry: expected=" + expected
                            + " actual=" + pbrefData.getBuff(WindComboBladeSkill.READY_BUFF));
        }
        if (age == 91) {
            h.assertTrue(pbrefData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbrefData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && pbrefData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0
                            && pbrefData.getCooldown(W_SKILL) == 60
                            && countCue(pbRefresh, PASSIVE_RETURN) == 0,
                    "PB natural expiry clears state without refunding W or playing passive_return");
        }
        if (age == 92) {
            near(pbRefreshLoss - pbRefreshCtrlLoss, 0.0, 0.05, "A hit after PB expiry gets no bonus damage");
            h.assertTrue(pbrefData.getCooldown(W_SKILL) == 60
                            && countCue(pbRefresh, PASSIVE_RETURN) == 0,
                    "A hit after PB expiry neither refunds W nor plays passive_return");
            near(speedRatio(pbRefreshEnemy), 1.0, 0.02, "A hit after PB expiry applies no slow");
        }

        // --- PB eviction / expiry never trigger ---
        if (age == 2) {
            h.assertTrue(WindEyes.count(pbNoTrigger) == 3
                            && WindEyes.lastRemovalReason(pbNoTrigger) == WindEyes.RemovalReason.EVICTED,
                    "PB eviction fixture evicts the oldest eye via cap");
            h.assertTrue(pbnData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbnData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && Math.abs(speedRatio(pbNoTrigger) - 1.0) < 0.001
                            && countCue(pbNoTrigger, PASSIVE_RETURN) == 0,
                    "Eye eviction never triggers PB");
        }
        if (age == 50 || age == 163) {
            h.assertTrue(pbNoTriggerExpireEye != null
                            && WindEyes.active(pbNoTrigger).stream().anyMatch(e -> e.id() == pbNoTriggerExpireEye.id()),
                    "PB expiry fixture eye remains active before its 160-tick lifetime");
            h.assertTrue(pbnData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbnData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && Math.abs(speedRatio(pbNoTrigger) - 1.0) < 0.001,
                    "PB stays unprimed while the eye is alive");
        }
        if (age == 164) {
            h.assertTrue(WindEyes.count(pbNoTrigger) == 0
                            && pbnData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbnData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && Math.abs(speedRatio(pbNoTrigger) - 1.0) < 0.001
                            && countCue(pbNoTrigger, PASSIVE_RETURN) == 0,
                    "Natural eye expiry never triggers PB");
        }

        // --- PB borrow boost never triggers ---
        if (age >= 1) {
            if (pbbData.getBuff(WindWalkingBladeSkill.READY_BUFF) != 0) pbBorrowReadySeen = true;
            if (speedRatio(pbBorrow) > 1.05) pbBorrowHasteSeen = true;
        }
        if (age == 35) {
            var borrowEyes = WindEyes.active(pbBorrow);
            h.assertTrue(borrowEyes.size() == 2
                            && borrowEyes.stream().anyMatch(e -> e.id() == pbBorrowPreEye.id()),
                    "Borrow boost keeps the swept friendly eye and adds only the turnaround eye: " + borrowEyes);
            near(BASE_HP - pbBorrowEnemy.getHealth(), 105.75, 0.25,
                    "E-B return boost actually triggered (45 outbound + 60.75 empowered return)");
            h.assertTrue(!pbBorrowReadySeen && !pbBorrowHasteSeen
                            && pbbData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbbData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && pbbData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0
                            && Math.abs(speedRatio(pbBorrow) - 1.0) < 0.001
                            && countCue(pbBorrow, PASSIVE_RETURN) == 0,
                    "Borrow boost never triggers PB");
        }

        // --- PB branch / character / clear cleanup ---
        if (age == 1) {
            h.assertTrue(pbbranchData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pbbranchData.getBuff(WindComboBladeSkill.READY_BUFF) == 60
                            && speedRatio(pbBranch) > 1.10,
                    "PB branch switch fixture is primed with haste");
        }
        if (age == 2) {
            h.assertTrue(pbbranchData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && pbbranchData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0
                            && pbbranchData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbbranchData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0
                            && pbbranchData.getBuff(WindWalkingBladeSkill.ICD_BUFF) == 0
                            && Math.abs(speedRatio(pbBranch) - 1.0) < 0.001,
                    "Switching PB -> PA clears PB window/ready flag, PA residue and residual haste");
        }
        if (age == 1) {
            h.assertTrue(pbRoleData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pbRoleData.getBuff(WindComboBladeSkill.READY_BUFF) == 60
                            && speedRatio(pbRole) > 1.10,
                    "PB character switch fixture is primed with haste");
        }
        if (age == 2) {
            h.assertTrue(pbRoleData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && pbRoleData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0
                            && pbRoleData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && pbRoleData.getBuff(WindWalkingBladeSkill.PROGRESS_BUFF) == 0
                            && pbRoleData.getBuff(WindWalkingBladeSkill.ICD_BUFF) == 0
                            && WindEyes.count(pbRole) == 0
                            && Math.abs(speedRatio(pbRole) - 1.0) < 0.001,
                    "Character switch clears PB state, residual haste and eyes");
        }
        if (age == 1) {
            h.assertTrue(pbClearData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 1
                            && pbClearData.getBuff(WindComboBladeSkill.READY_BUFF) == 60
                            && speedRatio(pbClear) > 1.10,
                    "PB clear fixture is primed with haste");
        }
        if (age == 2) {
            h.assertTrue(pbClearImmediateOk,
                    "AbilityRuntime.clear immediately clears PB window, ready flag and residual haste");
            h.assertTrue(pbClearData.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                            && pbClearData.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0
                            && pbClearData.getBuff(WindWalkingBladeSkill.READY_BUFF) == 0
                            && Math.abs(speedRatio(pbClear) - 1.0) < 0.001,
                    "PB remains clean after clear and the next tick");
        }

        if (age == FINISH_TICK - 1) {
            h.assertTrue(pbQHasteObserved && pbQHitDone, "PB Q scenario completed with observed haste and hit");
        }
    }

    private void walkAlternating(ServerPlayer p, int age, double step) {
        double dx = (age % 2 == 0) ? step : -step;
        p.move(MoverType.PLAYER, new Vec3(dx, 0, 0));
        p.setOnGround(true);
    }

    private Vec3 arena() {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 32, 80 + (idx / 4) * 16, 6));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -8; x <= 8; x++) {
            for (int z = -4; z <= 18; z++) {
                for (int y = -1; y <= 3; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        sounds.put(p.getUUID(), new ArrayList<>());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSoundPacket sound) {
                    var log = sounds.get(p.getUUID());
                    if (log != null) log.add(new SoundCue(
                            sound.getSound().value().location().getPath(), sound.getVolume(), sound.getPitch()));
                }
            }
        };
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
            levelPlayers.add(p);
        }
        actors.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) data.setSkillLevel(FirstGroupSkills.node("sulan", idx).getId(), 1);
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

    private int countCue(ServerPlayer p, String cue) {
        return (int) sounds.getOrDefault(p.getUUID(), List.of()).stream().filter(c -> c.cue().equals(cue)).count();
    }

    private SoundCue lastCue(ServerPlayer p, String cue) {
        SoundCue found = null;
        for (SoundCue c : sounds.getOrDefault(p.getUUID(), List.of())) if (c.cue().equals(cue)) found = c;
        return found;
    }

    private static double speedRatio(LivingEntity e) {
        var attr = e.getAttribute(Attributes.MOVEMENT_SPEED);
        return attr.getValue() / attr.getBaseValue();
    }

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
    }

    private void cleanup() {
        done = true;
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ActionTime.clearTarget(p.getUUID());
            KnockbackBuffer.clear(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (levelPlayers.contains(p) && h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else if (!p.isRemoved()) {
                p.discard();
            }
        }
        actors.clear();
        levelPlayers.clear();
        sounds.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
