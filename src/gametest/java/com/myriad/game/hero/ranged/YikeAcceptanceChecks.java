package com.myriad.game.hero.ranged;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.yike.*;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerHealthSystem;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * 虹轨·伊珂（#265）三段精修与八构筑矩阵验收专项：
 * Lane 0: 近墙普攻防墙后闪光、虹标校准全分支、4秒到期与贯虹5跳防满层复播；
 * Lane 1: 稳态屏障30刻/2格路径阈值（原地转/直行/往返）、6格边缘增盾回蓝、8秒ICD与炮台折射回蓝；
 * Lane 2: 棱镜朝向锁定、裂纹与击碎、Q二折三档音高与分层、两镜对射防死循环、±45°吸附与柱体遮挡、飞行中拆二镜与蓄势补镜缺蓝；
 * Lane 3: E-B折射命中后才显加速、穿插W不重播出膛、R-A撞顶消散与低顶复现记录、R-B扫离/拆镜即时收线与五跳分列；
 * Lane 4: P-A/B × E-A/B × R-A/B 八构筑矩阵客观伤害与联动核验。
 */
public final class YikeAcceptanceChecks {
    private static final int TOTAL_TICKS = 360;

    private final GameTestHelper h;
    private final ServerLevel level;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final Map<UUID, List<AbilityVfxPayload>> vfxLog = new HashMap<>();
    private final Map<UUID, List<ClientboundSoundPacket>> soundLog = new HashMap<>();
    private final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
    private final com.google.gson.JsonElement savedGame = GameManager.snapshot();
    private final boolean savedMod = ModState.isEnabled();
    private final boolean savedTraining = TrainingMode.isEnabled();
    private final boolean savedNoCd = TrainingMode.isNoCooldown();
    private final boolean savedNoMana = TrainingMode.isNoMana();
    private final boolean savedNaturalRegen;
    private Map<UUID, Faction> seats;
    private boolean done;

    private YikeAcceptanceChecks(GameTestHelper h) {
        this.h = h;
        this.level = h.getLevel();
        this.savedNaturalRegen = level.getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new YikeAcceptanceChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoMana(false);
        level.getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, level.getServer());
        try {
            GameManager.create();
            var manager = GameManager.get();
            manager.setServer(level.getServer());
            var phase = GameManager.class.getDeclaredField("phase");
            phase.setAccessible(true);
            phase.set(manager, GameManager.Phase.PLAYING);
            var factions = GameManager.class.getDeclaredField("factions");
            factions.setAccessible(true);
            @SuppressWarnings("unchecked")
            var map = (Map<UUID, Faction>) factions.get(manager);
            seats = map;

            var lane0 = new Stage1BasicAndCalibrationLane(0);
            var lane1 = new Stage1SteadyBarrierLane(1);
            var lane2 = new Stage2PrismAndTwoFoldLane(2);
            var lane3 = new Stage3StanceBombardmentBeamLane(3);
            var lane4 = new EightBuildMatrixLane(4);

            for (int tick = 1; tick <= TOTAL_TICKS; tick++) {
                final int t = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        if (t % 20 == 0) {
                            for (BlockPos p : blocks.keySet()) CombatChunks.hold(level, p);
                        }
                        for (ServerPlayer p : players) {
                            p.doTick();
                            PlayerDataProvider.onPlayerTick(p);
                            AbilityRuntime.tick(p);
                            ModShieldSystem.tick(p);
                            PlayerDataProvider.get(p).tickCooldowns();
                        }
                        lane0.step(t);
                        lane1.step(t);
                        lane2.step(t);
                        lane3.step(t);
                        lane4.step(t);
                        if (t == TOTAL_TICKS) {
                            done = true;
                            cleanup();
                            System.out.println("[MYRIAD-YIKE-ACCEPTANCE] PASS: all 3 stages + 8-build matrix verified");
                            h.succeed();
                        }
                    } catch (Throwable failure) {
                        if (!done) cleanup();
                        done = true;
                        throw failure;
                    }
                });
            }
        } catch (ReflectiveOperationException e) {
            cleanup();
            throw new IllegalStateException(e);
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private ServerPlayer spawnHero(String role, Faction faction, Vec3 pos, float yaw) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var vfx = new ArrayList<AbilityVfxPayload>();
        var snd = new ArrayList<ClientboundSoundPacket>();
        vfxLog.put(p.getUUID(), vfx);
        soundLog.put(p.getUUID(), snd);
        var conn = new Connection(PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(level.getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload payload) {
                    vfx.add(payload);
                } else if (packet instanceof ClientboundSoundPacket sound) {
                    snd.add(sound);
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setPos(pos);
        p.setYRot(yaw);
        p.setXRot(0);
        p.setNoGravity(true);
        level.getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        level.getServer().getPlayerList().getPlayers().add(p);
        level.addNewPlayer(p);
        players.add(p);
        seats.put(p.getUUID(), faction);

        var d = PlayerDataProvider.get(p);
        d.setFaction(faction);
        d.setCharacterId(role);
        d.setLevel(20);
        CharacterType ct = CharacterType.byId(role);
        CharacterType.applyInitialAttributes(p, ct);
        FirstGroupGrowth.initialize(p, d);
        var hr = p.getAttribute(ModAttributes.HEALTH_REGEN);
        if (hr != null) hr.setBaseValue(0);
        var mr = p.getAttribute(ModAttributes.MANA_REGEN);
        if (mr != null) mr.setBaseValue(0);
        PlayerHealthSystem.fill(p);
        d.setMana(700);
        if ("yike".equals(role)) {
            p.getInventory().setItem(0, ModItems.HONG_LIE.get().getDefaultInstance());
            p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(30);
            d.setSkillLevel("yike_rainbow_mark", 1);
            d.setSkillLevel("yike_rainbow_shell", 1);
            d.setSkillLevel("yike_refraction_denial", 1);
            d.setSkillLevel("yike_fixed_artillery", 1);
            d.setSkillLevel("yike_distant_bombardment", 1);
        } else {
            p.getInventory().setItem(0, ModItems.SHUO_SWORD.get().getDefaultInstance());
        }
        for (int w = 0; w < 65; w++) p.doTick();
        p.setPos(pos);
        p.setDeltaMovement(Vec3.ZERO);
        d.setMana(700);
        vfx.clear();
        snd.clear();
        return p;
    }

    private Vec3 prepareLaneFloor(int laneIndex) {
        BlockPos origin = h.absolutePos(new BlockPos(8 + laneIndex * 56, 4, 8));
        CombatChunks.prepare(level, origin);
        for (int x = -8; x <= 26; x++) {
            for (int z = -8; z <= 34; z++) {
                for (int y = 0; y <= 6; y++) {
                    BlockPos bp = origin.offset(x, y, z);
                    blocks.putIfAbsent(bp, level.getBlockState(bp));
                    level.setBlockAndUpdate(bp, (y == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(origin.above());
    }

    private void aimGround(ServerPlayer p, double distance, float yaw) {
        p.setYRot(yaw);
        p.setXRot((float) Math.toDegrees(Math.atan(p.getEyeHeight() / distance)));
    }

    private void setBlockTracked(BlockPos bp, BlockState state) {
        blocks.putIfAbsent(bp, level.getBlockState(bp));
        level.setBlockAndUpdate(bp, state);
    }

    private void clearLogs(ServerPlayer p) {
        vfxLog.getOrDefault(p.getUUID(), List.of()).clear();
        soundLog.getOrDefault(p.getUUID(), List.of()).clear();
    }

    private List<AbilityVfxPayload> vfxOf(ServerPlayer p) {
        return vfxLog.getOrDefault(p.getUUID(), List.of()).stream()
                .filter(v -> v.owner() == p.getId())
                .toList();
    }

    private List<ClientboundSoundPacket> soundsOf(ServerPlayer p) {
        return soundLog.getOrDefault(p.getUUID(), List.of());
    }

    private long countSound(ServerPlayer p, String id) {
        return soundsOf(p).stream().filter(s -> id.equals(s.getSound().value().location().toString())).count();
    }

    private List<Float> soundPitches(ServerPlayer p, String prefix) {
        return soundsOf(p).stream()
                .filter(s -> s.getSound().value().location().toString().startsWith(prefix))
                .map(ClientboundSoundPacket::getPitch).toList();
    }

    /** Lane 0: 近墙普攻防墙后闪光、虹标校准全分支与 5 跳光束防满层复播。 */
    private final class Stage1BasicAndCalibrationLane {
        final Vec3 origin;
        final ServerPlayer yike, e1, e2;
        final List<BlockPos> nearWall = new ArrayList<>();

        Stage1BasicAndCalibrationLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            e1 = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 3.0), 180);
            e2 = spawnHero("sulan", Faction.DESTRUCTION, origin.add(6, 0, 6), 180);
        }

        void step(int t) {
            var d = PlayerDataProvider.get(yike);
            if (t == 1) {
                // Wall directly ahead at block z = origin.z + 1 (surface at origin.z + 0.5)
                for (int x = -1; x <= 1; x++) {
                    for (int y = 0; y <= 2; y++) {
                        BlockPos bp = BlockPos.containing(origin).offset(x, y, 1);
                        setBlockTracked(bp, Blocks.STONE.defaultBlockState());
                        nearWall.add(bp);
                    }
                }
                double wallFaceZ = BlockPos.containing(origin).getZ() + 1.0;
                yike.setPos(origin.x, origin.y, wallFaceZ - 0.20);
                yike.setYRot(0);
                yike.setXRot(0);
                e1.setPos(origin.x, origin.y, wallFaceZ + 1.8);
                e1.setHealth(e1.getMaxHealth());
                clearLogs(yike);
                YikeBasicAttack.tryFire(yike);
            }
            if (t == 3) {
                double wallFaceZ = BlockPos.containing(origin).getZ() + 1.0;
                h.assertTrue(e1.getHealth() == e1.getMaxHealth(), "Near-wall basic cannot damage target behind solid wall");
                boolean anyMuzzleBehindWall = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.BASIC)
                        .anyMatch(v -> v.from().z > wallFaceZ + 1e-4 || v.to().z > wallFaceZ + 1e-4);
                h.assertTrue(!anyMuzzleBehindWall, "Near-wall basic must never flash behind the wall");
                boolean anyFlightBehindWall = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && v.kind() == AbilityVfxGeometry.FLIGHT)
                        .anyMatch(v -> v.from().z > wallFaceZ + 1e-4 || v.to().z > wallFaceZ + 1e-4);
                h.assertTrue(!anyFlightBehindWall, "Near-wall basic spawns no wall-penetrating flight");
                for (BlockPos bp : nearWall) level.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                nearWall.clear();
                yike.setPos(origin);
                e1.setPos(origin.add(0, 0, 6));
                e1.setHealth(e1.getMaxHealth());
            }
            if (t == 6) {
                // Same paid skill twice (Q -> Q) stacks 1 -> 2 on e1.
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 18) {
                h.assertTrue(RainbowCalibration.count(yike, e1.getUUID()) == 1, "First Q applies 1 mark on e1");
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 30) {
                h.assertTrue(RainbowCalibration.count(yike, e1.getUUID()) == 2, "Repeated same skill Q stacks to 2 on e1");
                // Switch target to e2: W landing behind e2 (dist 1.5 <= 2.2) gives 1 mark, then direct Q hits e2 before prism (2 marks).
                yike.setPos(origin.add(6, 0, 2));
                aimGround(yike, 5.5, 0);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                h.assertTrue(RainbowCalibration.count(yike, e2.getUUID()) == 1
                        && RainbowCalibration.count(yike, e1.getUUID()) == 2,
                        "Target switch tracks e2 independently without erasing e1 marks");
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 42) {
                h.assertTrue(RainbowCalibration.count(yike, e2.getUUID()) == 2, "Switching paid skill W -> Q stacks e2 to 2");
            }
            if (t == 128) {
                h.assertTrue(RainbowCalibration.count(yike, e1.getUUID()) == 0
                        && RainbowCalibration.count(yike, e2.getUUID()) == 0,
                        "Both targets' calibration marks expire after 4s (80t)");
            }
            if (t == 135) {
                // 5-pulse R-B with split on a 1-mark target: pulse 1 triggers 3-mark proc ONCE; pulses 2..5 never replay mark sound!
                RefractionPrisms.clear(yike);
                yike.setPos(origin.add(0, 0, 4));
                aimGround(yike, 4.0, 0); // prism at (0,0,8) facing +Z
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin);
                e1.setPos(origin.add(0, 0, 9.2));
                e1.setHealth(e1.getMaxHealth());
                e2.setPos(origin.add(-6, 0, -6));
                RainbowCalibration.clear(yike);
                yike.setYRot(0);
                yike.setXRot(0);
                // Put 1 mark on e1 via direct non-refracted Q from behind prism? Better: put e1 at (0,0,5) for 1 mark, then move to (0,0,9.2)!
                e1.setPos(origin.add(0, 0, 5));
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 150) {
                h.assertTrue(RainbowCalibration.count(yike, e1.getUUID()) == 1, "e1 primed with 1 mark before R-B");
                e1.setPos(origin.add(0, 0, 9.2));
                e1.setHealth(e1.getMaxHealth());
                d.setSkillLevel("yike_distant_bombardment", 0);
                d.setSkillLevel("yike_prismatic_beam", 1);
                d.setCooldown("yike_refraction_denial", 120);
                d.setCooldown("yike_prismatic_beam", 0);
                d.setMana(700);
                clearLogs(yike);
                SkillSystem.cast(yike, 3); // 12t windup -> active 162 -> 5 pulses at 172..212 -> ends 212
            }
            if (t == 220) {
                h.assertTrue(!PrismaticBeam.active(yike), "R-B finished all 5 pulses");
                h.assertTrue(RainbowCalibration.count(yike, e1.getUUID()) == 0, "Pulse 1 split (+2) procced 3-stack calibration");
                h.assertTrue(d.getCooldown("yike_refraction_denial") <= 20, "3-stack proc refunded 40t W CD");
                long markSounds = countSound(yike, "myriad:yike_mark");
                long markBursts = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.MARK_BURST)
                        .count();
                h.assertTrue(markSounds == 1 && markBursts == 1,
                        "5-pulse beam triggers mark burst sound & VFX strictly once, not every pulse: sounds="
                                + markSounds + " bursts=" + markBursts);
            }
        }
    }

    /** Lane 1: 稳态屏障 30刻/2格路径阈值（原地转向/直行/往返）、6格边缘与炮台折射回蓝。 */
    private final class Stage1SteadyBarrierLane {
        final Vec3 origin;
        final ServerPlayer yike, enemy;
        float manaBeforeFar, manaBeforeNear, manaBeforeTurret;

        Stage1SteadyBarrierLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            enemy = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 12), 180);
            var d = PlayerDataProvider.get(yike);
            d.setSkillLevel("yike_rainbow_mark", 0);
            d.setSkillLevel("yike_steady_barrier", 1);
        }

        void step(int t) {
            var d = PlayerDataProvider.get(yike);
            // 1..31: turning in place (yaw rotates, position fixed) for full 30t window
            if (t >= 1 && t <= 31) {
                yike.setYRot((t * 12f) % 360f);
            }
            if (t == 32) {
                h.assertTrue(SteadyBarrier.ready(yike), "Turning in place keeps cumulative horizontal path at 0 (ready)");
            }
            // 33..52: straight walk 1.90 blocks (<= 2.0)
            if (t >= 33 && t <= 52) {
                yike.setPos(origin.add((t - 32) * 0.095, 0, 0));
            }
            if (t == 53) {
                h.assertTrue(SteadyBarrier.ready(yike), "Straight walk 1.90b in 30t stays <= 2.0b threshold (ready)");
            }
            // 54..73: back-and-forth walk 1.15 out + 1.15 back = 2.30 > 2.0 returning to exact start!
            if (t >= 54 && t <= 63) {
                yike.setPos(origin.add(1.90 + (t - 53) * 0.115, 0, 0));
            } else if (t >= 64 && t <= 73) {
                yike.setPos(origin.add(1.90 + (73 - t) * 0.115, 0, 0));
            }
            if (t == 74) {
                h.assertTrue(!SteadyBarrier.ready(yike), "Back-and-forth walk returning to start exceeds 2.0b cumulative path (not ready)");
                // Place prism at (0, 0, 6.20) while not ready (so ICD is NOT consumed), then return to origin (dist = 6.20 > 6.0).
                yike.setPos(origin.add(0, 0, 2.20));
                aimGround(yike, 4.0, 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                yike.setPos(origin);
            }
            if (t == 110) {
                h.assertTrue(SteadyBarrier.ready(yike), "Stationary for 36t at 6.20b from prism becomes ready");
                clearLogs(yike);
                yike.setYRot(180); // shoot -Z away from prism
                yike.setXRot(0);
                manaBeforeFar = d.getMana();
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 118) {
                float shield = ModShieldSystem.value(yike);
                h.assertTrue(Math.abs(shield - 72.5f) < 0.25f,
                        "Outside 6.0b edge (6.20b) grants base shield 72.5: got=" + shield);
                h.assertTrue(Math.abs((manaBeforeFar - d.getMana()) - 35f) < 0.25f,
                        "Outside 6.0b edge grants no prism mana restore: spent=" + (manaBeforeFar - d.getMana()));
                boolean baseRadius = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.BARRIER)
                        .anyMatch(v -> v.radius() < 0.78f);
                h.assertTrue(baseRadius, "Base barrier emits non-boosted visual radius");
                h.assertTrue(SteadyBarrier.cooldown(yike) >= 150, "8s (160t) ICD started");
            }
            if (t == 270) {
                // Still on ICD (ends ~275): place prism at (0, 0, 5.95) (<= 6.0b edge!)
                RefractionPrisms.clear(yike);
                ModShieldSystem.clearFor(yike);
                yike.setPos(origin.add(0, 0, 1.95));
                aimGround(yike, 4.0, 0);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                yike.setPos(origin);
            }
            if (t == 306) {
                h.assertTrue(SteadyBarrier.ready(yike), "Ready after 8s ICD and stationary 36t at 5.95b from prism");
                clearLogs(yike);
                yike.setYRot(180);
                yike.setXRot(0);
                manaBeforeNear = d.getMana();
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 314) {
                float shield = ModShieldSystem.value(yike);
                h.assertTrue(Math.abs(shield - 72.5f * 1.30f) < 0.25f,
                        "Inside 6.0b edge (5.95b) grants +30% boosted shield (94.25): got=" + shield);
                h.assertTrue(Math.abs((manaBeforeNear - d.getMana()) - 25f) < 0.25f,
                        "Inside 6.0b edge restores 10 mana (net Q cost 25): spent=" + (manaBeforeNear - d.getMana()));
                boolean boostedRadius = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.BARRIER)
                        .anyMatch(v -> v.radius() > 0.80f);
                h.assertTrue(boostedRadius, "Boosted barrier emits upgraded visual radius");
                // Now enter E-A while P-B is STILL on 160t ICD, fire refracted Q through prism at enemy -> must STILL restore +10 mana!
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_fixed_artillery", 0);
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 2); // 9t windup -> enters at 323
            }
            if (t == 324) {
                h.assertTrue(YikeStance.active(yike) && SteadyBarrier.cooldown(yike) > 100, "In E-A while P-B is on ICD");
                manaBeforeTurret = d.getMana();
                SkillSystem.cast(yike, 0); // fires at 329, refracts through (0,0,5.95) -> hits enemy at (0,0,12) by ~336
            }
            if (t == 348) {
                h.assertTrue(Math.abs((manaBeforeTurret - d.getMana()) - 25f) < 0.25f,
                        "Turret refracted hit restores +10 mana even during P-B ICD: spent=" + (manaBeforeTurret - d.getMana()));
            }
        }
    }

    /** Lane 2: 棱镜锁定/裂纹/击碎、二折三档音高、两镜对射防死循环、±45°吸附与柱体遮挡、飞行中拆二镜与蓄势补镜缺蓝。 */
    private final class Stage2PrismAndTwoFoldLane {
        final Vec3 origin;
        final ServerPlayer yike, enemy, eAlt;
        final List<BlockPos> pillar = new ArrayList<>();
        RefractionPrisms.Prism midFlightP2;
        float hpBeforeDouble;

        Stage2PrismAndTwoFoldLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            enemy = spawnHero("shuo", Faction.DESTRUCTION, origin.add(8, 0, 18), 180);
            eAlt = spawnHero("sulan", Faction.DESTRUCTION, origin.add(-6, 0, -6), 180);
        }

        void step(int t) {
            var d = PlayerDataProvider.get(yike);
            if (t == 1) {
                // Deploy prism facing +X, then turn 180 deg and change elevation -> prism forward stays locked!
                yike.setPos(origin.add(-4, 0, 8));
                aimGround(yike, 4.0, -90);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                var p1 = RefractionPrisms.active(yike).getFirst();
                yike.setPos(origin.add(0, 2.0, 0));
                yike.setYRot(90);
                yike.setXRot(-30);
                h.assertTrue(p1.forward().x > 0.99 && Math.abs(p1.forward().y) < 1e-6 && Math.abs(p1.forward().z) < 1e-6,
                        "Prism locks horizontal forward regardless of later player turn/elevation: " + p1.forward());

                // 1st enemy hit -> cracked visual (radius < 1.0); 2nd enemy hit -> shatter visual & removal!
                clearLogs(yike);
                enemy.setPos(p1.pos().add(0, 0, -2));
                enemy.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, p1.center());
                enemy.attack(p1.hitbox());
                h.assertTrue(p1.hitsTaken() == 1 && RefractionPrisms.count(yike) == 1, "1st hit cracks prism");
                boolean crackedVfx = vfxOf(yike).stream()
                        .anyMatch(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.PRISM && v.radius() < 1.0f);
                h.assertTrue(crackedVfx, "1st hit emits cracked PRISM VFX (radius < 1.0)");
                var enemyCast = AbilityRuntime.context(enemy, FirstGroupSkills.node("shuo", 2));
                RefractionPrisms.onSkillArea(enemyCast, p1.pos(), 2.5);
                h.assertTrue(RefractionPrisms.count(yike) == 0, "2nd hit shatters prism");
                boolean shatterVfx = vfxOf(yike).stream()
                        .anyMatch(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.PRISM_SHATTER);
                h.assertTrue(shatterVfx, "2nd hit emits PRISM_SHATTER VFX");
            }
            if (t == 10) {
                // Two-fold Q: P1 at (0,0,8) facing +X, P2 at (8,0,8) facing +Z, enemy at (8,0,18).
                RefractionPrisms.clear(yike);
                RainbowCalibration.clear(yike);
                enemy.setPos(origin.add(8, 0, 18));
                enemy.setHealth(enemy.getMaxHealth());
                hpBeforeDouble = enemy.getHealth();
                yike.setPos(origin.add(-4, 0, 8));
                aimGround(yike, 4.0, -90);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin.add(8, 0, 4));
                aimGround(yike, 4.0, 0);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                d.setMana(700);
                clearLogs(yike);
                SkillSystem.cast(yike, 0);
            }
            if (t == 36) {
                double mitigate = 100.0 / (100.0 + enemy.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
                float expectedDouble = (float) (111.5 * 1.37 * mitigate);
                float lost = hpBeforeDouble - enemy.getHealth();
                h.assertTrue(Math.abs(lost - expectedDouble) < 0.35f,
                        "Two-fold Q hits enemy at (8,0,18) for +37% mitigated damage: got=" + lost + " expected=" + expectedDouble);
                var shotPitches = soundPitches(yike, "myriad:yike_shot_");
                var refractPitches = soundPitches(yike, "myriad:yike_mark");
                h.assertTrue(!shotPitches.isEmpty() && refractPitches.size() >= 2,
                        "Expected shot + 2 refraction pitches: shot=" + shotPitches + " refract=" + refractPitches);
                float p0 = shotPitches.getFirst(), p1 = refractPitches.get(0), p2 = refractPitches.get(1);
                h.assertTrue(p0 < p1 - 0.1f && p1 < p2 - 0.1f,
                        "Three distinct ascending pitches for muzzle / 1st / 2nd refraction: " + p0 + " < " + p1 + " < " + p2);
                boolean hasNormal = vfxOf(yike).stream().anyMatch(v -> v.kind() == AbilityVfxGeometry.FLIGHT && YikeVfxGeometry.signal(v) == 0);
                boolean hasRefr1 = vfxOf(yike).stream().anyMatch(v -> v.kind() == AbilityVfxGeometry.FLIGHT && YikeVfxGeometry.signal(v) == YikeVfx.SHELL_REFRACT_1);
                boolean hasRefr2 = vfxOf(yike).stream().anyMatch(v -> v.kind() == AbilityVfxGeometry.FLIGHT && YikeVfxGeometry.signal(v) == YikeVfx.SHELL_REFRACT_2);
                h.assertTrue(hasNormal && hasRefr1 && hasRefr2,
                        "Two-fold Q emits distinct flight tiers: normal=" + hasNormal + " r1=" + hasRefr1 + " r2=" + hasRefr2);
            }
            if (t == 40) {
                // Two facing prisms (P1 at z=6 facing +Z, P2 at z=12 facing -Z): MUST cap at 2 refractions (no infinite loop!).
                RefractionPrisms.clear(yike);
                enemy.setPos(origin.add(-6, 0, -6));
                yike.setPos(origin.add(0, 0, 2));
                aimGround(yike, 4.0, 0); // P1 at (0,0,6) facing +Z
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin.add(0, 0, 16));
                aimGround(yike, 4.0, 180); // P2 at (0,0,12) facing -Z
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                d.setMana(700);
                clearLogs(yike);
                SkillSystem.cast(yike, 0);
            }
            if (t == 75) {
                long refractBursts = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.REFRACT_BURST)
                        .count();
                h.assertTrue(refractBursts == 2, "Two facing prisms cap at 2 refractions (no infinite loop): got=" + refractBursts);
            }
            if (t == 80) {
                // +-45 deg soft-aim test A: target at 52 deg outside cone -> NOT snapped!
                RefractionPrisms.clear(yike);
                yike.setPos(origin.add(-4, 0, 8));
                aimGround(yike, 4.0, -90); // P1 at (0,0,8) facing +X
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                enemy.setPos(origin.add(6, 0, 15.6)); // atan2(7.6, 6) = 51.7 deg > 45 deg
                enemy.setHealth(enemy.getMaxHealth());
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 104) {
                h.assertTrue(enemy.getHealth() == enemy.getMaxHealth(), "Target at 52 deg outside +-45 deg cone is not snapped");
                // Test B: target at 20.5 deg INSIDE cone, occluded by a stone pillar -> NOT snapped!
                enemy.setPos(origin.add(8, 0, 11));
                enemy.setHealth(enemy.getMaxHealth());
                for (int x = 3; x <= 5; x++) {
                    for (int z = 9; z <= 10; z++) {
                        for (int y = 0; y <= 2; y++) {
                            BlockPos bp = BlockPos.containing(origin).offset(x, y, z);
                            setBlockTracked(bp, Blocks.STONE.defaultBlockState());
                            pillar.add(bp);
                        }
                    }
                }
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 128) {
                h.assertTrue(enemy.getHealth() == enemy.getMaxHealth(), "Pillar-occluded target inside +-45 deg cone is not snapped");
                // Test C: remove pillar, target at 37.8 deg inside cone -> snapped and hit!
                for (BlockPos bp : pillar) level.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                pillar.clear();
                enemy.setPos(origin.add(8, 0, 14.2)); // atan2(6.2, 8) = 37.8 deg <= 45 deg
                enemy.setHealth(enemy.getMaxHealth());
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 152) {
                h.assertTrue(enemy.getHealth() < enemy.getMaxHealth(), "Unobstructed target at 37.8 deg inside +-45 deg cone is soft-aimed and hit");
            }
            if (t == 160) {
                // Mid-flight shatter of 2nd prism: P1 at (0,0,8) facing +X, P2 at (10,0,8) facing +Z.
                // eAlt at (14,0,8) straight along leg 1; enemy at (10,0,15) along P2's outbound +Z.
                RefractionPrisms.clear(yike);
                yike.setPos(origin.add(-4, 0, 8));
                aimGround(yike, 4.0, -90);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin.add(10, 0, 4));
                aimGround(yike, 4.0, 0);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                midFlightP2 = RefractionPrisms.active(yike).getLast();

                eAlt.setPos(origin.add(14, 0, 8));
                eAlt.setHealth(eAlt.getMaxHealth());
                enemy.setPos(origin.add(10, 0, 19)); // 47.7 deg > 45 deg from P1, directly on P2's +Z axis
                enemy.setHealth(enemy.getMaxHealth());

                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0); // fires tick 165, hits P1 ~170, reaches x=10 around ~175
            }
            if (t == 171 && midFlightP2 != null) {
                RefractionPrisms.removePrism(yike, midFlightP2, true);
            }
            if (t == 195) {
                h.assertTrue(eAlt.getHealth() < eAlt.getMaxHealth() && enemy.getHealth() == enemy.getMaxHealth(),
                        "Shattering P2 mid-flight keeps leg 1 straight into eAlt and prevents leg 2 into enemy");
            }
            if (t == 200) {
                // Windup W drains mana below Q's 35 cost -> W succeeds, unpaid Q cancels without muzzle/CD!
                RefractionPrisms.clear(yike);
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                d.setCooldown("yike_refraction_denial", 0);
                d.setMana(60);
                clearLogs(yike);
                SkillSystem.cast(yike, 0);
            }
            if (t == 202) {
                aimGround(yike, 5.0, 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
            }
            if (t == 208) {
                long muzzles = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.MUZZLE).count();
                h.assertTrue(RefractionPrisms.count(yike) == 1 && Math.abs(d.getMana() - 10f) < 0.1f
                        && d.getCooldown("yike_rainbow_shell") == 0 && muzzles == 0,
                        "Mid-windup W succeeded (mana 60->10), starving unpaid Q cleanly with 0 CD & 0 muzzle");
            }
        }
    }

    /** Lane 3: E-B 折射后才显加速 & 穿插W不重播出膛、R-A 撞顶消散与低顶核验、R-B 即时收线与五跳分列。 */
    private final class Stage3StanceBombardmentBeamLane {
        final Vec3 origin;
        final ServerPlayer yike, eMain, eSplit, eOverlap, eWall;
        final List<BlockPos> tempBlocks = new ArrayList<>();
        long muzzlesBeforeW, shotsBeforeW;
        int splitIdNeg, splitIdPos;
        int sweepSplitNeg, sweepSplitPos;
        float hpMainPrev, hpSplitPrev, hpOverlapPrev;
        int overlapPulseHits;

        Stage3StanceBombardmentBeamLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            eMain = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 5), 180);
            eSplit = spawnHero("sulan", Faction.DESTRUCTION, origin.add(6, 0, 8), 180);
            eOverlap = spawnHero("luoxia", Faction.DESTRUCTION, origin.add(-6, 0, -6), 180);
            eWall = spawnHero("keheng", Faction.DESTRUCTION, origin.add(-6, 0, -4), 180);
            var d = PlayerDataProvider.get(yike);
            d.setSkillLevel("yike_fixed_artillery", 0);
            d.setSkillLevel("yike_mobile_array", 1);
        }

        void step(int t) {
            var d = PlayerDataProvider.get(yike);
            if (t == 1) {
                // Place prism at (0,0,8) facing +X, then enter E-B
                yike.setPos(origin.add(-4, 0, 8));
                aimGround(yike, 4.0, -90);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_mobile_array", 0);
                SkillSystem.cast(yike, 2); // active at t=8
            }
            if (t == 9) {
                // Non-refracted E-B shot into eMain at (0,0,5) -> NO MOBILE_HASTE VFX!
                clearLogs(yike);
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (t == 22) {
                boolean haste = vfxOf(yike).stream()
                        .anyMatch(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.MOBILE_HASTE);
                h.assertTrue(!haste, "Non-refracted E-B hit must NOT show mobile haste VFX");
                // Interleave W during E-B -> must NOT replay muzzle or shot sound!
                muzzlesBeforeW = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && (YikeVfxGeometry.signal(v) == YikeVfx.MUZZLE || YikeVfxGeometry.signal(v) == YikeVfx.LAST_MUZZLE)).count();
                shotsBeforeW = soundsOf(yike).stream()
                        .filter(s -> s.getSound().value().location().toString().startsWith("myriad:yike_shot_")).count();
                aimGround(yike, 4.0, -90);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
            }
            if (t == 25) {
                long muzzlesAfterW = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && (YikeVfxGeometry.signal(v) == YikeVfx.MUZZLE || YikeVfxGeometry.signal(v) == YikeVfx.LAST_MUZZLE)).count();
                long shotsAfterW = soundsOf(yike).stream()
                        .filter(s -> s.getSound().value().location().toString().startsWith("myriad:yike_shot_")).count();
                h.assertTrue(muzzlesAfterW == muzzlesBeforeW && shotsAfterW == shotsBeforeW,
                        "Interleaving W in stance never replays muzzle VFX or shot audio");
                // Move eMain away and fire refracted E-B shot through prism (0,0,8) into eSplit (6,0,8)
                eMain.setPos(origin.add(-6, 0, -6));
                yike.setYRot(0);
                yike.setXRot(0);
            }
            if (t == 42) {
                clearLogs(yike);
                SkillSystem.cast(yike, 0); // nextShot ready (14+27=41)
            }
            if (t == 60) {
                boolean haste = vfxOf(yike).stream()
                        .anyMatch(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.MOBILE_HASTE);
                var mod = yike.getAttribute(Attributes.MOVEMENT_SPEED)
                        .getModifier(net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad", "yike_stance_movement"));
                h.assertTrue(haste && mod != null && Math.abs(mod.amount() - (-0.15)) < 1e-4,
                        "Refracted E-B hit displays mobile haste VFX and raises speed to 85%");
            }
            if (t == 65) {
                // R-A ceiling collision test: build stone ceiling at y+2 over z=4..9 (sightline to z=12 stays below y+2, parabolic apex ~2.95 hits ceiling!)
                YikeStance.exit(yike, "manual");
                RefractionPrisms.clear(yike);
                for (int x = -2; x <= 2; x++) {
                    for (int z = 4; z <= 9; z++) {
                        BlockPos bp = BlockPos.containing(origin).offset(x, 2, z);
                        setBlockTracked(bp, Blocks.STONE.defaultBlockState());
                        tempBlocks.add(bp);
                    }
                }
                eMain.setPos(origin.add(0, 0, 12));
                eMain.setHealth(eMain.getMaxHealth());
                yike.setPos(origin);
                aimGround(yike, 12.0, 0);
                d.setCooldown("yike_distant_bombardment", 0);
                d.setMana(700);
                clearLogs(yike);
                SkillSystem.cast(yike, 3);
                AbilityRuntime.confirm(yike);
            }
            if (t == 100) {
                boolean dissipated = vfxOf(yike).stream()
                        .anyMatch(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.DISSIPATE);
                h.assertTrue(eMain.getHealth() == eMain.getMaxHealth() && dissipated,
                        "R-A heavy shell hitting ceiling dissipates early with 0 landing damage");
                for (BlockPos bp : tempBlocks) level.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                tempBlocks.clear();
            }
            if (t == 105) {
                // R-A low-ceiling audit (1-block headroom at target): records runtime vs yike.json standing-ground wording without altering rules.
                BlockPos lowRoof = BlockPos.containing(origin).offset(0, 1, 8);
                setBlockTracked(lowRoof, Blocks.STONE.defaultBlockState());
                tempBlocks.add(lowRoof);
                yike.setPos(origin);
                aimGround(yike, 8.0, 0);
                d.setCooldown("yike_distant_bombardment", 0);
                d.setMana(700);
                float manaBefore = d.getMana();
                SkillSystem.cast(yike, 3);
                AbilityRuntime.confirm(yike);
                boolean acceptedLowCeiling = d.getMana() < manaBefore;
                System.out.println("[MYRIAD-YIKE-AUDIT] R-A 1-block headroom target at (0,0,8) tick=" + t
                        + " accepted=" + acceptedLowCeiling + " requiresStandingPoint="
                        + FirstGroupSkills.node("yike", 6).requiresStandingPoint());
                AbilityRuntime.cancel(yike);
                DistantBombardment.clear(yike);
                for (BlockPos bp : tempBlocks) level.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                tempBlocks.clear();
            }
            if (t == 130) {
                // R-B 5-pulse per-jump test: main-only (100%), split-only (55%), overlap (125% cap + 1 BEAM_HIT/pulse), wall-cut (0%)
                AbilityRuntime.clear(yike);
                d.setSkillLevel("yike_distant_bombardment", 0);
                d.setSkillLevel("yike_prismatic_beam", 1);
                yike.setPos(origin.add(0, 0, 4));
                aimGround(yike, 4.0, 0); // prism at (0,0,8) facing +Z
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                eMain.setPos(origin.add(0, 0, 5.0));
                eOverlap.setPos(origin.add(0, 0, 9.2));
                eSplit.setPos(origin.add(2.96, 0, 14.34));
                eWall.setPos(origin.add(-3.38, 0, 15.25));
                for (int x = -3; x <= -1; x++) {
                    for (int y = 0; y <= 2; y++) {
                        BlockPos bp = BlockPos.containing(origin).offset(x, y, 11);
                        setBlockTracked(bp, Blocks.STONE.defaultBlockState());
                        tempBlocks.add(bp);
                    }
                }
                for (var e : List.of(eMain, eOverlap, eSplit, eWall)) e.setHealth(e.getMaxHealth());
                hpMainPrev = eMain.getHealth();
                hpOverlapPrev = eOverlap.getHealth();
                hpSplitPrev = eSplit.getHealth();
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_prismatic_beam", 0);
                d.setMana(700);
                clearLogs(yike);
                SkillSystem.cast(yike, 3); // active t=142, pulses at 152, 162, 172, 182, 192
            }
            if (Set.of(153, 163, 173, 183, 193).contains(t)) {
                double mitMain = 100.0 / (100.0 + eMain.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
                double mitOverlap = 100.0 / (100.0 + eOverlap.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
                double mitSplit = 100.0 / (100.0 + eSplit.getAttributeValue(ModAttributes.MAGIC_RESISTANCE));
                float dMain = hpMainPrev - eMain.getHealth();
                float dOverlap = hpOverlapPrev - eOverlap.getHealth();
                float dSplit = hpSplitPrev - eSplit.getHealth();
                h.assertTrue(Math.abs(dMain - (float) (77.5 * mitMain)) < 0.35f,
                        "Pulse at t=" + t + " main-only = 100%: got=" + dMain);
                h.assertTrue(Math.abs(dOverlap - (float) (77.5 * 1.25 * mitOverlap)) < 0.35f,
                        "Pulse at t=" + t + " overlap capped at 125%: got=" + dOverlap);
                h.assertTrue(Math.abs(dSplit - (float) (77.5 * 0.55 * mitSplit)) < 0.35f,
                        "Pulse at t=" + t + " split-only = 55%: got=" + dSplit);
                h.assertTrue(eWall.getHealth() == eWall.getMaxHealth(), "Wall cuts split beam cleanly at t=" + t);
                hpMainPrev = eMain.getHealth();
                hpOverlapPrev = eOverlap.getHealth();
                hpSplitPrev = eSplit.getHealth();
                overlapPulseHits++;
            }
            if (t == 196) {
                h.assertTrue(overlapPulseHits == 5 && !PrismaticBeam.active(yike), "All 5 beam jumps verified individually");
                long overlapHitVfx = vfxOf(yike).stream()
                        .filter(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.BEAM_HIT
                                && v.anchor() == eOverlap.getId())
                        .count();
                h.assertTrue(overlapHitVfx == 5,
                        "Overlap zone emits strictly 1 hit peak per pulse (5 total): got=" + overlapHitVfx);
                for (BlockPos bp : tempBlocks) level.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                tempBlocks.clear();
            }
            // Instant split-beam cancel on prism shatter (t=205..225) and sweep-off (t=230..270)
            if (t == 205) {
                RefractionPrisms.clear(yike);
                yike.setPos(origin.add(0, 0, 4));
                aimGround(yike, 4.0, 0);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                var prism = RefractionPrisms.active(yike).getFirst();
                splitIdNeg = 200000 + prism.id() * 2;
                splitIdPos = 200000 + prism.id() * 2 + 1;
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_prismatic_beam", 0);
                d.setMana(700);
                clearLogs(yike);
                SkillSystem.cast(yike, 3); // active t=217
            }
            if (t == 219) {
                boolean hasSplit = vfxOf(yike).stream()
                        .anyMatch(v -> v.theme() == YikeVfx.THEME && YikeVfxGeometry.signal(v) == YikeVfx.SPLIT_BEAM
                                && v.instance() == splitIdNeg);
                h.assertTrue(hasSplit, "Sweeping prism emits SPLIT_BEAM signal");
                var prism = RefractionPrisms.active(yike).getFirst();
                RefractionPrisms.removePrism(yike, prism, true);
            }
            if (t == 221) {
                boolean cancelledNeg = vfxOf(yike).stream()
                        .anyMatch(v -> v.kind() == AbilityVfxGeometry.CANCEL && v.instance() == splitIdNeg);
                boolean cancelledPos = vfxOf(yike).stream()
                        .anyMatch(v -> v.kind() == AbilityVfxGeometry.CANCEL && v.instance() == splitIdPos);
                h.assertTrue(cancelledNeg && cancelledPos,
                        "Shattering prism immediately cancels both split beam instances");
                // Now deploy a fresh prism for sweep-off instant retraction test while beam is still active!
                var prism = RefractionPrisms.spawn(AbilityRuntime.context(yike, FirstGroupSkills.node("yike", 3)),
                        origin.add(0, 0, 8), new Vec3(0, 0, 1));
                sweepSplitNeg = 200000 + prism.id() * 2;
                sweepSplitPos = 200000 + prism.id() * 2 + 1;
            }
            if (t == 224) {
                // Sweep beam away to +90 deg (45 deg/sec -> leaves prism width within ~6 ticks)
                yike.setYRot(90);
            }
            if (t == 238) {
                boolean sweepCancelNeg = vfxOf(yike).stream()
                        .anyMatch(v -> v.kind() == AbilityVfxGeometry.CANCEL && v.instance() == sweepSplitNeg);
                boolean sweepCancelPos = vfxOf(yike).stream()
                        .anyMatch(v -> v.kind() == AbilityVfxGeometry.CANCEL && v.instance() == sweepSplitPos);
                h.assertTrue(sweepCancelNeg && sweepCancelPos,
                        "Sweeping main beam off prism immediately retracts both split beam instances");
            }
        }
    }

    /** Lane 4: 八构筑矩阵（P-A/B × E-A/B × R-A/B，Lv4, S=87, 0 魔抗）并行完整连招与联动核验。 */
    private final class EightBuildMatrixLane {
        final ServerPlayer[] yikes = new ServerPlayer[8];
        final ServerPlayer[] dummies = new ServerPlayer[8];
        final Vec3[] origins = new Vec3[8];
        final float[] hpStart = new float[8];
        final float[] peakShield = new float[8];
        final boolean[] sawMobileHaste = new boolean[8];

        EightBuildMatrixLane(int startLaneIdx) {
            for (int b = 0; b < 8; b++) {
                boolean pB = (b & 4) != 0;
                boolean eB = (b & 2) != 0;
                boolean rB = (b & 1) != 0;
                origins[b] = prepareLaneFloor(startLaneIdx + b);
                yikes[b] = spawnHero("yike", Faction.GUARDIAN, origins[b], 0);
                dummies[b] = spawnHero("shuo", Faction.DESTRUCTION, origins[b].add(0, 0, 9.2), 180);
                dummies[b].getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
                dummies[b].setHealth(dummies[b].getMaxHealth());
                hpStart[b] = dummies[b].getHealth();

                var d = PlayerDataProvider.get(yikes[b]);
                d.setLevel(4);
                yikes[b].getAttribute(ModAttributes.SPELL_POWER).setBaseValue(87);
                for (int i = 0; i < 8; i++) d.setSkillLevel(FirstGroupSkills.node("yike", i).getId(), 0);
                d.setSkillLevel(pB ? "yike_steady_barrier" : "yike_rainbow_mark", 2);
                d.setSkillLevel("yike_rainbow_shell", 1);
                d.setSkillLevel("yike_refraction_denial", 1);
                d.setSkillLevel(eB ? "yike_mobile_array" : "yike_fixed_artillery", 1);
                d.setSkillLevel(rB ? "yike_prismatic_beam" : "yike_distant_bombardment", 1);
                for (int i = 0; i < 8; i++) d.setCooldown(FirstGroupSkills.node("yike", i).getId(), 0);
                d.setMana(900);
            }
        }

        void step(int t) {
            for (int b = 0; b < 8; b++) {
                boolean pB = (b & 4) != 0;
                boolean eB = (b & 2) != 0;
                boolean rB = (b & 1) != 0;
                var yike = yikes[b];
                var d = PlayerDataProvider.get(yike);
                float shieldNow = ModShieldSystem.value(yike);
                if (shieldNow > peakShield[b]) peakShield[b] = shieldNow;
                var speedMod = yike.getAttribute(Attributes.MOVEMENT_SPEED)
                        .getModifier(net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad", "yike_stance_movement"));
                if (speedMod != null && Math.abs(speedMod.amount() - (-0.15)) < 1e-4) sawMobileHaste[b] = true;

                if (t == 32) {
                    // After 32 stationary ticks, SteadyBarrier is ready for P-B builds.
                    // Place prism at (0,0,7.5) facing +Z directly from origin (stays stationary so P-B triggers!).
                    aimGround(yike, 7.5, 0);
                    SkillSystem.cast(yike, 1);
                    AbilityRuntime.confirm(yike);
                    yike.setYRot(0);
                    yike.setXRot(0);
                    SkillSystem.cast(yike, 0); // Normal refracted Q
                }
                if (t == 46) {
                    d.setCooldown("yike_rainbow_shell", 0);
                    SkillSystem.cast(yike, 2); // Enter E-A (9t -> t=55) or E-B (7t -> t=53)
                }
                if (t == 57) {
                    SkillSystem.cast(yike, 0); // 1 stance refracted Q
                }
                if (t == 72) {
                    d.setCooldown("yike_distant_bombardment", 0);
                    d.setCooldown("yike_prismatic_beam", 0);
                    if (rB) {
                        yike.setYRot(0);
                        yike.setXRot(0);
                        SkillSystem.cast(yike, 3); // R-B 5 pulses sweeping prism (active t=84, ends t=134)
                    } else {
                        aimGround(yike, 8.2, 0);
                        SkillSystem.cast(yike, 3); // R-A landing on prism + dummy
                        AbilityRuntime.confirm(yike);
                    }
                }
                if (t == 145) {
                    float totalDmg = hpStart[b] - dummies[b].getHealth();
                    h.assertTrue(totalDmg > 400f, "Build " + b + " dealt expected combo damage: " + totalDmg);
                    if (pB) h.assertTrue(peakShield[b] > 100f, "P-B build " + b + " granted steady shield: " + peakShield[b]);
                    if (eB) h.assertTrue(sawMobileHaste[b], "E-B build " + b + " activated refracted mobile haste");
                    if (!rB) h.assertTrue(RefractionPrisms.count(yike) == 0, "R-A build " + b + " consumed prism for shrapnel");
                    if (rB) h.assertTrue(!PrismaticBeam.active(yike), "R-B build " + b + " completed 5 pulses");
                    System.out.printf(Locale.ROOT,
                            "[MYRIAD-YIKE-BUILD] P=%s E=%s R=%s dmg=%.1f peakShield=%.1f mobileHaste=%s%n",
                            pB ? "B" : "A", eB ? "B" : "A", rB ? "B" : "A", totalDmg, peakShield[b], sawMobileHaste[b]);
                }
            }
        }
    }

    private void cleanup() {
        for (ServerPlayer p : players) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            SilenceSystem.clearFor(p.getUUID());
            KnockbackBuffer.clear(p.getUUID());
            level.getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            level.getServer().getPlayerList().getPlayers().remove(p);
            level.removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        blocks.forEach(level::setBlockAndUpdate);
        GameManager.restore(savedGame, level.getServer());
        ModState.setEnabled(savedMod);
        TrainingMode.setEnabled(savedTraining);
        TrainingMode.setNoCooldown(savedNoCd);
        TrainingMode.setNoMana(savedNoMana);
        level.getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, savedNaturalRegen, level.getServer());
    }
}
