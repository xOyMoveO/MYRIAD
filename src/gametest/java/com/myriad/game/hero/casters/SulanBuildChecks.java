package com.myriad.game.hero.casters;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.sulan.GaleThrustSkill;
import com.myriad.character.skills.sulan.ReturningWindBladeSkill;
import com.myriad.character.skills.sulan.SulanAudio;
import com.myriad.character.skills.sulan.ThousandWindDashSkill;
import com.myriad.character.skills.sulan.WindDomainSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.client.state.SulanClientState;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.SulanEyesPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #241: the full Sulan 2x2x2 (8-build) success/counter matrix, cross-skill multi-Sulan and
 * robustness checks, and a fixed Cherry Rift Lv10 8-build x 3-mode engine benchmark.
 */
public final class SulanBuildChecks {
    private static final float BASE_HP = 10000f;
    private static final float METRIC_TARGET_HP = 1600f;
    private static final String PA = "g1_sulan_pa", PB = "g1_sulan_pb";
    private static final String Q_ID = "g1_sulan_n1", W_ID = "g1_sulan_n2";
    private static final String EA_ID = "g1_sulan_ma", EB_ID = "g1_sulan_mb";
    private static final String RA_ID = "g1_sulan_ua", RB_ID = "g1_sulan_ub";
    private static final String UB_BUFF = "g1_sulan_ub", UB_RECAST = "g1_sulan_ub_recast";
    private static final String Q_RECAST = GaleThrustSkill.RECAST_BUFF_KEY;
    private static final String BOOST_BUFF = ReturningWindBladeSkill.BOOST_BUFF_KEY;
    private static final String COLLAPSE_CUE = "sulan_domain_collapse";
    private static final String CATCH_CUE = "sulan_return_catch";
    private static final String BOOST_CUE = "sulan_return_boost";
    private static final String THROW_CUE = "sulan_throw";
    private static final String PASSIVE_RETURN_CUE = "sulan_passive_return";
    private static final String DASH1_CUE = "sulan_dash1", DASH2_CUE = "sulan_dash2", DASH3_CUE = "sulan_dash3";
    private static final List<String> MODE_NAMES = List.of("zero_preset", "real_planted", "three_eye_preset");

    private record SoundCue(String path, float volume, float pitch, long tick) {}

    /** Damage attribution sink for the matrix benchmark. */
    private static final class MetricSink {
        final int build, mode;
        int age = 1;
        boolean qRecastActive;
        boolean inRbCollapse;
        double repeatDmg;
        double eventTotal;
        MetricSink(int build, int mode) { this.build = build; this.mode = mode; }
    }

    private static final Map<UUID, MetricSink> METRIC_SINKS = new HashMap<>();
    private static boolean metricListener;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final List<Entity> extraEntities = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final Map<UUID, List<SoundCue>> sounds = new HashMap<>();
    private final List<Scenario> scenarios = new ArrayList<>();
    private final List<MetricFixture> metrics = new ArrayList<>();
    private List<ServerPlayer> ticked = new ArrayList<>();
    private int arenaIndex;
    private boolean done;
    private int metricFinished;
    private boolean phaseBMode;
    private boolean phaseADisposed;

    private SulanBuildChecks(GameTestHelper h) { this.h = h; }

    public static void run(GameTestHelper h) { new SulanBuildChecks(h).start(); }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        try {
            verifySequenceFence();
            setupPartA();
            int warmup = 6;
            int finalAge = 170;
            for (int delay = 1; delay <= warmup + finalAge; delay++) {
                final int age = delay - warmup;
                h.runAfterDelay(delay, () -> {
                    if (done) return;
                    if (age < 1) return;
                    try {
                        tickActors(ticked);
                        for (Scenario s : scenarios) if (!s.done) s.step(age);
                        if (age == finalAge) {
                            for (Scenario s : scenarios) {
                                h.assertTrue(s.done, "Scenario did not finish before final tick: " + s.name);
                            }
                            disposePartA();
                            startMetrics();
                        }
                    } catch (Throwable failure) {
                        abort(failure);
                    }
                });
            }
        } catch (Throwable failure) {
            abort(failure);
        }
    }

    private void abort(Throwable failure) {
        if (!done) {
            done = true;
            cleanup();
        }
        if (failure instanceof RuntimeException re) throw re;
        if (failure instanceof Error err) throw err;
        throw new AssertionError(failure);
    }

    // ------------------------------------------------------------------ Part A setup

    private void setupPartA() {
        ticked = actors;
        // Row 1 (PA + E-A + R-A)
        scenarios.add(new R1Success());
        scenarios.add(new R1Counter());
        // Row 2 (PA + E-A + R-B)
        scenarios.add(new R2Success());
        scenarios.add(new R2Counter());
        // Row 3 (PA + E-B + R-A)
        scenarios.add(new R3Success());
        scenarios.add(new R3Counter());
        // Row 4 (PA + E-B + R-B)
        scenarios.add(new R4Success());
        scenarios.add(new R4Counter());
        // Row 5 (PB + E-A + R-A)
        scenarios.add(new R5Success());
        scenarios.add(new R5Counter());
        // Row 6 (PB + E-A + R-B)
        scenarios.add(new R6Success());
        scenarios.add(new R6Counter());
        // Row 7 (PB + E-B + R-A)
        scenarios.add(new R7Success());
        scenarios.add(new R7Counter());
        // Row 8 (PB + E-B + R-B)
        scenarios.add(new R8Success());
        scenarios.add(new R8Counter());
        // Part 2
        scenarios.add(new MultiSulanScenario());
        scenarios.add(new ActionTimeQScenario());
        scenarios.add(new ActionTimeRAScenario());
        scenarios.add(new ActionTimeEyeLifeScenario());
        scenarios.add(new ActionTimeDomainScenario());
        scenarios.add(new CleanupScenario());
    }

    private void disposePartA() {
        if (phaseADisposed) return;
        phaseADisposed = true;
        for (ServerPlayer p : new ArrayList<>(actors)) {
            disposePlayer(p);
        }
        actors.clear();
        levelPlayers.clear();
        for (Entity e : extraEntities) if (e != null && !e.isRemoved()) e.discard();
        extraEntities.clear();
        sounds.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        ticked = new ArrayList<>();
    }

    private void disposePlayer(ServerPlayer p) {
        if (p == null) return;
        try {
            AbilityRuntime.clear(p);
            ActionTime.clearTarget(p.getUUID());
            KnockbackBuffer.clear(p.getUUID());
            SilenceSystem.clearFor(p.getUUID());
        } catch (Throwable ignored) {}
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
        if (h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        } else if (!p.isRemoved()) {
            p.discard();
        }
    }

    private void tickActors(List<ServerPlayer> list) {
        for (ServerPlayer p : new ArrayList<>(list)) {
            if (p == null || p.isRemoved()) continue;
            PlayerData data = PlayerDataProvider.get(p);
            data.tickCooldowns();
            data.tickBuffs();
            if (AbilityRuntime.moving(p)) {
                p.move(MoverType.SELF, p.getDeltaMovement());
                p.setOnGround(true);
            }
            AbilityRuntime.tick(p);
            WindWallSystem.tick(p, data);
        }
    }

    // ------------------------------------------------------------------ Scenario 1..8 helpers and classes

    private abstract class Scenario {
        final String name;
        boolean done;
        Scenario(String name) { this.name = name; }
        abstract void step(int age);
    }

    private void aimFlat(ServerPlayer actor, Vec3 at) {
        Vec3 eye = actor.getEyePosition();
        double dx = at.x - eye.x, dz = at.z - eye.z;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        actor.setYRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setXRot(0);
    }

    private void aimAt(ServerPlayer actor, Vec3 at) {
        Vec3 eye = actor.getEyePosition();
        Vec3 delta = at.subtract(eye);
        double horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
        actor.setYRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setXRot((float) Math.toDegrees(-Math.atan2(delta.y, horizontal)));
    }

    private void walkStep(ServerPlayer p, int age, double step) {
        p.move(MoverType.PLAYER, new Vec3(age % 2 == 0 ? step : -step, 0, 0));
        p.setOnGround(true);
    }

    private List<SoundCue> soundList(ServerPlayer p) {
        return sounds.getOrDefault(p.getUUID(), List.of());
    }

    private int soundCount(ServerPlayer p, String path) {
        int count = 0;
        for (SoundCue cue : soundList(p)) if (cue.path().equals(path)) count++;
        return count;
    }

    private List<Integer> eyeIds(ServerPlayer p) {
        return WindEyes.active(p).stream().map(WindEyes.Eye::id).toList();
    }

    private Vec3 eyePos(ServerPlayer p, int id) {
        for (WindEyes.Eye eye : WindEyes.active(p)) if (eye.id() == id) return eye.pos();
        return null;
    }

    private WindEyes.Eye nearestEye(ServerPlayer p, double maxDist) {
        WindEyes.Eye best = null;
        double bestDist = maxDist;
        for (WindEyes.Eye eye : WindEyes.active(p)) {
            double d = horizontal(eye.pos(), p.position());
            if (d <= bestDist) { best = eye; bestDist = d; }
        }
        return best;
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static double speedRatio(LivingEntity e) {
        var attr = e.getAttribute(Attributes.MOVEMENT_SPEED);
        return attr.getValue() / attr.getBaseValue();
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

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
    }

    private Projectile spawnArrow(ServerPlayer owner, Vec3 at) {
        var arrow = EntityTypes.ARROW.create(h.getLevel(), EntitySpawnReason.MOB_SUMMONED);
        if (owner != null) arrow.setOwner(owner);
        arrow.setNoGravity(true);
        arrow.setPos(at);
        arrow.setDeltaMovement(Vec3.ZERO);
        h.getLevel().addFreshEntity(arrow);
        extraEntities.add(arrow);
        return arrow;
    }

    private void buildWall(Vec3 origin, int xMin, int xMax, int zMin, int zMax, int yMin, int yMax) {
        BlockPos base = BlockPos.containing(origin);
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                for (int y = yMin; y <= yMax; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                }
            }
        }
    }

    // ------------------------------------------------------------------ Row 1

    private final class R1Success extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, target1, target2;
        int state;
        int eye1Id, eye2Id, eye3Id;
        int rCastAge = -1;
        int lastObservedRemoved = 0;
        final List<Integer> removedOrder = new ArrayList<>();
        List<Integer> prevActive = List.of();

        R1Success() {
            super("row1_success");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0, 2, 3, 4, 6);
            target1 = hero(origin.add(-2.2, 0, 1.5), "shuo", Faction.DESTRUCTION, true);
            target2 = hero(origin.add(2.5, 0, 6.0), "shuo", Faction.DESTRUCTION, true);
        }

        Projectile arrowRef;

        @Override void step(int age) {
            if (age >= 2 && age <= 25) walkStep(actor, age, 1.0);
            switch (state) {
                case 0 -> {
                    if (age == 1) {
                        aimFlat(actor, origin.add(0, 0, 5));
                        SkillSystem.cast(actor, CharacterType.SLOT_E);
                    }
                    if (age == 13) arrowRef = spawnArrow(target1, origin.add(-2, 1.5, 2));
                    if (age == 14) {
                        h.assertTrue(arrowRef != null && arrowRef.isRemoved(), "Row1 E-A wall intercepts arrow");
                        h.assertTrue(WindEyes.count(actor) == 1, "Row1 E-A intercept spawns 1 eye");
                        eye2Id = eyeIds(actor).getFirst();
                        state = 1;
                    }
                }
                case 1 -> {
                    if (age >= 26) {
                        h.assertTrue(PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 1,
                                "Row1 PA 24 qualified blocks charge ready at age " + age);
                        float loss = basic(actor, target1);
                        h.assertTrue(loss > 0, "Row1 PA basic hit landed");
                        h.assertTrue(PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 0,
                                "Row1 PA basic hit consumes charge");
                        var ids = eyeIds(actor);
                        h.assertTrue(ids.size() == 2, "Row1 PA hero basic spawns eye 1: " + ids);
                        eye1Id = ids.stream().filter(id -> id != eye2Id).findFirst().orElseThrow();
                        state = 2;
                    }
                }
                case 2 -> {
                    if (age == 28) {
                        aimFlat(actor, target2.position());
                        SkillSystem.cast(actor, CharacterType.SLOT_W);
                    }
                    if (age > 28 && WindEyes.count(actor) == 3) {
                        var ids = eyeIds(actor);
                        eye3Id = ids.stream().filter(id -> id != eye1Id && id != eye2Id).findFirst().orElseThrow();
                        Vec3 farPos = eyePos(actor, eye3Id);
                        h.assertTrue(farPos != null && farPos.distanceTo(origin) > eyePos(actor, eye2Id).distanceTo(origin),
                                "Row1 W-planted eye 3 is the far eye");
                        aimAt(actor, farPos.add(0, 0.5, 0));
                        SkillSystem.cast(actor, CharacterType.SLOT_R);
                        h.assertTrue(WindEyes.lockedFirstEyeId(actor) == eye3Id,
                                "Row1 R-A locks the aimed far eye first: " + WindEyes.lockedFirstEyeId(actor) + " vs " + eye3Id);
                        rCastAge = age;
                        prevActive = eyeIds(actor);
                        state = 3;
                    }
                }
                case 3 -> {
                    if (rCastAge > 0 && age > rCastAge) {
                        var nowActive = eyeIds(actor);
                        for (int id : prevActive) if (!nowActive.contains(id)) removedOrder.add(id);
                        prevActive = nowActive;
                        if (!AbilityRuntime.channeling(actor) && !AbilityRuntime.moving(actor)
                                && WindEyes.count(actor) == 0) {
                            h.assertTrue(WindEyes.count(actor) == 0, "Row1 R-A chains all 3 eyes");
                            h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                            && WindEyes.lastRemovedId(actor) > 0,
                                    "Row1 final eye detonated");
                            h.assertTrue(removedOrder.size() == 3 && removedOrder.getFirst() == eye3Id
                                            && removedOrder.contains(eye1Id) && removedOrder.contains(eye2Id),
                                    "Row1 R-A starts from far eye and removes all 3 eyes: " + removedOrder);
                            done = true;
                        }
                    }
                }
            }
        }
    }

    private final class R1Counter extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, enemy;
        WindEyes.Eye eye;
        Vec3 castPos;
        int eyeId;
        long castCd;
        long castAtGameTime = -1;

        R1Counter() {
            super("row1_counter");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0, 4, 6);
            enemy = hero(origin.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
        }

        @Override void step(int age) {
            long now = h.getLevel().getGameTime();
            if (age == 1) {
                eye = WindEyes.spawnAt(actor, origin.add(0, 0, 8));
                h.assertTrue(eye != null, "Row1 counter eye spawned");
                eyeId = eye.id();
            }
            if (eye == null) return;
            if (castAtGameTime < 0 && now >= eye.expiresAt() - 8) {
                aimAt(actor, eye.pos().add(0, 0.5, 0));
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                h.assertTrue(AbilityRuntime.channeling(actor) && WindEyes.lockedFirstEyeId(actor) == eyeId,
                        "Row1 counter R-A windup starts with locked first eye");
                near(PlayerDataProvider.get(actor).getMana(), 540.0, 0.05, "Row1 counter R-A paid 160 mana");
                castCd = PlayerDataProvider.get(actor).getCooldown(RA_ID);
                h.assertTrue(castCd > 0, "Row1 counter R-A cooldown started");
                castPos = actor.position();
                castAtGameTime = now;
            }
            if (castAtGameTime >= 0 && now >= eye.expiresAt()) {
                h.assertTrue(actor.position().distanceTo(castPos) < 0.05,
                        "Row1 counter eye expiry aborts R-A with zero movement");
                near(BASE_HP - enemy.getHealth(), 0.0, 0.01, "Row1 counter aborts with zero burst damage");
                h.assertTrue(WindEyes.count(actor) == 0
                                && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.EXPIRED
                                && WindEyes.lastRemovedId(actor) == eyeId,
                        "Row1 counter locked eye expired during windup");
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == 0 && !AbilityRuntime.channeling(actor),
                        "Row1 counter clears windup and lock");
                near(PlayerDataProvider.get(actor).getMana(), 540.0, 0.05, "Row1 counter spends no refund mana");
                h.assertTrue(PlayerDataProvider.get(actor).getCooldown(RA_ID) > 0,
                        "Row1 counter keeps paid cooldown without refund");
                h.assertTrue(soundCount(actor, DASH1_CUE) == 0 && soundCount(actor, "sulan_ult_interrupt") >= 1,
                        "Row1 counter plays windup interrupt and no dash");
                done = true;
            }
        }
    }

    // ------------------------------------------------------------------ Row 2

    private final class R2Success extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, enemy, ally;
        int castAge = -1;
        int eye1Id;
        boolean arrowSpawned;

        R2Success() {
            super("row2_success");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0, 2, 3, 4, 7);
            enemy = hero(origin.add(0, 0, 4.5), "shuo", Faction.DESTRUCTION, true);
            ally = hero(origin.add(2.5, 0, 2.5), "shuo", Faction.GUARDIAN, true);
        }

        Projectile arrowRef;

        @Override void step(int age) {
            if (age == 1) {
                aimFlat(actor, enemy.position());
                SkillSystem.cast(actor, CharacterType.SLOT_E);
            }
            if (age == 13) {
                arrowRef = spawnArrow(enemy, origin.add(0, 1.5, 2.0));
                arrowSpawned = true;
            }
            if (age == 14) {
                h.assertTrue(arrowSpawned && arrowRef != null && arrowRef.isRemoved(),
                        "Row2 E-A wall intercepts projectile");
                var ids = eyeIds(actor);
                h.assertTrue(ids.size() == 1, "Row2 E-A intercept spawns 1 eye: " + ids);
                eye1Id = ids.getFirst();
            }
            if (age == 16) {
                aimFlat(actor, enemy.position());
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                castAge = age;
                var data = PlayerDataProvider.get(actor);
                h.assertTrue(data.getBuff(UB_BUFF) == WindDomainSkill.FIELD_TICKS,
                        "Row2 R-B field active with 100t buff");
                var ids = eyeIds(actor);
                h.assertTrue(ids.size() == 3 && data.getBuff(WindEyes.COUNTER_KEY) == 3,
                        "Row2 R-B adds 2 symmetric eyes obeying cap 3: " + ids);
                h.assertTrue(ids.contains(eye1Id), "Row2 pre-existing wall eye retained");
                var eyes = WindEyes.active(actor);
                long domainEyes = eyes.stream().filter(e -> e.id() != eye1Id).count();
                h.assertTrue(domainEyes == 2, "Row2 two domain eyes spawned");
                var domain = eyes.stream().filter(e -> e.id() != eye1Id).toList();
                double dx1 = domain.get(0).pos().x - actor.position().x;
                double dx2 = domain.get(1).pos().x - actor.position().x;
                h.assertTrue(Math.abs(Math.abs(dx1) - WindDomainSkill.SPAWN_EYE_OFFSET) < 0.25
                                && Math.abs(Math.abs(dx2) - WindDomainSkill.SPAWN_EYE_OFFSET) < 0.25
                                && dx1 * dx2 < 0,
                        "Row2 R-B eyes symmetric at 4.5 blocks: " + domain);
                near(speedRatio(ally), 1.15, 0.02, "Row2 domain ally +15% haste");
                near(BASE_HP - enemy.getHealth(), 75.0, 0.05, "Row2 R-B opening burst 75");
            }
            if (castAge > 0 && age == castAge + 9) {
                var domain = FirstGroupSkills.node("sulan", 7);
                h.assertTrue(!domain.recastAvailable(AbilityRuntime.context(actor, domain)),
                        "Row2 manual collapse refused before true tick 10");
            }
            if (castAge > 0 && age == castAge + 10) {
                aimFlat(actor, enemy.position());
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                h.assertTrue(WindEyes.count(actor) == 0, "Row2 manual collapse detonates all 3 eyes");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(UB_BUFF) == 0,
                        "Row2 collapse clears domain buff");
                near(BASE_HP - enemy.getHealth(), 75.0 + 55.0 * (1.0 + 0.65 + 0.50), 0.15,
                        "Row2 3-eye burst damage = 75 + 55*(1+0.65+0.50)");
                done = true;
            }
        }
    }

    private final class R2Counter extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, enemy;
        int castAge = -1;
        double startDist;

        R2Counter() {
            super("row2_counter");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0, 4, 7);
            enemy = hero(origin.add(0, 0, 5.0), "shuo", Faction.DESTRUCTION, true);
            buildWall(origin, -2, 2, 4, 4, 0, 0);
            buildWall(origin, 2, 2, 4, 6, 0, 0);
            startDist = horizontal(enemy.position(), origin);
        }

        @Override void step(int age) {
            if (age == 1) {
                aimFlat(actor, enemy.position());
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                castAge = age;
                near(BASE_HP - enemy.getHealth(), 75.0, 0.05, "Row2 counter opening burst hits over 1-high wall");
            }
            if (castAge > 0 && age == castAge + 10) {
                aimFlat(actor, enemy.position());
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                h.assertTrue(WindEyes.count(actor) == 0, "Row2 counter collapse recalls domain eyes");
                near(BASE_HP - enemy.getHealth(), 75.0, 0.05, "Row2 counter wall-clipped pull deals 0 burst damage");
                double dist = horizontal(enemy.position(), origin);
                h.assertTrue(dist > 4.5 && dist <= startDist + 0.01 && startDist - dist <= 0.4,
                        "Row2 counter pull stops at solid wall outside 4.5b burst radius: dist=" + dist);
                done = true;
            }
        }
    }

    // ------------------------------------------------------------------ Row 3

    private final class R3Success extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, enemy;
        final WindEyes.Eye oldEye;
        int oldId, turnId, rCastAge = -1;
        boolean ebDone, boostSeen;
        List<Integer> prev = List.of();
        final List<Integer> removed = new ArrayList<>();

        R3Success() {
            super("row3_success");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0, 2, 5, 6);
            enemy = hero(origin.add(0, 0, 4.0), "shuo", Faction.DESTRUCTION, true);
            oldEye = WindEyes.spawnAt(actor, origin.add(1.5, 0, 8));
            h.assertTrue(oldEye != null, "Row3 existing eye spawned");
            oldId = oldEye.id();
        }

        @Override void step(int age) {
            if (age == 1) {
                aimFlat(actor, enemy.position());
                SkillSystem.cast(actor, CharacterType.SLOT_E);
            }
            if (age >= 1 && PlayerDataProvider.get(actor).getBuff(BOOST_BUFF) > 0) boostSeen = true;
            if (!ebDone && age > 1 && soundCount(actor, CATCH_CUE) >= 1) {
                ebDone = true;
                h.assertTrue(boostSeen,
                        "Row3 E-B return borrows eye and triggers boost");
                var ids = eyeIds(actor);
                h.assertTrue(ids.size() == 2 && ids.contains(oldId),
                        "Row3 E-B preserves borrowed eye and adds turnaround eye: " + ids);
                turnId = ids.stream().filter(id -> id != oldId).findFirst().orElseThrow();
                near(BASE_HP - enemy.getHealth(), 105.75, 0.25,
                        "Row3 E-B empowered return deals +35% (45 + 60.75)");
                aimAt(actor, oldEye.pos().add(0, 0.5, 0));
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == oldId,
                        "Row3 R-A locks aimed side eye first");
                rCastAge = age;
                prev = eyeIds(actor);
            }
            if (rCastAge > 0 && age > rCastAge) {
                var now = eyeIds(actor);
                for (int id : prev) if (!now.contains(id)) removed.add(id);
                prev = now;
                if (!AbilityRuntime.channeling(actor) && !AbilityRuntime.moving(actor)
                        && WindEyes.count(actor) == 0) {
                    h.assertTrue(WindEyes.count(actor) == 0, "Row3 R-A consumes both eyes");
                    h.assertTrue(removed.size() == 2 && removed.getFirst() == oldId && removed.contains(turnId),
                            "Row3 R-A starts from side eye and chains remaining eye: " + removed);
                    done = true;
                }
            }
        }
    }

    private final class R3Counter extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor;
        final WindEyes.Eye e1, e2, e3;
        int castAge = -1;

        R3Counter() {
            super("row3_counter");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0, 5, 6);
            e1 = WindEyes.spawnAt(actor, origin.add(0, 0, 4));
            e2 = WindEyes.spawnAt(actor, origin.add(0, 0, 10));
            e3 = WindEyes.spawnAt(actor, origin.add(0, 0, 16));
            h.assertTrue(e1 != null && e2 != null && e3 != null, "Row3 counter 3 eyes spawned");
        }

        @Override void step(int age) {
            if (age == 1) {
                aimAt(actor, e1.pos().add(0, 0.5, 0));
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == e1.id(),
                        "Row3 counter R-A locks nearest first eye");
                castAge = age;
            }
            if (age == 2) buildWall(origin, -2, 2, 7, 7, 0, 2);
            if (castAge > 0 && age > castAge + 9 && !AbilityRuntime.channeling(actor)
                    && !AbilityRuntime.moving(actor) && soundCount(actor, "sulan_ult_interrupt") >= 1) {
                h.assertTrue(actor.position().distanceTo(e1.pos()) < 0.25,
                        "Row3 counter leg 1 completes at eye 1: pos=" + actor.position());
                var remaining = eyeIds(actor);
                h.assertTrue(remaining.size() == 2 && remaining.contains(e2.id()) && remaining.contains(e3.id()),
                        "Row3 counter leg 2 wall stop leaves eyes 2 and 3 unconsumed: " + remaining);
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                && WindEyes.lastRemovedId(actor) == e1.id(),
                        "Row3 counter only eye 1 is detonated");
                h.assertTrue(soundCount(actor, DASH1_CUE) == 1 && soundCount(actor, DASH2_CUE) == 0,
                        "Row3 counter leg 2 never starts and does not skip to leg 3");
                h.assertTrue(soundCount(actor, "sulan_ult_interrupt") >= 1,
                        "Row3 counter blocked leg 2 plays interrupt");
                done = true;
            }
        }
    }

    // ------------------------------------------------------------------ Row 4

    private final class R4Success extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, enemy;
        final WindEyes.Eye oldEye;
        int oldId, turnId;
        boolean ebDone, rbDone, boostSeen;
        int rbCastAge = -1;
        float hpBeforeRb;
        double thresholdDist;

        R4Success() {
            super("row4_success");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0, 5, 7);
            enemy = hero(origin.add(3.0, 0, 3.0), "shuo", Faction.DESTRUCTION, true);
            oldEye = WindEyes.spawnAt(actor, origin.add(0, 0, 8));
            h.assertTrue(oldEye != null, "Row4 existing eye spawned");
            oldId = oldEye.id();
        }

        @Override void step(int age) {
            if (age == 1) {
                aimFlat(actor, origin.add(0, 0, 12));
                SkillSystem.cast(actor, CharacterType.SLOT_E);
            }
            if (PlayerDataProvider.get(actor).getBuff(BOOST_BUFF) > 0) boostSeen = true;
            if (!ebDone && age > 1 && soundCount(actor, CATCH_CUE) >= 1) {
                ebDone = true;
                h.assertTrue(boostSeen, "Row4 E-B boost triggered");
                var ids = eyeIds(actor);
                h.assertTrue(ids.size() == 2 && ids.contains(oldId),
                        "Row4 E-B preserves both eyes: " + ids);
                turnId = ids.stream().filter(id -> id != oldId).findFirst().orElseThrow();
                aimFlat(actor, enemy.position());
                hpBeforeRb = enemy.getHealth();
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                rbDone = true;
                rbCastAge = age;
                var active = eyeIds(actor);
                h.assertTrue(active.size() == 3 && active.contains(turnId) && !active.contains(oldId),
                        "Row4 R-B obeys FIFO cap 3 retaining E-B turnaround eye: " + active);
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.EVICTED
                                && WindEyes.lastRemovedId(actor) == oldId,
                        "Row4 R-B evicts oldest old eye with EVICTED reason");
                near(hpBeforeRb - enemy.getHealth(), 75.0, 0.05, "Row4 R-B opening burst 75");
            }
            if (rbDone && age == rbCastAge + 99) {
                h.assertTrue(WindEyes.count(actor) == 3, "Row4 eyes remain active at real tick 99");
                near(hpBeforeRb - enemy.getHealth(), 75.0, 0.05, "Row4 no collapse before real tick 100");
            }
            if (rbDone && age == rbCastAge + 100) {
                h.assertTrue(WindEyes.count(actor) == 0, "Row4 auto-collapse at real tick 100 detonates retained eyes");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff(UB_BUFF) == 0
                                && PlayerDataProvider.get(actor).getBuff(UB_RECAST) == 0,
                        "Row4 auto-collapse clears HUD buffs");
                near(hpBeforeRb - enemy.getHealth(), 75.0 + 55.0 * (1.0 + 0.65 + 0.50), 0.15,
                        "Row4 auto-collapse 3-eye burst settles once");
                h.assertTrue(soundCount(enemy, COLLAPSE_CUE) == 1, "Row4 auto-collapse cue once");
                done = true;
            }
        }
    }

    private final class R4Counter extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, wallOwner;
        final WindEyes.Eye oldEye;
        int oldId;
        int wallCastAge = -1;
        boolean boostSeen;

        R4Counter() {
            super("row4_counter");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0, 5, 7);
            wallOwner = hero(origin.add(0, 0, 8), "sulan", Faction.DESTRUCTION, false);
            wallOwner.setYRot(180);
            learn(wallOwner, 4);
            oldEye = WindEyes.spawnAt(actor, origin.add(0, 0, 4.5));
            h.assertTrue(oldEye != null, "Row4 counter borrow eye spawned");
            oldId = oldEye.id();
        }

        @Override void step(int age) {
            if (age == 1) {
                aimFlat(actor, origin.add(0, 0, 12));
                SkillSystem.cast(actor, CharacterType.SLOT_E);
            }
            if (PlayerDataProvider.get(actor).getBuff(BOOST_BUFF) > 0) boostSeen = true;
            if (wallCastAge < 0 && age > 1 && WindEyes.count(actor) >= 2) {
                SkillSystem.cast(wallOwner, CharacterType.SLOT_E);
                wallCastAge = age;
            }
            if (wallCastAge > 0 && age == wallCastAge + 35) {
                h.assertTrue(!boostSeen && PlayerDataProvider.get(actor).getBuff(BOOST_BUFF) == 0,
                        "Row4 counter E-B intercepted before borrow eye keeps g1_sulan_mb_boost == 0");
                h.assertTrue(soundCount(actor, CATCH_CUE) == 0,
                        "Row4 counter intercepted E-B plays no catch sound");
                var ids = eyeIds(actor);
                h.assertTrue(ids.size() == 2 && ids.contains(oldId),
                        "Row4 counter interception preserves turnaround and unreached eyes: " + ids);
                h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.NONE,
                        "Row4 counter interception records no eye removal");
                done = true;
            }
        }
    }

    // ------------------------------------------------------------------ Row 5

    private final class R5Success extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, meleeTarget;
        final WindEyes.Eye oldEye;
        int oldId;
        int state;
        int wCastAge = -1;
        int newEyeId = -1;
        int rCastAge = -1;
        float wCdBefore;

        R5Success() {
            super("row5_success");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 1, 2, 3, 4, 6);
            meleeTarget = hero(origin.add(0, 0, 10.2), "shuo", Faction.DESTRUCTION, true);
            oldEye = WindEyes.spawnAt(actor, origin.add(0, 0, 3));
            h.assertTrue(oldEye != null, "Row5 Q fixture eye spawned");
            oldId = oldEye.id();
        }

        @Override void step(int age) {
            if (state == 0) {
                if (age == 1) {
                    aimFlat(actor, origin.add(0, 0, 9));
                    SkillSystem.cast(actor, CharacterType.SLOT_Q);
                }
                if (age > 1 && !AbilityRuntime.moving(actor) && WindEyes.count(actor) == 0
                        && GaleThrustSkill.hasOpenWindow(actor)) {
                    h.assertTrue(WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                    && WindEyes.lastRemovedId(actor) == oldId,
                            "Row5 Q detonates eye");
                    near(actor.position().z - origin.z, 9.0, 0.15, "Row5 Q leg 1 ends at z=9");
                    h.assertTrue(PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 1,
                            "Row5 Q detonation primes PB");
                    h.assertTrue(speedRatio(actor) > 1.10, "Row5 PB detonation grants haste");
                    PlayerDataProvider.get(actor).setCooldown(W_ID, 30);
                    wCdBefore = PlayerDataProvider.get(actor).getCooldown(W_ID);
                    float loss = basic(actor, meleeTarget);
                    h.assertTrue(loss > 0, "Row5 PB empowered basic hit lands");
                    near(speedRatio(meleeTarget), 0.85, 0.02, "Row5 PB empowered hit slows target 15%");
                    h.assertTrue(PlayerDataProvider.get(actor).getCooldown(W_ID) == 0,
                            "Row5 PB basic reduces W cooldown 30 -> 0: " + PlayerDataProvider.get(actor).getCooldown(W_ID));
                    h.assertTrue(PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 0
                                    && soundCount(actor, PASSIVE_RETURN_CUE) == 1,
                            "Row5 PB basic consumes window and plays return cue");
                    aimFlat(actor, meleeTarget.position());
                    SkillSystem.cast(actor, CharacterType.SLOT_W);
                    wCastAge = age;
                    h.assertTrue(PlayerDataProvider.get(actor).getCooldown(W_ID) > 0,
                            "Row5 W casts early after PB reduction");
                    h.assertTrue(PlayerDataProvider.get(actor).getBuff("g1_sulan_pb_ready") == 0
                                    && PlayerDataProvider.get(actor).getBuff("g1_sulan_pb") == 0,
                            "Row5 PB window consumed before early W");
                    state = 1;
                }
            } else if (state == 1) {
                if (wCastAge > 0 && age >= wCastAge + 3 && WindEyes.count(actor) == 1) {
                    var ids = eyeIds(actor);
                    newEyeId = ids.getFirst();
                    h.assertTrue(newEyeId != oldId, "Row5 W plants a fresh Wind Eye");
                    Vec3 pos = eyePos(actor, newEyeId);
                    aimAt(actor, pos.add(0, 0.5, 0));
                    SkillSystem.cast(actor, CharacterType.SLOT_R);
                    h.assertTrue(WindEyes.lockedFirstEyeId(actor) == newEyeId,
                            "Row5 R-A locks the newly planted eye");
                    rCastAge = age;
                    state = 2;
                }
            } else {
                if (rCastAge > 0 && age > rCastAge && !AbilityRuntime.channeling(actor)
                        && !AbilityRuntime.moving(actor) && WindEyes.count(actor) == 0) {
                    h.assertTrue(WindEyes.count(actor) == 0
                                    && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED
                                    && WindEyes.lastRemovedId(actor) == newEyeId,
                            "Row5 R-A chains and detonates newly planted eye");
                    h.assertTrue(actor.position().distanceTo(eyePosFallback()) < 0.25
                                    || actor.position().distanceTo(origin.add(0, 0, 12.2)) < 1.0,
                            "Row5 R-A lands at newly planted eye: " + actor.position());
                    done = true;
                }
            }
        }

        private Vec3 eyePosFallback() { return origin.add(0, 0, 12.2); }
    }

    private final class R5Counter extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor;
        final WindEyes.Eye eye;
        int castAge = -1;
        boolean rootApplied;
        Vec3 posAtRoot;

        R5Counter() {
            super("row5_counter");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 1, 2, 3, 4, 6);
            eye = WindEyes.spawnAt(actor, origin.add(0, 0, 3));
            h.assertTrue(eye != null, "Row5 counter eye spawned");
        }

        @Override void step(int age) {
            if (age == 1) {
                aimFlat(actor, origin.add(0, 0, 9));
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                castAge = age;
            }
            if (!rootApplied && castAge > 0 && age > castAge && !AbilityRuntime.moving(actor)
                    && GaleThrustSkill.hasOpenWindow(actor) && WindEyes.qWindowTicks(actor) > 0) {
                PlayerDataProvider.get(actor).setBuff("g1_root", 10);
                rootApplied = true;
            } else if (rootApplied && posAtRoot == null) {
                posAtRoot = actor.position();
                h.assertTrue(WindEyes.qWindowTicks(actor) == 0 && WindEyes.qStage(actor) == 0
                                && PlayerDataProvider.get(actor).getBuff(Q_RECAST) == 0
                                && !GaleThrustSkill.hasOpenWindow(actor)
                                && WindEyes.lockedFirstEyeId(actor) == 0,
                        "Row5 counter root immediately closes Q recast window");
                var q = FirstGroupSkills.node("sulan", 2);
                h.assertTrue(!q.recastAvailable(AbilityRuntime.context(actor, q)),
                        "Row5 counter recast refused after root close");
                aimFlat(actor, origin.add(0, 0, 18));
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                h.assertTrue(actor.position().distanceTo(posAtRoot) < 0.05 && !AbilityRuntime.moving(actor),
                        "Row5 counter pressing Q while rooted does not dash");
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == 0 && soundCount(actor, DASH2_CUE) == 0,
                        "Row5 counter no recast leg launches");
                done = true;
            }
        }
    }

    // ------------------------------------------------------------------ Row 6

    private final class R6Success extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, archer;
        int eye1Id;
        int state;
        int qLeg = 1;
        Vec3 p1, p2;
        int eyeAId, eyeBId;
        Vec3 eyeAPos, eyeBPos;

        R6Success() {
            super("row6_success");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 1, 2, 3, 4, 7);
            archer = hero(origin.add(7, 0, -2), "shuo", Faction.DESTRUCTION, false);
        }

        Projectile arrowRef;

        @Override void step(int age) {
            switch (state) {
                case 0 -> {
                    if (age == 1) {
                        aimFlat(actor, origin.add(0, 0, 10));
                        SkillSystem.cast(actor, CharacterType.SLOT_E);
                    }
                    if (age == 13) arrowRef = spawnArrow(archer, origin.add(0, 1.5, 2.0));
                    if (age == 14) {
                        h.assertTrue(arrowRef != null && arrowRef.isRemoved() && WindEyes.count(actor) == 1,
                                "Row6 E-A wall intercept spawns 1 eye");
                        eye1Id = eyeIds(actor).getFirst();
                    }
                    if (age == 16) {
                        aimFlat(actor, origin.add(0, 0, 10));
                        SkillSystem.cast(actor, CharacterType.SLOT_R);
                        var ids = eyeIds(actor);
                        h.assertTrue(ids.size() == 3 && ids.contains(eye1Id),
                                "Row6 R-B adds 2 eyes for total 3: " + ids);
                        var others = WindEyes.active(actor).stream().filter(e -> e.id() != eye1Id).toList();
                        h.assertTrue(others.size() == 2, "Row6 two domain eyes");
                        if (others.get(0).pos().x() < others.get(1).pos().x()) {
                            eyeAId = others.get(0).id(); eyeAPos = others.get(0).pos();
                            eyeBId = others.get(1).id(); eyeBPos = others.get(1).pos();
                        } else {
                            eyeAId = others.get(1).id(); eyeAPos = others.get(1).pos();
                            eyeBId = others.get(0).id(); eyeBPos = others.get(0).pos();
                        }
                        state = 1;
                    }
                }
                case 1 -> {
                    if (age >= 19) {
                        actor.setPos(origin.add(-5.0, 0, 2.5));
                        actor.setOnGround(true);
                        actor.setYRot(-90);
                        actor.setYHeadRot(-90);
                        actor.setXRot(0);
                        SkillSystem.cast(actor, CharacterType.SLOT_Q);
                        state = 2;
                    }
                }
                case 2 -> {
                    if (age > 17 && !AbilityRuntime.moving(actor) && GaleThrustSkill.hasOpenWindow(actor)
                            && WindEyes.qStage(actor) == 2 && WindEyes.qWindowTicks(actor) > 0) {
                        h.assertTrue(WindEyes.lastRemovedId(actor) == eye1Id
                                        && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                                "Row6 Q leg 1 detonates wall eye");
                        var ids = eyeIds(actor);
                        h.assertTrue(ids.size() == 2 && ids.contains(eyeAId) && ids.contains(eyeBId),
                                "Row6 Q leg 1 leaves both R-B eyes: " + ids);
                        p1 = actor.position();
                        near(p1.x - origin.x, 4.0, 0.2, "Row6 Q leg 1 ends at computed P1.x");
                        near(p1.z - origin.z, 2.5, 0.2, "Row6 Q leg 1 ends at computed P1.z");
                        aimDirection(actor, p1, eyeAPos, 6.0);
                        SkillSystem.cast(actor, CharacterType.SLOT_Q);
                        h.assertTrue(WindEyes.lockedFirstEyeId(actor) == eyeAId,
                                "Row6 Q recast 1 locks eye A");
                        state = 3;
                    }
                }
                case 3 -> {
                    if (age > 20 && WindEyes.lockedFirstEyeId(actor) == 0
                            && WindEyes.qStage(actor) == 3 && WindEyes.qWindowTicks(actor) > 0
                            && !AbilityRuntime.moving(actor)) {
                        h.assertTrue(WindEyes.lastRemovedId(actor) == eyeAId
                                        && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                                "Row6 Q recast leg 2 detonates eye A");
                        var ids = eyeIds(actor);
                        h.assertTrue(ids.size() == 1 && ids.getFirst() == eyeBId,
                                "Row6 only eye B remains for leg 3: " + ids);
                        p2 = actor.position();
                        aimAt(actor, eyeBPos.add(0, 0.5, 0));
                        SkillSystem.cast(actor, CharacterType.SLOT_Q);
                        h.assertTrue(WindEyes.lockedFirstEyeId(actor) == eyeBId,
                                "Row6 Q recast 2 locks eye B");
                        state = 4;
                    }
                }
                case 4 -> {
                    if (age > 24 && !AbilityRuntime.moving(actor) && WindEyes.count(actor) == 0
                            && WindEyes.lockedFirstEyeId(actor) == 0 && WindEyes.qStage(actor) == 0) {
                        h.assertTrue(WindEyes.lastRemovedId(actor) == eyeBId
                                        && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                                "Row6 Q leg 3 detonates eye B");
                        h.assertTrue(soundCount(actor, DASH1_CUE) == 1 && soundCount(actor, DASH2_CUE) == 1
                                        && soundCount(actor, DASH3_CUE) == 1,
                                "Row6 3-leg Q chain plays dash1/dash2/dash3 cues");
                        done = true;
                    }
                }
            }
        }
    }

    private void aimDirection(ServerPlayer actor, Vec3 from, Vec3 eye, double rotateDegrees) {
        double dx = eye.x - from.x, dz = eye.z - from.z;
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) { aimFlat(actor, eye); return; }
        double cos = Math.cos(Math.toRadians(rotateDegrees));
        double sin = Math.sin(Math.toRadians(rotateDegrees));
        double ux = (dx * cos - dz * sin) / len;
        double uz = (dx * sin + dz * cos) / len;
        float yaw = (float) Math.toDegrees(Math.atan2(-ux, uz));
        actor.setYRot(yaw);
        actor.setYHeadRot(yaw);
        actor.setXRot(0);
    }

    private final class R6Counter extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, archer, enemy;
        Projectile arrow1, arrow2;
        boolean arrowsSpawned;
        int castAge = -1;
        int detonateAge = -1;
        float openingLoss;

        R6Counter() {
            super("row6_counter");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 1, 3, 4, 7);
            archer = hero(origin.add(7, 0, -2), "shuo", Faction.DESTRUCTION, false);
            enemy = hero(origin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION, true);
        }

        @Override void step(int age) {
            if (age == 1) {
                aimFlat(actor, origin.add(0, 0, 10));
                SkillSystem.cast(actor, CharacterType.SLOT_E);
            }
            if (age == 13) {
                arrow1 = spawnArrow(archer, origin.add(-1, 1.5, 2.0));
                arrow2 = spawnArrow(archer, origin.add(1, 1.5, 2.0));
                arrowsSpawned = true;
            }
            if (age == 14) {
                h.assertTrue(arrowsSpawned && arrow1 != null && arrow1.isRemoved()
                                && arrow2 != null && arrow2.isRemoved(),
                        "Row6 counter both arrows hit E-A wall");
                h.assertTrue(WindEyes.count(actor) == 1
                                && PlayerDataProvider.get(actor).getBuff(WindEyes.COUNTER_KEY) == 1,
                        "Row6 counter two same-tick arrows spawn ONLY 1 eye");
            }
            if (age == 16) {
                aimFlat(actor, enemy.position());
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                castAge = age;
                var ids = eyeIds(actor);
                h.assertTrue(ids.size() == 3, "Row6 counter R-B adds 2 eyes for total 3: " + ids);
                openingLoss = BASE_HP - enemy.getHealth();
                near(openingLoss, 75.0, 0.05, "Row6 counter opening burst 75");
                for (int id : ids) h.assertTrue(WindEyes.detonate(actor, id), "Row6 counter consumes eye " + id);
                detonateAge = age;
                h.assertTrue(WindEyes.count(actor) == 0, "Row6 counter all eyes consumed");
                h.assertTrue(PlayerDataProvider.get(actor).getBuff("g1_sulan_pb_ready") > 0
                                && PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 1,
                        "Row6 counter detonation primes PB window");
            }
            if (detonateAge > 0 && age == detonateAge + 61) {
                h.assertTrue(PlayerDataProvider.get(actor).getBuff("g1_sulan_pb_ready") == 0
                                && PlayerDataProvider.get(actor).getBuff("g1_sulan_pb") == 0
                                && PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 0,
                        "Row6 counter PB window expired before collapse");
            }
            if (castAge > 0 && age == castAge + 99) {
                h.assertTrue(WindEyes.count(actor) == 3 || WindEyes.count(actor) == 0,
                        "Row6 counter eyes consumed before collapse");
                h.assertTrue(WindEyes.count(actor) == 0, "Row6 counter no eyes remain at tick 99");
                near(BASE_HP - enemy.getHealth(), openingLoss, 0.05, "Row6 counter no damage before tick 100");
                near(horizontal(enemy.position(), origin), 3.0, 0.05, "Row6 counter enemy not pulled before tick 100");
            }
            if (castAge > 0 && age == castAge + 100) {
                h.assertTrue(WindEyes.count(actor) == 0, "Row6 counter 0-eye collapse keeps no eyes");
                near(BASE_HP - enemy.getHealth(), openingLoss, 0.05,
                        "Row6 counter 0-eye collapse deals 0 eye burst damage");
                double dist = horizontal(enemy.position(), origin);
                h.assertTrue(dist > 0.5 && dist < 1.2,
                        "Row6 counter 0-eye collapse pulls enemy inward: dist=" + dist);
                h.assertTrue(PlayerDataProvider.get(actor).getBuff("g1_sulan_pb_ready") == 0
                                && PlayerDataProvider.get(actor).getBuff("g1_sulan_pb") == 0
                                && PlayerDataProvider.get(actor).getBuff("sulan_passive_ready") == 0,
                        "Row6 counter 0-eye collapse never triggers PB");
                h.assertTrue(soundCount(enemy, COLLAPSE_CUE) == 1, "Row6 counter collapse cue once");
                done = true;
            }
        }
    }

    // ------------------------------------------------------------------ Row 7

    private final class R7Success extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, enemy;
        int eyeWId, turnId;
        int state;
        int ebCastAge = -1;
        int qCastAge = -1;
        int rCastAge = -1;
        boolean boostSeen;

        R7Success() {
            super("row7_success");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 1, 2, 3, 5, 6);
            enemy = hero(origin.add(0, 0, 4.5), "shuo", Faction.DESTRUCTION, true);
        }

        @Override void step(int age) {
            if (state == 0) {
                if (age == 1) {
                    aimFlat(actor, enemy.position());
                    SkillSystem.cast(actor, CharacterType.SLOT_W);
                }
                if (age >= 4 && WindEyes.count(actor) >= 1) {
                    var ids = eyeIds(actor);
                    eyeWId = ids.getFirst();
                    aimFlat(actor, origin.add(0, 0, 12));
                    SkillSystem.cast(actor, CharacterType.SLOT_E);
                    ebCastAge = age;
                    state = 1;
                }
            } else if (state == 1) {
                if (PlayerDataProvider.get(actor).getBuff(BOOST_BUFF) > 0) boostSeen = true;
                if (age > ebCastAge && soundCount(actor, CATCH_CUE) >= 1) {
                    h.assertTrue(boostSeen,
                            "Row7 E-B boosts through W-planted eye");
                    var ids = eyeIds(actor);
                    h.assertTrue(ids.size() == 2 && ids.contains(eyeWId),
                            "Row7 E-B preserves W eye and adds turnaround eye: " + ids);
                    turnId = ids.stream().filter(id -> id != eyeWId).findFirst().orElseThrow();
                    aimFlat(actor, origin.add(0, 0, 9));
                    SkillSystem.cast(actor, CharacterType.SLOT_Q);
                    qCastAge = age;
                    state = 2;
                }
            } else if (state == 2) {
                if (age > qCastAge && !AbilityRuntime.moving(actor) && GaleThrustSkill.hasOpenWindow(actor)
                        && WindEyes.qStage(actor) == 2 && WindEyes.qWindowTicks(actor) > 0) {
                    h.assertTrue(WindEyes.lastRemovedId(actor) == eyeWId
                                    && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                            "Row7 Q detonates first eye");
                    var ids = eyeIds(actor);
                    h.assertTrue(ids.size() == 1 && ids.getFirst() == turnId,
                            "Row7 Q leaves only unconsumed turnaround eye: " + ids);
                    near(actor.position().z - origin.z, 9.0, 0.15, "Row7 Q ends at z=9");
                    Vec3 turnPos = eyePos(actor, turnId);
                    aimAt(actor, turnPos.add(0, 0.5, 0));
                    SkillSystem.cast(actor, CharacterType.SLOT_R);
                    h.assertTrue(WindEyes.lockedFirstEyeId(actor) == turnId
                                    && WindEyes.lockedFirstEyeId(actor) != eyeWId,
                            "Row7 R-A locks only remaining unconsumed eye");
                    rCastAge = age;
                    state = 3;
                }
            } else {
                if (age > rCastAge && !AbilityRuntime.channeling(actor) && !AbilityRuntime.moving(actor)
                        && WindEyes.count(actor) == 0) {
                    h.assertTrue(WindEyes.count(actor) == 0
                                    && WindEyes.lastRemovedId(actor) == turnId
                                    && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                            "Row7 R-A detonates only remaining turnaround eye");
                    h.assertTrue(actor.position().distanceTo(origin.add(0, 0, 12)) < 0.8,
                            "Row7 R-A lands at turnaround eye");
                    done = true;
                }
            }
        }
    }

    private final class R7Counter extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor;
        final WindEyes.Eye eyeA, eyeB;
        int state;
        int qCastAge = -1;
        int rCastAge = -1;
        Vec3 oldEyePos;

        R7Counter() {
            super("row7_counter");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 1, 2, 3, 5, 6);
            eyeA = WindEyes.spawnAt(actor, origin.add(0, 0, 3));
            eyeB = WindEyes.spawnAt(actor, origin.add(3, 0, 6));
            h.assertTrue(eyeA != null && eyeB != null, "Row7 counter two eyes spawned");
            oldEyePos = eyeA.pos();
        }

        @Override void step(int age) {
            if (state == 0) {
                if (age == 1) {
                    aimFlat(actor, origin.add(0, 0, 9));
                    SkillSystem.cast(actor, CharacterType.SLOT_Q);
                    qCastAge = age;
                }
                if (age > qCastAge && !AbilityRuntime.moving(actor) && WindEyes.count(actor) == 1) {
                    h.assertTrue(WindEyes.lastRemovedId(actor) == eyeA.id()
                                    && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                            "Row7 counter Q consumes eye A");
                    var active = eyeIds(actor);
                    h.assertTrue(active.size() == 1 && active.getFirst() == eyeB.id(),
                            "Row7 counter consumed eye absent from WindEyes.active: " + active);
                    var refs = WindEyes.active(actor).stream().map(WindEyes.Eye::ref).toList();
                    double dx = oldEyePos.x - actor.position().x, dz = oldEyePos.z - actor.position().z;
                    double len = Math.hypot(dx, dz);
                    Vec3 look = new Vec3(dx / len, 0, dz / len);
                    var route = ThousandWindDashSkill.planRoute(actor.position(), actor.getEyePosition(), look,
                            refs, h.getLevel().getGameTime(), (a, b) -> true, (a, b) -> true);
                    h.assertTrue(route.size() == 1 && route.getFirst().id() == eyeB.id()
                                    && route.stream().noneMatch(e -> e.id() == eyeA.id()),
                            "Row7 counter planRoute excludes consumed eye: " + route);
                    actor.setYRot(180);
                    actor.setYHeadRot(180);
                    actor.setXRot(0);
                    SkillSystem.cast(actor, CharacterType.SLOT_R);
                    h.assertTrue(WindEyes.lockedFirstEyeId(actor) == eyeB.id(),
                            "Row7 counter R-A never re-selects consumed eye");
                    rCastAge = age;
                    state = 1;
                }
            } else {
                if (age > rCastAge && !AbilityRuntime.channeling(actor) && !AbilityRuntime.moving(actor)
                        && WindEyes.count(actor) == 0) {
                    h.assertTrue(WindEyes.count(actor) == 0
                                    && WindEyes.lastRemovedId(actor) == eyeB.id()
                                    && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.DETONATED,
                            "Row7 counter R-A detonates only surviving eye B");
                    h.assertTrue(actor.position().distanceTo(origin.add(3, 0, 6)) < 0.3,
                            "Row7 counter R-A lands at eye B");
                    done = true;
                }
            }
        }
    }

    // ------------------------------------------------------------------ Row 8

    private final class R8Success extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, wTarget, enemyNew, enemyOld;
        int eyeWId, turnId;
        int state;
        int ebCastAge = -1;
        int qCastAge = -1;
        int rbCastAge = -1;
        boolean boostSeen;
        float hpNewBeforeRb, hpOldBeforeRb;

        R8Success() {
            super("row8_success");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 1, 2, 3, 5, 7);
            wTarget = hero(origin.add(0, 0, 4.5), "shuo", Faction.DESTRUCTION, true);
            enemyNew = hero(origin.add(3.0, 0, 18.0), "shuo", Faction.DESTRUCTION, true);
            enemyOld = hero(origin.add(3.0, 0, 0.0), "shuo", Faction.DESTRUCTION, true);
        }

        @Override void step(int age) {
            if (state == 0) {
                if (age == 1) {
                    aimFlat(actor, wTarget.position());
                    SkillSystem.cast(actor, CharacterType.SLOT_W);
                }
                if (age >= 4 && WindEyes.count(actor) >= 1) {
                    eyeWId = eyeIds(actor).getFirst();
                    aimFlat(actor, origin.add(0, 0, 12));
                    SkillSystem.cast(actor, CharacterType.SLOT_E);
                    ebCastAge = age;
                    state = 1;
                }
            } else if (state == 1) {
                if (PlayerDataProvider.get(actor).getBuff(BOOST_BUFF) > 0) boostSeen = true;
                if (age > ebCastAge && soundCount(actor, CATCH_CUE) >= 1) {
                    h.assertTrue(boostSeen,
                            "Row8 E-B boost triggered");
                    var ids = eyeIds(actor);
                    h.assertTrue(ids.size() == 2 && ids.contains(eyeWId),
                            "Row8 E-B preserves both eyes: " + ids);
                    turnId = ids.stream().filter(id -> id != eyeWId).findFirst().orElseThrow();
                    aimFlat(actor, origin.add(0, 0, 12));
                    SkillSystem.cast(actor, CharacterType.SLOT_Q);
                    qCastAge = age;
                    state = 2;
                }
            } else if (state == 2) {
                if (age > qCastAge && !AbilityRuntime.moving(actor) && GaleThrustSkill.hasOpenWindow(actor)
                        && WindEyes.qStage(actor) == 2 && WindEyes.qWindowTicks(actor) > 0) {
                    h.assertTrue(WindEyes.lastRemovedId(actor) == eyeWId, "Row8 Q leg 1 detonates W eye");
                    var ids = eyeIds(actor);
                    h.assertTrue(ids.size() == 1 && ids.getFirst() == turnId,
                            "Row8 Q leg 1 leaves E-B turnaround eye: " + ids);
                    near(actor.position().z - origin.z, 9.0, 0.2, "Row8 Q leg 1 ends at z=9");
                    Vec3 turnPos = eyePos(actor, turnId);
                    aimAt(actor, turnPos.add(0, 0.5, 0));
                    SkillSystem.cast(actor, CharacterType.SLOT_Q);
                    h.assertTrue(WindEyes.lockedFirstEyeId(actor) == turnId,
                            "Row8 Q recast locks turnaround eye");
                    state = 3;
                }
            } else if (state == 3) {
                if (age > qCastAge + 2 && !AbilityRuntime.moving(actor)
                        && WindEyes.lockedFirstEyeId(actor) == 0 && WindEyes.count(actor) == 0
                        && horizontal(actor.position(), origin.add(0, 0, 18)) < 0.35) {
                    near(actor.position().z - origin.z, 18.0, 0.25,
                            "Row8 Q recast repositions Sulan to new center z=18");
                    actor.setYRot(0);
                    actor.setYHeadRot(0);
                    actor.setXRot(0);
                    hpNewBeforeRb = enemyNew.getHealth();
                    hpOldBeforeRb = enemyOld.getHealth();
                    SkillSystem.cast(actor, CharacterType.SLOT_R);
                    rbCastAge = age;
                    h.assertTrue(PlayerDataProvider.get(actor).getBuff(UB_BUFF) > 0,
                            "Row8 R-B opens at new post-Q position");
                    var eyes = WindEyes.active(actor);
                    h.assertTrue(eyes.size() == 2, "Row8 R-B spawns 2 new eyes at new center");
                    for (WindEyes.Eye eye : eyes) {
                        h.assertTrue(Math.abs(Math.abs(eye.pos().x - actor.position().x) - 4.5) < 0.3
                                        && Math.abs(eye.pos().z - actor.position().z) < 0.3,
                                "Row8 R-B eyes centered on new position: " + eye.pos());
                    }
                    near(hpNewBeforeRb - enemyNew.getHealth(), 75.0, 0.05, "Row8 new-center enemy hit by opening");
                    near(hpOldBeforeRb - enemyOld.getHealth(), 0.0, 0.01, "Row8 old-center enemy misses opening");
                    state = 4;
                }
            } else {
                if (age == rbCastAge + 12) {
                    actor.setYRot(0);
                    actor.setYHeadRot(0);
                    SkillSystem.cast(actor, CharacterType.SLOT_R);
                    h.assertTrue(WindEyes.count(actor) == 0, "Row8 collapse consumes new-center eyes");
                    near(hpNewBeforeRb - enemyNew.getHealth(), 75.0 + 55.0 * (1.0 + 0.65), 0.15,
                            "Row8 new-center enemy takes opening + 2-eye burst");
                    near(hpOldBeforeRb - enemyOld.getHealth(), 0.0, 0.01,
                            "Row8 old-center enemy takes zero R-B collapse damage");
                    double newDist = horizontal(enemyNew.position(), origin.add(0, 0, 18));
                    h.assertTrue(newDist > 0.5 && newDist < 1.2,
                            "Row8 new-center enemy pulled toward new center: " + newDist);
                    h.assertTrue(horizontal(enemyOld.position(), origin.add(0, 0, 18)) > 10.0,
                            "Row8 old-center enemy remains far from new center");
                    done = true;
                }
            }
        }
    }

    private final class R8Counter extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor, enemy;
        int castAge = -1;
        float openingLoss;

        R8Counter() {
            super("row8_counter");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 1, 5, 7);
            enemy = hero(origin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION, true);
        }

        @Override void step(int age) {
            if (castAge < 0) {
                boolean inLevel = h.getLevel().getEntitiesOfClass(ServerPlayer.class,
                        new net.minecraft.world.phys.AABB(origin, origin).inflate(7, 2, 7)).contains(enemy);
                if (!inLevel && age < 12) return;
                aimFlat(actor, enemy.position());
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                castAge = age;
                openingLoss = BASE_HP - enemy.getHealth();
                near(openingLoss, 75.0, 0.05, "Row8 counter opening 75 at age " + age);
                h.assertTrue(WindEyes.count(actor) == 2, "Row8 counter 2 domain eyes");
            }
            if (castAge > 0 && age == castAge + 99) {
                h.assertTrue(WindEyes.count(actor) == 2, "Row8 counter eyes active before tick 100");
                near(BASE_HP - enemy.getHealth(), openingLoss, 0.05, "Row8 counter no early collapse");
            }
            if (castAge > 0 && age == castAge + 100) {
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                h.assertTrue(WindEyes.count(actor) == 0, "Row8 counter auto-collapse settles eyes");
                near(BASE_HP - enemy.getHealth(), 75.0 + 55.0 * (1.0 + 0.65), 0.15,
                        "Row8 counter duplicate R + auto-collapse settles strictly once");
                double dist = horizontal(enemy.position(), origin);
                h.assertTrue(dist > 0.5 && dist < 1.2, "Row8 counter single pull settles once: " + dist);
                h.assertTrue(soundCount(enemy, COLLAPSE_CUE) == 1, "Row8 counter single collapse cue");
            }
            if (castAge > 0 && age == castAge + 101) {
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                near(BASE_HP - enemy.getHealth(), 75.0 + 55.0 * (1.0 + 0.65), 0.15,
                        "Row8 counter late duplicate recast deals no second burst");
                h.assertTrue(soundCount(enemy, COLLAPSE_CUE) == 1 && WindEyes.count(actor) == 0,
                        "Row8 counter late duplicate rejected");
                done = true;
            }
        }
    }

    // ------------------------------------------------------------------ Part 2: two overlapping Sulans

    private final class MultiSulanScenario extends Scenario {
        final Vec3 origin;
        final ServerPlayer a, b, observer, archer;
        final Vec3 p;
        final Vec3 vPos, hPos;
        final Vec3 aStart, bStart;
        Projectile arrowA, arrowB, arrowA2;
        int eyeAWallId, eyeBWallId, eyeAPId, eyeBPId;
        int qCastAge = -1, raCastAge = -1, rbCastAge = -1, ebCastAge = -1;
        int phase;
        boolean boostSeen;
        List<Integer> bIdsAfterDomain = List.of();
        int vId, hId;

        MultiSulanScenario() {
            super("multi_sulan");
            origin = arena();
            aStart = origin.add(-1, 0, 0);
            bStart = origin.add(1, 0, 0);
            a = hero(aStart, "sulan", Faction.GUARDIAN, false);
            b = hero(bStart, "sulan", Faction.GUARDIAN, false);
            observer = hero(origin.add(0, 0, 15), "shuo", Faction.DESTRUCTION, true);
            archer = hero(origin.add(7, 0, -2), "shuo", Faction.DESTRUCTION, false);
            learn(a, 1, 2, 3, 4, 7);
            learn(b, 1, 2, 3, 4, 7);
            buildWall(origin, 1, 2, 17, 17, 0, 1);
            p = origin.add(0, 0, 6);
            vPos = origin.add(-3, 0, 19);
            hPos = origin.add(3, 0, 19);
        }

        @Override void step(int age) {
            switch (phase) {
                case 0 -> {
                    if (age == 1) {
                        aimFlat(a, a.position().add(0, 0, 8));
                        aimFlat(b, b.position().add(0, 0, 8));
                        SkillSystem.cast(a, CharacterType.SLOT_E);
                        SkillSystem.cast(b, CharacterType.SLOT_E);
                    }
                    if (age == 13) {
                        arrowA = spawnArrow(archer, origin.add(-3.5, 1.5, 2.0));
                        arrowB = spawnArrow(archer, origin.add(3.5, 1.5, 2.0));
                    }
                    if (age == 14) {
                        h.assertTrue(arrowA != null && arrowA.isRemoved() && arrowB != null && arrowB.isRemoved(),
                                "Multi-Sulan both wind walls intercept their own arrows");
                        var idsA = eyeIds(a);
                        var idsB = eyeIds(b);
                        h.assertTrue(idsA.size() == 1 && idsB.size() == 1
                                        && PlayerDataProvider.get(a).getBuff(WindEyes.COUNTER_KEY) == 1
                                        && PlayerDataProvider.get(b).getBuff(WindEyes.COUNTER_KEY) == 1,
                                "Multi-Sulan wall first-eye flags count independently: A=" + idsA + " B=" + idsB);
                        eyeAWallId = idsA.getFirst();
                        eyeBWallId = idsB.getFirst();
                        h.assertTrue(eyeAWallId != eyeBWallId, "Independent wall eyes have distinct ids");
                        phase = 1;
                    }
                }
                case 1 -> {
                    if (age == 15) arrowA2 = spawnArrow(archer, origin.add(-3.5, 1.5, 2.0));
                    if (age == 16) {
                        h.assertTrue(arrowA2 != null && arrowA2.isRemoved(), "Multi-Sulan second A-wall arrow intercepted");
                        h.assertTrue(WindEyes.count(a) == 1 && WindEyes.count(b) == 1,
                                "Multi-Sulan wall only spawns one eye per owner");
                        var eap = WindEyes.spawnAt(a, p);
                        var ebp = WindEyes.spawnAt(b, p);
                        h.assertTrue(eap != null && ebp != null && eap.id() != ebp.id(),
                                "Multi-Sulan overlapping eyes at same point get distinct ids");
                        eyeAPId = eap.id();
                        eyeBPId = ebp.id();
                        PlayerDataProvider.get(a).setSkillLevel(RA_ID, 1);
                        PlayerDataProvider.get(a).setSkillLevel(RB_ID, 0);
                        PlayerDataProvider.get(a).setCooldown(RA_ID, 0);
                        phase = 2;
                    }
                }
                case 2 -> {
                    if (age == 17) {
                        aimFlat(a, p);
                        SkillSystem.cast(a, CharacterType.SLOT_Q);
                        qCastAge = age;
                    }
                    if (age > qCastAge && qCastAge > 0 && !AbilityRuntime.moving(a)
                            && GaleThrustSkill.hasOpenWindow(a)) {
                        h.assertTrue(WindEyes.lastRemovedId(a) == eyeAPId
                                        && WindEyes.lastRemovalReason(a) == WindEyes.RemovalReason.DETONATED,
                                "Multi-Sulan A Q detonates only A's overlapping eye");
                        var activeA = eyeIds(a);
                        h.assertTrue(activeA.size() == 1 && activeA.getFirst() == eyeAWallId,
                                "Multi-Sulan A Q leaves only A's wall eye: " + activeA);
                        var activeB = eyeIds(b);
                        h.assertTrue(activeB.size() == 2 && activeB.contains(eyeBWallId) && activeB.contains(eyeBPId),
                                "Multi-Sulan A Q never detonates B's overlapping eyes: " + activeB);
                        h.assertTrue(PlayerDataProvider.get(b).getBuff(WindEyes.COUNTER_KEY) == 2,
                                "Multi-Sulan B eye counter unchanged by A Q");
                        var bEye = eyePos(b, eyeBPId);
                        h.assertTrue(bEye != null && horizontal(bEye, p) < 0.05,
                                "Multi-Sulan B overlapping eye stays at P");
                        aimFlat(a, p);
                        SkillSystem.cast(a, CharacterType.SLOT_R);
                        h.assertTrue(WindEyes.lockedFirstEyeId(a) == eyeAWallId
                                        && WindEyes.lockedFirstEyeId(a) != eyeBPId,
                                "Multi-Sulan A R-A ignores closer B eye and locks own eye: "
                                        + WindEyes.lockedFirstEyeId(a));
                        raCastAge = age;
                        phase = 3;
                    }
                }
                case 3 -> {
                    if (age > raCastAge && raCastAge > 0 && !AbilityRuntime.channeling(a)
                            && !AbilityRuntime.moving(a) && WindEyes.count(a) == 0) {
                        h.assertTrue(WindEyes.count(a) == 0 && WindEyes.lastRemovedId(a) == eyeAWallId
                                        && WindEyes.lastRemovalReason(a) == WindEyes.RemovalReason.DETONATED,
                                "Multi-Sulan A R-A consumes only A's remaining eye");
                        var activeB = eyeIds(b);
                        h.assertTrue(activeB.size() == 2 && activeB.contains(eyeBWallId) && activeB.contains(eyeBPId),
                                "Multi-Sulan A R-A never touches B's eyes: " + activeB);
                        h.assertTrue(PlayerDataProvider.get(b).getBuff(WindEyes.COUNTER_KEY) == 2,
                                "Multi-Sulan B counter unchanged by A R-A");
                        h.assertTrue(WindEyes.lastRemovalReason(b) == WindEyes.RemovalReason.NONE,
                                "Multi-Sulan B removal reason untouched");
                        // Now both open overlapping R-B domains.
                        PlayerDataProvider.get(a).setSkillLevel(RA_ID, 0);
                        PlayerDataProvider.get(a).setSkillLevel(RB_ID, 1);
                        PlayerDataProvider.get(a).setCooldown(RB_ID, 0);
                        PlayerDataProvider.get(b).setCooldown(RB_ID, 0);
                        a.setYRot(0); a.setYHeadRot(0); a.setXRot(0);
                        b.setYRot(0); b.setYHeadRot(0); b.setXRot(0);
                        SkillSystem.cast(a, CharacterType.SLOT_R);
                        SkillSystem.cast(b, CharacterType.SLOT_R);
                        rbCastAge = age;
                        h.assertTrue(WindEyes.count(a) == 2 && WindEyes.count(b) == 3,
                                "Multi-Sulan overlapping domains spawn own eyes: A=" + WindEyes.count(a)
                                        + " B=" + WindEyes.count(b));
                        var bDomainIds = eyeIds(b);
                        h.assertTrue(bDomainIds.contains(eyeBPId) && bDomainIds.size() == 3,
                                "Multi-Sulan B domain obeys FIFO cap and keeps inner eye: " + bDomainIds);
                        bIdsAfterDomain = List.copyOf(bDomainIds);
                        h.assertTrue(PlayerDataProvider.get(a).getBuff(UB_BUFF) > 0
                                        && PlayerDataProvider.get(b).getBuff(UB_BUFF) > 0,
                                "Multi-Sulan both domains open near each other");
                        h.assertTrue(horizontal(a.position(), b.position()) < 7 * 2,
                                "Multi-Sulan domains overlap spatially");
                        phase = 4;
                    }
                }
                case 4 -> {
                    if (age == rbCastAge + 11) {
                        SkillSystem.cast(a, CharacterType.SLOT_R);
                        h.assertTrue(WindEyes.count(a) == 0, "Multi-Sulan A collapse detonates A eyes");
                        h.assertTrue(WindEyes.lastRemovalReason(a) == WindEyes.RemovalReason.DETONATED,
                                "Multi-Sulan A collapse records DETONATED");
                        var activeB = eyeIds(b);
                        h.assertTrue(activeB.size() == 3 && activeB.containsAll(bIdsAfterDomain)
                                        && bIdsAfterDomain.containsAll(activeB),
                                "Multi-Sulan A R-B collapse never detonates B eyes: " + activeB);
                        h.assertTrue(PlayerDataProvider.get(b).getBuff(WindEyes.COUNTER_KEY) == 3
                                        && PlayerDataProvider.get(b).getBuff(UB_BUFF) > 0,
                                "Multi-Sulan B counter and domain unaffected by A collapse");
                        // Switch A to E-B for borrow isolation.
                        PlayerDataProvider.get(a).setSkillLevel(EA_ID, 0);
                        PlayerDataProvider.get(a).setSkillLevel(EB_ID, 1);
                        PlayerDataProvider.get(a).setCooldown(EA_ID, 0);
                        PlayerDataProvider.get(a).setCooldown(EB_ID, 0);
                        PlayerDataProvider.get(a).setMana(700);
                        a.setPos(origin.add(0, 0, -1));
                        a.setOnGround(true);
                        a.setYRot(0); a.setYHeadRot(0); a.setXRot(0);
                        h.assertTrue(eyeIds(b).contains(eyeBPId), "Multi-Sulan B eye P remains on A E-B path");
                        boostSeen = false;
                        SkillSystem.cast(a, CharacterType.SLOT_E);
                        ebCastAge = age;
                        phase = 5;
                    }
                }
                case 5 -> {
                    if (PlayerDataProvider.get(a).getBuff(BOOST_BUFF) > 0) boostSeen = true;
                    if (age > ebCastAge && soundCount(a, CATCH_CUE) >= 1) {
                        h.assertTrue(!boostSeen && PlayerDataProvider.get(a).getBuff(BOOST_BUFF) == 0
                                        && soundCount(a, BOOST_CUE) == 0,
                                "Multi-Sulan A E-B never borrows B eye");
                        h.assertTrue(WindEyes.count(a) == 1, "Multi-Sulan A E-B plants only A turnaround eye");
                        var activeB = eyeIds(b);
                        h.assertTrue(activeB.size() == 3 && activeB.containsAll(bIdsAfterDomain),
                                "Multi-Sulan A E-B preserves all B eyes: " + activeB);
                        h.assertTrue(PlayerDataProvider.get(b).getBuff(WindEyes.COUNTER_KEY) == 3,
                                "Multi-Sulan B counter unchanged by A E-B");
                        // Observer snapshot privacy, coarse timing and own-eye isolation.
                        var vEye = WindEyes.spawnAt(a, vPos);
                        var hEye = WindEyes.spawnAt(a, hPos);
                        h.assertTrue(vEye != null && hEye != null, "Multi-Sulan snapshot eyes spawned");
                        vId = vEye.id();
                        hId = hEye.id();
                        h.assertTrue(WindEyes.hasUnobstructedLine(observer, vEye.pos()),
                                "Observer has unobstructed line to visible eye");
                        h.assertTrue(!WindEyes.hasUnobstructedLine(observer, hEye.pos()),
                                "Solid wall occludes hidden eye from observer");
                        WindEyes.setReservedState(a, 7, 2, vId);
                        var ownerSnap = WindEyes.snapshotFor(a, a, 701);
                        h.assertTrue(ownerSnap.ownerView() && ownerSnap.valid()
                                        && ownerSnap.qWindowTicks() == 7 && ownerSnap.qStage() == 2
                                        && ownerSnap.lockedFirstEyeId() == vId
                                        && ownerSnap.eyes().size() == 3,
                                "Multi-Sulan owner snapshot carries private fields and own 3 eyes: " + ownerSnap);
                        var observerSnap = WindEyes.snapshotFor(a, observer, 702);
                        var activeAIds = eyeIds(a);
                        var activeBIds = eyeIds(b);
                        h.assertTrue(observerSnap.valid() && !observerSnap.ownerView()
                                        && observerSnap.qWindowTicks() == 0 && observerSnap.qStage() == 0
                                        && observerSnap.lockedFirstEyeId() == 0,
                                "Multi-Sulan observer snapshot zeroes private fields: " + observerSnap);
                        h.assertTrue(observerSnap.eyes().stream().allMatch(e -> activeAIds.contains(e.id()))
                                        && observerSnap.eyes().stream().noneMatch(e -> activeBIds.contains(e.id())),
                                "Multi-Sulan observer snapshot leaks no other Sulan eyes: " + observerSnap);
                        h.assertTrue(observerSnap.eyes().stream().allMatch(e ->
                                        e.remainingTicks() == SulanEyesPayload.COARSE_FAR_TICKS
                                                || e.remainingTicks() == SulanEyesPayload.COARSE_NEAR_TICKS),
                                "Multi-Sulan observer snapshot coarsens remaining ticks");
                        h.assertTrue(observerSnap.eyes().stream().anyMatch(e -> e.id() == vId),
                                "Multi-Sulan observer snapshot includes visible eye");
                        h.assertTrue(observerSnap.eyes().stream().noneMatch(e -> e.id() == hId),
                                "Multi-Sulan observer snapshot hides solid-wall occluded eye: " + observerSnap);
                        done = true;
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ Part 2: ActionTime, cleanup

    private final class ActionTimeQScenario extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor;
        final WindEyes.Eye nearEye, farEye;
        int pressAge = -1;
        float manaBefore;
        boolean pressed;

        ActionTimeQScenario() {
            super("action_time_q");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 2);
            ActionTime.apply(actor.getUUID(), actor.getUUID(), "sulan_q_half_test", 0.5,
                    h.getLevel().getGameTime() + 250);
            nearEye = WindEyes.spawnAt(actor, origin.add(0, 0, 1));
            farEye = WindEyes.spawnAt(actor, origin.add(0, 0, 3));
            h.assertTrue(nearEye != null && farEye != null, "ActionTime Q eyes spawned");
        }

        @Override void step(int age) {
            if (!pressed) {
                if (age == 1) {
                    aimFlat(actor, origin.add(0, 0, 9));
                    SkillSystem.cast(actor, CharacterType.SLOT_Q);
                }
                if (age > 1 && !AbilityRuntime.moving(actor) && GaleThrustSkill.hasOpenWindow(actor)
                        && WindEyes.qWindowTicks(actor) > 0 && WindEyes.qStage(actor) == 2) {
                    h.assertTrue(WindEyes.lastRemovedId(actor) == nearEye.id(),
                            "ActionTime Q leg 1 detonates first eye");
                    actor.setYRot(180);
                    actor.setYHeadRot(180);
                    actor.setXRot(0);
                    manaBefore = PlayerDataProvider.get(actor).getMana();
                    SkillSystem.cast(actor, CharacterType.SLOT_Q);
                    h.assertTrue(WindEyes.lockedFirstEyeId(actor) == farEye.id(),
                            "ActionTime Q recast accepted and locks remaining eye");
                    near(PlayerDataProvider.get(actor).getMana(), manaBefore, 0.01,
                            "ActionTime Q recast acceptance unpaid");
                    pressAge = age;
                    pressed = true;
                }
            } else {
                int delta = age - pressAge;
                if (delta == 1 || delta == 2 || delta == 3) {
                    h.assertTrue(!AbilityRuntime.moving(actor)
                                    && Math.abs(PlayerDataProvider.get(actor).getMana() - manaBefore) < 0.01,
                            "ActionTime Q recast windup still unpaid at real tick " + delta);
                }
                if (delta == 4) {
                    h.assertTrue(AbilityRuntime.moving(actor),
                            "ActionTime 0.5x doubles Q recast windup 2 -> 4 real ticks");
                    near(manaBefore - PlayerDataProvider.get(actor).getMana(), 20.0, 0.05,
                            "ActionTime Q recast pays 20 mana at launch");
                    done = true;
                }
            }
        }
    }

    private final class ActionTimeRAScenario extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor;
        final WindEyes.Eye eye;
        int castAge = -1;
        int moveAge = -1;

        ActionTimeRAScenario() {
            super("action_time_ra");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 6);
            ActionTime.apply(actor.getUUID(), actor.getUUID(), "sulan_ra_half_test", 0.5,
                    h.getLevel().getGameTime() + 250);
            eye = WindEyes.spawnAt(actor, origin.add(0, 0, 8));
            h.assertTrue(eye != null, "ActionTime R-A eye spawned");
        }

        @Override void step(int age) {
            if (age == 1) {
                aimFlat(actor, eye.pos().add(0, 0.5, 0));
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                h.assertTrue(WindEyes.lockedFirstEyeId(actor) == eye.id() && AbilityRuntime.channeling(actor),
                        "ActionTime R-A windup starts");
                castAge = age;
            }
            if (castAge > 0 && moveAge < 0 && age > castAge
                    && (AbilityRuntime.moving(actor) || actor.position().distanceTo(origin) > 0.05)) {
                moveAge = age;
                near(moveAge - castAge, 16.0, 0.001,
                        "ActionTime 0.5x doubles R-A windup 8 -> 16 real ticks");
                done = true;
            }
        }
    }

    private final class ActionTimeEyeLifeScenario extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor;
        final List<Integer> ids = new ArrayList<>();
        long expiry = -1;

        ActionTimeEyeLifeScenario() {
            super("action_time_eye_life");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 0);
            ActionTime.apply(actor.getUUID(), actor.getUUID(), "sulan_eye_life_half", 0.5,
                    h.getLevel().getGameTime() + 300);
            for (int i = 2; i <= 6; i += 2) {
                var eye = WindEyes.spawnAt(actor, origin.add(0, 0, i));
                h.assertTrue(eye != null, "ActionTime eye life fixture eye " + i);
                ids.add(eye.id());
                expiry = eye.expiresAt();
            }
        }

        @Override void step(int age) {
            long now = h.getLevel().getGameTime();
            if (now == expiry - 1) {
                h.assertTrue(WindEyes.count(actor) == 3
                                && PlayerDataProvider.get(actor).getBuff(WindEyes.COUNTER_KEY) == 3,
                        "ActionTime 0.5x eyes stay alive on real tick 159");
            }
            if (now >= expiry) {
                h.assertTrue(WindEyes.count(actor) == 0
                                && PlayerDataProvider.get(actor).getBuff(WindEyes.COUNTER_KEY) == 0
                                && WindEyes.lastRemovalReason(actor) == WindEyes.RemovalReason.EXPIRED,
                        "ActionTime 0.5x Wind Eyes expire on real tick 160");
                done = true;
            }
        }
    }

    private final class ActionTimeDomainScenario extends Scenario {
        final Vec3 origin;
        final ServerPlayer actor;
        int castAge = -1;

        ActionTimeDomainScenario() {
            super("action_time_domain");
            origin = arena();
            actor = hero(origin, "sulan", Faction.GUARDIAN, false);
            learn(actor, 7);
            ActionTime.apply(actor.getUUID(), actor.getUUID(), "sulan_domain_half", 0.5,
                    h.getLevel().getGameTime() + 250);
        }

        @Override void step(int age) {
            if (age == 1) {
                SkillSystem.cast(actor, CharacterType.SLOT_R);
                castAge = age;
                h.assertTrue(WindEyes.count(actor) == 2
                                && PlayerDataProvider.get(actor).getBuff(UB_BUFF) > 0,
                        "ActionTime domain opens with 2 eyes");
            }
            if (castAge > 0 && age == castAge + 99) {
                h.assertTrue(WindEyes.count(actor) == 2
                                && PlayerDataProvider.get(actor).getBuff(UB_BUFF) > 0,
                        "ActionTime 0.5x domain stays active on real tick 99");
            }
            if (castAge > 0 && age == castAge + 100) {
                h.assertTrue(WindEyes.count(actor) == 0
                                && PlayerDataProvider.get(actor).getBuff(UB_BUFF) == 0
                                && PlayerDataProvider.get(actor).getBuff(UB_RECAST) == 0,
                        "ActionTime 0.5x R-B domain auto-collapses on real tick 100");
                done = true;
            }
        }
    }

    private final class CleanupScenario extends Scenario {
        final ServerPlayer[] cleanActors = new ServerPlayer[3];
        final ServerPlayer[] enemies = new ServerPlayer[3];
        final int[] openingLoss = new int[3];
        final double[] enemyStartX = new double[3], enemyStartZ = new double[3];
        boolean cleaned;
        int cleanupAge = -1;

        CleanupScenario() {
            super("cleanup_death_switch_clear");
            for (int i = 0; i < 3; i++) {
                Vec3 origin = arena();
                ServerPlayer actor = hero(origin, "sulan", Faction.GUARDIAN, false);
                learn(actor, 0, 2, 3, 4, 7);
                ServerPlayer enemy = hero(origin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION, true);
                cleanActors[i] = actor;
                enemies[i] = enemy;
                enemyStartX[i] = enemy.getX();
                enemyStartZ[i] = enemy.getZ();
            }
        }

        @Override void step(int age) {
            if (age == 1) {
                for (int i = 0; i < 3; i++) {
                    aimFlat(cleanActors[i], enemies[i].position());
                    SkillSystem.cast(cleanActors[i], CharacterType.SLOT_R);
                    openingLoss[i] = Math.round(BASE_HP - enemies[i].getHealth());
                    near(BASE_HP - enemies[i].getHealth(), 75.0, 0.05, "Cleanup fixture opening burst " + i);
                }
            }
            if (age == 4) {
                for (int i = 0; i < 3; i++) {
                    cleanActors[i].setYRot(-90);
                    cleanActors[i].setYHeadRot(-90);
                    cleanActors[i].setXRot(0);
                    SkillSystem.cast(cleanActors[i], CharacterType.SLOT_Q);
                }
            }
            if (!cleaned && age > 4) {
                boolean allOpen = true;
                for (int i = 0; i < 3; i++) {
                    allOpen &= GaleThrustSkill.hasOpenWindow(cleanActors[i])
                            && WindEyes.qWindowTicks(cleanActors[i]) > 0
                            && WindEyes.qStage(cleanActors[i]) == 2 && !AbilityRuntime.moving(cleanActors[i]);
                }
                if (allOpen) {
                    cleaned = true;
                    cleanupAge = age;
                    for (int i = 0; i < 3; i++) {
                        ServerPlayer p = cleanActors[i];
                        var data = PlayerDataProvider.get(p);
                        h.assertTrue(data.getBuff(UB_BUFF) > 0 && WindEyes.qWindowTicks(p) > 0
                                        && WindEyes.count(p) > 0,
                                "Cleanup fixture " + i + " has active eyes, Q window and domain before cleanup");
                        int before = soundCount(p, THROW_CUE);
                        SulanAudio.play(p, "throw", 0.5f, 1.0f, true);
                        SulanAudio.play(p, "throw", 0.5f, 1.0f, true);
                        h.assertTrue(soundCount(p, THROW_CUE) == before + 1,
                                "Cleanup fixture " + i + " audio dedupes same-tick cue");
                        if (i == 0) {
                            p.setHealth(0);
                            AbilityRuntime.tick(p);
                        } else if (i == 1) {
                            data.setCharacterId("yingxiao");
                            AbilityRuntime.tick(p);
                        } else {
                            AbilityRuntime.clear(p);
                        }
                        SulanAudio.play(p, "throw", 0.5f, 1.0f, true);
                        h.assertTrue(soundCount(p, THROW_CUE) == before + 2,
                                "Cleanup fixture " + i + " clears audio same-tick cooldown");
                        h.assertTrue(WindEyes.count(p) == 0 && WindEyes.qWindowTicks(p) == 0
                                        && WindEyes.qStage(p) == 0 && WindEyes.lockedFirstEyeId(p) == 0,
                                "Cleanup fixture " + i + " clears eyes and Q windows");
                        h.assertTrue(data.getBuff(UB_BUFF) == 0 && data.getBuff(UB_RECAST) == 0
                                        && data.getBuff(Q_RECAST) == 0 && data.getBuff(WindEyes.COUNTER_KEY) == 0,
                                "Cleanup fixture " + i + " clears domain/Q buffs: "
                                        + data.getBuff(UB_BUFF) + "/" + data.getBuff(UB_RECAST) + "/"
                                        + data.getBuff(Q_RECAST));
                        near(speedRatio(p), 1.0, 0.02, "Cleanup fixture " + i + " clears speed modifiers");
                    }
                }
            }
            if (cleaned && age == 102) {
                for (int i = 0; i < 3; i++) {
                    h.assertTrue(WindEyes.count(cleanActors[i]) == 0
                                    && PlayerDataProvider.get(cleanActors[i]).getBuff(UB_BUFF) == 0,
                            "Cleanup fixture " + i + " stays clean past domain auto-collapse");
                    near(BASE_HP - enemies[i].getHealth(), 75.0, 0.05,
                            "Cleanup fixture " + i + " never settles a later collapse burst");
                    near(enemies[i].getX(), enemyStartX[i], 0.01, "Cleanup fixture " + i + " enemy never pulled");
                    near(enemies[i].getZ(), enemyStartZ[i], 0.01, "Cleanup fixture " + i + " enemy never pulled z");
                }
                done = true;
            }
        }
    }

    // ------------------------------------------------------------------ Part 3: fixed Cherry Rift Lv10 matrix benchmark

    private record BuildSpec(boolean pa, boolean ea, boolean ra) {}
    private static final List<BuildSpec> BUILDS = List.of(
            new BuildSpec(true, true, true),
            new BuildSpec(true, true, false),
            new BuildSpec(true, false, true),
            new BuildSpec(true, false, false),
            new BuildSpec(false, true, true),
            new BuildSpec(false, true, false),
            new BuildSpec(false, false, true),
            new BuildSpec(false, false, false));

    private static void ensureMetricListener() {
        if (metricListener) return;
        ServerLivingEntityEvents.AFTER_DAMAGE.register((target, source, base, taken, blocked) -> {
            if (taken <= 0) return;
            MetricSink sink = METRIC_SINKS.get(target.getUUID());
            if (sink == null) return;
            String skill = AbilityRuntime.sourceSkill();
            sink.eventTotal += taken;
            if ("g1_sulan_ua".equals(skill)
                    || ("g1_sulan_n1".equals(skill) && sink.qRecastActive)
                    || (RB_ID.equals(skill) && sink.inRbCollapse)) {
                sink.repeatDmg += taken;
            }
        });
        metricListener = true;
    }

    private final class MetricFixture {
        final int build, mode;
        final BuildSpec spec;
        final String modeName;
        final Vec3 origin;
        final ServerPlayer actor, target, ally;
        final Vec3 startPos;
        Projectile wallArrow;
        Vec3 wallPoint;
        int windowAge;
        boolean windowStarted, prepCasted, finished;
        float startMana, prevHp;
        double totalDamage, burst, sustained;
        int ttk = -1, controlTicks, hasteTicks, blockedCount, nextBasicAge = 1;
        boolean arrowCounted;
        MetricSink sink;
        int rbCastAge = -1;
        boolean rbCastDone, rbCollapsed, raCastDone;

        MetricFixture(int build, int mode) {
            this.build = build;
            this.mode = mode;
            this.modeName = MODE_NAMES.get(mode);
            this.spec = BUILDS.get(build);
            this.origin = arena();
            this.startPos = origin;
            this.actor = metricSulan(origin, spec);
            this.target = metricTarget(origin.add(0, 0, 4.5), spec);
            this.ally = spec.ra ? null : metricAlly(origin.add(0, 0, 3.0));
            if (mode == 2) {
                h.assertTrue(WindEyes.spawnAt(actor, origin.add(2.0, 0, 4.5)) != null
                        && WindEyes.spawnAt(actor, origin.add(-2.0, 0, 4.5)) != null
                        && WindEyes.spawnAt(actor, origin.add(0, 0, 6.5)) != null,
                        "Metric three_eye_preset spawns 3 eyes");
            }
            if (mode != 1) startWindow();
        }

        List<ServerPlayer> tickList() {
            List<ServerPlayer> list = new ArrayList<>();
            list.add(actor);
            list.add(target);
            if (ally != null) list.add(ally);
            return list;
        }

        void startWindow() {
            windowStarted = true;
            windowAge = 0;
        }

        void beforeTick() {
            if (finished || !windowStarted || windowAge >= 120) return;
            windowAge++;
            if (windowAge == 1) {
                startMana = data(actor).getMana();
                prevHp = target.getHealth();
                sink = new MetricSink(build, mode);
                sink.age = 1;
                METRIC_SINKS.put(target.getUUID(), sink);
            } else if (sink != null) {
                sink.age = windowAge;
            }
        }

        void tick() {
            if (finished) return;
            if (!windowStarted) {
                if (mode != 1) { startWindow(); return; }
                if (!prepCasted) {
                    aimFlat(actor, target.position());
                    SkillSystem.cast(actor, CharacterType.SLOT_W);
                    prepCasted = true;
                } else if (WindEyes.count(actor) >= 1) {
                    resetAfterPrep();
                    startWindow();
                }
                return;
            }
            if (windowAge < 1) return;
            int age = windowAge;
            if (sink != null) {
                sink.age = age;
                sink.qRecastActive = false;
            }
            var actorData = data(actor);

            if (age == 1) {
                aimFlat(actor, target.position());
                Vec3 dir = target.position().subtract(actor.position()).multiply(1, 0, 1);
                dir = dir.lengthSqr() > 1e-6 ? dir.normalize() : new Vec3(0, 0, 1);
                wallPoint = actor.position().add(dir.scale(2.0)).add(0, 1.5, 0);
                SkillSystem.cast(actor, CharacterType.SLOT_E);
            }
            if (age == 4) {
                aimFlat(actor, target.position());
                SkillSystem.cast(actor, CharacterType.SLOT_W);
            }
            if (age == 12 && spec.ea) {
                wallArrow = spawnArrow(target, wallPoint);
            }
            if (age == 22) {
                aimFlat(actor, target.position());
                SkillSystem.cast(actor, CharacterType.SLOT_Q);
            }
            if (spec.ra) {
                if (!raCastDone && age >= 50 && !AbilityRuntime.channeling(actor) && !AbilityRuntime.moving(actor)
                        && actorData.getCooldown(RA_ID) <= 0 && WindEyes.count(actor) > 0) {
                    aimFlat(actor, target.position());
                    SkillSystem.cast(actor, CharacterType.SLOT_R);
                    if (actorData.getCooldown(RA_ID) > 0 || WindEyes.lockedFirstEyeId(actor) != 0) {
                        raCastDone = true;
                    }
                }
            } else {
                if (!rbCastDone && age >= 50 && !AbilityRuntime.channeling(actor)
                        && !AbilityRuntime.moving(actor) && actorData.getCooldown(RB_ID) <= 0) {
                    aimFlat(actor, target.position());
                    SkillSystem.cast(actor, CharacterType.SLOT_R);
                    if (actorData.getCooldown(RB_ID) > 0) {
                        rbCastDone = true;
                        rbCastAge = age;
                    }
                }
                if (rbCastDone && !rbCollapsed && age >= rbCastAge + 12) {
                    if (sink != null) sink.inRbCollapse = true;
                    SkillSystem.cast(actor, CharacterType.SLOT_R);
                    if (sink != null) sink.inRbCollapse = false;
                    rbCollapsed = true;
                }
            }
            boolean idle = !AbilityRuntime.moving(actor) && !AbilityRuntime.channeling(actor)
                    && actorData.getPlacementType() == 0
                    && actorData.getBuff("g1_root") <= 0 && actorData.getBuff("g1_stun") <= 0;
            if (age >= nextBasicAge && target.isAlive() && idle
                    && horizontal(actor.position(), target.position()) <= 2.6
                    && actor.hasLineOfSight(target)) {
                basic(actor, target);
                double speed = Math.max(0.1, actor.getAttributeValue(ModAttributes.ATTACK_SPEED));
                nextBasicAge = age + Math.max(1, (int) Math.ceil(20.0 / speed));
            }
            if (idle && target.isAlive()) {
                Vec3 delta = target.position().subtract(actor.position()).multiply(1, 0, 1);
                double dist = delta.length();
                if (dist > 2.0) {
                    double step = Math.min(0.25, dist - 2.0);
                    actor.move(MoverType.PLAYER, delta.normalize().scale(step));
                    actor.setOnGround(true);
                }
            }

            float hp = target.getHealth();
            float loss = Math.max(0f, prevHp - hp);
            if (loss > 0.0001f) {
                totalDamage += loss;
                if (age <= 30) burst += loss;
                sustained += loss;
            }
            prevHp = hp;
            if (ttk < 0 && totalDamage >= METRIC_TARGET_HP - 0.5f) ttk = age;
            if (AbilityRuntime.ordinarySlowRate(target) < 0.999) controlTicks++;
            if (ally != null && speedRatio(ally) > 1.01) hasteTicks++;
            if (wallArrow != null && !arrowCounted && wallArrow.isRemoved()) {
                blockedCount = 1;
                arrowCounted = true;
            }
            if (age == 120) finishWindow();
        }

        void resetAfterPrep() {
            var data = data(actor);
            target.setHealth(METRIC_TARGET_HP);
            AbilityRuntime.cleanseSlows(target);
            data.clearSkillCooldowns();
            data.setMana((float) actor.getAttributeValue(ModAttributes.MAX_MANA));
            for (String key : new ArrayList<>(data.getBuffs().keySet())) {
                if (!key.equals(WindEyes.COUNTER_KEY)) data.setBuff(key, 0);
            }
        }

        void finishWindow() {
            if (finished) return;
            finished = true;
            double repeat = sink == null ? 0 : sink.repeatDmg;
            if (sink != null) METRIC_SINKS.remove(target.getUUID());
            double exitDist = horizontal(actor.position(), startPos);
            double endGap = horizontal(actor.position(), target.position());
            float spent = Math.max(0f, startMana - data(actor).getMana());
            String json = String.format(Locale.ROOT,
                    "{\"build\":%d,\"mode\":\"%s\",\"P\":\"%s\",\"E\":\"%s\",\"R\":\"%s\","
                            + "\"manaSpent\":%.1f,\"reachable\":%s,\"exitDist\":%.2f,\"endGap\":%.2f,"
                            + "\"repeatDmg\":%.2f,\"burst15s\":%.2f,\"sustained6s\":%.2f,"
                            + "\"ttkTicks\":%d,\"controlTicks\":%d,\"supportScore\":%d}",
                    build, modeName, spec.pa ? "PA" : "PB", spec.ea ? "EA" : "EB", spec.ra ? "RA" : "RB",
                    spent, totalDamage > 0.5, exitDist, endGap, repeat, burst, sustained,
                    ttk, controlTicks, hasteTicks + blockedCount);
            System.out.println("[SULAN-BUILD-MATRIX] " + json);
            metricFinished++;
        }
    }

    private void startMetrics() {
        phaseBMode = true;
        ensureMetricListener();
        for (int build = 0; build < BUILDS.size(); build++) {
            for (int mode = 0; mode < MODE_NAMES.size(); mode++) {
                metrics.add(new MetricFixture(build, mode));
            }
        }
        List<ServerPlayer> metricActors = new ArrayList<>();
        for (MetricFixture fx : metrics) metricActors.addAll(fx.tickList());
        ticked = metricActors;
        int warmup = 4;
        int maxTicks = warmup + 140;
        for (int delay = 1; delay <= maxTicks; delay++) {
            final int tick = delay;
            h.runAfterDelay(delay, () -> {
                if (done) return;
                if (tick <= warmup) return;
                try {
                    for (MetricFixture fx : metrics) fx.beforeTick();
                    tickActors(ticked);
                    for (MetricFixture fx : metrics) fx.tick();
                    if (metricFinished == metrics.size()) {
                        h.assertTrue(metricFinished == 24, "All 24 build/mode metric rows emitted");
                        System.out.println("[SULAN-BUILD-MATRIX] PASS rows=" + metricFinished
                                + " builds=8 modes=3");
                        finishAll();
                    } else if (tick == maxTicks) {
                        h.assertTrue(false, "Metric fixtures did not finish: " + metricFinished + "/" + metrics.size());
                    }
                } catch (Throwable failure) {
                    abort(failure);
                }
            });
        }
    }

    private void finishAll() {
        if (done) return;
        done = true;
        cleanup();
        h.succeed();
    }

    // ------------------------------------------------------------------ fixture helpers

    private PlayerData data(ServerPlayer p) { return PlayerDataProvider.get(p); }

    private void verifySequenceFence() {
        SulanClientState.reset();
        int owner = 930001;
        var eye = new SulanEyesPayload.EyeEntry(11, 1.0, 2.0, 3.0, 120);
        var ownerPayload = new SulanEyesPayload(owner, 5, true, List.of(eye), 0, 0, 0, 0, 0);
        h.assertTrue(ownerPayload.valid() && SulanClientState.receive(ownerPayload),
                "Sequence fence accepts initial valid snapshot");
        h.assertTrue(!SulanClientState.receive(ownerPayload), "Sequence fence rejects duplicate sequence");
        h.assertTrue(!SulanClientState.receive(new SulanEyesPayload(owner, 4, true, List.of(eye), 0, 0, 0, 0, 0)),
                "Sequence fence rejects stale older sequence");
        h.assertTrue(SulanClientState.lastSeq(owner) == 5 && SulanClientState.eyes(owner).size() == 1,
                "Sequence fence keeps highest accepted sequence");
        var removal = new SulanEyesPayload(owner, 6, true, List.of(), 1, 11, 0, 0, 0);
        h.assertTrue(SulanClientState.receive(removal) && SulanClientState.eyes(owner).isEmpty(),
                "Removal advances fence and clears cached eyes");
        SulanClientState.clearOwner(owner); // CANCEL(0)
        h.assertTrue(!SulanClientState.hasState(owner) && SulanClientState.lastSeq(owner) == 6,
                "CANCEL(0) clears owner eyes while retaining sequence fence");
        h.assertTrue(!SulanClientState.receive(new SulanEyesPayload(owner, 6, true, List.of(eye), 0, 0, 0, 0, 0)),
                "Late duplicate after CANCEL(0) is rejected");
        h.assertTrue(!SulanClientState.receive(new SulanEyesPayload(owner, 5, true, List.of(eye), 0, 0, 0, 0, 0)),
                "Stale pre-cancel packet cannot resurrect eyes");
        h.assertTrue(SulanClientState.eyes(owner).isEmpty(), "CANCEL(0) leaves no cached eyes");
        h.assertTrue(SulanClientState.receive(new SulanEyesPayload(owner, 7, true, List.of(eye), 0, 0, 0, 0, 0))
                        && SulanClientState.eyes(owner).size() == 1,
                "Newer sequence after CANCEL(0) is accepted");
        SulanClientState.reset();
        h.assertTrue(!SulanClientState.hasState(owner) && SulanClientState.lastSeq(owner) == 0,
                "Reset clears cached states and sequence fences");
        h.assertTrue(SulanClientState.receive(ownerPayload) && !SulanClientState.receive(ownerPayload),
                "Reset session accepts first and rejects duplicate sequence");
        h.assertTrue(!SulanClientState.receive(new SulanEyesPayload(owner, 4, true, List.of(eye), 0, 0, 0, 0, 0)),
                "Reset session rejects stale sequence");
        var observerOk = new SulanEyesPayload(owner, 8, false,
                List.of(new SulanEyesPayload.EyeEntry(11, 1, 2, 3, 160)), 0, 0, 0, 0, 0);
        h.assertTrue(observerOk.valid(), "Observer coarse 160 payload valid");
        h.assertTrue(!new SulanEyesPayload(owner, 8, false,
                        List.of(new SulanEyesPayload.EyeEntry(11, 1, 2, 3, 37)), 0, 0, 0, 0, 0).valid(),
                "Observer payload rejects precise remaining ticks");
        h.assertTrue(!new SulanEyesPayload(owner, 8, false,
                        List.of(new SulanEyesPayload.EyeEntry(11, 1, 2, 3, 160)), 0, 0, 5, 0, 0).valid()
                        && !new SulanEyesPayload(owner, 8, false,
                        List.of(new SulanEyesPayload.EyeEntry(11, 1, 2, 3, 160)), 0, 0, 0, 1, 0).valid()
                        && !new SulanEyesPayload(owner, 8, false,
                        List.of(new SulanEyesPayload.EyeEntry(11, 1, 2, 3, 160)), 0, 0, 0, 0, 11).valid(),
                "Observer payload rejects leaked private fields");
        SulanClientState.reset();
    }

    private PlayerData registerPlayer(ServerPlayer p, Vec3 at, String role, Faction faction, int level,
                                      boolean addToLevel, boolean recordSound, float baseHp) {
        if (recordSound) sounds.put(p.getUUID(), new ArrayList<>());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (!recordSound) return;
                if (packet instanceof ClientboundSoundPacket sound) {
                    var log = sounds.get(p.getUUID());
                    if (log != null) log.add(new SoundCue(
                            sound.getSound().value().location().getPath(),
                            sound.getVolume(), sound.getPitch(), h.getLevel().getGameTime()));
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(level);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        data.setModMaxHealth(baseHp);
        data.setModHealthInitialized(true);
        p.setHealth(baseHp);
        data.setMana(700);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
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
        return data;
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var data = registerPlayer(p, at, role, faction, 1, addToLevel, true, BASE_HP);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        data.setMana(700);
        p.setOnGround(true);
        return p;
    }

    private ServerPlayer metricSulan(Vec3 at, BuildSpec spec) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        float hp = (float) FirstGroupGrowth.health("sulan", 10);
        var data = registerPlayer(p, at, "sulan", Faction.GUARDIAN, 10, false, false, hp);
        data.setFirstGroupAttribute("strength", 5);
        data.setFirstGroupAttribute("speed", 2);
        data.setFirstGroupAttribute("cooldown", 2);
        FirstGroupGrowth.apply(p, data);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        for (var node : FirstGroupSkills.candidates("sulan")) data.setSkillLevel(node.getId(), 0);
        data.setSkillLevel(spec.pa ? PA : PB, 3);
        data.setSkillLevel(Q_ID, 3);
        data.setSkillLevel(W_ID, 3);
        data.setSkillLevel(spec.ea ? EA_ID : EB_ID, 4);
        data.setSkillLevel(spec.ra ? RA_ID : RB_ID, 2);
        data.clearSkillCooldowns();
        data.setMana((float) p.getAttributeValue(ModAttributes.MAX_MANA));
        p.setOnGround(true);
        p.setYRot(0);
        p.setXRot(0);
        return p;
    }

    private ServerPlayer metricTarget(Vec3 at, BuildSpec spec) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var data = registerPlayer(p, at, "shuo", Faction.DESTRUCTION, 10, true, false, METRIC_TARGET_HP);
        data.setModMaxHealth(METRIC_TARGET_HP);
        data.setModHealthInitialized(true);
        p.setHealth(METRIC_TARGET_HP);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).removeModifiers();
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(40);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).removeModifiers();
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(40);
        p.setOnGround(true);
        return p;
    }

    private ServerPlayer metricAlly(Vec3 at) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        registerPlayer(p, at, "shuo", Faction.GUARDIAN, 10, true, false, BASE_HP);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.setOnGround(true);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int index : indices) {
            data.setSkillLevel(FirstGroupSkills.node("sulan", index).getId(), 1);
        }
    }

    private Vec3 arena() {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 8) * 46, 80 + ((idx / 8) % 3) * 40, 6 + (idx / 24) * 46));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -8; x <= 8; x++) {
            for (int z = -4; z <= 19; z++) {
                for (int y = -1; y <= 2; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        forceChunkEntityVisibility(base);
        return Vec3.atBottomCenterOf(base);
    }


    private void forceChunkEntityVisibility(BlockPos base) {
        try {
            Field managerField = ServerLevel.class.getDeclaredField("entityManager");
            managerField.setAccessible(true);
            Object manager = managerField.get(h.getLevel());
            java.lang.reflect.Method update = manager.getClass().getMethod("updateChunkStatus",
                    net.minecraft.world.level.ChunkPos.class, FullChunkStatus.class);
            int minCx = (base.getX() - 8) >> 4, maxCx = (base.getX() + 8) >> 4;
            int minCz = (base.getZ() - 4) >> 4, maxCz = (base.getZ() + 19) >> 4;
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    update.invoke(manager, new net.minecraft.world.level.ChunkPos(cx, cz), FullChunkStatus.FULL);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to force arena chunk entity visibility", e);
        }
    }

    private void cleanup() {
        SulanClientState.reset();
        METRIC_SINKS.clear();
        for (Entity e : extraEntities) if (e != null && !e.isRemoved()) e.discard();
        extraEntities.clear();
        for (ServerPlayer p : new ArrayList<>(actors)) disposePlayer(p);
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
