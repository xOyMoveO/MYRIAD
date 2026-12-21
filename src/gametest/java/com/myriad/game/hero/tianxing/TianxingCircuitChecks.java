package com.myriad.game.hero.tianxing;

import com.myriad.game.GameTestArena;
import com.myriad.game.Faction;
import com.myriad.client.firstperson.ranged.ThunderSkillHandVfx;
import com.myriad.client.firstperson.ranged.ThunderSkillMotion;
import com.myriad.client.firstperson.ranged.ThunderSkillRig;
import com.myriad.client.firstperson.ranged.ThunderSwordMotion;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.game.GameTestSounds;
import java.util.function.Consumer;
import com.myriad.game.combat.BehaviorAssertions;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.tianxing.ThunderCircuit;
import com.myriad.character.skills.tianxing.ThunderVfxGeometry;
import com.myriad.combat.DamageCalc;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import static com.myriad.character.ability.AbilityVfxGeometry.*;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Comprehensive GameTest for Issue #153 Tianxing High-Voltage Circuit rework. */
public final class TianxingCircuitChecks {
    private static final float HP = 1000f;
    private static final int FINISH_TICK = 180;

    private TianxingCircuitChecks() {}

    public static void run(GameTestHelper h) {
        GameTestArena arena = GameTestArena.open(h, "tianxing_circuit");
        List<ServerPlayer> allPlayers = new ArrayList<>();
        var sounds = new ArrayList<GameTestSounds.PlayedSound>();
        Consumer<GameTestSounds.PlayedSound> listener = sounds::add;
        GameTestSounds.addListener(listener);
        arena.onCleanup(() -> GameTestSounds.removeListener(listener));

        try {
            verifySwordTip(h);
            // Allocate 12 isolated arenas with managed multi-chunk preparation & periodic ticket renewal.
            Vec3[] origins = new Vec3[12];
            for (int i = 0; i < origins.length; i++) {
                int maxZ = i == 8 ? 24 : 20;
                origins[i] = arena.allocateFloor("tx-arena-" + i,
                        new BlockPos(4 + (i % 5 - 2) * 40, 120, 4 + (i / 5) * 48),
                        -14, 14, -2, maxZ, 3);
            }

            // Arena 0: Charged 1-3, 120t expiry, Paralysis bolt + 17t stun + Q -50t CD + 100t stun immunity -> 16t 30% slow.
            ServerPlayer a0 = tianxing(h, origins[0], 1, allPlayers);
            learn(a0, 2); // Q only (no P-A)
            ServerPlayer a0VictimA = dummy(h, origins[0].add(0, 0, 4), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a0VictimB = dummy(h, origins[0].add(4, 0, 4), Faction.DESTRUCTION, allPlayers);

            // Arena 1: Wedges cap=2 FIFO, 160t expiry, synced g1_tianxing_wedges, AbilityRuntime.clear cleanup.
            ServerPlayer a1 = tianxing(h, origins[1], 1, allPlayers);
            var mobile = dummy(h, origins[1].add(4, 0, 10.9), Faction.DESTRUCTION, allPlayers);
            var observer = dummy(h, origins[1].add(-2, 0, 10.9), Faction.GUARDIAN, allPlayers);
            var observed = new ArrayList<AbilityVfxPayload>();
            ((RecordingConnection) observer.connection).effects = observed;
            var links = new ArrayList<AbilityVfxPayload>();
            ((RecordingConnection) mobile.connection).effects = links;
            ThunderCircuit.addCharged(AbilityRuntime.context(a1, FirstGroupSkills.node("tianxing", 3)), mobile, 1);
            int[] a1WedgeIds = new int[3];

            // Arena 2: Q 6.5b blink + 3b AoE + 1 Charged + landing wedge -> W 1v1 wedge 45% relay -> 3-stack Paralysis!
            ServerPlayer a2 = tianxing(h, origins[2], 1, allPlayers);
            learn(a2, 2);
            learn(a2, 3);
            ServerPlayer a2Enemy = dummy(h, origins[2].add(0, 0, 6.5), Faction.DESTRUCTION, allPlayers);

            var feedback = new ArrayList<AbilityVfxPayload>();
            ((RecordingConnection) a2Enemy.connection).effects = feedback;

            // Arena 3: W shooting a wedge conducts around a solid wall AND around/through enemy Wind Wall!
            ServerPlayer a3Wall = tianxing(h, origins[3], 1, allPlayers);
            learn(a3Wall, 3);
            ServerPlayer a3WallEnemy = dummy(h, origins[3].add(3, 0, 4), Faction.DESTRUCTION, allPlayers);
            var wedgeObserver = dummy(h, origins[3].add(3, 0, 0), Faction.GUARDIAN, allPlayers);
            var blind = (RecordingConnection) wedgeObserver.connection;
            blind.effects = new ArrayList<>();
            blind.dust = new ArrayList<>();
            var behindCorner = dummy(h, origins[3], Faction.GUARDIAN, allPlayers);
            var cornerListener = (RecordingConnection) behindCorner.connection;
            cornerListener.effects = new ArrayList<>();
            cornerListener.dust = new ArrayList<>();
            // Solid wall between a3Wall(0,0,0) and a3WallEnemy(3,0,4) at (1..2, 0..2, 2)
            BlockPos base3 = BlockPos.containing(origins[3]);
            for (int x = 1; x <= 2; x++) {
                for (int y = 0; y <= 2; y++) {
                    arena.setBlock(base3.offset(x, y, 2), Blocks.STONE.defaultBlockState());
                }
            }
            ThunderCircuit.plantWedgeAt(a3Wall, origins[3].add(0, 0, 4));

            Vec3 a3WindOrigin = origins[3].add(-8, 0, 0);
            ServerPlayer a3Wind = tianxing(h, a3WindOrigin, 1, allPlayers);
            learn(a3Wind, 3);
            ServerPlayer a3WindEnemy = dummy(h, a3WindOrigin.add(0, 0, 8), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a3Sulan = mockPlayer(h, a3WindOrigin.add(0, 0, 6), Faction.DESTRUCTION, allPlayers, false);
            var sulanData = PlayerDataProvider.get(a3Sulan);
            sulanData.setCharacterId("sulan");
            a3Sulan.setYRot(180);
            WindWallSystem.createWall(a3Sulan, sulanData, 80, false);
            ThunderCircuit.plantWedgeAt(a3Wind, a3WindOrigin.add(0, 0, 4));

            // Arena 4: E-A 15% DR + 4 pulses (+1 Charged) + 9b wedge 50% magnetic burst (3.5b) + 30t +20% MS on Paralysis.
            ServerPlayer a4 = tianxing(h, origins[4], 1, allPlayers);
            learn(a4, 4);
            double a4BaseMs = a4.getAttributeValue(Attributes.MOVEMENT_SPEED);
            ServerPlayer a4Near = dummy(h, origins[4].add(0, 0, 3), Faction.DESTRUCTION, allPlayers);
            ThunderCircuit.plantWedgeAt(a4, origins[4].add(0, 0, 8));
            ServerPlayer a4WedgeEnemy = dummy(h, origins[4].add(0, 0, 10), Faction.DESTRUCTION, allPlayers);
            var east = origins[4].add(8, 0, 0);
            ThunderCircuit.plantWedgeAt(a4, east);
            var eastEnemy = dummy(h, east.add(2, 0, 0), Faction.DESTRUCTION, allPlayers);
            var pulses = new ArrayList<AbilityVfxPayload>();
            ((RecordingConnection) a4Near.connection).effects = pulses;
            boolean[] a4SawHaste = {false};

            // Arena 5: E-B >=2 Charged +25% bonus, plants wedge ~2b behind first hero hit, pierces existing wedge -> 60% overload.
            ServerPlayer a5 = tianxing(h, origins[5], 1, allPlayers);
            learn(a5, 5);
            ServerPlayer a5Hero = dummy(h, origins[5].add(0, 0, 4), Faction.DESTRUCTION, allPlayers);
            ThunderCircuit.addCharged(AbilityRuntime.context(a5, FirstGroupSkills.node("tianxing", 5)), a5Hero, 2);
            var oldWedge = ThunderCircuit.plantWedgeAt(a5, origins[5].add(0, 0, 16));
            var chargedSide = dummy(h, origins[5].add(-4, 0, 16), Faction.DESTRUCTION, allPlayers);
            ThunderCircuit.addCharged(AbilityRuntime.context(a5, FirstGroupSkills.node("tianxing", 5)), chargedSide, 1);
            var secondHero = dummy(h, origins[5].add(0, 0, 6.5), Faction.DESTRUCTION, allPlayers);
            var slash = new ArrayList<AbilityVfxPayload>();
            ((RecordingConnection) a5Hero.connection).effects = slash;
            ServerPlayer a5Side = dummy(h, origins[5].add(3, 0, 16), Faction.DESTRUCTION, allPlayers);

            // Arena 6: P-A cross-target 3rd basic + charged splash + pa_stacks counter + Paralysis true dmg & 60t +20% AS.
            ServerPlayer a6 = tianxing(h, origins[6], 1, allPlayers);
            learn(a6, 0);
            double a6BaseAs = a6.getAttributeValue(ModAttributes.ATTACK_SPEED);
            ServerPlayer a6TargetA = dummy(h, origins[6].add(0, 0, 2), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a6TargetB = dummy(h, origins[6].add(2, 0, 2), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a6TargetC = dummy(h, origins[6].add(-2, 0, 2), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a6TargetD = dummy(h, origins[6].add(0, 0, 5), Faction.DESTRUCTION, allPlayers);
            var a6Ctx = AbilityRuntime.context(a6, FirstGroupSkills.node("tianxing", 0));
            ThunderCircuit.addCharged(a6Ctx, a6TargetB, 2);
            ThunderCircuit.addCharged(a6Ctx, a6TargetC, 1);
            ThunderCircuit.addCharged(a6Ctx, a6TargetA, 1);

            // Arena 7: P-B Paralysis priming -> empowered basic (44 magic + 1 Charged + 50% splash + +35 mana + W -30t CD) + 80t ICD.
            ServerPlayer a7 = tianxing(h, origins[7], 1, allPlayers);
            com.myriad.player.InitialLoadout.applyWeaponLock(a7, PlayerDataProvider.get(a7));
            var resonance = new ArrayList<AbilityVfxPayload>();
            learn(a7, 1);
            learn(a7, 3);
            ServerPlayer a7TargetA = dummy(h, origins[7].add(0, 0, 2), Faction.DESTRUCTION, allPlayers);
            ((RecordingConnection) a7TargetA.connection).effects = resonance;
            ServerPlayer a7TargetB = dummy(h, origins[7].add(2, 0, 2), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a7Prime = dummy(h, origins[7].add(-4, 0, 2), Faction.DESTRUCTION, allPlayers);
            ThunderCircuit.addCharged(AbilityRuntime.context(a7, FirstGroupSkills.node("tianxing", 3)), a7TargetB, 1);

            // Arena 8: U-A strike 1 center wedge + strikes 1/3/6 20b global resonance bolts on distant cross-chunk targets.
            ServerPlayer a8 = tianxing(h, origins[8], 4, allPlayers);
            learn(a8, 6);
            Vec3 a8Center = origins[8].add(0, 0, 4);
            ServerPlayer a8Main = dummy(h, a8Center, Faction.DESTRUCTION, allPlayers);
            var rootOnly = dummy(h, a8Center.add(-10, 0, 0), Faction.DESTRUCTION, allPlayers);
            var firstStun = dummy(h, a8Center.add(-10, 0, 2), Faction.DESTRUCTION, allPlayers);
            var storm = new ArrayList<AbilityVfxPayload>();
            ((RecordingConnection)a8Main.connection).effects = storm;
            ThunderCircuit.plantWedgeAt(a8, a8Center.add(0, 0, 12));
            ServerPlayer a8WedgeEnemy = dummy(h, a8Center.add(0, 0, 14), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a8ChargedHero = dummy(h, a8Center.add(12, 0, 0), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a8UnchargedHero = dummy(h, a8Center.add(-12, 0, 0), Faction.DESTRUCTION, allPlayers);
            ThunderCircuit.addCharged(AbilityRuntime.context(a8, FirstGroupSkills.node("tianxing", 6)), a8ChargedHero, 1);
            ServerPlayer a8LateWedgeEnemy = dummy(h, a8Center.add(0, 0, 17.5), Faction.DESTRUCTION, allPlayers);
            arena.preparePoint(a8Center, 22);
            h.assertTrue(!GameTestArena.chunkOf(a8.blockPosition()).equals(GameTestArena.chunkOf(a8WedgeEnemy.blockPosition())),
                    "A8: distant wedge target resides in a different chunk from caster");
            GameTestArena.DamageTracker a8MainTracker = arena.watchDamage("tx_ua_main", a8Main);
            GameTestArena.DamageTracker a8WedgeTracker = arena.watchDamage("tx_ua_wedge_remote", a8WedgeEnemy);
            GameTestArena.DamageTracker a8ChargedTracker = arena.watchDamage("tx_ua_charged_remote", a8ChargedHero);
            GameTestArena.DamageTracker a8LateTracker = arena.watchDamage("tx_ua_late_remote", a8LateWedgeEnemy);

            // Arena 9: U-B 120-deg 8b fan + 16b detonation (+18%/stack & consumes Charged, 16->22t stun, wedge 4.5b aftershock).
            ServerPlayer a9 = tianxing(h, origins[9], 4, allPlayers);
            learn(a9, 7);
            var ubSkill = FirstGroupSkills.node("tianxing", 7);
            var ubCtx = AbilityRuntime.context(a9, ubSkill);
            float a9BaseSector = ubSkill.damageFormulas().get(0).value(ubCtx);
            float a9BaseBurst = ubSkill.damageFormulas().get(1).value(ubCtx);
            ServerPlayer a9UnchargedFan = dummy(h, origins[9].add(0, 0, 4), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a9ChargedFan = dummy(h, origins[9].add(2, 0, 4), Faction.DESTRUCTION, allPlayers);
            ThunderCircuit.addCharged(ubCtx, a9ChargedFan, 2);
            ThunderCircuit.plantWedgeAt(a9, origins[9].add(0, 0, 12));
            var overlap = dummy(h, origins[9].add(0, 0, 7.8), Faction.DESTRUCTION, allPlayers);
            ThunderCircuit.addCharged(ubCtx, overlap, 1);
            ServerPlayer a9WedgeVictim = dummy(h, origins[9].add(0, 0, 14), Faction.DESTRUCTION, allPlayers);
            ServerPlayer a9FarCharged = dummy(h, origins[9].add(12, 0, 0), Faction.DESTRUCTION, allPlayers);
            ThunderCircuit.addCharged(ubCtx, a9FarCharged, 1);

            // Direct hit and five candidates at known distances. Only four fit in the main chain.
            var chain = tianxing(h, origins[10], 1, allPlayers);
            learn(chain, 3);
            var chainHits = new ArrayList<ServerPlayer>();
            var route = new ArrayList<AbilityVfxPayload>();
            long[] firstDamageTick = {-1};
            for (int i = 0; i <= 5; i++) {
                var target = dummy(h, origins[10].add(i * 1.5, 0, 5), Faction.DESTRUCTION, allPlayers);
                chainHits.add(target);
                if (i > 0) ThunderCircuit.addCharged(AbilityRuntime.context(chain, FirstGroupSkills.node("tianxing", 3)), target, 1);
            }
            ((RecordingConnection) chainHits.getFirst().connection).effects = route;

            var verdict = new ArrayList<AbilityVfxPayload>();
            ((RecordingConnection)a9UnchargedFan.connection).effects = verdict;
            var stopped = tianxing(h, origins[11], 4, allPlayers);
            learn(stopped, 7);
            var slowed = tianxing(h, origins[11].add(3, 0, 0), 4, allPlayers);
            learn(slowed, 7);
            var spared = dummy(h, origins[11].add(0, 0, 4), Faction.DESTRUCTION, allPlayers);
            var cancelledFan = new ArrayList<AbilityVfxPayload>();
            ((RecordingConnection)spared.connection).effects = cancelledFan;
            ThunderCircuit.plantWedgeAt(stopped, spared.position());
            ThunderCircuit.addCharged(AbilityRuntime.context(stopped, ubSkill), spared, 2);

            List<ServerPlayer> casters = List.of(a0, a1, a2, a3Wall, a3Wind, a4, a5, a6, a7, a8, a9, chain, stopped, slowed);
            for (ServerPlayer p : allPlayers) {
                arena.trackActor(p, h.getLevel().getPlayerByUUID(p.getUUID()) != null);
            }

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                int t = tick;
                arena.scheduleTick(tick, () -> {
                        for (ServerPlayer c : casters) AbilityRuntime.tick(c);
                        for (ServerPlayer p : allPlayers) {
                            if (p != a0 && p != a1 && p != a2 && p != a3Wall && p != a3Wind
                                    && p != a4 && p != a5 && p != a6 && p != a7 && p != a8 && p != a9) {
                                p.damageCooldownTime = 0;
                            }
                        }

                        if (t == 1) {
                            chain.setYRot(-90);
                            arena.setBlock(BlockPos.containing(origins[10].add(3, 1, 0)), Blocks.STONE.defaultBlockState());
                            SkillSystem.cast(chain, CharacterType.SLOT_W);
                        }
                        if (t == 2) chain.setYRot(0);
                        if (firstDamageTick[0] == -1 && chainHits.getFirst().getHealth() < HP) {
                            firstDamageTick[0] = h.getLevel().getGameTime();
                            for (int i = 1; i <= 4; i++) near(h, HP - chainHits.get(i).getHealth(), 29.2, "Same-tick hop " + i);
                        }
                        if (t == 7) {
                            var aim = route.stream().filter(p -> p.owner() == chain.getId() && p.kind() == CHARGE).toList();
                            h.assertTrue(aim.size() == 6 && aim.getFirst().to().distanceTo(chain.getEyePosition().add(2.5, 0, 0)) < .01
                                            && aim.getLast().to().distanceTo(chain.getEyePosition().add(0, 0, 18.4)) < .01
                                            && aim.getLast().radius() < aim.getFirst().radius()
                                            && aim.stream().allMatch(p -> p.life() <= 2),
                                    "Six narrowing W samples track turns and clip against the wall: " + aim);
                        }
                        if (t == 15) {
                            var edges = route.stream().filter(p -> p.owner() == chain.getId() && p.kind() == BEAM
                                    && p.radius() > .1).toList();
                            h.assertTrue(edges.size() == 4, "Five main nodes including primary, health=" + chainHits.stream().map(ServerPlayer::getHealth).toList() + " edges=" + edges);
                            near(h, HP - chainHits.getFirst().getHealth(), 73, "Primary");
                            for (int i = 1; i <= 4; i++) {
                                var edge = edges.get(i - 1);
                                System.out.println("[Tianxing W] main " + i + " tick=" + edge.started() + " " + edge.from()
                                        + " -> " + edge.to() + " damage=" + (HP - chainHits.get(i).getHealth()));
                                h.assertTrue(edge.angle() == i && edge.started() == firstDamageTick[0]
                                        && edge.from().distanceTo(chainHits.getFirst().getBoundingBox().getCenter()) < .01
                                        && edge.to().distanceTo(chainHits.get(i).getBoundingBox().getCenter()) < .01,
                                        "Ordered main hop " + i + " on the hit tick: " + edge);
                            }
                            for (boolean low : new boolean[]{false, true}) {
                                var first = edges.getFirst();
                                var last = edges.getLast();
                                h.assertTrue(!build(first, .1f, low).isEmpty() && build(last, .1f, low).isEmpty()
                                                && !build(last, 3, low).isEmpty()
                                                && build(last, 3, low).stream().allMatch(q -> q.b().x < last.to().x - .25)
                                                && build(last, 5, low).stream().anyMatch(q -> q.b().x >= last.to().x - .1),
                                        "Solid arcs travel from source to destination in traversal order without delaying damage");
                            }
                            near(h, HP - chainHits.getLast().getHealth(), 0, "Sixth node excluded");
                        }

                        // --- Arena 0: Charged + Paralysis + Stun Immunity + 120t Expiry ---
                        if (t == 1) {
                            var ctx = AbilityRuntime.context(a0, FirstGroupSkills.node("tianxing", 2));
                            ThunderCircuit.addCharged(ctx, a0VictimA, 1);
                            ThunderCircuit.addCharged(ctx, a0VictimB, 1);
                            var viewer = (RecordingConnection)a0VictimA.connection;
                            h.assertTrue(viewer.marks.getOrDefault(a0VictimA.getId(), 0) == 1
                                    && viewer.marks.getOrDefault(a0VictimB.getId(), 0) == 1,
                                    "Two visible single marks stay attached to different targets");
                            ThunderCircuit.addCharged(ctx, a0VictimB, 1);
                            h.assertTrue(viewer.marks.get(a0VictimA.getId()) == 1 && viewer.marks.get(a0VictimB.getId()) == 2,
                                    "Only the second target gains a second mark");
                            h.assertTrue(ThunderCircuit.charged(a0, a0VictimA) == 1, "A0: 1st Charged stack");
                            h.assertTrue(ThunderCircuit.charged(a0, a0VictimB) == 2, "A0: 2 Charged stacks on victimB");
                        }
                        if (t == 2) {
                            var ctx = AbilityRuntime.context(a0, FirstGroupSkills.node("tianxing", 2));
                            ThunderCircuit.addCharged(ctx, a0VictimA, 1);
                            h.assertTrue(ThunderCircuit.charged(a0, a0VictimA) == 2, "A0: 2nd Charged stack");
                        }
                        if (t == 3) {
                            var d0 = PlayerDataProvider.get(a0);
                            d0.setCooldown("g1_tianxing_n1", 120);
                            var ctx = AbilityRuntime.context(a0, FirstGroupSkills.node("tianxing", 2));
                            boolean proc = ThunderCircuit.addCharged(ctx, a0VictimA, 1);
                            h.assertTrue(proc && ThunderCircuit.charged(a0, a0VictimA) == 0, "A0: 3rd stack triggers Paralysis and clears stacks");
                            near(h, HP - a0VictimA.getHealth(), 47.0, "A0: Paralysis sky bolt deals 38+0+0.30*30=47 magic");
                            h.assertTrue(PlayerDataProvider.get(a0VictimA).getBuff("g1_stun") == 17, "A0: Paralysis applies 17t stun");
                            h.assertTrue(((RecordingConnection)a0VictimA.connection).marks.get(a0VictimA.getId()) == 3,
                                    "Actual stun replaces both marks");
                            h.assertTrue(ThunderCircuit.isStunImmune(a0, a0VictimA), "A0: Target enters 100t stun immunity");
                            h.assertTrue(d0.getCooldown("g1_tianxing_n1") == 70, "A0: Paralysis refunds Q CD by 50t (120->70)");
                        }
                        if (t == 10) {
                            var d0 = PlayerDataProvider.get(a0);
                            var dv = PlayerDataProvider.get(a0VictimA);
                            dv.setBuff("g1_stun", 0);
                            a0VictimA.removeAllEffects();
                            double baseMs = a0VictimA.getAttributeValue(Attributes.MOVEMENT_SPEED);
                            a0VictimA.setHealth(HP);
                            d0.setCooldown("g1_tianxing_n1", 80);
                            var ctx = AbilityRuntime.context(a0, FirstGroupSkills.node("tianxing", 2));
                            boolean proc = ThunderCircuit.addCharged(ctx, a0VictimA, 3);
                            h.assertTrue(proc, "A0: Paralysis still triggers during stun immunity");
                            h.assertTrue(((RecordingConnection)a0VictimA.connection).marks.get(a0VictimA.getId()) == 4,
                                    "Slow indicator replaces the stun flash");
                            near(h, HP - a0VictimA.getHealth(), 47.0, "A0: Stun-immune Paralysis keeps full 47 magic damage");
                            h.assertTrue(dv.getBuff("g1_stun") == 0, "A0: Stun-immune Paralysis does NOT stun");
                            double slowedMs = a0VictimA.getAttributeValue(Attributes.MOVEMENT_SPEED);
                            h.assertTrue(Math.abs(slowedMs / baseMs - 0.70) < 0.02,
                                    "A0: Stun-immune Paralysis replaces stun with 30% slow ratio=" + (slowedMs / baseMs));
                            h.assertTrue(d0.getCooldown("g1_tianxing_n1") == 30, "A0: Stun-immune Paralysis still refunds Q CD by 50t");
                        }
                        if (t == 125) {
                            h.assertTrue(ThunderCircuit.charged(a0, a0VictimB) == 0, "A0: Charged expires after 120t");
                        }

                        // --- Arena 1: Wedges FIFO, 160t Expiry, Synced Counter, Clear ---
                        if (t == 1) {
                            var w1 = ThunderCircuit.plantWedgeAt(a1, origins[1].add(0, 0, 2));
                            a1WedgeIds[0] = w1.id();
                            h.assertTrue(ThunderCircuit.wedgeCount(a1) == 1
                                    && PlayerDataProvider.get(a1).getBuff(ThunderCircuit.WEDGE_COUNTER_KEY) == 1,
                                    "A1: 1st wedge increments count and synced counter");
                        }
                        if (t == 2) {
                            var w2 = ThunderCircuit.plantWedgeAt(a1, origins[1].add(2, 0, 2));
                            a1WedgeIds[1] = w2.id();
                            h.assertTrue(ThunderCircuit.wedgeCount(a1) == 2
                                    && PlayerDataProvider.get(a1).getBuff(ThunderCircuit.WEDGE_COUNTER_KEY) == 2,
                                    "A1: 2nd wedge reaches cap=2");
                        }
                        if (t == 3) {
                            var w3 = ThunderCircuit.plantWedgeAt(a1, origins[1].add(4, 0, 2));
                            a1WedgeIds[2] = w3.id();
                            var active = ThunderCircuit.activeWedges(a1);
                            h.assertTrue(active.size() == 2
                                    && active.get(0).id() == a1WedgeIds[1]
                                    && active.get(1).id() == a1WedgeIds[2]
                                    && PlayerDataProvider.get(a1).getBuff(ThunderCircuit.WEDGE_COUNTER_KEY) == 2,
                                    "A1: 3rd wedge evicts oldest (FIFO) while preserving cap=2");
                        }
                        if (t >= 4 && t <= 7) {
                            var hints = links.stream().filter(p -> p.owner() == a1.getId() && p.kind() == BEAM
                                    && p.started() == h.getLevel().getGameTime()).toList();
                            boolean connected = t == 4 || t == 7;
                            h.assertTrue(hints.size() == (connected ? 2 : 1) && hints.stream().allMatch(p ->
                                            p.life() <= 2 && p.from().x >= origins[1].x + 2 && p.radius() < .05),
                                    "Only current thin links survive FIFO, 9-block crossing and wall occlusion at " + t + ": " + hints);
                            if (t == 4) {
                                var hint = hints.stream().filter(p -> p.to().z > origins[1].z + 10).findFirst().orElseThrow();
                                for (boolean reduced : new boolean[]{false, true}) {
                                    var quads = build(hint, .5f, reduced);
                                    Vec3 axis = hint.to().subtract(hint.from()).normalize();
                                    var starts = new java.util.TreeSet<Double>();
                                    for (var q : quads) {
                                        double a = q.a().subtract(hint.from()).dot(axis);
                                        double b = q.b().subtract(hint.from()).dot(axis);
                                        starts.add(Math.round(Math.min(a, b) * 1000) / 1000.0);
                                    }
                                    h.assertTrue(starts.size() >= 17 && starts.first() < .2
                                                    && starts.last() > hint.from().distanceTo(hint.to()) - .5,
                                            "Short dashes span the full 8.9-block link in either detail mode: " + starts);
                                    double previous = starts.first();
                                    for (double start : starts.tailSet(previous, false)) {
                                        h.assertTrue(start - previous > .4 && start - previous <= .51,
                                                "Dashes keep their gaps all the way to the target");
                                        previous = start;
                                    }
                                    h.assertTrue(!quads.isEmpty() && quads.stream().allMatch(q -> q.alpha() < .65
                                                    && q.a().distanceTo(q.b()) <= .30 && q.a().distanceTo(q.d()) <= .07),
                                            "Potential conduction is a faint, thin, broken line in both detail modes");
                                }
                            }
                            if (t == 4) mobile.setPos(origins[1].add(4, 0, 11.1));
                            if (t == 5) mobile.setPos(origins[1].add(4, 0, 10.9));
                            if (t == 5 || t == 6) arena.setBlock(BlockPos.containing(origins[1].add(4, 0, 6)),
                                    (t == 5 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                        }
                        if (t == 7 || t == 8) {
                            long seen = observed.stream().filter(p -> p.owner() == a1.getId() && p.kind() == BEAM
                                    && p.started() == h.getLevel().getGameTime() && p.to().z > origins[1].z + 10).count();
                            h.assertTrue(seen == (t == 7 ? 1 : 0), "Wall hides the charged endpoint from the observer only");
                            if (t == 7) for (int y = 0; y <= 2; y++)
                                arena.setBlock(BlockPos.containing(origins[1].add(1, y, 10.9)), Blocks.STONE.defaultBlockState());
                        }
                        if (t == 165) {
                            h.assertTrue(ThunderCircuit.wedgeCount(a1) == 0
                                    && PlayerDataProvider.get(a1).getBuff(ThunderCircuit.WEDGE_COUNTER_KEY) == 0,
                                    "A1: Wedges expire after 160t and sync counter to 0");
                            ThunderCircuit.plantWedgeAt(a1, origins[1].add(0, 0, 2));
                            ThunderCircuit.plantWedgeAt(a1, origins[1].add(2, 0, 2));
                            h.assertTrue(ThunderCircuit.wedgeCount(a1) == 2, "A1: Re-planted 2 wedges before clear");
                            AbilityRuntime.clear(a1);
                            h.assertTrue(ThunderCircuit.wedgeCount(a1) == 0
                                    && PlayerDataProvider.get(a1).getBuff(ThunderCircuit.WEDGE_COUNTER_KEY) == 0,
                                    "A1: AbilityRuntime.clear removes all wedges and resets synced counter");
                        }

                        // --- Arena 2: Q -> W 1v1 Wedge Relay -> 3-Stack Paralysis ---
                        if (t == 1) {
                            a2.setXRot(0);
                            a2.setYRot(0);
                            SkillSystem.cast(a2, CharacterType.SLOT_Q);
                            h.assertTrue(a2.position().z - origins[2].z > 6.3, "A2: Q blinks ~6.5 blocks");
                            h.assertTrue(feedback.stream().anyMatch(p -> p.owner() == a2.getId() && p.kind() == TRAIL
                                    && p.from().y > origins[2].y + 1 && p.to().distanceTo(a2.position()) < .15 && p.life() <= 4),
                                    "Q trail descends from sword height to the confirmed landing and breaks within four ticks");
                            var wedge = feedback.stream().filter(p -> p.owner() == a2.getId() && p.kind() == PILLAR
                                    && p.variant() == 3).findFirst().orElseThrow();
                            h.assertTrue(build(wedge, .5f, false).stream().noneMatch(q -> q.material() ==
                                            com.myriad.character.ability.AbilityVfxMaterials.THUNDER_PIXEL_IMPACT)
                                            && feedback.stream().filter(p -> p.owner() == a2.getId() && p.kind() == BURST
                                            && p.radius() == 3 && p.from().distanceTo(a2.position()) < .1).count() == 1,
                                    "The stationary wedge never replays the single landing impact");
                            near(h, HP - a2Enemy.getHealth(), 58.5, "A2: Q deals 58.5 AoE damage");
                            h.assertTrue(ThunderCircuit.charged(a2, a2Enemy) == 1, "A2: Q applies +1 Charged");
                            h.assertTrue(ThunderCircuit.wedgeCount(a2) == 1, "A2: Q plants 1 Thunder Wedge at landing");
                        }
                        if (t == 5) {
                            a2.setPos(origins[2].add(0, 0, 2));
                            a2.setYRot(0);
                            a2.setXRot(0);
                            SkillSystem.cast(a2, CharacterType.SLOT_W);
                        }
                        if (t == 20) {
                            var hits = sounds.stream().filter(e -> e.getPosition().distanceTo(a2Enemy.position()) < 2
                                    && e.getSound().value().location().getPath().equals("skill_tianxing_hit")).toList();
                            h.assertTrue(hits.size() == 2 && hits.getFirst().getOriginalPitch() == 1
                                            && hits.getLast().getOriginalPitch() > 1 && hits.getLast().getOriginalVolume() < .3,
                                    "One primary thunder plus a softer, shorter return echo: " + hits);
                            var arcs = feedback.stream().filter(p -> p.owner() == a2.getId() && p.kind() == BEAM
                                    && p.variant() == 3 && p.radius() > .1).toList();
                            h.assertTrue(arcs.size() == 2 && arcs.getFirst().angle() == 1 && arcs.getLast().angle() == 102
                                            && arcs.getFirst().started() == arcs.getLast().started()
                                            && arcs.getFirst().to().equals(arcs.getLast().from())
                                            && arcs.getFirst().from().equals(arcs.getLast().to()),
                                    "A2: first main hop and distinct same-tick return from the wedge: " + arcs);
                            for (var arc : arcs) System.out.println("[Tianxing W] " + (arc.angle() > 100 ? "relay" : "main")
                                    + " tick=" + arc.started() + " " + arc.from() + " -> " + arc.to());
                            // Expected: Q(58.5) + W primary(73.0) + W wedge relay(32.85) + Paralysis(47.0) = 211.35
                            near(h, HP - a2Enemy.getHealth(), 211.35, "A2: 1v1 Q->W wedge 45% relay triggers 3-stack Paralysis");
                            h.assertTrue(ThunderCircuit.charged(a2, a2Enemy) == 0
                                    && ThunderCircuit.isStunImmune(a2, a2Enemy),
                                    "A2: 1v1 Q->W relay consumed 3 Charged stacks into Paralysis");
                            int qCd = PlayerDataProvider.get(a2).getCooldown("g1_tianxing_n1");
                            h.assertTrue(qCd == 150, "A2: Paralysis refunded Q CD by 50t (200->150, qCd=" + qCd + ")");
                        }

                        // --- Arena 3: W Shooting Wedge Around Solid Wall & Enemy Wind Wall ---
                        if (t == 1) {
                            SkillSystem.cast(a3Wall, CharacterType.SLOT_W);
                            SkillSystem.cast(a3Wind, CharacterType.SLOT_W);
                        }
                        if (t == 15) {
                            // The other side of the corner sees the enemy but not the wedge.
                            Vec3 victim = a3WallEnemy.position();
                            AbilityVisuals.burst(AbilityRuntime.context(a3Wall, FirstGroupSkills.node("tianxing", 0)),
                                    victim.add(0, .75, 0), .42);
                            AbilityVisuals.pillar(AbilityRuntime.context(a3Wall, FirstGroupSkills.node("tianxing", 6)), victim, 5);
                            for (int variant : List.of(0, 6)) {
                                h.assertTrue(blind.effects.stream().anyMatch(p -> p.owner() == a3Wall.getId()
                                                && p.variant() == variant && p.from().distanceTo(victim) < 1)
                                                && cornerListener.effects.stream().noneMatch(p -> p.owner() == a3Wall.getId()
                                                && p.variant() == variant && p.from().distanceTo(victim) < 1),
                                        "Third strike and storm only disclose visible targets: " + variant);
                            }
                            Vec3 hidden = origins[3].add(0, .95, 4);
                            h.assertTrue(ThunderCircuit.clearBlockLine(wedgeObserver, wedgeObserver.getEyePosition(), a3WallEnemy.getEyePosition())
                                            && !ThunderCircuit.clearBlockLine(wedgeObserver, wedgeObserver.getEyePosition(), hidden)
                                            && blind.effects.stream().anyMatch(p -> p.owner() == a3Wall.getId() && p.anchor() == a3WallEnemy.getId())
                                            && blind.effects.stream().noneMatch(p -> p.owner() == a3Wall.getId()
                                                    && (p.from().distanceTo(hidden) < 1 || p.to().distanceTo(hidden) < 1))
                                            && blind.dust.stream().noneMatch(at -> at.distanceTo(hidden) < 1),
                                    "Visible enemy must not reveal hidden wedge via flight, relay, preview, seal or dust");
                            h.assertTrue(cornerListener.effects.stream().anyMatch(p -> p.owner() == a3Wall.getId() && p.kind() == FLIGHT)
                                            && cornerListener.effects.stream().noneMatch(p -> p.owner() == a3Wall.getId()
                                                    && (p.anchor() == a3WallEnemy.getId() || p.from().distanceTo(a3WallEnemy.position()) < 1 || p.to().distanceTo(a3WallEnemy.position()) < 1))
                                            && cornerListener.dust.stream().noneMatch(at -> at.distanceTo(a3WallEnemy.position()) < 1.5),
                                    "Visible first leg must not expose hidden relay target through bursts or dust");
                            near(h, HP - a3WallEnemy.getHealth(), 32.85, "A3: Shooting wedge conducts 45% relay around solid wall");
                            h.assertTrue(ThunderCircuit.charged(a3Wall, a3WallEnemy) == 1, "A3: Around-wall relay applies +1 Charged");
                            near(h, HP - a3WindEnemy.getHealth(), 32.85, "A3: Shooting wedge in front of Wind Wall conducts 45% relay to enemy behind it");
                            h.assertTrue(ThunderCircuit.charged(a3Wind, a3WindEnemy) == 1, "A3: Wind-Wall bypass relay applies +1 Charged");
                        }

                        if (t == 21) {
                            // Recast without a wedge. The wall can block the initial shot, never a relay.
                            cornerListener.effects.clear();
                            for (var shooter : List.of(a3Wind, a3Wall)) {
                                ThunderCircuit.consumeWedge(shooter, ThunderCircuit.activeWedges(shooter).getFirst().id());
                                PlayerDataProvider.get(shooter).setCooldown("g1_tianxing_n2", 0);
                            }
                            a3Wall.setYRot(-45);
                            SkillSystem.cast(a3Wind, CharacterType.SLOT_W);
                            SkillSystem.cast(a3Wall, CharacterType.SLOT_W);
                        }
                        if (t == 36) {
                            for (var shooter : List.of(a3Wind, a3Wall)) {
                                var flight = cornerListener.effects.stream().filter(p -> p.owner() == shooter.getId()
                                        && p.kind() == FLIGHT).toList();
                                h.assertTrue(!flight.isEmpty(), "Direct W produces a clipped first leg");
                                var end = flight.getLast().to();
                                if (shooter == a3Wall) near(h, end.z - origins[3].z, 1.5, "W ends at the solid face");
                                else h.assertTrue(end.z - a3WindOrigin.z >= 3.69 && end.z - a3WindOrigin.z <= 5.71,
                                        "W ends at the moving wind wall: " + end);
                                h.assertTrue(cornerListener.effects.stream().anyMatch(p -> p.owner() == shooter.getId()
                                        && p.kind() == BURST && p.angle() == 1 && p.from().distanceTo(end) < .01),
                                        "Miss disperses at the actual intercepted endpoint");
                            }
                            near(h, HP - a3WallEnemy.getHealth(), 32.85, "No direct hit through solid wall");
                            near(h, HP - a3WindEnemy.getHealth(), 32.85, "No direct hit through wind wall");
                        }

                        if (t == 40) {
                            cornerListener.effects.clear();
                            a3Wall.setYRot(0);
                            for (var shooter : List.of(a3Wall, a3Wind)) {
                                PlayerDataProvider.get(shooter).setCooldown("g1_tianxing_n2", 0);
                                SkillSystem.cast(shooter, CharacterType.SLOT_W);
                            }
                        }
                        if (t == 42) PlayerDataProvider.get(a3Wind).setBuff("g1_stun", 20);
                        if (t == 57) {
                            var interrupted = cornerListener.effects.stream().filter(p -> p.owner() == a3Wind.getId()).toList();
                            h.assertTrue(interrupted.stream().anyMatch(p -> p.kind() == CHARGE)
                                            && interrupted.stream().noneMatch(p -> p.kind() == FLIGHT),
                                    "Interrupted W telegraphs but never fires");
                            var miss = cornerListener.effects.stream().filter(p -> p.owner() == a3Wall.getId()).toList();
                            h.assertTrue(miss.stream().anyMatch(p -> p.kind() == BURST && p.angle() == 1
                                            && p.from().distanceTo(a3Wall.getEyePosition().add(0, 0, 18.4)) < .01)
                                            && miss.stream().noneMatch(p -> p.kind() == BEAM && p.radius() > .1),
                                    "Empty W fades at full travel from the muzzle without a conducting arc");
                        }

                        if (t == 60) {
                            cornerListener.effects.clear();
                            a3Wall.setYRot(-45);
                            PlayerDataProvider.get(a3Wind).setBuff("g1_stun", 0);
                            for (var caster : List.of(a3Wall, a3Wind)) {
                                learn(caster, 5);
                                SkillSystem.cast(caster, CharacterType.SLOT_E);
                            }
                        }
                        if (t == 76) {
                            for (var caster : List.of(a3Wall, a3Wind)) {
                                var events = cornerListener.effects.stream().filter(p -> p.owner() == caster.getId()
                                        && p.variant() == 5).toList();
                                var flights = events.stream().filter(p -> p.kind() == FLIGHT).toList();
                                h.assertTrue(!flights.isEmpty(), "Intercepted slash launches before contact, stone="
                                        + (caster == a3Wall) + " events=" + events.size());
                                Vec3 stop = flights.getLast().to();
                                h.assertTrue(events.stream().anyMatch(p -> p.kind() == BURST && p.angle() == 1
                                                && p.from().distanceTo(stop) < .01)
                                                && events.stream().filter(p -> p.kind() == CHARGE).count() == 10,
                                        "Slash telegraphs, then fades at the actual interception");
                                var warning = events.stream().filter(p -> p.kind() == CHARGE).findFirst().orElseThrow();
                                h.assertTrue(warning.to().distanceTo(stop) < .01, "Slash telegraph ends at the obstruction");
                                for (boolean low : List.of(false, true)) {
                                    double length = stop.distanceTo(warning.from());
                                    var axis = stop.subtract(warning.from()).normalize();
                                    var side = axis.cross(new Vec3(0,1,0)).normalize();
                                    var sides = build(warning, .5f, low).stream()
                                            .filter(q -> q.a().distanceTo(q.b()) >= length - .001)
                                            .map(q -> q.a().lerp(q.d(), .5).subtract(warning.from()).dot(side))
                                            .toList();
                                    h.assertTrue(sides.stream().anyMatch(x -> x > .1) && sides.stream().anyMatch(x -> x < -.1),
                                            "Paired guides span the full tip-to-wall segment in both detail modes: " + warning + sides);
                                }
                                var placed = ThunderCircuit.activeWedges(caster);
                                if (caster == a3Wall) {
                                    near(h, stop.z - origins[3].z, 1.5, "Slash hits the stone face");
                                    h.assertTrue(placed.size() == 1 && placed.getFirst().pos().z < stop.z
                                                    && placed.getFirst().pos().z > stop.z - .5,
                                            "Solid wall leaves a wedge just before contact");
                                    ThunderCircuit.consumeWedge(caster, placed.getFirst().id());
                                } else {
                                    h.assertTrue(stop.z - a3WindOrigin.z >= 3.69 && stop.z - a3WindOrigin.z <= 5.71
                                                    && placed.isEmpty(), "Wind wall intercepts slash without a wedge");
                                }
                            }
                            near(h, HP - a3WallEnemy.getHealth(), 32.85, "No slash damage behind stone");
                            near(h, HP - a3WindEnemy.getHealth(), 32.85, "No slash damage behind wind wall");
                        }

                        if (t == 85) {
                            cornerListener.effects.clear();
                            arena.setBlock(BlockPos.containing(origins[3].add(0, 0, 20)),
                                    Blocks.STONE_SLAB.defaultBlockState());
                            ((RecordingConnection) a3Wind.connection).gestures.clear();
                            a3Wall.setYRot(0);
                            for (var caster : List.of(a3Wall, a3Wind)) {
                                PlayerDataProvider.get(caster).setCooldown("g1_tianxing_mb", 0);
                                SkillSystem.cast(caster, CharacterType.SLOT_E);
                            }
                        }
                        if (t == 88) PlayerDataProvider.get(a3Wind).setBuff("g1_stun", 20);
                        if (t == 105) {
                            var hand = ((RecordingConnection) a3Wind.connection).gestures;
                            h.assertTrue(hand.size() == 2 && hand.getFirst().action() == ThunderSkillViewPayload.SLASH_READY
                                            && hand.getLast().action() == ThunderSkillViewPayload.CANCEL
                                            && hand.getFirst().token() == hand.getLast().token(),
                                    "Interrupt cancels the same hand gesture without a release");
                            var cancelled = cornerListener.effects.stream().filter(p -> p.owner() == a3Wind.getId()
                                    && p.variant() == 5).toList();
                            h.assertTrue(!cancelled.isEmpty() && cancelled.stream().allMatch(p -> p.kind() == CHARGE)
                                            && ThunderCircuit.activeWedges(a3Wind).isEmpty(),
                                    "Cancelled slash leaves no sword, hit, or wedge");
                            var miss = cornerListener.effects.stream().filter(p -> p.owner() == a3Wall.getId()).toList();
                            var end = a3Wall.getEyePosition().add(0, 0, 20.4);
                            var placed = ThunderCircuit.activeWedges(a3Wall);
                            h.assertTrue(placed.size() == 1 && placed.getFirst().pos().distanceTo(origins[3].add(0,.55,20.4)) < .001
                                            && miss.stream().anyMatch(p -> p.kind() == BURST && p.angle() == 1
                                                && p.from().distanceTo(end) < .01 && p.started() == placed.getFirst().createdAt())
                                            && miss.stream().anyMatch(p -> p.kind() == PILLAR && p.started() == placed.getFirst().createdAt()
                                                && p.from().distanceTo(placed.getFirst().pos()) < .1),
                                    "Horizontal slash plants and lights one wedge on the lower slab at arrival");
                        }

                        // --- Arena 4: E-A DR + 4 Pulses + Wedge 50% Burst + Paralysis Haste ---
                        if (t == 1) {
                            SkillSystem.cast(a4, CharacterType.SLOT_E);
                            h.assertTrue(PlayerDataProvider.get(a4).getBuff("g1_guard15") > 0, "A4: E-A grants g1_guard15");
                            float before = a4.getHealth();
                            DamageCalc.dealDamage(a4Near, a4, 100, DamageCalc.Kind.PHYSICAL);
                            near(h, before - a4.getHealth(), 85.0, "A4: E-A reduces incoming non-true damage by 15%");
                        }
                        if (t == 10 || t == 30 || t == 50 || t == 70) {
                            // East wedge: in range, out of range, back in, then occluded at the same distance.
                            a4.setPos(origins[4].add(t == 30 ? -2 : 2, 0, 0));
                            if (t == 70) arena.setBlock(BlockPos.containing(origins[4].add(5, 0, 0)),
                                    Blocks.STONE.defaultBlockState());
                            pulses.clear();
                        }
                        if (t == 21 || t == 41 || t == 61 || t == 81) {
                            boolean inRange = t == 21 || t == 61;
                            int hits = t <= 41 ? 1 : 2;
                            var rings = pulses.stream().filter(p -> p.owner() == a4.getId() && p.variant() == 4
                                    && p.kind() == SEAL && p.started() == a4.level().getGameTime()).toList();
                            h.assertTrue(rings.size() == (inRange ? 3 : 2)
                                    && rings.stream().anyMatch(p -> p.radius() == 4.5f && p.from().distanceTo(a4.position()) < .12)
                                    && rings.stream().anyMatch(p -> p.radius() == 3.5f && p.from().distanceTo(origins[4].add(0,0,8)) < .12)
                                    && rings.stream().anyMatch(p -> p.radius() == 3.5f && p.from().distanceTo(east) < .12) == inRange,
                                    "Guard rings match caster and only active relays on pulse tick " + t);
                            var beams = pulses.stream().filter(p -> p.owner() == a4.getId() && p.variant() == 4
                                    && p.kind() == BEAM).toList();
                            h.assertTrue(beams.size() == (inRange ? 2 : 1)
                                            && beams.stream().allMatch(p -> p.started() == a4.level().getGameTime()
                                                && p.from().distanceTo(a4.position().add(0, .9, 0)) < .01)
                                            && beams.stream().anyMatch(p -> p.to().distanceTo(east.add(0, .95, 0)) < .01) == inRange,
                                    "Out-of-range and occluded relays never light up");
                            for (var ring : rings) for (boolean low : List.of(false, true)) {
                                var start = build(ring, .1f, low);
                                var finish = build(ring, 4f, low);
                                h.assertTrue(start.stream().anyMatch(q -> Math.abs(q.a().distanceTo(ring.from()) - ring.radius()) < .08)
                                        && start.stream().anyMatch(q -> q.a().distanceTo(ring.from()) < ring.radius() * .45)
                                        && finish.stream().noneMatch(q -> q.a().distanceTo(ring.from()) < ring.radius() * .7),
                                        "Guard shows full perimeter immediately and sweeps outwards in both detail modes");
                            }
                            near(h, HP - eastEnemy.getHealth(), hits * 13.7, "Only in-range relays deal damage");
                            h.assertTrue(ThunderCircuit.charged(a4, eastEnemy) == hits, "Only in-range relays add Charged");
                        }
                        if (t >= 20 && t <= 75 && a4.getAttributeValue(Attributes.MOVEMENT_SPEED) > a4BaseMs * 1.15) {
                            a4SawHaste[0] = true;
                        }
                        if (t == 85) {
                            // a4Near: 4 pulses (27.4 * 4 = 109.6) + 1 Paralysis on 3rd pulse (47.0) = 156.6
                            near(h, HP - a4Near.getHealth(), 156.6, "A4: E-A 4 pulses + 3rd-pulse Paralysis on near enemy");
                            // a4WedgeEnemy: 4 wedge bursts (13.7 * 4 = 54.8) + 1 Paralysis on 3rd burst (47.0) = 101.8
                            near(h, HP - a4WedgeEnemy.getHealth(), 101.8, "A4: E-A 9b wedge 50% magnetic burst (3.5b) + Paralysis");
                            h.assertTrue(a4SawHaste[0], "A4: Paralysis during E-A granted +20% move speed (g1_haste)");
                        }

                        // --- Arena 5: E-B >=2 Charged +25%, Wedge Behind First Hero, Piercing Wedge Overload ---
                        if (t == 1) {
                            a5.setYRot(-90);
                            SkillSystem.cast(a5, CharacterType.SLOT_E);
                        }
                        if (t == 5) a5.setYRot(0);
                        if (t == 22) {
                            var cues = slash.stream().filter(p -> p.owner() == a5.getId() && p.kind() == CHARGE).toList();
                            h.assertTrue(cues.size() == 10 && cues.getFirst().to().x > origins[5].x + 20
                                            && cues.getLast().to().z > origins[5].z + 20
                                            && cues.getLast().radius() < cues.getFirst().radius()
                                            && cues.stream().allMatch(p -> p.life() <= 2),
                                    "Slash tracks turning for ten ticks, narrowing along the actual launch ray");
                            h.assertTrue(PlayerDataProvider.get(a5Hero).getBuff("g1_root") > 0
                                            && PlayerDataProvider.get(secondHero).getBuff("g1_root") == 0,
                                    "Only the first hero is rooted");
                            near(h, HP - secondHero.getHealth(), 115.5, "Sword wave pierces a second hero");
                            // a5Hero had 2 Charged: 115.5 * 1.25 = 144.375 + Paralysis(47.0) = 191.375
                            near(h, HP - a5Hero.getHealth(), 191.375, "A5: E-B deals +25% bonus to >=2 Charged hero + Paralysis");
                            var oldNode = oldWedge.pos().add(0, .9, 0);
                            var arcs = slash.stream().filter(p -> p.owner() == a5.getId() && p.kind() == BEAM
                                    && p.from().distanceTo(oldNode) < .01 && p.radius() > .1).toList();
                            h.assertTrue(arcs.size() == 2 && arcs.stream().allMatch(p -> p.variant() == 5)
                                            && arcs.getFirst().angle() == 1 && arcs.getLast().angle() > 100
                                            && arcs.getFirst().to().distanceTo(chargedSide.getBoundingBox().getCenter()) < .01
                                            && arcs.getLast().to().distanceTo(a5Side.getBoundingBox().getCenter()) < .01,
                                    "Consumed wedge launches a distinct ordered arc then a return arc");
                            long overload = arcs.getFirst().started();
                            var flashes = slash.stream().filter(p -> p.owner() == a5.getId() && ThunderVfxGeometry.overload(p)
                                    && p.from().distanceTo(oldNode) < .01 && p.started() == overload).toList();
                            h.assertTrue(flashes.size() == 1, "One overload flash identifies the consumed node");
                            var flash = flashes.getFirst();
                            h.assertTrue(slash.stream().anyMatch(p -> p.owner() == a5.getId() && p.kind() == FLIGHT
                                            && p.started() == overload && p.to().z >= oldNode.z - .01 && Math.abs(p.to().x - oldNode.x) < .01),
                                    "Sword continues straight while arcs leave the wedge sideways");
                            var oldHints = slash.stream().filter(p -> p.owner() == a5.getId() && p.kind() == BEAM
                                    && p.radius() < .05 && p.from().distanceTo(oldNode) < .01).toList();
                            h.assertTrue(!oldHints.isEmpty() && oldHints.stream().allMatch(p -> p.started() < overload
                                            && p.started() + p.life() <= overload + 1),
                                    "Old preview stops refreshing when the wave consumes the wedge");
                            var pillars = slash.stream().filter(p -> p.owner() == a5.getId() && p.kind() == PILLAR
                                    && p.started() <= overload).toList();
                            h.assertTrue(oldHints.stream().allMatch(p -> ThunderVfxGeometry.retires(flash, p))
                                            && pillars.stream().anyMatch(p -> p.from().distanceTo(oldWedge.pos()) < .1
                                                && ThunderVfxGeometry.retires(flash, p))
                                            && pillars.stream().anyMatch(p -> p.from().distanceTo(origins[5].add(0,0,6)) < .2
                                                && !ThunderVfxGeometry.retires(flash, p))
                                            && arcs.stream().noneMatch(p -> ThunderVfxGeometry.retires(flash, p)),
                                    "Flash retires the old pillar and its hints, preserving new wedge and active arcs");
                            near(h, HP - chargedSide.getHealth(), 69.3, "Overload conducts to charged enemy");
                            near(h, HP - a5Side.getHealth(), 69.3, "A5: E-B piercing wedge triggers 60% overload circuit");
                            h.assertTrue(ThunderCircuit.charged(a5, a5Side) == 1, "A5: E-B overload applies +1 Charged");
                            var wedges = ThunderCircuit.activeWedges(a5);
                            h.assertTrue(wedges.size() == 1 && Math.abs(wedges.getFirst().pos().z - (origins[5].z + 6.0)) < 0.6,
                                    "A5: Old wedge consumed and 1 new wedge planted ~2b behind first hero hit");
                        }

                        // --- Arena 6: P-A Cross-Target 3rd Basic + Charged Splash + PA True + 60t +20% AS ---
                        if (t == 1) {
                            var self = (RecordingConnection)a6.connection;
                            var opponent = (RecordingConnection)a6TargetA.connection;
                            var distant = (RecordingConnection)a0VictimA.connection;
                            long prior = distant.impacts();
                            AbilityRuntime.hit(a6, a6TargetA, 0, true, "", true, 0);
                            h.assertTrue(self.impacts() == 0, "Rejected basic has no electric impact");
                            AbilityRuntime.hit(a6, a6TargetA, 1, true, "", true, 0);
                            h.assertTrue(self.impacts() == 1 && opponent.impacts() == 1 && distant.impacts() == prior,
                                    "First hit reaches both nearby clients once, never distant players");
                            h.assertTrue(PlayerDataProvider.get(a6).getBuff(ThunderCircuit.PA_STACKS_KEY) == 1, "A6: 1st basic sets pa_stacks=1");
                        }
                        if (t == 2) {
                            AbilityRuntime.hit(a6, a6TargetB, 1, true, "", true, 0);
                            h.assertTrue(PlayerDataProvider.get(a6).getBuff(ThunderCircuit.PA_STACKS_KEY) == 2, "A6: Cross-target 2nd basic sets pa_stacks=2");
                        }
                        if (t == 3) {
                            AbilityRuntime.hit(a6, a6TargetB, 1, true, "", true, 0);
                            h.assertTrue(PlayerDataProvider.get(a6).getBuff(ThunderCircuit.PA_STACKS_KEY) == 0, "A6: 3rd basic resets pa_stacks=0");
                            // a6TargetB: Paralysis(47.0) + PA TRUE(0.22*30=6.6) = 53.6
                            near(h, HP - a6TargetB.getHealth(), 53.6, "A6: 3rd basic triggers Paralysis + PA true damage");
                            near(h, HP - a6TargetA.getHealth(), 26.0, "A6: first charged neighbor takes one splash");
                            h.assertTrue(ThunderCircuit.charged(a6, a6TargetA) == 1
                                    && ThunderCircuit.charged(a6, a6TargetC) == 1,
                                    "Two splash victims retain one mark each and do not advance the next basic");
                            near(h, HP - a6TargetC.getHealth(), 26.0, "A6: PA splashes 26 magic to charged neighbor");
                            near(h, HP - a6TargetD.getHealth(), 0.0, "A6: PA does NOT splash uncharged neighbor");
                            near(h, a6.getAttributeValue(ModAttributes.ATTACK_SPEED), a6BaseAs * 1.20, "A6: Paralysis grants +20% attack speed");
                        }
                        if (t == 66) {
                            near(h, a6.getAttributeValue(ModAttributes.ATTACK_SPEED), a6BaseAs, "A6: +20% attack speed expires after 60t");
                        }

                        if (t == 70 || t == 71) AbilityRuntime.hit(a6, a6TargetD, 1, true, "", true, 0);
                        if (t == 152) {
                            var data = PlayerDataProvider.get(a6);
                            h.assertTrue(data.getBuff(ThunderCircuit.PA_STACKS_KEY) == 0,
                                    "At 81 ticks the guard goes dark before another attack");
                            AbilityRuntime.hit(a6, a6TargetC, 1, true, "", true, 0);
                            h.assertTrue(data.getBuff(ThunderCircuit.PA_STACKS_KEY) == 1
                                    && ThunderCircuit.charged(a6, a6TargetC) == 0,
                                    "A hit after four seconds opens a new chain instead of discharging");
                        }

                        // --- Arena 7: P-B Priming + Empowered Basic + Mana/W-CD Refund + 80t ICD ---
                        if (t == 1) {
                            var d7 = PlayerDataProvider.get(a7);
                            d7.setMana(500);
                            d7.setCooldown("g1_tianxing_n2", 100);
                            ThunderCircuit.addCharged(AbilityRuntime.context(a7, FirstGroupSkills.node("tianxing", 3)), a7Prime, 3);
                            h.assertTrue(d7.getBuff("g1_tianxing_pb") == 80, "A7: Paralysis primes P-B for 80t");
                        }
                        if (t == 2) {
                            var d7 = PlayerDataProvider.get(a7);
                            int wCdBefore = d7.getCooldown("g1_tianxing_n2");
                            Vec3 contact = a7TargetA.getBoundingBox().getCenter();
                            AbilityRuntime.hit(a7, a7TargetA, 1, true, "", true, 0);
                            var blade = resonance.stream().filter(p -> p.owner()==a7.getId() && p.variant()==1
                                    && p.kind()==ARC).findFirst().orElseThrow(() -> new AssertionError("A7: missing resonance crescent"));
                            var spark = resonance.stream().filter(p -> p.owner()==a7.getId() && p.variant()==1
                                    && p.kind()==BEAM).findFirst().orElseThrow(() -> new AssertionError("A7: missing resonance splash"));
                            h.assertTrue(blade.to().equals(contact) && spark.from().equals(contact)
                                    && blade.started()==spark.started(), "Resonance and splash share the exact primary contact");
                            for (boolean low : new boolean[]{false,true}) {
                                int arrival = ThunderVfxGeometry.RESONANCE_TRAVEL;
                                h.assertTrue(build(spark,arrival-.01f,low).isEmpty() && !build(spark,arrival,low).isEmpty()
                                        && build(blade,arrival,low).stream().anyMatch(q -> q.a().lerp(q.c(),.5).distanceTo(contact)<.001),
                                        "Only the visual splash waits for the primary contact flash");
                            }
                            h.assertTrue(d7.getBuff("g1_tianxing_pb") == 0, "A7: Empowered basic consumes P-B ready buff");
                            near(h, HP - a7TargetA.getHealth(), 44.0, "A7: P-B deals 44 magic primary damage");
                            h.assertTrue(ThunderCircuit.charged(a7, a7TargetA) == 1, "A7: P-B applies +1 Charged");
                            near(h, HP - a7TargetB.getHealth(), 22.0, "A7: P-B splashes 50% (22 magic) to charged neighbor");
                            near(h, d7.getMana(), 535.0, "A7: P-B restores 35 mana (500->535)");
                            h.assertTrue(d7.getCooldown("g1_tianxing_n2") == wCdBefore - 30, "A7: P-B refunds W CD by 30t");
                        }
                        if (t == 5) {
                            ThunderCircuit.addCharged(AbilityRuntime.context(a7, FirstGroupSkills.node("tianxing", 3)), a7Prime, 3);
                            h.assertTrue(PlayerDataProvider.get(a7).getBuff("g1_tianxing_pb") == 0, "A7: P-B respects 80t ICD");
                        }
                        if (t == 6) {
                            var owner = (RecordingConnection)a7.connection;
                            var enemy = (RecordingConnection)a7TargetA.connection;
                            h.assertTrue(owner.rewards().equals(List.of(1.25f, 1.5f, .75f)) && enemy.rewards().isEmpty(),
                                    "Only the owner hears resonance, mana, then delayed W refund");
                        }
                        if (t == 85) {
                            ThunderCircuit.addCharged(AbilityRuntime.context(a7, FirstGroupSkills.node("tianxing", 3)), a7Prime, 3);
                            h.assertTrue(PlayerDataProvider.get(a7).getBuff("g1_tianxing_pb") > 0, "A7: P-B primes again after 80t ICD");
                            near(h, a7.entityInteractionRange(), 5.5, "A7: resonance extends native reach to 5.5");
                        }
                        if (t == 165) {
                            near(h, a7.entityInteractionRange(), 3, "A7: unused resonance expires after four seconds");
                            ThunderCircuit.addCharged(AbilityRuntime.context(a7, FirstGroupSkills.node("tianxing", 3)), a7Prime, 3);
                            near(h, a7.entityInteractionRange(), 5.5, "A7: can prime again on expiry");
                            AbilityRuntime.clear(a7);
                            a7TargetA.setPos(a7.position().add(0, 0, 5));
                            BehaviorAssertions.assertInteractionRange(h, a7, a7TargetA, 3.0, false,
                                    "A7: baseline 5-block target is out of native melee reach before priming");
                        }
                        if (t == 166) {
                            var d7 = PlayerDataProvider.get(a7);
                            d7.setMana(500);
                            d7.setCooldown("g1_tianxing_n2", 90);
                            ThunderCircuit.addCharged(AbilityRuntime.context(a7, FirstGroupSkills.node("tianxing", 3)), a7Prime, 3);
                            h.assertTrue(d7.getBuff("g1_tianxing_pb") == 80, "A7: P-B primed before 5-block basic");
                            a7TargetA.setPos(a7.position().add(0, 0, 5));
                            a7TargetA.damageCooldownTime = 0;
                            BehaviorAssertions.assertInteractionRange(h, a7, a7TargetA, 5.5, true,
                                    "A7: primed resonance makes 5-block target natively reachable");
                            float before = a7TargetA.getHealth();
                            com.myriad.game.balance.DamageGrowthChecks.swing(a7, a7TargetA);
                            BehaviorAssertions.assertDamaged(h, a7TargetA, before, 44.0,
                                    "A7: native 5-block basic hits with empowered P-B magic bonus");
                            h.assertTrue(d7.getBuff("g1_tianxing_pb") == 0,
                                    "A7: 5-block empowered basic consumes g1_tianxing_pb");
                            near(h, d7.getMana(), 535.0, "A7: 5-block empowered basic restores 35 mana");
                            h.assertTrue(d7.getCooldown("g1_tianxing_n2") == 60,
                                    "A7: 5-block empowered basic refunds W CD by 30t");
                            BehaviorAssertions.assertInteractionRange(h, a7, a7TargetA, 3.0, false,
                                    "A7: consuming resonance immediately restores 3.0 reach and drops 5-block reachability");
                        }
                        if (t == 167) {
                            a7TargetA.damageCooldownTime = 0;
                            float beforeSecond = a7TargetA.getHealth();
                            BehaviorAssertions.assertInteractionRange(h, a7, a7TargetA, 3.0, false,
                                    "A7: next tick retains restored 3.0 reach with 5-block target unreachable");
                            // Verify vanilla reach gate prevents another 5-block basic without re-priming.
                            if (a7.isWithinEntityInteractionRange(a7TargetA, 0)) {
                                com.myriad.game.balance.DamageGrowthChecks.swing(a7, a7TargetA);
                            }
                            BehaviorAssertions.assertNoDamage(h, a7TargetA, beforeSecond, 0f,
                                    "A7: follow-up at 5 blocks after reach restoration deals zero damage");
                        }

                        // --- Arena 8: U-A Center Wedge + Strikes 1/3/6 20b Global Resonance Bolts ---
                        if (t == 1) {
                            a8.setYRot(0);
                            a8.setXRot(22);
                            SkillSystem.cast(a8, CharacterType.SLOT_R);
                            if (PlayerDataProvider.get(a8).getPlacementType() != 0) {
                                AbilityRuntime.confirm(a8);
                            }
                        }
                        if (t == 9 || t == 19 || t == 29 || t == 39 || t == 49 || t == 59) {
                            int strikeIdx = (t - 9) / 10 + 1;
                            arena.assertChunksReady("A8 U-A strike " + strikeIdx, a8.position(), a8WedgeEnemy.position(), a8ChargedHero.position());
                            arena.assertPulseHit(a8MainTracker, a8, a8Center, 5.5, "g1_tianxing_ua",
                                    t, strikeIdx, 61.5, 0.25, "A8: U-A center strike " + strikeIdx);
                            if (strikeIdx == 1 || strikeIdx == 3 || strikeIdx == 6) {
                                int expectedWedgeHits = strikeIdx == 1 ? 1 : strikeIdx == 3 ? 2 : 3;
                                arena.assertPulseHit(a8WedgeTracker, a8, a8Center.add(0, 0, 12), 3.5, "g1_tianxing_ua",
                                        t, expectedWedgeHits, 33.825, 0.25, "A8: U-A cross-chunk wedge strike " + strikeIdx);
                            }
                            if (strikeIdx == 1 || strikeIdx == 3) {
                                int expectedChargedHits = strikeIdx == 1 ? 1 : 2;
                                arena.assertPulseHit(a8ChargedTracker, a8, a8Center, 20.0, "g1_tianxing_ua",
                                        t, expectedChargedHits, 33.825, 0.25, "A8: U-A cross-chunk charged hero strike " + strikeIdx);
                            }
                        }
                        if (t == 12) {
                            h.assertTrue(ThunderCircuit.wedgeCount(a8) == 2, "A8: U-A strike 1 plants center wedge (total 2)");
                        }
                        if (t == 56) {
                            rootOnly.setPos(a8Center.add(2, 0, 0));
                            firstStun.setPos(a8Center.add(-2, 0, 0));
                            ThunderCircuit.addCharged(AbilityRuntime.context(a8, FirstGroupSkills.node("tianxing", 6)), firstStun, 2);
                        }
                        if (t == 59) {
                            h.assertTrue(PlayerDataProvider.get(rootOnly).getBuff("g1_root") == 16
                                    && PlayerDataProvider.get(rootOnly).getBuff("g1_stun") == 0, "Sixth hit alone roots without stun");
                            h.assertTrue(PlayerDataProvider.get(firstStun).getBuff("g1_stun") == 17
                                    && PlayerDataProvider.get(firstStun).getBuff("g1_root") == 16, "Third stack adds separate paralysis");
                            h.assertTrue(((RecordingConnection)a8Main.connection).marks.get(a8Main.getId()) == 4,
                                    "Repeat paralysis shows slow during immunity");
                        }
                        if (t == 66) {
                            var bolts = storm.stream().filter(p -> p.owner() == a8.getId() && p.variant() == 6 && p.kind() == PILLAR).toList();
                            var main = bolts.stream().filter(p -> p.radius() == 5.5f).toList();
                            h.assertTrue(main.size() == 6 && bolts.size() == 11, "Six main, three wedge and two charged bolts");
                            h.assertTrue(ThunderCircuit.activeWedges(a8).stream().anyMatch(w -> w.pos().distanceTo(main.getFirst().from()) < .15),
                                    "First strike plants at the actual impact center");
                            h.assertTrue(sounds.stream().filter(sound -> sound.getPosition().distanceTo(main.getFirst().from()) < .2
                                    && sound.getSound().value() == com.myriad.registry.ModSounds.TIANXING_HIT.get()).count() == 6,
                                    "One contact sound per damaging strike even with several victims");
                            var rings = storm.stream().filter(p -> p.owner() == a8.getId() && p.variant() == 6
                                    && p.kind() == SEAL && !p.personal()).toList();
                            h.assertTrue(rings.size() == 3 && rings.getFirst().life() == 8
                                    && rings.getFirst().started() + 8 == main.getFirst().started()
                                    && rings.get(1).started() == main.getFirst().started() && rings.get(1).life() == 50
                                    && rings.getLast().started() == main.getLast().started(), "Warning, live rim, collapse do not overlap");
                            for (boolean low : List.of(false, true)) {
                                var end = rings.getLast();
                                h.assertTrue(ThunderVfxGeometry.retires(end, rings.get(1))
                                        && !ThunderVfxGeometry.retires(end, main.getLast()),
                                        "Final collapse displaces the field even if the last frame is still queued");
                                h.assertTrue(build(end, 0, low).stream().anyMatch(q -> q.a().distanceTo(end.from()) > 5.4)
                                        && build(end, 6, low).stream().allMatch(q -> q.a().distanceTo(end.from()) < 3)
                                        && !build(end, 6, low).isEmpty(), "Final rim contracts after the last hit");
                            }
                            h.assertTrue(sounds.stream().anyMatch(sound -> sound.getPosition().distanceTo(main.getLast().from()) < .2
                                    && sound.getSound().value() == com.myriad.registry.ModSounds.TIANXING_JUDGMENT.get()
                                    && sound.getOriginalPitch() < .9f), "Low thunder at final strike");
                            for (int i = 0; i < 6; i++) {
                                var strike = main.get(i);
                                h.assertTrue(strike.started() == main.getFirst().started() + i * 10
                                        && strike.from().equals(main.getFirst().from()), "Fixed main strike " + i);
                                var remote = bolts.stream().filter(p -> p.started() == strike.started() && p != strike).toList();
                                h.assertTrue(remote.size() == (i == 0 || i == 2 ? 2 : i == 5 ? 1 : 0), "Resonance cadence");
                                for (var bolt : remote) {
                                    h.assertTrue(bolt.radius() == 3.5f && bolt.from().distanceTo(a8Center.add(0,0,12)) < .1
                                            || bolt.radius() < 1 && bolt.from().distanceTo(a8ChargedHero.position()) < .1,
                                            "Wedge marks 3.5 blocks and charged bolt marks only its victim");
                                    for (boolean low : List.of(false,true))
                                        h.assertTrue(build(bolt, 1, low).stream().noneMatch(q -> q.a().y() > bolt.from().y()+3
                                                && q.a().subtract(bolt.from()).horizontalDistance() > 1), "No satellite pillars on remote bolt");
                                }
                            }
                            // Lv4 Tianxing innate S=66: strike=61.5, sub=33.825, paralysis=69.8
                            // a8Main inside 5.5b ring: 6*61.5 + 2*69.8 = 508.6
                            near(h, HP - a8Main.getHealth(), 508.6, "A8: U-A 6 strikes + 2 Paralysis on center target");
                            // a8WedgeEnemy at distant wedge (12b away): 3*33.825 + 69.8 = 171.275
                            near(h, HP - a8WedgeEnemy.getHealth(), 171.275, "A8: U-A strikes 1/3/6 trigger 55% resonance bolts on distant wedge");
                            // a8ChargedHero (12b away, started at 1 Charged): strike 1 (+1->2), strike 3 (+1->3 Paralysis -> 0) = 2*33.825 + 69.8 = 137.45
                            near(h, HP - a8ChargedHero.getHealth(), 137.45, "A8: U-A strikes 1/3 trigger 55% resonance bolts on distant charged hero");
                            near(h, HP - a8UnchargedHero.getHealth(), 0.0, "A8: U-A does NOT resonance-strike distant uncharged hero");
                        }
                        // Post-60t TTL check: cast U-A again at t=90 and verify 17.5b cross-chunk remote wedge target still lands every resonance strike.
                        if (t == 90) {
                            h.assertTrue(arena.renewCount() >= 4, "A8 post-TTL check requires active ticket renewal; renewCount=" + arena.renewCount());
                            for (var w : List.copyOf(ThunderCircuit.activeWedges(a8))) {
                                ThunderCircuit.consumeWedge(a8, w.id());
                            }
                            PlayerDataProvider.get(a8).setCooldown("g1_tianxing_ua", 0);
                            PlayerDataProvider.get(a8).setMana(700);
                            a8LateWedgeEnemy.setHealth(HP);
                            ThunderCircuit.plantWedgeAt(a8, a8Center.add(0, 0, 16.0));
                            a8.setYRot(0);
                            a8.setXRot(22);
                            BehaviorAssertions.castAndConfirm(h, a8, CharacterType.SLOT_R, "tianxing", true,
                                    "A8: post-TTL U-A recast for distant cross-chunk target");
                        }
                        if (t == 98 || t == 118 || t == 148) {
                            int expectedLateHits = t == 98 ? 1 : t == 118 ? 2 : 3;
                            arena.assertChunksReady("A8 post-TTL remote strike t=" + t, a8.position(), a8LateWedgeEnemy.position());
                            arena.assertPulseHit(a8LateTracker, a8, a8Center.add(0, 0, 16.0), 3.5, "g1_tianxing_ua",
                                    t, expectedLateHits, 33.825, 0.25,
                                    "A8: post-60t TTL cross-chunk remote wedge strike #" + expectedLateHits);
                        }

                        // --- Arena 9: U-B 120-deg Fan + 16b Charged & Wedge Detonation ---
                        if (t == 1) {
                            a9.setYRot(-90);
                            SkillSystem.cast(a9, CharacterType.SLOT_R);
                            SkillSystem.cast(stopped, CharacterType.SLOT_R);
                            com.myriad.character.ability.ActionTime.apply(slowed.getUUID(), slowed.getUUID(),
                                    "slow-judgment", .5, slowed.level().getGameTime() + 40);
                            SkillSystem.cast(slowed, CharacterType.SLOT_R);
                        }
                        if (t == 30) {
                            stopped.setHealth(0);
                        }
                        if (t == 31) {
                            h.assertTrue(ThunderCircuit.wedgeCount(stopped) == 0 && ThunderCircuit.charged(stopped, spared) == 0,
                                    "Death removes both wedges and enemy stacks");
                            stopped.setHealth(HP);
                        }
                        if (t == 33) {
                            ThunderCircuit.plantWedgeAt(stopped, spared.position());
                            ThunderCircuit.addCharged(AbilityRuntime.context(stopped, ubSkill), spared, 1);
                            PlayerDataProvider.get(stopped).setCharacterId("rivet");
                        }
                        if (t == 35) {
                            PlayerDataProvider.get(stopped).setCharacterId("tianxing");
                        }
                        if (t == 36) {
                            h.assertTrue(ThunderCircuit.wedgeCount(stopped) == 0 && ThunderCircuit.charged(stopped, spared) == 0,
                                    "Re-selecting Tianxing starts a new circuit");
                            var step = origins[11].add(1, 0, 6);
                            arena.setBlock(BlockPos.containing(step), Blocks.STONE_SLAB.defaultBlockState());
                            for (double height : new double[]{0, .5}) {
                                var wedge = ThunderCircuit.plantWedgeAt(stopped, step.add(0, height, 0));
                                h.assertTrue(wedge != null && wedge.pos().distanceTo(step.add(0, .55, 0)) < .001,
                                        "Lower slab surface from height " + height + ": " + wedge);
                            }
                        }
                        if (t == 17) {
                            h.assertTrue(AbilityRuntime.channeling(slowed), "Half-speed Judgment is still winding after 16 ticks");
                            PlayerDataProvider.get(slowed).setBuff("g1_stun", 20);
                        }
                        if (t == 19) {
                            var hand = ((RecordingConnection)slowed.connection).gestures;
                            h.assertTrue(hand.size() == 2 && hand.getFirst().action() == ThunderSkillViewPayload.JUDGMENT_READY
                                    && hand.getLast().action() == ThunderSkillViewPayload.CANCEL
                                    && hand.getFirst().token() == hand.getLast().token(),
                                    "Late interruption of a slowed Judgment cancels the original hand cue");
                        }
                        if (t == 6) {
                            a9.setYRot(0);
                            PlayerDataProvider.get(stopped).setBuff("g1_stun", 20);
                        }
                        if (t == 7) {
                            var frames = cancelledFan.stream().filter(p -> p.owner() == stopped.getId() && p.variant() == 7).toList();
                            h.assertTrue(frames.stream().anyMatch(p -> p.kind() == CHARGE)
                                    && frames.getLast().kind() == CANCEL && frames.getLast().started() == stopped.level().getGameTime(),
                                    "Interrupt immediately clears Judgment warning");
                        }
                        if (t == 16) {
                            h.assertTrue(ThunderCircuit.wedgeCount(stopped) == 1 && ThunderCircuit.charged(stopped, spared) == 2
                                    && spared.getHealth() == HP && cancelledFan.stream().noneMatch(p -> p.owner() == stopped.getId()
                                    && p.variant() == 7 && p.kind() != CHARGE && p.kind() != CANCEL)
                                    && sounds.stream().noneMatch(sound -> sound.getPosition().distanceTo(stopped.position()) < 1
                                    && sound.getSound().value() == com.myriad.registry.ModSounds.TIANXING_JUDGMENT.get()),
                                    "Interrupted verdict preserves wedge and stacks without impact or sound");
                            var aim = verdict.stream().filter(p -> p.owner() == a9.getId() && p.kind() == CHARGE).toList();
                            h.assertTrue(aim.size() == 12 && aim.getFirst().to().x > aim.getFirst().from().x + .99
                                    && aim.getLast().to().z > aim.getLast().from().z + .99
                                    && aim.stream().allMatch(p -> p.radius() == 8 && p.angle() == 120 && p.life() <= 3),
                                    "One rotating fan per action tick, no stale headings");
                        }
                        if (t == 14) {
                            near(h, HP - a9UnchargedFan.getHealth(), a9BaseSector, "A9: U-B uncharged fan target takes base sector damage");
                            h.assertTrue(PlayerDataProvider.get(a9UnchargedFan).getBuff("g1_stun") >= 15, "A9: U-B uncharged fan stun is 16t");
                            near(h, HP - a9ChargedFan.getHealth(), a9BaseSector * 1.36, "A9: U-B 2-Charged fan target takes +36% damage");
                            h.assertTrue(PlayerDataProvider.get(a9ChargedFan).getBuff("g1_stun") >= 21, "A9: U-B Charged fan stun extends 16->22t");
                            h.assertTrue(ThunderCircuit.charged(a9, a9ChargedFan) == 0, "A9: U-B consumes Charged on fan target");
                            near(h, HP - overlap.getHealth(), (a9BaseSector + a9BaseBurst) * 1.18,
                                    "Overlap reuses one stack for sector and wedge, no third detonation");
                            h.assertTrue(ThunderCircuit.charged(a9, overlap) == 0 && PlayerDataProvider.get(overlap).getBuff("g1_stun") >= 21
                                    && PlayerDataProvider.get(a9WedgeVictim).getBuff("g1_stun") == 0
                                    && PlayerDataProvider.get(a9FarCharged).getBuff("g1_stun") == 0, "Only sector stuns");
                            var impacts = verdict.stream().filter(p -> p.owner() == a9.getId() && p.variant() == 7
                                    && (p.kind() == ARC || p.kind() == BURST || p.kind() == PILLAR)).toList();
                            h.assertTrue(impacts.size() == 3 && impacts.getFirst().kind() == ARC && impacts.getFirst().angle() == 120
                                    && impacts.getFirst().radius() == 8 && impacts.get(1).kind() == BURST
                                    && impacts.get(1).to().distanceTo(origins[9].add(0,0,12)) < .1
                                    && impacts.getLast().kind() == PILLAR && impacts.getLast().from().distanceTo(a9FarCharged.position()) < .1,
                                    "Sector, one wedge explosion and one isolated charged strike");
                            for (boolean low : List.of(false, true)) {
                                var explosion = impacts.get(1);
                                h.assertTrue(build(explosion, 0, low).stream().anyMatch(q ->
                                        Math.abs(q.a().distanceTo(explosion.to()) - 4.5) < .15), "Wedge rim visible at impact");
                            }
                            h.assertTrue(sounds.stream().anyMatch(sound -> sound.getPosition().distanceTo(origins[9]) < .1
                                    && sound.getSound().value() == com.myriad.registry.ModSounds.TIANXING_HIT.get()), "Confirmed verdict contact");
                            near(h, HP - a9WedgeVictim.getHealth(), a9BaseBurst, "A9: U-B detonates 12b wedge for 4.5b magic aftershock");
                            near(h, HP - a9FarCharged.getHealth(), a9BaseBurst * 1.18, "A9: U-B detonates 12b charged enemy for +18% magic");
                            h.assertTrue(ThunderCircuit.charged(a9, a9FarCharged) == 0, "A9: U-B consumes Charged on distant enemy");
                            h.assertTrue(ThunderCircuit.wedgeCount(a9) == 0, "A9: U-B consumes all detonated wedges");
                        }

                        if (t == FINISH_TICK) {
                            h.assertTrue(arena.renewCount() >= 9,
                                    "Tianxing 180t suite periodically renews chunk tickets past 60t TTL; renewCount=" + arena.renewCount());
                            arena.succeed("[MYRIAD-TIANXING-CIRCUIT] PASS: all 12 High-Voltage Circuit arenas verified");
                        }
                });
            }
        } catch (Throwable failure) {
            arena.failFirst(failure);
            throw failure;
        }
    }

    private static void verifySwordTip(GameTestHelper h) {
        var motion = new ThunderSkillMotion();
        motion.accept(new ThunderSkillViewPayload(ThunderSkillViewPayload.GROUND, 14, 100, 1), 100, 0, ThunderSwordMotion.IDLE);
        for (boolean left : new boolean[]{false, true}) {
            var frame = motion.sample(101);
            var point = ThunderSkillRig.sword(frame, left).transformPosition(new org.joml.Vector3f(0, 1.40625f, 0));
            Vec3 tip = new Vec3(point.x, point.y, point.z);
            h.assertTrue(ThunderSkillHandVfx.camera(frame, 101, left).stream().anyMatch(q ->
                            q.a().lerp(q.d(), .5).distanceTo(tip) < .001 && q.b().y < tip.y && q.b().z < tip.z)
                            && ThunderSkillHandVfx.camera(motion.sample(104), 104, left).isEmpty(),
                    "Q starts at the mirrored blade tip, points down and forward, then detaches");
        }
    }

    private static ServerPlayer tianxing(GameTestHelper h, Vec3 at, int level, List<ServerPlayer> all) {
        ServerPlayer p = mockPlayer(h, at, Faction.GUARDIAN, all, false);
        var d = PlayerDataProvider.get(p);
        d.setCharacterId("tianxing");
        d.setLevel(level);
        FirstGroupGrowth.initialize(p, d);
        d.setMana(700);
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.COOLDOWN_REDUCTION).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HP);
        p.setHealth(HP);
        return p;
    }

    private static ServerPlayer dummy(GameTestHelper h, Vec3 at, Faction faction, List<ServerPlayer> all) {
        return mockPlayer(h, at, faction, all, true);
    }

    private static final class RecordingConnection extends ServerGamePacketListenerImpl {
        private final List<net.minecraft.network.protocol.game.ClientboundSoundPacket> sounds = new ArrayList<>();

        RecordingConnection(GameTestHelper h, Connection conn, ServerPlayer p) {
            super(h.getLevel().getServer(), conn, p, CommonListenerCookie.createInitial(p.getGameProfile(), false));
        }

        private final Map<Integer, Integer> marks = new HashMap<>();

        final List<ThunderSkillViewPayload> gestures = new ArrayList<>();
        List<AbilityVfxPayload> effects;
        List<Vec3> dust;

        @Override public void send(Packet<?> packet) {
            if (packet instanceof ClientboundCustomPayloadPacket custom
                    && custom.payload() instanceof ThunderSkillViewPayload gesture) gestures.add(gesture);
            if (dust != null && packet instanceof net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket fx)
                dust.add(new Vec3(fx.x(), fx.y(), fx.z()));
            if (effects != null && packet instanceof ClientboundCustomPayloadPacket custom
                    && custom.payload() instanceof AbilityVfxPayload effect) effects.add(effect);
            if (packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket wrapped
                    && wrapped.payload() instanceof com.myriad.network.payload.AbilityVfxPayload v
                    && v.theme() == 1 && v.variant() == 3 && v.kind() == com.myriad.character.ability.AbilityVfxGeometry.SHIELD)
                marks.put(v.anchor(), (int)v.angle());
            if (packet instanceof net.minecraft.network.protocol.game.ClientboundSoundPacket sound) sounds.add(sound);
        }

        List<Float> rewards() {
            return sounds.stream().map(s -> s.getPitch()).filter(p -> p == 1.25f || p == 1.5f || p == .75f).toList();
        }

        long impacts() {
            return sounds.stream().filter(sound -> sound.getSound().value()
                    == com.myriad.registry.ModSounds.TIANXING_HIT.get()).count();
        }
    }

    private static ServerPlayer mockPlayer(GameTestHelper h, Vec3 at, Faction faction, List<ServerPlayer> all, boolean add) {
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        p.connection = new RecordingConnection(h, conn, p);
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setNoGravity(true);
        p.setOnGround(true);
        p.setPos(at);
        p.setYRot(0);
        p.setXRot(0);
        var d = PlayerDataProvider.get(p);
        d.setFaction(faction);
        d.setModMaxHealth(HP);
        d.setModHealthInitialized(true);
        p.getAttribute(Attributes.MAX_HEALTH).setBaseValue(HP);
        p.setHealth(HP);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.TENACITY).setBaseValue(0);
        if (add) h.getLevel().addNewPlayer(p);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        all.add(p);
        return p;
    }

    private static void learn(ServerPlayer p, int nodeIndex) {
        var skill = FirstGroupSkills.node("tianxing", nodeIndex);
        PlayerDataProvider.get(p).setSkillLevel(skill.getId(), 1);
    }

    private static void near(GameTestHelper h, double actual, double expected, String msg) {
        h.assertTrue(Math.abs(actual - expected) < 0.08, msg + " actual=" + actual + " expected=" + expected);
    }
}
