package com.myriad.game.hero.casters;

import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.lane.VisionSystem;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import io.netty.channel.embedded.EmbeddedChannel;
import java.lang.reflect.Field;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Comprehensive server GameTest for Sulan's Issue #142 Wind Eye rework across all 8 skills. */
public final class SulanWindEyeChecks {
    private static final float BASE_HP = 10000f;
    private static final int FINISH_TICK = 165;

    private final GameTestHelper h;
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCooldown = TrainingMode.isNoCooldown();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final List<ServerPlayer> levelPlayers = new ArrayList<>();
    private final List<Entity> extraEntities = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private int arenaIndex;
    private boolean done;

    private SulanWindEyeChecks(GameTestHelper h) {
        this.h = h;
    }

    public static void run(GameTestHelper h) {
        new SulanWindEyeChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);

        try {
            // 1. Wind Eye lifecycle: cap=3 FIFO, 160 real-tick expiry under ActionTime 0.5x, clear/switch/death cleanup.
            Vec3 lifeOrigin = arena();
            ServerPlayer lifeActor = hero(lifeOrigin, "sulan", Faction.GUARDIAN, false);
            var e1 = WindEyes.spawnAt(lifeActor, lifeOrigin.add(0, 0, 2));
            var e2 = WindEyes.spawnAt(lifeActor, lifeOrigin.add(0, 0, 4));
            var e3 = WindEyes.spawnAt(lifeActor, lifeOrigin.add(0, 0, 6));
            var e4 = WindEyes.spawnAt(lifeActor, lifeOrigin.add(0, 0, 8));
            h.assertTrue(e1 != null && e2 != null && e3 != null && e4 != null, "All four Wind Eye spawns succeed");
            var activeIds = WindEyes.active(lifeActor).stream().map(WindEyes.Eye::id).toList();
            h.assertTrue(activeIds.equals(List.of(e2.id(), e3.id(), e4.id()))
                    && PlayerDataProvider.get(lifeActor).getBuff(WindEyes.COUNTER_KEY) == 3,
                    "Wind Eye cap is 3 with FIFO eviction and synced counter: " + activeIds);
            ActionTime.apply(lifeActor.getUUID(), lifeActor.getUUID(), "sulan_eye_realtime", 0.5,
                    h.getLevel().getGameTime() + 200);

            // Cleanup checks: AbilityRuntime.clear, role switch, death.
            Vec3 cleanOrigin = arena();
            ServerPlayer clearActor = hero(cleanOrigin, "sulan", Faction.GUARDIAN, false);
            WindEyes.spawnAt(clearActor, cleanOrigin.add(0, 0, 2));
            WindEyes.spawnAt(clearActor, cleanOrigin.add(0, 0, 4));
            h.assertTrue(WindEyes.count(clearActor) == 2
                    && PlayerDataProvider.get(clearActor).getBuff(WindEyes.COUNTER_KEY) == 2,
                    "Two eyes active before clear");
            AbilityRuntime.clear(clearActor);
            h.assertTrue(WindEyes.count(clearActor) == 0
                    && PlayerDataProvider.get(clearActor).getBuff(WindEyes.COUNTER_KEY) == 0,
                    "AbilityRuntime.clear removes all Wind Eyes and resets counter");

            ServerPlayer switchActor = hero(cleanOrigin.add(4, 0, 0), "sulan", Faction.GUARDIAN, false);
            WindEyes.spawnAt(switchActor, cleanOrigin.add(4, 0, 2));
            PlayerDataProvider.get(switchActor).setCharacterId("yingxiao");
            AbilityRuntime.tick(switchActor);
            h.assertTrue(WindEyes.count(switchActor) == 0
                    && PlayerDataProvider.get(switchActor).getBuff(WindEyes.COUNTER_KEY) == 0,
                    "Switching character clears all Wind Eyes and resets counter");

            ServerPlayer deadActor = hero(cleanOrigin.add(-4, 0, 0), "sulan", Faction.GUARDIAN, false);
            WindEyes.spawnAt(deadActor, cleanOrigin.add(-4, 0, 2));
            deadActor.setHealth(0);
            AbilityRuntime.tick(deadActor);
            h.assertTrue(WindEyes.count(deadActor) == 0
                    && PlayerDataProvider.get(deadActor).getBuff(WindEyes.COUNTER_KEY) == 0,
                    "Death clears all Wind Eyes and resets counter");

            // 2. W (g1_sulan_n2): hero hit behind-drop, empty-ground end-drop, enemy Wind Wall intercept.
            Vec3 wHeroOrigin = arena();
            ServerPlayer wHeroActor = hero(wHeroOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer wHeroTarget = hero(wHeroOrigin.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            learn(wHeroActor, 3);

            Vec3 wEmptyOrigin = arena();
            ServerPlayer wEmptyActor = hero(wEmptyOrigin, "sulan", Faction.GUARDIAN, false);
            learn(wEmptyActor, 3);

            Vec3 wWallOrigin = arena();
            ServerPlayer wWallActor = hero(wWallOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer wWallEnemy = hero(wWallOrigin.add(0, 0, 4), "sulan", Faction.DESTRUCTION, false);
            wWallEnemy.setYRot(180);
            learn(wWallActor, 3);
            learn(wWallEnemy, 4);
            SkillSystem.cast(wWallEnemy, CharacterType.SLOT_E);

            // 3. Q (g1_sulan_n1): consume only 1 eye, 3.2-block vortex AoE + slow, 80% CD refund + 10t floor.
            Vec3 qOrigin = arena();
            ServerPlayer qActor = hero(qOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer qPathEnemy = hero(qOrigin.add(0, 0, 3), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer qVortexEnemy = hero(qOrigin.add(2.4, 0, 3), "shuo", Faction.DESTRUCTION, true);
            learn(qActor, 2);
            var qEye1 = WindEyes.spawnAt(qActor, qOrigin.add(0, 0, 3));
            var qEye2 = WindEyes.spawnAt(qActor, qOrigin.add(0, 0, 6));
            h.assertTrue(qEye1 != null && qEye2 != null, "Q test eyes spawned");

            Vec3 qFloorOrigin = arena();
            ServerPlayer qFloorActor = hero(qFloorOrigin, "sulan", Faction.GUARDIAN, false);
            learn(qFloorActor, 2);
            WindEyes.spawnAt(qFloorActor, qFloorOrigin.add(0, 0, 3));

            // 4. Passives: PA 24-block walk + slow + hero Wind Eye + 8s internal CD; PB eye detonation -> basic bonus + W CD -30t.
            Vec3 paOrigin = arena();
            ServerPlayer paActor = hero(paOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer paEnemy = hero(paOrigin.add(0, 0, 2), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer paCtrlActor = hero(paOrigin.add(4, 0, 0), "sulan", Faction.GUARDIAN, false);
            ServerPlayer paCtrlEnemy = hero(paOrigin.add(4, 0, 2), "shuo", Faction.DESTRUCTION, true);
            learn(paActor, 0);
            AbilityRuntime.tick(paActor);

            Vec3 pbOrigin = arena();
            ServerPlayer pbActor = hero(pbOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer pbEnemy = hero(pbOrigin.add(0, 0, 10), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer pbCtrlActor = hero(pbOrigin.add(4, 0, 9), "sulan", Faction.GUARDIAN, false);
            ServerPlayer pbCtrlEnemy = hero(pbOrigin.add(4, 0, 10), "shuo", Faction.DESTRUCTION, true);
            learn(pbActor, 1, 2, 3);
            int[] pbWBefore = {0};

            // 5. E-A (g1_sulan_ma): 1st enemy hero projectile spawns 1 eye, 2nd on same wall spawns NO 2nd eye.
            Vec3 eaOrigin = arena();
            ServerPlayer eaActor = hero(eaOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer eaEnemy = hero(eaOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(eaActor, 4);

            // 6. E-B (g1_sulan_mb): turnaround eye (no self-boost) + return sweeping other eye (no consume, +35% dmg).
            Vec3 ebNormOrigin = arena();
            ServerPlayer ebNormActor = hero(ebNormOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer ebNormEnemy = hero(ebNormOrigin.add(0, 0, 5), "shuo", Faction.DESTRUCTION, true);
            learn(ebNormActor, 5);

            Vec3 ebEmpOrigin = arena();
            ServerPlayer ebEmpActor = hero(ebEmpOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer ebEmpEnemy = hero(ebEmpOrigin.add(0, 0, 4), "shuo", Faction.DESTRUCTION, true);
            learn(ebEmpActor, 5);
            var ebPreEye = WindEyes.spawnAt(ebEmpActor, ebEmpOrigin.add(0, 0, 8));
            h.assertTrue(ebPreEye != null, "Pre-existing eye for E-B boost");

            // 7. R-A (g1_sulan_ua): 0-eye refusal, wall-blocked refusal, 3-eye chain 100/65/50%, ActionTime 8t->16t, stun cancel.
            Vec3 raZeroOrigin = arena();
            ServerPlayer raZeroActor = hero(raZeroOrigin, "sulan", Faction.GUARDIAN, false);
            learn(raZeroActor, 6);

            Vec3 raWallOrigin = arena();
            ServerPlayer raWallActor = hero(raWallOrigin, "sulan", Faction.GUARDIAN, false);
            learn(raWallActor, 6);
            buildWall(raWallOrigin, -1, 1, 3, 3, 0, 2);
            WindEyes.spawnAt(raWallActor, raWallOrigin.add(0, 0, 6));

            Vec3 raChainOrigin = arena();
            ServerPlayer raChainActor = hero(raChainOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer raChainEnemy = hero(raChainOrigin.add(0, 0, 6), "shuo", Faction.DESTRUCTION, true);
            learn(raChainActor, 6);
            WindEyes.spawnAt(raChainActor, raChainOrigin.add(0, 0, 4));
            WindEyes.spawnAt(raChainActor, raChainOrigin.add(0, 0, 6));
            WindEyes.spawnAt(raChainActor, raChainOrigin.add(0, 0, 8));

            Vec3 raTimeOrigin = arena();
            ServerPlayer raNormActor = hero(raTimeOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer raSlowActor = hero(raTimeOrigin.add(6, 0, 0), "sulan", Faction.GUARDIAN, false);
            learn(raNormActor, 6);
            learn(raSlowActor, 6);
            WindEyes.spawnAt(raNormActor, raTimeOrigin.add(0, 0, 8));
            WindEyes.spawnAt(raSlowActor, raTimeOrigin.add(6, 0, 8));
            ActionTime.apply(raSlowActor.getUUID(), raSlowActor.getUUID(), "sulan_ra_half", 0.5,
                    h.getLevel().getGameTime() + 60);
            int[] raMoveTick = {-1, -1};

            Vec3 raStunOrigin = arena();
            ServerPlayer raStunActor = hero(raStunOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer raStunEnemy = hero(raStunOrigin.add(0, 0, 8), "shuo", Faction.DESTRUCTION, true);
            learn(raStunActor, 6);
            WindEyes.spawnAt(raStunActor, raStunOrigin.add(0, 0, 8));
            boolean[] raStunMoved = {false};

            // 8. R-B (g1_sulan_ub): 2 symmetric eyes on cast; recast after 0.5s pulls & detonates <=14b eyes + wall-clipped pull.
            Vec3 rbOrigin = arena();
            ServerPlayer rbActor = hero(rbOrigin, "sulan", Faction.GUARDIAN, false);
            ServerPlayer rbOpenEnemy = hero(rbOrigin.add(0, 0, 4.0), "shuo", Faction.DESTRUCTION, true);
            ServerPlayer rbWallEnemy = hero(rbOrigin.add(4.0, 0, 0), "shuo", Faction.DESTRUCTION, true);
            rbOpenEnemy.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0);
            rbWallEnemy.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0);
            // Low 1-block wall at x=+2: line-of-sight over wall passes VisionSystem.canSee, pullInward clips body at y+0.6.
            buildWall(rbOrigin, 2, 2, -1, 1, 0, 0);
            learn(rbActor, 7);
            WindEyes.spawnAt(rbActor, rbOrigin.add(0, 0, 10));

            boolean[] wSlowObserved = {false};
            boolean[] qVortexSlowObserved = {false};
            boolean[] pbHasteObserved = {false};

            for (int tick = 1; tick <= FINISH_TICK; tick++) {
                int age = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        // Tick active actors and movement
                        for (ServerPlayer p : actors) {
                            if (p == clearActor || p == switchActor || p == deadActor) continue;
                            if (AbilityRuntime.moving(p)) {
                                p.move(MoverType.SELF, p.getDeltaMovement());
                                p.setOnGround(true);
                            }
                            AbilityRuntime.tick(p);
                        }
                        WindWallSystem.tick(wWallEnemy, PlayerDataProvider.get(wWallEnemy));
                        WindWallSystem.tick(eaActor, PlayerDataProvider.get(eaActor));

                        // --- Tick 1: initiate active skill scenarios ---
                        if (age == 1) {
                            SkillSystem.cast(wHeroActor, CharacterType.SLOT_W);
                            SkillSystem.cast(wEmptyActor, CharacterType.SLOT_W);

                            SkillSystem.cast(qActor, CharacterType.SLOT_Q);
                            SkillSystem.cast(qFloorActor, CharacterType.SLOT_Q);
                            PlayerDataProvider.get(qFloorActor).setCooldown("g1_sulan_n1", 20);

                            // PB setup: cast W backwards to start W cooldown without hitting enemy
                            pbActor.setYRot(180);
                            SkillSystem.cast(pbActor, CharacterType.SLOT_W);
                            pbActor.setYRot(0);
                            pbWBefore[0] = PlayerDataProvider.get(pbActor).getCooldown("g1_sulan_n2");
                            h.assertTrue(pbWBefore[0] >= 100, "PB setup starts W cooldown: " + pbWBefore[0]);
                            WindEyes.spawnAt(pbActor, pbOrigin.add(0, 0, 4));

                            SkillSystem.cast(eaActor, CharacterType.SLOT_E);
                            SkillSystem.cast(ebNormActor, CharacterType.SLOT_E);
                            SkillSystem.cast(ebEmpActor, CharacterType.SLOT_E);

                            // R-A 0-eye refusal
                            SkillSystem.cast(raZeroActor, CharacterType.SLOT_R);
                            var rzData = PlayerDataProvider.get(raZeroActor);
                            h.assertTrue(rzData.getMana() == 700 && rzData.getCooldown("g1_sulan_ua") == 0
                                    && !AbilityRuntime.channeling(raZeroActor),
                                    "R-A refused with 0 eyes (no mana spent, no cooldown)");

                            // R-A wall-blocked eye refusal
                            h.assertTrue(WindEyes.withinRange(raWallActor, raWallOrigin, 18, true).isEmpty(),
                                    "Wall-blocked Wind Eye is filtered out of unobstructed range query");
                            SkillSystem.cast(raWallActor, CharacterType.SLOT_R);
                            var rwData = PlayerDataProvider.get(raWallActor);
                            h.assertTrue(rwData.getMana() == 700 && rwData.getCooldown("g1_sulan_ua") == 0,
                                    "R-A refused when only eye is behind a solid wall");

                            // R-A chain, timing, stun
                            SkillSystem.cast(raChainActor, CharacterType.SLOT_R);
                            SkillSystem.cast(raNormActor, CharacterType.SLOT_R);
                            SkillSystem.cast(raSlowActor, CharacterType.SLOT_R);
                            SkillSystem.cast(raStunActor, CharacterType.SLOT_R);

                            // R-B open
                            SkillSystem.cast(rbActor, CharacterType.SLOT_R);
                            near(BASE_HP - rbOpenEnemy.getHealth(), 75.0, 0.05, "R-B opening burst damage");
                            h.assertTrue(WindEyes.count(rbActor) == 3
                                    && PlayerDataProvider.get(rbActor).getBuff(WindEyes.COUNTER_KEY) == 3,
                                    "R-B cast spawns 2 symmetric eyes (total 3 with pre-existing eye)");
                        }

                        if (age == 2) {
                            SkillSystem.cast(wWallActor, CharacterType.SLOT_W);
                        }

                        if (age == 4) {
                            SkillSystem.cast(pbActor, CharacterType.SLOT_Q);
                        }

                        // Observe transient slows & hastes
                        if (age >= 2 && age <= 12) {
                            if (speedRatio(wHeroTarget) < 0.85) wSlowObserved[0] = true;
                            if (speedRatio(qVortexEnemy) < 0.85) qVortexSlowObserved[0] = true;
                            if (speedRatio(pbActor) > 1.10) pbHasteObserved[0] = true;
                        }

                        // Track R-A ActionTime motion start
                        if (raMoveTick[0] < 0 && AbilityRuntime.moving(raNormActor)) raMoveTick[0] = age;
                        if (raMoveTick[1] < 0 && AbilityRuntime.moving(raSlowActor)) raMoveTick[1] = age;
                        if (AbilityRuntime.moving(raStunActor)) raStunMoved[0] = true;

                        // Stun R-A during windup
                        if (age == 4) {
                            PlayerDataProvider.get(raStunActor).setBuff("g1_stun", 20);
                        }

                        // R-B early recast check (< 10 ticks)
                        if (age == 6) {
                            var ub = FirstGroupSkills.node("sulan", 7);
                            h.assertTrue(!ub.recastAvailable(AbilityRuntime.context(rbActor, ub)),
                                    "R-B recast is unavailable before 0.5s (10 ticks)");
                            h.assertTrue(WindEyes.count(rbActor) == 3, "Eyes remain active before recast");
                        }

                        // PB basic hit verification after Q detonated eye and dashed to z=9
                        if (age == 11) {
                            var pbData = PlayerDataProvider.get(pbActor);
                            h.assertTrue(pbData.getBuff("sulan_passive_ready") == 1 && pbHasteObserved[0],
                                    "PB primes on Wind Eye detonation and grants +15% haste");
                            float pbLoss = basic(pbActor, pbEnemy);
                            float ctrlLoss = basic(pbCtrlActor, pbCtrlEnemy);
                            near(pbLoss - ctrlLoss, 35.0, 0.05, "PB adds rank-1 bonus physical damage");
                            h.assertTrue(pbData.getBuff("sulan_passive_ready") == 0, "PB ready flag consumed on basic hit");
                            h.assertTrue(pbData.getCooldown("g1_sulan_n2") == pbWBefore[0] - 30,
                                    "PB basic hit reduces W remaining cooldown by 30 ticks: before=" + pbWBefore[0]
                                            + " after=" + pbData.getCooldown("g1_sulan_n2"));
                            near(speedRatio(pbEnemy), 0.85, 0.02, "PB basic hit applies 15% slow");
                        }

                        // Q verification
                        if (age == 10) {
                            h.assertTrue(WindEyes.count(qActor) == 1
                                    && WindEyes.active(qActor).getFirst().id() == qEye2.id(),
                                    "Q detonates only the first Wind Eye along path; second eye remains");
                            near(BASE_HP - qPathEnemy.getHealth(), 85.0, 0.1,
                                    "Q path enemy takes 45 dash + 40 vortex damage");
                            near(BASE_HP - qVortexEnemy.getHealth(), 40.0, 0.1,
                                    "Q off-axis enemy within 3.2 blocks takes 40 vortex AoE damage");
                            h.assertTrue(qVortexSlowObserved[0], "Q vortex applies 20% slow");
                            int qCd = PlayerDataProvider.get(qActor).getCooldown("g1_sulan_n1");
                            h.assertTrue(qCd == 36, "Q refunds 80% of 180-tick CD -> 36 ticks; actual=" + qCd);

                            h.assertTrue(WindEyes.count(qFloorActor) == 0, "Q floor fixture detonated its eye");
                            int floorCd = PlayerDataProvider.get(qFloorActor).getCooldown("g1_sulan_n1");
                            h.assertTrue(floorCd == 10, "Q CD refund obeys 10-tick minimum floor; actual=" + floorCd);
                        }

                        // E-A projectile interception -> 1 eye max per wall
                        if (age == 11) {
                            Projectile arrow1 = spawnArrow(eaEnemy, eaOrigin.add(0, 1.5, 2));
                            WindWallSystem.tick(eaActor, PlayerDataProvider.get(eaActor));
                            h.assertTrue(arrow1.isRemoved(), "E-A wall intercepts 1st enemy hero arrow");
                            h.assertTrue(WindEyes.count(eaActor) == 1
                                    && PlayerDataProvider.get(eaActor).getBuff(WindEyes.COUNTER_KEY) == 1,
                                    "E-A wall spawns 1 Wind Eye on first blocked enemy hero projectile");
                        }
                        if (age == 13) {
                            Projectile arrow2 = spawnArrow(eaEnemy, eaOrigin.add(0, 1.5, 2));
                            WindWallSystem.tick(eaActor, PlayerDataProvider.get(eaActor));
                            h.assertTrue(arrow2.isRemoved(), "E-A wall intercepts 2nd enemy hero arrow");
                            h.assertTrue(WindEyes.count(eaActor) == 1,
                                    "2nd blocked projectile on same wall does NOT spawn a 2nd Wind Eye");
                        }

                        // R-B recast (>= 10 ticks after cast)
                        if (age == 12) {
                            float manaBefore = PlayerDataProvider.get(rbActor).getMana();
                            double distBefore = rbOpenEnemy.position().distanceTo(rbOrigin);
                            SkillSystem.cast(rbActor, CharacterType.SLOT_R);
                            h.assertTrue(PlayerDataProvider.get(rbActor).getMana() == manaBefore,
                                    "R-B recast costs no additional mana");
                            h.assertTrue(WindEyes.count(rbActor) == 0
                                    && PlayerDataProvider.get(rbActor).getBuff(WindEyes.COUNTER_KEY) == 0,
                                    "R-B recast pulls and detonates all 3 Wind Eyes within 14 blocks");
                            double distAfter = rbOpenEnemy.position().distanceTo(rbOrigin);
                            h.assertTrue(distAfter < distBefore - 1.5 && distAfter > 0.4,
                                    "R-B recast pulls open enemy inward up to 2.2 blocks: before=" + distBefore + " after=" + distAfter);
                            near(BASE_HP - rbOpenEnemy.getHealth(), 193.25, 0.15,
                                    "R-B total damage: 75 open + 55*(1.0 + 0.65 + 0.50) = 193.25");
                            h.assertTrue(rbWallEnemy.getX() > rbOrigin.x + 2.2,
                                    "R-B inward pull clips against solid wall without phasing: x=" + (rbWallEnemy.getX() - rbOrigin.x));
                        }

                        // W verification
                        if (age == 16) {
                            near(BASE_HP - wHeroTarget.getHealth(), 35.0, 0.05, "W hero hit deals 35 physical damage");
                            h.assertTrue(wSlowObserved[0], "W applies 20% slow on hit");
                            var wHeroEyes = WindEyes.active(wHeroActor);
                            h.assertTrue(wHeroEyes.size() == 1
                                    && Math.abs(wHeroEyes.getFirst().pos().z - (wHeroOrigin.z + 7.0)) < 0.75,
                                    "W hero hit spawns 1 Wind Eye ~2 blocks behind target: " + wHeroEyes);

                            var wEmptyEyes = WindEyes.active(wEmptyActor);
                            h.assertTrue(wEmptyEyes.size() == 1
                                    && Math.abs(wEmptyEyes.getFirst().pos().z - (wEmptyOrigin.z + 14.0)) < 1.2,
                                    "W empty-ground throw spawns 1 Wind Eye at range end: " + wEmptyEyes);

                            h.assertTrue(WindEyes.count(wWallActor) == 0,
                                    "Enemy Wind Wall intercepts W and spawns NO Wind Eye for caster");
                            h.assertTrue(WindEyes.count(wWallEnemy) == 1,
                                    "Enemy Wind Wall blocking W hero projectile spawns 1 Wind Eye for wall owner");
                        }

                        // E-B & R-A verification
                        if (age == 30) {
                            h.assertTrue(WindEyes.count(ebNormActor) == 1,
                                    "E-B spawns 1 Wind Eye at turnaround");
                            near(BASE_HP - ebNormEnemy.getHealth(), 90.0, 0.1,
                                    "E-B without other eye deals unboosted 45+45=90 damage (no self-boost)");

                            h.assertTrue(WindEyes.count(ebEmpActor) == 2
                                    && WindEyes.active(ebEmpActor).stream().anyMatch(e -> e.id() == ebPreEye.id()),
                                    "E-B empowered return does NOT consume swept friendly Wind Eye");
                            near(BASE_HP - ebEmpEnemy.getHealth(), 105.75, 0.15,
                                    "E-B return sweeping another eye deals +35% empowered damage (45 + 60.75 = 105.75)");

                            h.assertTrue(WindEyes.count(raChainActor) == 0
                                    && PlayerDataProvider.get(raChainActor).getBuff(WindEyes.COUNTER_KEY) == 0,
                                    "R-A chain detonates all 3 unobstructed eyes");
                            near(BASE_HP - raChainEnemy.getHealth(), 268.75, 0.15,
                                    "R-A 3-eye chain applies 100%/65%/50% repeat scaling (125+81.25+62.5=268.75)");

                            h.assertTrue(raMoveTick[0] - 1 == 8 && raMoveTick[1] - 1 == 16,
                                    "R-A 8-action-tick windup doubles to 16 real ticks at 0.5x ActionTime: norm="
                                            + (raMoveTick[0] - 1) + " slow=" + (raMoveTick[1] - 1));

                            h.assertTrue(!raStunMoved[0] && BASE_HP - raStunEnemy.getHealth() < 0.01
                                    && WindEyes.count(raStunActor) == 1,
                                    "Stun cancels R-A windup with no dash, no damage, and unconsumed Wind Eye");
                        }

                        // PA walk 24 blocks + hero eye spawn + 8s internal CD
                        if (age >= 1 && age <= 48) {
                            paActor.move(MoverType.PLAYER, new Vec3(age % 2 == 0 ? -0.5 : 0.5, 0, 0));
                            paActor.setOnGround(true);
                            AbilityRuntime.tick(paActor);
                        }
                        if (age == 47) {
                            h.assertTrue(PlayerDataProvider.get(paActor).getBuff("sulan_passive_ready") == 0,
                                    "PA not ready at 23.5 blocks walked");
                        }
                        if (age == 48) {
                            h.assertTrue(PlayerDataProvider.get(paActor).getBuff("sulan_passive_ready") == 1,
                                    "PA becomes ready at 24.0 blocks walked");
                            float paLoss = basic(paActor, paEnemy);
                            float ctrlLoss = basic(paCtrlActor, paCtrlEnemy);
                            near(paLoss - ctrlLoss, 35.0, 0.05, "PA adds rank-1 bonus physical damage");
                            near(speedRatio(paEnemy), 0.80, 0.02, "PA hero basic hit applies 20% slow");
                            h.assertTrue(WindEyes.count(paActor) == 1
                                    && PlayerDataProvider.get(paActor).getBuff(WindEyes.COUNTER_KEY) == 1,
                                    "PA hero basic hit spawns 1 Wind Eye");
                        }
                        if (age >= 50 && age <= 97) {
                            paActor.move(MoverType.PLAYER, new Vec3(age % 2 == 0 ? -0.5 : 0.5, 0, 0));
                            paActor.setOnGround(true);
                            AbilityRuntime.tick(paActor);
                        }
                        if (age == 98) {
                            h.assertTrue(PlayerDataProvider.get(paActor).getBuff("sulan_passive_ready") == 1,
                                    "PA re-primed after another 24 blocks");
                            basic(paActor, paEnemy);
                            h.assertTrue(PlayerDataProvider.get(paActor).getBuff("sulan_passive_ready") == 0,
                                    "Second PA basic hit consumes charge");
                            h.assertTrue(WindEyes.count(paActor) == 1,
                                    "PA respects 8s (160t) internal eye-spawn cooldown and does not spawn a 2nd eye early");
                        }

                        // 160 real-tick Wind Eye expiry (independent of ActionTime 0.5x)
                        if (age == 159) {
                            h.assertTrue(WindEyes.count(lifeActor) == 3
                                    && PlayerDataProvider.get(lifeActor).getBuff(WindEyes.COUNTER_KEY) == 3,
                                    "Wind Eyes remain alive at real tick 159");
                        }
                        if (age == 160) {
                            h.assertTrue(WindEyes.count(lifeActor) == 0
                                    && PlayerDataProvider.get(lifeActor).getBuff(WindEyes.COUNTER_KEY) == 0,
                                    "Wind Eyes expire at real tick 160 regardless of ActionTime 0.5x");
                        }

                        if (age == FINISH_TICK) {
                            cleanup();
                            System.out.println("[MYRIAD-SULAN-WIND-EYE] PASS: FIFO cap=3, 160t real expiry, clear/switch/death cleanup, W hero/empty/wall, Q single-eye vortex+80%/10t CD refund, PA 24b+eye+8s ICD, PB eye-detonate+W-30t, E-A single-eye wall, E-B turnaround+empowered return, R-A refusal/wall-skip/3-eye scaling/ActionTime/stun, R-B symmetric eyes+recast pull/clip");
                            h.succeed();
                        }
                    } catch (Throwable failure) {
                        cleanup();
                        throw failure;
                    }
                });
            }
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    private Vec3 arena() {
        int idx = arenaIndex++;
        BlockPos base = h.absolutePos(new BlockPos(6 + (idx % 4) * 32, 80 + (idx / 4) * 16, 6));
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

    private ServerPlayer hero(Vec3 at, String role, Faction faction, boolean addToLevel) {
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
        if (addToLevel) {
            h.getLevel().addNewPlayer(p);
            levelPlayers.add(p);
        }
        actors.add(p);
        return p;
    }

    private void learn(ServerPlayer p, int... indices) {
        var data = PlayerDataProvider.get(p);
        for (int idx : indices) {
            data.setSkillLevel(FirstGroupSkills.node("sulan", idx).getId(), 1);
        }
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

    private static double speedRatio(LivingEntity e) {
        var attr = e.getAttribute(Attributes.MOVEMENT_SPEED);
        return attr.getValue() / attr.getBaseValue();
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
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            if (levelPlayers.contains(p) && h.getLevel().getPlayerByUUID(p.getUUID()) != null) {
                h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else if (!p.isRemoved()) {
                p.discard();
            }
        }
        actors.clear();
        levelPlayers.clear();
        savedBlocks.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        savedBlocks.clear();
        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }
}
