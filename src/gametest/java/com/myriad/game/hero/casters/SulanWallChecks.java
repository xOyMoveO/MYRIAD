package com.myriad.game.hero.casters;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.sulan.WindBarrierSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Focused Issue #237 checks: sliding wall, true bounds, first/intercept feedback eligibility and cleanup. */
public final class SulanWallChecks {
    private static final float BASE_HP = 10000f;
    private static final int CLEANUP_AGE = 55;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<Entity> extraEntities = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private int arenaIndex;
    private boolean done;

    // Scenario A: sliding wall, arrival, pre-expiry and expiry.
    private Vec3 slideOrigin;
    private ServerPlayer slideOwner, slideEnemy;
    private Projectile slideAheadArrow, slideOnWallArrow, slideMidArrow, slidePreExpiryArrow, slideAtExpiryArrow;

    // Scenario B: same-tick multi projectiles and next-tick follow-up.
    private Vec3 multiOrigin;
    private ServerPlayer multiOwner, multiEnemy;
    private Projectile multiArrow1, multiArrow2, multiArrow3;

    // Scenario C: friendly pass, edge graze and non-hero/invalid eligibility.
    private Vec3 qualOrigin;
    private ServerPlayer qualOwner, qualEnemy, qualAlly;
    private Projectile qualFriendlyArrow, qualGrazeSideArrow, qualGrazeTopArrow, qualInvalidArrow, qualFirstHeroArrow;

    // Scenario D: enemy W interception and two independent Sulan walls.
    private Vec3 wOrigin;
    private ServerPlayer wDefender, wAttacker;
    private Vec3 dualAOrigin, dualBOrigin;
    private ServerPlayer dualAOwner, dualAEnemy, dualBOwner, dualBEnemy;
    private Projectile dualArrowA, dualArrowB;

    // Scenario E: death / role-switch cleanup.
    private Vec3 deathOrigin, switchOrigin;
    private ServerPlayer deathOwner, deathEnemy, switchOwner, switchEnemy;
    private Projectile deathArrow1, deathArrow2, switchArrow;

    private SulanWallChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void verify(GameTestHelper h) {
        new SulanWallChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        try {
            h.assertTrue(WindBarrierSkill.wallTicks(1) == 50 && WindBarrierSkill.wallTicks(2) == 54
                            && WindBarrierSkill.wallTicks(3) == 58 && WindBarrierSkill.wallTicks(7) == 74,
                    "Wind wall duration is 50 + 4*(rank-1) real ticks");

            slideOrigin = arena();
            slideOwner = hero(slideOrigin, "sulan", Faction.GUARDIAN);
            slideEnemy = hero(slideOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION);
            WindWallSystem.createWall(slideOwner, PlayerDataProvider.get(slideOwner),
                    WindBarrierSkill.wallTicks(1), false);

            multiOrigin = arena();
            multiOwner = hero(multiOrigin, "sulan", Faction.GUARDIAN);
            multiEnemy = hero(multiOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION);
            WindWallSystem.createWall(multiOwner, PlayerDataProvider.get(multiOwner), 100, false);

            qualOrigin = arena();
            qualOwner = hero(qualOrigin, "sulan", Faction.GUARDIAN);
            qualEnemy = hero(qualOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION);
            qualAlly = hero(qualOrigin.add(5, 0, 0), "sulan", Faction.GUARDIAN);
            WindWallSystem.createWall(qualOwner, PlayerDataProvider.get(qualOwner), 100, false);

            wOrigin = arena();
            wDefender = hero(wOrigin.add(0, 0, 4), "sulan", Faction.GUARDIAN);
            wDefender.setYRot(180);
            wAttacker = hero(wOrigin, "sulan", Faction.DESTRUCTION);
            WindWallSystem.createWall(wDefender, PlayerDataProvider.get(wDefender), 100, false);

            dualAOrigin = arena();
            dualAOwner = hero(dualAOrigin, "sulan", Faction.GUARDIAN);
            dualAEnemy = hero(dualAOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION);
            WindWallSystem.createWall(dualAOwner, PlayerDataProvider.get(dualAOwner), 100, false);

            dualBOrigin = arena();
            dualBOwner = hero(dualBOrigin, "sulan", Faction.GUARDIAN);
            dualBEnemy = hero(dualBOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION);
            WindWallSystem.createWall(dualBOwner, PlayerDataProvider.get(dualBOwner), 100, false);

            deathOrigin = arena();
            deathOwner = hero(deathOrigin, "sulan", Faction.GUARDIAN);
            deathEnemy = hero(deathOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION);
            WindWallSystem.createWall(deathOwner, PlayerDataProvider.get(deathOwner), 100, false);

            switchOrigin = arena();
            switchOwner = hero(switchOrigin, "sulan", Faction.GUARDIAN);
            switchEnemy = hero(switchOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION);
            WindWallSystem.createWall(switchOwner, PlayerDataProvider.get(switchOwner), 100, false);
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
        for (int tick = 1; tick <= CLEANUP_AGE; tick++) {
            int age = tick;
            h.runAfterDelay(tick, () -> step(age));
        }
    }

    private void step(int age) {
        if (done) return;
        try {
            if (age == 3) {
                slideAheadArrow = spawnArrow(slideEnemy, slideOrigin.add(0, 1.5, 2.0));
                slideOnWallArrow = spawnArrow(slideEnemy, slideOrigin.add(0, 1.5, 0.6));
            }
            if (age == 15) {
                slideMidArrow = spawnArrow(slideEnemy, slideOrigin.add(0, 1.5, 2.0));
                multiArrow1 = spawnArrow(multiEnemy, multiOrigin.add(0, 1.5, 2.0));
                multiArrow2 = spawnArrow(multiEnemy, multiOrigin.add(-1.0, 2.0, 2.0));
                qualFriendlyArrow = spawnArrow(qualAlly, qualOrigin.add(0, 1.5, 2.0));
                qualGrazeSideArrow = spawnArrow(qualEnemy, qualOrigin.add(3.05, 1.5, 2.0));
                qualGrazeTopArrow = spawnArrow(qualEnemy, qualOrigin.add(0, 4.05, 2.0));
                dualArrowA = spawnArrow(dualAEnemy, dualAOrigin.add(0, 1.5, 2.0));
                dualArrowB = spawnArrow(dualBEnemy, dualBOrigin.add(0, 1.5, 2.0));
                deathArrow1 = spawnArrow(deathEnemy, deathOrigin.add(0, 1.5, 2.0));
            }
            if (age == 16) {
                multiArrow3 = spawnArrow(multiEnemy, multiOrigin.add(0, 1.5, 2.0));
                qualInvalidArrow = spawnArrow(null, qualOrigin.add(0, 1.5, 2.0));
                deathOwner.setHealth(0);
                deathArrow2 = spawnArrow(deathEnemy, deathOrigin.add(0, 1.5, 2.0));
                PlayerDataProvider.get(switchOwner).setCharacterId("yingxiao");
                switchArrow = spawnArrow(switchEnemy, switchOrigin.add(0, 1.5, 2.0));
            }
            if (age == 17) {
                qualFirstHeroArrow = spawnArrow(qualEnemy, qualOrigin.add(0, 1.5, 2.0));
            }
            if (age == 49) {
                slidePreExpiryArrow = spawnArrow(slideEnemy, slideOrigin.add(0, 1.5, 2.0));
            }
            if (age == 50) {
                slideAtExpiryArrow = spawnArrow(slideEnemy, slideOrigin.add(0, 1.5, 2.0));
            }

            tickWall(slideOwner);
            tickWall(multiOwner);
            tickWall(qualOwner);
            tickWall(wDefender);
            tickWall(dualAOwner);
            tickWall(dualBOwner);
            tickWall(deathOwner);
            tickWall(switchOwner);

            if (age == 3) {
                h.assertTrue(slideOnWallArrow.isRemoved(),
                        "Sliding wall intercepts at its real tick-3 position");
                h.assertTrue(!slideAheadArrow.isRemoved(),
                        "Projectile at the final 2-block position is not intercepted while the wall is still sliding");
                h.assertTrue(WindEyes.count(slideOwner) == 1
                                && PlayerDataProvider.get(slideOwner).getBuff(WindEyes.COUNTER_KEY) == 1,
                        "First eligible intercept while sliding condenses 1 Wind Eye and syncs the counter");
                var eye = WindEyes.active(slideOwner).getFirst();
                h.assertTrue(Math.abs(eye.pos().x - slideOrigin.x) < 0.05
                                && Math.abs(eye.pos().z - (slideOrigin.z + 0.6)) < 0.05
                                && eye.pos().y >= slideOrigin.y - 0.01 && eye.pos().y <= slideOrigin.y + 0.5,
                        "Wind Eye condenses below the real sliding intercept point: " + eye.pos());
                slideAheadArrow.discard();
            }
            if (age == 15) {
                h.assertTrue(slideMidArrow.isRemoved(),
                        "Arrived wall intercepts at its final 2-block position");
                h.assertTrue(WindEyes.count(slideOwner) == 1,
                        "Arrived wall follow-up intercept does not spawn a second Wind Eye");

                h.assertTrue(multiArrow1.isRemoved() && multiArrow2.isRemoved(),
                        "Two same-tick enemy hero projectiles are both intercepted");
                h.assertTrue(WindEyes.count(multiOwner) == 1
                                && PlayerDataProvider.get(multiOwner).getBuff(WindEyes.COUNTER_KEY) == 1,
                        "Two same-tick eligible intercepts spawn only one Wind Eye");

                h.assertTrue(!qualFriendlyArrow.isRemoved(), "Friendly projectile passes through the wall");
                h.assertTrue(!qualGrazeSideArrow.isRemoved() && !qualGrazeTopArrow.isRemoved(),
                        "Projectiles outside width or height are not intercepted");
                h.assertTrue(WindEyes.count(qualOwner) == 0
                                && PlayerDataProvider.get(qualOwner).getBuff(WindEyes.COUNTER_KEY) == 0,
                        "Friendly pass and edge graze never consume the first-eye reward");
                qualFriendlyArrow.discard();
                qualGrazeSideArrow.discard();
                qualGrazeTopArrow.discard();

                h.assertTrue(dualArrowA.isRemoved() && dualArrowB.isRemoved(),
                        "Two Sulan walls each intercept their own enemy hero projectile");
                h.assertTrue(WindEyes.count(dualAOwner) == 1 && WindEyes.count(dualBOwner) == 1
                                && PlayerDataProvider.get(dualAOwner).getBuff(WindEyes.COUNTER_KEY) == 1
                                && PlayerDataProvider.get(dualBOwner).getBuff(WindEyes.COUNTER_KEY) == 1,
                        "Two Sulan walls count their first-interception eyes independently");

                h.assertTrue(deathArrow1.isRemoved() && WindEyes.count(deathOwner) == 1,
                        "Death-scenario wall first intercepts and condenses 1 Wind Eye");

                Vec3 from = wOrigin.add(0, 1.5, 0.5);
                Vec3 to = wOrigin.add(0, 1.5, 5.0);
                var segment = ProjectileBasicAttack.clip(wAttacker, from, to);
                h.assertTrue(segment.windBlocked() && segment.blocked(),
                        "Enemy W is clipped by the defender's wind wall at its final position");
                h.assertTrue(Math.abs(segment.end().z - (wOrigin.z + 1.7)) < 0.05,
                        "Enemy W interception point lies on the real wall face: " + segment.end());
                segment.showWindIntercept();
                h.assertTrue(WindEyes.count(wAttacker) == 0
                                && WindEyes.lastRemovalReason(wAttacker) == WindEyes.RemovalReason.NONE,
                        "Intercepted enemy W caster receives no Wind Eye");
                h.assertTrue(WindEyes.count(wDefender) == 1
                                && PlayerDataProvider.get(wDefender).getBuff(WindEyes.COUNTER_KEY) == 1,
                        "Defender wind wall condenses 1 Wind Eye for the intercepted enemy W");
            }
            if (age == 16) {
                h.assertTrue(multiArrow3.isRemoved() && WindEyes.count(multiOwner) == 1,
                        "Later interception on the same wall is still blocked without spawning a second eye");
                h.assertTrue(qualInvalidArrow.isRemoved() && WindEyes.count(qualOwner) == 0
                                && PlayerDataProvider.get(qualOwner).getBuff(WindEyes.COUNTER_KEY) == 0,
                        "Non-hero/invalid projectile never consumes the first-eye reward or lights the eye signal");
                h.assertTrue(!deathArrow2.isRemoved(),
                        "Death immediately disables wind wall interception");
                h.assertTrue(WindWallSystem.firstEnemyHit(deathEnemy,
                                deathOrigin.add(0, 1.5, -1), deathOrigin.add(0, 1.5, 5)) == null,
                        "Dead owner's wall no longer clips custom projectile paths");
                h.assertTrue(PlayerDataProvider.get(deathOwner).getBuff("fengqiang") == 0,
                        "Death cleanup clears the fengqiang buff");
                h.assertTrue(!switchArrow.isRemoved(),
                        "Role switch immediately disables wind wall interception");
                h.assertTrue(WindWallSystem.firstEnemyHit(switchEnemy,
                                switchOrigin.add(0, 1.5, -1), switchOrigin.add(0, 1.5, 5)) == null,
                        "Switched-role wall no longer clips custom projectile paths");
                h.assertTrue(PlayerDataProvider.get(switchOwner).getBuff("fengqiang") == 0,
                        "Role-switch cleanup clears the fengqiang buff");
            }
            if (age == 17) {
                h.assertTrue(qualFirstHeroArrow.isRemoved(),
                        "First enemy hero projectile after non-qualifying passes is intercepted");
                h.assertTrue(WindEyes.count(qualOwner) == 1
                                && PlayerDataProvider.get(qualOwner).getBuff(WindEyes.COUNTER_KEY) == 1,
                        "First eligible enemy hero projectile still condenses 1 Wind Eye after invalid/friendly passes");
                var eye = WindEyes.active(qualOwner).getFirst();
                h.assertTrue(Math.abs(eye.pos().x - qualOrigin.x) < 0.05
                                && Math.abs(eye.pos().z - (qualOrigin.z + 2.0)) < 0.05
                                && eye.pos().y >= qualOrigin.y - 0.01 && eye.pos().y <= qualOrigin.y + 0.5,
                        "Wind Eye condenses below the arrived intercept point: " + eye.pos());
            }
            if (age == 49) {
                h.assertTrue(slidePreExpiryArrow.isRemoved(),
                        "Wind wall intercepts one tick before its real-time deadline");
                h.assertTrue(WindEyes.count(slideOwner) == 1,
                        "Pre-expiry interception does not spawn another Wind Eye");
            }
            if (age == 50) {
                h.assertTrue(!slideAtExpiryArrow.isRemoved(),
                        "Projectile passes through at the exact expiry tick");
                h.assertTrue(PlayerDataProvider.get(slideOwner).getBuff("fengqiang") == 0,
                        "Expiry clears the fengqiang buff");
                h.assertTrue(WindWallSystem.firstEnemyHit(slideEnemy,
                                slideOrigin.add(0, 1.5, -1), slideOrigin.add(0, 1.5, 5)) == null,
                        "Expired wall stops clipping custom projectile paths");
                h.assertTrue(WindEyes.count(slideOwner) == 1
                                && PlayerDataProvider.get(slideOwner).getBuff(WindEyes.COUNTER_KEY) == 1,
                        "Normal expiry keeps the already spawned valid Wind Eye");
            }
            if (age == CLEANUP_AGE) {
                cleanup();
                System.out.println("[MYRIAD-SULAN-WALL] PASS: sliding/arrived/pre-expiry/expiry intercepts, "
                        + "same-tick single eye, friendly/graze/non-hero eligibility, enemy W defender-only eye, "
                        + "dual Sulan independent counters, death/role-switch lockdown and expiry eye retention");
            }
        } catch (Throwable failure) {
            cleanup();
            if (failure instanceof RuntimeException re) throw re;
            throw new AssertionError(failure);
        }
    }

    private void tickWall(ServerPlayer owner) {
        WindWallSystem.tick(owner, PlayerDataProvider.get(owner));
    }

    private Vec3 arena() {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(150 + (idx % 4) * 32, 80 + (idx / 4) * 16, 6));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -8; x <= 8; x++) {
            for (int z = -4; z <= 18; z++) {
                for (int y = -1; y <= 3; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    private ServerPlayer hero(Vec3 at, String role, Faction faction) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {}
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var data = PlayerDataProvider.get(p);
        data.setCharacterId(role);
        data.setLevel(1);
        data.setFaction(faction);
        PlayerDataProvider.applyChosenCharacter(p, data);
        data.setModMaxHealth(BASE_HP);
        data.setModHealthInitialized(true);
        p.setHealth(BASE_HP);
        data.setMana(700);
        p.getAttribute(ModAttributes.CRIT_CHANCE).removeModifiers();
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        p.setNoGravity(true);
        p.setPos(at);
        p.setOnGround(true);
        p.setYRot(0);
        p.setXRot(0);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        actors.add(p);
        return p;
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

    private void cleanup() {
        done = true;
        for (Entity e : extraEntities) {
            if (!e.isRemoved()) e.discard();
        }
        extraEntities.clear();
        for (ServerPlayer p : actors) {
            AbilityRuntime.clear(p);
            ActionTime.clearTarget(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (!p.isRemoved()) p.discard();
        }
        actors.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
