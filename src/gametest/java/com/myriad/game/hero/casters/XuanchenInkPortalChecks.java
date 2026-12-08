package com.myriad.game.hero.casters;

import com.myriad.game.BaseRules;
import com.myriad.game.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.TrainingMode;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.xuanchen.rework.InkPortals;
import com.myriad.combat.WindWallSystem;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import io.netty.channel.embedded.EmbeddedChannel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 玄阵·墨尘重做专项 GameTest：覆盖 W 墨门、Q/E-A 穿门折射、P-A/P-B 联动、双门镜像子阵与生命周期清理。 */
public final class XuanchenInkPortalChecks {
    private static final int WARMUP = 8;
    private static final int TOTAL_TICKS = 240;

    private final GameTestHelper h;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final Map<BlockPos, BlockState> floor = new LinkedHashMap<>();
    private final com.google.gson.JsonElement savedGame = GameManager.snapshot();
    private final boolean mod = ModState.isEnabled();
    private final boolean training = TrainingMode.isEnabled();
    private final boolean naturalRegen;
    private Map<UUID, Faction> seats;
    private boolean done;

    private XuanchenInkPortalChecks(GameTestHelper h) {
        this.h = h;
        this.naturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new XuanchenInkPortalChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());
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

            var portalLane = new PortalCoreLane(0);
            var bindLane = new RefractionAndBindLane(1);
            var volleyLane = new VolleyLane(2);
            var passiveLane = new PassiveSynergyLane(3);
            var arraysLane = new MirroredArraysLane(4);

            for (int delay = 1; delay <= WARMUP + TOTAL_TICKS; delay++) {
                int tick = delay - WARMUP;
                h.runAfterDelay(delay, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer p : players) {
                            p.doTick();
                            PlayerDataProvider.onPlayerTick(p);
                            com.myriad.combat.MagicBullet.tickBullets(p, PlayerDataProvider.get(p));
                        }
                        if (tick < 0) return;
                        portalLane.step(tick);
                        bindLane.step(tick);
                        volleyLane.step(tick);
                        passiveLane.step(tick);
                        arraysLane.step(tick);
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

    /** Slice 3: E-A 墨矢连阵 0.25s 蓄势（受控打断）、0.4s 连射3枚穿透小兵法矢、65% 递减、撞墙 1.8 格爆裂、穿门齐射 +25% 伤与全中 30% 减速。 */
    private final class VolleyLane {
        final Vec3 origin;
        final ServerPlayer xuanchen, enemyDirect, enemyPortaled, enemyWallSplash;
        Mob minion;
        float directHpBefore, portaledHpBefore, wallSplashHpBefore;

        VolleyLane(int lane) {
            origin = ground(lane, 26);
            xuanchen = player("xuanchen", Faction.GUARDIAN, origin);
            enemyDirect = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 9));
            enemyPortaled = player("tianxing", Faction.DESTRUCTION, origin.add(6, 0, 12));
            enemyWallSplash = player("tianxing", Faction.DESTRUCTION, origin.add(-4, 0, 7.2));
            for (var e : List.of(enemyDirect, enemyPortaled, enemyWallSplash)) {
                e.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
            }
            learn(xuanchen, 3); // W
            learn(xuanchen, 4); // E-A 墨矢连阵
            // Spawn non-hero mob between xuanchen and enemyDirect to verify piercing without damage
            minion = EntityTypes.PIG.create(h.getLevel(), EntitySpawnReason.COMMAND);
            if (minion != null) {
                minion.setPos(origin.x, origin.y, origin.z + 4);
                minion.setNoAi(true);
                minion.setNoGravity(true);
                minion.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
                h.getLevel().addFreshEntity(minion);
            }
            // Wall at (-4, 0..2, 8.5) for wall-burst test
            for (int y = 0; y <= 2; y++) {
                BlockPos bp = BlockPos.containing(origin.x - 4, origin.y + y, origin.z + 8.5);
                floor.putIfAbsent(bp, h.getLevel().getBlockState(bp));
                h.getLevel().setBlockAndUpdate(bp, Blocks.STONE.defaultBlockState());
            }
        }

        void step(int t) {
            if (t == 0) {
                directHpBefore = enemyDirect.getHealth();
                castAim(xuanchen, 4, enemyDirect.getBoundingBox().getCenter());
                h.assertTrue(AbilityRuntime.channeling(xuanchen), "E-A enters 5-tick (0.25s) interruptible windup");
            }
            if (t == 25) {
                float dealt = directHpBefore - enemyDirect.getHealth();
                h.assertTrue(minion != null && minion.getHealth() == minion.getMaxHealth(),
                        "E-A bolts pierce non-hero mob without damaging it");
                // Lv4 S=87 -> 42 + 0.28*87 = 66.36; 3 bolts with 65% diminishing = 66.36 * 2.3 = 152.628
                h.assertTrue(Math.abs(dealt - 152.628f) < 0.2f,
                        "E-A pierces minion and hits hero behind with 100%+65%+65% = 152.628 (got " + dealt + ")");
                // Deploy W at origin -> (6,0,2.5)
                if (minion != null && minion.isAlive()) minion.discard();
                xuanchen.setPos(origin.x, origin.y, origin.z);
                castPoint(xuanchen, 3, origin.add(6, 0, 2.5));
            }
            if (t == 30) {
                // Step back 3 blocks and fire E-A into entry portal -> refracts out of (6,0,2.5) to enemyPortaled at (6,0,12)
                xuanchen.setPos(origin.x, origin.y, origin.z - 3);
                portaledHpBefore = enemyPortaled.getHealth();
                PlayerDataProvider.get(xuanchen).setCooldown("g1_xuanchen_ma", 0);
                castAim(xuanchen, 4, origin.add(0, 1, 0));
            }
            if (t == 55) {
                float dealt = portaledHpBefore - enemyPortaled.getHealth();
                // Portaled +25% = 152.628 * 1.25 = 190.785
                h.assertTrue(Math.abs(dealt - 190.785f) < 0.25f,
                        "Portaled E-A volley deals +25% damage = 190.785 (got " + dealt + ")");
                double speedRatio = enemyPortaled.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / enemyPortaled.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(speedRatio <= 0.72, "Hitting all 3 portaled E-A bolts slows target by 30%, ratio=" + speedRatio);
            }
            if (t == 65) {
                // Wall burst test: fire along x=-4 toward wall at z=8.5, hitting enemyWallSplash at (-4, 0, 7.2) via 1.8-block blast
                xuanchen.setPos(origin.x - 4, origin.y, origin.z);
                wallSplashHpBefore = enemyWallSplash.getHealth();
                PlayerDataProvider.get(xuanchen).setCooldown("g1_xuanchen_ma", 0);
                castAim(xuanchen, 4, origin.add(-4, 1, 8.5));
            }
            if (t == 90) {
                float dealt = wallSplashHpBefore - enemyWallSplash.getHealth();
                h.assertTrue(dealt > 140.0f, "E-A bolts hitting wall/hero burst in 1.8 radius, dealt=" + dealt);
                // Windup interruption test
                xuanchen.setPos(origin.x, origin.y, origin.z);
                directHpBefore = enemyDirect.getHealth();
                PlayerDataProvider.get(xuanchen).setCooldown("g1_xuanchen_ma", 0);
                castAim(xuanchen, 4, enemyDirect.getBoundingBox().getCenter());
            }
            if (t == 92) {
                PlayerDataProvider.get(xuanchen).setBuff("g1_stun", 4);
            }
            if (t == 110) {
                h.assertTrue(enemyDirect.getHealth() == directHpBefore,
                        "Stunning xuanchen during 0.25s E-A windup cancels volley before any bolt fires");
            }
        }
    }

    /** Slice 1: W 墨门双端部署、友军下蹲穿行 + 2.5s 护盾 + 1.5s +15% 移速、4s 单人复用间隔、8s 到期与单组替换。 */
    private final class PortalCoreLane {
        final Vec3 origin;
        final ServerPlayer xuanchen, ally;

        PortalCoreLane(int lane) {
            origin = ground(lane, 22);
            xuanchen = player("xuanchen", Faction.GUARDIAN, origin);
            ally = player("luoxia", Faction.GUARDIAN, origin.add(0, 0, 1));
            learn(xuanchen, 3); // W 墨门
        }

        void step(int t) {
            if (t == 0) {
                var w = FirstGroupSkills.node("xuanchen", 3);
                h.assertTrue(w.needsPoint() && w.requiresStandingPoint(), "W must be PairedPortalSkill needing standing point");
                castPoint(xuanchen, 3, origin.add(0, 0, 10));
                var d = PlayerDataProvider.get(xuanchen);
                h.assertTrue(d.getBuff("g1_xuanchen_portal") >= 158, "W deploys 8s (160t) Ink Portals");
                h.assertTrue(d.getBuff("g1_xuanchen_refract_ready") == 1, "HUD refraction-ready flag is 1 while portal is active");
                ally.setPos(origin.x, origin.y, origin.z);
                ally.setShiftKeyDown(true);
            }
            if (t == 2) {
                h.assertTrue(ally.position().distanceTo(origin.add(0, 0, 10)) < 0.8, "Crouching ally teleports to exit portal");
                h.assertTrue(Math.abs(ModShieldSystem.value(ally) - 114.15f) < 0.05f, "Portal travel grants 75 + 0.45*87 = 114.15 shield at Lv4");
                double speedRatio = ally.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / ally.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(speedRatio >= 1.14, "Portal travel grants +15% movement speed");
                ally.setShiftKeyDown(false);
            }
            if (t == 20) {
                // Within 4s (80t) reuse interval: crouching at exit cannot teleport back yet
                ally.setShiftKeyDown(true);
            }
            if (t == 23) {
                h.assertTrue(ally.position().distanceTo(origin.add(0, 0, 10)) < 0.8, "4s reuse interval blocks immediate return teleport");
                ally.setShiftKeyDown(false);
            }
            if (t == 36) {
                h.assertTrue(ally.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / ally.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue() < 1.02, "1.5s haste expires");
            }
            if (t == 55) {
                h.assertTrue(ModShieldSystem.value(ally) == 0, "2.5s portal shield expires");
            }
            if (t == 86) {
                // After 80 ticks reuse cooldown, ally can crouch back from exit to entry
                ally.setShiftKeyDown(true);
            }
            if (t == 89) {
                h.assertTrue(ally.position().distanceTo(origin) < 0.8, "Ally teleports back after 4s reuse cooldown");
                ally.setShiftKeyDown(false);
            }
            if (t == 165) {
                var d = PlayerDataProvider.get(xuanchen);
                h.assertTrue(d.getBuff("g1_xuanchen_portal") == 0 && d.getBuff("g1_xuanchen_refract_ready") == 0,
                        "8s portal expires and clears HUD state");
            }
        }
    }

    /** Slice 2: Q 14格/1.25s基础、穿门刷新14格/+25%伤/+0.35s禁锢(1.60s)、±30°/12格折光吸附、至多穿门1次、出口风墙拦截与无目标直飞。 */
    private final class RefractionAndBindLane {
        final Vec3 origin;
        final ServerPlayer xuanchen, enemyFar, enemyWallSide, enemyWindBlocked, sulan;
        float enemyFarHpBefore, enemySideHpBefore, enemyWindHpBefore;

        RefractionAndBindLane(int lane) {
            origin = ground(lane, 26);
            xuanchen = player("xuanchen", Faction.GUARDIAN, origin);
            enemyFar = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 15.5));
            enemyWallSide = player("tianxing", Faction.DESTRUCTION, origin.add(7.5, 0, 12));
            enemyWindBlocked = player("tianxing", Faction.DESTRUCTION, origin.add(6, 0, 15));
            sulan = player("sulan", Faction.DESTRUCTION, origin.add(6, 0, 24));
            for (var e : List.of(enemyFar, enemyWallSide, enemyWindBlocked, sulan)) {
                e.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
            }
            learn(xuanchen, 2); // Q 灵缚
            learn(xuanchen, 3); // W 墨门
            learn(sulan, 4);    // 素岚风墙
        }

        void step(int t) {
            if (t == 0) {
                enemyFarHpBefore = enemyFar.getHealth();
                castAim(xuanchen, 2, enemyFar.getBoundingBox().getCenter());
            }
            if (t == 15) {
                h.assertTrue(enemyFar.getHealth() == enemyFarHpBefore,
                        "Q unportaled max range is 14 blocks and cannot hit enemy at 15.5 blocks");
                enemyFar.setPos(origin.x, origin.y, origin.z + 10);
                PlayerDataProvider.get(xuanchen).setCooldown("g1_xuanchen_n1", 0);
                castAim(xuanchen, 2, enemyFar.getBoundingBox().getCenter());
            }
            if (t == 28) {
                int rootLeft = PlayerDataProvider.get(enemyFar).getBuff("g1_root");
                h.assertTrue(rootLeft >= 15 && rootLeft <= 25, "Unportaled Q roots for 1.25s (25t), left=" + rootLeft);
            }
            if (t == 50) {
                h.assertTrue(PlayerDataProvider.get(enemyFar).getBuff("g1_root") == 0, "Unportaled 1.25s root expired");
                // Deploy W at origin(0,0,0) -> (6,0,2.5); place wall between origin and enemyWallSide to prove portal bypass
                xuanchen.setPos(origin.x, origin.y, origin.z);
                castPoint(xuanchen, 3, origin.add(6, 0, 2.5));
                h.assertTrue(com.myriad.character.skills.xuanchen.rework.InkPortals.hasActivePortal(xuanchen),
                        "W must deploy active portal at t=50; mana=" + PlayerDataProvider.get(xuanchen).getMana()
                                + " placement=" + PlayerDataProvider.get(xuanchen).getPlacementType());
                for (int x = 1; x <= 4; x++) {
                    for (int y = 0; y <= 3; y++) {
                        BlockPos bp = BlockPos.containing(origin.x + x, origin.y + y, origin.z + 5);
                        floor.putIfAbsent(bp, h.getLevel().getBlockState(bp));
                        h.getLevel().setBlockAndUpdate(bp, Blocks.STONE.defaultBlockState());
                    }
                }
            }
            if (t == 55) {
                // Step back 3 blocks and shoot into entry portal at origin -> refracts out of (6,0,2.5) and snaps onto enemyWallSide at (7.5,0,12)
                xuanchen.setPos(origin.x, origin.y, origin.z - 3);
                enemySideHpBefore = enemyWallSide.getHealth();
                PlayerDataProvider.get(xuanchen).setCooldown("g1_xuanchen_n1", 0);
                castAim(xuanchen, 2, origin.add(0, 1, 0));
                h.assertTrue(PlayerDataProvider.get(xuanchen).getCooldown("g1_xuanchen_n1") > 0,
                        "Q must commit at t=55; mana=" + PlayerDataProvider.get(xuanchen).getMana());
            }
            if (t == 72) {
                float dealt = enemySideHpBefore - enemyWallSide.getHealth();
                // Lv4 S=87: base Q = 45 + 0.55*87 = 92.85; portaled +25% = 116.0625
                h.assertTrue(Math.abs(dealt - 116.0625f) < 0.1f,
                        "Portaled Q refreshes range, snaps within +-30 deg / 12 blocks, and deals +25% damage (expected 116.0625, got " + dealt + ")");
                int rootLeft = PlayerDataProvider.get(enemyWallSide).getBuff("g1_root");
                h.assertTrue(rootLeft >= 20 && rootLeft <= 32,
                        "Portaled Q extends root by +0.35s to 1.60s (32t), left=" + rootLeft);
            }
            if (t == 90) {
                // Move enemyWallSide out of range and test WindWall blocking refracted Q after exit portal
                enemyWallSide.setPos(origin.x + 20, origin.y, origin.z + 20);
                sulan.setPos(origin.x + 6, origin.y, origin.z + 6);
                aim(sulan, origin.add(6, 1, 2.5));
                SkillSystem.cast(sulan, 2);
                enemyWindHpBefore = enemyWindBlocked.getHealth();
                PlayerDataProvider.get(xuanchen).setCooldown("g1_xuanchen_n1", 0);
                castAim(xuanchen, 2, origin.add(0, 1, 0));
            }
            if (t == 105) {
                h.assertTrue(enemyWindBlocked.getHealth() == enemyWindHpBefore,
                        "Enemy WindWall in front of exit portal intercepts refracted Q");
                // Anti-loop check: deploy close portals (2 blocks apart along Z) and fire through both
                WindWallSystem.clearFor(sulan.getUUID());
                xuanchen.setPos(origin.x, origin.y, origin.z);
                PlayerDataProvider.get(xuanchen).setCooldown("g1_xuanchen_n2", 0);
                castPoint(xuanchen, 3, origin.add(0, 0, 2));
            }
            if (t == 110) {
                enemyFar.setPos(origin.x, origin.y, origin.z + 10);
                enemyFarHpBefore = enemyFar.getHealth();
                PlayerDataProvider.get(xuanchen).setCooldown("g1_xuanchen_n1", 0);
                castAim(xuanchen, 2, origin.add(0, 1, 10));
            }
            if (t == 125) {
                float dealt = enemyFarHpBefore - enemyFar.getHealth();
                h.assertTrue(Math.abs(dealt - 116.0625f) < 0.1f,
                        "Anti-loop: close portals only refract once and still hit enemy at +10 (got " + dealt + ")");
            }
        }
    }

    /** Slice 4: P-A 12格+出口8格 3s护盾/10s ICD/穿门命中-3s/友军穿门触发，P-B 4s印记/6s目标ICD/穿门强效墨印普攻引爆/穿门引爆+25%伤与返2s W冷却。 */
    private final class PassiveSynergyLane {
        final Vec3 origin;
        final ServerPlayer xuanchenPa, xuanchenPb, allyNear, allyPortalRange, allyTraveler, enemyDirect, enemyPortaled, enemyCombo;
        float enemyDirectHpBefore, enemyComboHpBefore;
        int paCdBefore, wCdBefore;

        PassiveSynergyLane(int lane) {
            origin = ground(lane, 30);
            xuanchenPa = player("xuanchen", Faction.GUARDIAN, origin);
            xuanchenPb = player("xuanchen", Faction.GUARDIAN, origin.add(0, 0, 14));
            allyNear = player("tianxing", Faction.GUARDIAN, origin.add(8, 0, 7)); // 10.63 blocks from xuanchenPa (within 12, outside old 8)
            allyNear.setHealth(allyNear.getMaxHealth() - 150);
            allyPortalRange = player("tianxing", Faction.GUARDIAN, origin.add(8, 0, 7.5)); // >12 from xuanchenPa at (0,0,-2), 5.5 from exit (8,0,2)
            allyPortalRange.setHealth(allyPortalRange.getMaxHealth() - 80);
            allyTraveler = player("tianxing", Faction.GUARDIAN, origin.add(0, 0, -3)); // healthy ally for portal travel P-A proc
            enemyDirect = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 21)); // 7 blocks in front of xuanchenPb
            enemyPortaled = player("tianxing", Faction.DESTRUCTION, origin.add(8, 0, 10)); // 8 blocks in front of Pa exit (8,0,2)
            enemyCombo = player("tianxing", Faction.DESTRUCTION, origin.add(8, 0, 26)); // 10 blocks in front of Pb exit (8,0,16)
            for (var e : List.of(enemyDirect, enemyPortaled, enemyCombo)) {
                e.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
            }
            learn(xuanchenPa, 0); // P-A 灵枢守护
            learn(xuanchenPa, 2); // Q
            learn(xuanchenPa, 3); // W
            learn(xuanchenPa, 4); // E-A
            learn(xuanchenPb, 1); // P-B 符印共鸣
            learn(xuanchenPb, 2); // Q
            learn(xuanchenPb, 3); // W
            learn(xuanchenPb, 4); // E-A
        }

        void step(int t) {
            // --- P-A checks (xuanchenPa) & P-B direct checks (xuanchenPb) ---
            if (t == 0) {
                // Pa deploys W from (0,0,0) -> (8,0,2) AND triggers P-A onto hurt allyNear at 10.63 blocks
                castPoint(xuanchenPa, 3, origin.add(8, 0, 2));
                // Pb casts Q on enemyDirect -> applies ordinary P-B seal
                castAim(xuanchenPb, 2, enemyDirect.getBoundingBox().getCenter());
            }
            if (t == 1) {
                // Lv4 automatic passive rank=2, S=87 -> P-A shield = 40 + 18*(2-1) + 0.25*87 = 79.75
                float shield = ModShieldSystem.value(allyNear);
                h.assertTrue(Math.abs(shield - 79.75f) < 0.2f,
                        "P-A grants lowest-HP ally within 12 blocks 3s shield 79.75 (got " + shield + ")");
                h.assertTrue(ModShieldSystem.value(allyTraveler) == 0f, "Higher-HP ally does not steal P-A shield");
                int paCd = PlayerDataProvider.get(xuanchenPa).getBuff("g1_xuanchen_pa_cd");
                h.assertTrue(paCd >= 195 && paCd <= 200, "P-A starts 10s (200t) ICD in HUD buff, got=" + paCd);
            }
            if (t == 12) {
                // Basic attack must NOT detonate ordinary un-portaled P-B seal on enemyDirect
                aim(xuanchenPb, enemyDirect.getBoundingBox().getCenter());
                PlayerDataProvider.onRightClickItem(xuanchenPb, xuanchenPb.getMainHandItem());
            }
            if (t == 22) {
                h.assertTrue(PlayerDataProvider.get(xuanchenPb).getBuff("g1_xuanchen_pb_cd") == 0,
                        "Basic attack cannot detonate ordinary un-portaled P-B seal");
                enemyDirectHpBefore = enemyDirect.getHealth();
                castAim(xuanchenPb, 4, enemyDirect.getBoundingBox().getCenter());
            }
            if (t == 46) {
                float dealt = enemyDirectHpBefore - enemyDirect.getHealth();
                // E-A (152.628) + P-B rank=2 (35 + 14.4 + 0.30*87 = 75.5) = 228.128
                h.assertTrue(Math.abs(dealt - 228.128f) < 0.35f,
                        "Different skill direct hit detonates P-B seal for +75.5 (total=" + dealt + ")");
                h.assertTrue(PlayerDataProvider.get(xuanchenPb).getBuff("g1_xuanchen_pb_cd") > 0,
                        "P-B detonation records target ICD in HUD buff");
                // Pa fires portaled Q into entry portal -> hits enemyPortaled & reduces P-A ICD by 3s (60t)
                xuanchenPa.setPos(origin.x, origin.y, origin.z - 2);
                paCdBefore = PlayerDataProvider.get(xuanchenPa).getBuff("g1_xuanchen_pa_cd");
                castAim(xuanchenPa, 2, origin.add(0, 1, 0));
                // Pb deploys W at (0,0,14) -> (8,0,16)
                castPoint(xuanchenPb, 3, origin.add(8, 0, 16));
            }
            if (t == 64) {
                int paCdAfter = PlayerDataProvider.get(xuanchenPa).getBuff("g1_xuanchen_pa_cd");
                h.assertTrue(paCdAfter <= paCdBefore - 65,
                        "Portaled hit on enemy hero shrinks P-A remaining ICD by 3s (60t): before=" + paCdBefore + " after=" + paCdAfter);
                // Fire second portaled E-A from Pa onto enemyPortaled to push P-A remaining ICD down to 0
                PlayerDataProvider.get(xuanchenPa).setCooldown("g1_xuanchen_ma", 0);
                castAim(xuanchenPa, 4, origin.add(0, 1, 0));
                // Pb fires portaled Q into Pb entry portal (0,0,14) -> hits enemyCombo with Empowered Ink Seal
                xuanchenPb.setPos(origin.x, origin.y, origin.z + 12);
                PlayerDataProvider.get(xuanchenPb).setCooldown("g1_xuanchen_n1", 0);
                castAim(xuanchenPb, 2, origin.add(0, 1, 14));
            }
            if (t == 84) {
                // Pb uses basic attack from (8,0,22) to detonate Empowered Ink Seal on enemyCombo at (8,0,26)
                PlayerDataProvider.get(xuanchenPb).setBuff("g1_xuanchen_pb_cd", 0);
                xuanchenPb.setPos(origin.x + 8, origin.y, origin.z + 22);
                aim(xuanchenPb, enemyCombo.getBoundingBox().getCenter());
                PlayerDataProvider.onRightClickItem(xuanchenPb, xuanchenPb.getMainHandItem());
            }
            if (t == 94) {
                h.assertTrue(PlayerDataProvider.get(xuanchenPb).getBuff("g1_xuanchen_pb_cd") >= 100,
                        "Basic attack detonates Empowered Ink Seal and triggers 6s (120t) per-target ICD");
            }
            if (t == 110) {
                // Pa's P-A ICD should now be 0 after 2 portaled hits (-6s) + 110t elapsed -> allyTraveler crosses portal & triggers P-A onto allyPortalRange!
                allyNear.setHealth(allyNear.getMaxHealth());
                ModShieldSystem.clearFor(allyPortalRange);
                h.assertTrue(PlayerDataProvider.get(xuanchenPa).getBuff("g1_xuanchen_pa_cd") == 0,
                        "P-A ICD finished before portal travel test");
                allyTraveler.setPos(origin.x, origin.y, origin.z);
                allyTraveler.setShiftKeyDown(true);
            }
            if (t == 112) {
                allyTraveler.setShiftKeyDown(false);
                float shield = ModShieldSystem.value(allyPortalRange);
                h.assertTrue(Math.abs(shield - 79.75f) < 0.2f,
                        "Ally crossing W triggers P-A onto hurt ally within 8 blocks of exit portal (got " + shield + ")");
            }
            //Wait until enemyDirect's 6s P-B ICD (from ~t=28 -> expires t=148) is over, then test Portaled P-B detonation (+25% dmg & -2s W CD) on enemyDirect!
            if (t == 156) {
                // Pb puts W at (0,0,14) -> (8,0,16), applies ordinary Q seal to enemyDirect at (0,0,21) -> Wait: use Pb portal from (8,0,16) back to (0,0,21)!
                // Easier: deploy Pb W at (8,0,14) -> (0,0,15), or put xuanchenPb at (0,0,18), direct Q on enemyDirect at (0,0,21), then step to (8,0,13) and fire E-A into (8,0,16) exiting (0,0,14) to enemyDirect!
                PlayerDataProvider.get(xuanchenPb).setCooldown("g1_xuanchen_n2", 0);
                xuanchenPb.setPos(origin.x + 8, origin.y, origin.z + 16);
                castPoint(xuanchenPb, 3, origin.add(0, 0, 14));
            }
            if (t == 160) {
                xuanchenPb.setPos(origin.x, origin.y, origin.z + 18);
                PlayerDataProvider.get(xuanchenPb).setCooldown("g1_xuanchen_n1", 0);
                castAim(xuanchenPb, 2, enemyDirect.getBoundingBox().getCenter());
            }
            if (t == 170) {
                xuanchenPb.setPos(origin.x + 8, origin.y, origin.z + 14);
                PlayerDataProvider.get(xuanchenPb).setCooldown("g1_xuanchen_n2", 180);
                PlayerDataProvider.get(xuanchenPb).setCooldown("g1_xuanchen_ma", 0);
                wCdBefore = PlayerDataProvider.get(xuanchenPb).getCooldown("g1_xuanchen_n2");
                enemyDirectHpBefore = enemyDirect.getHealth();
                castAim(xuanchenPb, 4, origin.add(8, 1, 16));
            }
            if (t == 195) {
                float dealt = enemyDirectHpBefore - enemyDirect.getHealth();
                // Portaled E-A (190.785) + Portaled P-B rank=2 detonation (75.5 * 1.25 = 94.375) = 285.16
                h.assertTrue(Math.abs(dealt - 285.16f) < 0.45f,
                        "Portaled P-B detonation deals +25% dmg (94.375) alongside portaled E-A (got " + dealt + ")");
                int wCdAfter = PlayerDataProvider.get(xuanchenPb).getCooldown("g1_xuanchen_n2");
                h.assertTrue(wCdAfter <= wCdBefore - 40 - 20,
                        "Portaled P-B detonation immediately refunds 2s (40t) of W cooldown: before=" + wCdBefore + " after=" + wCdAfter);
            }
        }
    }

    /** Slice 5: E-B/R-A/R-B 双门镜像子阵与生命周期清理（换角清理）。 */
    private final class MirroredArraysLane {
        final Vec3 origin;
        final ServerPlayer xuanchenEb, xuanchenRa, xuanchenRb, allyMain, allyMirror, allyOverlap;
        final ServerPlayer enemyEb, enemyRaMain, enemyRaPortal, enemyRaOverlap, enemyRbMain, enemyRbMirror, enemyRbOverlap;
        float enemyRaMainHp, enemyRaPortalHp, enemyRaOverlapHp;
        float enemyRbMainHp, enemyRbMirrorHp, enemyRbOverlapHp;

        MirroredArraysLane(int lane) {
            origin = ground(lane, 30);
            xuanchenEb = player("xuanchen", Faction.GUARDIAN, origin);
            xuanchenRa = player("xuanchen", Faction.GUARDIAN, origin.add(0, 0, 12));
            xuanchenRb = player("xuanchen", Faction.GUARDIAN, origin.add(-4, 0, 20));
            allyMain = player("tianxing", Faction.GUARDIAN, origin.add(0, 0, 7));
            allyMirror = player("tianxing", Faction.GUARDIAN, origin.add(8, 0, 2)); // at farther portal (8,0,2)
            allyOverlap = player("tianxing", Faction.GUARDIAN, origin.add(3.5, 0, 4.5));
            for (var a : List.of(allyMain, allyMirror, allyOverlap)) {
                a.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
            }
            enemyEb = player("tianxing", Faction.DESTRUCTION, origin.add(8, 0, 3));
            enemyRaMain = player("tianxing", Faction.DESTRUCTION, origin.add(-3, 0, 14));
            enemyRaPortal = player("tianxing", Faction.DESTRUCTION, origin.add(8, 0, 13)); // within 3.5 of portal (8,0,10)
            enemyRaOverlap = player("tianxing", Faction.DESTRUCTION, origin.add(2, 0, 12)); // within 6 of Ra (0,0,12) AND within 3.5 of entry portal (0,0,12)!
            enemyRbMain = player("tianxing", Faction.DESTRUCTION, origin.add(-4, 0, 28)); // within 4.5 of (-4,0,25)
            enemyRbMirror = player("tianxing", Faction.DESTRUCTION, origin.add(7, 0, 21)); // within 3.15 of farther portal (8,0,21)
            enemyRbOverlap = player("tianxing", Faction.DESTRUCTION, origin.add(-1, 0, 22)); // set later at portal-adjacent overlap
            for (var e : List.of(enemyEb, enemyRaMain, enemyRaPortal, enemyRaOverlap, enemyRbMain, enemyRbMirror, enemyRbOverlap)) {
                e.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
            }
            learn(xuanchenEb, 3); // W
            learn(xuanchenEb, 5); // E-B
            learn(xuanchenRa, 3); // W
            learn(xuanchenRa, 6); // R-A
            learn(xuanchenRb, 3); // W
            learn(xuanchenRb, 7); // R-B
        }

        void step(int t) {
            if (t == 0) {
                // Deploy W portals for all 3 actors
                castPoint(xuanchenEb, 3, origin.add(8, 0, 2));
                castPoint(xuanchenRa, 3, origin.add(8, 0, 10));
                castPoint(xuanchenRb, 3, origin.add(8, 0, 21));
            }
            if (t == 5) {
                // E-B cast at (2, 0, 6): main radius 4 covers allyMain (0,0,7) & allyOverlap (3.5,0,4.5);
                // Farther portal is (8,0,2) with mirror radius 2.8 covering allyMirror (8,0,2), enemyEb (8,0,3), and NOT allyOverlap? Wait: dist((8,0,2),(3.5,0,4.5)) = sqrt(20.25+6.25)=5.14!
                // Place allyOverlap inside both (e.g. main at (5.5, 0, 3.5) with allyOverlap at (5.5, 0, 2.5) -> dist to (5.5,0,3.5)=1.0<=4, dist to (8,0,2)=2.55<=2.8!).
                allyMain.setPos(origin.x, origin.y, origin.z + 5.0);        // dist to main (3,0,4) = 3.16 <= 4.0; to mirror (8,0,2) = 8.54 > 2.8
                allyOverlap.setPos(origin.x + 6.0, origin.y, origin.z + 2.5); // dist to main = 3.35 <= 4.0; to mirror = 2.06 <= 2.8
                allyMirror.setPos(origin.x + 9.0, origin.y, origin.z + 1.0);  // dist to main = 6.71 > 4.0; to mirror = 1.41 <= 2.8
                castPoint(xuanchenEb, 5, origin.add(3.0, 0, 4.0));            // farther portal from (3,0,4) is (8,0,2) (29 > 25)
            }
            if (t == 16) {
                // E-B activates after 10 ticks (0.5s warning at END_SERVER_TICK t=15): check main/mirror/overlap shields & DR & slow
                // Lv4 S=87 -> shield = 60 + 0.35*87 = 90.45; mirror = 54.27
                float sMain = ModShieldSystem.value(allyMain);
                float sMirror = ModShieldSystem.value(allyMirror);
                float sOverlap = ModShieldSystem.value(allyOverlap);
                h.assertTrue(Math.abs(sMain - 90.45f) < 0.25f, "E-B main grants 90.45 shield (got " + sMain + ")");
                h.assertTrue(Math.abs(sMirror - 54.27f) < 0.25f, "E-B mirror grants 60% shield 54.27 (got " + sMirror + ")");
                h.assertTrue(Math.abs(sOverlap - 90.45f) < 0.25f, "E-B overlap keeps max shield 90.45 without stacking (got " + sOverlap + ")");
            }
            if (t == 20) {
                // Check non-true DR vs true damage in E-B main, mirror, and overlap (wait until after 4t refresh tick!)
                ModShieldSystem.clearFor(allyMain);
                ModShieldSystem.clearFor(allyMirror);
                ModShieldSystem.clearFor(allyOverlap);
                float hpMain = allyMain.getHealth();
                float hpMirror = allyMirror.getHealth();
                float hpOverlap = allyOverlap.getHealth();
                com.myriad.combat.DamageCalc.dealSkillDamage(enemyEb, allyMain, 100f, com.myriad.combat.DamageCalc.Kind.MAGIC, 0);
                com.myriad.combat.DamageCalc.dealSkillDamage(enemyEb, allyMirror, 100f, com.myriad.combat.DamageCalc.Kind.MAGIC, 0);
                com.myriad.combat.DamageCalc.dealSkillDamage(enemyEb, allyOverlap, 100f, com.myriad.combat.DamageCalc.Kind.MAGIC, 0);
                float dMain = hpMain - allyMain.getHealth();
                float dMirror = hpMirror - allyMirror.getHealth();
                float dOverlap = hpOverlap - allyOverlap.getHealth();
                h.assertTrue(Math.abs(dMain - 82f) < 0.3f, "E-B main gives 18% DR -> 82 dmg taken (got " + dMain + ")");
                h.assertTrue(Math.abs(dMirror - 89.2f) < 0.3f, "E-B mirror gives 10.8% DR -> 89.2 dmg taken (got " + dMirror + ")");
                h.assertTrue(Math.abs(dOverlap - 82f) < 0.3f, "E-B overlap takes max 18% DR without stacking -> 82 (got " + dOverlap + ")");
                double ebSlowRatio = enemyEb.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / enemyEb.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(ebSlowRatio <= 0.72, "E-B mirror slows enemy in sub-array by 30%, ratio=" + ebSlowRatio);
            }
            if (t == 30) {
                // R-B test: W portals at (-4,0,20) and (8,0,21). Main target (1.5,0,23) -> farther portal is (8,0,21) (46.25 > 39.25).
                enemyRbMain.setPos(origin.x, origin.y, origin.z + 25);           // dist main=2.50<=4.5, mirror=8.94>3.15
                enemyRbOverlap.setPos(origin.x + 5.3, origin.y, origin.z + 21.8); // dist main=3.98<=4.5, mirror=2.82<=3.15
                enemyRbMirror.setPos(origin.x + 9.0, origin.y, origin.z + 21);    // dist main=7.76>4.5, mirror=1.00<=3.15
                enemyRbMainHp = enemyRbMain.getHealth();
                enemyRbMirrorHp = enemyRbMirror.getHealth();
                enemyRbOverlapHp = enemyRbOverlap.getHealth();
                castPoint(xuanchenRb, 7, origin.add(1.5, 0, 23));
            }
            if (t == 46) {
                // Warning is 13 ticks (activates at t=43): check main, mirror, overlap dmg + root + slow!
                float dMain = enemyRbMainHp - enemyRbMain.getHealth();
                float dMirror = enemyRbMirrorHp - enemyRbMirror.getHealth();
                float dOverlap = enemyRbOverlapHp - enemyRbOverlap.getHealth();
                // Lv4 R-B r=1 S=87 -> 170 + 1.1*87 = 265.7; mirror = 159.42; overlap = 265.7 * 1.3 = 345.41
                h.assertTrue(Math.abs(dMain - 265.7f) < 0.4f, "R-B main deals 265.7 dmg (got " + dMain + ")");
                h.assertTrue(Math.abs(dMirror - 159.42f) < 0.4f, "R-B mirror deals 60% dmg 159.42 (got " + dMirror + ")");
                h.assertTrue(Math.abs(dOverlap - 345.41f) < 0.5f, "R-B overlap deals 130% dmg 345.41 (got " + dOverlap + ")");
                int rMain = PlayerDataProvider.get(enemyRbMain).getBuff("g1_root");
                int rMirror = PlayerDataProvider.get(enemyRbMirror).getBuff("g1_root");
                int rOverlap = PlayerDataProvider.get(enemyRbOverlap).getBuff("g1_root");
                h.assertTrue(rMain >= 28 && rMain <= 32, "R-B main roots 1.6s (32t), got=" + rMain);
                h.assertTrue(rMirror >= 15 && rMirror <= 19, "R-B mirror roots 60% (~19t), got=" + rMirror);
                h.assertTrue(rOverlap >= 28 && rOverlap <= 32, "R-B overlap takes higher root (<=32t), got=" + rOverlap);
                double slowMirror = enemyRbMirror.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / enemyRbMirror.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(slowMirror <= 0.67, "R-B mirror slows 35%, ratio=" + slowMirror);
            }
            if (t == 60) {
                // R-A test: xuanchenRa portals were deployed at t=0 (expire at t=160). Cast R-A at t=60 (16t windup -> forms at t=76, extends portals to t=176!).
                enemyRaMainHp = enemyRaMain.getHealth();
                enemyRaPortalHp = enemyRaPortal.getHealth();
                enemyRaOverlapHp = enemyRaOverlap.getHealth();
                castAim(xuanchenRa, 6, xuanchenRa.position().add(0, 0, 1));
                h.assertTrue(AbilityRuntime.channeling(xuanchenRa), "R-A enters 0.8s (16t) interruptible windup");
            }
            if (t == 77) {
                int portalLeft = PlayerDataProvider.get(xuanchenRa).getBuff("g1_xuanchen_portal");
                h.assertTrue(portalLeft >= 96,
                        "R-A formation extends W portals to end of R-A (~100t left), got=" + portalLeft);
                allyMain.setPos(origin.x, origin.y, origin.z + 14);
                allyMain.setHealth(allyMain.getMaxHealth());
            }
            if (t == 85) {
                // R-A 25% non-true DR check after refresh & E-B guard decay (true damage must bypass DR!)
                float hp0 = allyMain.getHealth();
                com.myriad.combat.DamageCalc.dealSkillDamage(enemyRaMain, allyMain, 100f, com.myriad.combat.DamageCalc.Kind.MAGIC, 0);
                float magicTaken = hp0 - allyMain.getHealth();
                h.assertTrue(Math.abs(magicTaken - 75f) < 0.3f, "R-A gives 25% non-true DR -> 75 magic dmg (got " + magicTaken + ")");
                float hp1 = allyMain.getHealth();
                com.myriad.combat.DamageCalc.dealSkillDamage(enemyRaMain, allyMain, 100f, com.myriad.combat.DamageCalc.Kind.TRUE, 0);
                float trueTaken = hp1 - allyMain.getHealth();
                h.assertTrue(Math.abs(trueTaken - 100f) < 0.3f, "R-A DR does not reduce TRUE damage (got " + trueTaken + ")");
            }
            if (t == 185) {
                // R-A 5 pulses completed (t=76..176): S=87 r=1 -> 71.1 per pulse -> 5 pulses = 355.5 main, 213.3 portal-only, 462.15 overlap
                float dMain = enemyRaMainHp - enemyRaMain.getHealth();
                float dPortal = enemyRaPortalHp - enemyRaPortal.getHealth();
                float dOverlap = enemyRaOverlapHp - enemyRaOverlap.getHealth();
                h.assertTrue(Math.abs(dMain - 355.5f) < 0.6f, "R-A main 5 pulses deal 355.5 (got " + dMain + ")");
                h.assertTrue(Math.abs(dPortal - 213.3f) < 0.5f, "R-A portal resonance 5 pulses deal 213.3 (got " + dPortal + ")");
                h.assertTrue(Math.abs(dOverlap - 462.15f) < 0.8f, "R-A main+portal overlap 5 pulses deal 462.15 (got " + dOverlap + ")");
            }
            if (t == 195) {
                // Death / role-switch cleanup test on xuanchenEb
                PlayerDataProvider.get(xuanchenEb).setCooldown("g1_xuanchen_n2", 0);
                castPoint(xuanchenEb, 3, origin.add(6, 0, 2));
                h.assertTrue(InkPortals.hasActivePortal(xuanchenEb), "Portal active before role-switch cleanup");
                PlayerDataProvider.get(xuanchenEb).setCharacterId("sulan");
                AbilityRuntime.clear(xuanchenEb);
                var d = PlayerDataProvider.get(xuanchenEb);
                h.assertTrue(!InkPortals.hasActivePortal(xuanchenEb)
                                && d.getBuff("g1_xuanchen_portal") == 0
                                && d.getBuff("g1_xuanchen_refract_ready") == 0
                                && d.getBuff("g1_xuanchen_pa_cd") == 0
                                && d.getBuff("g1_xuanchen_pb_cd") == 0,
                        "AbilityRuntime.clear wipes Xuanchen portals and all HUD buffs on death/role-switch/reset");
            }
        }
    }

    private void castPoint(ServerPlayer actor, int index, Vec3 point) {
        var skill = FirstGroupSkills.node(PlayerDataProvider.get(actor).getCharacterId(), index);
        aim(actor, point);
        SkillSystem.cast(actor, skill.slot());
        if (skill.needsPoint()) {
            AbilityRuntime.confirm(actor);
        }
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
            @Override public void send(Packet<?> packet) {}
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

    private Vec3 ground(int lane, int length) {
        var root = h.absolutePos(new BlockPos(4, 208 + lane * 12, 4));
        for (int x = -6; x <= 10; x++) {
            for (int z = -4; z <= length; z++) {
                var p = root.offset(x, -1, z);
                CombatChunks.prepare(h.getLevel(), p);
                floor.put(p, h.getLevel().getBlockState(p));
                h.getLevel().setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
            }
        }
        return Vec3.atBottomCenterOf(root);
    }

    private void cleanup() {
        for (var p : players) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            BaseRules.logout(p);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        floor.forEach(h.getLevel()::setBlockAndUpdate);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen, h.getLevel().getServer());
        GameManager.restore(savedGame, h.getLevel().getServer());
        TrainingMode.setEnabled(training);
        ModState.setEnabled(mod);
    }
}
