package com.myriad.game.hero.casters;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.GameTestSounds;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModSounds;
import io.netty.channel.embedded.EmbeddedChannel;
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
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 玄阵·墨尘精修全场景验收（#262）：
 * 覆盖音画事件绑定、P-A/P-B 正反例与双圈标记、W 地形与双向门对、Q/E-A 穿门折射边界与防泄密、
 * E-B 宽窄边与远近锚点、R-A 五区重叠与打断、R-B 束缚先解与残阵后退，以及缓时/风墙异常。
 */
public final class XuanchenAcceptanceChecks {
    private static final int WARMUP = 8;
    private static final int TOTAL_TICKS = 240;

    private record SoundRec(long tick, SoundEvent sound, Vec3 pos, float volume, float pitch) {}
    private record VfxRec(long tick, AbilityVfxPayload payload) {}

    private final GameTestHelper h;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final Map<UUID, List<SoundRec>> sounds = new HashMap<>();
    private final List<SoundRec> worldSounds = new ArrayList<>();
    private final java.util.function.Consumer<GameTestSounds.PlayedSound> soundListener;
    private final Map<UUID, List<VfxRec>> vfx = new HashMap<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final com.google.gson.JsonElement savedGame = GameManager.snapshot();
    private final boolean mod = ModState.isEnabled();
    private final boolean training = TrainingMode.isEnabled();
    private final boolean naturalRegen;
    private Map<UUID, Faction> seats;
    private boolean done;

    private XuanchenAcceptanceChecks(GameTestHelper h) {
        this.h = h;
        this.naturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
        this.soundListener = ev -> {
            if (ev.getLevel() == h.getLevel()) {
                worldSounds.add(new SoundRec(h.getLevel().getGameTime(), ev.getSound().value(),
                        ev.getPosition(), ev.getOriginalVolume(), ev.getOriginalPitch()));
            }
        };
    }

    public static void run(GameTestHelper h) {
        new XuanchenAcceptanceChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());
        GameTestSounds.addListener(soundListener);
        try {
            GameManager.create();
            var manager = GameManager.get();
            manager.setServer(h.getLevel().getServer());
            var phase = GameManager.class.getDeclaredField("phase");
            phase.setAccessible(true);
            phase.set(manager, GameManager.Phase.PLAYING);
            var factions = GameManager.class.getDeclaredField("factions");
            factions.setAccessible(true);
            @SuppressWarnings("unchecked")
            var playingSeats = (Map<UUID, Faction>) factions.get(manager);
            seats = playingSeats;

            var lane0 = new AudioAndPassiveLane(0);
            var lane1 = new PortalTerrainLane(1);
            var lane2 = new RefractionEdgeLane(2);
            var lane3 = new VolleyAndProtectLane(3);
            var lane4 = new UltAndTimeLane(4);
            var lane5 = new BuildMatrixLane(5);

            for (int delay = 1; delay <= WARMUP + TOTAL_TICKS; delay++) {
                int tick = delay - WARMUP;
                h.runAfterDelay(delay, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer p : players) {
                            p.doTick();
                            PlayerDataProvider.onPlayerTick(p);
                            MagicBullet.tickBullets(p, PlayerDataProvider.get(p));
                        }
                        if (tick < 0) return;
                        lane0.step(tick);
                        lane1.step(tick);
                        lane2.step(tick);
                        lane3.step(tick);
                        lane4.step(tick);
                        lane5.step(tick);
                        if (tick == TOTAL_TICKS) {
                            done = true;
                            cleanup();
                            h.succeed();
                        }
                    } catch (RuntimeException | Error failure) {
                        if (!done) cleanup();
                        done = true;
                        throw failure;
                    }
                });
            }
        } catch (ReflectiveOperationException failure) {
            cleanup();
            throw new IllegalStateException(failure);
        } catch (RuntimeException | Error failure) {
            cleanup();
            throw failure;
        }
    }

    /** Lane 0: 普攻纸响无出门声、P-A 视线/回落自身/单次缩冷却/门源传递、P-B 单双圈/同技不重响/升级/到期不散墨/逐目标冷却。 */
    private final class AudioAndPassiveLane {
        final Vec3 origin;
        final ServerPlayer paCaster, pbCaster, allyBlocked, allyVisible, enemyA, enemyB;
        int paCdBeforeMulti;
        float enemyBHpBefore;

        AudioAndPassiveLane(int lane) {
            origin = ground(lane, 26);
            paCaster = player("xuanchen", Faction.GUARDIAN, origin);
            pbCaster = player("xuanchen", Faction.GUARDIAN, origin.add(0, 0, 14));
            allyBlocked = player("luoxia", Faction.GUARDIAN, origin.add(4, 0, 0));
            allyBlocked.setHealth(allyBlocked.getMaxHealth() - 300); // lowest HP, but behind wall!
            allyVisible = player("luoxia", Faction.GUARDIAN, origin.add(-4, 0, 0));
            allyVisible.setHealth(allyVisible.getMaxHealth() - 80);
            enemyA = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 20));
            enemyB = player("tianxing", Faction.DESTRUCTION, origin.add(6, 0, 20));
            for (var e : List.of(enemyA, enemyB)) e.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);

            // Solid wall between paCaster (0,0,0) and allyBlocked (4,0,0)
            for (int z = -2; z <= 2; z++) {
                for (int y = 0; y <= 2; y++) {
                    setBlock(BlockPos.containing(origin.x + 2, origin.y + y, origin.z + z), Blocks.STONE.defaultBlockState());
                }
            }

            learn(paCaster, 0); learn(paCaster, 2); learn(paCaster, 3); learn(paCaster, 4);
            learn(pbCaster, 1); learn(pbCaster, 2); learn(pbCaster, 3); learn(pbCaster, 4);
        }

        void step(int t) {
            if (t == 0) {
                clearRecs(paCaster);
                clearRecs(pbCaster);
                // 1) Basic attack: must emit BOOK_PAGE_TURN, NEVER TRIDENT_THROW or AMETHYST_BLOCK_RESONATE
                aim(pbCaster, enemyA.getBoundingBox().getCenter());
                PlayerDataProvider.onRightClickItem(pbCaster, pbCaster.getMainHandItem());
            }
            if (t == 6) {
                var nearBasic = worldSounds.stream()
                        .filter(r -> r.pos().distanceTo(pbCaster.position()) < 10.0)
                        .toList();
                h.assertTrue(nearBasic.stream().anyMatch(r -> r.sound() == SoundEvents.BOOK_PAGE_TURN),
                        "Basic attack emits paper sound (BOOK_PAGE_TURN)");
                h.assertTrue(nearBasic.stream().noneMatch(r -> r.sound() == SoundEvents.TRIDENT_THROW.value()
                                || r.sound() == SoundEvents.AMETHYST_BLOCK_RESONATE)
                                && sounds(pbCaster).stream().noneMatch(r -> r.sound() == SoundEvents.TRIDENT_THROW.value()
                                || r.sound() == SoundEvents.AMETHYST_BLOCK_RESONATE),
                        "Direct basic attack never emits portal entry/exit audio");
                // 2) Direct Q from paCaster triggers P-A -> skips wall-blocked allyBlocked, shields allyVisible!
                clearRecs(paCaster);
                castAim(paCaster, 2, origin.add(0, 1, 8));
            }
            if (t == 8) {
                h.assertTrue(ModShieldSystem.value(allyBlocked) == 0f,
                        "P-A skips lower-HP ally occluded behind a solid wall");
                h.assertTrue(ModShieldSystem.value(allyVisible) > 70f,
                        "P-A shields visible ally instead of wall-occluded ally");
                var s = sounds(paCaster);
                h.assertTrue(s.stream().anyMatch(r -> r.sound() == SoundEvents.BOOK_PAGE_TURN),
                        "Direct Q emits paper sound");
                h.assertTrue(s.stream().noneMatch(r -> r.sound() == SoundEvents.TRIDENT_THROW.value()),
                        "Direct Q never emits portal exit whoosh");
            }
            if (t == 15) {
                // 3) P-B direct Q on enemyA -> ordinary single-ring seal (angle=1)
                clearRecs(pbCaster);
                castAim(pbCaster, 2, enemyA.getBoundingBox().getCenter());
            }
            if (t == 20) {
                // Also direct E-A on enemyB -> 3 bolts must only emit ONE mark sound, never repeat per bolt!
                castAim(pbCaster, 4, enemyB.getBoundingBox().getCenter());
            }
            if (t == 42) {
                var sealA = vfx(pbCaster).stream()
                        .filter(r -> r.payload().theme() == 3 && r.payload().variant() == 1
                                && r.payload().kind() == AbilityVfxGeometry.SEAL && r.payload().anchor() == enemyA.getId())
                        .toList();
                h.assertTrue(!sealA.isEmpty() && sealA.stream().allMatch(r -> r.payload().angle() == 1f),
                        "Direct Q leaves ordinary single-ring P-B seal (angle=1)");
                long markSoundsNearB = sounds(pbCaster).stream()
                        .filter(r -> r.sound() == SoundEvents.BOOK_PAGE_TURN
                                && r.pos().distanceTo(enemyB.position().add(0, 0.9, 0)) < 1.5)
                        .count();
                h.assertTrue(markSoundsNearB == 1,
                        "3-bolt E-A on unmarked target emits exactly 1 P-B seal sound, not 3 (got " + markSoundsNearB + ")");
                // Deploy W for pbCaster at (0,0,14) -> (0,0,17), then portaled Q upgrades ordinary seal on enemyA to empowered (angle=2)!
                pbCaster.setPos(origin.x, origin.y, origin.z + 14);
                castPoint(pbCaster, 3, origin.add(0, 0, 17));
            }
            if (t == 48) {
                clearRecs(pbCaster);
                pbCaster.setPos(origin.x, origin.y, origin.z + 11.5);
                PlayerDataProvider.get(pbCaster).setCooldown("g1_xuanchen_n1", 0);
                castAim(pbCaster, 2, origin.add(0, 1, 14));
            }
            if (t == 58) {
                var empSealA = vfx(pbCaster).stream()
                        .filter(r -> r.payload().theme() == 3 && r.payload().variant() == 1
                                && r.payload().kind() == AbilityVfxGeometry.SEAL
                                && r.payload().anchor() == enemyA.getId() && r.payload().angle() == 2f)
                        .toList();
                h.assertTrue(!empSealA.isEmpty(),
                        "Same-skill portaled Q upgrades ordinary seal to empowered double-ring (angle=2)");
                h.assertTrue(sounds(pbCaster).stream().anyMatch(r -> r.sound() == SoundEvents.AMETHYST_BLOCK_RESONATE && r.pitch() < 0.7f)
                                && sounds(pbCaster).stream().anyMatch(r -> r.sound() == SoundEvents.TRIDENT_THROW.value() && r.pitch() > 1.3f),
                        "Portaled Q emits low entry tone and crisp exit whoosh");
                // Basic attack now detonates empowered seal on enemyA -> emits BURST + CANCEL!
                clearRecs(pbCaster);
                PlayerDataProvider.get(pbCaster).setCooldown("g1_xuanchen_n2", 180);
                pbCaster.setPos(origin.x, origin.y, origin.z + 17);
                aim(pbCaster, enemyA.getBoundingBox().getCenter());
                PlayerDataProvider.onRightClickItem(pbCaster, pbCaster.getMainHandItem());
            }
            if (t == 68) {
                h.assertTrue(vfx(pbCaster).stream().anyMatch(r -> r.payload().variant() == 1
                                && r.payload().kind() == AbilityVfxGeometry.BURST),
                        "Detonating empowered seal via basic attack scatters ink burst");
                h.assertTrue(PlayerDataProvider.get(pbCaster).getCooldown("g1_xuanchen_n2") > 155,
                        "Basic detonation of empowered seal does NOT refund W cooldown");
                // Meanwhile check enemyB's ordinary seal expires naturally by t=120 with ZERO P-B burst!
                clearRecs(pbCaster);
            }
            if (t == 125) {
                h.assertTrue(vfx(pbCaster).stream().noneMatch(r -> r.payload().variant() == 1
                                && r.payload().kind() == AbilityVfxGeometry.BURST),
                        "Natural expiry of P-B seal produces zero ink burst");
                // Multi-target independence: deploy W, mark enemyB with direct Q, then detonate via portaled E-A!
                PlayerDataProvider.get(pbCaster).setCooldown("g1_xuanchen_n2", 0);
                pbCaster.setPos(origin.x + 6, origin.y, origin.z + 14);
                castPoint(pbCaster, 3, origin.add(6, 0, 17));
            }
            if (t == 131) {
                PlayerDataProvider.get(pbCaster).setCooldown("g1_xuanchen_n1", 0);
                castAim(pbCaster, 2, enemyB.getBoundingBox().getCenter());
            }
            if (t == 141) {
                pbCaster.setPos(origin.x + 6, origin.y, origin.z + 11.5);
                PlayerDataProvider.get(pbCaster).setCooldown("g1_xuanchen_n2", 180);
                PlayerDataProvider.get(pbCaster).setCooldown("g1_xuanchen_ma", 0);
                enemyBHpBefore = enemyB.getHealth();
                castAim(pbCaster, 4, origin.add(6, 1, 14));
            }
            if (t == 165) {
                h.assertTrue(enemyBHpBefore - enemyB.getHealth() > 260f,
                        "Portaled E-A detonates enemyB seal with +25% bonus independently of enemyA ICD");
                h.assertTrue(PlayerDataProvider.get(pbCaster).getCooldown("g1_xuanchen_n2") <= 125,
                        "Portaled detonation on enemyB refunds 2s (40t) of W cooldown");
            }
            // 4) P-A self-fallback (no allies nearby) and single ICD reduction per cast on 3-bolt portaled E-A
            if (t == 208) {
                allyVisible.setPos(origin.x + 13, origin.y, origin.z - 9);
                allyBlocked.setPos(origin.x + 13, origin.y, origin.z - 8);
                pbCaster.setPos(origin.x + 13, origin.y, origin.z + 24);
                ModShieldSystem.clearFor(paCaster);
                paCaster.setPos(origin.x, origin.y, origin.z);
                PlayerDataProvider.get(paCaster).setCooldown("g1_xuanchen_n2", 0);
                castPoint(paCaster, 3, origin.add(0, 0, 10));
            }
            if (t == 214) {
                h.assertTrue(ModShieldSystem.value(paCaster) > 70f,
                        "P-A falls back to shielding self when no visible ally is in range");
                paCdBeforeMulti = PlayerDataProvider.get(paCaster).getBuff("g1_xuanchen_pa_cd");
                paCaster.setPos(origin.x, origin.y, origin.z - 2.5);
                enemyA.setPos(origin.x, origin.y, origin.z + 13);
                PlayerDataProvider.get(paCaster).setCooldown("g1_xuanchen_ma", 0);
                castAim(paCaster, 4, origin.add(0, 1, 0));
            }
            if (t == 236) {
                int paCdAfter = PlayerDataProvider.get(paCaster).getBuff("g1_xuanchen_pa_cd");
                int elapsed = 22;
                int totalDrop = paCdBeforeMulti - paCdAfter;
                // Must drop by ~elapsed + 60 (1 reduction), NOT elapsed + 180 (3 reductions)!
                h.assertTrue(totalDrop >= elapsed + 55 && totalDrop <= elapsed + 70,
                        "3-bolt portaled E-A reduces P-A ICD once (-60t) per cast, totalDrop=" + totalDrop);
            }
        }
    }

    /** Lane 1: W 半砖/低顶/水格合法性、门缘距离、双友军反向穿门、重布门清复用冷却、墙体阻隔门间连线防泄密。 */
    private final class PortalTerrainLane {
        final Vec3 origin;
        final ServerPlayer caster, allyA, allyB, observer;

        PortalTerrainLane(int lane) {
            origin = ground(lane, 24);
            caster = player("xuanchen", Faction.GUARDIAN, origin);
            allyA = player("luoxia", Faction.GUARDIAN, origin.add(0, 0, 2));
            allyB = player("tianxing", Faction.GUARDIAN, origin.add(0, 0, 10));
            observer = player("tianxing", Faction.DESTRUCTION, origin.add(5, 0, 5));
            learn(caster, 3); // W

            // Half-slab at (3, 0, 6)
            setBlock(BlockPos.containing(origin.x + 3, origin.y, origin.z + 6),
                    Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
            // Low ceiling at (-3, 1, 6) — only 1 block air gap above ground!
            setBlock(BlockPos.containing(origin.x - 3, origin.y + 1, origin.z + 6), Blocks.STONE.defaultBlockState());
            // Water pool at (0, -1, 14)
            setBlock(BlockPos.containing(origin.x, origin.y - 1, origin.z + 14), Blocks.WATER.defaultBlockState());
        }

        void step(int t) {
            if (t == 0) {
                // 1) Low ceiling must reject without spending mana/CD
                float mana0 = PlayerDataProvider.get(caster).getMana();
                castPoint(caster, 3, origin.add(-3, 0.05, 6));
                h.assertTrue(!InkPortals.hasActivePortal(caster) && PlayerDataProvider.get(caster).getMana() == mana0,
                        "W rejects low-ceiling point without spending mana");
                AbilityRuntime.cancel(caster);
                // 2) Water spot must reject
                castPoint(caster, 3, origin.add(0, 0, 14));
                h.assertTrue(!InkPortals.hasActivePortal(caster) && PlayerDataProvider.get(caster).getMana() == mana0,
                        "W rejects fluid/non-solid landing point");
                AbilityRuntime.cancel(caster);
                // 3) Half-slab is legal standing spot!
                castPoint(caster, 3, origin.add(3, 0.5, 6));
                h.assertTrue(InkPortals.hasActivePortal(caster), "W accepts legal bottom half-slab standing point");
            }
            if (t == 10) {
                // Deploy clean pair (0,0,0) <-> (0,0,10) for rim & opposite-direction dual-ally crossing
                PlayerDataProvider.get(caster).setCooldown("g1_xuanchen_n2", 0);
                castPoint(caster, 3, origin.add(0, 0, 10));
                // Rim check: allyA at 1.65 blocks (outside 1.5 radius) must NOT teleport
                allyA.setPos(origin.x, origin.y, origin.z + 1.65);
                allyA.setShiftKeyDown(true);
            }
            if (t == 13) {
                h.assertTrue(allyA.position().distanceTo(origin.add(0, 0, 1.65)) < 0.2,
                        "Ally outside 1.5-block portal rim cannot trigger teleport");
                // Now place allyA at entry rim (1.35) and allyB at exit (0,0,10) crouching in opposite directions!
                clearRecs(caster);
                allyA.setPos(origin.x, origin.y, origin.z + 1.35);
                allyB.setPos(origin.x, origin.y, origin.z + 10.0);
                allyA.setShiftKeyDown(true);
                allyB.setShiftKeyDown(true);
            }
            if (t == 16) {
                allyA.setShiftKeyDown(false);
                allyB.setShiftKeyDown(false);
                h.assertTrue(allyA.position().distanceTo(origin.add(0, 0, 10)) < 0.8
                                && allyB.position().distanceTo(origin) < 0.8,
                        "Two allies cross simultaneously in opposite directions");
                h.assertTrue(ModShieldSystem.value(allyA) > 100f && ModShieldSystem.value(allyB) > 100f,
                        "Both opposite-direction travelers receive W shield");
                h.assertTrue(vfx(caster).stream().anyMatch(r -> r.payload().variant() == 3
                                && r.payload().kind() == AbilityVfxGeometry.BURST && r.payload().angle() == 90f)
                                && vfx(caster).stream().anyMatch(r -> r.payload().variant() == 3
                                && r.payload().kind() == AbilityVfxGeometry.BURST && r.payload().angle() == 180f),
                        "Portal travel emits both departure (90) and arrival (180) underfoot buckle cues");
            }
            if (t == 25) {
                // Redeploy W resets reuse interval so allyA can cross immediately without waiting 4s!
                PlayerDataProvider.get(caster).setCooldown("g1_xuanchen_n2", 0);
                castPoint(caster, 3, origin.add(0, 0, 10));
                allyA.setPos(origin.x, origin.y, origin.z + 10);
                allyA.setShiftKeyDown(true);
            }
            if (t == 28) {
                allyA.setShiftKeyDown(false);
                h.assertTrue(allyA.position().distanceTo(origin) < 0.8,
                        "Redeploying W clears reuse interval immediately");
            }
            if (t == 40) {
                // Build a solid wall between entry (0,0,0) and exit (0,0,10) -> portal tether must NOT leak!
                for (int x = -2; x <= 2; x++) {
                    for (int y = 0; y <= 2; y++) {
                        setBlock(BlockPos.containing(origin.x + x, origin.y + y, origin.z + 5), Blocks.STONE.defaultBlockState());
                    }
                }
                clearRecs(observer);
            }
            if (t == 55) {
                h.assertTrue(vfx(observer).stream().noneMatch(r -> r.payload().variant() == 3
                                && r.payload().kind() == AbilityVfxGeometry.TRAIL && r.payload().angle() == 43f),
                        "Wall between portals suppresses portal tether so observer cannot see through-wall link");
            }
        }
    }

    /** Lane 2: Q 反向穿门分段无跨门连线、入口前挡/出口后挡、12格±30°与遮挡吸附边缘、飞行中门消失。 */
    private final class RefractionEdgeLane {
        final Vec3 origin;
        final ServerPlayer caster, enemySnap, enemyOccluded, enemyTooFar, enemyWideAngle;
        float hpSnap, hpOcc, hpFar, hpWide;

        RefractionEdgeLane(int lane) {
            origin = ground(lane, 26);
            caster = player("xuanchen", Faction.GUARDIAN, origin);
            enemySnap = player("tianxing", Faction.DESTRUCTION, origin.add(3.2, 0, 19));
            enemyOccluded = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 15));
            enemyTooFar = player("tianxing", Faction.DESTRUCTION, origin.add(5.0, 0, 22));
            enemyWideAngle = player("tianxing", Faction.DESTRUCTION, origin.add(5.0, 0, 17));
            for (var e : List.of(enemySnap, enemyOccluded, enemyTooFar, enemyWideAngle)) {
                e.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
            }
            learn(caster, 2); // Q
            learn(caster, 3); // W
        }

        void step(int t) {
            if (t == 0) {
                // Deploy W at (0,0,0) <-> (0,0,10), then shoot INTO exit (0,0,10) from (0,0,13) -> exits at (0,0,0) heading -Z!
                castPoint(caster, 3, origin.add(0, 0, 10));
            }
            if (t == 5) {
                enemySnap.setPos(origin.x, origin.y, origin.z - 5);
                hpSnap = enemySnap.getHealth();
                caster.setPos(origin.x, origin.y, origin.z + 13);
                clearRecs(caster);
                castAim(caster, 2, origin.add(0, 1, 10));
            }
            if (t == 18) {
                h.assertTrue(hpSnap - enemySnap.getHealth() > 110f,
                        "Shooting into far portal refracts backward out of near portal with +25% damage");
                // Verify two distinct flight instances and zero single segment bridging the 10-block portal gap!
                var flights = vfx(caster).stream()
                        .filter(r -> r.payload().variant() == 2 && r.payload().kind() == AbilityVfxGeometry.FLIGHT)
                        .toList();
                long distinctInstances = flights.stream().map(r -> r.payload().instance()).distinct().count();
                boolean bridged = flights.stream().anyMatch(r -> r.payload().from().distanceTo(r.payload().to()) > 5.0);
                h.assertTrue(distinctInstances >= 2 && !bridged,
                        "Portaled Q splits into separate flight instances without drawing a cross-portal damage line");
                h.assertTrue(vfx(caster).stream().anyMatch(r -> r.payload().variant() == 2
                                && r.payload().kind() == AbilityVfxGeometry.BURST && r.payload().angle() == 90f)
                                && vfx(caster).stream().anyMatch(r -> r.payload().variant() == 2
                                && r.payload().kind() == AbilityVfxGeometry.BURST && r.payload().angle() == 180f),
                        "Portaled Q emits entry convergence (90) and exit pen-stroke fan (180)");
            }
            if (t == 26) {
                // Occluded target at (-1.5,0,15) behind solid wall at x=-3..0, z=13; visible target at (+3.2,0,19) (~20 deg, 9.5 blocks from exit (0,0,10))!
                for (int x = -3; x <= 0; x++) {
                    for (int y = 0; y <= 2; y++) {
                        setBlock(BlockPos.containing(origin.x + x, origin.y + y, origin.z + 13), Blocks.STONE.defaultBlockState());
                    }
                }
                enemyOccluded.setPos(origin.x - 1.5, origin.y, origin.z + 15);
                enemySnap.setPos(origin.x + 3.2, origin.y, origin.z + 19);
                enemyTooFar.setPos(origin.x + 5.5, origin.y, origin.z + 22.5); // >12 blocks from exit (0,0,10)
                enemyWideAngle.setPos(origin.x + 6.0, origin.y, origin.z + 17); // ~40 deg off +Z axis
                hpSnap = enemySnap.getHealth();
                hpOcc = enemyOccluded.getHealth();
                hpFar = enemyTooFar.getHealth();
                hpWide = enemyWideAngle.getHealth();
                caster.setPos(origin.x, origin.y, origin.z - 3);
                PlayerDataProvider.get(caster).setCooldown("g1_xuanchen_n1", 0);
                castAim(caster, 2, origin.add(0, 1, 0));
            }
            if (t == 42) {
                h.assertTrue(enemyOccluded.getHealth() == hpOcc, "Snap never locks onto wall-occluded target");
                h.assertTrue(hpSnap - enemySnap.getHealth() > 110f, "Snap locks onto visible target within 12 blocks & +-30 deg");
                // Now move enemySnap away (staying on solid floor); neither >12-block nor >30-deg target may be snapped!
                enemySnap.setPos(origin.x - 7, origin.y, origin.z - 8);
                PlayerDataProvider.get(caster).setCooldown("g1_xuanchen_n1", 0);
                castAim(caster, 2, origin.add(0, 1, 0));
            }
            if (t == 58) {
                h.assertTrue(enemyTooFar.getHealth() == hpFar && enemyWideAngle.getHealth() == hpWide,
                        "Targets beyond 12 blocks or outside +-30 deg cone are NOT snapped");
                // Entry wall block (入口前挡): place wall 0.9 blocks in front of entry (0,0,-1) -> Q must NOT refract through wall!
                for (int x = -1; x <= 1; x++) {
                    for (int y = 0; y <= 2; y++) {
                        setBlock(BlockPos.containing(origin.x + x, origin.y + y, origin.z - 1), Blocks.STONE.defaultBlockState());
                    }
                }
                clearRecs(caster);
                enemySnap.setPos(origin.x, origin.y, origin.z + 12);
                hpSnap = enemySnap.getHealth();
                caster.setPos(origin.x, origin.y, origin.z - 3);
                PlayerDataProvider.get(caster).setCooldown("g1_xuanchen_n1", 0);
                castAim(caster, 2, origin.add(0, 1, 0));
            }
            if (t == 72) {
                h.assertTrue(enemySnap.getHealth() == hpSnap
                                && vfx(caster).stream().noneMatch(r -> r.payload().variant() == 2
                                && r.payload().kind() == AbilityVfxGeometry.BURST && r.payload().angle() == 180f),
                        "Wall directly in front of entry portal blocks Q instead of refracting through the wall");
                // Remove entry wall, put exit wall right in front of exit (0,0,11) -> refracts then stops at exit wall!
                for (int x = -1; x <= 1; x++) {
                    for (int y = 0; y <= 2; y++) {
                        setBlock(BlockPos.containing(origin.x + x, origin.y + y, origin.z - 1), Blocks.AIR.defaultBlockState());
                        setBlock(BlockPos.containing(origin.x + x, origin.y + y, origin.z + 11), Blocks.STONE.defaultBlockState());
                    }
                }
                enemySnap.setPos(origin.x, origin.y, origin.z + 14);
                hpSnap = enemySnap.getHealth();
                PlayerDataProvider.get(caster).setCooldown("g1_xuanchen_n1", 0);
                castAim(caster, 2, origin.add(0, 1, 0));
            }
            if (t == 86) {
                h.assertTrue(enemySnap.getHealth() == hpSnap, "Wall after exit portal stops refracted Q");
            }
            if (t == 156) {
                // Mid-flight portal expiry: portal deployed at t=0 expires at t=160; fire Q from 8 blocks away at t=156 so portal vanishes mid-flight!
                for (int x = -1; x <= 1; x++) {
                    for (int y = 0; y <= 2; y++) {
                        setBlock(BlockPos.containing(origin.x + x, origin.y + y, origin.z + 11), Blocks.AIR.defaultBlockState());
                    }
                }
                clearRecs(caster);
                caster.setPos(origin.x, origin.y, origin.z - 8);
                PlayerDataProvider.get(caster).setCooldown("g1_xuanchen_n1", 0);
                castAim(caster, 2, origin.add(0, 1, 0));
            }
            if (t == 172) {
                h.assertTrue(!InkPortals.hasActivePortal(caster)
                                && vfx(caster).stream().noneMatch(r -> r.payload().variant() == 2
                                && r.payload().kind() == AbilityVfxGeometry.BURST && r.payload().angle() == 180f),
                        "Portal expiring mid-flight lets Q fly straight without refracting");
            }
        }
    }

    /** Lane 3: E-A 逐发转准星部分穿门/近爆合音/风墙消散不溅射，E-B 宽窄边、圈外/墙后友军与走动切换最远门锚点。 */
    private final class VolleyAndProtectLane {
        final Vec3 origin;
        final ServerPlayer casterEa, casterEb, allyOutside, allyWalled, enemyPortaled, enemyDirect, sulan;
        float hpPortaled, hpDirect;

        VolleyAndProtectLane(int lane) {
            origin = ground(lane, 24);
            casterEa = player("xuanchen", Faction.GUARDIAN, origin);
            casterEb = player("xuanchen", Faction.GUARDIAN, origin.add(0, 0, 0));
            allyOutside = player("luoxia", Faction.GUARDIAN, origin.add(-5, 0, 12));
            allyWalled = player("luoxia", Faction.GUARDIAN, origin.add(0, 0, 12));
            enemyPortaled = player("tianxing", Faction.DESTRUCTION, origin.add(8, 0, 10));
            enemyDirect = player("tianxing", Faction.DESTRUCTION, origin.add(-6, 0, 2));
            sulan = player("sulan", Faction.DESTRUCTION, origin.add(-8, 0, -8));
            for (var p : List.of(allyOutside, allyWalled, enemyPortaled, enemyDirect)) {
                p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
            }
            learn(casterEa, 3); // W
            learn(casterEa, 4); // E-A
            learn(casterEb, 3); // W
            learn(casterEb, 5); // E-B
            learn(sulan, 4);    // Wind wall
        }

        void step(int t) {
            if (t == 0) {
                // Deploy W at (0,0,0) <-> (8,0,2)
                castPoint(casterEa, 3, origin.add(8, 0, 2));
            }
            if (t == 5) {
                // Fire E-A with 1st shot into portal, then turn aim away before 2nd & 3rd shots!
                casterEa.setPos(origin.x, origin.y, origin.z - 2.5);
                hpPortaled = enemyPortaled.getHealth();
                hpDirect = enemyDirect.getHealth();
                castAim(casterEa, 4, origin.add(0, 1, 0));
            }
            if (t == 12) {
                // Turn aim toward enemyDirect after shot 0 fired (windup 5t -> shot 0 at t=10, shot 1 at t=14, shot 2 at t=18)
                aim(casterEa, enemyDirect.getBoundingBox().getCenter());
            }
            if (t == 32) {
                float dP = hpPortaled - enemyPortaled.getHealth();
                float dD = hpDirect - enemyDirect.getHealth();
                h.assertTrue(dP > 75f && dD > 90f,
                        "Changing aim mid-volley sends bolt 1 through portal and bolts 2-3 directly (dP=" + dP + ", dD=" + dD + ")");
                double ratio = enemyPortaled.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / enemyPortaled.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(ratio > 0.95, "Partial portaled volley (1/3) does NOT apply 3-bolt 30% slow");
                // Close-burst volume merge check: all 3 direct bolts hit stationary enemyDirect -> burst wood volumes step down!
                clearRecs(casterEa);
                PlayerDataProvider.get(casterEa).setCooldown("g1_xuanchen_ma", 0);
                castAim(casterEa, 4, enemyDirect.getBoundingBox().getCenter());
            }
            if (t == 52) {
                var burstWood = sounds(casterEa).stream()
                        .filter(r -> r.sound() == ModSounds.foley("wood")
                                && r.pos().distanceTo(enemyDirect.position()) < 2.5)
                        .toList();
                h.assertTrue(burstWood.size() >= 2 && burstWood.get(0).volume() > burstWood.get(1).volume(),
                        "Close E-A bursts attenuate/merge volume instead of stacking full loudness: " + burstWood);
                // WindWall dissolves E-A without splash!
                sulan.setPos(origin.x - 3.5, origin.y, origin.z);
                aim(sulan, casterEa.getEyePosition());
                SkillSystem.cast(sulan, 2);
                enemyDirect.setPos(origin.x - 5.5, origin.y, origin.z + 1.5);
                hpDirect = enemyDirect.getHealth();
                PlayerDataProvider.get(casterEa).setCooldown("g1_xuanchen_ma", 0);
                castAim(casterEa, 4, enemyDirect.getBoundingBox().getCenter());
            }
            if (t == 72) {
                h.assertTrue(enemyDirect.getHealth() == hpDirect,
                        "Enemy WindWall dissolves E-A bolts without triggering 1.8-block splash");
                WindWallSystem.clearFor(sulan.getUUID());
                // E-B check: deploy casterEb W at (0,0,0) <-> (8,0,2), wall between (0,0,9) and allyWalled (0,0,12).
                for (int x = -2; x <= 2; x++) {
                    for (int y = 0; y <= 2; y++) {
                        setBlock(BlockPos.containing(origin.x + x, origin.y + y, origin.z + 10.5), Blocks.STONE.defaultBlockState());
                    }
                }
                casterEb.setPos(origin.x, origin.y, origin.z);
                castPoint(casterEb, 3, origin.add(8, 0, 2));
            }
            if (t == 78) {
                // Cast E-B at (7,0,3) (closer to exit (8,0,2) -> farther portal is entry (0,0,0)!).
                clearRecs(casterEb);
                casterEb.setPos(origin.x + 5, origin.y, origin.z + 6);
                ModShieldSystem.clearFor(allyWalled);
                ModShieldSystem.clearFor(allyOutside);
                castPoint(casterEb, 5, origin.add(7, 0, 3));
            }
            if (t == 92) {
                var mainField = vfx(casterEb).stream()
                        .filter(r -> r.payload().variant() == 5 && r.payload().kind() == AbilityVfxGeometry.SEAL
                                && r.payload().angle() == 360f).findFirst();
                var mirrorField = vfx(casterEb).stream()
                        .filter(r -> r.payload().variant() == 5 && r.payload().kind() == AbilityVfxGeometry.SEAL
                                && r.payload().angle() == 358f).findFirst();
                h.assertTrue(mainField.isPresent() && mirrorField.isPresent(),
                        "E-B emits main wide field (360) and mirror narrow sub-array (358)");
                h.assertTrue(mirrorField.get().payload().from().distanceTo(origin) < 0.5,
                        "Aiming closer to exit (8,0,2) anchors mirror sub-array on farther entry (0,0,0)");
                // Check outside ally takes full 100% damage
                float hp0 = allyOutside.getHealth();
                DamageCalc.dealSkillDamage(enemyDirect, allyOutside, 100f, DamageCalc.Kind.MAGIC, 0);
                h.assertTrue(Math.abs((hp0 - allyOutside.getHealth()) - 100f) < 0.3f,
                        "Ally outside E-B main and mirror takes full 100% damage");
                // Cast E-B near walled ally at (0,0,9): allyWalled behind wall at (0,0,12) gets 0 shield & 0 DR!
                casterEb.setPos(origin.x, origin.y, origin.z + 6);
                PlayerDataProvider.get(casterEb).setCooldown("g1_xuanchen_mb", 0);
                castPoint(casterEb, 5, origin.add(0, 0, 9));
            }
            if (t == 108) {
                h.assertTrue(ModShieldSystem.value(allyWalled) == 0f,
                        "Ally occluded behind wall inside E-B radius gets no shield");
                float hp0 = allyWalled.getHealth();
                DamageCalc.dealSkillDamage(enemyDirect, allyWalled, 100f, DamageCalc.Kind.MAGIC, 0);
                h.assertTrue(Math.abs((hp0 - allyWalled.getHealth()) - 100f) < 0.3f,
                        "Ally occluded behind wall inside E-B radius gets no DR");
            }
        }
    }

    /** Lane 4: R-A 打断、五种重叠区(100/60/90/130/160%)与不触发P-B；R-B 束缚先解残阵后退；刻衡缓时影响前摇不影响门真实寿命。 */
    private final class UltAndTimeLane {
        final Vec3 origin;
        final ServerPlayer casterRa, casterRb, keheng;
        final ServerPlayer eMain, eOnePortal, eTwoPortals, eMainOne, eMainTwo, eRb;
        float hpMain, hpOne, hpTwo, hpMainOne, hpMainTwo;

        UltAndTimeLane(int lane) {
            origin = ground(lane, 26);
            casterRa = player("xuanchen", Faction.GUARDIAN, origin);
            casterRb = player("xuanchen", Faction.GUARDIAN, origin.add(0, 0, 16));
            keheng = player("keheng", Faction.DESTRUCTION, origin.add(0, 0, 22));
            // Portals for casterRa will be at (4,0,0) and (8,0,0); casterRa casts R-A at (0,0,0) (radius 6, portals radius 3.5).
            eMain = player("tianxing", Faction.DESTRUCTION, origin.add(-4, 0, 0));       // main only (100%)
            eOnePortal = player("tianxing", Faction.DESTRUCTION, origin.add(10, 0, 0));  // portal B only (60%)
            eTwoPortals = player("tianxing", Faction.DESTRUCTION, origin.add(6.5, 0, 0));// portal A + B outside main (90%)
            eMainOne = player("tianxing", Faction.DESTRUCTION, origin.add(2, 0, 0));     // main + portal A (130%)
            eMainTwo = player("tianxing", Faction.DESTRUCTION, origin.add(5.5, 0, 0));   // main + portal A + portal B (160%)
            eRb = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 20));
            for (var e : List.of(eMain, eOnePortal, eTwoPortals, eMainOne, eMainTwo, eRb)) {
                e.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
            }
            learn(casterRa, 1); learn(casterRa, 3); learn(casterRa, 6);
            learn(casterRb, 3); learn(casterRb, 4); learn(casterRb, 7);
            learn(keheng, 4);
        }

        void step(int t) {
            if (t == 0) {
                // Deploy W portals for casterRa at (4,0,0) <-> (8,0,0)
                casterRa.setPos(origin.x + 4, origin.y, origin.z);
                castPoint(casterRa, 3, origin.add(8, 0, 0));
            }
            if (t == 5) {
                // Also test R-A windup interruption first!
                casterRa.setPos(origin.x, origin.y, origin.z);
                castAim(casterRa, 6, origin.add(0, 1, 1));
            }
            if (t == 9) {
                PlayerDataProvider.get(casterRa).setBuff("g1_stun", 4);
            }
            if (t == 26) {
                h.assertTrue(!AbilityRuntime.channeling(casterRa)
                                && PlayerDataProvider.get(casterRa).getBuff("g1_xuanchen_portal") <= 136,
                        "Stunning R-A during windup cancels channel without extending portal duration");
                // Now run clean R-A cast and inspect 1st pulse across all 5 overlap zones!
                hpMain = eMain.getHealth();
                hpOne = eOnePortal.getHealth();
                hpTwo = eTwoPortals.getHealth();
                hpMainOne = eMainOne.getHealth();
                hpMainTwo = eMainTwo.getHealth();
                PlayerDataProvider.get(casterRa).setCooldown("g1_xuanchen_ua", 0);
                castAim(casterRa, 6, origin.add(0, 1, 1));
            }
            if (t == 66) {
                // Windup finishes at t=42, 1st pulse lands at t=62 (baseDmg = 45 + 0.3*87 = 71.1)
                float dMain = hpMain - eMain.getHealth();
                float dOne = hpOne - eOnePortal.getHealth();
                float dTwo = hpTwo - eTwoPortals.getHealth();
                float dMainOne = hpMainOne - eMainOne.getHealth();
                float dMainTwo = hpMainTwo - eMainTwo.getHealth();
                h.assertTrue(Math.abs(dMain - 71.1f) < 0.3f, "R-A main-only pulse = 100% (71.1, got " + dMain + ")");
                h.assertTrue(Math.abs(dOne - 42.66f) < 0.3f, "R-A single-portal pulse = 60% (42.66, got " + dOne + ")");
                h.assertTrue(Math.abs(dTwo - 63.99f) < 0.4f, "R-A dual-portal overlap = 90% (63.99, got " + dTwo + ")");
                h.assertTrue(Math.abs(dMainOne - 92.43f) < 0.4f, "R-A main+1 portal = 130% (92.43, got " + dMainOne + ")");
                h.assertTrue(Math.abs(dMainTwo - 113.76f) < 0.5f, "R-A main+2 portals = 160% (113.76, got " + dMainTwo + ")");
                h.assertTrue(PlayerDataProvider.get(casterRa).getBuff("g1_xuanchen_pb_cd") == 0,
                        "R-A indirect pulses never trigger P-B mark/detonation");
            }
            if (t == 10) {
                // R-B lifecycle: root (32t) ends BEFORE residual slow field (80t) expires!
                clearRecs(casterRb);
                castPoint(casterRb, 7, origin.add(0, 0, 20));
            }
            if (t == 60) {
                // Activated at t=23; root (32t) ended at t=55; slow field lasts until t=103!
                h.assertTrue(PlayerDataProvider.get(eRb).getBuff("g1_root") == 0,
                        "R-B root has released by t=60 (脚下束缚先解)");
                boolean bindRetired = vfx(casterRb).stream()
                        .anyMatch(r -> r.payload().variant() == 7
                                && r.payload().kind() == AbilityVfxGeometry.CANCEL && r.payload().angle() == 2f);
                h.assertTrue(bindRetired, "Underfoot bind VFX instance retires when R-B root ends");
                double slowRatio = eRb.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / eRb.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(slowRatio <= 0.67, "R-B residual slow boundary remains active after root ends, ratio=" + slowRatio);
            }
            if (t == 115) {
                double recovered = eRb.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / eRb.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(recovered >= 0.98, "R-B residual slow expires cleanly after 80t field ends (减速边界到期再退)");
            }
            if (t == 140) {
                // Keheng local time slow slows E-A windup (>5 real ticks), while W portal ticks in real time!
                casterRb.setPos(origin.x, origin.y, origin.z + 16);
                PlayerDataProvider.get(casterRb).setCooldown("g1_xuanchen_n2", 0);
                castPoint(casterRb, 3, origin.add(5, 0, 16));
                aim(keheng, casterRb.position());
                SkillSystem.cast(keheng, 2);
                AbilityRuntime.confirm(keheng);
            }
            if (t == 146) {
                PlayerDataProvider.get(casterRb).setCooldown("g1_xuanchen_ma", 0);
                castAim(casterRb, 4, eRb.getBoundingBox().getCenter());
            }
            if (t == 152) {
                // Under Keheng time slow, 5-action-tick E-A windup is still channeling after 6 real ticks!
                if (ActionTime.multiplier(casterRb.getUUID(), casterRb.level().getGameTime()) < 0.99) {
                    h.assertTrue(AbilityRuntime.channeling(casterRb),
                            "Keheng local time slow extends E-A windup beyond 5 real ticks");
                }
                int portalLeft = PlayerDataProvider.get(casterRb).getBuff("g1_xuanchen_portal");
                h.assertTrue(portalLeft <= 152, "W portal duration ticks in real time even under time slow: " + portalLeft);
            }
        }
    }

    /** Lane 5 & 6: 八构筑矩阵 (P-A/B × E-A/B × R-A/B, Q/W 固定)，每组间隔 14 格互不串扰，并输出逐套客观统计。 */
    private final class BuildMatrixLane {
        final Vec3[] base = new Vec3[8];
        final ServerPlayer[] casters = new ServerPlayer[8];
        final ServerPlayer[] enemies = new ServerPlayer[8];
        final ServerPlayer[] allies = new ServerPlayer[8];
        final float[] enemyHp0 = new float[8];
        final ServerPlayer paWalkCaster, allyByEntry;
        final Vec3 walkOrigin;

        BuildMatrixLane(int lane) {
            Vec3 rowA = groundWide(lane, 48, 22);
            Vec3 rowB = groundWide(lane + 1, 48, 26);
            for (int i = 0; i < 8; i++) {
                int pNode = (i & 4) == 0 ? 0 : 1; // P-A / P-B
                int eNode = (i & 2) == 0 ? 4 : 5; // E-A / E-B
                int rNode = (i & 1) == 0 ? 6 : 7; // R-A / R-B
                Vec3 row = i < 4 ? rowA : rowB;
                double x = (i % 4) * 14.0;
                base[i] = row.add(x, 0, 0);
                casters[i] = player("xuanchen", Faction.GUARDIAN, base[i]);
                allies[i] = player("luoxia", Faction.GUARDIAN, base[i].add(0, 0, 6));
                allies[i].setHealth(allies[i].getMaxHealth() - 120);
                enemies[i] = player("tianxing", Faction.DESTRUCTION, base[i].add(0, 0, 10));
                enemies[i].getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
                allies[i].getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
                PlayerDataProvider.get(casters[i]).setSkillPoints(6);
                learn(casters[i], pNode);
                learn(casters[i], 2); // Q
                learn(casters[i], 3); // W
                learn(casters[i], eNode);
                learn(casters[i], rNode);
            }
            walkOrigin = rowB.add(0, 0, 20);
            paWalkCaster = player("xuanchen", Faction.GUARDIAN, walkOrigin);
            allyByEntry = player("luoxia", Faction.GUARDIAN, walkOrigin.add(-1, 0, 0));
            allyByEntry.setHealth(allyByEntry.getMaxHealth() - 200);
            learn(paWalkCaster, 0);
            learn(paWalkCaster, 2);
            learn(paWalkCaster, 3);
        }

        void step(int t) {
            if (t == 0) {
                for (int i = 0; i < 8; i++) {
                    enemyHp0[i] = enemies[i].getHealth();
                    castPoint(casters[i], 3, base[i].add(0, 0, 5));
                }
                castPoint(paWalkCaster, 3, walkOrigin.add(12, 0, 0));
            }
            if (t == 6) {
                for (int i = 0; i < 8; i++) {
                    casters[i].setPos(base[i].x, base[i].y, base[i].z - 2.5);
                    castAim(casters[i], 2, base[i].add(0, 1, 0)); // portaled Q
                }
            }
            if (t == 22) {
                for (int i = 0; i < 8; i++) {
                    int eNode = (i & 2) == 0 ? 4 : 5;
                    if (eNode == 4) {
                        castAim(casters[i], 4, base[i].add(0, 1, 0)); // portaled E-A
                    } else {
                        castPoint(casters[i], 5, base[i].add(0, 0, 6)); // E-B
                    }
                }
            }
            if (t == 32) {
                for (int i = 0; i < 8; i++) {
                    // P-B + E-B builds detonate Q's Empowered Ink Seal via basic attack!
                    if ((i & 4) != 0 && (i & 2) != 0) {
                        casters[i].setPos(base[i].x, base[i].y, base[i].z + 5);
                        aim(casters[i], enemies[i].getBoundingBox().getCenter());
                        PlayerDataProvider.onRightClickItem(casters[i], casters[i].getMainHandItem());
                    }
                }
            }
            if (t == 46) {
                for (int i = 0; i < 8; i++) {
                    int rNode = (i & 1) == 0 ? 6 : 7;
                    if (rNode == 6) {
                        casters[i].setPos(base[i].x, base[i].y, base[i].z + 5);
                        castAim(casters[i], 6, base[i].add(0, 1, 10)); // R-A
                    } else {
                        castPoint(casters[i], 7, base[i].add(0, 0, 10)); // R-B
                    }
                }
            }
            if (t == 110) {
                StringBuilder summary = new StringBuilder("[MYRIAD-XUANCHEN-BUILDS]");
                for (int i = 0; i < 8; i++) {
                    boolean pa = (i & 4) == 0;
                    boolean ea = (i & 2) == 0;
                    boolean ra = (i & 1) == 0;
                    float dealt = enemyHp0[i] - enemies[i].getHealth();
                    String label = (pa ? "P-A" : "P-B") + "/" + (ea ? "E-A" : "E-B") + "/" + (ra ? "R-A" : "R-B");
                    summary.append(" ").append(label).append("=").append(Math.round(dealt * 10f) / 10f);
                    h.assertTrue(dealt > 250f, "Build " + label + " dealt full combo damage, got " + dealt);
                    if (!pa) {
                        h.assertTrue(PlayerDataProvider.get(casters[i]).getBuff("g1_xuanchen_pb_cd") > 0 || dealt > 320f,
                                "Build " + label + " engaged P-B resonance");
                    }
                }
                System.out.println(summary);
            }
            if (t == 205) {
                PlayerDataProvider.get(paWalkCaster).setCooldown("g1_xuanchen_n2", 0);
                paWalkCaster.setPos(walkOrigin.x, walkOrigin.y, walkOrigin.z);
                castPoint(paWalkCaster, 3, walkOrigin.add(12, 0, 0));
            }
            if (t == 212) {
                h.assertTrue(ModShieldSystem.value(allyByEntry) > 70f,
                        "P-A shields hurt allyByEntry when caster stands near pair.entry");
            }
        }
    }

    private List<SoundRec> sounds(ServerPlayer p) { return sounds.computeIfAbsent(p.getUUID(), k -> new ArrayList<>()); }
    private List<VfxRec> vfx(ServerPlayer p) { return vfx.computeIfAbsent(p.getUUID(), k -> new ArrayList<>()); }
    private void clearRecs(ServerPlayer p) { sounds(p).clear(); vfx(p).clear(); }

    private void castPoint(ServerPlayer actor, int index, Vec3 point) {
        var skill = FirstGroupSkills.node(PlayerDataProvider.get(actor).getCharacterId(), index);
        aim(actor, point);
        SkillSystem.cast(actor, skill.slot());
        if (skill.needsPoint()) AbilityRuntime.confirm(actor);
    }

    private void castAim(ServerPlayer actor, int index, Vec3 target) {
        var skill = FirstGroupSkills.node(PlayerDataProvider.get(actor).getCharacterId(), index);
        aim(actor, target);
        SkillSystem.cast(actor, skill.slot());
    }

    private static void aim(ServerPlayer actor, Vec3 target) {
        Vec3 delta = target.subtract(actor.getEyePosition());
        actor.setYRot((float) -Math.toDegrees(Math.atan2(delta.x, delta.z)));
        actor.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    private ServerPlayer player(String role, Faction side, Vec3 position) {
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        players.add(p);
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override
            public void send(Packet<?> packet) {
                long now = h.getLevel().getGameTime();
                if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload payload) {
                    vfx(p).add(new VfxRec(now, payload));
                } else if (packet instanceof ClientboundSoundPacket sound) {
                    sounds(p).add(new SoundRec(now, sound.getSound().value(),
                            new Vec3(sound.getX(), sound.getY(), sound.getZ()), sound.getVolume(), sound.getPitch()));
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(4);
        data.setSkillPoints(4);
        data.setFaction(side);
        seats.put(p.getUUID(), side);
        PlayerDataProvider.applyChosenCharacter(p, data);
        data.setMana(900);
        p.getAttribute(ModAttributes.HEALTH_REGEN).setBaseValue(0);
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.setNoGravity(false);
        p.setOnGround(true);
        p.setPos(position);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        h.getLevel().addNewPlayer(p);
        return p;
    }

    private void learn(ServerPlayer player, int node) {
        var data = PlayerDataProvider.get(player);
        var id = FirstGroupSkills.node(data.getCharacterId(), node).getId();
        PlayerDataProvider.upgradeSkill(player, id);
        h.assertTrue(data.skillLevel(id) >= 1, "Learned " + id);
    }

    private void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private Vec3 ground(int lane, int length) {
        return groundWide(lane, 14, length);
    }

    private Vec3 groundWide(int lane, int maxX, int length) {
        var root = h.absolutePos(new BlockPos(4, 208 + lane * 12, 4));
        for (int x = -8; x <= maxX; x++) {
            for (int z = -10; z <= length; z++) {
                var p = root.offset(x, -1, z);
                CombatChunks.prepare(h.getLevel(), p);
                savedBlocks.putIfAbsent(p, h.getLevel().getBlockState(p));
                h.getLevel().setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
            }
        }
        return Vec3.atBottomCenterOf(root);
    }

    private void cleanup() {
        GameTestSounds.removeListener(soundListener);
        for (var p : players) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            WindWallSystem.clearFor(p.getUUID());
            BaseRules.logout(p);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        savedBlocks.forEach(h.getLevel()::setBlockAndUpdate);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen, h.getLevel().getServer());
        GameManager.restore(savedGame, h.getLevel().getServer());
        TrainingMode.setEnabled(training);
        ModState.setEnabled(mod);
    }
}
