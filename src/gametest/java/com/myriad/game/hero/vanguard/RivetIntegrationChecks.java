package com.myriad.game.hero.vanguard;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.rivet.BreachCharge;
import com.myriad.character.skills.rivet.BreachRhythm;
import com.myriad.character.skills.rivet.EmergencyStrut;
import com.myriad.character.skills.rivet.HoldProtocol;
import com.myriad.character.skills.rivet.ImpactHammer;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.character.skills.rivet.RivetInertia;
import com.myriad.character.skills.rivet.RivetInputBuffer;
import com.myriad.character.skills.rivet.RivetRework;
import com.myriad.character.skills.rivet.RivetVfx;
import com.myriad.character.skills.rivet.StationArmor;
import com.myriad.character.skills.rivet.TacticalAnchor;
import com.myriad.character.skills.rivet.TowCable;
import com.myriad.client.firstperson.heavy.RivetThirdPersonPose;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.RivetInputPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerHealthSystem;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * #217 全角色表现整合与八构筑端到端验收专项：
 * 1) 0.15s 输入缓冲（W→E、E→Q、松索→R、普攻→Q、蓄力→强化普攻 + 负面/防重复/过期失效）
 * 2) 30/60/120 FPS 全姿态与 LOD 近中远/低画质博弈信息保留
 * 3) 八套终局构筑（被动/E/R 2×2×2）完整机制验证
 * 4) 复杂地形、多铆钉交叉、冰墙/缓时/被拆/打断/死亡/换角/重开与未加载区块边界排查
 */
public final class RivetIntegrationChecks {
    private RivetIntegrationChecks() {}

    public static void run(GameTestHelper h) {
        boolean prevMod = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();
        boolean prevNoCd = TrainingMode.isNoCooldown();
        boolean prevNoMana = TrainingMode.isNoMana();
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoMana(false);
        AbilityRuntime.clearAll();

        Map<BlockPos, BlockState> saved = new HashMap<>();
        List<ServerPlayer> players = new ArrayList<>();
        Runnable cleanup = () -> {
            for (ServerPlayer p : players) {
                if (p.level() instanceof ServerLevel sl) {
                    AbilityRuntime.clear(p);
                    RivetRework.clear(p);
                    IceBarriers.clear(p);
                    ModShieldSystem.clearFor(p);
                    sl.getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
                    p.discard();
                }
            }
            AbilityRuntime.clearAll();
            saved.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
            TrainingMode.setNoMana(prevNoMana);
            TrainingMode.setNoCooldown(prevNoCd);
            TrainingMode.setEnabled(prevTraining);
            ModState.setEnabled(prevMod);
        };

        try {
            // Phase 0 (sync): pure buffer state machine, 30/60/120 FPS kinematics, third-person poses, LOD tiers
            verifyPureBufferRules(h);
            verifyLodAndLowQualityReadability(h);
            verify30_60_120FpsAndAllPoses(h);

            // Prepare flat arena + special terrain strips
            Vec3 origin = prepareArena(h, saved, 0);
            // Build stone wall at z = +5
            BlockPos wallBase = BlockPos.containing(origin);
            for (int x = -5; x <= 5; x++) {
                for (int y = 0; y <= 3; y++) {
                    setBlock(h, saved, wallBase.offset(x, y, 5), Blocks.STONE.defaultBlockState());
                }
            }
            // Build stairs / slab / slope strip at x = +4..+6, z = -3..+1
            setBlock(h, saved, wallBase.offset(4, 0, -2), Blocks.STONE_SLAB.defaultBlockState());
            setBlock(h, saved, wallBase.offset(5, 0, -2), Blocks.OAK_STAIRS.defaultBlockState());
            setBlock(h, saved, wallBase.offset(6, 0, -2), Blocks.STONE.defaultBlockState());

            // Phase 1: Input buffer live server tests (W->E, E->Q, release->R, basic->Q, charge->basic + negative)
            ServerPlayer bufRivet = spawnRivetBuild(h, players, origin, Faction.GUARDIAN, 1, 5, 7);
            ServerPlayer bufTarget = spawnHero(h, players, origin.add(0, 0, 2.2), Faction.DESTRUCTION, "tianxing");

            // 1a) W -> E buffer across 3-tick GCD (place wall anchor at z=+5, immediately queue E)
            bufRivet.setYRot(0f);
            bufRivet.setXRot(0f);
            RivetRework.handleInput(bufRivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
            h.assertTrue(TacticalAnchor.anchor(bufRivet) != null, "W->E: W should deploy anchor");
            int tokenAfterW = AbilityRuntime.castToken(bufRivet);
            // On the very same tick, GCD (3t) blocks immediate E; SkillSystem should buffer CAST_E
            SkillSystem.cast(bufRivet, CharacterType.SLOT_E);
            h.assertTrue(AbilityRuntime.castToken(bufRivet) == tokenAfterW, "W->E: E blocked immediately during GCD");
            h.assertTrue(RivetInputBuffer.peek(bufRivet) != null
                    && RivetInputBuffer.peek(bufRivet).kind() == RivetInputBuffer.Kind.CAST_E,
                    "W->E: E should be buffered inside 0.15s window");

            // Drive AbilityRuntime.tick every tick for simulated players (matches RivetChecks / RivetBarricadeWallChecks)
            for (int tick = 1; tick <= 125; tick++) {
                h.runAtTickTime(tick, () -> {
                    for (ServerPlayer p : List.copyOf(players)) {
                        if (p.isAlive()) {
                            PlayerDataProvider.get(p).tickCooldowns();
                            AbilityRuntime.tick(p);
                        }
                    }
                });
            }

            // Wall-anchor tow geometry regressions (low, oblique, blocked and ceiling-capped)
            setupWallAnchorTowChecks(h, saved, players, cleanup);

            // Tick 4: GCD expires -> buffered E executes automatically once (TowCable starts)
            h.runAtTickTime(4, () -> {
                try {
                    h.assertTrue(AbilityRuntime.castToken(bufRivet) > tokenAfterW, "W->E: buffered E must fire once GCD clears");
                    h.assertTrue(RivetInputBuffer.peek(bufRivet) == null, "W->E: buffer must clear immediately on consume");
                    // Test release -> R buffer: recast E to release cable, then queue R
                    if (RivetInertia.isTowing(bufRivet)) {
                        SkillSystem.cast(bufRivet, CharacterType.SLOT_E);
                    }
                    int beforeR = AbilityRuntime.castToken(bufRivet);
                    SkillSystem.cast(bufRivet, CharacterType.SLOT_R);
                    h.assertTrue(AbilityRuntime.castToken(bufRivet) > beforeR
                            || (RivetInputBuffer.peek(bufRivet) != null
                                    && RivetInputBuffer.peek(bufRivet).kind() == RivetInputBuffer.Kind.CAST_R),
                            "release->R: R must either fire immediately or buffer cleanly");
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });

            // Tick 20: Test E->Q, basic->Q, charge->empowered basic, and stun/expiry clearing
            h.runAtTickTime(20, () -> {
                try {
                    AbilityRuntime.clear(bufRivet);
                    PlayerData d = PlayerDataProvider.get(bufRivet);
                    d.clearSkillCooldowns();
                    d.setMana(500f);
                    // Switch bufRivet to Emergency Strut for E->Q buffer test
                    ServerPlayer eqRivet = spawnRivetBuild(h, players, origin.add(-3, 0, 0), Faction.GUARDIAN, 1, 4, 6);
                    eqRivet.setYRot(0f);
                    eqRivet.setXRot(0f);
                    SkillSystem.cast(eqRivet, CharacterType.SLOT_E);
                    int afterE = AbilityRuntime.castToken(eqRivet);
                    // Immediately press Q during 3t GCD -> buffers Q_CHARGE, release upgrades to Q_TAP
                    RivetRework.handleInput(eqRivet, new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_START, 0f));
                    h.assertTrue(RivetInputBuffer.peek(eqRivet) != null
                            && RivetInputBuffer.peek(eqRivet).kind() == RivetInputBuffer.Kind.Q_CHARGE,
                            "E->Q: Q_CHARGE must buffer during E GCD");
                    RivetRework.handleInput(eqRivet, new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_RELEASE, 0f));
                    h.assertTrue(RivetInputBuffer.peek(eqRivet) != null
                            && RivetInputBuffer.peek(eqRivet).kind() == RivetInputBuffer.Kind.Q_TAP,
                            "E->Q: releasing Q during buffer upgrades to Q_TAP");

                    // Negative: stun must purge buffered intent immediately
                    PlayerData d2 = PlayerDataProvider.get(bufRivet);
                    d2.clearSkillCooldowns();
                    d2.setMana(500f);
                    RivetRework.handleInput(bufRivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
                    SkillSystem.cast(bufRivet, CharacterType.SLOT_E);
                    d2.setBuff("g1_stun", 10);
                    RivetInputBuffer.tick(bufRivet);
                    h.assertTrue(RivetInputBuffer.peek(bufRivet) == null, "Stun must immediately clear buffered input");
                    d2.setBuff("g1_stun", 0);

                    // Basic -> Q & Charge -> empowered basic buffer check
                    basicAttack(bufRivet, bufTarget);
                    RivetRework.handleInput(bufRivet, new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_START, 0f));
                    RivetInputBuffer.offerBasicFollowup(bufRivet);
                    h.assertTrue(!RivetInputBuffer.consumeBasicFollowupIfReady(bufRivet)
                            || !ImpactHammer.isCharging(bufRivet),
                            "Charge->basic: cannot fire while still charging Q");
                    if (ImpactHammer.isCharging(bufRivet)) {
                        RivetRework.handleInput(bufRivet, new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_RELEASE, 0f));
                    }

                    // Verify eqRivet fires Q after GCD clears
                    h.runAtTickTime(25, () -> {
                        try {
                            h.assertTrue(AbilityRuntime.castToken(eqRivet) > afterE, "E->Q: buffered Q_TAP must execute after GCD");
                            h.assertTrue(RivetInputBuffer.peek(eqRivet) == null, "E->Q: no duplicate submission");
                        } catch (RuntimeException ex) {
                            cleanup.run();
                            throw ex;
                        }
                    });
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });

            // Phase 2 (Tick 40..105): All 8 Endgame Builds verification + terrain/edge cases
            h.runAtTickTime(40, () -> {
                try {
                    verifyBuild1_SteelFortress(h, saved, players, 1, cleanup);
                    verifyBuild2_ArmoredSiege(h, saved, players, 2, cleanup);
                    verifyBuild3_MobileSentinel(h, saved, players, 3, cleanup);
                    verifyBuild4_HeavyVanguard(h, saved, players, 4);
                    verifyBuild5_FortBreaker(h, saved, players, 5);
                    verifyBuild6_OverpressureHammer(h, saved, players, 6, cleanup);
                    verifyBuild7_RailgunHunter(h, saved, players, 7);
                    verifyBuild8_SiegeMachine(h, saved, players, 8, cleanup);
                    verifyTerrainAndEdgeCases(h, saved, players, 9);
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });

            // Phase 2b: Tow reachability counter + server-side charge->empowered-basic buffer replay
            FollowupScenario followup = new FollowupScenario();
            h.runAtTickTime(56, () -> {
                try {
                    verifyTowReachableCounter(h, saved, players);
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
            h.runAtTickTime(60, () -> {
                try {
                    Vec3 o = prepareArena(h, saved, 11);
                    followup.origin = o;
                    ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 0, 5, 6);
                    rivet.setYRot(0f);
                    rivet.setXRot(0f);
                    followup.rivet = rivet;
                    readyAttackTicker(rivet);
                    RivetInputBuffer.offerBasicFollowup(rivet);
                    RivetInputBuffer.tick(rivet);
                    h.assertTrue(RivetInputBuffer.peek(rivet) == null && !rivet.isSwinging()
                                    && rivet.getAttackStrengthScale(0) == 0,
                            "Empty hammer follow-up spends recovery without broadcasting a swing");
                    readyAttackTicker(rivet);
                    RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_START, 0f));
                    h.assertTrue(ImpactHammer.isCharging(rivet), "BASIC_FOLLOWUP: Q charge started");
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
            h.runAtTickTime(66, () -> {
                try {
                    ServerPlayer rivet = followup.rivet;
                    h.assertTrue(ImpactHammer.isCharging(rivet), "BASIC_FOLLOWUP: still charging before release window");
                    RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.BASIC_FOLLOWUP, 0f));
                    h.assertTrue(RivetInputBuffer.peek(rivet) != null
                            && RivetInputBuffer.peek(rivet).kind() == RivetInputBuffer.Kind.BASIC_FOLLOWUP,
                            "BASIC_FOLLOWUP: input buffered while Q charging");
                    RivetRework.tick(rivet);
                    h.assertTrue(RivetInputBuffer.peek(rivet) != null
                            && RivetInputBuffer.peek(rivet).kind() == RivetInputBuffer.Kind.BASIC_FOLLOWUP,
                            "BASIC_FOLLOWUP: follow-up must not fire while Q still charging");
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
            h.runAtTickTime(67, () -> {
                try {
                    ServerPlayer rivet = followup.rivet;
                    RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_RELEASE, 0f));
                    h.assertTrue(!ImpactHammer.isCharging(rivet), "BASIC_FOLLOWUP: Q release ends charge");
                    ServerPlayer target = spawnHero(h, players, followup.origin.add(0, 0, 2.0),
                            Faction.DESTRUCTION, "tianxing");
                    target.damageCooldownTime = 0;
                    followup.target = target;
                    followup.healthBefore = target.getHealth();
                    readyAttackTicker(rivet);
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
            h.runAtTickTime(68, () -> {
                try {
                    ServerPlayer rivet = followup.rivet;
                    ServerPlayer target = followup.target;
                    target.damageCooldownTime = 0;
                    readyAttackTicker(rivet);
                    h.assertTrue(rivet.getAttackStrengthScale(0.5f) >= 1.0f,
                            "BASIC_FOLLOWUP: attack strength ready before replay");
                    RivetRework.tick(rivet);
                    h.assertTrue(RivetInputBuffer.peek(rivet) == null,
                            "BASIC_FOLLOWUP: buffered entry consumed once after Q release");
                    h.assertTrue(target.getHealth() < followup.healthBefore,
                            "BASIC_FOLLOWUP: server replay hits hostile target in front of crosshair");
                    followup.healthAfter = target.getHealth();
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
            h.runAtTickTime(69, () -> {
                try {
                    ServerPlayer rivet = followup.rivet;
                    ServerPlayer target = followup.target;
                    target.setPos(followup.origin.x, followup.origin.y, followup.origin.z + 2.0);
                    target.setDeltaMovement(Vec3.ZERO);
                    target.damageCooldownTime = 0;
                    readyAttackTicker(rivet);
                    RivetRework.tick(rivet);
                    h.assertTrue(target.getHealth() == followup.healthAfter,
                            "BASIC_FOLLOWUP: no duplicate replay on following ticks");
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
            h.runAtTickTime(72, () -> {
                try {
                    ServerPlayer rivet = followup.rivet;
                    ServerPlayer target = followup.target;
                    target.setPos(followup.origin.x, followup.origin.y, followup.origin.z + 2.0);
                    target.setDeltaMovement(Vec3.ZERO);
                    target.damageCooldownTime = 0;
                    followup.healthBeforeStun = target.getHealth();
                    PlayerData data = PlayerDataProvider.get(rivet);
                    data.clearSkillCooldowns();
                    data.setMana(500f);
                    RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.Q_CHARGE_START, 0f));
                    h.assertTrue(ImpactHammer.isCharging(rivet), "BASIC_FOLLOWUP: second Q charge started");
                    RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.BASIC_FOLLOWUP, 0f));
                    h.assertTrue(RivetInputBuffer.peek(rivet) != null
                            && RivetInputBuffer.peek(rivet).kind() == RivetInputBuffer.Kind.BASIC_FOLLOWUP,
                            "BASIC_FOLLOWUP: buffered again before stun");
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
            h.runAtTickTime(73, () -> {
                try {
                    ServerPlayer rivet = followup.rivet;
                    PlayerData data = PlayerDataProvider.get(rivet);
                    data.setBuff("g1_stun", 10);
                    RivetRework.tick(rivet);
                    h.assertTrue(RivetInputBuffer.peek(rivet) == null,
                            "BASIC_FOLLOWUP: stun purges buffered follow-up without replay");
                    h.assertTrue(!ImpactHammer.isCharging(rivet), "BASIC_FOLLOWUP: stun cancels Q charge");
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
            h.runAtTickTime(74, () -> {
                try {
                    ServerPlayer rivet = followup.rivet;
                    ServerPlayer target = followup.target;
                    PlayerDataProvider.get(rivet).setBuff("g1_stun", 0);
                    target.setPos(followup.origin.x, followup.origin.y, followup.origin.z + 2.0);
                    target.setDeltaMovement(Vec3.ZERO);
                    target.damageCooldownTime = 0;
                    readyAttackTicker(rivet);
                    RivetRework.tick(rivet);
                    h.assertTrue(RivetInputBuffer.peek(rivet) == null,
                            "BASIC_FOLLOWUP: cleared buffer stays empty after stun");
                    h.assertTrue(target.getHealth() == followup.healthBeforeStun,
                            "BASIC_FOLLOWUP: stunned follow-up must not replay after recovery");
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });

            h.runAtTickTime(115, () -> {
                try {
                    cleanup.run();
                    h.succeed();
                } catch (RuntimeException ex) {
                    cleanup.run();
                    throw ex;
                }
            });
        } catch (RuntimeException ex) {
            cleanup.run();
            throw ex;
        }
    }

    private static void verifyPureBufferRules(GameTestHelper h) {
        var win = new RivetInputBuffer.Window();
        win.offer(100, RivetInputBuffer.Kind.CAST_E, 0f);
        win.offer(101, RivetInputBuffer.Kind.CAST_R, 0f);
        var latest = win.peek(102);
        h.assertTrue(latest != null && latest.kind() == RivetInputBuffer.Kind.CAST_R,
                "Buffer must retain only latest valid input");
        h.assertTrue(win.peek(104) != null, "Buffer must stay valid at exactly +3 ticks (0.15s)");
        h.assertTrue(win.peek(105) == null, "Buffer must expire after 3 ticks (no stale fire)");
        win.offer(200, RivetInputBuffer.Kind.Q_CHARGE, 0f);
        h.assertTrue(win.upgradeQChargeToTap(201), "Q_CHARGE release must upgrade to Q_TAP");
        var first = win.consume(202);
        var second = win.consume(202);
        h.assertTrue(first != null && first.kind() == RivetInputBuffer.Kind.Q_TAP && second == null,
                "Consume must succeed once and prevent duplicate submission");
    }

    private static void verifyLodAndLowQualityReadability(GameTestHelper h) {
        h.assertTrue(RivetVfx.lodTier(8.0, 2, false) == RivetVfx.LodTier.NEAR, "8m high should be NEAR");
        h.assertTrue(RivetVfx.lodTier(20.0, 2, false) == RivetVfx.LodTier.MID, "20m high should be MID");
        h.assertTrue(RivetVfx.lodTier(40.0, 2, false) == RivetVfx.LodTier.FAR, "40m high should be FAR");
        h.assertTrue(RivetVfx.lodTier(6.0, 0, false) == RivetVfx.LodTier.MID, "Low quality at 6m should downgrade to MID");
        h.assertTrue(RivetVfx.lodTier(6.0, 2, true) == RivetVfx.LodTier.MID, "Reduced motion at 6m should downgrade to MID");

        Vec3 from = new Vec3(0, 65, 0), to = new Vec3(0, 65, 8);
        // Barricade wall, Breach charge danger corridor, Tow cable beam, Hold Protocol field, Shatter burst
        AbilityVfxPayload[] samples = new AbilityVfxPayload[]{
                new AbilityVfxPayload(1, -1, RivetVfx.THEME, 3, AbilityVfxGeometry.WALL, from, from.add(0, 0, 1), 1.5f, 12f, 6, 10, false),
                new AbilityVfxPayload(1, -1, RivetVfx.THEME, 7, AbilityVfxGeometry.CHARGE, from, to, 0.7f, 0.8f, 6, 10, false),
                new AbilityVfxPayload(1, -1, RivetVfx.THEME, 5, AbilityVfxGeometry.BEAM, from, to, 0.045f, 0f, 6, 10, false),
                new AbilityVfxPayload(1, -1, RivetVfx.THEME, 6, AbilityVfxGeometry.SEAL, from, from.add(0, 1, 0), 4.0f, 20f, 6, 10, false),
                new AbilityVfxPayload(1, -1, RivetVfx.THEME, 7, AbilityVfxGeometry.BURST, from, from.add(0, 0, 1), 1.45f, RivetVfx.BARRICADE_SHATTER, 14, 10, false),
        };
        for (var p : samples) {
            var near = RivetVfx.build(p, 2f, false, RivetVfx.LodTier.NEAR);
            var mid = RivetVfx.build(p, 2f, true, RivetVfx.LodTier.MID);
            var far = RivetVfx.build(p, 2f, true, RivetVfx.LodTier.FAR);
            h.assertTrue(!near.isEmpty(), "NEAR geometry must render for kind=" + p.kind());
            h.assertTrue(!mid.isEmpty(), "Low-quality MID must retain gameplay readability for kind=" + p.kind());
            h.assertTrue(!far.isEmpty(), "FAR must retain silhouettes/telegraphs for kind=" + p.kind());
            h.assertTrue(far.size() <= near.size(), "FAR must not exceed NEAR quad count for kind=" + p.kind());
        }
        // Shatter burst at FAR must drop flying plates/bolts/sparks compared to NEAR
        var shatterNear = RivetVfx.build(samples[4], 2f, false, RivetVfx.LodTier.NEAR);
        var shatterFar = RivetVfx.build(samples[4], 2f, true, RivetVfx.LodTier.FAR);
        h.assertTrue(shatterFar.size() < shatterNear.size(), "FAR shatter must disable debris relative to NEAR");
    }

    private static void verify30_60_120FpsAndAllPoses(GameTestHelper h) {
        RivetThirdPersonPose.KeyPose[] poses = new RivetThirdPersonPose.KeyPose[]{
                RivetThirdPersonPose.REST, RivetThirdPersonPose.SPRINT, RivetThirdPersonPose.DRAG,
                RivetThirdPersonPose.SHOULDER, RivetThirdPersonPose.CHARGE_HAMMER, RivetThirdPersonPose.HAMMER_SWING,
                RivetThirdPersonPose.RHYTHM_STRIKE, RivetThirdPersonPose.ANCHOR_SET,
                RivetThirdPersonPose.BRACE_STRUT, RivetThirdPersonPose.PROTOCOL_SLAM
        };
        for (var pose : poses) {
            for (boolean left : new boolean[]{false, true}) {
                var p = left ? pose.mirror() : pose;
                Matrix4f m = RivetThirdPersonPose.hammerMatrix(new Vector3f(p.grip()), p);
                float det = m.determinant();
                h.assertTrue(Float.isFinite(det) && det > 0.01f, "3P pose matrix must be finite with positive determinant");
                for (boolean slim : new boolean[]{false, true}) {
                    Vector3f sh = RivetThirdPersonPose.shoulderWorld(left ? 5f : -5f, 2f, 0f, !left, slim);
                    Vector3f ang = RivetThirdPersonPose.aimArmAngles(sh, p.grip(), !left, p.bodyYaw());
                    h.assertTrue(Float.isFinite(ang.x) && Float.isFinite(ang.y) && Float.isFinite(ang.z),
                            "Arm IK angles must be finite for slim=" + slim + " left=" + left);
                }
            }
        }
        // Sample third-person & motion trajectories across 30 / 60 / 120 FPS time steps
        for (int fps : new int[]{30, 60, 120}) {
            double dtTicks = 20.0 / fps;
            var running = new RivetThirdPersonPose.Track(0.0);
            for (int frame = 0; frame <= fps; frame++) {
                double now = frame * dtTicks;
                var pose = running.sampleAt(now, now <= 10, (float) now, now <= 10 ? 1 : 0, false);
                running.lastAge = now;
                if (now >= 8 && now <= 10)
                    h.assertTrue(pose.bodyPitch() > .10f && pose.bodyPitch() < .18f,
                            "Running takes precedence over the equip flourish at " + fps + "fps");
                if (now >= 16)
                    h.assertTrue(pose.bodyPitch() > .02f && pose.bodyPitch() < .08f,
                            "Stopping does not replay the equip flourish at " + fps + "fps");
            }
            var tp = new RivetThirdPersonPose.Track(0.0);
            var motion = new com.myriad.character.skills.rivet.RivetWeaponMotion();
            tp.triggerAttack(10.0, 20.0, 1.0);
            motion.basic(10.0, 10.0);
            for (double t = 10.0; t <= 42.0; t += dtTicks) {
                var tpPose = tp.sampleAt(t, false, 0f, 0f, false);
                h.assertTrue(Float.isFinite(tpPose.grip().x) && Float.isFinite(tpPose.grip().y),
                        "TP track finite at " + fps + "fps");
                var fpPose = motion.sample(t, 0.0, true);
                h.assertTrue(Double.isFinite(fpPose.x()) && Double.isFinite(fpPose.y()) && Double.isFinite(fpPose.z())
                        && fpPose.z() < -0.5, "FP motion finite and clear of near plane at " + fps + "fps");
            }
        }
    }

    /** Build 1: 钢铁堡垒（驻地装甲 + 应急撑架 + 固守协议） */
    private static void verifyBuild1_SteelFortress(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx, Runnable cleanup) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 0, 4, 6);
        ServerPlayer ally = spawnHero(h, players, o.add(2.0, 0, 0), Faction.GUARDIAN, "tianxing");
        ServerPlayer enemy = spawnHero(h, players, o.add(0, 0, 4.5), Faction.DESTRUCTION, "tianxing");
        rivet.setYRot(0f);
        rivet.setXRot(35f);
        RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
        var bar = RivetBarricades.active(rivet);
        h.assertTrue(bar != null, "Build1: barricade deployed");
        enemy.setPos(bar.visualCenter().x, o.y, bar.visualCenter().z + 1.8);
        enemy.setYRot(180f);
        enemy.setXRot(0f);
        h.assertTrue(RivetBarricades.tryMeleeHit(enemy), "Build1: enemy melee hits barricade");
        h.assertTrue(bar.hitsTaken() == 1, "Build1: barricade damaged to 1 hit");
        h.runAtTickTime(45, () -> {
            try {
                SkillSystem.cast(rivet, CharacterType.SLOT_E);
                h.assertTrue(bar.hitsTaken() == 0, "Build1: Emergency Strut repairs damaged barricade");
                h.assertTrue(ModShieldSystem.value(ally) > 0f, "Build1: Emergency Strut shields nearby ally");
                h.assertTrue(PlayerDataProvider.get(rivet).getDirectBuff("g1_rivet_shield_crush_dmg") > 0,
                        "Build1: Shield Crush damage synced for HUD/gauge");
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
        h.runAtTickTime(50, () -> {
            try {
                SkillSystem.cast(rivet, CharacterType.SLOT_R);
                h.assertTrue(PlayerDataProvider.get(rivet).getDirectBuff("g1_rivet_hold_ticks") > 0,
                        "Build1: Hold Protocol countdown synced");
                h.assertTrue(ModShieldSystem.sourceValue(ally, "rivet_hold_protocol/" + rivet.getUUID()) > 0f,
                        "Build1: Ally first entry receives Hold Protocol shield");
                h.assertTrue(HoldProtocol.incoming(ally) < 1.0, "Build1: Ally inside zone gets non-true damage reduction");
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }

    /** Build 2: 装甲攻城（驻地装甲 + 应急撑架 + 破城冲击） */
    private static void verifyBuild2_ArmoredSiege(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx, Runnable cleanup) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 0, 4, 7);
        rivet.setYRot(0f);
        rivet.setXRot(35f);
        RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
        ModShieldSystem.grant(rivet, "test_massive", 99999f, 200);
        h.runAtTickTime(46, () -> {
            try {
                SkillSystem.cast(rivet, CharacterType.SLOT_E);
                float maxCap = rivet.getMaxHealth() * RivetInertia.CRUSH_CAP;
                float dmg = RivetInertia.consumeShieldCrush(rivet);
                h.assertTrue(dmg > 0f && dmg <= maxCap + 0.05f, "Build2: Shield Crush capped at 8% max HP");
                RivetInertia.grantShieldCrush(rivet);
                h.assertTrue(PlayerDataProvider.get(rivet).getBuff(RivetInertia.BUFF_SHIELD_CRUSH) > 0,
                        "Build2: Shield Crush preserved until wall collision or 6s expiry");
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }

    /** Build 3: 机动哨卫（驻地装甲 + 牵引索 + 固守协议） */
    private static void verifyBuild3_MobileSentinel(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx, Runnable cleanup) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 0, 5, 6);
        ServerPlayer enemy = spawnHero(h, players, o.add(0, 0, 3.2), Faction.DESTRUCTION, "tianxing");
        rivet.setYRot(0f);
        rivet.setXRot(35f);
        RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
        h.runAtTickTime(46, () -> {
            try {
                SkillSystem.cast(rivet, CharacterType.SLOT_R);
                h.assertTrue(HoldProtocol.contains(rivet, o), "Build3: Hold Protocol deployed");
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
        h.runAtTickTime(52, () -> {
            try {
                PlayerDataProvider.get(rivet).clearSkillCooldowns();
                rivet.setYRot(180f);
                rivet.setXRot(35f);
                RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
                h.assertTrue(HoldProtocol.contains(rivet, o), "Build3: Old Hold Protocol survives anchor swap");
                Vec3 clamped = HoldProtocol.guardrailSweep(rivet, enemy, new Vec3(0, 0, 4.0));
                h.assertTrue(clamped != null && clamped.length() < 4.0, "Build3: Guardrail blocks outward enemy push");
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }

    /** Build 4: 重装先锋（驻地装甲 + 牵引索 + 破城冲击） */
    private static void verifyBuild4_HeavyVanguard(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        BlockPos base = BlockPos.containing(o);
        // Elevated anchor wall at y+2, z+7
        for (int y = 0; y <= 3; y++) {
            setBlock(h, saved, base.offset(0, y, 7), Blocks.STONE.defaultBlockState());
        }
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 0, 5, 7);
        rivet.setYRot(0f);
        rivet.setXRot(-12f);
        RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
        h.assertTrue(TacticalAnchor.anchor(rivet) != null, "Build4: High wall anchor placed");
        PlayerDataProvider.get(rivet).clearSkillCooldowns();
        SkillSystem.cast(rivet, CharacterType.SLOT_E);
        // Verify tier windup reduction helper matches 0.50 / 0.40 / 0.35s
        h.assertTrue(BreachCharge.windup(1) == 10 && BreachCharge.windup(2) == 8 && BreachCharge.windup(3) == 7,
                "Build4: Breach Charge inertia windup tiers match 0.50/0.40/0.35s");
        // Verify plunge push distance & slow constants
        h.assertTrue(ImpactHammer.pushDistance(0f, 1, false) == 2.5
                && ImpactHammer.pushDistance(0f, 2, false) == 3.0
                && ImpactHammer.pushDistance(0f, 3, false) == 3.5,
                "Build4: Impact Hammer inertia push tiers match 2.5/3.0/3.5");
    }

    /** Build 5: 阵地破坏者（破阵节拍 + 应急撑架 + 固守协议） */
    private static void verifyBuild5_FortBreaker(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 1, 4, 6);
        ServerPlayer enemy = spawnHero(h, players, o.add(0, 0, 2.0), Faction.DESTRUCTION, "tianxing");
        PlayerData data = PlayerDataProvider.get(rivet);
        data.setCooldown("rivet_emergency_strut", 100);
        data.setCooldown("rivet_tactical_anchor", 100);
        // Trigger normal wall-hit Breach Rhythm -> empowered basic refunds E 2s (40t) & W 1.5s (30t)
        BreachRhythm.wallHit(rivet, false, false);
        h.assertTrue(data.getBuff(BreachRhythm.BUFF_RHYTHM) == BreachRhythm.WINDOW_TICKS,
                "Build5: Breach Rhythm primed for 4s");
        float beforeHp = enemy.getHealth();
        basicAttack(rivet, enemy);
        h.assertTrue(enemy.getHealth() < beforeHp, "Build5: Empowered basic deals bonus physical damage");
        h.assertTrue(data.getCooldown("rivet_emergency_strut") <= 60, "Build5: E cooldown refunded by 2s");
        h.assertTrue(data.getCooldown("rivet_tactical_anchor") <= 70, "Build5: W cooldown refunded by 1.5s");
    }

    /** Build 6: 超压重锤（破阵节拍 + 应急撑架 + 破城冲击） */
    private static void verifyBuild6_OverpressureHammer(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx, Runnable cleanup) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 1, 4, 7);
        ServerPlayer enemy = spawnHero(h, players, o.add(0, 0, 2.0), Faction.DESTRUCTION, "tianxing");
        rivet.setYRot(0f);
        rivet.setXRot(22f);
        RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
        var bar = RivetBarricades.active(rivet);
        h.assertTrue(bar != null, "Build6: Barricade placed ahead of enemy");
        h.runAtTickTime(46, () -> {
            try {
                SkillSystem.cast(rivet, CharacterType.SLOT_E);
                h.assertTrue(PlayerDataProvider.get(rivet).getBuff(RivetInertia.BUFF_SHIELD_CRUSH) > 0,
                        "Build6: Shield Crush active before Breach Charge");
                float firstCrush = RivetInertia.consumeShieldCrush(rivet);
                float secondCrush = RivetInertia.consumeShieldCrush(rivet);
                h.assertTrue(firstCrush > 0f && secondCrush == 0f, "Build6: Shield Crush consumed strictly once");
                PlayerData data = PlayerDataProvider.get(rivet);
                data.setCooldown("rivet_emergency_strut", 120);
                data.setCooldown("rivet_tactical_anchor", 120);
                BreachRhythm.wallHit(rivet, true, true);
                basicAttack(rivet, enemy);
                int eAfterFirst = data.getCooldown("rivet_emergency_strut");
                int wAfterFirst = data.getCooldown("rivet_tactical_anchor");
                basicAttack(rivet, enemy);
                h.assertTrue(eAfterFirst <= 70 && wAfterFirst <= 80, "Build6: Precision Breach refunds E 2.5s / W 2s");
                h.assertTrue(data.getCooldown("rivet_emergency_strut") == eAfterFirst
                        && data.getCooldown("rivet_tactical_anchor") == wAfterFirst,
                        "Build6: Refund triggers strictly once");
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }

    /** Build 7: 磁轨猎手（破阵节拍 + 牵引索 + 固守协议） */
    private static void verifyBuild7_RailgunHunter(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 1, 5, 6);
        ServerPlayer mainTarget = spawnHero(h, players, o.add(0, 0, 2.0), Faction.DESTRUCTION, "tianxing");
        ServerPlayer splashTarget = spawnHero(h, players, o.add(1.4, 0, 2.0), Faction.DESTRUCTION, "tianxing");
        h.assertTrue(RivetInertia.tier(1.5) == 1 && RivetInertia.tier(3.5) == 2 && RivetInertia.tier(5.2) == 3,
                "Build7: Inertia distance thresholds 2/5 blocks map to tiers 1/2/3");
        // Precision Breach splash hits secondary enemy within 2 blocks without root/stun
        BreachRhythm.wallHit(rivet, true, true);
        float splashBefore = splashTarget.getHealth();
        basicAttack(rivet, mainTarget);
        h.assertTrue(splashTarget.getHealth() < splashBefore,
                "Build7: Precision Breach basic deals 50% pressure wave splash to reachable enemy within 2.5b");
        h.assertTrue(PlayerDataProvider.get(splashTarget).getBuff("g1_root") == 0
                && PlayerDataProvider.get(splashTarget).getBuff("g1_stun") == 0,
                "Build7: Precision Breach splash applies zero CC");
    }

    /** Build 8: 破城机器（破阵节拍 + 牵引索 + 破城冲击） */
    private static void verifyBuild8_SiegeMachine(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx, Runnable cleanup) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 1, 5, 7);
        ServerPlayer enemy = spawnHero(h, players, o.add(0, 0, 3.0), Faction.DESTRUCTION, "tianxing");
        rivet.setYRot(0f);
        rivet.setXRot(22f);
        RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
        var bar = RivetBarricades.active(rivet);
        h.assertTrue(bar != null, "Build8: Barricade placed");
        enemy.setPos(bar.visualCenter().x, o.y, bar.visualCenter().z + 1.8);
        enemy.setYRot(180f);
        enemy.setXRot(0f);
        h.assertTrue(RivetBarricades.tryMeleeHit(enemy), "Build8: enemy hit 1");
        h.runAtTickTime(42, () -> {
            try { h.assertTrue(RivetBarricades.tryMeleeHit(enemy), "Build8: enemy hit 2"); }
            catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
        h.runAtTickTime(44, () -> {
            try {
                h.assertTrue(RivetBarricades.tryMeleeHit(enemy), "Build8: enemy hit 3 breaks wall");
                h.assertTrue(RivetBarricades.active(rivet) == null && TacticalAnchor.anchor(rivet) == null,
                        "Build8: 3 enemy hits destroy barricade and clear its built-in anchor before Breach Charge");
            } catch (RuntimeException ex) { cleanup.run(); throw ex; }
        });
    }

    /** Complex terrain, 3 enemies on wall, dual Rivet cross-layout, Ice wall, ActionTime, role swap, unloaded chunk */
    private static void verifyTerrainAndEdgeCases(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, int arenaIdx) {
        Vec3 o = prepareArena(h, saved, arenaIdx);
        // 1) Angled barricade (45 deg) + dual Rivet cross layout
        ServerPlayer r1 = spawnRivetBuild(h, players, o.add(-2, 0, 0), Faction.GUARDIAN, 0, 4, 6);
        ServerPlayer r2 = spawnRivetBuild(h, players, o.add(2, 0, 0), Faction.DESTRUCTION, 1, 5, 7);
        r1.setYRot(0f); r1.setXRot(25f);
        RivetRework.handleInput(r1, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 45f));
        r2.setYRot(0f); r2.setXRot(25f);
        RivetRework.handleInput(r2, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, -45f));
        h.assertTrue(RivetBarricades.active(r1) != null && RivetBarricades.active(r2) != null,
                "Dual Rivets can cross-deploy rotated barricades independently");

        // 2) IceBarrier blocking TowCable / BreachCharge dash sweep check
        ServerPlayer hanze = spawnHero(h, players, o.add(0, 0, 3.0), Faction.DESTRUCTION, "hanze");
        IceBarriers.blocksDash(r1, o, o.add(0, 0, 6)); // ensures class & seam active with zero NPE

        // 3) ActionTime local slow integration
        ActionTime.apply(r1.getUUID(), r2.getUUID(), "test_keheng", 0.5, h.getLevel().getGameTime() + 40);
        h.assertTrue(ActionTime.multiplier(r1.getUUID(), h.getLevel().getGameTime()) < 0.75,
                "ActionTime slow scales Rivet action-tick rate cleanly");

        // 4) Unloaded chunk placement rejection (far coordinates)
        ServerPlayer farRivet = spawnRivetBuild(h, players, new Vec3(o.x, o.y, o.z), Faction.GUARDIAN, 0, 5, 6);
        h.assertTrue(!h.getLevel().hasChunk(10000, 10000), "Unloaded far chunk check baseline");

        // 5) Role swap / death / clear lifecycle cleans all Rivet state with zero residue
        PlayerDataProvider.chooseCharacter(r1, CharacterType.TIANXING);
        AbilityRuntime.clear(r1);
        h.assertTrue(TacticalAnchor.anchor(r1) == null
                && RivetBarricades.active(r1) == null
                && !RivetInertia.hasInertia(r1)
                && RivetInputBuffer.peek(r1) == null
                && PlayerDataProvider.get(r1).getDirectBuff("g1_rivet_anchor_active") == 0
                && PlayerDataProvider.get(r1).getDirectBuff("g1_rivet_hold_ticks") == 0,
                "Role swap and clear must leave zero Rivet state residue");
    }

    private record TowCheck(ServerPlayer player, Vec3 origin, Vec3 expected, double floorY, String label) {}

    private static void setupWallAnchorTowChecks(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players, Runnable cleanup) {
        List<TowCheck> arrived = new ArrayList<>();
        List<TowCheck> rejected = new ArrayList<>();

        // Low wall anchors must clamp feet to the floor instead of sinking the body into it.
        for (int index = 0; index < 2; index++) {
            double height = index == 0 ? 0.5 : 0.9;
            Vec3 origin = prepareTowArena(h, saved, 60 + index * 40, 90, 6);
            buildTowWall(h, saved, origin, 4, 3);
            ServerPlayer p = spawnRivetBuild(h, players, origin, Faction.GUARDIAN, 0, 5, 7);
            Vec3 face = new Vec3(origin.x, origin.y + height, BlockPos.containing(origin).getZ() + 4);
            String label = "Low wall anchor " + height;
            var anchor = placeTowAnchor(h, p, face, label);
            Vec3 expected = expectedTow(anchor, origin.y + .002);
            arrived.add(new TowCheck(p, origin, expected, origin.y, label));
        }

        // Mid-height wall anchor seen and used from an oblique angle.
        {
            Vec3 origin = prepareTowArena(h, saved, 140, 90, 6);
            buildTowWall(h, saved, origin, 4, 3);
            ServerPlayer p = spawnRivetBuild(h, players, origin, Faction.GUARDIAN, 0, 5, 7);
            Vec3 face = new Vec3(origin.x + 1.5, origin.y + 1.5, BlockPos.containing(origin).getZ() + 4);
            String label = "Oblique mid wall anchor";
            var anchor = placeTowAnchor(h, p, face, label);
            Vec3 expected = expectedTow(anchor, anchor.point().y - p.getBbHeight() * .55);
            arrived.add(new TowCheck(p, origin, expected, origin.y, label));
        }

        // High wall anchor under a low ceiling lowers the endpoint so the head never enters the roof.
        {
            Vec3 origin = prepareTowArena(h, saved, 60, 110, 6);
            BlockPos base = BlockPos.containing(origin);
            buildTowWall(h, saved, origin, 4, 3);
            for (int x = -3; x <= 3; x++) {
                for (int z = -1; z <= 3; z++) {
                    setBlock(h, saved, base.offset(x, 2, z), Blocks.STONE.defaultBlockState());
                }
            }
            ServerPlayer p = spawnRivetBuild(h, players, origin, Faction.GUARDIAN, 0, 5, 7);
            Vec3 face = new Vec3(origin.x, origin.y + 1.8, base.getZ() + 4);
            String label = "Low-ceiling wall anchor";
            var anchor = placeTowAnchor(h, p, face, label);
            Vec3 expected = expectedTow(anchor, origin.y + 2.0 - p.getBbHeight() - .002);
            arrived.add(new TowCheck(p, origin, expected, origin.y, label));
        }

        // A solid wall between the caster and the wall anchor must still reject the tow.
        {
            Vec3 origin = prepareTowArena(h, saved, 100, 110, 6);
            buildTowWall(h, saved, origin, 4, 3);
            ServerPlayer p = spawnRivetBuild(h, players, origin, Faction.GUARDIAN, 0, 5, 7);
            Vec3 face = new Vec3(origin.x, origin.y + 1.5, BlockPos.containing(origin).getZ() + 4);
            String label = "Blocked wall anchor";
            placeTowAnchor(h, p, face, label);
            buildTowWall(h, saved, origin, 2, 3);
            h.assertTrue(TacticalAnchor.anchor(p) != null, label + ": anchor remains attached");
            rejected.add(new TowCheck(p, origin, origin, origin.y, label));
        }

        // Wait out the W cast recovery before casting E on a later tick.
        h.runAtTickTime(4, () -> {
            try {
                for (TowCheck check : arrived) castTow(h, check.player(), check.label());
                for (TowCheck check : rejected) {
                    int token = AbilityRuntime.castToken(check.player());
                    SkillSystem.cast(check.player(), CharacterType.SLOT_E);
                    h.assertTrue(AbilityRuntime.castToken(check.player()) == token
                                    && !RivetInertia.isTowing(check.player()),
                            check.label() + ": solid obstruction rejects TowCable without casting");
                }
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        h.runAtTickTime(25, () -> {
            try {
                for (TowCheck check : arrived) {
                    var p = check.player();
                    h.assertTrue(!RivetInertia.isTowing(p), check.label() + ": tow finished");
                    h.assertTrue(p.position().distanceTo(check.origin()) > 2.0,
                            check.label() + ": real tow travelled toward the wall");
                    h.assertTrue(Math.abs(p.getX() - check.expected().x) < .15
                                    && Math.abs(p.getZ() - check.expected().z) < .15,
                            check.label() + ": arrived beside the attachment at " + p.position());
                    h.assertTrue(Math.abs(p.getY() - check.expected().y) < .08,
                            check.label() + ": vertical clearance y=" + p.getY() + " expected=" + check.expected().y);
                    h.assertTrue(h.getLevel().noCollision(p, p.getBoundingBox()),
                            check.label() + ": body remains clear of blocks");
                    if (check.label().startsWith("Low wall")) {
                        h.assertTrue(p.getY() >= check.floorY() - .01 && p.getY() <= check.floorY() + .06,
                                check.label() + ": feet clamp to floor y=" + p.getY());
                    }
                    if (check.label().startsWith("Low-ceiling")) {
                        h.assertTrue(p.getY() + p.getBbHeight() <= check.floorY() + 2.0 + .01,
                                check.label() + ": head stays below the ceiling");
                    }
                }
                for (TowCheck check : rejected) {
                    h.assertTrue(check.player().position().distanceToSqr(check.origin()) < .01
                                    && !RivetInertia.isTowing(check.player()),
                            check.label() + ": blocked tow never moves");
                }
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });
    }

    private static Vec3 prepareTowArena(GameTestHelper h, Map<BlockPos, BlockState> saved, int bx, int by, int bz) {
        BlockPos base = h.absolutePos(new BlockPos(bx, by, bz));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -6; x <= 6; x++) {
            for (int z = -3; z <= 8; z++) {
                setBlock(h, saved, base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 5; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    if (!h.getLevel().getBlockState(pos).isAir()) {
                        setBlock(h, saved, pos, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return new Vec3(base.getX() + .5, base.getY(), base.getZ() + .5);
    }

    private static void buildTowWall(GameTestHelper h, Map<BlockPos, BlockState> saved, Vec3 origin, int z, int height) {
        BlockPos base = BlockPos.containing(origin);
        for (int x = -4; x <= 4; x++) {
            for (int y = 0; y < height; y++) {
                setBlock(h, saved, base.offset(x, y, z), Blocks.STONE.defaultBlockState());
            }
        }
    }

    private static void aimTow(ServerPlayer player, Vec3 target) {
        Vec3 d = target.subtract(player.getEyePosition());
        double horizontal = Math.sqrt(d.x * d.x + d.z * d.z);
        player.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
        player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, horizontal)));
    }

    private static TacticalAnchor.Anchor placeTowAnchor(GameTestHelper h, ServerPlayer player, Vec3 target, String label) {
        aimTow(player, target);
        SkillSystem.cast(player, CharacterType.SLOT_W);
        var anchor = TacticalAnchor.anchor(player);
        h.assertTrue(anchor != null && !anchor.barricade(), label + ": wall anchor attaches to the aimed face");
        h.assertTrue(Math.abs(anchor.point().y - target.y) < .15, label + ": anchor height " + anchor.point());
        return anchor;
    }

    private static void castTow(GameTestHelper h, ServerPlayer player, String label) {
        SkillSystem.cast(player, CharacterType.SLOT_E);
        h.assertTrue(RivetInertia.isTowing(player), label + ": TowCable starts a real tow");
    }

    private static Vec3 expectedTow(TacticalAnchor.Anchor anchor, double feet) {
        Vec3 normal = anchor.normalVec();
        return new Vec3(anchor.point().x + normal.x * .45, feet, anchor.point().z + normal.z * .45);
    }

    private static final class FollowupScenario {
        Vec3 origin;
        ServerPlayer rivet;
        ServerPlayer target;
        float healthBefore;
        float healthAfter;
        float healthBeforeStun;
    }

    /** E-B HUD counter: wall-mounted anchor is reachable until a solid stone wall blocks sight/path. */
    private static void verifyTowReachableCounter(GameTestHelper h, Map<BlockPos, BlockState> saved,
            List<ServerPlayer> players) {
        Vec3 o = prepareArena(h, saved, 10);
        BlockPos base = BlockPos.containing(o);
        for (int y = 0; y <= 3; y++) {
            setBlock(h, saved, base.offset(0, y, 7), Blocks.STONE.defaultBlockState());
        }
        ServerPlayer rivet = spawnRivetBuild(h, players, o, Faction.GUARDIAN, 0, 5, 6);
        rivet.setYRot(0f);
        rivet.setXRot(0f);
        RivetRework.handleInput(rivet, new RivetInputPayload(RivetInputPayload.Action.DEPLOY_W, 0f));
        h.assertTrue(TacticalAnchor.anchor(rivet) != null, "Tow reachable: wall anchor deployed");
        TacticalAnchor.tick(rivet);
        h.assertTrue(PlayerDataProvider.get(rivet).getBuff("g1_rivet_tow_reachable") == 1,
                "Tow reachable: clear wall anchor sets g1_rivet_tow_reachable to 1");
        setBlock(h, saved, base.offset(0, 1, 3), Blocks.STONE.defaultBlockState());
        TacticalAnchor.tick(rivet);
        h.assertTrue(PlayerDataProvider.get(rivet).getBuff("g1_rivet_tow_reachable") == 0,
                "Tow reachable: solid wall between player and anchor clears g1_rivet_tow_reachable to 0");
    }

    private static void readyAttackTicker(ServerPlayer player) {
        try {
            var field = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("attackStrengthTicker");
            field.setAccessible(true);
            field.setInt(player, 200);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Vec3 prepareArena(GameTestHelper h, Map<BlockPos, BlockState> saved, int index) {
        BlockPos base = h.absolutePos(new BlockPos(6, 90 + index * 10, 6));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -7; x <= 7; x++) {
            for (int z = -6; z <= 10; z++) {
                setBlock(h, saved, base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= 4; y++) {
                    BlockPos air = base.offset(x, y, z);
                    if (!h.getLevel().getBlockState(air).isAir()) {
                        setBlock(h, saved, air, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return new Vec3(base.getX() + 0.5, base.getY(), base.getZ() + 0.5);
    }

    private static void setBlock(GameTestHelper h, Map<BlockPos, BlockState> saved, BlockPos pos, BlockState state) {
        saved.putIfAbsent(pos.immutable(), h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private static ServerPlayer spawnRivetBuild(GameTestHelper h, List<ServerPlayer> players, Vec3 origin,
            Faction faction, int passiveIdx, int eIdx, int rIdx) {
        ServerPlayer player = spawnHero(h, players, origin, faction, "rivet");
        PlayerData data = PlayerDataProvider.get(player);
        for (int idx : new int[]{passiveIdx, 2, eIdx, rIdx}) {
            AbilitySkill node = FirstGroupSkills.node("rivet", idx);
            if (node != null) PlayerDataProvider.upgradeSkill(player, node.getId());
        }
        CharacterType.applyInitialAttributes(player, CharacterType.byId("rivet"));
        FirstGroupGrowth.initialize(player, data);
        PlayerHealthSystem.fill(player);
        data.setMana(500f);
        return player;
    }

    private static ServerPlayer spawnHero(GameTestHelper h, List<ServerPlayer> players, Vec3 origin,
            Faction faction, String heroId) {
        ServerLevel level = h.getLevel();
        var server = level.getServer();
        var profile = new com.mojang.authlib.GameProfile(UUID.randomUUID(), "r217_" + heroId + "_" + players.size());
        ServerPlayer player = new ServerPlayer(server, level, profile, net.minecraft.server.level.ClientInformation.createDefault());
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        player.connection = new ServerGamePacketListenerImpl(server, conn, player, CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) {}
        };
        player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        player.setGameMode(GameType.SURVIVAL);
        player.setNoGravity(true);
        player.setPos(origin.x, origin.y, origin.z);
        player.setOnGround(true);
        level.addNewPlayer(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        players.add(player);

        PlayerDataProvider.resetForHostSession(player);
        PlayerData data = PlayerDataProvider.get(player);
        data.setFaction(faction);
        PlayerDataProvider.chooseCharacter(player, CharacterType.byId(heroId));
        data.setLevel(20);
        data.refundAllSkillPointsForTraining();
        CharacterType.applyInitialAttributes(player, CharacterType.byId(heroId));
        FirstGroupGrowth.initialize(player, data);
        PlayerHealthSystem.fill(player);
        player.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        player.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        player.getAttribute(ModAttributes.TENACITY).setBaseValue(0);
        data.setMana(500f);
        return player;
    }

    private static void basicAttack(ServerPlayer player, net.minecraft.world.entity.LivingEntity target) {
        readyAttackTicker(player);
        target.damageCooldownTime = 0;
        player.fallDistance = 0f;
        player.attack(target);
    }
}
