package com.myriad.game.hero.ranged;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.game.balance.DamageGrowthChecks;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisualLifetime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.luoxia.LuoxiaGeometry;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingActions;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 落霞精修全项验收 GameTest（#263）：
 * - Lane 0: 第一段 — 基础/高攻速/缓时逐刻甜区首尾前后松弦、0 刻关闭同步、音画确认、追霞/凝霞完整周期
 * - Lane 1: 第二段 — Q 4 秒起算/标甲标乙旧印立即退出/单次结算、W 三向与撞墙早停无误播松弦声、瞬弦四态三事件不重复
 * - Lane 2: 第三段 — E-A 0.5 秒三向、E-B 标后才亮 8 格穿透段、R-A 三轮与打断、R-B 0.85s 锁线/躲避/墙截/穿兵/第四英雄/击杀重置
 * - Lane 3: #198 最高攻速序列引擎抽检 + 异常边界与生命周期清理
 * - Lane 4: P-A/B × E-A/B × R-A/B 八构筑逐套矩阵验收
 */
public final class LuoxiaAcceptanceChecks {
    private static final int TOTAL_TICKS = 280;

    private final GameTestHelper h;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final List<Entity> extras = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final com.google.gson.JsonElement savedGame = GameManager.snapshot();
    private final boolean mod = ModState.isEnabled();
    private final boolean training = TrainingMode.isEnabled();
    private final boolean noCd = TrainingMode.isNoCooldown();
    private final boolean noMana = TrainingMode.isNoMana();
    private final boolean naturalRegen;
    private Map<UUID, Faction> seats;
    private boolean done;

    private record RecordedSound(long tick, SoundEvent sound, Vec3 pos) {}

    private LuoxiaAcceptanceChecks(GameTestHelper h) {
        this.h = h;
        this.naturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new LuoxiaAcceptanceChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoMana(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());
        try {
            List<Lane> lanes = new ArrayList<>(List.of(
                    new StageOneSweetSpotAndPassivesLane(0),
                    new StageTwoMarkStepAndInstantLane(1),
                    new StageThreeSkillsAndUltimatesLane(2),
                    new HighAsReplayAndExceptionLane(3),
                    new EightBuildsMatrixLane(4)
            ));
            for (int level : new int[]{1, 10, 20}) {
                for (String mode : List.of("normal", "sweet", "miss", "full", "yike", "shuo")) {
                    lanes.add(new BasicSeries(lanes.size() - 5, level, mode));
                }
            }

            for (int tick = 1; tick <= TOTAL_TICKS; tick++) {
                final int age = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        for (Lane lane : lanes) lane.tick(age);
                        for (ServerPlayer p : players) {
                            if (AbilityRuntime.moving(p)) p.move(MoverType.SELF, p.getDeltaMovement());
                            PlayerDataProvider.onPlayerTick(p);
                            WindWallSystem.tick(p, PlayerDataProvider.get(p));
                            AbilityRuntime.cleanup();
                        }
                        for (Lane lane : lanes) lane.afterTick(age);
                        if (age == TOTAL_TICKS) {
                            for (Lane lane : lanes) lane.verify();
                            done = true;
                            cleanup();
                            h.succeed();
                        }
                    } catch (Throwable fail) {
                        done = true;
                        cleanup();
                        if (fail instanceof RuntimeException re) throw re;
                        throw new AssertionError(fail);
                    }
                });
            }
        } catch (Throwable fail) {
            cleanup();
            if (fail instanceof RuntimeException re) throw re;
            throw new AssertionError(fail);
        }
    }

    private void cleanup() {
        for (ServerPlayer p : players) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            if (seats != null) seats.remove(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayers().remove(p);
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        for (Entity e : extras) e.discard();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        GameManager.restore(savedGame, h.getLevel().getServer());
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen, h.getLevel().getServer());
        TrainingMode.setNoCooldown(noCd);
        TrainingMode.setNoMana(noMana);
        TrainingMode.setEnabled(training);
        ModState.setEnabled(mod);
    }

    private void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private Vec3 prepareLane(int index) {
        BlockPos base = h.absolutePos(new BlockPos(8 + (index % 3) * 44, 12 + (index / 3) * 16, 4));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 36; z++) {
                for (int y = 0; y <= 5; y++) {
                    setBlock(base.offset(x, y, z), (y == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base.above());
    }

    private ServerPlayer spawnHero(String role, Faction faction, Vec3 pos,
                                   List<LuoxiaBowPosePayload> poseSink,
                                   List<AbilityVfxPayload> vfxSink,
                                   List<RecordedSound> soundSink) {
        var level = h.getLevel();
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        p.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket cp) {
                    if (poseSink != null && cp.payload() instanceof LuoxiaBowPosePayload pose) poseSink.add(pose);
                    if (vfxSink != null && cp.payload() instanceof AbilityVfxPayload vfx) vfxSink.add(vfx);
                } else if (soundSink != null && packet instanceof ClientboundSoundPacket sp) {
                    Vec3 at = new Vec3(sp.getX(), sp.getY(), sp.getZ());
                    if (at.distanceToSqr(p.position()) < 48 * 48) {
                        soundSink.add(new RecordedSound(level.getGameTime(), sp.getSound().value(), at));
                    }
                }
            }
            @Override public void send(Packet<?> packet, io.netty.channel.ChannelFutureListener listener) { send(packet); }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        level.getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        level.getServer().getPlayerList().getPlayers().add(p);
        p.setPos(pos);
        p.setNoGravity(true);
        p.setYRot(0);
        p.setXRot(0);
        level.addNewPlayer(p);
        var data = PlayerDataProvider.get(p);
        data.setFaction(faction);
        data.setCharacterId(role);
        data.setLevel(1);
        PlayerDataProvider.applyChosenCharacter(p, data);
        data.setMana(1000);
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.HEALTH_REGEN).setBaseValue(0);
        players.add(p);
        return p;
    }

    private static void zeroArmor(ServerPlayer target) {
        target.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        target.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
    }

    private static void aimAt(ServerPlayer from, Entity to) {
        Vec3 delta = to.getBoundingBox().getCenter().subtract(from.getEyePosition());
        from.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
        from.setXRot((float) Math.toDegrees(-Math.asin(Math.clamp(delta.y / Math.max(1e-6, delta.length()), -1, 1))));
    }

    private static long countSound(List<RecordedSound> log, SoundEvent event, long fromTick, long toTick) {
        return log.stream().filter(s -> s.tick >= fromTick && s.tick <= toTick && s.sound == event).count();
    }

    private interface Lane {
        void tick(int age);
        default void afterTick(int age) {}
        void verify();
    }

    /**
     * Lane 0 (第一段):
     * 1) 0.7 AS 基准逐刻 7 行动刻甜区 (open-1 早松 / open 首刻 / close-1 末刻 / close 过窗) + 声画回执
     * 2) 2.8 AS (rate=4.0) 6 真实刻保底 + 离开甜区当刻 (0 刻延迟!) 立刻发 Pose 关闭同步
     * 3) 0.5x 缓时拉长至 14 真实刻甜区
     * 4) 追霞续弦 (0.55s 基准、流霞+2、换目标降 1、4 秒过期) 与 凝霞满弓 (1s 基准、-20% 移速、26 格远距、双缺血斩杀)
     */
    private final class StageOneSweetSpotAndPassivesLane implements Lane {
        final List<LuoxiaBowPosePayload> basePoses = new ArrayList<>();
        final List<RecordedSound> baseSounds = new ArrayList<>();
        final List<LuoxiaBowPosePayload> highPoses = new ArrayList<>();
        final ServerPlayer baseArcher, baseTarget, highArcher, highTarget, steadyArcher, steadyTarget;
        final List<Integer> baseSweetAges = new ArrayList<>();
        final List<Integer> highSweetAges = new ArrayList<>();
        final List<Integer> slowSweetAges = new ArrayList<>();
        long highCloseGameTick = -1;
        float dmgEarly, dmgOpen, dmgLast, dmgLate;
        int wCdBeforeOpen, wCdAfterOpen, wCdBeforeLate, wCdAfterLate;
        long openReleaseTick = -1, openHitWindowStart = -1;
        double steadyFullMs = -1, steadyReleasedMs = -1;
        float steadyExec75, steadyExec25;

        StageOneSweetSpotAndPassivesLane(int idx) {
            Vec3 o = prepareLane(idx);
            baseArcher = spawnHero("luoxia", Faction.GUARDIAN, o, basePoses, null, baseSounds);
            baseTarget = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 6), null, null, null);
            zeroArmor(baseTarget);
            var bd = PlayerDataProvider.get(baseArcher);
            bd.setSkillLevel(FirstGroupSkills.node("luoxia", 0).getId(), 1); // P-A
            bd.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W

            highArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(3.5, 0, 0), highPoses, null, null);
            highTarget = spawnHero("shuo", Faction.DESTRUCTION, o.add(3.5, 0, 6), null, null, null);
            zeroArmor(highTarget);
            highArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(2.8);

            steadyArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(-3.5, 0, 0), null, null, null);
            steadyTarget = spawnHero("shuo", Faction.DESTRUCTION, o.add(-3.5, 0, 25.5), null, null, null);
            zeroArmor(steadyTarget);
            PlayerDataProvider.get(steadyTarget).setModMaxHealth(2000f);
            steadyTarget.getAttribute(Attributes.MAX_HEALTH).setBaseValue(2000.0);
            steadyTarget.setHealth(2000f);
            PlayerDataProvider.get(steadyArcher).setSkillLevel(FirstGroupSkills.node("luoxia", 1).getId(), 1); // P-B
            steadyArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
        }

        @Override
        public void tick(int age) {
            long gt = h.getLevel().getGameTime();
            // --- A) 基础 0.7 AS 完整扫测甜区窗口: age 1 按下 -> age 12..18 (7 ticks), age 19 关闭 ---
            if (age == 1) {
                baseArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                LuoxiaBow.input(baseArcher, LuoxiaBow.PRESS, 1);
                // 同步启动满攻速 2.0 AS (受 ModAttributes.MAX_ATTACK_SPEED 封顶, rate=2.857): age 1 按下 -> age 5..10 (6 ticks), age 11 关闭!
                LuoxiaBow.input(highArcher, LuoxiaBow.PRESS, 1);
            }
            if (age == 11) {
                highCloseGameTick = gt;
                // 验证高攻速离开后松手 = 普通箭
                LuoxiaBow.input(highArcher, LuoxiaBow.RELEASE, 1);
            }
            if (age == 20) {
                LuoxiaBow.input(baseArcher, LuoxiaBow.CANCEL, 1);
                // 1) open - 1 (age 20 按下, age 30 松手 = work 10 < 11 -> EARLY)
                baseTarget.setHealth(baseTarget.getMaxHealth());
                LuoxiaBow.input(baseArcher, LuoxiaBow.PRESS, 2);
            }
            if (age == 30) {
                LuoxiaBow.input(baseArcher, LuoxiaBow.RELEASE, 2);
            }
            if (age == 38) {
                dmgEarly = baseTarget.getMaxHealth() - baseTarget.getHealth();
                // 2) open 首刻松手: age 38 按下 -> age 49 首刻甜区松手
                baseTarget.setHealth(baseTarget.getMaxHealth());
                baseArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                PlayerDataProvider.get(baseArcher).setCooldown("luoxia_slant_step", 160);
                LuoxiaBow.input(baseArcher, LuoxiaBow.PRESS, 3);
            }
            if (age == 48) {
                wCdBeforeOpen = PlayerDataProvider.get(baseArcher).getCooldown("luoxia_slant_step");
            }
            if (age == 49) {
                openReleaseTick = gt;
                openHitWindowStart = gt;
                LuoxiaBow.input(baseArcher, LuoxiaBow.RELEASE, 3);
            }
            if (age == 58) {
                dmgOpen = baseTarget.getMaxHealth() - baseTarget.getHealth();
                wCdAfterOpen = PlayerDataProvider.get(baseArcher).getCooldown("luoxia_slant_step");
                // 3) close - 1 末刻松手: 清追霞层恢复 0.7 AS -> age 58 按下 -> age 69 开, age 75 末刻松手
                AbilityRuntime.clear(baseArcher);
                baseArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                baseTarget.setHealth(baseTarget.getMaxHealth());
                LuoxiaBow.input(baseArcher, LuoxiaBow.PRESS, 4);
            }
            if (age == 75) {
                h.assertTrue(LuoxiaBow.inSweetSpot(baseArcher), "Base AS last sweet tick (open+6) is still active");
                LuoxiaBow.input(baseArcher, LuoxiaBow.RELEASE, 4);
            }
            if (age == 84) {
                dmgLast = baseTarget.getMaxHealth() - baseTarget.getHealth();
                // 4) close 过窗松手: 清层恢复 0.7 AS -> age 84 按下 -> age 95 开, age 102 过窗松手
                AbilityRuntime.clear(baseArcher);
                baseArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                baseTarget.setHealth(baseTarget.getMaxHealth());
                PlayerDataProvider.get(baseArcher).setCooldown("luoxia_slant_step", 160);
                LuoxiaBow.input(baseArcher, LuoxiaBow.PRESS, 5);
            }
            if (age == 101) {
                wCdBeforeLate = PlayerDataProvider.get(baseArcher).getCooldown("luoxia_slant_step");
            }
            if (age == 102) {
                LuoxiaBow.tick(baseArcher);
                h.assertTrue(!LuoxiaBow.inSweetSpot(baseArcher), "Base AS tick open+7 closes sweet spot");
                LuoxiaBow.input(baseArcher, LuoxiaBow.RELEASE, 5);
            }
            if (age == 112) {
                dmgLate = baseTarget.getMaxHealth() - baseTarget.getHealth();
                wCdAfterLate = PlayerDataProvider.get(baseArcher).getCooldown("luoxia_slant_step");
                // 5) 缓时 0.5x 逐刻扫测: age 112 按下, age 134..147 (14 ticks)
                AbilityRuntime.clear(baseArcher);
                baseArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                ActionTime.apply(baseArcher.getUUID(), highTarget.getUUID(), "luoxia_slow_test", 0.5, gt + 80);
                LuoxiaBow.input(baseArcher, LuoxiaBow.PRESS, 6);
            }
            if (age == 156) {
                LuoxiaBow.input(baseArcher, LuoxiaBow.CANCEL, 6);
                ActionTime.clearTarget(baseArcher.getUUID());
            }

            // --- B) P-B 凝霞满弓: 1s 基准, -20% 移速, 25.5 格远距, 75% HP vs 25% HP 双斩杀校验 ---
            if (age == 2) {
                steadyTarget.setHealth(steadyTarget.getMaxHealth() * 0.75f);
                LuoxiaBow.input(steadyArcher, LuoxiaBow.PRESS, 1);
            }
            if (age == 23) {
                steadyFullMs = steadyArcher.getAttributeValue(Attributes.MOVEMENT_SPEED);
                LuoxiaBow.input(steadyArcher, LuoxiaBow.RELEASE, 1);
            }
            if (age == 34) {
                steadyReleasedMs = steadyArcher.getAttributeValue(Attributes.MOVEMENT_SPEED);
                steadyExec75 = steadyTarget.getMaxHealth() * 0.75f - steadyTarget.getHealth();
                steadyTarget.setHealth(steadyTarget.getMaxHealth() * 0.25f);
                LuoxiaBow.input(steadyArcher, LuoxiaBow.PRESS, 2);
            }
            if (age == 55) {
                LuoxiaBow.input(steadyArcher, LuoxiaBow.RELEASE, 2);
            }
            if (age == 66) {
                steadyExec25 = steadyTarget.getMaxHealth() * 0.25f - steadyTarget.getHealth();
            }
        }

        @Override
        public void afterTick(int age) {
            if (age >= 1 && age <= 20 && LuoxiaBow.inSweetSpot(baseArcher)) baseSweetAges.add(age);
            if (age >= 1 && age <= 12 && LuoxiaBow.inSweetSpot(highArcher)) highSweetAges.add(age);
            if (age >= 112 && age <= 155 && LuoxiaBow.inSweetSpot(baseArcher)) slowSweetAges.add(age);
        }

        @Override
        public void verify() {
            h.assertTrue(baseSweetAges.size() == 7, "Base 0.7 AS sweet spot lasts exactly 7 ticks: " + baseSweetAges);
            h.assertTrue(highSweetAges.size() == 6, "High 2.8 AS sweet spot enforces 6-real-tick floor: " + highSweetAges);
            h.assertTrue(slowSweetAges.size() == 14, "Keheng 0.5x slow stretches 7 action ticks to 14 real ticks: " + slowSweetAges);
            // 回归断言: 高攻速第 6 刻结束后下一刻 (highCloseGameTick) 必须立刻发包关闭 FLAG_SWEET_SPOT (0 刻滞后!)
            boolean zeroLagClose = highPoses.stream().anyMatch(p -> p.token() == 1 && p.phase() == Phase.DRAW
                    && !p.sweetSpot() && p.tick() == highCloseGameTick);
            h.assertTrue(zeroLagClose, "High-AS sweet-spot close syncs on exact close tick (0-tick lag): " + highCloseGameTick);

            h.assertTrue(dmgEarly == 0f, "open-1 early release fires no arrow: " + dmgEarly);
            h.assertTrue(Math.abs(dmgOpen - 35.4f) < 0.3f, "open first-tick release deals sweet-spot 35.4: " + dmgOpen);
            h.assertTrue(Math.abs(dmgLast - 35.4f) < 0.3f, "close-1 last-tick release deals sweet-spot 35.4: " + dmgLast);
            h.assertTrue(Math.abs(dmgLate - 30f) < 0.3f, "close+0 past-window release deals normal 30 (no penalty): " + dmgLate);
            h.assertTrue(wCdAfterOpen <= wCdBeforeOpen - 40, "Sweet-spot hit refunds W 2s CD");
            h.assertTrue(wCdAfterLate >= wCdBeforeLate - 12, "Past-window hit does not refund W CD");

            // 音频分离验证: 甜区开窗鸣响 + 射出 + 命中 + W 返还音分别可测
            h.assertTrue(countSound(baseSounds, SoundEvents.EXPERIENCE_ORB_PICKUP, openReleaseTick - 1, openReleaseTick) >= 1,
                    "Sweet-spot open plays crisp chime on open tick");
            h.assertTrue(countSound(baseSounds, SoundEvents.ARROW_SHOOT, openReleaseTick, openReleaseTick) == 1,
                    "Release plays ARROW_SHOOT once on release tick");
            h.assertTrue(countSound(baseSounds, SoundEvents.ARROW_HIT, openHitWindowStart, openHitWindowStart + 8) >= 1,
                    "Confirmed hit plays distinct ARROW_HIT confirmation sound");
            h.assertTrue(countSound(baseSounds, SoundEvents.CROSSBOW_QUICK_CHARGE_1.value(), openHitWindowStart, openHitWindowStart + 8) >= 1,
                    "W cooldown refund plays distinct refund confirmation sound");

            // P-B 凝霞满弓验证
            h.assertTrue(Math.abs(steadyFullMs - 0.10 * 0.80) < 1e-4 && Math.abs(steadyReleasedMs - 0.10) < 1e-4,
                    "P-B applies -20% MS while full-drawn and restores on release: full=" + steadyFullMs + " after=" + steadyReleasedMs);
            float maxHp = steadyTarget.getMaxHealth();
            float exp75 = 100f * .50f * 1.18f + maxHp * 0.25f * 0.02f;
            float exp25 = 100f * .50f * 1.18f + maxHp * 0.75f * 0.02f;
            h.assertTrue(Math.abs(steadyExec75 - exp75) < 0.6f && Math.abs(steadyExec25 - exp25) < 0.6f
                            && Math.abs((steadyExec25 - steadyExec75) - maxHp * 0.01f) < 0.6f,
                    "P-B sweet execute scales accurately with missing HP: 75%=" + steadyExec75 + " 25%=" + steadyExec25);
        }
    }

    /**
     * Lane 1 (第二段):
     * 1) Q 霞痕从命中起算 4s、标甲再标乙立即发送旧印 CANCEL(instance)、普通箭 vs 流霞箭引爆、在途过期、同刻多箭与目标阵亡仅结算一次
     * 2) W 侧滑/无输入后撤/撞墙早停、半弓滑步保进度且滑步期间绝无 ARROW_SHOOT 误播、移速与 2.5s 瞬弦双状态
     * 3) 瞬弦 4 场景 (已有拉弓 / 撤步后新拉 / 末刻 t+49 / 过期 t+50) 双被动实测 + 取得瞬弦/进入甜区/实际射出三事件不重复
     */
    private final class StageTwoMarkStepAndInstantLane implements Lane {
        final List<LuoxiaBowPosePayload> poses = new ArrayList<>();
        final List<AbilityVfxPayload> vfx = new ArrayList<>();
        final List<RecordedSound> sounds = new ArrayList<>();
        final ServerPlayer archer, targetA, targetB, stepArcher, stepWallArcher, instantPa, instantPb, instTarget;
        final BlockPos wallBehind;
        int markAInstance = -1, markBInstance = -1;
        boolean oldMarkCancelled;
        int qCdNormalBefore, qCdNormalAfter, qCdSweetBefore, qCdSweetAfter;
        float dmgNormalPop, dmgExpiry, dmgSameTick;
        Vec3 stepOrigin, stepAfterBack, wallOrigin, wallAfterStop;
        long slideStartTick = -1, slideEndTick = -1;
        boolean pbInstantWorked, paInstantWorked, lastTickInstantWorked, expiredWasNotInstant, alreadyDrawPreservedInstant;
        long instGrantTick = -1, instPressTick = -1, instReleaseTick = -1;
        int pbGrant1Age = -1, pbGrant2Age = -1;

        StageTwoMarkStepAndInstantLane(int idx) {
            Vec3 o = prepareLane(idx);
            archer = spawnHero("luoxia", Faction.GUARDIAN, o, poses, vfx, sounds);
            targetA = spawnHero("shuo", Faction.DESTRUCTION, o.add(-2.5, 0, 6), null, null, null);
            targetB = spawnHero("shuo", Faction.DESTRUCTION, o.add(2.5, 0, 6), null, null, null);
            zeroArmor(targetA);
            zeroArmor(targetB);
            var ad = PlayerDataProvider.get(archer);
            ad.setSkillLevel(FirstGroupSkills.node("luoxia", 0).getId(), 1); // P-A
            ad.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1); // Q
            ad.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W
            archer.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);

            // W 滑步专测 (P-B 半弓跨越满弓，检验滑步期间不误播 ARROW_SHOOT)
            stepArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(-4, 0, 14), poses, null, sounds);
            PlayerDataProvider.get(stepArcher).setSkillLevel(FirstGroupSkills.node("luoxia", 1).getId(), 1); // P-B
            PlayerDataProvider.get(stepArcher).setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W
            stepArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
            stepOrigin = stepArcher.position();

            // W 撞墙早停专测
            stepWallArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(4, 0, 14), null, null, null);
            PlayerDataProvider.get(stepWallArcher).setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1);
            wallOrigin = stepWallArcher.position();
            wallBehind = BlockPos.containing(wallOrigin.add(0, 0, -2));
            setBlock(wallBehind, Blocks.STONE.defaultBlockState());
            setBlock(wallBehind.above(), Blocks.STONE.defaultBlockState());

            // 瞬弦 4 态专测 (P-A & P-B)
            instantPa = spawnHero("luoxia", Faction.GUARDIAN, o.add(-3, 0, 24), null, null, null);
            instantPb = spawnHero("luoxia", Faction.GUARDIAN, o.add(3, 0, 24), null, null, null);
            instTarget = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 30), null, null, null);
            zeroArmor(instTarget);
            PlayerDataProvider.get(instantPa).setSkillLevel(FirstGroupSkills.node("luoxia", 0).getId(), 1);
            PlayerDataProvider.get(instantPa).setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1);
            PlayerDataProvider.get(instantPb).setSkillLevel(FirstGroupSkills.node("luoxia", 1).getId(), 1);
            PlayerDataProvider.get(instantPb).setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1);
        }

        @Override
        public void tick(int age) {
            long gt = h.getLevel().getGameTime();
            var ad = PlayerDataProvider.get(archer);
            // --- 1) Q 标甲再标乙 -> 旧印立即 CANCEL(instance) ---
            if (age == 1) {
                aimAt(archer, targetA);
                SkillSystem.cast(archer, CharacterType.SLOT_Q);
            }
            if (age == 10) {
                markAInstance = vfx.stream()
                        .filter(p -> p.theme() == 14 && p.variant() == 2 && p.kind() == AbilityVfxGeometry.SHIELD && p.anchor() == targetA.getId())
                        .mapToInt(AbilityVfxPayload::instance).findFirst().orElse(-1);
                ad.setCooldown("luoxia_dusk_mark", 0);
                aimAt(archer, targetB);
                SkillSystem.cast(archer, CharacterType.SLOT_Q);
            }
            if (age == 20) {
                markBInstance = vfx.stream()
                        .filter(p -> p.theme() == 14 && p.variant() == 2 && p.kind() == AbilityVfxGeometry.SHIELD && p.anchor() == targetB.getId())
                        .mapToInt(AbilityVfxPayload::instance).findFirst().orElse(-1);
                oldMarkCancelled = markAInstance > 0 && vfx.stream().anyMatch(p ->
                        p.kind() == AbilityVfxGeometry.CANCEL && p.angle() == 2 && p.instance() == markAInstance);
                // 普通箭(过窗后)引爆 targetB: 不返还 Q
                targetB.setHealth(targetB.getMaxHealth());
                ad.setCooldown("luoxia_dusk_mark", 160);
                qCdNormalBefore = ad.getCooldown("luoxia_dusk_mark");
                aimAt(archer, targetB);
                LuoxiaBow.input(archer, LuoxiaBow.PRESS, 1);
            }
            if (age == 40) {
                LuoxiaBow.input(archer, LuoxiaBow.RELEASE, 1);
            }
            if (age == 48) {
                dmgNormalPop = targetB.getMaxHealth() - targetB.getHealth();
                qCdNormalAfter = ad.getCooldown("luoxia_dusk_mark");
                // 再标 targetB，用流霞箭引爆 -> 返还 Q 30 刻
                ad.setCooldown("luoxia_dusk_mark", 0);
                AbilityRuntime.clear(archer);
                archer.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                aimAt(archer, targetB);
                SkillSystem.cast(archer, CharacterType.SLOT_Q);
            }
            if (age == 58) {
                ad.setCooldown("luoxia_dusk_mark", 160);
                qCdSweetBefore = ad.getCooldown("luoxia_dusk_mark");
                LuoxiaBow.input(archer, LuoxiaBow.PRESS, 2);
            }
            if (age == 70) {
                LuoxiaBow.input(archer, LuoxiaBow.RELEASE, 2);
            }
            if (age == 78) {
                qCdSweetAfter = ad.getCooldown("luoxia_dusk_mark");
                // 同刻多箭 + 在途过期测试: 标 targetA，第 86 刻(命中)起 80 刻有效 -> 第 166 刻过期
                ad.setCooldown("luoxia_dusk_mark", 0);
                aimAt(archer, targetA);
                SkillSystem.cast(archer, CharacterType.SLOT_Q);
            }
            if (age == 90) {
                // 同刻两箭(模拟 E-A/多箭同刻命中)仅结算一次霞痕
                targetA.setHealth(targetA.getMaxHealth());
                float hp0 = targetA.getHealth();
                AbilityRuntime.hit(archer, targetA, 50, true, "", true, 0);
                AbilityRuntime.hit(archer, targetA, 50, true, "", true, 0);
                dmgSameTick = hp0 - targetA.getHealth();
            }
            if (age == 100) {
                // 重新标 targetA 测试在途过期 (mark hits ~104, expires ~184; release normal arrow at 182 so it arrives at ~185 after expiry)
                AbilityRuntime.clear(archer);
                archer.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                ad.setCooldown("luoxia_dusk_mark", 0);
                aimAt(archer, targetA);
                SkillSystem.cast(archer, CharacterType.SLOT_Q);
            }
            if (age == 162) {
                targetA.setHealth(targetA.getMaxHealth());
                LuoxiaBow.input(archer, LuoxiaBow.PRESS, 3);
            }
            if (age == 182) {
                // Released while mark is in its final ~2 ticks; arrives ~3 ticks later after mark has expired
                LuoxiaBow.input(archer, LuoxiaBow.RELEASE, 3);
            }
            if (age == 192) {
                dmgExpiry = targetA.getMaxHealth() - targetA.getHealth();
            }

            // --- 2) W 滑步三向 + 半弓跨越满弓绝无 ARROW_SHOOT ---
            if (age == 2) {
                // 半弓 P-B: age 2 按下 -> age 17 拉至 15/20 时按 W 撤步，滑步 8 刻期间 (age 17..25) 越过 20 满弓!
                LuoxiaBow.input(stepArcher, LuoxiaBow.PRESS, 1);
                SkillSystem.cast(stepWallArcher, CharacterType.SLOT_W);
            }
            if (age == 17) {
                slideStartTick = gt;
                SkillSystem.cast(stepArcher, CharacterType.SLOT_W);
            }
            if (age == 28) {
                slideEndTick = gt;
                stepAfterBack = stepArcher.position();
                wallAfterStop = stepWallArcher.position();
                // 此时 stepArcher 仍在拉弓，W 落地已赋予 2.5s 瞬弦与移速; 先取消当前拉弓，再验证下一次拉弓直入甜区!
                h.assertTrue(LuoxiaBow.drawing(stepArcher), "Half-draw Slant Step preserves bow draw (alive="
                        + stepArcher.isAlive() + " stun=" + PlayerDataProvider.get(stepArcher).getBuff("g1_stun")
                        + " chan=" + AbilityRuntime.channeling(stepArcher)
                        + " item=" + stepArcher.getMainHandItem() + ")");
                h.assertTrue(LuoxiaBow.hasInstantSweetSpot(stepArcher)
                                && PlayerDataProvider.get(stepArcher).getBuff("g1_luoxia_step_haste") > 0,
                        "W landing grants both step haste buff and 2.5s instant sweet spot");
                alreadyDrawPreservedInstant = LuoxiaBow.hasInstantSweetSpot(stepArcher);
                LuoxiaBow.input(stepArcher, LuoxiaBow.CANCEL, 1);
            }
            if (age == 30) {
                // 已有拉弓取消后再拉 -> 消费刚取得的瞬弦直接满入 P-B 甜区!
                LuoxiaBow.input(stepArcher, LuoxiaBow.PRESS, 2);
                pbInstantWorked = LuoxiaBow.inSweetSpot(stepArcher) && !LuoxiaBow.hasInstantSweetSpot(stepArcher);
                LuoxiaBow.input(stepArcher, LuoxiaBow.CANCEL, 2);
            }

            // --- 3) 瞬弦 4 场景 + 三事件分离 ---
            if (age == 120) {
                SkillSystem.cast(instantPa, CharacterType.SLOT_W);
            }
            // P-A 新拉: 立刻跳入甜区，分离取得瞬弦/进入甜区/实际射出三事件
            if (age == 132) {
                instPressTick = gt;
                LuoxiaBow.input(instantPa, LuoxiaBow.PRESS, 1);
                paInstantWorked = LuoxiaBow.inSweetSpot(instantPa) && !LuoxiaBow.hasInstantSweetSpot(instantPa);
            }
            if (age == 134) {
                instReleaseTick = gt;
                LuoxiaBow.input(instantPa, LuoxiaBow.RELEASE, 1);
            }
            // 窗口末刻 (grant + 49) 才按下仍生效; 过期 (grant + 50) 后再按不生效
            if (age == 145) {
                PlayerDataProvider.get(instantPb).setCooldown("luoxia_slant_step", 0);
                SkillSystem.cast(instantPb, CharacterType.SLOT_W);
            }
            if (pbGrant1Age > 0 && age == pbGrant1Age + 49) {
                LuoxiaBow.input(instantPb, LuoxiaBow.PRESS, 1);
                lastTickInstantWorked = LuoxiaBow.inSweetSpot(instantPb);
                LuoxiaBow.input(instantPb, LuoxiaBow.CANCEL, 1);
            }
            if (age == 210) {
                PlayerDataProvider.get(instantPb).setCooldown("luoxia_slant_step", 0);
                SkillSystem.cast(instantPb, CharacterType.SLOT_W);
            }
            if (pbGrant2Age > 0 && age == pbGrant2Age + 50) {
                LuoxiaBow.input(instantPb, LuoxiaBow.PRESS, 2);
                expiredWasNotInstant = !LuoxiaBow.inSweetSpot(instantPb);
                LuoxiaBow.input(instantPb, LuoxiaBow.CANCEL, 2);
            }
        }

        @Override
        public void afterTick(int age) {
            long gt = h.getLevel().getGameTime();
            if (age >= 120 && age <= 131 && instGrantTick < 0 && LuoxiaBow.hasInstantSweetSpot(instantPa)) {
                instGrantTick = gt;
            }
            if (age >= 145 && age <= 165 && pbGrant1Age < 0 && LuoxiaBow.hasInstantSweetSpot(instantPb)) {
                pbGrant1Age = age;
            }
            if (age >= 210 && age <= 230 && pbGrant2Age < 0 && LuoxiaBow.hasInstantSweetSpot(instantPb)) {
                pbGrant2Age = age;
            }
        }

        @Override
        public void verify() {
            h.assertTrue(markAInstance > 0 && markBInstance > 0 && markAInstance != markBInstance,
                    "Marking A then B allocates distinct visual instances");
            h.assertTrue(oldMarkCancelled, "Marking B immediately retires old mark A via CANCEL(instance)");
            // AbilityVisualLifetime 直接验证持久霞痕实例被 CANCEL 后立即判定 finished
            var sampleMark = new AbilityVfxPayload(archer.getId(), targetA.getId(), 14, 2,
                    AbilityVfxGeometry.SHIELD, Vec3.ZERO, Vec3.ZERO, .24f, 0, 5, 100, false, markAInstance);
            h.assertTrue(LuoxiaGeometry.persistent(sampleMark), "Dusk Mark is registered as persistent cancellable visual");
            var lifetime = new AbilityVisualLifetime();
            lifetime.end(new AbilityVfxPayload(archer.getId(), -1, 14, 2, AbilityVfxGeometry.CANCEL,
                    Vec3.ZERO, Vec3.ZERO, 0, 2, 1, 102, false, markAInstance), 102);
            h.assertTrue(lifetime.finished(sampleMark, 103), "Retired Dusk Mark instance is immediately culled");

            h.assertTrue(Math.abs(dmgNormalPop - 55f) < 0.6f && qCdNormalAfter >= qCdNormalBefore - 32,
                    "Normal arrow pops mark (+25) without refunding Q CD: dmg=" + dmgNormalPop);
            h.assertTrue(qCdSweetAfter <= qCdSweetBefore - 30,
                    "Sweet-spot arrow pop refunds Q 1.5s (30 ticks): before=" + qCdSweetBefore + " after=" + qCdSweetAfter);
            h.assertTrue(Math.abs(dmgSameTick - 25f) < 0.5f,
                    "Same-tick double basic hit pops Dusk Mark strictly once (+25): " + dmgSameTick);
            h.assertTrue(Math.abs(dmgExpiry - 30f) < 0.5f,
                    "Expired Dusk Mark does not detonate: " + dmgExpiry);

            h.assertTrue(stepAfterBack.z < stepOrigin.z - 3.5, "No-input W steps backward: " + (stepAfterBack.z - stepOrigin.z));
            h.assertTrue(wallAfterStop.z > wallOrigin.z - 2.2, "W stops early at solid wall: " + (wallAfterStop.z - wallOrigin.z));
            h.assertTrue(countSound(sounds, SoundEvents.ARROW_SHOOT, slideStartTick, slideEndTick) == 0,
                    "Half-draw Slant Step crossing full draw NEVER plays ARROW_SHOOT release sound during slide");
            h.assertTrue(countSound(sounds, SoundEvents.CROSSBOW_LOADING_END.value(), slideStartTick, slideEndTick) >= 1,
                    "Full draw during slide uses taut loading sound instead of release sound");

            h.assertTrue(alreadyDrawPreservedInstant && pbInstantWorked && paInstantWorked
                            && lastTickInstantWorked && expiredWasNotInstant,
                    "Instant sweet spot verified across all 4 timing states & both passives: already="
                            + alreadyDrawPreservedInstant + " pb=" + pbInstantWorked + " pa=" + paInstantWorked
                            + " last=" + lastTickInstantWorked + " exp=" + expiredWasNotInstant);
            // 三事件时间轴严格分离
            h.assertTrue(instGrantTick > 0 && instGrantTick < instPressTick && instPressTick < instReleaseTick,
                    "Three instant events separated in time: grant=" + instGrantTick + " press=" + instPressTick + " rel=" + instReleaseTick);
        }
    }

    /**
     * Lane 2 (第三段):
     * 1) E-A 0.5s 转向三次命中三目标 + P-B 下固定 +15% 攻速
     * 2) E-B 普通命中即停 (无 detail=5 穿透段) vs 标记命中亮起 detail=5 穿透段 + 首目标斩杀 + 后排 75%
     * 3) R-A 三轮窄扇节奏点、单轮同目标仅 1 次、打断不赋瞬弦
     * 4) R-B 0.85s 蓄力 vs 第 10 刻锁线与锁线音、横移躲避、实体墙截停、穿小兵+第三/第四英雄截停、击杀重置 W
     */
    private final class StageThreeSkillsAndUltimatesLane implements Lane {
        final List<LuoxiaBowPosePayload> poses = new ArrayList<>();
        final List<AbilityVfxPayload> vfx = new ArrayList<>();
        final List<RecordedSound> sounds = new ArrayList<>();
        final ServerPlayer eaArcher, eaL, eaC, eaR;
        final ServerPlayer ebArcher, ebFront, ebBack;
        final ServerPlayer raArcher, raTarget;
        final ServerPlayer rbArcher, rbH1, rbH2, rbH3, rbH4, rbDodge;
        final net.minecraft.world.entity.Mob rbMinion;
        final BlockPos rbWall;
        boolean ebNormalHadPierceTrail, ebMarkedHadPierceTrail;
        float ebNormalBackDmg, ebMarkedBackDmg;
        boolean raInterruptedNoInstant;
        boolean rbWindupBeforeLock, rbLockSoundPlayed;
        float rbMinionDmg, rbH1Dmg, rbH2Dmg, rbH3Dmg, rbH4Dmg, rbDodgeDmg, rbWallBlockedDmg;

        StageThreeSkillsAndUltimatesLane(int idx) {
            Vec3 o = prepareLane(idx);
            // E-A 三向转准星
            eaArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(-4, 0, 0), null, null, null);
            eaC = spawnHero("shuo", Faction.DESTRUCTION, o.add(-4, 0, 6), null, null, null);
            eaL = spawnHero("shuo", Faction.DESTRUCTION, o.add(-1.5, 0, 6), null, null, null);
            eaR = spawnHero("shuo", Faction.DESTRUCTION, o.add(-6.5, 0, 6), null, null, null);
            for (var t : List.of(eaC, eaL, eaR)) zeroArmor(t);
            var ead = PlayerDataProvider.get(eaArcher);
            ead.setSkillLevel(FirstGroupSkills.node("luoxia", 1).getId(), 1); // P-B (验证固定 +15% AS)
            ead.setSkillLevel(FirstGroupSkills.node("luoxia", 4).getId(), 1); // E-A

            // E-B 普通停 vs 标记穿透段
            ebArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(0, 0, 0), null, vfx, sounds);
            ebFront = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 6), null, null, null);
            ebBack = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 12), null, null, null);
            zeroArmor(ebFront);
            zeroArmor(ebBack);
            var ebd = PlayerDataProvider.get(ebArcher);
            ebd.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1); // Q
            ebd.setSkillLevel(FirstGroupSkills.node("luoxia", 5).getId(), 1); // E-B

            // R-A 打断不赋瞬弦
            raArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(4, 0, 0), null, null, null);
            raTarget = spawnHero("shuo", Faction.DESTRUCTION, o.add(4, 0, 5), null, null, null);
            zeroArmor(raTarget);
            PlayerDataProvider.get(raArcher).setSkillLevel(FirstGroupSkills.node("luoxia", 6).getId(), 1); // R-A

            // R-B 锁线/穿兵/4英雄/躲避/墙截
            rbArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(0, 0, 16), poses, vfx, sounds);
            rbMinion = h.spawn(EntityTypes.PIG, new BlockPos(4, 3, 4));
            rbMinion.setPos(o.add(0, 1.0, 19));
            rbMinion.setNoAi(true);
            rbMinion.setNoGravity(true);
            rbMinion.getAttribute(Attributes.MAX_HEALTH).setBaseValue(500);
            rbMinion.setHealth(500);
            extras.add(rbMinion);
            rbH1 = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 21), null, null, null);
            rbH2 = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 24), null, null, null);
            rbH3 = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 27), null, null, null);
            rbH4 = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 30), null, null, null);
            rbDodge = spawnHero("shuo", Faction.DESTRUCTION, o.add(3.5, 0, 22), null, null, null);
            for (var t : List.of(rbH1, rbH2, rbH3, rbH4, rbDodge)) zeroArmor(t);
            var rbd = PlayerDataProvider.get(rbArcher);
            rbd.setSkillLevel(FirstGroupSkills.node("luoxia", 7).getId(), 1); // R-B
            rbWall = BlockPos.containing(o.add(0, 1, 20));
        }

        @Override
        public void tick(int age) {
            // --- E-A 0.5s 内转向三次 ---
            if (age == 1) {
                aimAt(eaArcher, eaC);
                SkillSystem.cast(eaArcher, CharacterType.SLOT_E);
            }
            if (age == 4) aimAt(eaArcher, eaL);
            if (age == 9) aimAt(eaArcher, eaR);

            // --- E-B 普通命中即停 (无 detail=5) ---
            if (age == 1) {
                vfx.clear();
                SkillSystem.cast(ebArcher, CharacterType.SLOT_E);
            }
            if (age == 26) {
                ebNormalBackDmg = ebBack.getMaxHealth() - ebBack.getHealth();
                ebNormalHadPierceTrail = vfx.stream().anyMatch(p ->
                        p.owner() == ebArcher.getId() && p.kind() == AbilityVfxGeometry.TRAIL && p.angle() == 5);
                // 第二发: 先 Q 挂印再 E-B -> 必须亮起 detail=5 穿透段
                vfx.clear();
                PlayerDataProvider.get(ebArcher).setCooldown("luoxia_last_sun", 0);
                SkillSystem.cast(ebArcher, CharacterType.SLOT_Q);
            }
            if (age == 36) {
                SkillSystem.cast(ebArcher, CharacterType.SLOT_E);
            }
            if (age == 64) {
                ebMarkedBackDmg = ebBack.getMaxHealth() - ebBack.getHealth();
                ebMarkedHadPierceTrail = vfx.stream().anyMatch(p ->
                        p.owner() == ebArcher.getId() && p.kind() == AbilityVfxGeometry.TRAIL && p.angle() == 5);
            }

            // --- R-A 发射 1 轮后受眩晕打断 -> 不授予瞬弦 ---
            if (age == 2) SkillSystem.cast(raArcher, CharacterType.SLOT_R);
            if (age == 12) PlayerDataProvider.get(raArcher).setBuff("g1_stun", 6);
            if (age == 30) {
                raInterruptedNoInstant = !LuoxiaBow.hasInstantSweetSpot(raArcher);
            }

            // --- R-B: 1) 穿兵 + 4 英雄 (第 3 英雄截停, 第 4 英雄 0 伤) + 锁线声画验证 ---
            if (age == 70) {
                poses.clear();
                sounds.clear();
                rbArcher.setYRot(0);
                SkillSystem.cast(rbArcher, CharacterType.SLOT_R);
            }
            if (age == 75) {
                // tick 5 < LOCK_AT(10): 必须是 WINDUP 尚无 LOCK
                rbWindupBeforeLock = poses.stream().anyMatch(p -> p.skill() == 7 && p.phase() == Phase.WINDUP)
                        && poses.stream().noneMatch(p -> p.skill() == 7 && p.phase() == Phase.LOCK);
            }
            if (age == 100) {
                rbLockSoundPlayed = sounds.stream().anyMatch(s -> s.sound == SoundEvents.CROSSBOW_LOADING_MIDDLE.value());
                rbMinionDmg = 500f - rbMinion.getHealth();
                rbH1Dmg = rbH1.getMaxHealth() - rbH1.getHealth();
                rbH2Dmg = rbH2.getMaxHealth() - rbH2.getHealth();
                rbH3Dmg = rbH3.getMaxHealth() - rbH3.getHealth();
                rbH4Dmg = rbH4.getMaxHealth() - rbH4.getHealth();
                // 2) 横移躲避: 瞄准 rbDodge 锁线后，rbDodge 横移 2.5 格躲开
                PlayerDataProvider.get(rbArcher).setCooldown("luoxia_sunset_line", 0);
                aimAt(rbArcher, rbDodge);
                SkillSystem.cast(rbArcher, CharacterType.SLOT_R);
            }
            if (age == 112) {
                rbDodge.setPos(rbDodge.position().add(2.5, 0, 0));
            }
            if (age == 130) {
                rbDodgeDmg = rbDodge.getMaxHealth() - rbDodge.getHealth();
                // 3) 实体墙截停
                setBlock(rbWall, Blocks.STONE.defaultBlockState());
                setBlock(rbWall.above(), Blocks.STONE.defaultBlockState());
                rbH1.setHealth(rbH1.getMaxHealth());
                PlayerDataProvider.get(rbArcher).setCooldown("luoxia_sunset_line", 0);
                rbArcher.setYRot(0);
                SkillSystem.cast(rbArcher, CharacterType.SLOT_R);
            }
            if (age == 160) {
                rbWallBlockedDmg = rbH1.getMaxHealth() - rbH1.getHealth();
            }
        }

        @Override
        public void verify() {
            h.assertTrue(eaC.getHealth() < eaC.getMaxHealth() && eaL.getHealth() < eaL.getMaxHealth()
                            && eaR.getHealth() < eaR.getMaxHealth(),
                    "E-A turns across 3 distinct targets within 0.5s");
            h.assertTrue(ebNormalBackDmg == 0f && !ebNormalHadPierceTrail,
                    "Unmarked E-B stops at first target with NO empowered pierce trail");
            h.assertTrue(ebMarkedBackDmg > 100f && ebMarkedHadPierceTrail,
                    "Marked E-B ignites empowered pierce trail (detail=5) and hits backline: " + ebMarkedBackDmg);
            h.assertTrue(raInterruptedNoInstant, "Interrupted R-A does not grant Instant Sweet-Spot");
            h.assertTrue(rbWindupBeforeLock && rbLockSoundPlayed,
                    "R-B distinguishes pre-lock windup from tick-10 aim lock + lock-in sound");
            h.assertTrue(rbMinionDmg > 30f && rbH1Dmg > 170f && rbH2Dmg > 115f && rbH3Dmg > 80f && rbH4Dmg == 0f,
                    "R-B pierces minions and stops after 3rd hero (4th hero untouched): m=" + rbMinionDmg
                            + " h1=" + rbH1Dmg + " h2=" + rbH2Dmg + " h3=" + rbH3Dmg + " h4=" + rbH4Dmg);
            h.assertTrue(rbDodgeDmg == 0f, "Sidestepping after R-B lock dodges the lance cleanly");
            h.assertTrue(rbWallBlockedDmg == 0f, "Solid wall intercepts R-B lance cleanly");
        }
    }

    /**
     * Lane 3: #198 最高攻速序列引擎抽检 + 异常边界 (墙角/坡阶/死亡/换角清理).
     */
    private final class HighAsReplayAndExceptionLane implements Lane {
        final ServerPlayer archer, target, cornerArcher, cornerTarget, stairArcher;
        final List<String> shotLog = new ArrayList<>();
        final double stairStartZ;
        int hitCount;
        float lastHp;
        boolean cornerBlocked, stairTraversed, cleanupComplete;

        HighAsReplayAndExceptionLane(int idx) {
            Vec3 o = prepareLane(idx);
            archer = spawnHero("luoxia", Faction.GUARDIAN, o, null, null, null);
            target = spawnHero("shuo", Faction.DESTRUCTION, o.add(0, 0, 8), null, null, null);
            zeroArmor(target);
            PlayerDataProvider.get(target).setModMaxHealth(4000f);
            target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(4000.0);
            target.setHealth(4000f);
            TrainingActions.apply(archer, "level:20", true);
            var d = PlayerDataProvider.get(archer);
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 0).getId(), 5); // P-A rank 5
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W
            archer.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(1.655); // Matches offline replay Lv20 + 5 speed
            lastHp = target.getHealth();

            // 墙角阻挡
            cornerArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(-4, 0, 14), null, null, null);
            cornerTarget = spawnHero("shuo", Faction.DESTRUCTION, o.add(-2, 0, 19), null, null, null);
            zeroArmor(cornerTarget);
            BlockPos corner = BlockPos.containing(o.add(-3, 1, 16));
            setBlock(corner, Blocks.STONE.defaultBlockState());
            setBlock(corner.above(), Blocks.STONE.defaultBlockState());
            setBlock(corner.east(), Blocks.STONE.defaultBlockState());
            setBlock(corner.east().above(), Blocks.STONE.defaultBlockState());

            // 阶梯坡地 W 撤步
            stairArcher = spawnHero("luoxia", Faction.GUARDIAN, o.add(4, 0, 16), null, null, null);
            stairStartZ = stairArcher.position().z;
            PlayerDataProvider.get(stairArcher).setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1);
            BlockPos stairPos = BlockPos.containing(o.add(4, 0, 14));
            setBlock(stairPos, Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
        }

        @Override
        public void tick(int age) {
            // Replicate luoxia.high_as_sequence inputs starting at age=10
            if (age == 10) LuoxiaBow.input(archer, LuoxiaBow.PRESS, 1);
            if (age == 15) {
                LuoxiaBow.tick(archer);
                shotLog.add("a1@15 sweet=" + LuoxiaBow.inSweetSpot(archer) + " as=" + archer.getAttributeValue(ModAttributes.ATTACK_SPEED));
                LuoxiaBow.input(archer, LuoxiaBow.RELEASE, 1);
            }
            if (age == 16) LuoxiaBow.input(archer, LuoxiaBow.PRESS, 2);
            if (age == 18) LuoxiaBow.input(archer, LuoxiaBow.CANCEL, 2);
            if (age == 19) LuoxiaBow.input(archer, LuoxiaBow.PRESS, 3);
            if (age == 20) SkillSystem.cast(archer, CharacterType.SLOT_W);
            if (age == 23) {
                LuoxiaBow.tick(archer);
                shotLog.add("a3@23 sweet=" + LuoxiaBow.inSweetSpot(archer) + " as=" + archer.getAttributeValue(ModAttributes.ATTACK_SPEED));
                LuoxiaBow.input(archer, LuoxiaBow.RELEASE, 3);
            }
            if (age == 24) LuoxiaBow.input(archer, LuoxiaBow.PRESS, 4);
            if (age == 28) {
                LuoxiaBow.tick(archer);
                shotLog.add("a4@28 sweet=" + LuoxiaBow.inSweetSpot(archer) + " as=" + archer.getAttributeValue(ModAttributes.ATTACK_SPEED));
                LuoxiaBow.input(archer, LuoxiaBow.RELEASE, 4);
            }
            if (age == 29) {
                LuoxiaBow.input(archer, LuoxiaBow.PRESS, 5);
                shotLog.add("a5_press@29 instantSweet=" + LuoxiaBow.inSweetSpot(archer));
            }
            if (age == 30) {
                LuoxiaBow.tick(archer);
                shotLog.add("a5@30 sweet=" + LuoxiaBow.inSweetSpot(archer) + " as=" + archer.getAttributeValue(ModAttributes.ATTACK_SPEED));
                LuoxiaBow.input(archer, LuoxiaBow.RELEASE, 5);
            }

            // 墙角射箭 + 阶梯撤步
            if (age == 50) {
                aimAt(cornerArcher, cornerTarget);
                LuoxiaBow.input(cornerArcher, LuoxiaBow.PRESS, 1);
                SkillSystem.cast(stairArcher, CharacterType.SLOT_W);
            }
            if (age == 67) LuoxiaBow.input(cornerArcher, LuoxiaBow.RELEASE, 1);
            if (age == 80) {
                cornerBlocked = cornerTarget.getHealth() == cornerTarget.getMaxHealth();
                stairTraversed = stairArcher.position().z < stairStartZ - 1.0; // moved backward past stair
                // 换角清理验证
                var d = PlayerDataProvider.get(archer);
                d.setCharacterId(CharacterType.SHUO.getId());
                PlayerDataProvider.applyChosenCharacter(archer, d);
                AbilityRuntime.clear(archer);
                cleanupComplete = !LuoxiaBow.drawing(archer) && !LuoxiaBow.hasInstantSweetSpot(archer)
                        && d.getBuff("g1_luoxia_instant_sweet") == 0 && d.getBuff("g1_luoxia_dusk_mark") == 0
                        && d.getBuff("g1_luoxia_step_haste") == 0 && d.getBuff("g1_luoxia_chase_stacks") == 0;
            }
        }

        @Override
        public void afterTick(int age) {
            if (age >= 10 && age <= 45 && target.getHealth() < lastHp - 1e-3f) {
                hitCount++;
                lastHp = target.getHealth();
            }
        }

        @Override
        public void verify() {
            System.out.println("[MYRIAD-LUOXIA-REPLAY-SPOTCHECK] hits=" + hitCount + " log=" + shotLog);
            h.assertTrue(hitCount >= 3 && shotLog.size() == 5,
                    "Highest-AS engine spot-check executes full press/cancel/step/instant sequence: hits=" + hitCount);
            h.assertTrue(cornerBlocked, "Wall corner blocks arrow cleanly");
            h.assertTrue(stairTraversed, "Stair/slope W backstep completes cleanly");
            h.assertTrue(cleanupComplete, "Role swap cleans all LuoXia runtime and HUD buff state");
        }
    }

    /**
     * Lane 4: 八构筑矩阵 (P-A/B × E-A/B × R-A/B, Q/W 固定) 在 Lv10 逐套完整执行 Q -> W -> 瞬弦流霞箭 -> E -> R 并输出汇总表.
     */
    private final class EightBuildsMatrixLane implements Lane {
        final ServerPlayer[] archers = new ServerPlayer[4];
        final ServerPlayer[] targets = new ServerPlayer[4];
        final List<String> summaryRows = new ArrayList<>();
        final int[][] combos = {
                {0, 4, 6}, {0, 4, 7}, {0, 5, 6}, {0, 5, 7},
                {1, 4, 6}, {1, 4, 7}, {1, 5, 6}, {1, 5, 7}
        };
        final Vec3[] origins = new Vec3[4];

        EightBuildsMatrixLane(int idx) {
            Vec3 o = prepareLane(idx);
            for (int k = 0; k < 4; k++) {
                origins[k] = o.add(-4.5 + k * 3.0, 0, 0);
                archers[k] = spawnHero("luoxia", Faction.GUARDIAN, origins[k], null, null, null);
                targets[k] = spawnHero("shuo", Faction.DESTRUCTION, origins[k].add(0, 0, 8), null, null, null);
                zeroArmor(targets[k]);
                TrainingActions.apply(archers[k], "level:10", true);
                PlayerDataProvider.get(targets[k]).setModMaxHealth(4000f);
                targets[k].getAttribute(Attributes.MAX_HEALTH).setBaseValue(4000);
                targets[k].setHealth(4000);
            }
        }

        private void setupWave(int waveOffset) {
            for (int k = 0; k < 4; k++) {
                int b = waveOffset + k;
                var a = archers[k];
                var t = targets[k];
                AbilityRuntime.clear(a);
                a.setPos(origins[k]);
                var d = PlayerDataProvider.get(a);
                d.refundAllSkillPointsForTraining();
                int p = combos[b][0], e = combos[b][1], r = combos[b][2];
                d.setSkillLevel(FirstGroupSkills.node("luoxia", p).getId(), 4);
                d.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1); // Q
                d.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W
                d.setSkillLevel(FirstGroupSkills.node("luoxia", e).getId(), 1);
                d.setSkillLevel(FirstGroupSkills.node("luoxia", r).getId(), 1);
                d.setMana(1000);
                for (int i = 0; i < 8; i++) d.setCooldown(FirstGroupSkills.node("luoxia", i).getId(), 0);
                t.setHealth(4000);
                aimAt(a, t);
            }
        }

        @Override
        public void tick(int age) {
            // Wave 0 (builds 0..3): age 1..110; Wave 1 (builds 4..7): age 121..230
            int wave = age <= 115 ? 0 : (age >= 121 && age <= 235 ? 1 : -1);
            if (wave < 0) return;
            int step = wave == 0 ? age - 1 : age - 121;
            int offset = wave * 4;
            if (step == 0) setupWave(offset);
            if (step == 2) {
                for (int k = 0; k < 4; k++) { aimAt(archers[k], targets[k]); SkillSystem.cast(archers[k], CharacterType.SLOT_Q); }
            }
            if (step == 5) {
                for (int k = 0; k < 4; k++) SkillSystem.cast(archers[k], CharacterType.SLOT_W);
            }
            if (step == 16) {
                for (int k = 0; k < 4; k++) { aimAt(archers[k], targets[k]); LuoxiaBow.input(archers[k], LuoxiaBow.PRESS, 200 + offset + k); }
            }
            if (step == 18) {
                for (int k = 0; k < 4; k++) LuoxiaBow.input(archers[k], LuoxiaBow.RELEASE, 200 + offset + k);
            }
            if (step == 22) {
                for (int k = 0; k < 4; k++) { aimAt(archers[k], targets[k]); SkillSystem.cast(archers[k], CharacterType.SLOT_E); }
            }
            if (step == 42) {
                for (int k = 0; k < 4; k++) { aimAt(archers[k], targets[k]); SkillSystem.cast(archers[k], CharacterType.SLOT_R); }
            }
            if (step == 105) {
                for (int k = 0; k < 4; k++) {
                    int b = offset + k;
                    float dealt = 4000f - targets[k].getHealth();
                    String tag = (combos[b][0] == 0 ? "P-A" : "P-B") + "/"
                            + (combos[b][1] == 4 ? "E-A" : "E-B") + "/"
                            + (combos[b][2] == 6 ? "R-A" : "R-B");
                    summaryRows.add(String.format("%s=%.1f", tag, dealt));
                }
            }
        }

        @Override
        public void verify() {
            System.out.println("[MYRIAD-LUOXIA-8BUILDS] " + String.join(" | ", summaryRows));
            h.assertTrue(summaryRows.size() == 8, "All 8 terminal builds executed: " + summaryRows);
            for (String row : summaryRows) {
                float dmg = Float.parseFloat(row.split("=")[1]);
                h.assertTrue(dmg > 500f, "Every full Q->W->InstantSweet->E->R build deals full rotation damage: " + row);
            }
        }
    }

    /** Ten seconds of input, then let every projectile land. Restore HP between hits to isolate attack damage. */
    private final class BasicSeries implements Lane {
        private final ServerPlayer actor, target;
        private final String mode;
        private final int level;
        private int shots, hits, first, last;
        private boolean opened;
        private double loss;
        private float firstLoss;

        BasicSeries(int index, int level, String mode) {
            this.mode = mode;
            this.level = level;
            var base = h.absolutePos(new BlockPos(4 + 8 * (index % 5), 60 + 8 * (index / 5), 4));
            CombatChunks.prepare(h.getLevel(), base);
            var origin = Vec3.atBottomCenterOf(base);
            String role = mode.equals("shuo") || mode.equals("yike") ? mode : "luoxia";
            actor = spawnHero(role, Faction.GUARDIAN, origin, null, null, null);
            target = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, role.equals("shuo") ? 2 : 8), null, null, null);
            target.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(100);
            var data = PlayerDataProvider.get(actor);
            TrainingActions.apply(actor, "level:" + level, true);
            data.setFirstGroupAttribute("strength", level == 20 ? 3 : level == 10 ? 2 : 0);
            data.setFirstGroupAttribute("speed", level == 20 ? 5 : level == 10 ? 2 : 0);
            if (level == 20) data.setSpecialization("speed", 2);
            if (role.equals("luoxia")) {
                data.setSkillLevel(FirstGroupSkills.node(role, mode.equals("full") ? 1 : 0).getId(),
                        FirstGroupSkills.passiveRank(level));
            }
            FirstGroupGrowth.apply(actor, data);
            actor.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
            aimAt(actor, target);
            if (mode.equals("miss")) actor.setXRot(-75);
        }

        @Override public void tick(int age) {
            if (age > 200) return;
            if (mode.equals("shuo")) {
                if ((age - 1) % (int) Math.ceil(actor.getCurrentItemAttackStrengthDelay()) != 0) return;
                DamageGrowthChecks.swing(actor, target);
            } else if (mode.equals("yike")) {
                if (YikeBasicAttack.remaining(actor) > 0) return;
                YikeBasicAttack.tryFire(actor);
            } else {
                if (!LuoxiaBow.drawing(actor)) {
                    LuoxiaBow.input(actor, LuoxiaBow.PRESS);
                    opened = false;
                    return;
                }
                LuoxiaBow.tick(actor);
                boolean sweet = LuoxiaBow.inSweetSpot(actor);
                opened |= sweet;
                if (!opened || sweet == mode.equals("normal")) return;
                LuoxiaBow.input(actor, LuoxiaBow.RELEASE);
            }
            if (++shots == 1) first = age;
            last = age;
        }

        @Override public void afterTick(int age) {
            float delta = target.getMaxHealth() - target.getHealth();
            if (delta > 0) {
                loss += delta;
                if (++hits == 1) firstLoss = delta;
                target.setHealth(target.getMaxHealth());
            }
        }

        @Override public void verify() {
            System.out.printf(java.util.Locale.ROOT,
                    "[BOW-SERIES] L%d %s hits=%d/%d first=%.2f period=%.2f dps=%.2f%n",
                    level, mode, hits, shots, firstLoss, (last - first) / (shots - 1.0), loss / 10);
            h.assertTrue(shots > 1 && hits == (mode.equals("miss") ? 0 : shots),
                    mode + " L" + level + " hits " + hits + "/" + shots);
        }
    }
}
