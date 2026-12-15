package com.myriad.game.hero.casters;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.sulan.WindCastAnimation;
import com.myriad.character.skills.sulan.WindComboBladeSkill;
import com.myriad.character.skills.sulan.WindDomainSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.character.skills.sulan.WindWalkingBladeSkill;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * Issue #240 focused checks for Wind Domain (风域归阵): opening burst + symmetric eyes,
 * real-tick 9/10/100 gating, at-most-once settlement, collapse-at-caster-position,
 * wall-clipped pull-before-burst geometry, 0..3 eye scaling and single PB refresh,
 * death/role-switch/clear disposal without collapse, projectile non-interception,
 * unified audio/phase VFX and occlusion-clipped recall trails.
 */
public final class SulanDomainChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINAL_AGE = 103;
    private static final int START_DELAY = 20;
    private static final double DIAGONAL_8 = 8.0 / Math.sqrt(2.0);
    private static final double DIAGONAL_10 = 10.0 / Math.sqrt(2.0);
    private static final String DOMAIN_BUFF = "g1_sulan_ub";
    private static final String RECAST_BUFF = "g1_sulan_ub_recast";
    private static final String OPEN_CUE = "sulan_domain_open", COLLAPSE_CUE = "sulan_domain_collapse",
            EYE_DETONATE_CUE = "sulan_eye_detonate", PB_RETURN_CUE = "sulan_passive_return";

    private record SoundSeen(String path, long tick, float volume, float pitch) {}

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final List<Entity> extraEntities = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final Map<UUID, List<SoundSeen>> sounds = new HashMap<>();
    private final Map<UUID, List<AbilityVfxPayload>> visuals = new HashMap<>();
    private int arenaIndex;
    private long castTick = -1;
    private boolean actorsCreated;
    private boolean done;

    // Scene A: exact tick 9 refusal / tick 10 acceptance / duplicate input.
    private Vec3 timingOrigin;
    private ServerPlayer timingActor, timingEnemy;
    private boolean timingAvailableAt9;
    private float timingManaBeforeRefusal, timingManaAfterRefusal;

    // Scene B: auto-collapse at tick 100, field haste/slow, HUD phase sync, phase SEAL packets.
    private Vec3 autoOrigin;
    private ServerPlayer autoActor, autoAlly, autoEnemy;

    // Scene C: caster moved 5 blocks; collapse center follows current position.
    private Vec3 moveOrigin, moveNewCenter;
    private ServerPlayer moveActor, moveEnemyNear, moveEnemyFar;

    // Scene D: four collapse geometries + far out-of-range target.
    private Vec3 geomOrigin;
    private ServerPlayer geomActor, geomPulled, geomWall, geomOuter, geomTrail, geomFar;
    private WindEyes.Eye geomPreEye;
    private float geomPulledOpen, geomWallOpen, geomOuterOpen, geomTrailOpen, geomFarOpen;
    private double geomWallStartDist;

    // Scene E: 0 / 1 / 2 / 3 eye collapses and PB single stored hit.
    private Vec3 eyes0Origin, eyes1Origin, eyes2Origin, eyes3Origin, eyes1NewCenter;
    private ServerPlayer eyes0Actor, eyes0Enemy, eyes1Actor, eyes1Enemy, eyes2Actor, eyes2Enemy,
            eyes3Actor, eyes3Enemy;
    private int eyes1FarId;
    private WindEyes.Eye eyes3PreEye, eyes3SecondPreEye;
    private float eyes3BasicLoss1, eyes3BasicLoss2;

    // Scene F: death / role switch / AbilityRuntime.clear cleanup without collapse.
    private Vec3 deathOrigin, switchOrigin, clearOrigin;
    private ServerPlayer deathActor, deathEnemy, switchActor, switchEnemy, clearActor, clearEnemy;
    private Vec3 deathEnemyPos, switchEnemyPos, clearEnemyPos;
    private float deathOpenLoss, switchOpenLoss, clearOpenLoss;

    // Scene G: projectiles pass through the domain.
    private Vec3 projOrigin;
    private ServerPlayer projActor, projEnemy;
    private Projectile projArrow;

    // Scene H: occlusion-clipped recall trails (owner full, observer only visible eye).
    private Vec3 trailOrigin, trailVisiblePos, trailHiddenPos;
    private ServerPlayer trailOwner, trailObserver;
    private WindEyes.Eye trailVisibleEye, trailHiddenEye;

    private SulanDomainChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void verify(GameTestHelper h) {
        new SulanDomainChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        try {
            h.assertTrue(WindDomainSkill.FIELD_TICKS == 100
                            && WindDomainSkill.RECAST_DELAY_TICKS == 10
                            && WindDomainSkill.REFRESH_TICKS == 4
                            && WindDomainSkill.STATUS_TICKS == 8
                            && WindDomainSkill.RADIUS == 7.0
                            && WindDomainSkill.SPAWN_EYE_OFFSET == 4.5
                            && WindDomainSkill.CONVERGE_EYE_RANGE == 14.0
                            && WindDomainSkill.CONVERGE_BURST_RADIUS == 4.5
                            && WindDomainSkill.PULL_ENEMY_RADIUS == 5.5
                            && WindDomainSkill.MAX_PULL_DISTANCE == 2.2
                            && WindDomainSkill.HASTE_RATE == 0.15f
                            && WindDomainSkill.SLOW_RATE == 0.25f,
                    "Wind Domain tuning constants match #240 contract");
            h.assertTrue(FirstGroupSkills.node("sulan", 7).hasOwnCastSound(),
                    "Wind Domain owns its staged cast audio instead of generic foley");
            h.assertTrue(WindDomainSkill.repeatScale(1) == 1.0f
                            && WindDomainSkill.repeatScale(2) == 0.65f
                            && WindDomainSkill.repeatScale(3) == 0.50f
                            && WindComboBladeSkill.MAX_STORED_HITS == 1,
                    "Repeat scaling is 100/65/50 and PB stores exactly one hit");
            setupTerrain();
            for (int tick = 1; tick <= FINAL_AGE; tick++) {
                int age = tick;
                h.runAfterDelay(START_DELAY + tick, () -> step(age));
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void setupTerrain() {
        timingOrigin = arena();
        autoOrigin = arena();
        moveOrigin = arena();
        moveNewCenter = moveOrigin.add(0, 0, 5.0);
        geomOrigin = arena();
        // One-block-high wall at z=-4: eye-level LOS passes, while the pull ray and body collide.
        buildWall(geomOrigin, -1, 1, -4, -4, 0, 0);
        eyes0Origin = arena();
        eyes1Origin = arena();
        eyes1NewCenter = eyes1Origin.add(10.0, 0, 0);
        eyes2Origin = arena();
        eyes3Origin = arena();
        deathOrigin = arena();
        switchOrigin = arena();
        clearOrigin = arena();
        projOrigin = arena();
        trailOrigin = arena();
        // Two-high wall at x=2..3, z=-5..-4 hides the +X eye from the observer but not the -X eye.
        buildWall(trailOrigin, 2, 3, -5, -4, 0, 1);
    }

    private void setupActors() {
        timingActor = hero(timingOrigin, "sulan", Faction.GUARDIAN);
        learn(timingActor, 7);
        timingEnemy = hero(timingOrigin.add(0, 0, 6.2), "shuo", Faction.DESTRUCTION);

        autoActor = hero(autoOrigin, "sulan", Faction.GUARDIAN);
        learn(autoActor, 7);
        autoAlly = hero(autoOrigin.add(2, 0, 0), "shuo", Faction.GUARDIAN);
        autoEnemy = hero(autoOrigin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);

        moveActor = hero(moveOrigin, "sulan", Faction.GUARDIAN);
        learn(moveActor, 7);
        moveEnemyNear = hero(moveNewCenter.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);
        moveEnemyFar = hero(moveOrigin.add(0, 0, -3.0), "shuo", Faction.DESTRUCTION);

        geomActor = hero(geomOrigin, "sulan", Faction.GUARDIAN);
        learn(geomActor, 7);
        geomPulled = hero(geomOrigin.add(0, 0, 5.2), "shuo", Faction.DESTRUCTION);
        geomWall = hero(geomOrigin.add(0, 0, -5.0), "shuo", Faction.DESTRUCTION);
        geomOuter = hero(geomOrigin.add(6.2, 0, 0), "shuo", Faction.DESTRUCTION);
        geomTrail = hero(geomOrigin.add(DIAGONAL_8, 0, DIAGONAL_8), "shuo", Faction.DESTRUCTION);
        geomFar = hero(geomOrigin.add(-7.5, 0, 0), "shuo", Faction.DESTRUCTION);
        geomPreEye = WindEyes.spawnAt(geomActor, geomOrigin.add(DIAGONAL_10, 0, DIAGONAL_10));
        h.assertTrue(geomPreEye != null, "Geometry recall-trail eye fixture spawns at 10.0 blocks behind the 8.0b target");

        eyes0Actor = hero(eyes0Origin, "sulan", Faction.GUARDIAN);
        learn(eyes0Actor, 7);
        eyes0Enemy = hero(eyes0Origin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);

        eyes1Actor = hero(eyes1Origin, "sulan", Faction.GUARDIAN);
        learn(eyes1Actor, 7);
        eyes1Enemy = hero(eyes1NewCenter.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);

        eyes2Actor = hero(eyes2Origin, "sulan", Faction.GUARDIAN);
        learn(eyes2Actor, 7);
        eyes2Enemy = hero(eyes2Origin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);

        eyes3Actor = hero(eyes3Origin, "sulan", Faction.GUARDIAN);
        learn(eyes3Actor, 1, 7);
        eyes3PreEye = WindEyes.spawnAt(eyes3Actor, eyes3Origin.add(0, 0, 8.0));
        eyes3SecondPreEye = WindEyes.spawnAt(eyes3Actor, eyes3Origin.add(0, 0, 10.0));
        h.assertTrue(eyes3PreEye != null && eyes3SecondPreEye != null,
                "Three-eye fixture pre-existing eyes spawn");
        eyes3Enemy = hero(eyes3Origin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);

        deathActor = hero(deathOrigin, "sulan", Faction.GUARDIAN);
        learn(deathActor, 7);
        deathEnemy = hero(deathOrigin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);

        switchActor = hero(switchOrigin, "sulan", Faction.GUARDIAN);
        learn(switchActor, 7);
        switchEnemy = hero(switchOrigin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);

        clearActor = hero(clearOrigin, "sulan", Faction.GUARDIAN);
        learn(clearActor, 7);
        clearEnemy = hero(clearOrigin.add(0, 0, 3.0), "shuo", Faction.DESTRUCTION);

        projActor = hero(projOrigin, "sulan", Faction.GUARDIAN);
        learn(projActor, 7);
        projEnemy = hero(projOrigin.add(0, 0, 10.0), "shuo", Faction.DESTRUCTION);

        trailOwner = hero(trailOrigin, "sulan", Faction.GUARDIAN);
        learn(trailOwner, 7);
        trailObserver = hero(trailOrigin.add(0, 0, -10.0), "shuo", Faction.DESTRUCTION);

        for (ServerPlayer p : actors) {
            h.assertTrue(h.getLevel().getPlayerByUUID(p.getUUID()) != null,
                    "Fixture player is registered in the test level");
        }
        h.assertTrue(h.getLevel().getEntitiesOfClass(ServerPlayer.class,
                        new net.minecraft.world.phys.AABB(timingOrigin, timingOrigin).inflate(7, 2, 7))
                        .contains(timingEnemy),
                "Fixture players are queryable in the spatial entity lookup");
    }

    // ------------------------------------------------------------------ tick driver

    private void step(int age) {
        if (done) return;
        try {
            actionsBefore(age);
            for (ServerPlayer p : new ArrayList<>(actors)) {
                if (AbilityRuntime.moving(p)) {
                    p.move(MoverType.SELF, p.getDeltaMovement());
                    p.setOnGround(true);
                }
                AbilityRuntime.tick(p);
            }
            checksAfter(age);
            if (age == FINAL_AGE) {
                System.out.println("[MYRIAD-SULAN-DOMAIN] PASS: tick 9/10/100 gating, single settlement, "
                        + "moved collapse center, pull-before-burst wall geometry, 0..3 eye scaling/PB single hit, "
                        + "death/switch/clear disposal, projectile pass-through, occlusion-clipped trails, unified audio/phases");
                cleanup();
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private void actionsBefore(int age) {
        if (age == 1) {
            if (!actorsCreated) {
                setupActors();
                actorsCreated = true;
            }
            castTick = h.getLevel().getGameTime();
            castDomain(timingActor);
            castDomain(autoActor);
            castDomain(moveActor);
            castDomain(geomActor);
            castDomain(eyes0Actor);
            castDomain(eyes1Actor);
            castDomain(eyes2Actor);
            castDomain(eyes3Actor);
            castDomain(deathActor);
            castDomain(switchActor);
            castDomain(clearActor);
            castDomain(projActor);
            castDomain(trailOwner);
        }
        if (age == 2) {
            WindEyes.clear(eyes0Actor);
            eyes1Actor.setPos(eyes1NewCenter);
            eyes1Actor.setOnGround(true);
            PlayerDataProvider.get(eyes3Actor).setCooldown(WindComboBladeSkill.W_SKILL_ID, 60);
            projArrow = spawnArrow(projEnemy, projOrigin.add(0, 1.2, 6.0));
            projArrow.setDeltaMovement(0, 0, -0.4);
        }
        if (age >= 2 && age <= 11) {
            WindWallSystem.tick(projActor, PlayerDataProvider.get(projActor));
        }
        if (age == 5) {
            moveActor.setPos(moveNewCenter);
            moveActor.setOnGround(true);
            deathActor.setHealth(0);
            PlayerDataProvider.get(switchActor).setCharacterId("yingxiao");
            AbilityRuntime.clear(clearActor);
        }
        if (age == 10) {
            // gameTime = castTick + 9: recast must be refused at real tick 9.
            var domain = FirstGroupSkills.node("sulan", 7);
            timingAvailableAt9 = domain.recastAvailable(AbilityRuntime.context(timingActor, domain));
            timingManaBeforeRefusal = PlayerDataProvider.get(timingActor).getMana();
            SkillSystem.cast(timingActor, CharacterType.SLOT_R);
            timingManaAfterRefusal = PlayerDataProvider.get(timingActor).getMana();
        }
        if (age == 11) {
            // gameTime = castTick + 10: real tick 10 accepts recast; duplicate packet same tick settles once.
            SkillSystem.cast(timingActor, CharacterType.SLOT_R);
            SkillSystem.cast(timingActor, CharacterType.SLOT_R);
            SkillSystem.cast(moveActor, CharacterType.SLOT_R);
            SkillSystem.cast(geomActor, CharacterType.SLOT_R);
            SkillSystem.cast(eyes0Actor, CharacterType.SLOT_R);
            SkillSystem.cast(eyes1Actor, CharacterType.SLOT_R);
            SkillSystem.cast(eyes2Actor, CharacterType.SLOT_R);
            SkillSystem.cast(eyes3Actor, CharacterType.SLOT_R);
            SkillSystem.cast(projActor, CharacterType.SLOT_R);
            SkillSystem.cast(trailOwner, CharacterType.SLOT_R);
        }
        if (age == 12) {
            // Late duplicate after manual collapse stays rejected.
            SkillSystem.cast(timingActor, CharacterType.SLOT_R);
            eyes3BasicLoss1 = basic(eyes3Actor, eyes3Enemy);
        }
        if (age == 13) {
            eyes3BasicLoss2 = basic(eyes3Actor, eyes3Enemy);
        }
        if (age == 101) {
            // gameTime = castTick + 100: auto-collapse tick; same-tick recast packet must not double settle.
            SkillSystem.cast(autoActor, CharacterType.SLOT_R);
        }
        if (age == 102) {
            SkillSystem.cast(autoActor, CharacterType.SLOT_R);
        }
    }

    private void castDomain(ServerPlayer actor) {
        PlayerData data = PlayerDataProvider.get(actor);
        float before = data.getMana();
        SkillSystem.cast(actor, CharacterType.SLOT_R);
        h.assertTrue(data.getMana() < before, "Domain cast spends mana");
        near(data.getMana(), 540.0, 0.05, "Rank-1 Wind Domain spends 160 mana");
    }

    // ------------------------------------------------------------------ assertions

    private void checksAfter(int age) {
        if (age == 1) openingChecks();
        if (age == 2) fieldChecks();
        if (age == 5) cleanupChecks();
        if (age == 10) tick9Checks();
        if (age == 11) tick10Checks();
        if (age == 12) postBasic1Checks();
        if (age == 13) postBasic2Checks();
        if (age == 80) warningPhaseChecks();
        if (age == 81) warningPhaseActiveChecks();
        if (age == 100) preAutoChecks();
        if (age == 101) autoCollapseChecks();
        if (age == 102) autoDuplicateChecks();
        if (age >= 3 && age <= 12) projectileTickChecks(age);
    }

    private void openingChecks() {
        h.assertTrue(castTick > 0 && h.getLevel().getGameTime() == castTick,
                "All domains open on the same captured real tick");
        for (ServerPlayer p : actors) {
            if ("sulan".equals(PlayerDataProvider.get(p).getCharacterId())) {
                near(PlayerDataProvider.get(p).getMana(), 540.0, 0.05, "Domain cast mana after open");
            }
        }
        // Scene A: opening burst only; eyes spawn.
        near(BASE_HP - timingEnemy.getHealth(), 75.0, 0.05, "Opening burst deals 75 to 6.2b target");
        h.assertTrue(WindEyes.count(timingActor) == 2
                        && PlayerDataProvider.get(timingActor).getBuff(WindEyes.COUNTER_KEY) == 2,
                "Opening spawns 2 Wind Eyes and syncs counter");
        h.assertTrue(PlayerDataProvider.get(timingActor).getBuff(DOMAIN_BUFF) == WindDomainSkill.FIELD_TICKS
                        && PlayerDataProvider.get(timingActor).getBuff(RECAST_BUFF) == 0,
                "Opening sets 100-tick domain buff without premature recast buff");
        assertSound(timingActor, OPEN_CUE, 1, 0.78f, 1.0f, "Opening domain_open cue");
        assertSound(timingActor, COLLAPSE_CUE, 0, 0, 0, "No collapse cue on open");
        h.assertTrue(castCue(timingActor, 0, castTick), "Opening emits outward stage-0 cast motion cue");
        h.assertTrue(sealPhase(timingActor, 0, castTick, 6).size() == 1,
                "Opening emits stage-0 following SEAL (life 6) anchored to caster");

        // Scene B: opening burst, symmetric eyes, ally not damaged.
        near(BASE_HP - autoEnemy.getHealth(), 75.0, 0.05, "Auto stage opening burst");
        h.assertTrue(autoAlly.getHealth() == BASE_HP, "Opening burst never damages same-faction ally");
        var autoEyes = WindEyes.active(autoActor);
        h.assertTrue(autoEyes.size() == 2, "Auto stage spawns exactly 2 domain eyes");
        if (autoEyes.size() == 2) {
            WindEyes.Eye e1 = autoEyes.get(0), e2 = autoEyes.get(1);
            double dx1 = e1.pos().x - autoOrigin.x, dx2 = e2.pos().x - autoOrigin.x;
            double dz1 = e1.pos().z - autoOrigin.z, dz2 = e2.pos().z - autoOrigin.z;
            h.assertTrue(Math.abs(Math.abs(dx1) - WindDomainSkill.SPAWN_EYE_OFFSET) < 0.25
                            && Math.abs(Math.abs(dx2) - WindDomainSkill.SPAWN_EYE_OFFSET) < 0.25
                            && dx1 * dx2 < 0 && Math.abs(dz1) < 0.25 && Math.abs(dz2) < 0.25,
                    "Two Wind Eyes spawn symmetric left/right at ~4.5 blocks: " + autoEyes);
        }
        h.assertTrue(sealPhase(autoActor, 0, castTick, 6).size() == 1,
                "Auto stage stage-0 SEAL opened at cast tick");

        // Scene C: movement stage opening geometry.
        near(BASE_HP - moveEnemyNear.getHealth(), 0.0, 0.01, "Near-new-center target outside 7b opening burst");
        near(BASE_HP - moveEnemyFar.getHealth(), 75.0, 0.05, "Far target inside 7b opening burst");

        // Scene D: five-target opening geometry.
        geomPulledOpen = BASE_HP - geomPulled.getHealth();
        geomWallOpen = BASE_HP - geomWall.getHealth();
        geomOuterOpen = BASE_HP - geomOuter.getHealth();
        geomTrailOpen = BASE_HP - geomTrail.getHealth();
        geomFarOpen = BASE_HP - geomFar.getHealth();
        near(geomPulledOpen, 75.0, 0.05, "Geometry 5.2b target takes opening burst");
        near(geomWallOpen, 75.0, 0.05, "Geometry 5.0b wall-clipped target takes opening burst (LOS over 1-high wall)");
        near(geomOuterOpen, 75.0, 0.05, "Geometry 6.2b outer target takes opening burst");
        near(geomTrailOpen, 0.0, 0.01, "Geometry 8.0b recall-trail target outside opening burst");
        near(geomFarOpen, 0.0, 0.01, "Geometry 7.5b far target outside opening burst");
        geomWallStartDist = geomWall.position().distanceTo(geomOrigin);
        near(geomWallStartDist, 5.0, 0.05, "Wall-blocked target starts at 5.0 blocks");
        h.assertTrue(WindEyes.count(geomActor) == 3
                        && PlayerDataProvider.get(geomActor).getBuff(WindEyes.COUNTER_KEY) == 3,
                "Pre-existing eye + 2 opening eyes obey 3-eye cap: " + WindEyes.count(geomActor));

        // Scene E: 0..3 eye fixtures.
        near(BASE_HP - eyes0Enemy.getHealth(), 75.0, 0.05, "0-eye stage opening damage");
        near(BASE_HP - eyes1Enemy.getHealth(), 0.0, 0.01, "1-eye stage target at moved-new-center distance >7");
        near(BASE_HP - eyes2Enemy.getHealth(), 75.0, 0.05, "2-eye stage opening damage");
        near(BASE_HP - eyes3Enemy.getHealth(), 75.0, 0.05, "3-eye stage opening damage");
        h.assertTrue(WindEyes.count(eyes0Actor) == 2
                        && WindEyes.count(eyes1Actor) == 2
                        && WindEyes.count(eyes2Actor) == 2
                        && WindEyes.count(eyes3Actor) == 3,
                "Opening eye counts are 2/2/2/3 (3-eye fixture keeps cap after eviction)");
        var eyes3Active = WindEyes.active(eyes3Actor);
        h.assertTrue(eyes3Active.size() == 3
                        && PlayerDataProvider.get(eyes3Actor).getBuff(WindEyes.COUNTER_KEY) == 3
                        && eyes3Active.stream().anyMatch(e -> e.id() == eyes3SecondPreEye.id())
                        && eyes3Active.stream().noneMatch(e -> e.id() == eyes3PreEye.id()),
                "Opening eyes obey 3-eye FIFO cap and keep the newest pre-existing eye: " + eyes3Active);
        h.assertTrue(WindEyes.lastRemovalReason(eyes3Actor) == WindEyes.RemovalReason.EVICTED
                        && WindEyes.lastRemovedId(eyes3Actor) == eyes3PreEye.id(),
                "Opening domain evicts the oldest pre-existing eye with EVICTED reason");
        h.assertTrue(PlayerDataProvider.get(eyes3Actor).getBuff(WindComboBladeSkill.READY_BUFF) == 0
                        && PlayerDataProvider.get(eyes3Actor).getBuff(WindWalkingBladeSkill.READY_BUFF) == 0,
                "No PB state before any eye detonation");
        var e1Eyes = WindEyes.active(eyes1Actor);
        WindEyes.Eye farEye = e1Eyes.stream().min(java.util.Comparator.comparingDouble(e -> e.pos().x)).orElse(null);
        h.assertTrue(farEye != null, "1-eye stage has a fixture eye to identify as out-of-range");
        if (farEye != null) eyes1FarId = farEye.id();

        // Scene F: cleanup baselines.
        deathOpenLoss = BASE_HP - deathEnemy.getHealth();
        switchOpenLoss = BASE_HP - switchEnemy.getHealth();
        clearOpenLoss = BASE_HP - clearEnemy.getHealth();
        near(deathOpenLoss, 75.0, 0.05, "Death stage opening damage");
        near(switchOpenLoss, 75.0, 0.05, "Switch stage opening damage");
        near(clearOpenLoss, 75.0, 0.05, "Clear stage opening damage");
        deathEnemyPos = deathEnemy.position();
        switchEnemyPos = switchEnemy.position();
        clearEnemyPos = clearEnemy.position();

        // Scene G/H: projectile and trail fixtures.
        near(BASE_HP - projEnemy.getHealth(), 0.0, 0.01, "Projectile stage enemy outside 7b opening burst");
        h.assertTrue(WindEyes.count(projActor) == 2, "Projectile stage domain opens with 2 eyes");
        near(BASE_HP - trailObserver.getHealth(), 0.0, 0.01, "Trail observer outside 7b opening burst");
        h.assertTrue(WindEyes.count(trailOwner) == 2, "Trail stage opens with 2 eyes");
        for (WindEyes.Eye eye : WindEyes.active(trailOwner)) {
            double dx = eye.pos().x - trailOrigin.x;
            h.assertTrue(Math.abs(Math.abs(dx) - WindDomainSkill.SPAWN_EYE_OFFSET) < 0.25,
                    "Trail stage eye sits at symmetric offset: " + eye.pos());
            if (dx < 0) {
                trailVisibleEye = eye;
                trailVisiblePos = eye.pos();
            } else {
                trailHiddenEye = eye;
                trailHiddenPos = eye.pos();
            }
        }
        h.assertTrue(trailVisibleEye != null && trailHiddenEye != null, "Trail stage has left and right eyes");
        h.assertTrue(castCue(projActor, 0, castTick), "Projectile stage opening emits stage-0 cast cue");
        h.assertTrue(castCue(trailOwner, 0, castTick), "Trail stage opening emits stage-0 cast cue");
    }

    private void fieldChecks() {
        h.assertTrue(WindEyes.count(eyes0Actor) == 0, "0-eye stage cleared its two opening eyes before collapse");
        h.assertTrue(PlayerDataProvider.get(eyes0Actor).getBuff(DOMAIN_BUFF) == WindDomainSkill.FIELD_TICKS,
                "Clearing eyes does not cancel the following domain");
        near(eyes1Actor.position().x, eyes1NewCenter.x, 0.01, "1-eye stage caster moved 10 blocks along +X");
        near(speedRatio(autoAlly), 1.15, 0.02, "Following domain grants allies +15% movement speed");
        near(speedRatio(autoActor), 1.15, 0.02, "Self counts as ally for +15% haste");
        near(speedRatio(autoEnemy), 0.75, 0.02, "Following domain slows enemies by 25%");
        near(speedRatio(geomOuter), 0.75, 0.02, "6.2b outer-ring enemy is slowed by the 7b field");
        near(speedRatio(geomFar), 1.0, 0.02, "7.5b enemy outside 7b field is not slowed");
        near(speedRatio(geomTrail), 1.0, 0.02, "8.0b recall-trail enemy is outside the 7b field");
        near(speedRatio(geomWall), 0.75, 0.02, "Wall-clipped target inside the field is slowed");
        h.assertTrue(PlayerDataProvider.get(timingActor).getBuff(RECAST_BUFF) == 0
                        && PlayerDataProvider.get(autoActor).getBuff(RECAST_BUFF) == 0,
                "Recast HUD buff stays absent before real tick 10");
    }

    private void cleanupChecks() {
        near(moveActor.position().distanceTo(moveNewCenter), 0.0, 0.01, "Moved caster arrived at 5b-away center");
        near(speedRatio(autoAlly), 1.15, 0.02, "Field refresh at age 4 keeps ally haste");
        near(speedRatio(autoEnemy), 0.75, 0.02, "Field refresh at age 4 keeps enemy slow");
        near(speedRatio(geomOuter), 0.75, 0.02, "Geometry outer target still slowed after age-4 refresh");
        near(speedRatio(geomFar), 1.0, 0.02, "Geometry 7.5b target remains unslowed after refresh");

        assertDisposed(deathActor, deathEnemy, deathOpenLoss, deathEnemyPos, "death");
        assertDisposed(switchActor, switchEnemy, switchOpenLoss, switchEnemyPos, "role switch");
        assertDisposed(clearActor, clearEnemy, clearOpenLoss, clearEnemyPos, "AbilityRuntime.clear");
        h.assertTrue(!deathActor.isAlive(), "Death fixture actor is dead");
        h.assertTrue("yingxiao".equals(PlayerDataProvider.get(switchActor).getCharacterId()),
                "Role-switch fixture changed role");
    }

    private void assertDisposed(ServerPlayer actor, ServerPlayer enemy, float openLoss, Vec3 openPos, String label) {
        PlayerData data = PlayerDataProvider.get(actor);
        h.assertTrue(WindEyes.count(actor) == 0 && data.getBuff(WindEyes.COUNTER_KEY) == 0,
                label + " clears active Wind Eyes without collapse");
        h.assertTrue(data.getBuff(DOMAIN_BUFF) == 0 && data.getBuff(RECAST_BUFF) == 0,
                label + " clears domain and recast HUD buffs immediately");
        near(BASE_HP - enemy.getHealth(), openLoss, 0.05, label + " never deals collapse burst damage");
        h.assertTrue(enemy.position().distanceTo(openPos) < 0.05,
                label + " never pulls enemies on disposal");
        assertSound(actor, COLLAPSE_CUE, 0, 0, 0, label + " plays no domain_collapse cue");
        assertSound(actor, EYE_DETONATE_CUE, 0, 0, 0, label + " plays no eye_detonate cue");
        h.assertTrue(hasSkillCancel(actor), label + " emits skill-scoped CANCEL for variant 7");
        h.assertTrue(!hasCastStage(actor, 1),
                label + " emits no inward collapse motion cue");
    }

    private void tick9Checks() {
        h.assertTrue(h.getLevel().getGameTime() - castTick == 9,
                "Delay age 10 corresponds to real tick 9 after open: elapsed="
                        + (h.getLevel().getGameTime() - castTick));
        h.assertTrue(!timingAvailableAt9, "Recast is unavailable at exact real tick 9");
        h.assertTrue(WindEyes.count(timingActor) == 2,
                "Tick-9 recast refusal keeps both domain eyes active");
        h.assertTrue(PlayerDataProvider.get(timingActor).getBuff(DOMAIN_BUFF) == WindDomainSkill.FIELD_TICKS,
                "Tick-9 recast refusal keeps domain buff active");
        near(BASE_HP - timingEnemy.getHealth(), 75.0, 0.05, "Tick-9 refusal deals no extra damage");
        near(timingEnemy.position().distanceTo(timingOrigin), 6.2, 0.05, "Tick-9 refusal does not pull");
        assertSound(timingActor, COLLAPSE_CUE, 0, 0, 0, "Tick-9 refusal plays no collapse cue");
    }

    private void tick10Checks() {
        h.assertTrue(h.getLevel().getGameTime() - castTick == 10,
                "Delay age 11 corresponds to real tick 10 after open: elapsed="
                        + (h.getLevel().getGameTime() - castTick));
        near(timingManaAfterRefusal, timingManaBeforeRefusal, 0.001,
                "Refused tick-9 recast spends no mana");
        // Scene A: manual recast accepted at tick 10; duplicate same-tick input settles once.
        h.assertTrue(WindEyes.count(timingActor) == 0,
                "Tick-10 manual recast detonates both domain eyes");
        h.assertTrue(PlayerDataProvider.get(timingActor).getBuff(DOMAIN_BUFF) == 0
                        && PlayerDataProvider.get(timingActor).getBuff(RECAST_BUFF) == 0,
                "Tick-10 collapse clears both HUD buffs");
        near(BASE_HP - timingEnemy.getHealth(), 75.0, 0.05,
                "Tick-10 collapse with 6.2b enemy outside 4.5b burst deals opening damage only");
        near(timingEnemy.position().distanceTo(timingOrigin), 6.2, 0.05,
                "6.2b enemy outside 5.5b pull radius is not pulled");
        assertSound(timingActor, COLLAPSE_CUE, 1, 0.95f, 1.0f, "Single unified domain_collapse cue");
        assertSound(timingActor, EYE_DETONATE_CUE, 0, 0, 0, "No duplicate eye_detonate stacked on collapse");
        h.assertTrue(castCue(timingActor, 1, castTick + 10),
                "Collapse emits inward stage-1 cast motion cue at collapse tick");

        // Scene B: auto-collapse stage still active with recast HUD synced and stage-1 SEAL.
        h.assertTrue(PlayerDataProvider.get(autoActor).getBuff(DOMAIN_BUFF) == WindDomainSkill.FIELD_TICKS,
                "Auto stage domain stays active at tick 10");
        h.assertTrue(PlayerDataProvider.get(autoActor).getBuff(RECAST_BUFF) == 90,
                "Age 10 syncs g1_sulan_ub_recast to 90: "
                        + PlayerDataProvider.get(autoActor).getBuff(RECAST_BUFF));
        h.assertTrue(sealPhase(autoActor, 1, castTick + 10, 6).size() == 1,
                "Age 10 emits stage-1 following SEAL anchored to caster");
        near(BASE_HP - autoEnemy.getHealth(), 75.0, 0.05, "Auto stage enemy untouched before tick 100");
        h.assertTrue(WindEyes.count(autoActor) == 2, "Auto stage keeps 2 eyes until tick 100");
        assertSound(autoActor, COLLAPSE_CUE, 0, 0, 0, "Auto stage has not collapsed at tick 10");

        // Scene C: collapse center follows moved caster (new position, not open origin).
        double nearDist = horizontalDistance(moveEnemyNear.position(), moveNewCenter);
        double farDist = horizontalDistance(moveEnemyFar.position(), moveNewCenter);
        near(BASE_HP - moveEnemyNear.getHealth(), 90.75, 0.15,
                "Moved-center target 8b from open origin takes 2-eye burst (90.75) at new center");
        near(BASE_HP - moveEnemyFar.getHealth(), 75.0, 0.05,
                "Old-center target takes opening only: new collapse center does not reach it");
        h.assertTrue(nearDist > 0.5 && nearDist < 1.2,
                "Moved-center target pulled 2.2b inward to ~0.8b: " + nearDist);
        near(farDist, 8.0, 0.15, "Old-center target stays 8b from new collapse center");
        h.assertTrue(WindEyes.count(moveActor) == 0, "Moved caster recalls both eyes within 14b of new center");
        h.assertTrue(sealFrom(moveActor, castTick + 10, 4.5, moveNewCenter) != null,
                "Collapse SEAL is emitted at the moved caster position");
        assertSound(moveActor, COLLAPSE_CUE, 1, 0.95f, 1.0f, "Moved collapse unified cue");

        // Scene D: pull first, then post-pull burst geometry.
        double pulledDist = horizontalDistance(geomPulled.position(), geomOrigin);
        double wallDist = horizontalDistance(geomWall.position(), geomOrigin);
        double outerDist = horizontalDistance(geomOuter.position(), geomOrigin);
        double trailDist = horizontalDistance(geomTrail.position(), geomOrigin);
        near(BASE_HP - geomPulled.getHealth(), 75.0 + 55.0 * (1.0 + 0.65 + 0.50), 0.15,
                "5.2b target pulled into 4.5b then hit by all 3 eyes (75+118.25)");
        h.assertTrue(pulledDist > 2.6 && pulledDist < 3.3,
                "5.2b target pulled 2.2b inward to ~3.0b before burst: " + pulledDist);
        near(BASE_HP - geomWall.getHealth(), 75.0, 0.05,
                "Wall-blocked 5.0b target takes zero burst damage");
        h.assertTrue(wallDist > 4.5 && wallDist <= 5.0 + 1.0E-6,
                "Wall stops pull before target enters 4.5b burst: " + wallDist);
        h.assertTrue(geomWallStartDist - wallDist <= 0.35,
                "Wall clips pull to at most ~0.3b: moved=" + (geomWallStartDist - wallDist));
        near(BASE_HP - geomOuter.getHealth(), 75.0, 0.05, "6.2b outer-ring target takes zero burst damage");
        near(outerDist, 6.2, 0.05, "6.2b outer-ring target is not pulled");
        near(BASE_HP - geomTrail.getHealth(), 0.0, 0.01,
                "8.0b target on an eye recall trail takes zero path damage");
        near(trailDist, 8.0, 0.05, "8.0b recall-trail target is not pulled");
        near(BASE_HP - geomFar.getHealth(), 0.0, 0.01, "7.5b far target takes zero damage");
        h.assertTrue(WindEyes.count(geomActor) == 0, "All 3 eyes within 14b detonated");
        assertSound(geomActor, COLLAPSE_CUE, 1, 0.95f, 1.0f, "Geometry stage unified collapse cue");

        // Scene E: 0 / 1 / 2 / 3 eye comparison.
        double e0Dist = horizontalDistance(eyes0Enemy.position(), eyes0Origin);
        h.assertTrue(e0Dist > 0.5 && e0Dist < 1.2,
                "0-eye collapse still pulls 3.0b enemy inward to ~0.8b: " + e0Dist);
        near(BASE_HP - eyes0Enemy.getHealth(), 75.0, 0.05, "0-eye collapse deals zero burst damage");
        h.assertTrue(PlayerDataProvider.get(eyes0Actor).getBuff(WindComboBladeSkill.READY_BUFF) == 0
                        && PlayerDataProvider.get(eyes0Actor).getBuff("sulan_passive_ready") == 0,
                "0-eye collapse never triggers PB");
        var zeroBursts = ownVisuals(eyes0Actor, AbilityVfxGeometry.BURST, 360f, castTick + 10);
        h.assertTrue(zeroBursts.size() == 1 && Math.abs(zeroBursts.getFirst().radius() - 4.5f) < 0.01f,
                "0-eye collapse emits BURST radius 4.5 at angle 360: " + zeroBursts);
        assertSound(eyes0Actor, COLLAPSE_CUE, 1, 0.95f, 1.0f, "0-eye collapse still plays unified cue");

        double e1Dist = horizontalDistance(eyes1Enemy.position(), eyes1NewCenter);
        near(BASE_HP - eyes1Enemy.getHealth(), 55.0, 0.15, "1-eye collapse deals 100% (55) burst damage");
        h.assertTrue(e1Dist > 0.5 && e1Dist < 1.2, "1-eye stage target pulled inward: " + e1Dist);
        var remaining = WindEyes.active(eyes1Actor);
        h.assertTrue(remaining.size() == 1 && remaining.getFirst().id() == eyes1FarId,
                "1-eye collapse recalls only the eye within 14b; far eye at 14.5b remains");

        double e2Dist = horizontalDistance(eyes2Enemy.position(), eyes2Origin);
        near(BASE_HP - eyes2Enemy.getHealth(), 75.0 + 55.0 * 1.65, 0.15,
                "2-eye collapse deals 100%+65% (90.75) burst damage");
        h.assertTrue(e2Dist > 0.5 && e2Dist < 1.2, "2-eye stage target pulled inward: " + e2Dist);
        h.assertTrue(WindEyes.count(eyes2Actor) == 0, "2-eye stage detonates both eyes");

        double e3Dist = horizontalDistance(eyes3Enemy.position(), eyes3Origin);
        near(BASE_HP - eyes3Enemy.getHealth(), 75.0 + 55.0 * 2.15, 0.15,
                "3-eye collapse deals 100%+65%+50% (118.25) burst damage");
        h.assertTrue(e3Dist > 0.5 && e3Dist < 1.2, "3-eye stage target pulled inward: " + e3Dist);
        h.assertTrue(WindEyes.count(eyes3Actor) == 0, "3-eye stage detonates all three eyes");
        var eyes3Data = PlayerDataProvider.get(eyes3Actor);
        h.assertTrue(eyes3Data.getBuff("sulan_passive_ready") == 1
                        && eyes3Data.getBuff(WindComboBladeSkill.READY_BUFF) == WindComboBladeSkill.READY_TICKS
                        && eyes3Data.getBuff(WindComboBladeSkill.LEGACY_BUFF) == WindComboBladeSkill.READY_TICKS,
                "3 same-tick eye detonations refresh one 60-tick PB window");
        near(speedRatio(eyes3Actor), 1.15 * 1.15, 0.03,
                "Single PB +15% haste stacks once on the residual +15% domain field haste");
        h.assertTrue(pbHasteModifiers(eyes3Actor) == 1,
                "PB haste modifier is single source, not stacked per eye");
        var pbSkill = FirstGroupSkills.node("sulan", 1);
        long pbUntil = AbilityRuntime.context(eyes3Actor, pbSkill).memory().until;
        h.assertTrue(pbUntil - h.getLevel().getGameTime() == WindComboBladeSkill.READY_TICKS,
                "PB window stores one single-hit refresh (60t): " + (pbUntil - h.getLevel().getGameTime()));
        h.assertTrue(eyes3Data.getCooldown(WindComboBladeSkill.W_SKILL_ID) == 60,
                "W cooldown seeded at 60 before PB basic hit");
        assertSound(eyes3Actor, COLLAPSE_CUE, 1, 0.95f, 1.0f, "3-eye collapse unified cue");

        // Scene G: projectile survives the collapse tick too.
        h.assertTrue(projArrow != null && !projArrow.isRemoved() && projArrow.isAlive(),
                "Enemy projectile survives domain collapse without interception");

        // Scene H: occlusion-clipped recall trails.
        var ownerTrails = trailPackets(trailOwner, trailOwner.getId());
        var observerTrails = trailPackets(trailObserver, trailOwner.getId());
        h.assertTrue(ownerBeams(ownerTrails).size() == 2 && ownerTrails.stream()
                        .filter(v -> v.kind() == AbilityVfxGeometry.TRAIL).count() == 2,
                "Owner receives full recall BEAM+TRAIL for both eyes with angle 272: " + ownerTrails.size());
        var observerBeams = observerBeams(observerTrails);
        var observerTrailBits = observerTrails.stream()
                .filter(v -> v.kind() == AbilityVfxGeometry.TRAIL).toList();
        h.assertTrue(observerBeams.size() == 1 && observerTrailBits.size() == 1,
                "Observer receives recall trail only for the visible eye: " + observerTrails);
        if (!observerBeams.isEmpty() && trailVisiblePos != null && trailHiddenPos != null) {
            Vec3 from = observerBeams.getFirst().from();
            h.assertTrue(from.distanceTo(trailVisiblePos.add(0, .65, 0)) < 0.5,
                    "Observer recall trail originates at the visible eye: " + from);
            h.assertTrue(from.distanceTo(trailHiddenPos.add(0, .65, 0)) > 2.0,
                    "Observer recall trail never leaks the hidden eye position: " + from);
        }
        assertSound(trailOwner, COLLAPSE_CUE, 1, 0.95f, 1.0f, "Trail stage unified collapse cue");
    }

    private void postBasic1Checks() {
        var data = PlayerDataProvider.get(eyes3Actor);
        h.assertTrue(eyes3BasicLoss1 > 0,
                "Empowered basic hit lands damage before checking refund: " + eyes3BasicLoss1);
        h.assertTrue(data.getCooldown(WindComboBladeSkill.W_SKILL_ID) == 30,
                "Single stored PB hit shortens W cooldown 60 -> 30 exactly once: "
                        + data.getCooldown(WindComboBladeSkill.W_SKILL_ID));
        h.assertTrue(data.getBuff("sulan_passive_ready") == 0
                        && data.getBuff(WindComboBladeSkill.READY_BUFF) == 0
                        && data.getBuff(WindComboBladeSkill.LEGACY_BUFF) == 0,
                "First effective basic hit consumes the single PB window");
        assertSound(eyes3Actor, PB_RETURN_CUE, 1, 0.52f, 1.0f, "Single PB return cue");
        h.assertTrue(eyes3DataHasNoBonus(eyes3Actor), "PB empowered state is fully cleared after hit");
        assertSound(timingActor, COLLAPSE_CUE, 1, 0.95f, 1.0f,
                "Late duplicate recast after collapse stays settled");
        near(BASE_HP - timingEnemy.getHealth(), 75.0, 0.05, "Late duplicate recast deals no damage");
        h.assertTrue(WindEyes.count(timingActor) == 0, "Late duplicate recast leaves no eyes");
    }

    private void postBasic2Checks() {
        var data = PlayerDataProvider.get(eyes3Actor);
        h.assertTrue(data.getCooldown(WindComboBladeSkill.W_SKILL_ID) == 30,
                "Second basic hit gets no stacked PB refund: " + data.getCooldown(WindComboBladeSkill.W_SKILL_ID));
        assertSound(eyes3Actor, PB_RETURN_CUE, 1, 0.52f, 1.0f,
                "Second basic hit plays no second PB return cue");
        h.assertTrue(eyes3BasicLoss2 >= 0, "Second basic hit resolved: " + eyes3BasicLoss2);
    }

    private void warningPhaseChecks() {
        h.assertTrue(h.getLevel().getGameTime() - castTick == 79,
                "Delay age 80 is real tick 79 after open");
        h.assertTrue(PlayerDataProvider.get(autoActor).getBuff(RECAST_BUFF) == 90,
                "Before real tick 80 recast HUD still reports collapsible window");
        h.assertTrue(sealPhase(autoActor, 2, -1, 6).isEmpty(),
                "Stage-2 following SEAL is not emitted before age 80");
        h.assertTrue(WindEyes.count(autoActor) == 2,
                "Auto stage eyes remain at real tick 79");
        near(BASE_HP - autoEnemy.getHealth(), 75.0, 0.05, "Auto stage enemy untouched at real tick 79");
    }

    private void warningPhaseActiveChecks() {
        h.assertTrue(h.getLevel().getGameTime() - castTick == 80,
                "Delay age 81 is real tick 80 after open");
        h.assertTrue(PlayerDataProvider.get(autoActor).getBuff(RECAST_BUFF) == 20,
                "Age 80 syncs recast HUD to final 20 ticks: "
                        + PlayerDataProvider.get(autoActor).getBuff(RECAST_BUFF));
        h.assertTrue(sealPhase(autoActor, 2, castTick + 80, 6).size() == 1,
                "Age 80 emits stage-2 following SEAL anchored to caster");
        var phaseSeals = new ArrayList<AbilityVfxPayload>();
        for (AbilityVfxPayload v : ownVisuals(autoActor)) {
            if (v.kind() == AbilityVfxGeometry.SEAL && v.anchor() == autoActor.getId()
                    && Math.abs(v.radius() - 7f) < 0.01f && v.life() == 6) phaseSeals.add(v);
        }
        long minStage0 = phaseSeals.stream().filter(v -> Math.abs(v.angle()) < 0.01f)
                .mapToLong(AbilityVfxPayload::started).min().orElse(-1);
        long minStage1 = phaseSeals.stream().filter(v -> Math.abs(v.angle() - 1f) < 0.01f)
                .mapToLong(AbilityVfxPayload::started).min().orElse(-1);
        long minStage2 = phaseSeals.stream().filter(v -> Math.abs(v.angle() - 2f) < 0.01f)
                .mapToLong(AbilityVfxPayload::started).min().orElse(-1);
        h.assertTrue(minStage0 == castTick && minStage1 == castTick + 10 && minStage2 == castTick + 80,
                "SEAL phase clocks bind to open/10/80 real ticks: " + minStage0 + "/" + minStage1 + "/" + minStage2);
        h.assertTrue(WindEyes.count(autoActor) == 2, "Auto stage eyes remain at real tick 80");
        near(BASE_HP - autoEnemy.getHealth(), 75.0, 0.05, "Auto stage enemy untouched at real tick 80");
    }

    private void preAutoChecks() {
        h.assertTrue(h.getLevel().getGameTime() - castTick == 99,
                "Delay age 100 is real tick 99 after open");
        h.assertTrue(WindEyes.count(autoActor) == 2,
                "Auto-collapse does not fire before real tick 100 (eyes still active at 99)");
        near(BASE_HP - autoEnemy.getHealth(), 75.0, 0.05,
                "Auto-collapse does not fire before real tick 100 (no burst damage at 99)");
        near(horizontalDistance(autoEnemy.position(), autoOrigin), 3.0, 0.05,
                "Auto-collapse does not fire before real tick 100 (no pull at 99)");
        assertSound(autoActor, COLLAPSE_CUE, 0, 0, 0, "No collapse cue at real tick 99");
    }

    private void autoCollapseChecks() {
        h.assertTrue(h.getLevel().getGameTime() - castTick == 100,
                "Delay age 101 is real tick 100 after open");
        h.assertTrue(WindEyes.count(autoActor) == 0, "Auto-collapse at real tick 100 detonates both eyes");
        h.assertTrue(PlayerDataProvider.get(autoActor).getBuff(DOMAIN_BUFF) == 0
                        && PlayerDataProvider.get(autoActor).getBuff(RECAST_BUFF) == 0,
                "Auto-collapse clears both HUD buffs");
        double dist = horizontalDistance(autoEnemy.position(), autoOrigin);
        h.assertTrue(dist > 0.5 && dist < 1.2, "Auto-collapse pulls 3b enemy inward to ~0.8b: " + dist);
        near(BASE_HP - autoEnemy.getHealth(), 75.0 + 90.75, 0.15,
                "Auto-collapse settles once: opening 75 + 2-eye burst 90.75");
        assertSound(autoActor, COLLAPSE_CUE, 1, 0.95f, 1.0f, "Auto-collapse single unified cue");
        assertSound(autoActor, EYE_DETONATE_CUE, 0, 0, 0, "Auto-collapse stacks no eye_detonate");
        h.assertTrue(castCue(autoActor, 1, castTick + 100),
                "Auto-collapse emits inward stage-1 cast cue at real tick 100");
        h.assertTrue(WindEyes.count(autoActor) == 0, "Auto stage settled");
    }

    private void autoDuplicateChecks() {
        h.assertTrue(h.getLevel().getGameTime() - castTick == 101,
                "Delay age 102 is real tick 101 after open");
        near(BASE_HP - autoEnemy.getHealth(), 75.0 + 90.75, 0.15,
                "Post-auto duplicate recast packet deals no second burst");
        double dist = horizontalDistance(autoEnemy.position(), autoOrigin);
        h.assertTrue(dist > 0.5 && dist < 1.2, "Post-auto duplicate recast packet pulls no second time: " + dist);
        assertSound(autoActor, COLLAPSE_CUE, 1, 0.95f, 1.0f,
                "Post-auto duplicate recast plays no second collapse cue");
        h.assertTrue(WindEyes.count(autoActor) == 0, "Post-auto duplicate leaves no eyes");
    }

    private void projectileTickChecks(int age) {
        h.assertTrue(projArrow != null && !projArrow.isRemoved() && projArrow.isAlive(),
                "Domain never intercepts enemy projectiles at age " + age);
    }

    // ------------------------------------------------------------------ fixture helpers

    private Vec3 arena() {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 64, 80 + (idx / 4) * 40, 1206));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                for (int y = -1; y <= 3; y++) {
                    BlockPos pos = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
                    h.getLevel().setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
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

    private ServerPlayer hero(Vec3 at, String role, Faction faction) {
        ServerPlayer p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        sounds.put(p.getUUID(), new ArrayList<>());
        visuals.put(p.getUUID(), new ArrayList<>());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundSoundPacket sound) {
                    var log = sounds.get(p.getUUID());
                    if (log != null) log.add(new SoundSeen(sound.getSound().value().location().getPath(),
                            h.getLevel().getGameTime(), sound.getVolume(), sound.getPitch()));
                } else if (packet instanceof ClientboundCustomPayloadPacket custom
                        && custom.payload() instanceof AbilityVfxPayload v && v.variant() == 7) {
                    var log = visuals.get(p.getUUID());
                    if (log != null) log.add(v);
                }
            }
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
        h.getLevel().addNewPlayer(p);
        levelPlayers.add(p);
        actors.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) data.setSkillLevel(FirstGroupSkills.node("sulan", idx).getId(), 1);
    }

    private Projectile spawnArrow(ServerPlayer owner, Vec3 at) {
        var arrow = EntityTypes.ARROW.create(h.getLevel(), EntitySpawnReason.MOB_SUMMONED);
        arrow.setOwner(owner);
        arrow.setNoGravity(true);
        arrow.setPos(at);
        arrow.setDeltaMovement(Vec3.ZERO);
        h.getLevel().addFreshEntity(arrow);
        extraEntities.add(arrow);
        return arrow;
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

    private static double horizontalDistance(Vec3 a, Vec3 b) {
        double dx = a.x - b.x, dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static double speedRatio(LivingEntity e) {
        var attr = e.getAttribute(Attributes.MOVEMENT_SPEED);
        return attr.getValue() / attr.getBaseValue();
    }

    private static boolean eyes3DataHasNoBonus(ServerPlayer p) {
        return PlayerDataProvider.get(p).getBuff("sulan_passive_ready") == 0;
    }

    private int pbHasteModifiers(ServerPlayer p) {
        var attr = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attr == null) return 0;
        int count = 0;
        for (var mod : attr.getModifiers()) {
            if (mod.id().getPath().startsWith("ability_slow_g1_sulan_pb_")) count++;
        }
        return count;
    }

    private List<SoundSeen> soundList(ServerPlayer p, String cue) {
        return sounds.getOrDefault(p.getUUID(), List.of()).stream()
                .filter(s -> s.path().equals(cue)).toList();
    }

    private void assertSound(ServerPlayer p, String cue, int count, float volume, float pitch, String label) {
        var list = soundList(p, cue);
        h.assertTrue(list.size() == count, label + " expected count=" + count + " actual=" + list.size()
                + " all=" + sounds.getOrDefault(p.getUUID(), List.of()));
        if (count > 0 && !list.isEmpty()) {
            near(list.getFirst().volume(), volume, 0.001, label + " volume");
            near(list.getFirst().pitch(), pitch, 0.001, label + " pitch");
        }
    }

    private List<AbilityVfxPayload> visualsFrom(ServerPlayer viewer, int ownerId) {
        return visuals.getOrDefault(viewer.getUUID(), List.of()).stream()
                .filter(v -> v.owner() == ownerId).toList();
    }

    private List<AbilityVfxPayload> ownVisuals(ServerPlayer p) {
        return visualsFrom(p, p.getId());
    }

    private List<AbilityVfxPayload> ownVisuals(ServerPlayer p, int kind, float angle, long started) {
        return ownVisuals(p).stream()
                .filter(v -> v.kind() == kind && Math.abs(v.angle() - angle) < 0.01f && v.started() == started)
                .toList();
    }

    private List<AbilityVfxPayload> sealPhase(ServerPlayer p, double phase, long started, int life) {
        return ownVisuals(p).stream()
                .filter(v -> v.kind() == AbilityVfxGeometry.SEAL && v.anchor() == p.getId()
                        && Math.abs(v.radius() - WindDomainSkill.RADIUS) < 0.01f
                        && Math.abs(v.angle() - phase) < 0.01f
                        && v.life() == life
                        && (started < 0 || v.started() == started))
                .toList();
    }

    private AbilityVfxPayload sealFrom(ServerPlayer p, long started, double radius, Vec3 center) {
        for (AbilityVfxPayload v : ownVisuals(p)) {
            if (v.kind() == AbilityVfxGeometry.SEAL && v.anchor() == -1
                    && v.started() == started && Math.abs(v.radius() - radius) < 0.01f
                    && horizontalDistance(v.from(), center) < 0.25) {
                return v;
            }
        }
        return null;
    }

    private boolean castCue(ServerPlayer p, double stage, long started) {
        for (AbilityVfxPayload v : ownVisuals(p)) {
            if (v.kind() == AbilityVfxGeometry.CHARGE && v.personal()
                    && Math.abs(v.angle() - WindCastAnimation.CAST) < 0.01f
                    && Math.abs(v.radius() - stage) < 0.01f
                    && (started < 0 || v.started() == started)) return true;
        }
        return false;
    }

    private boolean hasCastStage(ServerPlayer p, double stage) {
        for (AbilityVfxPayload v : ownVisuals(p)) {
            if (v.kind() == AbilityVfxGeometry.CHARGE && v.personal()
                    && Math.abs(v.angle() - WindCastAnimation.CAST) < 0.01f
                    && Math.abs(v.radius() - stage) < 0.01f) return true;
        }
        return false;
    }

    private boolean hasSkillCancel(ServerPlayer p) {
        for (AbilityVfxPayload v : ownVisuals(p)) {
            if (v.kind() == AbilityVfxGeometry.CANCEL && v.variant() == 7
                    && Math.abs(v.angle() - 1f) < 0.01f) return true;
        }
        return false;
    }

    private List<AbilityVfxPayload> trailPackets(ServerPlayer viewer, int ownerId) {
        return visualsFrom(viewer, ownerId).stream()
                .filter(v -> (v.kind() == AbilityVfxGeometry.BEAM || v.kind() == AbilityVfxGeometry.TRAIL)
                        && Math.abs(v.angle() - 272f) < 0.01f)
                .toList();
    }

    private List<AbilityVfxPayload> ownerBeams(List<AbilityVfxPayload> trails) {
        return trails.stream().filter(v -> v.kind() == AbilityVfxGeometry.BEAM).toList();
    }

    private List<AbilityVfxPayload> observerBeams(List<AbilityVfxPayload> trails) {
        return trails.stream().filter(v -> v.kind() == AbilityVfxGeometry.BEAM).toList();
    }

    private void near(double actual, double expected, double tolerance, String label) {
        h.assertTrue(Math.abs(actual - expected) <= tolerance,
                label + " expected=" + expected + " actual=" + actual);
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
            KnockbackBuffer.clear(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (levelPlayers.contains(p) && h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else if (!p.isRemoved()) {
                p.discard();
            }
        }
        actors.clear();
        levelPlayers.clear();
        sounds.clear();
        visuals.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
