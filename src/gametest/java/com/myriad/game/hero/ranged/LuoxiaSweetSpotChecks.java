package com.myriad.game.hero.ranged;

import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 落霞重做专项 GameTest：覆盖落霞甜区、瞬弦流霞与霞痕双流派闭环及边界条件。 */
public final class LuoxiaSweetSpotChecks {
    private static final int TOTAL_TICKS = 180;

    private final GameTestHelper h;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final Map<BlockPos, BlockState> floor = new LinkedHashMap<>();
    private final com.google.gson.JsonElement savedGame = GameManager.snapshot();
    private final boolean mod = ModState.isEnabled();
    private final boolean training = TrainingMode.isEnabled();
    private final boolean noCd = TrainingMode.isNoCooldown();
    private final boolean noMana = TrainingMode.isNoMana();
    private final boolean naturalRegen;
    private Map<UUID, Faction> seats;
    private boolean done;

    private LuoxiaSweetSpotChecks(GameTestHelper h) {
        this.h = h;
        this.naturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new LuoxiaSweetSpotChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(false);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoMana(false);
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

            List<Lane> lanes = List.of(
                    new SweetSpotBaseAndHighAsLane(0),
                    new SteadyDuskSweetSpotLane(1),
                    new SlantStepInstantSweetLane(2),
                    new DuskMarkAndFeatherBurstLane(3),
                    new LastSunPierceLane(4),
                    new ThousandFeathersRicochetLane(5),
                    new SunsetLineKillResetLane(6),
                    new CombatCompatAndCleanupLane(7)
            );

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
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        floor.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        GameManager.restore(savedGame, h.getLevel().getServer());
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen, h.getLevel().getServer());
        TrainingMode.setNoCooldown(noCd);
        TrainingMode.setNoMana(noMana);
        TrainingMode.setEnabled(training);
        ModState.setEnabled(mod);
    }

    private Vec3 prepareLane(int index) {
        BlockPos base = h.absolutePos(new BlockPos(8 + (index % 3) * 40, 12 + (index / 3) * 14, 4));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 36; z++) {
                for (int y = 0; y <= 5; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    floor.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base.above());
    }

    private ServerPlayer spawnHero(String role, Faction faction, Vec3 pos, List<LuoxiaBowPosePayload> poseSink) {
        var level = h.getLevel();
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        p.connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND), p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (poseSink != null && packet instanceof ClientboundCustomPayloadPacket cp
                        && cp.payload() instanceof LuoxiaBowPosePayload pose) {
                    poseSink.add(pose);
                }
            }
            @Override public void send(Packet<?> packet, io.netty.channel.ChannelFutureListener listener) {}
        };
        p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        level.getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        p.setPos(pos);
        p.setNoGravity(true);
        p.setYRot(0);
        p.setXRot(0);
        level.addNewPlayer(p);
        seats.put(p.getUUID(), faction);
        PlayerDataProvider.get(p).setFaction(faction);
        PlayerDataProvider.chooseCharacter(p, CharacterType.byId(role));
        PlayerDataProvider.get(p).setMana(1000);
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.HEALTH_REGEN).setBaseValue(0);
        players.add(p);
        return p;
    }

    private static void zeroArmor(ServerPlayer target) {
        target.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        target.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
    }

    private interface Lane {
        public void tick(int age);
        default void afterTick(int age) {}
        public void verify();
    }

    /** Lane 0: 甜区窗口 +18%伤害/+20%弹速/返W 2s CD、错过甜区无扣伤、P-A 流霞箭双叠层、高攻速6真实刻硬保底。 */
    private final class SweetSpotBaseAndHighAsLane implements Lane {
        final List<LuoxiaBowPosePayload> poses = new ArrayList<>();
        final ServerPlayer luoxia, target, highAsLuoxia, highAsTarget, speedArcher, speedTarget;
        float hpBeforeSweet, hpBeforeLate, sweetDamage, lateDamage;
        int wCdBeforeHit, wCdAfterHit;
        int highAsWindowTicks;
        double asAfterSweet;
        int sweetTravelTicks = -1, normalTravelTicks = -1;
        int sweetLaunchAge = -1, normalLaunchAge = -1;

        SweetSpotBaseAndHighAsLane(int idx) {
            Vec3 origin = prepareLane(idx);
            luoxia = spawnHero("luoxia", Faction.GUARDIAN, origin, poses);
            target = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 6), null);
            zeroArmor(target);
            var d = PlayerDataProvider.get(luoxia);
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 0).getId(), 1); // P-A
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W
            d.setCooldown("luoxia_slant_step", 160);

            highAsLuoxia = spawnHero("luoxia", Faction.GUARDIAN, origin.add(3, 0, 0), poses);
            highAsTarget = spawnHero("shuo", Faction.DESTRUCTION, origin.add(3, 0, 6), null);
            zeroArmor(highAsTarget);
            highAsLuoxia.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(2.8); // rate = 4.0

            // 16 格弹速对比：无被动时普通箭 speed=1.65，流霞箭 speed=1.98 (+20%)
            speedArcher = spawnHero("luoxia", Faction.GUARDIAN, origin.add(-3, 0, 0), null);
            speedTarget = spawnHero("shuo", Faction.DESTRUCTION, origin.add(-3, 0, 16), null);
            zeroArmor(speedTarget);
            speedArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
        }

        @Override
        public void tick(int age) {
            // 1) 基准 0.7 AS（设基础 AS = 0.7 精确 11 刻进入甜区）
            if (age == 1) {
                luoxia.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 1);
                LuoxiaBow.input(highAsLuoxia, LuoxiaBow.PRESS, 10);
            }
            // 基准攻速：tick 12 抵达 11 行动刻开启甜区，tick 14 在窗口内松手射出流霞箭
            if (age == 13) {
                wCdBeforeHit = PlayerDataProvider.get(luoxia).getCooldown("luoxia_slant_step");
                hpBeforeSweet = target.getHealth();
            }
            if (age == 14) {
                h.assertTrue(LuoxiaBow.inSweetSpot(luoxia), "Benchmark draw reaches sweet spot at tick 12..18");
                LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 1);
            }
            if (age == 22) {
                sweetDamage = hpBeforeSweet - target.getHealth();
                wCdAfterHit = PlayerDataProvider.get(luoxia).getCooldown("luoxia_slant_step");
                asAfterSweet = luoxia.getAttributeValue(ModAttributes.ATTACK_SPEED);
                // 第二箭：错过甜区（等超过 7 行动刻 + 6 真实刻后再松手）应无扣伤（100% 基础物攻）
                target.setHealth(target.getMaxHealth());
                luoxia.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 2);
            }
            if (age == 47) {
                hpBeforeLate = target.getHealth();
            }
            if (age == 48) {
                h.assertTrue(!LuoxiaBow.inSweetSpot(luoxia), "Holding past 7 action ticks closes sweet spot");
                LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 2);
            }
            if (age == 56) {
                lateDamage = hpBeforeLate - target.getHealth();
            }
            // 弹速测试：第 60 刻 PRESS，第 73 刻（甜区内）松手射流霞箭；第 90 刻 PRESS，第 112 刻（错过甜区）射普通箭
            if (age == 60) {
                speedTarget.setHealth(speedTarget.getMaxHealth());
                LuoxiaBow.input(speedArcher, LuoxiaBow.PRESS, 1);
            }
            if (age == 73) {
                sweetLaunchAge = age;
                LuoxiaBow.input(speedArcher, LuoxiaBow.RELEASE, 1);
            }
            if (age > 73 && sweetTravelTicks < 0 && speedTarget.getHealth() < speedTarget.getMaxHealth()) {
                sweetTravelTicks = age - sweetLaunchAge;
            }
            if (age == 90) {
                speedTarget.setHealth(speedTarget.getMaxHealth());
                LuoxiaBow.input(speedArcher, LuoxiaBow.PRESS, 2);
            }
            if (age == 112) {
                normalLaunchAge = age;
                LuoxiaBow.input(speedArcher, LuoxiaBow.RELEASE, 2);
            }
            if (age > 112 && normalTravelTicks < 0 && speedTarget.getHealth() < speedTarget.getMaxHealth()) {
                normalTravelTicks = age - normalLaunchAge;
            }
        }

        @Override
        public void afterTick(int age) {
            if (age >= 2 && age <= 14 && LuoxiaBow.drawing(highAsLuoxia)) {
                if (LuoxiaBow.inSweetSpot(highAsLuoxia)) highAsWindowTicks++;
            }
        }

        @Override
        public void verify() {
            h.assertTrue(Math.abs(sweetDamage - 118f) < 0.2f, "Sweet-spot arrow deals +18% damage (118): " + sweetDamage);
            h.assertTrue(Math.abs(lateDamage - 100f) < 0.2f, "Missing sweet spot has zero damage penalty (100): " + lateDamage);
            h.assertTrue(sweetTravelTicks > 0 && normalTravelTicks > sweetTravelTicks,
                    "Sweet-spot arrow (+20% velocity) arrives earlier over 16 blocks: sweet=" + sweetTravelTicks + " normal=" + normalTravelTicks);
            h.assertTrue(wCdAfterHit <= wCdBeforeHit - 40 && wCdAfterHit >= wCdBeforeHit - 52,
                    "Sweet-spot hit refunds W cooldown by 2.0s (40 ticks): before=" + wCdBeforeHit + " after=" + wCdAfterHit);
            // P-A rank 1: 流霞箭直接叠 2 层（+10% AS）
            h.assertTrue(Math.abs(asAfterSweet - 0.7 * 1.10) < 1e-4,
                    "P-A sweet-spot hit grants 2 Chase Dusk stacks immediately: " + asAfterSweet);
            h.assertTrue(highAsWindowTicks >= 6,
                    "High attack speed retains at least 6 real ticks sweet-spot floor: " + highAsWindowTicks);
        }
    }

    /** Lane 1: P-B 凝霞满弓甜区设在满弓(20行动刻)窗口，满弓流霞箭额外附带 2% 已损生命物理斩杀。 */
    private final class SteadyDuskSweetSpotLane implements Lane {
        final ServerPlayer luoxia, target;
        float expectedSweet, steadySweetDamage, steadyLateDamage, hpBeforeLate;

        SteadyDuskSweetSpotLane(int idx) {
            Vec3 origin = prepareLane(idx);
            luoxia = spawnHero("luoxia", Faction.GUARDIAN, origin, null);
            target = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 10), null);
            zeroArmor(target);
            luoxia.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
            PlayerDataProvider.get(luoxia).setSkillLevel(FirstGroupSkills.node("luoxia", 1).getId(), 1); // P-B 121%
        }

        @Override
        public void tick(int age) {
            if (age == 2) {
                float maxHp = target.getMaxHealth();
                float startHp = maxHp * 0.5f;
                target.setHealth(startHp);
                expectedSweet = 100f * 1.21f * 1.18f + (maxHp - startHp) * 0.02f;
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 1);
            }
            if (age == 16) {
                h.assertTrue(!LuoxiaBow.inSweetSpot(luoxia), "P-B sweet spot does not open before full draw (20 ticks)");
            }
            // age 2 -> age 22 抵达 20 行动刻满弓开启甜区，age 23 释放满弓流霞箭
            if (age == 23) {
                h.assertTrue(LuoxiaBow.inSweetSpot(luoxia), "P-B sweet spot opens at full draw");
                LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 1);
            }
            if (age == 30) {
                steadySweetDamage = target.getMaxHealth() * 0.5f - target.getHealth();
                // 错过甜区后释放普通满弓箭（无+18%与2%斩杀）
                target.setHealth(target.getMaxHealth() * 0.5f);
                hpBeforeLate = target.getHealth();
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 2);
            }
            if (age == 62) {
                h.assertTrue(!LuoxiaBow.inSweetSpot(luoxia), "P-B sweet spot closes after window expires");
                LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 2);
            }
            if (age == 68) {
                steadyLateDamage = hpBeforeLate - target.getHealth();
            }
        }

        @Override
        public void verify() {
            h.assertTrue(Math.abs(steadySweetDamage - expectedSweet) < 0.5f,
                    "P-B full sweet-spot arrow deals 121% * 1.18 + 2% missing HP (" + expectedSweet + "): " + steadySweetDamage);
            h.assertTrue(Math.abs(steadyLateDamage - 121f) < 0.5f,
                    "P-B missed sweet-spot full arrow deals 121% with no penalty: " + steadyLateDamage);
        }
    }

    /** Lane 2: W 斜照撤步落地赋予 2.5s「瞬弦流霞」态，下次按下拉弓直接跳至当前被动甜区就绪点。 */
    private final class SlantStepInstantSweetLane implements Lane {
        final ServerPlayer luoxia, target;
        float hpBefore, instantDamage;

        SlantStepInstantSweetLane(int idx) {
            Vec3 origin = prepareLane(idx);
            luoxia = spawnHero("luoxia", Faction.GUARDIAN, origin, null);
            target = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 6), null);
            zeroArmor(target);
            var d = PlayerDataProvider.get(luoxia);
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 1).getId(), 1); // P-B（满弓需要 20 行动刻）
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W
        }

        @Override
        public void tick(int age) {
            if (age == 1) SkillSystem.cast(luoxia, CharacterType.SLOT_W);
            // W 滑步约 8 ticks 结束并赋予 50 ticks 瞬弦流霞
            if (age == 15) {
                hpBefore = target.getHealth();
                h.assertTrue(LuoxiaBow.hasInstantSweetSpot(luoxia), "Slant Step grants Instant Sweet-Spot state on landing");
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 1);
                h.assertTrue(LuoxiaBow.inSweetSpot(luoxia), "Pressing draw during Instant Sweet-Spot jumps straight to sweet spot");
            }
            if (age == 16) {
                LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 1);
                h.assertTrue(!LuoxiaBow.hasInstantSweetSpot(luoxia), "Instant Sweet-Spot is consumed on draw");
            }
            if (age == 25) {
                instantDamage = hpBefore - target.getHealth();
            }
        }

        @Override
        public void verify() {
            // P-B 满弓流霞箭在 target 满血时造成 100 * 1.21 * 1.18 = 142.78
            h.assertTrue(Math.abs(instantDamage - 142.78f) < 0.5f,
                    "Instant release fires full sweet-spot arrow immediately (142.78): " + instantDamage);
        }
    }

    /** Lane 3: Q 4秒标记(单目标替换)、流霞箭引爆返 Q 1.5s CD、E-A 引爆弹射(5格最多2目标, 60%箭+50%霞痕)与赋攻速返W 1s。 */
    private final class DuskMarkAndFeatherBurstLane implements Lane {
        final ServerPlayer luoxia, targetA, targetB, near1, near2, near3, far;
        final ServerPlayer tripleLuoxia, tripleTarget;
        float dmgA, dmgB, dmgNear1, dmgNear2, dmgNear3, dmgFar;
        int qCdBefore, qCdAfter, wCdBeforeEa, wCdAfterEa, wCdBeforeTriple, wCdAfterTriple;
        double asAfterEa, asAfterTriple;
        float hpBeforeA, hpBeforeB, hpBeforeN1, hpBeforeN2, hpBeforeN3, hpBeforeFar;

        DuskMarkAndFeatherBurstLane(int idx) {
            Vec3 origin = prepareLane(idx);
            luoxia = spawnHero("luoxia", Faction.GUARDIAN, origin, null);
            targetA = spawnHero("shuo", Faction.DESTRUCTION, origin.add(-3, 0, 6), null);
            targetB = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 6), null);
            near1 = spawnHero("shuo", Faction.DESTRUCTION, origin.add(2, 0, 6), null);
            near2 = spawnHero("shuo", Faction.DESTRUCTION, origin.add(-2, 0, 8), null);
            near3 = spawnHero("shuo", Faction.DESTRUCTION, origin.add(3.5, 0, 8), null);
            far = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 12.5), null);
            for (var t : List.of(targetA, targetB, near1, near2, near3, far)) zeroArmor(t);
            var d = PlayerDataProvider.get(luoxia);
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 0).getId(), 1); // P-A
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1); // Q
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 4).getId(), 1); // E-A
            luoxia.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);

            tripleLuoxia = spawnHero("luoxia", Faction.GUARDIAN, origin.add(-3.5, 0, 18), null);
            tripleTarget = spawnHero("shuo", Faction.DESTRUCTION, origin.add(-3.5, 0, 24), null);
            zeroArmor(tripleTarget);
            var td = PlayerDataProvider.get(tripleLuoxia);
            td.setSkillLevel(FirstGroupSkills.node("luoxia", 0).getId(), 1);
            td.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1);
            td.setSkillLevel(FirstGroupSkills.node("luoxia", 4).getId(), 2);
            td.setCooldown("luoxia_slant_step", 160);
        }

        private static void aimAt(ServerPlayer from, ServerPlayer to) {
            Vec3 delta = to.position().subtract(from.position());
            from.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
            from.setXRot(0);
        }

        @Override
        public void tick(int age) {
            var d = PlayerDataProvider.get(luoxia);
            if (age == 1) {
                aimAt(luoxia, targetA);
                SkillSystem.cast(luoxia, CharacterType.SLOT_Q);
                // 分开在另一侧测试无标记 3 箭全中
                wCdBeforeTriple = PlayerDataProvider.get(tripleLuoxia).getCooldown("luoxia_slant_step");
                SkillSystem.cast(tripleLuoxia, CharacterType.SLOT_E);
            }
            if (age == 12) {
                // Q 标记 targetA 后清冷却立刻改标 targetB，验证新标记替换旧标记
                d.setCooldown("luoxia_dusk_mark", 0);
                aimAt(luoxia, targetB);
                SkillSystem.cast(luoxia, CharacterType.SLOT_Q);
            }
            if (age == 20) {
                // 射普通箭打 targetA，若旧标记已被替换则 targetA 只吃 100 无 25 爆伤
                aimAt(luoxia, targetA);
                hpBeforeA = targetA.getHealth();
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 1);
            }
            if (age == 25) {
                h.assertTrue(Math.abs(tripleTarget.getMaxHealth() - tripleTarget.getHealth() - 170) < .5,
                        "At rank 2 Feather Burst's third arrow deals half the first arrow's damage");
                wCdAfterTriple = PlayerDataProvider.get(tripleLuoxia).getCooldown("luoxia_slant_step");
                asAfterTriple = tripleLuoxia.getAttributeValue(ModAttributes.ATTACK_SPEED);
            }
            if (age == 32) {
                LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 1);
            }
            if (age == 40) {
                dmgA = hpBeforeA - targetA.getHealth();
                // 已经过了 28 ticks（仍远小于 80 刻 4 秒标记），再测试 Q 4 秒后仍在第 75 刻有效并用流霞箭引爆返 Q 1.5s
                d.setCooldown("luoxia_dusk_mark", 150);
                qCdBefore = d.getCooldown("luoxia_dusk_mark");
                aimAt(luoxia, targetB);
                hpBeforeB = targetB.getHealth();
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 2);
            }
            if (age == 52) {
                // 在第 52 刻（距离 age=12 命中约 35 刻后）进入甜区松手，验证 4s 霞痕仍存在且流霞箭引爆返 Q 30 刻
                LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 2);
            }
            if (age == 60) {
                dmgB = hpBeforeB - targetB.getHealth();
                qCdAfter = d.getCooldown("luoxia_dusk_mark");

                // 准备 E-A 引爆霞痕弹射测试：先重置状态并给 targetB 挂 Q 霞痕
                d.setCooldown("luoxia_dusk_mark", 0);
                d.setCooldown("luoxia_slant_step", 160);
                aimAt(luoxia, targetB);
                SkillSystem.cast(luoxia, CharacterType.SLOT_Q);
            }
            if (age == 75) {
                hpBeforeN1 = near1.getHealth();
                hpBeforeN2 = near2.getHealth();
                hpBeforeN3 = near3.getHealth();
                hpBeforeFar = far.getHealth();
                wCdBeforeEa = d.getCooldown("luoxia_slant_step");
                aimAt(luoxia, targetB);
                SkillSystem.cast(luoxia, CharacterType.SLOT_E);
            }
            if (age == 98) {
                dmgNear1 = hpBeforeN1 - near1.getHealth();
                dmgNear2 = hpBeforeN2 - near2.getHealth();
                dmgNear3 = hpBeforeN3 - near3.getHealth();
                dmgFar = hpBeforeFar - far.getHealth();
                wCdAfterEa = d.getCooldown("luoxia_slant_step");
                asAfterEa = luoxia.getAttributeValue(ModAttributes.ATTACK_SPEED);
            }
        }

        @Override
        public void verify() {
            // A 未被爆标记：只吃流霞箭 118（无 +25 霞痕爆伤）
            h.assertTrue(Math.abs(dmgA - 118f) < 0.5f, "Replaced old Dusk Mark does not detonate on targetA: " + dmgA);
            // B 被流霞箭引爆：118 + 25 = 143，且 Q 返还 30 刻（1.5s）
            h.assertTrue(Math.abs(dmgB - 143f) < 0.5f, "Sweet-spot arrow detonates Dusk Mark for +25 (143): " + dmgB);
            h.assertTrue(qCdAfter <= qCdBefore - 30 && qCdAfter >= qCdBefore - 55,
                    "Sweet-spot mark pop refunds Q cooldown by 1.5s (30 ticks): before=" + qCdBefore + " after=" + qCdAfter);
            // E-A 引爆弹射：周围 5 格内至多 2 名（near1, near2），each 50*0.6 + 25*0.5 = 42.5；第 3 个与 6.5 格外的 far 不受弹射
            int ricochets = (dmgNear1 > 1 ? 1 : 0) + (dmgNear2 > 1 ? 1 : 0) + (dmgNear3 > 1 ? 1 : 0);
            h.assertTrue(ricochets == 2 && dmgFar == 0f,
                    "E-A ricochets to at most 2 enemies within 5 blocks and skips out-of-range: n1=" + dmgNear1 + " n2=" + dmgNear2 + " n3=" + dmgNear3 + " far=" + dmgFar);
            h.assertTrue(Math.abs(dmgNear1 - 42.5f) < 0.5f && Math.abs(dmgNear2 - 42.5f) < 0.5f,
                    "E-A ricochet deals 60% arrow + 50% mark pop (42.5): " + dmgNear1 + "/" + dmgNear2);
            h.assertTrue(wCdAfterEa <= wCdBeforeEa - 20 && asAfterEa > 0.701,
                    "E-A mark pop grants 1 Chase stack and refunds 1s W CD");
            h.assertTrue(wCdAfterTriple <= wCdBeforeTriple - 20 && asAfterTriple > 0.501,
                    "E-A 3 hits on same hero grants 1 Chase stack and refunds 1s W CD");
        }
    }

    /** Lane 4: E-B 一点残阳 26 格基础射程、命中带霞痕目标穿透续飞 8 格(75% 伤)并追加 12% 已损生命斩杀。 */
    private final class LastSunPierceLane implements Lane {
        final ServerPlayer luoxia, shortTarget, overTarget, frontMarked, midBehind, tooFarBehind;
        float dmgShort, dmgOver, dmgFront, dmgMid, dmgTooFar, expectedFront;

        LastSunPierceLane(int idx) {
            Vec3 origin = prepareLane(idx);
            luoxia = spawnHero("luoxia", Faction.GUARDIAN, origin, null);
            // 25.5 / 26.5 射程探针（偏置 x 分开测试）
            shortTarget = spawnHero("shuo", Faction.DESTRUCTION, origin.add(-3, 0, 25.5), null);
            overTarget = spawnHero("shuo", Faction.DESTRUCTION, origin.add(3, 0, 26.8), null);
            // 霞痕穿透线：6 格主目标（半血）-> 12 格中段（距主目标 6 格 <= 8）-> 15.5 格超距（距主目标 9.5 格 > 8）
            frontMarked = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 6), null);
            midBehind = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 12), null);
            tooFarBehind = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 15.5), null);
            for (var t : List.of(shortTarget, overTarget, frontMarked, midBehind, tooFarBehind)) zeroArmor(t);
            var d = PlayerDataProvider.get(luoxia);
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1); // Q
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 5).getId(), 1); // E-B
        }

        private static void aimAt(ServerPlayer from, ServerPlayer to) {
            Vec3 delta = to.position().subtract(from.position());
            from.setYRot((float) Math.toDegrees(Math.atan2(-delta.x, delta.z)));
            from.setXRot(0);
        }

        @Override
        public void tick(int age) {
            var d = PlayerDataProvider.get(luoxia);
            if (age == 1) {
                aimAt(luoxia, shortTarget);
                SkillSystem.cast(luoxia, CharacterType.SLOT_E);
            }
            if (age == 30) {
                dmgShort = shortTarget.getMaxHealth() - shortTarget.getHealth();
                d.setCooldown("luoxia_last_sun", 0);
                aimAt(luoxia, overTarget);
                SkillSystem.cast(luoxia, CharacterType.SLOT_E);
            }
            if (age == 60) {
                dmgOver = overTarget.getMaxHealth() - overTarget.getHealth();
                // 挂霞痕给 frontMarked
                luoxia.setYRot(0);
                SkillSystem.cast(luoxia, CharacterType.SLOT_Q);
            }
            if (age == 75) {
                float maxHp = frontMarked.getMaxHealth();
                float startHp = maxHp * 0.5f;
                frontMarked.setHealth(startHp);
                // 150(E-B) + 25(霞痕) + 12% 已损生命
                expectedFront = 150f + 25f + (maxHp - startHp) * 0.12f;
                d.setCooldown("luoxia_last_sun", 0);
                luoxia.setYRot(0);
                SkillSystem.cast(luoxia, CharacterType.SLOT_E);
            }
            if (age == 105) {
                dmgFront = frontMarked.getMaxHealth() * 0.5f - frontMarked.getHealth();
                dmgMid = midBehind.getMaxHealth() - midBehind.getHealth();
                dmgTooFar = tooFarBehind.getMaxHealth() - tooFarBehind.getHealth();
            }
        }

        @Override
        public void verify() {
            h.assertTrue(Math.abs(dmgShort - 150f) < 0.5f, "E-B hits at 25.5 blocks (150): " + dmgShort);
            h.assertTrue(dmgOver == 0f, "E-B stops at 26 blocks and misses 26.8: " + dmgOver);
            h.assertTrue(Math.abs(dmgFront - expectedFront) < 0.8f,
                    "E-B on Dusk Mark deals 150 + 25 + 12% missing HP (" + expectedFront + "): " + dmgFront);
            h.assertTrue(Math.abs(dmgMid - 150f * 0.75f) < 0.5f,
                    "E-B pierces 8 blocks and deals 75% damage (112.5) to midBehind: " + dmgMid);
            h.assertTrue(dmgTooFar == 0f, "E-B pierce stops at 8 blocks beyond marked target: " + dmgTooFar);
        }
    }

    /** Lane 5: R-A 千羽照野引爆霞痕向 5 格内至多 2 敌弹射 60% 箭片，后续轮次主目标 +15% 增伤，每波随当前朝向射出，完毕赋「瞬弦流霞」。 */
    private final class ThousandFeathersRicochetLane implements Lane {
        final ServerPlayer luoxia, mainTarget, side1, side2, rearTarget;
        float hpBeforeR, dmgMain, dmgSide1, dmgSide2, dmgRear;

        ThousandFeathersRicochetLane(int idx) {
            Vec3 origin = prepareLane(idx);
            luoxia = spawnHero("luoxia", Faction.GUARDIAN, origin, null);
            mainTarget = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 7), null);
            side1 = spawnHero("shuo", Faction.DESTRUCTION, origin.add(3, 0, 7), null);
            side2 = spawnHero("shuo", Faction.DESTRUCTION, origin.add(-3, 0, 7), null);
            rearTarget = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, -3), null);
            for (var t : List.of(mainTarget, side1, side2, rearTarget)) zeroArmor(t);
            var d = PlayerDataProvider.get(luoxia);
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1); // Q
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 6).getId(), 1); // R-A
        }

        @Override
        public void tick(int age) {
            if (age == 1) SkillSystem.cast(luoxia, CharacterType.SLOT_Q);
            if (age == 12) {
                hpBeforeR = mainTarget.getHealth();
                SkillSystem.cast(luoxia, CharacterType.SLOT_R);
            }
            if (age == 55) {
                dmgMain = hpBeforeR - mainTarget.getHealth();
                dmgSide1 = side1.getMaxHealth() - side1.getHealth();
                dmgSide2 = side2.getMaxHealth() - side2.getHealth();
                h.assertTrue(LuoxiaBow.hasInstantSweetSpot(luoxia), "R-A grants Instant Sweet-Spot on final volley");
                h.assertTrue(rearTarget.getHealth() == rearTarget.getMaxHealth(), "Rear target untouched before turn test");
            }
            if (age == 65) {
                PlayerDataProvider.get(luoxia).setCooldown("luoxia_thousand_feathers", 0);
                luoxia.setYRot(0);
                SkillSystem.cast(luoxia, CharacterType.SLOT_R);
            }
            if (age == 75) {
                // Wave 1 fired toward +Z; turn 180° toward -Z so Wave 2 & 3 fire at rearTarget.
                luoxia.setYRot(180);
            }
            if (age == 115) {
                dmgRear = rearTarget.getMaxHealth() - rearTarget.getHealth();
            }
        }

        @Override
        public void verify() {
            // Round 1: 70 + 25(mark) = 95, Round 2 & 3: 70 * 1.15 = 80.5 each -> total 95 + 161 = 256
            h.assertTrue(Math.abs(dmgMain - 256f) < 0.8f,
                    "R-A detonates mark on R1 and deals +15% on R2/R3 (256): " + dmgMain);
            // side1 & side2 各受到 60% * 70 = 42 弹射伤害
            h.assertTrue(Math.abs(dmgSide1 - 42f) < 0.5f && Math.abs(dmgSide2 - 42f) < 0.5f,
                    "R-A ricochets 60% arrow shard (42) to up to 2 nearby enemies: " + dmgSide1 + "/" + dmgSide2);
            // Wave 2 & 3 after 180° turn each hit rearTarget for 70 -> 140
            h.assertTrue(Math.abs(dmgRear - 140f) < 1.0f,
                    "R-A waves align to current player facing across 180° turn (140): " + dmgRear);
        }
    }

    /** Lane 6: R-B 霞沉一线命中霞痕无视递减 +20% 斩杀；击杀敌方英雄重置 W 冷却并赋予「瞬弦流霞」。 */
    private final class SunsetLineKillResetLane implements Lane {
        final ServerPlayer luoxia, hero1, hero2Marked, hero3;
        float hpBeforeR2, dmg1, dmg2, dmg3;

        SunsetLineKillResetLane(int idx) {
            Vec3 origin = prepareLane(idx);
            luoxia = spawnHero("luoxia", Faction.GUARDIAN, origin, null);
            hero1 = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 5), null);
            hero2Marked = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 9), null);
            hero3 = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 13), null);
            for (var t : List.of(hero1, hero2Marked, hero3)) zeroArmor(t);
            var d = PlayerDataProvider.get(luoxia);
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1); // Q
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1); // W
            d.setSkillLevel(FirstGroupSkills.node("luoxia", 7).getId(), 1); // R-B
            d.setCooldown("luoxia_slant_step", 180);
        }

        @Override
        public void tick(int age) {
            if (age == 1) {
                // 先让 hero1 移开一点，给 hero2Marked 挂霞痕，然后再放回原位
                hero1.setPos(hero1.position().add(3, 0, 0));
                SkillSystem.cast(luoxia, CharacterType.SLOT_Q);
            }
            if (age == 10) {
                hero1.setPos(hero1.position().add(-3, 0, 0));
                hpBeforeR2 = hero2Marked.getHealth();
                // 让 hero2Marked 维持满血，先测试第 2 名英雄带霞痕无视递减 +20% 斩杀（175 * 1.2 + 25 = 235）
                SkillSystem.cast(luoxia, CharacterType.SLOT_R);
            }
            if (age == 38) {
                dmg1 = hero1.getMaxHealth() - hero1.getHealth();
                dmg2 = hpBeforeR2 - hero2Marked.getHealth();
                dmg3 = hero3.getMaxHealth() - hero3.getHealth();
                // 第二发 R-B：把 hero1 压到 50 血完成击杀，验证重置 W 冷却并赋予瞬弦流霞
                hero1.setHealth(50f);
                var d = PlayerDataProvider.get(luoxia);
                d.setCooldown("luoxia_sunset_line", 0);
                d.setCooldown("luoxia_slant_step", 180);
                SkillSystem.cast(luoxia, CharacterType.SLOT_R);
            }
            if (age == 65) {
                h.assertTrue(PlayerDataProvider.get(luoxia).getCooldown("luoxia_slant_step") == 0,
                        "R-B hero kill resets W cooldown immediately");
                h.assertTrue(LuoxiaBow.hasInstantSweetSpot(luoxia),
                        "R-B hero kill grants Instant Sweet-Spot state");
            }
        }

        @Override
        public void verify() {
            // hero1 = 175, hero2Marked (ignores 2nd-hero reduction + 20% + 25 mark) = 235, hero3 = 175 * 125/260 = 84.13
            h.assertTrue(Math.abs(dmg1 - 175f) < 0.5f, "R-B 1st hero takes 175: " + dmg1);
            h.assertTrue(Math.abs(dmg2 - 235f) < 0.5f, "R-B marked 2nd hero ignores falloff +20% + mark (235): " + dmg2);
            h.assertTrue(Math.abs(dmg3 - 84.1346f) < 0.5f, "R-B 3rd hero takes standard falloff (84.13): " + dmg3);
        }
    }

    /** Lane 7: 风墙拦截、刻衡缓时与生命周期清理。 */
    private final class CombatCompatAndCleanupLane implements Lane {
        final ServerPlayer luoxia, sulan, keheng, cleanArcher, cleanTarget;
        float dmgBlockedByWind;
        int slowedWindowTicks;

        CombatCompatAndCleanupLane(int idx) {
            Vec3 origin = prepareLane(idx);
            luoxia = spawnHero("luoxia", Faction.GUARDIAN, origin, null);
            sulan = spawnHero("sulan", Faction.DESTRUCTION, origin.add(0, 0, 5), null);
            keheng = spawnHero("keheng", Faction.DESTRUCTION, origin.add(-3, 0, 5), null);
            zeroArmor(sulan);
            PlayerDataProvider.get(sulan).setSkillLevel(FirstGroupSkills.node("sulan", 4).getId(), 1); // E-A 风墙
            PlayerDataProvider.get(luoxia).setSkillLevel(FirstGroupSkills.node("luoxia", 5).getId(), 1); // E-B

            cleanArcher = spawnHero("luoxia", Faction.GUARDIAN, origin.add(3, 0, 0), null);
            cleanTarget = spawnHero("shuo", Faction.DESTRUCTION, origin.add(3, 0, 6), null);
            zeroArmor(cleanTarget);
            var cd = PlayerDataProvider.get(cleanArcher);
            cd.setSkillLevel(FirstGroupSkills.node("luoxia", 0).getId(), 1);
            cd.setSkillLevel(FirstGroupSkills.node("luoxia", 2).getId(), 1);
            cd.setSkillLevel(FirstGroupSkills.node("luoxia", 3).getId(), 1);
        }

        @Override
        public void tick(int age) {
            if (age == 1) {
                sulan.setYRot(180); // 面向 -Z（面对落霞）升起风墙
                SkillSystem.cast(sulan, CharacterType.SLOT_E);
                SkillSystem.cast(cleanArcher, CharacterType.SLOT_Q);
            }
            if (age == 5) {
                SkillSystem.cast(cleanArcher, CharacterType.SLOT_W);
            }
            if (age == 12) {
                // 在风墙前朝 sulan 射出 E-B，应被风墙拦截
                luoxia.setYRot(0);
                SkillSystem.cast(luoxia, CharacterType.SLOT_E);
            }
            if (age == 30) {
                dmgBlockedByWind = sulan.getMaxHealth() - sulan.getHealth();
                // 清理 cleanArcher 生命周期：换角/死亡清理所有态
                h.assertTrue(LuoxiaBow.hasInstantSweetSpot(cleanArcher), "cleanArcher has instant before clear");
                LuoxiaBow.input(cleanArcher, LuoxiaBow.PRESS, 1);
                AbilityRuntime.clear(cleanArcher);
                h.assertTrue(!LuoxiaBow.drawing(cleanArcher) && !LuoxiaBow.hasInstantSweetSpot(cleanArcher)
                                && PlayerDataProvider.get(cleanArcher).getBuff("g1_luoxia_dusk_mark") == 0,
                        "AbilityRuntime.clear cleans draw, instant sweet-spot, and dusk mark HUD state");
                // 验证标记也被清掉：用另一人攻击或自己打 cleanTarget 不触发霞痕
                // 测 ActionTime 缓时 0.5x 下甜区拉长至 ~14 真实刻
                ActionTime.apply(cleanArcher.getUUID(), keheng.getUUID(), "test_slow", 0.5,
                        h.getLevel().getGameTime() + 100);
                cleanArcher.getAttribute(ModAttributes.ATTACK_SPEED).setBaseValue(0.7);
                LuoxiaBow.input(cleanArcher, LuoxiaBow.PRESS, 2);
            }
            if (age >= 31 && age <= 75 && LuoxiaBow.drawing(cleanArcher) && LuoxiaBow.inSweetSpot(cleanArcher)) {
                slowedWindowTicks++;
            }
        }

        @Override
        public void verify() {
            h.assertTrue(dmgBlockedByWind == 0f, "Sulan Wind Wall intercepts Luoxia skill arrow: " + dmgBlockedByWind);
            h.assertTrue(slowedWindowTicks >= 13,
                    "Keheng 0.5x action slow scales 7-action-tick sweet-spot window (~14 real ticks): " + slowedWindowTicks);
        }
    }
}
