package com.myriad.game.hero.ranged;

import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.keheng.ConstantStepSkill;
import com.myriad.character.skills.keheng.DelayedNeedleSkill;
import com.myriad.character.skills.keheng.EngravedEchoSkill;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.keheng.OffbeatStepSkill;
import com.myriad.character.skills.keheng.TimeTheft;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import net.minecraft.world.entity.ai.attributes.Attributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/** 刻衡重做（#164）专项 GameTest：独立弹体追踪/斩爆、窃时错拍、8 技能联动与生命周期清理。 */
public final class KehengTimeTheftChecks {
    private static final int TOTAL_TICKS = 160;

    private final GameTestHelper h;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final List<Entity> entities = new ArrayList<>();
    private final Map<BlockPos, BlockState> floor = new LinkedHashMap<>();
    private final boolean mod = ModState.isEnabled();
    private final boolean training = TrainingMode.isEnabled();
    private final boolean noMana = TrainingMode.isNoMana();
    private final boolean noCd = TrainingMode.isNoCooldown();
    private final boolean naturalRegen;
    private boolean done;

    private KehengTimeTheftChecks(GameTestHelper h) {
        this.h = h;
        this.naturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new KehengTimeTheftChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());
        try {
            var lane0 = new ProjectileEngineLane(0);
            var lane1 = new HeroTimeTheftAndPassiveALane(1);
            var lane2 = new PassiveBSustainLane(2);
            var lane3 = new QCalibrationLane(3);
            var lane4 = new WGrazeTheftLane(4);
            var lane5 = new FollowingSecondLane(5);
            var lane6 = new BeyondOneSecondLane(6);
            var lane7 = new FinalPenetrationLane(7);
            var lane8 = new LifecycleAndAdr0001Lane(8);
            for (int delay = 1; delay <= TOTAL_TICKS; delay++) {
                int tick = delay;
                h.runAfterDelay(delay, () -> {
                    if (done) return;
                    try {
                        KehengTimeFields.tick(h.getLevel());
                        for (ServerPlayer p : players) {
                            if (AbilityRuntime.moving(p)) {
                                p.move(net.minecraft.world.entity.MoverType.SELF, p.getDeltaMovement());
                            }
                            AbilityRuntime.tick(p);
                            MagicBullet.tickBullets(p, PlayerDataProvider.get(p));
                            PlayerDataProvider.onPlayerTick(p);
                        }
                        lane0.step(tick);
                        lane1.step(tick);
                        lane2.step(tick);
                        lane3.step(tick);
                        lane4.step(tick);
                        lane5.step(tick);
                        lane6.step(tick);
                        lane7.step(tick);
                        lane8.step(tick);
                        if (tick == TOTAL_TICKS) {
                            lane0.verify();
                            lane1.verify();
                            lane2.verify();
                            lane3.verify();
                            lane4.verify();
                            lane5.verify();
                            lane6.verify();
                            lane7.verify();
                            lane8.verify();
                            done = true;
                            cleanup();
                            System.out.println("[MYRIAD-KEHENG-TIME-THEFT] PASS");
                            h.succeed();
                        }
                    } catch (Throwable failure) {
                        done = true;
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

    private Vec3 arenaFloor(int lane) {
        BlockPos base = h.absolutePos(new BlockPos(4 + lane * 28, 80, 4));
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 18; z++) {
                for (int y = 0; y <= 6; y++) {
                    BlockPos at = base.offset(x, y, z);
                    floor.putIfAbsent(at, h.getLevel().getBlockState(at));
                    h.getLevel().setBlockAndUpdate(at, (y == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base.above());
    }

    private ServerPlayer hero(String role, Faction side, Vec3 pos) {
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        players.add(p);
        var conn = new Connection(PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {}
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setNoGravity(true);
        p.setOnGround(true);
        p.setPos(pos);
        p.setYRot(0);
        p.setXRot(0);
        var d = PlayerDataProvider.get(p);
        d.setCharacterId(role);
        d.setFaction(side);
        d.setLevel(20);
        d.setSkillPoints(20);
        d.setMana(700);
        d.setModMaxHealth(10000);
        d.setModHealthInitialized(true);
        p.setHealth(10000);
        p.getAttribute(ModAttributes.MAX_MANA).setBaseValue(700);
        p.getAttribute(ModAttributes.SPELL_POWER).setBaseValue(30);
        p.getAttribute(ModAttributes.PHYSICAL_ATTACK).setBaseValue(65);
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);
        p.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(ModItems.initialWeaponItem(role)));
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        h.getLevel().addNewPlayer(p);
        return p;
    }

    private static void learn(ServerPlayer p, int index, int rank) {
        PlayerDataProvider.get(p).setSkillLevel(FirstGroupSkills.node(PlayerDataProvider.get(p).getCharacterId(), index).getId(), rank);
    }

    private static void aimAt(ServerPlayer p, Vec3 target) {
        Vec3 delta = target.subtract(p.getEyePosition());
        p.setYRot((float) -Math.toDegrees(Math.atan2(delta.x, delta.z)));
        p.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    private void cleanup() {
        for (Entity e : entities) {
            if (!e.isRemoved()) e.discard();
        }
        for (ServerPlayer p : players) {
            AbilityRuntime.clear(p);
            MagicBullet.clearFor(p.getUUID());
            ModShieldSystem.clearFor(p);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        floor.forEach(h.getLevel()::setBlockAndUpdate);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen, h.getLevel().getServer());
        ModState.setEnabled(mod);
        TrainingMode.setEnabled(training);
        TrainingMode.setNoMana(noMana);
        TrainingMode.setNoCooldown(noCd);
    }

    /** Lane 0: 独立弹体追踪、己方缓时过滤、单次擦身标记与安全销毁（含技能弹体、魔法弹、原版箭矢）。 */
    private final class ProjectileEngineLane {
        final Vec3 origin = arenaFloor(0);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer ally = hero("hanze", Faction.GUARDIAN, origin.add(2, 0, 0));
        final ServerPlayer enemyShooter = hero("yike", Faction.DESTRUCTION, origin.add(0, 0, 8));
        final ServerPlayer enemyMage = hero("hanze", Faction.DESTRUCTION, origin.add(1.5, 0, 8));
        Arrow enemyArrow;
        UUID customEnemyFlight;
        UUID customAllyFlight;
        boolean verifiedQuery;
        boolean verifiedShatter;

        ProjectileEngineLane(int ignored) {
            learn(keheng, 4, 7); // E-A 迟界
            learn(enemyShooter, 2, 1); // Yike Q
            learn(ally, 2, 1); // Hanze Q
            aimAt(keheng, origin.add(0, 0, 4));
            SkillSystem.cast(keheng, 2);
            AbilityRuntime.confirm(keheng);
        }

        void step(int tick) {
            if (enemyArrow != null && !enemyArrow.isRemoved()) {
                enemyArrow.tick();
            }
            if (tick == 12) {
                aimAt(enemyMage, origin.add(1.5, 1.5, 0));
                MagicBullet.tryFire(enemyMage, enemyMage.getMainHandItem());
            }
            if (tick == 10) {
                // E-A 已展开在 origin + (0,0,4), 半径 3.5。发射敌方技能弹体、敌方魔法弹、敌方箭矢、友方技能弹体穿域。
                aimAt(enemyShooter, origin.add(0, 1.5, 0));
                var enemyCast = AbilityRuntime.context(enemyShooter, FirstGroupSkills.node("yike", 2));
                customEnemyFlight = enemyCast.actionProjectile(12, 0.5, 0.3, false, false,
                        (t, b) -> enemyCast.damage(t, 50, DamageCalc.Kind.MAGIC));

                enemyArrow = new Arrow(h.getLevel(), origin.x - 1.5, origin.y + 1.5, origin.z + 6.5,
                        new ItemStack(Items.ARROW), null);
                enemyArrow.setOwner(enemyShooter);
                enemyArrow.setNoGravity(true);
                enemyArrow.setDeltaMovement(0, 0, -0.35);
                h.getLevel().addFreshEntity(enemyArrow);
                entities.add(enemyArrow);

                aimAt(ally, origin.add(2, 1.5, 6));
                var allyCast = AbilityRuntime.context(ally, FirstGroupSkills.node("hanze", 2));
                customAllyFlight = allyCast.actionProjectile(12, 0.5, 0.3, false, false,
                        (t, b) -> allyCast.damage(t, 50, DamageCalc.Kind.MAGIC));
            }
            if (tick == 15) {
                long now = h.getLevel().getGameTime();
                var slowed = KehengTimeFields.slowedEnemyProjectiles(keheng, now);
                h.assertTrue(slowed.size() == 3,
                        "Expected 3 slowed enemy projectiles (custom + magic bullet + arrow), excluding ally; got " + slowed.size());
                h.assertTrue(slowed.stream().noneMatch(p -> p.flightId().equals(customAllyFlight)),
                        "Ally projectile must not appear in slowedEnemyProjectiles");
                h.assertTrue(KehengTimeFields.activeCapturedProjectileCount(keheng, now) == 3,
                        "Active captured projectile count should equal 3");
                h.assertTrue(AbilityRuntime.markProjectileGrazed(customEnemyFlight, keheng.getUUID()),
                        "First graze mark succeeds");
                h.assertTrue(!AbilityRuntime.markProjectileGrazed(customEnemyFlight, keheng.getUUID()),
                        "Duplicate graze mark on same projectile is rejected");
                verifiedQuery = true;

                int shattered = 0;
                for (var proj : slowed) {
                    if (AbilityRuntime.shatterProjectile(proj.flightId())) shattered++;
                }
                h.assertTrue(shattered == 3, "All 3 slowed enemy projectiles must shatter safely; shattered=" + shattered);
                h.assertTrue(enemyArrow.isRemoved(), "Shattered vanilla arrow must be discarded");
                h.assertTrue(KehengTimeFields.slowedEnemyProjectiles(keheng, now).isEmpty(),
                        "Shattered projectiles must be immediately removed from registry");
                verifiedShatter = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedQuery && verifiedShatter, "ProjectileEngineLane completed");
            h.assertTrue(keheng.getHealth() == 10000, "Shattered enemy projectiles must never deal damage to Keheng");
        }
    }

    /** Lane 1: 英雄窃时（0.5s ICD）、W 1.5s / Q 0.75s CD 返还、破招双倍时痕、P-A 3 层爆裂与 2s 15% 加速。 */
    private final class HeroTimeTheftAndPassiveALane {
        final Vec3 origin = arenaFloor(1);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer target = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 2));
        boolean verifiedIcd, verifiedCounter, verifiedDetonation, verifiedHasteExpired;
        double baseSpeed;

        HeroTimeTheftAndPassiveALane(int ignored) {
            learn(keheng, 0, 5); // P-A 窃时错拍
            learn(keheng, 2, 1); // Q
            learn(keheng, 3, 1); // W
            learn(keheng, 4, 1); // E-A
            learn(target, 4, 1); // 供敌方原地蓄势/通道技能模拟
            baseSpeed = keheng.getAttributeValue(Attributes.MOVEMENT_SPEED);
            // 先给目标挂上迟针缓时，并设定 Q/W 处于冷却中
            var q = FirstGroupSkills.node("keheng", 2);
            var w = FirstGroupSkills.node("keheng", 3);
            KehengTimeFields.needle(AbilityRuntime.context(keheng, q), target, 0.85);
            PlayerDataProvider.get(keheng).setCooldown(q.getId(), 100);
            PlayerDataProvider.get(keheng).setCooldown(w.getId(), 200);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(keheng);
            if (tick == 2) {
                // 第一次普攻命中受缓时敌方英雄：触发窃时 -> W 返 30 刻、Q 返 15 刻、叠 1 层时痕
                int qBefore = d.getCooldown("keheng_chizhen");
                int wBefore = d.getCooldown("keheng_cuopaibu");
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                target.damageCooldownTime = 0;
                keheng.attack(target);
                h.assertTrue(d.getCooldown("keheng_cuopaibu") == wBefore - 30
                        && d.getCooldown("keheng_chizhen") == qBefore - 15,
                        "Hero Time Theft refunds W 1.5s (30t) and Q 0.75s (15t)");
                h.assertTrue(TimeTheft.marks(keheng, target, h.getLevel().getGameTime()) == 1,
                        "Normal Hero Time Theft adds 1 Time Mark");
            }
            if (tick == 5) {
                // 0.5s (10 ticks) ICD 内再次命中：不返 CD 也不再叠层
                int qBefore = d.getCooldown("keheng_chizhen");
                int wBefore = d.getCooldown("keheng_cuopaibu");
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                target.damageCooldownTime = 0;
                keheng.attack(target);
                h.assertTrue(d.getCooldown("keheng_cuopaibu") == wBefore
                        && d.getCooldown("keheng_chizhen") == qBefore,
                        "Hero Time Theft enforces 0.5s (10t) per-target ICD");
                h.assertTrue(TimeTheft.marks(keheng, target, h.getLevel().getGameTime()) == 1,
                        "ICD blocks extra Time Mark stacking");
                verifiedIcd = true;
            }
            if (tick == 12) {
                // 超过 10 刻 ICD 后，令目标处于蓄势状态再命中：直接叠 2 层时痕 -> 1+2=3 层立即引爆！
                var enemyCast = AbilityRuntime.context(target, FirstGroupSkills.node("tianxing", 4));
                enemyCast.windup(20, 0, () -> {});
                float hpBefore = target.getHealth();
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                target.damageCooldownTime = 0;
                keheng.attack(target);
                // 普攻 65 + P-A 5阶 S30 爆裂 (55 + 16*4 + 0.32*30 = 128.6)
                float loss = hpBefore - target.getHealth();
                h.assertTrue(Math.abs(loss - (65f + 128.6f)) < 5f,
                        "Counter-hit applies 2 marks and detonates 3-stack P-A burst; loss=" + loss);
                h.assertTrue(TimeTheft.marks(keheng, target, h.getLevel().getGameTime()) == 0,
                        "3-stack detonation consumes all marks");
                double speedNow = keheng.getAttributeValue(Attributes.MOVEMENT_SPEED);
                h.assertTrue(Math.abs(speedNow / baseSpeed - 1.15) < 0.01,
                        "P-A detonation grants +15% haste for 2s; ratio=" + (speedNow / baseSpeed));
                verifiedCounter = true;
                verifiedDetonation = true;
            }
            if (tick == 53) {
                // 12 + 40 = 52，53 刻加速到期
                double speedNow = keheng.getAttributeValue(Attributes.MOVEMENT_SPEED);
                h.assertTrue(Math.abs(speedNow - baseSpeed) < 0.001,
                        "P-A +15% haste expires after 2s (40 ticks)");
                verifiedHasteExpired = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedIcd && verifiedCounter && verifiedDetonation && verifiedHasteExpired,
                    "HeroTimeTheftAndPassiveALane completed");
        }
    }

    /** Lane 2: P-B 恒步时护 8s ICD、2.5s 护盾、域内窃时补 40% 盾与回 25 蓝（2s ICD）。 */
    private final class PassiveBSustainLane {
        final Vec3 origin = arenaFloor(2);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer target = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 2));
        boolean verifiedEnterShield, verifiedSustain, verifiedIcd, verifiedOutsideNoSustain;

        PassiveBSustainLane(int ignored) {
            learn(keheng, 1, 5); // P-B 恒步时护 rank 5 -> full shield = 75 + 18*4 + 0.3*30 = 156
            learn(keheng, 4, 1); // E-A
            PlayerDataProvider.get(keheng).setMana(500);
            aimAt(keheng, origin.add(0, 0, 1));
            SkillSystem.cast(keheng, 2);
            AbilityRuntime.confirm(keheng);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(keheng);
            if (tick == 12) {
                // E-A 已开启，keheng 在自己域内首次触发恒步护盾 156（持续 50 刻），CD 160 刻
                h.assertTrue(Math.abs(ModShieldSystem.value(keheng) - 156f) < 0.1f,
                        "P-B rank 5 grants 156 shield on field entry; got " + ModShieldSystem.value(keheng));
                h.assertTrue(d.getBuff("g1_keheng_step_cd") <= 160 && d.getBuff("g1_keheng_step_cd") > 140,
                        "P-B ICD is 8s (160 ticks)");
                // 模拟护盾承伤消耗掉 100 点，剩余 56
                ModShieldSystem.consume(keheng, 100f);
                d.setMana(500);
                verifiedEnterShield = true;
            }
            if (tick == 14) {
                // 域内窃时：应补充 40% * 156 = 62.4 护盾（56 + 62.4 = 118.4）并回复 25 蓝 -> 525
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                target.damageCooldownTime = 0;
                keheng.attack(target);
                h.assertTrue(Math.abs(ModShieldSystem.value(keheng) - 118.4f) < 0.2f,
                        "P-B sustain inside field replenishes 40% shield (62.4); got " + ModShieldSystem.value(keheng));
                h.assertTrue(Math.abs(d.getMana() - 525f) < 0.1f,
                        "P-B sustain restores 25 mana; got " + d.getMana());
                verifiedSustain = true;
            }
            if (tick == 26) {
                // 距 14 刻仅 12 刻 (< 2s / 40t sustain ICD)：再次窃时不再补盾回蓝
                float shieldBefore = ModShieldSystem.value(keheng);
                float manaBefore = d.getMana();
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                target.damageCooldownTime = 0;
                keheng.attack(target);
                h.assertTrue(Math.abs(ModShieldSystem.value(keheng) - shieldBefore) < 0.1f
                        && Math.abs(d.getMana() - manaBefore) < 0.1f,
                        "P-B sustain respects 2s (40t) ICD");
                verifiedIcd = true;
            }
            if (tick == 60) {
                // 走出自身领域外，即使命中受缓时敌人，也不触发域内补盾回蓝
                keheng.setPos(origin.add(0, 0, -6));
                target.setPos(origin.add(0, 0, -4));
                KehengTimeFields.needle(AbilityRuntime.context(keheng, FirstGroupSkills.node("keheng", 2)), target, 0.85);
                float manaBefore = d.getMana();
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                target.damageCooldownTime = 0;
                keheng.attack(target);
                h.assertTrue(Math.abs(d.getMana() - manaBefore) < 0.1f,
                        "P-B sustain requires Keheng to be inside own time field");
                verifiedOutsideNoSustain = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedEnterShield && verifiedSustain && verifiedIcd && verifiedOutsideNoSustain,
                    "PassiveBSustainLane completed");
        }
    }

    /** Lane 3: Q 穿己方缓时域加速 +25%、射程延至 15 格，命中域内敌人延长缓时 +0.5 秒并触发窃时。 */
    private final class QCalibrationLane {
        final Vec3 origin = arenaFloor(3);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer farTarget = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 14.0));
        final ServerPlayer kehengIn = hero("keheng", Faction.GUARDIAN, origin.add(8, 0, 0));
        final ServerPlayer inFieldTarget = hero("tianxing", Faction.DESTRUCTION, origin.add(8, 0, 5.0));
        boolean verifiedFarCalibratedHit, verifiedExtendedSlow, verifiedInFieldTheft;

        QCalibrationLane(int ignored) {
            learn(keheng, 0, 5);
            learn(keheng, 2, 1); // Q
            learn(keheng, 4, 7); // E-A
            learn(kehengIn, 0, 5);
            learn(kehengIn, 2, 1);
            learn(kehengIn, 3, 1);
            learn(kehengIn, 4, 7);

            // 在 origin + (0,0,3) 放置 E-A，供 Q 穿过并射中 14 格远（超过基础 12 格）的目标
            aimAt(keheng, origin.add(0, 0, 3));
            SkillSystem.cast(keheng, 2);
            AbilityRuntime.confirm(keheng);

            // 在 kehengIn 前方 (8, 0, 5) 放置 E-A 覆盖 inFieldTarget
            aimAt(kehengIn, origin.add(8, 0, 5));
            SkillSystem.cast(kehengIn, 2);
            AbilityRuntime.confirm(kehengIn);
        }

        void step(int tick) {
            if (tick == 11) {
                h.assertTrue(TimeTheft.marks(kehengIn, inFieldTarget, h.getLevel().getGameTime()) == 1,
                        "E-A opening applies 1 Time Mark before Q fires; marks="
                                + TimeTheft.marks(kehengIn, inFieldTarget, h.getLevel().getGameTime()));
            }
            if (tick == 12) {
                keheng.setYRot(0);
                keheng.setXRot(0);
                SkillSystem.cast(keheng, 0); // Q 穿过 (0,0,3) E-A 射向 z=14

                kehengIn.setYRot(0);
                kehengIn.setXRot(0);
                PlayerDataProvider.get(kehengIn).setCooldown("keheng_cuopaibu", 120);
                SkillSystem.cast(kehengIn, 0); // Q 命中处于 E-A 中的 inFieldTarget
            }
            if (tick == 24) {
                // Q 经过 4t 蓄势 + ~7t 飞行 (14 / (1.5*1.3) = 7.2t) 命中 14 格外目标
                h.assertTrue(farTarget.getHealth() < 10000,
                        "Calibrated Q reaches 14 blocks (beyond base 12); hp=" + farTarget.getHealth());
                verifiedFarCalibratedHit = true;

                // inFieldTarget 受 Q 命中，Q 在 16 刻进入场时挂上 25+10=35 刻迟针缓时并触发 1 次窃时（W 冷却至少返还 30 刻）
                var dIn = PlayerDataProvider.get(kehengIn);
                h.assertTrue(dIn.getCooldown("keheng_cuopaibu") <= 120 - 12 - 30,
                        "Q hitting enemy inside own field triggers Time Theft and refunds W 30t; cd=" + dIn.getCooldown("keheng_cuopaibu"));
                h.assertTrue(TimeTheft.marks(kehengIn, inFieldTarget, h.getLevel().getGameTime()) == 2,
                        "Q hitting enemy inside own field stacks +1 Time Mark (1 from E-A + 1 from Q = 2); marks="
                                + TimeTheft.marks(kehengIn, inFieldTarget, h.getLevel().getGameTime()));
                verifiedInFieldTheft = true;
            }
            if (tick == 48) {
                // Q 在约 18-19 刻命中 inFieldTarget，基础 25 刻 + 域内延长 10 刻 = 35 刻 -> 到 53 刻才结束
                // 即使此时把 inFieldTarget 移出 E-A 域外，迟针仍应持续到 53 刻（48 刻仍在缓时中）
                inFieldTarget.setPos(origin.add(8, 0, 12));
                KehengTimeFields.refreshActor(inFieldTarget);
                double rate = com.myriad.character.ability.ActionTime.multiplier(inFieldTarget.getUUID(), h.getLevel().getGameTime());
                h.assertTrue(rate < 1.0, "Q inside own field extends needle slow by +0.5s (+10 ticks); rate=" + rate);
                verifiedExtendedSlow = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedFarCalibratedHit && verifiedInFieldTheft && verifiedExtendedSlow,
                    "QCalibrationLane completed");
        }
    }

    /** Lane 4: W「错拍步」1.8 格擦过被己方缓时的敌方独立弹体 -> 返 W 1.5s / Q 0.75s CD、重置普攻后摇、P-A 叠层就绪（每弹限 1 次）。 */
    private final class WGrazeTheftLane {
        final Vec3 origin = arenaFloor(4);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer enemyShooter = hero("yike", Faction.DESTRUCTION, origin.add(1.2, 0, 6));
        final ServerPlayer dummy = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 7.5));
        UUID enemyFlight;
        final UUID bodyCollision = UUID.randomUUID();
        final UUID forwardCollision = UUID.randomUUID();
        boolean verifiedGraze, verifiedAttackReset, verifiedPrimedMark, verifiedSingleGrazePerFlight;

        WGrazeTheftLane(int ignored) {
            learn(keheng, 0, 5); // P-A
            learn(keheng, 2, 1); // Q
            learn(keheng, 3, 1); // W
            learn(keheng, 4, 7); // E-A
            learn(enemyShooter, 2, 1);
            // 在 (1.2, 0, 3) 放置 E-A 减速弹体
            aimAt(keheng, origin.add(1.2, 0, 3));
            SkillSystem.cast(keheng, 2);
            AbilityRuntime.confirm(keheng);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(keheng);
            if (tick == 11) {
                // 发射一条沿 x=+1.2, z=6 -> z=-4 飞行的慢速敌弹（不会撞到沿 x=0 冲刺的 keheng，横向距离 1.2 <= 1.8）
                aimAt(enemyShooter, origin.add(1.2, 1.4, -4));
                var enemyCast = AbilityRuntime.context(enemyShooter, FirstGroupSkills.node("yike", 2));
                enemyFlight = enemyCast.actionProjectile(12, 0.25, 0.2, false, false,
                        (t, b) -> enemyCast.damage(t, 50, DamageCalc.Kind.MAGIC));
            }
            if (tick == 14) {
                // 消耗 keheng 的普攻（模拟进入普攻后摇），然后施放 Q 进入冷却，再施放 W 沿 x=0 向前冲刺 4.5 格擦弹
                try {
                    var ticker = net.minecraft.world.entity.LivingEntity.class.getDeclaredField("attackStrengthTicker");
                    ticker.setAccessible(true);
                    ticker.setInt(keheng, 1);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
                h.assertTrue(BasicAttackSystem.cooldownRemaining(keheng) > 0, "Basic attack is initially recovering");
                d.setCooldown("keheng_chizhen", 100);
                keheng.setYRot(0);
                keheng.setXRot(0);
                AbilityRuntime.registerProjectile(bodyCollision, enemyShooter, h.getLevel(),
                        keheng.getBoundingBox().getCenter(), () -> {});
                AbilityRuntime.registerProjectile(forwardCollision, enemyShooter, h.getLevel(),
                        keheng.getBoundingBox().getCenter().add(0, 0, .8), () -> {});
                SkillSystem.cast(keheng, 1); // W 冲刺
                h.assertTrue(d.getCooldown("keheng_chizhen") == 100,
                        "Collinear projectiles do not grant a graze before movement");
            }
            if (tick == 19) {
                // W 冲刺完成，应已触发 1 次擦弹窃时：
                // 1) W 初始 280 - 5t - 30t 返还 = 245t; Q 100 - 5t - 15t 返还 = 80t
                h.assertTrue(d.getCooldown("keheng_cuopaibu") <= 246 && d.getCooldown("keheng_cuopaibu") >= 243,
                        "W graze refunds 1.5s (30t) W CD; cd=" + d.getCooldown("keheng_cuopaibu"));
                h.assertTrue(d.getCooldown("keheng_chizhen") <= 81 && d.getCooldown("keheng_chizhen") >= 78,
                        "W graze refunds 0.75s (15t) Q CD; cd=" + d.getCooldown("keheng_chizhen"));
                verifiedGraze = true;

                // 2) 重置普攻后摇
                h.assertTrue(BasicAttackSystem.cooldownRemaining(keheng) == 0,
                        "W graze resets basic attack recovery; remaining=" + BasicAttackSystem.cooldownRemaining(keheng));
                verifiedAttackReset = true;

                // 3) 同一枚弹体不能再被擦弹一次
                h.assertTrue(!AbilityRuntime.markProjectileGrazed(enemyFlight, keheng.getUUID()),
                        "Same projectile cannot be grazed twice");
                h.assertTrue(AbilityRuntime.markProjectileGrazed(bodyCollision, keheng.getUUID())
                                && AbilityRuntime.markProjectileGrazed(forwardCollision, keheng.getUUID()),
                        "Projectiles through the starting body or directly ahead were never grazed");
                AbilityRuntime.untrackProjectile(bodyCollision);
                AbilityRuntime.untrackProjectile(forwardCollision);
                verifiedSingleGrazePerFlight = true;

                // 4) 下一次普攻命中处于 E-A 中的敌方英雄额外附带 +1 层时痕（普通英雄窃时 1 层 + 擦弹附带 1 层 = 2 层）
                keheng.setPos(origin.add(0, 0, 4.0));
                dummy.setPos(origin.add(0, 0, 5.0));
                KehengTimeFields.refreshActor(dummy);
                aimAt(keheng, dummy.getBoundingBox().getCenter());
                dummy.damageCooldownTime = 0;
                keheng.attack(dummy);
                h.assertTrue(TimeTheft.marks(keheng, dummy, h.getLevel().getGameTime()) == 2,
                        "W graze primes +1 extra Time Mark on next hit (1+1=2); marks="
                                + TimeTheft.marks(keheng, dummy, h.getLevel().getGameTime()));
                verifiedPrimedMark = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedGraze && verifiedAttackReset && verifiedSingleGrazePerFlight && verifiedPrimedMark,
                    "WGrazeTheftLane completed");
        }
    }

    /** Lane 5: E-B「随行秒域」自然结束每层时痕 +15% 伤、震碎悬停敌弹转 20 护盾/枚（上限 3 枚即 60 盾，持续 2.5s）；主动取消无收尾伤也无碎弹。 */
    private final class FollowingSecondLane {
        final Vec3 origin = arenaFloor(5);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer target = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 1.5));
        final ServerPlayer shooter = hero("yike", Faction.DESTRUCTION, origin.add(1.2, 0, 3.2));
        final ServerPlayer kehengCancel = hero("keheng", Faction.GUARDIAN, origin.add(10, 0, 0));
        final ServerPlayer cancelTarget = hero("tianxing", Faction.DESTRUCTION, origin.add(10, 0, 1.5));
        final ServerPlayer cancelShooter = hero("yike", Faction.DESTRUCTION, origin.add(10, 0, 5.5));
        float hpBeforeEnd;
        int marksBeforeEnd;
        boolean verifiedNaturalBoostAndShield, verifiedShieldExpired, verifiedCancelSkipped;

        FollowingSecondLane(int ignored) {
            learn(keheng, 0, 5); // P-A
            learn(keheng, 5, 1); // E-B rank 1: 5t windup + 50t follow, base damage 90+0.5*30=105
            learn(shooter, 2, 1);
            learn(kehengCancel, 0, 5);
            learn(kehengCancel, 5, 1);
            learn(cancelShooter, 2, 1);
            SkillSystem.cast(keheng, 2);
            SkillSystem.cast(kehengCancel, 2);
        }

        void step(int tick) {
            long now = h.getLevel().getGameTime();
            // E-B 5t 蓄势 -> 第 6 刻展开。在 10 刻与 47 刻普攻叠加 2 层时痕（未满 3 层不引爆，且 55-47=8 < 10t ICD，收尾爆裂不额外叠层）
            if (tick == 10 || tick == 47) {
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                target.damageCooldownTime = 0;
                keheng.attack(target);
            }
            if (tick == 12) {
                // 取消分组：在随行域外沿向内发射 1 枚慢速敌弹，然后第 15 刻主动二段关闭
                aimAt(cancelShooter, origin.add(10, 1.5, 0));
                var cCast = AbilityRuntime.context(cancelShooter, FirstGroupSkills.node("yike", 2));
                cCast.actionProjectile(14, 0.25, 0.15, false, false,
                        (t, b) -> cCast.damage(t, 40, DamageCalc.Kind.MAGIC));
            }
            if (tick == 15) {
                float cancelHpBefore = cancelTarget.getHealth();
                SkillSystem.cast(kehengCancel, 2); // 二段提前取消
                h.assertTrue(cancelTarget.getHealth() == cancelHpBefore,
                        "Early E-B cancel deals no ending damage");
                h.assertTrue(ModShieldSystem.value(kehengCancel) < 1.0f,
                        "Early E-B cancel does not shatter projectiles for shield; shield=" + ModShieldSystem.value(kehengCancel));
                verifiedCancelSkipped = true;
            }
            // 在 44..47 刻向 keheng 随行域 (半径 3) 内发射 4 枚慢速敌弹，确保第 55 刻自然结束时 4 枚均在域内（测试 3 枚上限）
            if (tick >= 44 && tick <= 47) {
                int idx = tick - 44;
                aimAt(shooter, origin.add(1.2 + (idx - 1.5) * 0.25, 0.8, -2.0));
                var sCast = AbilityRuntime.context(shooter, FirstGroupSkills.node("yike", 2));
                sCast.actionProjectile(14, 0.20, 0.15, false, false,
                        (t, b) -> sCast.damage(t, 40, DamageCalc.Kind.MAGIC));
            }
            if (tick == 54) {
                marksBeforeEnd = TimeTheft.marks(keheng, target, now);
                h.assertTrue(marksBeforeEnd == 2, "Expected 2 Time Marks before E-B ends; got " + marksBeforeEnd);
                hpBeforeEnd = target.getHealth();
            }
            if (tick == 56) {
                // 自然收尾伤害：105 * (1 + 2*0.15) = 136.5，且不消耗时痕；4 枚敌弹全震碎但上限计 3 枚 -> 60 护盾
                float loss = hpBeforeEnd - target.getHealth();
                h.assertTrue(Math.abs(loss - 136.5f) < 2.0f,
                        "E-B natural end deals +15% per Time Mark (105*1.3=136.5); loss=" + loss);
                h.assertTrue(TimeTheft.marks(keheng, target, now) == 2,
                        "E-B does not consume Time Marks");
                float shield = ModShieldSystem.value(keheng);
                h.assertTrue(Math.abs(shield - 60.0f) < 1.0f,
                        "E-B shatters 4 projectiles capped at 3 -> 60 shield; shield=" + shield);
                h.assertTrue(KehengTimeFields.slowedEnemyProjectiles(keheng, now).isEmpty(),
                        "All 4 enemy projectiles inside E-B must be shattered");
                verifiedNaturalBoostAndShield = true;
            }
            if (tick == 107) {
                float shield = ModShieldSystem.value(keheng);
                h.assertTrue(shield < 1.0f, "E-B shatter shield expires after 2.5s (50 ticks); shield=" + shield);
                verifiedShieldExpired = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedNaturalBoostAndShield && verifiedShieldExpired && verifiedCancelSkipped,
                    "FollowingSecondLane completed");
        }
    }

    /** Lane 6: R-A「一秒之外」每 2 跳叠 1 层时痕、6 跳完整命中，终幕湮灭域内悬停敌弹（上限 4 枚，每枚追加 35+18%S 爆伤）。 */
    private final class BeyondOneSecondLane {
        final Vec3 origin = arenaFloor(6);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer target = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 5));
        final ServerPlayer shooter = hero("yike", Faction.DESTRUCTION, origin.add(0, 0, 12));
        float hpBeforeFinale;
        boolean verifiedTwoPulseMark, verifiedFourPulseMark, verifiedFinaleShatter;

        BeyondOneSecondLane(int ignored) {
            learn(keheng, 0, 5); // P-A (S=30 -> pulse=27.6, P-A=64.6, shatter=40.4)
            learn(keheng, 6, 1); // R-A rank 1: 13t warning + 60t duration (pulses at 23,33,43,53,63,73)
            learn(shooter, 2, 1);
            aimAt(keheng, origin.add(0, 0, 5));
            SkillSystem.cast(keheng, 3);
            AbilityRuntime.confirm(keheng);
        }

        void step(int tick) {
            long now = h.getLevel().getGameTime();
            if (tick == 24) {
                h.assertTrue(TimeTheft.marks(keheng, target, now) == 0,
                        "1 R-A pulse does not stack a Time Mark yet");
            }
            if (tick == 34) {
                h.assertTrue(TimeTheft.marks(keheng, target, now) == 1,
                        "2 R-A pulses stack 1 Time Mark; marks=" + TimeTheft.marks(keheng, target, now));
                verifiedTwoPulseMark = true;
            }
            if (tick == 54) {
                h.assertTrue(TimeTheft.marks(keheng, target, now) == 2,
                        "4 R-A pulses stack 2 Time Marks; marks=" + TimeTheft.marks(keheng, target, now));
                verifiedFourPulseMark = true;
            }
            if (tick >= 58 && tick <= 62) {
                // 在第 73 刻终幕前从 z=12 向穹层 (0,0,5) 射入 5 枚敌弹，第 73 刻时全部已深入穹层内，测试上限计 4 枚
                int idx = tick - 58;
                aimAt(shooter, origin.add((idx - 2) * 0.45, 0.8, 3.0));
                var sCast = AbilityRuntime.context(shooter, FirstGroupSkills.node("yike", 2));
                sCast.actionProjectile(14, 0.20, 0.15, false, false,
                        (t, b) -> sCast.damage(t, 40, DamageCalc.Kind.MAGIC));
            }
            if (tick == 72) {
                hpBeforeFinale = target.getHealth();
            }
            if (tick == 74) {
                // 第 73 刻：第 6 跳(27.6) + 第 3 层时痕 P-A(5阶, S=30) 爆裂(128.6) + 4 枚湮灭时爆(4 * 40.4 = 161.6) = 317.8
                float loss = hpBeforeFinale - target.getHealth();
                float expected = 27.6f + 128.6f + 4 * 40.4f;
                h.assertTrue(Math.abs(loss - expected) < 3.0f,
                        "R-A finale triggers 6th pulse + 3rd mark P-A + 4x shatter blast (" + expected + "); loss=" + loss);
                h.assertTrue(KehengTimeFields.slowedEnemyProjectiles(keheng, now).isEmpty(),
                        "All 5 enemy projectiles in R-A dome are annihilated at finale");
                verifiedFinaleShatter = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedTwoPulseMark && verifiedFourPulseMark && verifiedFinaleShatter,
                    "BeyondOneSecondLane completed");
        }
    }

    /** Lane 7: R-B「终刻贯穿」远程斩爆通道悬停敌弹（+15%/枚上限 4 + 2.5 格溅射）与纯近战消耗时痕处决（+45+22%S/层）。 */
    private final class FinalPenetrationLane {
        final Vec3 origin = arenaFloor(7);
        // Subcase A: 弹幕斩爆与 2.5 格溅射
        final ServerPlayer kehengRanged = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer corridorEnemy = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 5));
        final ServerPlayer splashEnemy = hero("tianxing", Faction.DESTRUCTION, origin.add(2.4, 0, 10.5));
        final ServerPlayer shooter = hero("yike", Faction.DESTRUCTION, origin.add(0, 0, 11.5));
        // Subcase B: 无弹体纯近战时痕处决
        final ServerPlayer kehengMelee = hero("keheng", Faction.GUARDIAN, origin.add(12, 0, 0));
        final ServerPlayer meleeEnemy = hero("tianxing", Faction.DESTRUCTION, origin.add(12, 0, 5));
        float rangedHpBefore, splashHpBefore, meleeHpBefore;
        boolean verifiedShatterBoostAndSplash, verifiedMeleeExecute;

        FinalPenetrationLane(int ignored) {
            learn(kehengRanged, 0, 5);
            learn(kehengRanged, 7, 1); // R-B rank 1: 330 + 1.35*30 = 370.5; splash=46
            learn(shooter, 2, 1);

            learn(kehengMelee, 1, 1); // P-B rank 1 so 3 marks stay stacked
            learn(kehengMelee, 7, 1); // R-B rank 1: mark execute = 45 + 0.22*30 = 51.6/层
        }

        void step(int tick) {
            long now = h.getLevel().getGameTime();
            if (tick == 1) {
                kehengRanged.setYRot(0);
                kehengRanged.setXRot(0);
                rangedHpBefore = corridorEnemy.getHealth();
                splashHpBefore = splashEnemy.getHealth();
                SkillSystem.cast(kehengRanged, 3); // R-B: 1t..17t

                // 先叠 3 层时痕在 meleeEnemy 身上，然后施放纯近战 R-B（无弹体）
                TimeTheft.addMarks(kehengMelee, meleeEnemy, 3, now);
                meleeHpBefore = meleeEnemy.getHealth();
                kehengMelee.setYRot(0);
                kehengMelee.setXRot(0);
                SkillSystem.cast(kehengMelee, 3);
            }
            if (tick == 10) {
                // 向通道内的 (0, 1.5, 10) 与 (0, 1.5, 5.5) 附近射入 5 枚悬停敌弹（第 10..12 刻发射以确保第 17 刻全部留在通道内）
                for (int i = 0; i < 3; i++) {
                    aimAt(shooter, origin.add((i - 1) * 0.4, 1.5, 9.5));
                    var c1 = AbilityRuntime.context(shooter, FirstGroupSkills.node("yike", 2));
                    c1.actionProjectile(14, 0.25, 0.15, false, false,
                            (t, b) -> c1.damage(t, 40, DamageCalc.Kind.MAGIC));
                }
            }
            if (tick == 13) {
                for (int i = 0; i < 2; i++) {
                    aimAt(shooter, origin.add((i - 0.5) * 0.5, 1.5, 5.5));
                    var c2 = AbilityRuntime.context(shooter, FirstGroupSkills.node("yike", 2));
                    c2.actionProjectile(14, 0.25, 0.15, false, false,
                            (t, b) -> c2.damage(t, 40, DamageCalc.Kind.MAGIC));
                }
            }
            if (tick == 18) {
                // R-B 在 17 刻斩出：
                // 1) 5 枚敌弹全被斩爆，上限计 4 枚 -> 主伤提高 +60%: 370.5 * 1.6 = 592.8（外加近处溅射）
                float rangedLoss = rangedHpBefore - corridorEnemy.getHealth();
                h.assertTrue(rangedLoss >= 592.0f,
                        "R-B shatters 5 projectiles capped at 4 (+60% main dmg >= 592.8); loss=" + rangedLoss);
                // 2) corridor 外 (2.4,0,10) 处敌人只吃前 3 枚在 z~10 处弹体的 2.5 格溅射（每枚 46，应至少吃 >= 46）
                float splashLoss = splashHpBefore - splashEnemy.getHealth();
                h.assertTrue(splashLoss >= 45.0f && splashLoss < 370.0f,
                        "Splash-only enemy outside corridor takes 2.5-block shatter splash without main strike; loss=" + splashLoss);
                h.assertTrue(KehengTimeFields.slowedEnemyProjectiles(kehengRanged, now).isEmpty(),
                        "All 5 corridor enemy projectiles are shattered by R-B");
                verifiedShatterBoostAndSplash = true;

                // 3) 纯近战无弹体：消耗 3 层时痕 -> 370.5 + 3*51.6 = 525.3
                float meleeLoss = meleeHpBefore - meleeEnemy.getHealth();
                h.assertTrue(Math.abs(meleeLoss - 525.3f) < 3.0f,
                        "Pure melee R-B consumes 3 marks for 370.5 + 3*51.6 = 525.3; loss=" + meleeLoss);
                h.assertTrue(TimeTheft.marks(kehengMelee, meleeEnemy, now) == 0,
                        "R-B execute consumes all Time Marks on slowed hero in corridor");
                verifiedMeleeExecute = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedShatterBoostAndSplash && verifiedMeleeExecute,
                    "FinalPenetrationLane completed");
        }
    }

    /** Lane 8: 生命周期清理（死亡/换角/clear）与 ADR 0001 真实时间冷却回归校验。 */
    private final class LifecycleAndAdr0001Lane {
        final Vec3 origin = arenaFloor(8);
        final ServerPlayer enemyKeheng = hero("keheng", Faction.DESTRUCTION, origin);
        final ServerPlayer slowedHero = hero("keheng", Faction.GUARDIAN, origin.add(0, 0, 2));
        int cdAtStart;
        boolean verifiedAdr0001Cooldown, verifiedCleanup;

        LifecycleAndAdr0001Lane(int ignored) {
            learn(enemyKeheng, 4, 7); // E-A
            learn(slowedHero, 2, 1);  // Q
            learn(slowedHero, 0, 1);  // P-B
            // 敌方刻衡对 slowedHero 挂上极强迟针缓时 (0.35 倍率)
            KehengTimeFields.needle(AbilityRuntime.context(enemyKeheng, FirstGroupSkills.node("keheng", 2)), slowedHero, 0.35);
            PlayerDataProvider.get(slowedHero).setCooldown("keheng_chizhen", 80);
            cdAtStart = PlayerDataProvider.get(slowedHero).getCooldown("keheng_chizhen");

            // enemyKeheng 展开 E-A 并给 slowedHero 上时痕，后续在第 25 刻清理 enemyKeheng 验证清理完整
            aimAt(enemyKeheng, origin.add(0, 0, 2));
            SkillSystem.cast(enemyKeheng, 2);
            AbilityRuntime.confirm(enemyKeheng);
            TimeTheft.addMarks(enemyKeheng, slowedHero, 2, h.getLevel().getGameTime());
        }

        void step(int tick) {
            long now = h.getLevel().getGameTime();
            if (tick == 20) {
                // ADR 0001：虽处于 0.35 局部缓时下，真实时间冷却 20 刻后仍应精确下降 20 刻
                double rate = ActionTime.multiplier(slowedHero.getUUID(), now);
                h.assertTrue(rate < 0.5, "Hero is under strong ActionTime slow; rate=" + rate);
                int cdNow = PlayerDataProvider.get(slowedHero).getCooldown("keheng_chizhen");
                h.assertTrue(cdNow == cdAtStart - 20,
                        "ADR 0001: cooldowns must still tick at 20 real ticks/s under slow; expected=" + (cdAtStart - 20) + " got=" + cdNow);
                verifiedAdr0001Cooldown = true;
            }
            if (tick == 25) {
                AbilityRuntime.clear(enemyKeheng);
                KehengTimeFields.tick(h.getLevel());
                h.assertTrue(TimeTheft.marks(enemyKeheng, slowedHero, now) == 0,
                        "AbilityRuntime.clear removes Time Marks owned by cleared Keheng");
                h.assertTrue(!KehengTimeFields.isActorSlowedBy(enemyKeheng, slowedHero, now),
                        "AbilityRuntime.clear removes active fields/needles owned by cleared Keheng");
                verifiedCleanup = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedAdr0001Cooldown && verifiedCleanup,
                    "LifecycleAndAdr0001Lane completed");
        }
    }
}
