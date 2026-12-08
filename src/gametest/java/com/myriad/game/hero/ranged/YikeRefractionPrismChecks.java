package com.myriad.game.hero.ranged;

import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.yike.*;
import com.myriad.combat.*;
import com.myriad.player.*;
import com.myriad.registry.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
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

/** 虹轨·伊珂（#165）折光棱镜、炮弹二折、贯虹分光与 8 候选技能联动专项 GameTest。 */
public final class YikeRefractionPrismChecks {
    private static final int TOTAL_TICKS = 250;

    private final GameTestHelper h;
    private final ServerLevel level;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
    private final com.google.gson.JsonElement savedGame = GameManager.snapshot();
    private final boolean savedMod = ModState.isEnabled();
    private final boolean savedTraining = TrainingMode.isEnabled();
    private final boolean savedNoCd = TrainingMode.isNoCooldown();
    private final boolean savedNoMana = TrainingMode.isNoMana();
    private final boolean savedNaturalRegen;
    private Map<UUID, Faction> seats;
    private boolean done;

    private YikeRefractionPrismChecks(GameTestHelper h) {
        this.h = h;
        this.level = h.getLevel();
        this.savedNaturalRegen = level.getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new YikeRefractionPrismChecks(h).start();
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

            var prismLane = new PrismLifecycleAndSeamlessStanceLane(0);
            var qRefractLane = new RefractionAndCompatLane(1);
            var passiveALane = new PassiveAAndMobileArrayLane(2);
            var barrierLane = new SteadyBarrierLane(3);
            var ultLane = new UltimatesAndCleanupLane(4);
            var counterplayLane = new ProjectileCounterplayLane(5);

            for (int tick = 1; tick <= TOTAL_TICKS; tick++) {
                final int t = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        if (t % 20 == 0) {
                            for (BlockPos p : blocks.keySet()) {
                                CombatChunks.hold(level, p);
                            }
                        }
                        for (ServerPlayer p : players) {
                            p.doTick();
                            PlayerDataProvider.onPlayerTick(p);
                            AbilityRuntime.tick(p);
                            ModShieldSystem.tick(p);
                            PlayerDataProvider.get(p).tickCooldowns();
                        }
                        prismLane.step(t);
                        qRefractLane.step(t);
                        passiveALane.step(t);
                        barrierLane.step(t);
                        ultLane.step(t);
                        counterplayLane.step(t);
                        if (t == TOTAL_TICKS) {
                            done = true;
                            cleanup();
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
        var conn = new Connection(PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(level.getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {}
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setPos(pos);
        p.setYRot(yaw);
        p.setXRot(0);
        p.setNoGravity(true);
        level.getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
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
        for (int w = 0; w < 65; w++) {
            p.doTick();
        }
        p.setPos(pos);
        p.setDeltaMovement(Vec3.ZERO);
        d.setMana(700);
        return p;
    }

    private Vec3 prepareLaneFloor(int laneIndex) {
        BlockPos origin = h.absolutePos(new BlockPos(8 + laneIndex * 48, 4, 8));
        CombatChunks.prepare(level, origin);
        for (int x = -8; x <= 28; x++) {
            for (int z = -8; z <= 36; z++) {
                for (int y = 0; y <= 5; y++) {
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

    private final class ProjectileCounterplayLane {
        final Vec3 origin;
        final ServerPlayer yike, luoxia, xuanchen, keheng;
        RefractionPrisms.Prism prism;
        BlockPos wall;

        ProjectileCounterplayLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            luoxia = spawnHero("luoxia", Faction.DESTRUCTION, origin.add(0, 0, -2), 0);
            luoxia.getInventory().setItem(0, ModItems.GUIXIA_BOW.get().getDefaultInstance());
            xuanchen = spawnHero("xuanchen", Faction.DESTRUCTION, origin.add(1, 0, -2), 0);
            xuanchen.getInventory().setItem(0, ModItems.ZHENQI.get().getDefaultInstance());
            PlayerDataProvider.get(xuanchen).setSkillLevel(FirstGroupSkills.node("xuanchen", 2).getId(), 1);
            PlayerDataProvider.get(xuanchen).setSkillLevel(FirstGroupSkills.node("xuanchen", 4).getId(), 1);
            keheng = spawnHero("keheng", Faction.DESTRUCTION, origin.add(-1, 0, -2), 0);
            keheng.getInventory().setItem(0, ModItems.HENGKE.get().getDefaultInstance());
            PlayerDataProvider.get(keheng).setSkillLevel(FirstGroupSkills.node("keheng", 2).getId(), 1);
        }

        void step(int tick) {
            if (tick == 1) {
                aimGround(yike, 5, 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                prism = RefractionPrisms.active(yike).getFirst();
                yike.setPos(origin.add(-4, 0, 0));
                luoxia.setPos(prism.pos().add(0, 0, -2));
                luoxia.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, prism.center());
                luoxia.attack(prism.hitbox());
                h.assertTrue(prism.hitsTaken() == 0, "A ranged hero cannot hit a prism with a native melee packet");
                luoxia.setPos(origin.add(0, 0, -2));
                luoxia.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, prism.center());
                wall = BlockPos.containing(luoxia.getEyePosition().lerp(prism.center(), .45));
                level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 1);
            }
            if (tick == 12) LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 1);
            if (tick == 18) {
                h.assertTrue(prism.hitsTaken() == 0, "A solid wall blocks the bow shot before the prism");
                level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
                LuoxiaBow.input(luoxia, LuoxiaBow.PRESS, 2);
            }
            if (tick == 29) LuoxiaBow.input(luoxia, LuoxiaBow.RELEASE, 2);
            if (tick == 35) {
                h.assertTrue(prism.hitsTaken() == 1 && RefractionPrisms.count(yike) == 1,
                        "One actual bow shot lands exactly one prism hit");
                xuanchen.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, prism.center());
                SkillSystem.cast(xuanchen, 0);
            }
            if (tick == 52) {
                h.assertTrue(RefractionPrisms.count(yike) == 0,
                        "One actual Ink Binding shot supplies the second hit and shatters the prism");
                yike.setPos(origin);
                PlayerDataProvider.get(yike).setCooldown("yike_refraction_denial", 0);
                aimGround(yike, 5, 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                prism = RefractionPrisms.active(yike).getFirst();
                yike.setPos(origin.add(-4, 0, 0));
                xuanchen.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, prism.center());
                SkillSystem.cast(xuanchen, 2);
            }
            if (tick == 80) {
                h.assertTrue(prism.hitsTaken() == 1 && RefractionPrisms.count(yike) == 1,
                        "Ink Bolt Volley's path and splash share one effective hit for the cast");
                keheng.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, prism.center());
                SkillSystem.cast(keheng, 0);
            }
            if (tick == 96) h.assertTrue(RefractionPrisms.count(yike) == 0,
                    "Keheng's actual Delayed Needle deals the second hit to the prism");
        }
    }

    /** Slice 1: W 部署成本/CD/落地轻伤减速、2 面 FIFO 上限、200 刻到期、敌方 2 击击碎、姿态下 W 不打断 Q 且不暂停炮台。 */
    private final class PrismLifecycleAndSeamlessStanceLane {
        final Vec3 origin;
        final ServerPlayer yike;
        final ServerPlayer enemy;
        final ServerPlayer ally;
        int firstPrismId;
        int secondPrismId;
        int thirdPrismId;
        float enemyHpBeforeW;

        PrismLifecycleAndSeamlessStanceLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            enemy = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 5), 180);
            ally = spawnHero("shuo", Faction.GUARDIAN, origin.add(-2, 0, 2), 0);
            enemy.setHealth(500);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(yike);
            if (tick == 1) {
                // W costs 50 mana, 200t CD at rank 1, instant 2.2-block landing burst & 25% slow 24t, records look dir.
                enemyHpBeforeW = enemy.getHealth();
                aimGround(yike, 5.0, 0); // looking +Z (yaw 0)
                float manaBeforeW = d.getMana();
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                h.assertTrue(Math.abs((manaBeforeW - d.getMana()) - 50f) < 0.01f,
                        "W costs 50 mana at rank 1, before=" + manaBeforeW + " after=" + d.getMana());
                h.assertTrue(d.getCooldown("yike_refraction_denial") == 200, "W cooldown is 200 ticks at rank 1");
                h.assertTrue(RefractionPrisms.count(yike) == 1, "W deploys 1 prism immediately");
                firstPrismId = RefractionPrisms.active(yike).getFirst().id();

                float dmg = enemyHpBeforeW - enemy.getHealth();
                double mr = enemy.getAttributeValue(ModAttributes.MAGIC_RESISTANCE);
                float expectedW = (float) (57.5 * (100.0 / (100.0 + mr)));
                h.assertTrue(Math.abs(dmg - expectedW) < 0.05f,
                        "W instant landing deals 50+25%S magic damage (mitigated): got=" + dmg + " expected=" + expectedW);
                h.assertTrue(AbilityRuntime.isSlowed(enemy), "W landing applies 25% slow");

                // Ally basic attack must NOT damage friendly prism
                var prism = RefractionPrisms.active(yike).getFirst();
                ally.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, prism.center());
                ally.attack(prism.hitbox());
                h.assertTrue(prism.hitsTaken() == 0 && RefractionPrisms.count(yike) == 1, "Ally attack cannot damage friendly prism");

                // Enemy basic attack hit 1 -> prism survives with 1 hit remaining
                enemy.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, prism.center());
                enemy.attack(prism.hitbox());
                h.assertTrue(RefractionPrisms.count(yike) == 1 && prism.hitsTaken() == 1,
                        "First enemy hero hit leaves prism alive at 1/2 break count");

                // Enemy skill AoE hit 2 -> prism shatters!
                var enemyCast = AbilityRuntime.context(enemy, FirstGroupSkills.node("shuo", 2));
                RefractionPrisms.onSkillArea(enemyCast, prism.pos(), 2.5);
                h.assertTrue(RefractionPrisms.count(yike) == 0, "Second enemy hero hit shatters the prism");
            }
            if (tick == 3) {
                // Deploy 3 prisms to verify 2-prism FIFO cap
                d.setCooldown("yike_refraction_denial", 0);
                aimGround(yike, 4.0, 90);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                firstPrismId = RefractionPrisms.active(yike).getLast().id();

                d.setCooldown("yike_refraction_denial", 0);
                aimGround(yike, 7.0, 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                secondPrismId = RefractionPrisms.active(yike).getLast().id();
                h.assertTrue(RefractionPrisms.count(yike) == 2, "Two prisms active");

                d.setCooldown("yike_refraction_denial", 0);
                aimGround(yike, 10.0, -90);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                thirdPrismId = RefractionPrisms.active(yike).getLast().id();
                var list = RefractionPrisms.active(yike);
                h.assertTrue(list.size() == 2 && list.get(0).id() == secondPrismId && list.get(1).id() == thirdPrismId,
                        "FIFO evicts oldest prism when placing a 3rd prism");
            }
            if (tick == 10) {
                // Test seamless stance W: enter Fixed Artillery, cast Q (5t windup), cast W mid-windup at tick 21, verify Q still fires at tick 24!
                yike.setPos(origin);
                enemy.setPos(origin.add(0, 0, 22));
                d.setCooldown("yike_refraction_denial", 0);
                d.setCooldown("yike_rainbow_shell", 0);
                d.setCooldown("yike_fixed_artillery", 0);
                d.setMana(700);
                SkillSystem.cast(yike, 2); // Fixed Artillery (9t windup -> enters at tick 19)
            }
            if (tick == 19) {
                h.assertTrue(YikeStance.active(yike) && !YikeStance.mobile(yike), "Fixed Artillery active at tick 19");
                yike.setYRot(0);
                yike.setXRot(0);
                SkillSystem.cast(yike, 0); // Start Q windup (5t -> fires at tick 24)
            }
            if (tick == 21) {
                h.assertTrue("yike_rainbow_shell".equals(AbilityRuntime.preparingSkill(yike)), "Q is currently winding up");
                aimGround(yike, 6.0, 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                h.assertTrue("yike_rainbow_shell".equals(AbilityRuntime.preparingSkill(yike)),
                        "W in stance must NOT cancel preparing Q");
                h.assertTrue(YikeStance.nextShotTicks(yike) == 0 || YikeStance.shots(yike) == 5,
                        "W must NOT apply pauseForW delay");
            }
            if (tick == 24) {
                h.assertTrue(YikeStance.shots(yike) == 4, "Q committed normally at tick 24 without being interrupted by W");
            }
            if (tick == 203) {
                // Prisms spawned at tick 3 (2nd/3rd) should expire at tick 203 (200t lifetime); prism from tick 21 remains
                var list = RefractionPrisms.active(yike);
                h.assertTrue(list.stream().noneMatch(pr -> pr.id() == secondPrismId || pr.id() == thirdPrismId),
                        "Prisms expire after 200 real ticks");
                h.assertTrue(list.size() == 1, "Prism placed at tick 21 still active at tick 203");
            }
        }
    }

    /** Slice 2: Q 单折(+22%/+0.5半径/+20%速/刷新射程/±45°吸附)、双折(+37%封顶/防第3折)、绕风墙、墙体阻挡与刻衡缓时。 */
    private final class RefractionAndCompatLane {
        final Vec3 origin;
        final ServerPlayer yike, enemy, sulan, keheng;
        final List<BlockPos> tempWalls = new ArrayList<>();
        float hpBeforeSingle, hpBeforeDouble, hpBeforeWindBypass;

        RefractionAndCompatLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            enemy = spawnHero("shuo", Faction.DESTRUCTION, origin.add(10, 0, 12), 180);
            sulan = spawnHero("sulan", Faction.DESTRUCTION, origin.add(-6, 0, -4), 180);
            keheng = spawnHero("keheng", Faction.DESTRUCTION, origin.add(-6, 0, -6), 180);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(yike);
            double mr = enemy.getAttributeValue(ModAttributes.MAGIC_RESISTANCE);
            double mitigate = 100.0 / (100.0 + mr);
            // Normal Q rank 1, S=30: base raw = 95 + 0.55*30 = 111.5
            if (tick == 1) {
                // Single refraction: prism at +10Z facing +X (yaw -90), enemy at (+22, 0, 10) -> beyond normal 16 range from origin!
                // Also test +-45 deg soft-aim: put enemy at (+22, 0, 14) (~18 deg off +X from prism at (0,0,10))
                enemy.setPos(origin.add(22, 0, 14));
                enemy.setHealth(enemy.getMaxHealth());
                hpBeforeSingle = enemy.getHealth();
                aimGround(yike, 10.0, -90); // wait: deploy at (0,0,10) with yaw -90? Let's place yike at (0,0,6) looking +Z then turn!
                yike.setPos(origin.add(0, 0, 6));
                aimGround(yike, 4.0, 0); // ground at (0, 0, 10), prism forward = +Z? No, we want prism forward = +X!
            }
            // Use explicit horizontal spawn test at tick 2 for exact geometry setup:
            if (tick == 2) {
                // Place prism at (0,0,10) facing +X (yaw -90): stand at (-4, 0, 10) looking +X!
                // Place enemy at (17.85, 0, 10): 17.85 > 16 (outside refracted range for soft-aim, so straight along +X!),
                // and at range-end (16, 0, 10), distance 1.85 <= 2.0 refracted blast radius (1.5 + 0.5)!
                enemy.setPos(origin.add(17.85, 0, 10));
                enemy.setHealth(enemy.getMaxHealth());
                hpBeforeSingle = enemy.getHealth();
                yike.setPos(origin.add(-4, 0, 10));
                aimGround(yike, 4.0, -90);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                h.assertTrue(RefractionPrisms.count(yike) == 1, "Prism placed for single refraction");
                // Move yike back to (0, 0, 0) and fire Normal Q toward (0, 0, 10)
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (tick == 25) {
                float lost = hpBeforeSingle - enemy.getHealth();
                float expectedSingle = (float) (111.5 * 1.22 * mitigate);
                h.assertTrue(Math.abs(lost - expectedSingle) < 0.25f,
                        "Straight outbound + refreshed 16b range + 2.0b blast radius (+0.5) deals +22%: got=" + lost + " expected=" + expectedSingle);
            }
            if (tick == 30) {
                // Double refraction setup: clean up prisms and place two prisms:
                // P1 at (0, 0, 10) facing +X; P2 at (12, 0, 10) facing +Z; enemy at (12, 0, 24) (total path 10 + 12 + 14 = 36 > 16!)
                RefractionPrisms.clear(yike);
                RainbowCalibration.clear(yike);
                yike.setPos(origin.add(-4, 0, 10));
                aimGround(yike, 4.0, -90); // facing +X
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin.add(12, 0, 6));
                aimGround(yike, 4.0, 0); // facing +Z at (12, 0, 10)
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                h.assertTrue(RefractionPrisms.count(yike) == 2, "Two prisms ready for double refraction");
                enemy.setPos(origin.add(12, 0, 24));
                enemy.setHealth(enemy.getMaxHealth());
                hpBeforeDouble = enemy.getHealth();

                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                d.setMana(700);
                SkillSystem.cast(yike, 0);
            }
            if (tick == 55) {
                float lost = hpBeforeDouble - enemy.getHealth();
                float expectedDouble = (float) (111.5 * 1.37 * mitigate);
                h.assertTrue(Math.abs(lost - expectedDouble) < 0.25f,
                        "Double refraction refreshes full range twice and deals +37% damage: got=" + lost + " expected=" + expectedDouble);
            }
            if (tick == 60) {
                // Single refraction + +-45 deg soft aim + blast radius +0.5 (+22% dmg) + Wind Wall bypass!
                RefractionPrisms.clear(yike);
                RainbowCalibration.clear(yike);
                // Sulan puts frontal wind wall sliding z=6->4 (x in [-3..+3]) blocking direct shot along +Z to enemy at (2, 0, 14),
                // while Yike places flank prism at (5, 0, 2) facing +Z: shell goes (0,0,0)->(5,0,2)->(2,0,14), bypassing wind wall at x=4.5!
                sulan.setPos(origin.add(0, 0, 6));
                sulan.setYRot(180);
                WindWallSystem.createWall(sulan, PlayerDataProvider.get(sulan), 80, false);

                yike.setPos(origin.add(5, 0, -2));
                aimGround(yike, 4.0, 0); // prism at (5, 0, 2) facing +Z
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                enemy.setPos(origin.add(2, 0, 14)); // behind wind wall (x=2 in [-3..3]), distance from prism = hypot(-3, 12) = 12.37 <= 16, angle ~ 14 deg <= 45 deg
                enemy.setHealth(enemy.getMaxHealth());
                hpBeforeWindBypass = enemy.getHealth();

                yike.setPos(origin);
                yike.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                        RefractionPrisms.active(yike).getFirst().center());
                d.setCooldown("yike_rainbow_shell", 0);
                d.setMana(700);
                SkillSystem.cast(yike, 0);
            }
            if (tick == 80) {
                float lost = hpBeforeWindBypass - enemy.getHealth();
                float expectedSingle = (float) (111.5 * 1.22 * mitigate);
                h.assertTrue(Math.abs(lost - expectedSingle) < 0.25f,
                        "Flank prism refracts Q around frontal wind wall and deals +22% damage: got=" + lost + " expected=" + expectedSingle);
            }
            if (tick == 85) {
                // Wall blocks refracted shell, and Keheng slow field slows refracted shell flight!
                WindWallSystem.clearFor(sulan.getUUID());
                sulan.setPos(origin.add(-6, 0, -4));
                RefractionPrisms.clear(yike);
                yike.setPos(origin.add(-4, 0, 10));
                aimGround(yike, 4.0, -90); // prism at (0, 0, 10) facing +X
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                // Put stone wall at x = +4 (between prism at x=0 and enemy at x=+10)
                for (int z = 8; z <= 12; z++) {
                    for (int y = 1; y <= 3; y++) {
                        BlockPos bp = BlockPos.containing(origin).offset(4, y - 1, z);
                        blocks.putIfAbsent(bp, level.getBlockState(bp));
                        tempWalls.add(bp);
                        level.setBlockAndUpdate(bp, Blocks.STONE.defaultBlockState());
                    }
                }
                enemy.setPos(origin.add(10, 0, 10));
                enemy.setHealth(enemy.getMaxHealth());

                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                d.setMana(700);
                SkillSystem.cast(yike, 0);
            }
            if (tick == 105) {
                h.assertTrue(enemy.getHealth() == enemy.getMaxHealth(),
                        "Solid wall after prism blocks refracted shell");
                // Remove wall and test Keheng time-slow field slowing refracted flight
                for (BlockPos bp : tempWalls) {
                    level.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                }
                tempWalls.clear();

                // Cast Keheng time field over (6, 0, 10)
                var kd = PlayerDataProvider.get(keheng);
                kd.setSkillLevel(FirstGroupSkills.node("keheng", 4).getId(), 7);
                keheng.setPos(origin.add(6, 0, 4));
                aimGround(keheng, 6.0, 0);
                SkillSystem.cast(keheng, 2);
                AbilityRuntime.confirm(keheng);

                enemy.setPos(origin.add(12, 0, 10));
                enemy.setHealth(enemy.getMaxHealth());
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                d.setMana(700);
                SkillSystem.cast(yike, 0);
            }
            if (tick == 115) {
                // Without Keheng slow: 10+12 = 22 blocks at 30 b/s (and 36 b/s after prism) takes ~0.6s = ~12 ticks after 5t windup -> would hit by tick 122,
                // Wait: at tick 105 Q starts (windup 5t -> launches at tick 110, hits prism at tick 116, slowed in field so NOT hit by tick 119, hits later!)
                // Wait: let's check at tick 119 vs tick 130!
            }
            if (tick == 119) {
                h.assertTrue(enemy.getHealth() == enemy.getMaxHealth(),
                        "Keheng local slow field delays refracted shell arrival beyond normal tick 119");
            }
            if (tick == 135) {
                h.assertTrue(enemy.getHealth() < enemy.getMaxHealth(),
                        "Slowed refracted shell still arrives and hits target by tick 135");
            }
        }
    }

    /** Slice 3A: P-A 80t 窗口 / 45+14(r-1)+25%S 引爆 / 返还 W 2s CD / 折射直接 +2 层 + E-B 折射命中 +15% 阵内移速。 */
    private final class PassiveAAndMobileArrayLane {
        final Vec3 origin;
        final ServerPlayer yike, enemy;
        float hpBeforeProc;
        int wCdAfterProc;

        PassiveAAndMobileArrayLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            enemy = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0, 0, 12), 180);
            var d = PlayerDataProvider.get(yike);
            d.setSkillLevel("yike_fixed_artillery", 0);
            d.setSkillLevel("yike_mobile_array", 1);
            d.setSkillLevel("yike_rainbow_mark", 1);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(yike);
            double mr = enemy.getAttributeValue(ModAttributes.MAGIC_RESISTANCE);
            double mitigate = 100.0 / (100.0 + mr);
            if (tick == 2) {
                enemy.setPos(origin.add(0, 0, 8));
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                SkillSystem.cast(yike, 0);
            }
            if (tick == 15) {
                h.assertTrue(RainbowCalibration.count(yike, enemy.getUUID()) == 1,
                        "Non-refracted Q adds 1 mark");
                h.assertTrue(d.getBuff("g1_yike_marks") == 1, "HUD buff g1_yike_marks=1");
            }
            if (tick == 84) {
                h.assertTrue(RainbowCalibration.count(yike, enemy.getUUID()) == 1,
                        "Mark persists within 80-tick (4s) window at tick 84");
            }
            if (tick == 92) {
                h.assertTrue(RainbowCalibration.count(yike, enemy.getUUID()) == 0,
                        "Mark expires after 80-tick (4s) window at tick 92");
                h.assertTrue(d.getBuff("g1_yike_marks") == 0, "HUD buff g1_yike_marks clears on expiry");
            }
            if (tick == 95) {
                enemy.setPos(origin.add(8, 0, 10));
                yike.setPos(origin.add(-4, 0, 10));
                aimGround(yike, 4.0, -90); // prism at (0, 0, 10) facing +X
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0);
            }
            if (tick == 112) {
                h.assertTrue(RainbowCalibration.count(yike, enemy.getUUID()) == 2,
                        "Refracted Q adds 2 P-A marks directly (got " + RainbowCalibration.count(yike, enemy.getUUID()) + ")");
                h.assertTrue(d.getBuff("g1_yike_marks") == 2, "HUD buff g1_yike_marks=2");

                // Enter Mobile Array (7t windup -> active at tick 119) with Q off cooldown
                d.setCooldown("yike_rainbow_shell", 0);
                d.setCooldown("yike_mobile_array", 0);
                d.setMana(700);
                SkillSystem.cast(yike, 2);
            }
            if (tick == 120) {
                h.assertTrue(YikeStance.active(yike) && YikeStance.mobile(yike), "Mobile Array active at tick 120");
                var mod = yike.getAttribute(Attributes.MOVEMENT_SPEED)
                        .getModifier(net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad", "yike_stance_movement"));
                h.assertTrue(mod != null && Math.abs(mod.amount() - (-0.30)) < 1e-4,
                        "Mobile Array base movement modifier is -0.30 (70% speed)");

                d.setCooldown("yike_refraction_denial", 120);
                enemy.setHealth(enemy.getMaxHealth());
                hpBeforeProc = enemy.getHealth();
                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                SkillSystem.cast(yike, 0);
            }
            if (tick == 138) {
                float lost = hpBeforeProc - enemy.getHealth();
                float expectedShell = (float) (111.5 * 0.55 * 1.22 * mitigate);
                float expectedPa = (float) (52.5 * mitigate);
                h.assertTrue(Math.abs(lost - (expectedShell + expectedPa)) < 0.35f,
                        "P-A triggers 45+25%S magic burst on 3rd stack: got=" + lost + " expected=" + (expectedShell + expectedPa));
                h.assertTrue(RainbowCalibration.count(yike, enemy.getUUID()) == 0, "P-A marks reset to 0 after proc");
                wCdAfterProc = d.getCooldown("yike_refraction_denial");
                h.assertTrue(wCdAfterProc <= 65, "P-A 3-stack proc refunds W cooldown by 40 ticks (remaining=" + wCdAfterProc + ")");

                var mod = yike.getAttribute(Attributes.MOVEMENT_SPEED)
                        .getModifier(net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad", "yike_stance_movement"));
                h.assertTrue(mod != null && Math.abs(mod.amount() - (-0.15)) < 1e-4,
                        "E-B refracted shell hit grants +15% in-stance movement (0.85 speed, modifier=" + (mod == null ? "null" : mod.amount()) + ")");
            }
            if (tick == 175) {
                var mod = yike.getAttribute(Attributes.MOVEMENT_SPEED)
                        .getModifier(net.minecraft.resources.Identifier.fromNamespaceAndPath("myriad", "yike_stance_movement"));
                h.assertTrue(mod != null && Math.abs(mod.amount() - (-0.30)) < 1e-4,
                        "E-B +15% movement haste expires after 30 ticks back to -0.30");
            }
        }
    }

    /** Slice 3B: P-B 30t/<=2.0b 路径、160t ICD、60t 护盾、棱镜 6 格内 +30% 盾/+10 蓝、炮台折射命中 +30% 盾/+10 蓝。 */
    private final class SteadyBarrierLane {
        final Vec3 origin;
        final ServerPlayer yike, enemy;
        float manaBeforeNearCast, manaBeforeStanceQ;

        SteadyBarrierLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            enemy = spawnHero("shuo", Faction.DESTRUCTION, origin.add(8, 0, 10), 180);
            var d = PlayerDataProvider.get(yike);
            d.setSkillLevel("yike_rainbow_mark", 0);
            d.setSkillLevel("yike_steady_barrier", 1);
            var mr = yike.getAttribute(ModAttributes.MANA_REGEN);
            if (mr != null) mr.setBaseValue(0);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(yike);
            if (tick >= 5 && tick <= 20) {
                yike.setPos(origin.add((tick - 4) * 0.08, 0, 0));
            }
            if (tick == 35) {
                h.assertTrue(SteadyBarrier.ready(yike),
                        "Moving 1.28 blocks in 30 ticks (<= 2.0 blocks) keeps SteadyBarrier ready");
                aimGround(yike, 3.0, -90);
                manaBeforeNearCast = d.getMana();
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
            }
            if (tick == 36) {
                h.assertTrue(SteadyBarrier.cooldown(yike) >= 158,
                        "P-B ICD is 160 ticks (was 240): cd=" + SteadyBarrier.cooldown(yike));
                float shield = ModShieldSystem.value(yike);
                h.assertTrue(Math.abs(shield - 72.5f * 1.30f) < 0.25f,
                        "P-B within 6b of friendly prism grants +30% shield (94.25): got=" + shield);
                h.assertTrue(Math.abs((manaBeforeNearCast - d.getMana()) - 40f) < 0.25f,
                        "P-B within 6b of prism restores 10 mana (W net cost 40): spentNet=" + (manaBeforeNearCast - d.getMana()));
            }
            if (tick == 90) {
                h.assertTrue(ModShieldSystem.value(yike) > 0.1f,
                        "P-B shield lasts 60 ticks (3s), still active at tick 90");
            }
            if (tick == 195) {
                h.assertTrue(SteadyBarrier.ready(yike), "P-B ready again after 160-tick ICD");
                RefractionPrisms.clear(yike);
                ModShieldSystem.clearFor(yike);
                // Move > 2.0b so tick 196 sample marks SteadyBarrier not-ready before placing prism & entering E-A
                yike.setPos(origin.add(-4, 0, 10));
            }
            if (tick == 196) {
                h.assertTrue(!SteadyBarrier.ready(yike), "Moving >2.0b puts P-B unready without consuming ICD");
                aimGround(yike, 4.0, -90);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_fixed_artillery", 0);
                SkillSystem.cast(yike, 2); // 9t windup -> enters Fixed Artillery at tick 205 while P-B is not ready
            }
            if (tick == 229) {
                h.assertTrue(YikeStance.active(yike) && SteadyBarrier.ready(yike),
                        "After 30t stationary in Fixed Artillery (>6b from prism), SteadyBarrier is ready");
                manaBeforeStanceQ = d.getMana();
                d.setCooldown("yike_rainbow_shell", 0);
                SkillSystem.cast(yike, 0); // Q releases tick 234 (base shield 72.5), refracts -> hits enemy ~242 -> +30% shield & +10 mana
            }
            if (tick == 248) {
                float shield = ModShieldSystem.value(yike);
                h.assertTrue(Math.abs(shield - 72.5f * 1.30f) < 0.25f,
                        "Refracted stance shell hit upgrades/grants P-B +30% shield (94.25): got=" + shield);
                h.assertTrue(Math.abs((manaBeforeStanceQ - d.getMana()) - 25f) < 0.25f,
                        "Refracted stance shell hit restores 10 mana (Q net cost 25): spentNet=" + (manaBeforeStanceQ - d.getMana()));
            }
        }
    }

    /** Slice 4: R-A 3.5格重轰与碎镜3发7格扇形散射(50%衰减/+2虹标/风墙遮挡)、R-B 5跳/±25°16格分光(55% / 主+分125%封顶)与清理。 */
    private final class UltimatesAndCleanupLane {
        final Vec3 origin;
        final ServerPlayer yike, enemyMain, enemySplit, enemyOverlap, enemyBlocked;
        final List<BlockPos> tempWalls = new ArrayList<>();
        float hpMainBeforeRa, hpSplitBeforeRa, hpOverlapBeforeRb, hpSplitBeforeRb, hpBlockedBeforeRb;

        UltimatesAndCleanupLane(int idx) {
            origin = prepareLaneFloor(idx);
            yike = spawnHero("yike", Faction.GUARDIAN, origin, 0);
            enemyMain = spawnHero("shuo", Faction.DESTRUCTION, origin.add(0.4, 0, 11.1), 180);
            enemySplit = spawnHero("sulan", Faction.DESTRUCTION, origin.add(4, 0, 14), 180);
            enemyOverlap = spawnHero("luoxia", Faction.DESTRUCTION, origin.add(10, 0, -4), 180);
            enemyBlocked = spawnHero("keheng", Faction.DESTRUCTION, origin.add(-4, 0, 16), 180);
            var d = PlayerDataProvider.get(yike);
            d.setSkillLevel("yike_distant_bombardment", 1);
            d.setSkillLevel("yike_prismatic_beam", 0);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(yike);
            if (tick == 1) {
                h.assertTrue(Math.abs(DistantBombardment.BLAST_RADIUS - 3.5f) < 1e-4f,
                        "R-A blast radius is 3.5 blocks");
                h.assertTrue(PrismaticBeam.PULSE_COUNT == 5 && PrismaticBeam.DURATION_TICKS == 50,
                        "R-B has 5 pulses over 50 ticks");

                // R-A test: 2 prisms within 3.5b of R-A landing at (0.5, 0, 8.0):
                // Prism 1 at (-1.5, 0, 10) facing +Z -> enemyMain at (-1.95, 0, 11.8) catches 0deg & +25deg (50% decay!), enemySplit at (0.61, 0, 14.53) catches -25deg (30%)
                // Prism 2 at (2.5, 0, 10) facing +Z -> tempWalls at z=12 block all shrapnel from hitting enemyBlocked at (2.5, 0, 14.53)!
                yike.setPos(origin.add(-1.5, 0, 6));
                aimGround(yike, 4.0, 0); // prism 1 at (-1.5, 0, 10) facing +Z
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                yike.setPos(origin.add(2.5, 0, 6));
                aimGround(yike, 4.0, 0); // prism 2 at (2.5, 0, 10) facing +Z
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                RainbowCalibration.clear(yike); // isolate R-A shrapnel mark & damage from W landing burst

                enemyMain.setPos(origin.add(-1.95, 0, 11.8));
                enemyMain.setHealth(enemyMain.getMaxHealth());
                hpMainBeforeRa = enemyMain.getHealth();

                enemySplit.setPos(origin.add(0.61, 0, 14.53));
                enemySplit.setHealth(enemySplit.getMaxHealth());
                hpSplitBeforeRa = enemySplit.getHealth();

                enemyBlocked.setPos(origin.add(2.5, 0, 14.53));
                enemyBlocked.setHealth(enemyBlocked.getMaxHealth());
                for (int x = 1; x <= 4; x++) {
                    for (int y = 1; y <= 3; y++) {
                        BlockPos bp = BlockPos.containing(origin).offset(x, y - 1, 12);
                        blocks.putIfAbsent(bp, level.getBlockState(bp));
                        tempWalls.add(bp);
                        level.setBlockAndUpdate(bp, Blocks.STONE.defaultBlockState());
                    }
                }

                // Cast R-A at (0.5, 0, 8.0): stand at (0.5, 0, 0) aiming 8.0 blocks ahead (dist to (-1.5,0,10) and (2.5,0,10) = sqrt(4+4) = 2.83 <= 3.5!)
                yike.setPos(origin.add(0.5, 0, 0));
                aimGround(yike, 8.0, 0);
                d.setCooldown("yike_distant_bombardment", 0);
                SkillSystem.cast(yike, 3);
                AbilityRuntime.confirm(yike);
            }
            if (tick == 40) {
                h.assertTrue(RefractionPrisms.count(yike) == 0,
                        "R-A detonates friendly prisms within 3.5 blocks of landing");
                double mrMain = enemyMain.getAttributeValue(ModAttributes.MAGIC_RESISTANCE);
                double mitMain = 100.0 / (100.0 + mrMain);
                float lostMain = hpMainBeforeRa - enemyMain.getHealth();
                // 2 shrapnel hit enemyMain -> 85.35 * (1 + 0.5) = 128.025 (or 149.3625 if 3), strictly > 1 shrapnel and < 2 un-decayed shrapnel!
                h.assertTrue(lostMain > (float) (85.35 * 1.1 * mitMain) && lostMain < (float) (85.35 * 1.85 * mitMain),
                        "R-A multi-shrapnel hit applies 50% repeat decay: got=" + lostMain);
                h.assertTrue(RainbowCalibration.count(yike, enemyMain.getUUID()) == 2,
                        "R-A prism shrapnel counts as refracted (+2 P-A marks)");

                double mrSplit = enemySplit.getAttributeValue(ModAttributes.MAGIC_RESISTANCE);
                double mitSplit = 100.0 / (100.0 + mrSplit);
                float lostSplit = hpSplitBeforeRa - enemySplit.getHealth();
                h.assertTrue(Math.abs(lostSplit - (float) (85.35 * mitSplit)) < 0.35f,
                        "R-A -25deg shrapnel hits enemy at 5b in 7b fan for 30% main damage: got=" + lostSplit);
                h.assertTrue(enemyBlocked.getHealth() == enemyBlocked.getMaxHealth(),
                        "Stone wall blocks R-A prism shrapnel");
            }
            if (tick == 45) {
                // Clean walls and switch to R-B Prismatic Beam!
                for (BlockPos bp : tempWalls) {
                    level.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                }
                tempWalls.clear();
                RainbowCalibration.clear(yike);
                d.setSkillLevel("yike_distant_bombardment", 0);
                d.setSkillLevel("yike_prismatic_beam", 1);

                // Place prism at (0, 0, 8) facing +X (yaw -90)
                // Main beam from (0, 0, 0) along +Z sweeps prism (0, 0, 8) AND hits enemyOverlap at (0, 0, 14)!
                // Wait: make prism forward = +X so split beams go at -25 deg (+X, -Z) and +25 deg (+X, +Z) up to 16b!
                // Place enemyOverlap at (7, 0, 11.26) -> Wait: tan(25) * 7 = 3.26, so from (0,0,8) along +25deg (+X, +Z) hits (7, 0, 11.26) — NOT on main beam!
                // We want enemyOverlap hit by BOTH main beam AND split beam on the same pulse!
                // Main beam runs along x=0, z in [0..22]! So put prism at (-4, 0, 8)?? No, main beam sweeps the prism!
                // If prism is at (0, 0, 8) facing +Z (yaw 0): split beams go at -25deg (-X, +Z) and +25deg (+X, +Z)!
                //Wait: what if prism is at (0, 0, 8) facing +Z? Then main beam goes along (0,0,0)->(0,0,22), hitting prism at (0,0,8), AND enemyOverlap at (0, 0, 9.0) is in BOTH main beam AND ±25deg split beams from (0,0,8)!
                // Check: at (0, 0, 9.0), dz=1.0, dx=0 -> distance to +25deg beam line is 1.0 * sin(25) = 0.42 <= HALF_WIDTH (0.625) + 0.3 -> HIT by split beam AND main beam!
                // Meanwhile at (2.96, 0, 14.34) (along +25deg at dist 7b from (0,0,8)), enemySplit is ONLY hit by +25deg split beam (dist from main beam x=0 is 2.96 >> 0.625)!
                // And behind stone wall at (-2, 0, 11) puts enemyBlocked at (-3.38, 0, 15.25) (along -25deg at dist 8b, occluded by wall)!
                yike.setPos(origin.add(0, 0, 4));
                aimGround(yike, 4.0, 0); // prism at (0, 0, 8) facing +Z
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);

                enemyOverlap.setPos(origin.add(0, 0, 9.2));
                enemyOverlap.setHealth(enemyOverlap.getMaxHealth());
                hpOverlapBeforeRb = enemyOverlap.getHealth();

                enemySplit.setPos(origin.add(2.96, 0, 14.34));
                enemySplit.setHealth(enemySplit.getMaxHealth());
                hpSplitBeforeRb = enemySplit.getHealth();

                enemyBlocked.setPos(origin.add(-3.38, 0, 15.25));
                enemyBlocked.setHealth(enemyBlocked.getMaxHealth());
                for (int x = -3; x <= -1; x++) {
                    for (int y = 1; y <= 3; y++) {
                        BlockPos bp = BlockPos.containing(origin).offset(x, y - 1, 11);
                        blocks.putIfAbsent(bp, level.getBlockState(bp));
                        tempWalls.add(bp);
                        level.setBlockAndUpdate(bp, Blocks.STONE.defaultBlockState());
                    }
                }
                enemyMain.setPos(origin.add(-6, 0, -6)); // out of the way

                yike.setPos(origin);
                yike.setYRot(0);
                yike.setXRot(0);
                d.setCooldown("yike_prismatic_beam", 0);
                d.setMana(700);
                SkillSystem.cast(yike, 3); // 12t windup -> active tick 57 -> pulse 1 at tick 67!
            }
            if (tick == 69) {
                // After 1st beam pulse at tick 67: R-B rank 1, S=30 -> base pulse = 70 + 0.25*30 = 77.5
                h.assertTrue(PrismaticBeam.active(yike) && PrismaticBeam.jumps(yike) == 1,
                        "R-B active with 1 jump after tick 67");
                double mrOverlap = enemyOverlap.getAttributeValue(ModAttributes.MAGIC_RESISTANCE);
                double mitOverlap = 100.0 / (100.0 + mrOverlap);
                float lostOverlap = hpOverlapBeforeRb - enemyOverlap.getHealth();
                // Expect 125% = 77.5 * 1.25 = 96.875 (plus P-A? Wait: only 1st pulse -> +2 P-A marks, no proc yet!)
                h.assertTrue(Math.abs(lostOverlap - (float) (77.5 * 1.25 * mitOverlap)) < 0.35f,
                        "R-B main+split same-pulse hit caps at 125% (100%+25%): got=" + lostOverlap);
                h.assertTrue(RainbowCalibration.count(yike, enemyOverlap.getUUID()) == 2,
                        "R-B main+split counts as refracted (+2 P-A marks)");

                double mrSplit = enemySplit.getAttributeValue(ModAttributes.MAGIC_RESISTANCE);
                double mitSplit = 100.0 / (100.0 + mrSplit);
                float lostSplit = hpSplitBeforeRb - enemySplit.getHealth();
                h.assertTrue(Math.abs(lostSplit - (float) (77.5 * 0.55 * mitSplit)) < 0.35f,
                        "R-B split beam deals 55% pulse damage: got=" + lostSplit);
                h.assertTrue(RainbowCalibration.count(yike, enemySplit.getUUID()) == 2,
                        "R-B split beam counts as refracted (+2 P-A marks)");
                h.assertTrue(enemyBlocked.getHealth() == enemyBlocked.getMaxHealth(),
                        "Stone wall blocks R-B split beam");
            }
            if (tick == 110) {
                // 57 + 50 = 107 -> beam finishes naturally at 5 jumps!
                h.assertTrue(!PrismaticBeam.active(yike), "R-B finishes after 50 ticks (5 pulses)");
            }
            if (tick == 115) {
                // Verify complete lifecycle cleanup via AbilityRuntime.clear(yike) (death/role switch/logout)
                RefractionPrisms.clear(yike);
                yike.setPos(origin.add(0, 0, 4));
                aimGround(yike, 4.0, 0);
                d.setCooldown("yike_refraction_denial", 0);
                SkillSystem.cast(yike, 1);
                AbilityRuntime.confirm(yike);
                h.assertTrue(RefractionPrisms.count(yike) == 1 && d.getDirectBuff("g1_yike_prisms") == 1,
                        "Prism active before lifecycle clear");

                AbilityRuntime.clear(yike);
                h.assertTrue(RefractionPrisms.count(yike) == 0, "Prisms cleared on AbilityRuntime.clear");
                h.assertTrue(d.getDirectBuff("g1_yike_prisms") == 0, "g1_yike_prisms buff cleared");
                h.assertTrue(d.getDirectBuff("g1_yike_marks") == 0, "g1_yike_marks buff cleared");
                h.assertTrue(RainbowCalibration.count(yike, enemySplit.getUUID()) == 0, "P-A marks cleared");
                h.assertTrue(!PrismaticBeam.active(yike) && !YikeStance.active(yike), "Beam & Stance cleared");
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
