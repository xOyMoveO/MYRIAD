package com.myriad.game.combat;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.hanze.FrostShatter;
import com.myriad.character.skills.tianxing.ThunderCircuit;
import com.myriad.game.Faction;
import com.myriad.game.GameTestArena;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import com.myriad.character.ability.AbilityRuntime;

/**
 * Combined multi-arena long-duration stability suite (Issue #310 #8):
 * Runs Tianxing cross-chunk remote targets + Hanze Frozen Expanse tick-21 first pulse (and full 5 pulses
 * past the 60t CombatChunks TTL) + staggered Hanze control arena concurrently in one world to verify
 * chunk ticket renewal, per-pulse timing diagnostics, and zero cross-arena interference.
 */
public final class LongArenaStabilityChecks {
    private static final float HP = 10000f;
    private static final int FINISH_TICK = 145;

    private LongArenaStabilityChecks() {}

    public static void run(GameTestHelper h) {
        GameTestArena arena = GameTestArena.open(h, "long_arena_stability");
        try {
            // Arena A (x=+128, z=+4): Hanze Frozen Expanse starting at tick 1 -> tick 21 first pulse + 41/61/81/101.
            Vec3 originA = arena.allocateFloor("hanze-expanse-primary", new BlockPos(128, 120, 4), -8, 8, -2, 16, 4);
            ServerPlayer hanzeA = hero(h, arena, originA, "hanze", 1, Faction.GUARDIAN, false);
            learn(hanzeA, "hanze", 0, 6);
            Vec3 centerA = originA.add(0, 0, 4);
            ServerPlayer victimA = hero(h, arena, centerA, "shuo", 1, Faction.DESTRUCTION, true);
            GameTestArena.DamageTracker trackA = arena.watchDamage("hanze_A", victimA);

            // Arena B (x=+4, z=+64): Tianxing U-A with cross-chunk remote targets (wave 1 at t=1, post-TTL wave 2 at t=75).
            Vec3 originB = arena.allocateFloor("tianxing-remote", new BlockPos(4, 120, 64), -14, 16, -2, 24, 4);
            ServerPlayer tianxingB = hero(h, arena, originB, "tianxing", 4, Faction.GUARDIAN, false);
            learn(tianxingB, "tianxing", 6);
            Vec3 centerB = originB.add(0, 0, 4);
            ServerPlayer mainB = hero(h, arena, centerB, "shuo", 1, Faction.DESTRUCTION, true);
            ServerPlayer wedgeEnemyB = hero(h, arena, centerB.add(0, 0, 14), "shuo", 1, Faction.DESTRUCTION, true);
            ServerPlayer chargedEnemyB = hero(h, arena, centerB.add(12, 0, 0), "shuo", 1, Faction.DESTRUCTION, true);
            ServerPlayer lateRemoteB = hero(h, arena, centerB.add(0, 0, 17.5), "shuo", 1, Faction.DESTRUCTION, true);
            arena.preparePoint(centerB, 22);
            ThunderCircuit.plantWedgeAt(tianxingB, centerB.add(0, 0, 12));
            ThunderCircuit.addCharged(AbilityRuntime.context(tianxingB, FirstGroupSkills.node("tianxing", 6)), chargedEnemyB, 1);
            GameTestArena.DamageTracker trackMainB = arena.watchDamage("tx_B_main", mainB);
            GameTestArena.DamageTracker trackWedgeB = arena.watchDamage("tx_B_wedge", wedgeEnemyB);
            GameTestArena.DamageTracker trackChargedB = arena.watchDamage("tx_B_charged", chargedEnemyB);
            GameTestArena.DamageTracker trackLateB = arena.watchDamage("tx_B_late_remote", lateRemoteB);

            // Arena C (x=+128, z=+64): Staggered Hanze Frozen Expanse cast at tick 10 -> first pulse tick 30, verifies isolation.
            Vec3 originC = arena.allocateFloor("hanze-expanse-staggered", new BlockPos(128, 120, 64), -8, 8, -2, 16, 4);
            ServerPlayer hanzeC = hero(h, arena, originC, "hanze", 1, Faction.GUARDIAN, false);
            learn(hanzeC, "hanze", 0, 6);
            Vec3 centerC = originC.add(0, 0, 4);
            ServerPlayer victimC = hero(h, arena, centerC, "shuo", 1, Faction.DESTRUCTION, true);
            GameTestArena.DamageTracker trackC = arena.watchDamage("hanze_C", victimC);

            // Verify all three arenas span distinct chunks and Tianxing remote targets cross chunk boundaries.
            h.assertTrue(!GameTestArena.chunkOf(originA).equals(GameTestArena.chunkOf(originB))
                    && !GameTestArena.chunkOf(originA).equals(GameTestArena.chunkOf(originC))
                    && !GameTestArena.chunkOf(originB).equals(GameTestArena.chunkOf(originC)),
                    "Combined arenas occupy distinct chunks");
            h.assertTrue(!GameTestArena.chunkOf(tianxingB.position()).equals(GameTestArena.chunkOf(wedgeEnemyB.position())),
                    "Tianxing remote wedge target crosses chunk boundary");

            List<ServerPlayer> casters = List.of(hanzeA, tianxingB, hanzeC);
            List<ServerPlayer> victims = List.of(victimA, mainB, wedgeEnemyB, chargedEnemyB, lateRemoteB, victimC);

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                final int age = tick;
                arena.scheduleTick(age, () -> {
                    for (ServerPlayer v : victims) {
                        PlayerDataProvider.get(v).tickBuffs();
                        v.damageCooldownTime = 0;
                    }
                    for (ServerPlayer c : casters) {
                        PlayerDataProvider.get(c).tickBuffs();
                        AbilityRuntime.tick(c);
                    }

                    if (age == 1) {
                        aimGround(hanzeA, 4.0);
                        BehaviorAssertions.castAndConfirm(h, hanzeA, CharacterType.SLOT_R, "hanze", true,
                                "Arena A: Hanze Frozen Expanse cast at t=1");
                        aimGround(tianxingB, 4.0);
                        BehaviorAssertions.castAndConfirm(h, tianxingB, CharacterType.SLOT_R, "tianxing", true,
                                "Arena B: Tianxing U-A wave 1 cast at t=1");
                    }

                    if (age == 10) {
                        // Arena C victim must still be untouched by Arenas A & B before C casts.
                        BehaviorAssertions.assertNoDamage(h, victimC, HP, 0f,
                                "Arena C isolation before staggered cast");
                        aimGround(hanzeC, 4.0);
                        BehaviorAssertions.castAndConfirm(h, hanzeC, CharacterType.SLOT_R, "hanze", true,
                                "Arena C: staggered Hanze Frozen Expanse cast at t=10");
                    }

                    // Arena A: Hanze Frozen Expanse tick-21 first pulse + 41/61/81/101 (past 60t TTL).
                    if (age == 21 || age == 41 || age == 61 || age == 81 || age == 101) {
                        int pulse = (age - 1) / 20;
                        arena.assertChunksReady("Arena A pulse " + pulse, hanzeA.position(), victimA.position());
                        arena.assertPulseHit(trackA, hanzeA, centerA, 7.0, "g2_hanze_ua", age, pulse, 55.2, 0.25,
                                "Arena A: Hanze Frozen Expanse pulse " + pulse);
                        h.assertTrue(trackA.hits().stream().allMatch(hit -> hit.skill().equals("g2_hanze_ua")),
                                "Arena A victim receives only Hanze U-A hits (no Tianxing bleed)");
                    }

                    // Arena C: Staggered Hanze Frozen Expanse pulses at 30/50/70/90/110.
                    if (age == 30 || age == 50 || age == 70 || age == 90 || age == 110) {
                        int pulse = (age - 10) / 20;
                        arena.assertChunksReady("Arena C pulse " + pulse, hanzeC.position(), victimC.position());
                        arena.assertPulseHit(trackC, hanzeC, centerC, 7.0, "g2_hanze_ua", age, pulse, 55.2, 0.25,
                                "Arena C: staggered Hanze Frozen Expanse pulse " + pulse);
                    }

                    // Arena B Wave 1: Tianxing U-A strikes 1..6 at ticks 9, 19, 29, 39, 49, 59.
                    if (age == 9 || age == 19 || age == 29 || age == 39 || age == 49 || age == 59) {
                        int strike = (age - 9) / 10 + 1;
                        arena.assertChunksReady("Arena B wave 1 strike " + strike,
                                tianxingB.position(), wedgeEnemyB.position(), chargedEnemyB.position());
                        arena.assertPulseHit(trackMainB, tianxingB, centerB, 5.5, "g1_tianxing_ua",
                                age, strike, 61.5, 0.25, "Arena B: U-A center strike " + strike);
                        if (strike == 1 || strike == 3 || strike == 6) {
                            int expected = strike == 1 ? 1 : strike == 3 ? 2 : 3;
                            arena.assertPulseHit(trackWedgeB, tianxingB, centerB.add(0, 0, 12), 3.5, "g1_tianxing_ua",
                                    age, expected, 33.825, 0.25, "Arena B: cross-chunk wedge strike " + strike);
                        }
                        if (strike == 1 || strike == 3) {
                            int expected = strike == 1 ? 1 : 2;
                            arena.assertPulseHit(trackChargedB, tianxingB, centerB, 20.0, "g1_tianxing_ua",
                                    age, expected, 33.825, 0.25, "Arena B: cross-chunk charged strike " + strike);
                        }
                    }

                    if (age == 66) {
                        BehaviorAssertions.assertHealthLoss(h, wedgeEnemyB, HP, 171.275, 0.3,
                                "Arena B wave 1 remote wedge total (3*33.825 + 69.8)");
                    }

                    // Arena B Wave 2 at tick 75 (past 60t TTL): remote cross-chunk wedge at +16z/+17.5z.
                    if (age == 75) {
                        h.assertTrue(arena.renewCount() >= 4,
                                "Combined suite must renew chunk tickets before tick 75; renewCount=" + arena.renewCount());
                        for (var w : List.copyOf(ThunderCircuit.activeWedges(tianxingB))) {
                            ThunderCircuit.consumeWedge(tianxingB, w.id());
                        }
                        PlayerDataProvider.get(tianxingB).setCooldown("g1_tianxing_ua", 0);
                        PlayerDataProvider.get(tianxingB).setMana(900);
                        ThunderCircuit.plantWedgeAt(tianxingB, centerB.add(0, 0, 16.0));
                        aimGround(tianxingB, 4.0);
                        BehaviorAssertions.castAndConfirm(h, tianxingB, CharacterType.SLOT_R, "tianxing", true,
                                "Arena B: post-60t TTL Tianxing U-A wave 2 cast at t=75");
                    }
                    if (age == 83 || age == 103 || age == 133) {
                        int expected = age == 83 ? 1 : age == 103 ? 2 : 3;
                        arena.assertChunksReady("Arena B post-TTL strike #" + expected,
                                tianxingB.position(), lateRemoteB.position());
                        arena.assertPulseHit(trackLateB, tianxingB, centerB.add(0, 0, 16.0), 3.5, "g1_tianxing_ua",
                                age, expected, 33.825, 0.25, "Arena B: post-TTL cross-chunk remote wedge strike #" + expected);
                    }

                    if (age == FINISH_TICK) {
                        BehaviorAssertions.assertHealthLoss(h, victimA, HP, 367.0, 0.3,
                                "Arena A final Hanze Frozen Expanse + end shatter total");
                        BehaviorAssertions.assertHealthLoss(h, victimC, HP, 367.0, 0.3,
                                "Arena C final staggered Hanze Frozen Expanse + end shatter total");
                        BehaviorAssertions.assertHealthLoss(h, lateRemoteB, HP, 171.275, 0.3,
                                "Arena B wave 2 post-TTL remote wedge total (3*33.825 + 69.8)");
                        h.assertTrue(trackLateB.hits().stream().allMatch(hit -> hit.skill().equals("g1_tianxing_ua")),
                                "Arena B late remote victim never received Hanze hits");
                        h.assertTrue(FrostShatter.stacks(hanzeA, victimC) == 0 && FrostShatter.stacks(hanzeC, victimA) == 0,
                                "Arena A and Arena C Frost ledgers are completely isolated");
                        h.assertTrue(arena.renewCount() >= 7,
                                "145t combined suite renewed chunk tickets across full run; renewCount=" + arena.renewCount());
                        arena.succeed("[MYRIAD-LONG-ARENA] PASS: concurrent Tianxing remote + Hanze tick-21 Frozen Expanse verified with zero cross-arena interference");
                    }
                });
            }
        } catch (Throwable failure) {
            arena.failFirst(failure);
            throw failure;
        }
    }

    private static ServerPlayer hero(GameTestHelper h, GameTestArena arena, Vec3 at, String role,
                                     int level, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {}
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(level);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        FirstGroupGrowth.initialize(p, data);
        data.setModMaxHealth(HP);
        data.setModHealthInitialized(true);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HP);
        p.setHealth(HP);
        data.setMana(900);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.COOLDOWN_REDUCTION).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.TENACITY).setBaseValue(0);
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        p.setNoGravity(true);
        p.setPos(at);
        p.setOnGround(true);
        p.setYRot(0);
        p.setXRot(0);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        if (addToLevel) {
            h.getLevel().addNewPlayer(p);
        }
        return arena.trackActor(p, addToLevel);
    }

    private static void learn(ServerPlayer p, String role, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node(role, idx).getId(), 1);
        }
    }

    private static void aimGround(ServerPlayer p, double distance) {
        p.setYRot(0);
        p.setXRot((float) Math.toDegrees(Math.atan2(p.getEyeHeight(), distance)));
    }
}
