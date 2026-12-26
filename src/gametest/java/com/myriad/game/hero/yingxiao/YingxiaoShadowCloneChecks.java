package com.myriad.game.hero.yingxiao;

import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.character.CharacterType;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.yingxiao.DeathMark;
import com.myriad.character.skills.yingxiao.ShadowClones;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.yingxiao.NightVfxGeometry;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 影刹·夜影（yingxiao）重做专项 GameTest：影分身双影背刺 × 死影印记回影爆杀。 */
public final class YingxiaoShadowCloneChecks {
    private static final int TOTAL_TICKS = 160;

    private final GameTestHelper h;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final Map<BlockPos, BlockState> floor = new LinkedHashMap<>();
    private final boolean mod = ModState.isEnabled();
    private final boolean training = TrainingMode.isEnabled();
    private final boolean noMana = TrainingMode.isNoMana();
    private final boolean noCd = TrainingMode.isNoCooldown();
    private final boolean naturalRegen;
    private boolean done;

    private YingxiaoShadowCloneChecks(GameTestHelper h) {
        this.h = h;
        this.naturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new YingxiaoShadowCloneChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());

        try {
            var lifecycleLane = new CloneLifecycleLane(0);
            var stealthAndPassivesLane = new StealthAndPassivesLane(1);
            var deathMarkLane = new DeathMarkLane(2);
            var daggerLane = new DaggerSynchronizationLane(3);
            var dashClonesLane = new DashClonesLane(4);
            var ultClonesLane = new UltimateClonesLane(5);
            var cues = new CueLane(6);
            for (int tick = 1; tick <= TOTAL_TICKS; tick++) {
                final int elapsed = tick;
                h.runAfterDelay(tick, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer p : players) {
                            if (AbilityRuntime.moving(p)) {
                                Vec3 motion = p.getDeltaMovement();
                                p.setDeltaMovement(Vec3.ZERO);
                                p.doTick();
                                p.move(MoverType.SELF, motion);
                                p.setDeltaMovement(motion);
                            } else {
                                p.doTick();
                            }
                            PlayerDataProvider.onPlayerTick(p);
                        }
                        lifecycleLane.step(elapsed);
                        stealthAndPassivesLane.step(elapsed);
                        deathMarkLane.step(elapsed);
                        daggerLane.step(elapsed);
                        dashClonesLane.step(elapsed);
                        ultClonesLane.step(elapsed);
                        cues.step(elapsed);
                        if (elapsed == TOTAL_TICKS) {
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
        } catch (Throwable failure) {
            cleanup();
            throw failure;
        }
    }

    /** 切片 1：常规 1 影 FIFO 覆盖、4.5s (90 真实刻) 到期、R 期临时上限 2、HUD 同步与死亡/换角清理。 */
    private final class CloneLifecycleLane {
        private final Vec3 origin;
        private final ServerPlayer actor;
        private int firstId;
        private int secondId;
        private int ultId;

        CloneLifecycleLane(int index) {
            origin = prepareLane(index);
            actor = spawnHero("yingxiao", origin, Faction.GUARDIAN, 20);
        }

        void step(int tick) {
            var data = PlayerDataProvider.get(actor);
            if (tick == 1) {
                var first = ShadowClones.spawnRegular(actor, origin.add(0, 0, 1));
                h.assertTrue(first != null, "Regular shadow clone spawns at legal ground");
                firstId = first.id();
                h.assertTrue(ShadowClones.count(actor) == 1 && ShadowClones.cap(actor) == 1,
                        "Regular clone count=1 and cap=1");
                h.assertTrue(data.getBuff(ShadowClones.BUFF_COUNT) == 1
                        && data.getBuff(ShadowClones.BUFF_CAP) == 1
                        && data.getBuff(ShadowClones.BUFF_TTL) == ShadowClones.REGULAR_TICKS,
                        "HUD counters reflect 1/1 and 90-tick TTL");

                var second = ShadowClones.spawnRegular(actor, origin.add(0, 0, 3));
                h.assertTrue(second != null && second.id() != firstId, "Second regular clone replaces first");
                secondId = second.id();
                h.assertTrue(ShadowClones.count(actor) == 1 && !ShadowClones.isAlive(actor, firstId)
                        && ShadowClones.isAlive(actor, secondId), "FIFO overwrite evicts first regular clone");

                var ult = ShadowClones.spawnUltimate(actor, origin.add(2, 0, 0), new Vec3(0, 0, 1));
                h.assertTrue(ult != null, "Ultimate clone spawns alongside regular clone");
                ultId = ult.id();
                h.assertTrue(ShadowClones.count(actor) == 2 && ShadowClones.cap(actor) == 2
                        && data.getBuff(ShadowClones.BUFF_COUNT) == 2
                        && data.getBuff(ShadowClones.BUFF_CAP) == 2,
                        "Ultimate period allows temporary cap 2 (1 regular + 1 ultimate)");
                var snap = ShadowClones.snapshotFor(actor, actor, 1L);
                h.assertTrue(snap.valid() && snap.clones().size() == 2
                                && snap.ownerId() == actor.getId() && snap.ownerUuid().equals(actor.getUUID()),
                        "Shadow clone translucent-player snapshot carries both active clones");
                var buf = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
                try {
                    com.myriad.network.payload.ShadowClonesPayload.CODEC.encode(buf, snap);
                    h.assertTrue(snap.equals(com.myriad.network.payload.ShadowClonesPayload.CODEC.decode(buf)),
                            "ShadowClonesPayload wire roundtrip matches exactly");
                } finally {
                    buf.release();
                }
            }
            if (tick == 90) {
                h.assertTrue(ShadowClones.isAlive(actor, secondId), "Regular clone remains alive before 90 ticks elapse");
            }
            if (tick == 92) {
                h.assertTrue(!ShadowClones.isAlive(actor, secondId) && ShadowClones.isAlive(actor, ultId),
                        "Regular clone expires at 4.5s (90 ticks) while 5s ultimate clone stays alive");
                h.assertTrue(ShadowClones.count(actor) == 1 && ShadowClones.cap(actor) == 2,
                        "While ultimate clone survives, cap remains 2 and count drops to 1");
            }
            if (tick == 95) {
                ShadowClones.spawnRegular(actor, origin.add(0, 0, 2));
                h.assertTrue(ShadowClones.count(actor) == 2, "Can respawn regular clone alongside ultimate clone");
                AbilityRuntime.clear(actor);
                h.assertTrue(ShadowClones.count(actor) == 0
                        && data.getBuff(ShadowClones.BUFF_COUNT) == 0
                        && data.getBuff(ShadowClones.BUFF_TTL) == 0,
                        "Lifecycle clear removes all clones and resets HUD state");
            }
        }
    }

    /** 切片 2A：W 破隐自动留影（自然到期不留影）、P-A 影分身背刺增伤+4s ICD移速、P-B 6s ICD+分身50%孤影补伤。 */
    private final class StealthAndPassivesLane {
        private final Vec3 origin;
        private final ServerPlayer actorPa, targetPa, actorPb, targetPb, actorNatural;
        private double baseMoveSpeed;

        StealthAndPassivesLane(int index) {
            origin = prepareLane(index);
            actorPa = spawnHero("yingxiao", origin, Faction.GUARDIAN, 20);
            targetPa = spawnHero("tianxing", origin.add(0, 0, 3), Faction.DESTRUCTION, 20);
            targetPa.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);

            actorPb = spawnHero("yingxiao", origin.add(0, 0, 8), Faction.GUARDIAN, 1);
            targetPb = spawnHero("tianxing", origin.add(0, 0, 11), Faction.DESTRUCTION, 1);
            targetPb.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);

            actorNatural = spawnHero("yingxiao", origin.add(0, 0, -4), Faction.GUARDIAN, 1);
        }

        void step(int tick) {
            if (tick == 1) {
                var dPa = PlayerDataProvider.get(actorPa);
                dPa.setSkillLevel("g1_yingxiao_pa", 5); // +42%
                dPa.setSkillLevel("g1_yingxiao_n2", 1); // 5s = 100t
                baseMoveSpeed = actorPa.getAttributeValue(Attributes.MOVEMENT_SPEED);
                SkillSystem.cast(actorPa, CharacterType.SLOT_W);
                h.assertTrue(actorPa.hasEffect(MobEffects.INVISIBILITY) && ShadowClones.count(actorPa) == 0,
                        "W enters invisibility without immediately spawning a clone");

                // Natural expiry check: cast W on actorNatural
                PlayerDataProvider.get(actorNatural).setSkillLevel("g1_yingxiao_n2", 1);
                SkillSystem.cast(actorNatural, CharacterType.SLOT_W);
                h.assertTrue(actorNatural.hasEffect(MobEffects.INVISIBILITY), "Natural W actor starts invisible");
            }
            if (tick == 5) {
                // Taking damage does not break stealth or spawn clone
                DamageCalc.dealSkillDamage(targetPa, actorPa, 10, DamageCalc.Kind.PHYSICAL, 0);
                h.assertTrue(actorPa.hasEffect(MobEffects.INVISIBILITY) && ShadowClones.count(actorPa) == 0,
                        "Taking damage does not break W stealth or spawn clone");

                // Active basic attack breaks stealth and leaves 4.5s regular clone
                actorPa.setPos(origin.add(0, 0, 1.8));
                actorPa.setYRot(0);
                targetPa.setYRot(180); // facing actorPa (frontal hit, no backstab)
                try {
                    var ticker = LivingEntity.class.getDeclaredField("attackStrengthTicker");
                    ticker.setAccessible(true);
                    ticker.setInt(actorPa, 200);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
                actorPa.attack(targetPa);
                h.assertTrue(!actorPa.hasEffect(MobEffects.INVISIBILITY) && ShadowClones.count(actorPa) == 1,
                        "Active basic attack breaks W stealth and spawns 1 regular clone at break point");

                // Clone positioned behind targetPa triggers P-A +42% and 1.5s +15% haste (4s ICD)
                Vec3 behindPos = targetPa.position().add(0, 0, 2); // target faces -Z (180), so +Z is behind!
                float before = targetPa.getHealth();
                var qCast = AbilityRuntime.context(actorPa, FirstGroupSkills.node("yingxiao", 2));
                ShadowClones.withCloneOrigin(behindPos, () -> qCast.damageRapid(targetPa, 100, DamageCalc.Kind.PHYSICAL));
                double dealt = before - targetPa.getHealth();
                h.assertTrue(Math.abs(dealt - 142.0) < 0.05,
                        "Clone attack from target rear 120° sector gets rank-5 P-A +42%: got " + dealt);
                h.assertTrue(actorPa.getAttributeValue(Attributes.MOVEMENT_SPEED) > baseMoveSpeed * 1.14,
                        "First backstab triggers +15% haste (note W haste already active; total >= 1.15)");
            }
            if (tick == 10) {
                // P-B: isolated enemy hero body hit -> 100% (37.5 at Lv1 0-buy) + clone hit -> independent 50% (18.75)
                var dPb = PlayerDataProvider.get(actorPb);
                dPb.setSkillLevel("g1_yingxiao_pb", 1);
                var qCast = AbilityRuntime.context(actorPb, FirstGroupSkills.node("yingxiao", 2));
                float hp0 = targetPb.getHealth();
                qCast.damageRapid(targetPb, 10, DamageCalc.Kind.PHYSICAL);
                double bodyLoss = hp0 - targetPb.getHealth();
                h.assertTrue(Math.abs(bodyLoss - 47.5) < 0.05, "P-B body hit adds 37.5 -> 47.5; got " + bodyLoss);

                // Second body hit within 6s ICD adds no P-B bonus
                float hp1 = targetPb.getHealth();
                qCast.damageRapid(targetPb, 10, DamageCalc.Kind.PHYSICAL);
                h.assertTrue(Math.abs((hp1 - targetPb.getHealth()) - 10.0) < 0.05,
                        "Second body hit within 6s ICD does not re-trigger P-B");

                // Clone hit within same 6s window triggers independent 50% P-B bonus (18.75)
                float hp2 = targetPb.getHealth();
                ShadowClones.withCloneOrigin(origin.add(0, 0, 13), () -> qCast.damageRapid(targetPb, 10, DamageCalc.Kind.PHYSICAL));
                double cloneLoss = hp2 - targetPb.getHealth();
                h.assertTrue(Math.abs(cloneLoss - 28.75) < 0.05,
                        "P-B clone skill hit triggers independent 50% bonus (10 + 18.75 = 28.75); got " + cloneLoss);
            }
            if (tick == 104) {
                h.assertTrue(!actorNatural.hasEffect(MobEffects.INVISIBILITY) && ShadowClones.count(actorNatural) == 0,
                        "Natural W stealth expiry does not spawn a shadow clone");
            }
            if (tick == 130) {
                // Both cooldowns have expired. A second opponent inside the radius suppresses the proc.
                targetPa.setPos(targetPb.position().add(3.9, 0, 0));
                var qCast = AbilityRuntime.context(actorPb, FirstGroupSkills.node("yingxiao", 2));
                float before = targetPb.getHealth();
                qCast.damageRapid(targetPb, 10, DamageCalc.Kind.PHYSICAL);
                h.assertTrue(Math.abs(before - targetPb.getHealth() - 10) < .05,
                        "A second enemy 3.9 blocks away suppresses isolation");
            }
            if (tick == 132) {
                targetPa.setPos(targetPb.position().add(4.1, 0, 0));
                // The rejected proc did not consume the ready cooldown.
                var qCast = AbilityRuntime.context(actorPb, FirstGroupSkills.node("yingxiao", 2));
                float hp3 = targetPb.getHealth();
                qCast.damageRapid(targetPb, 10, DamageCalc.Kind.PHYSICAL);
                h.assertTrue(Math.abs((hp3 - targetPb.getHealth()) - 47.5) < 0.05,
                        "P-B 6s (120-tick) per-target ICD resets after 120 ticks");
            }
        }
    }

    /** 切片 2B：R-A「死影印记」3s 蓄伤（28%/34%/40% + 背击 +15%）、HUD 同步与到期爆裂。 */
    private final class DeathMarkLane {
        private final Vec3 origin;
        private final ServerPlayer actorNoBack, targetNoBack, actorBack, targetBack;

        DeathMarkLane(int index) {
            origin = prepareLane(index);
            actorNoBack = spawnHero("yingxiao", origin, Faction.GUARDIAN, 20);
            targetNoBack = spawnHero("tianxing", origin.add(0, 0, 3), Faction.DESTRUCTION, 20);
            targetNoBack.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
            targetNoBack.getAttribute(ModAttributes.MAGIC_RESISTANCE).setBaseValue(0);

            actorBack = spawnHero("yingxiao", origin.add(0, 0, 8), Faction.GUARDIAN, 20);
            targetBack = spawnHero("tianxing", origin.add(0, 0, 11), Faction.DESTRUCTION, 20);
            targetBack.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        }

        void step(int tick) {
            if (tick == 1) {
                // Face each other (no backstab) for actorNoBack
                actorNoBack.setYRot(0);
                targetNoBack.setYRot(180);
                PlayerDataProvider.get(actorNoBack).setSkillLevel("g1_yingxiao_ua", 1); // 28%
                DeathMark.apply(actorNoBack, targetNoBack, 1);

                // actorBack behind targetBack -> +15% -> 40% + 15% = 55% at rank 3
                actorBack.setYRot(0);
                targetBack.setYRot(0);
                PlayerDataProvider.get(actorBack).setSkillLevel("g1_yingxiao_ua", 3); // 40%
                DeathMark.apply(actorBack, targetBack, 3);

                var dNo = PlayerDataProvider.get(actorNoBack);
                h.assertTrue(dNo.getBuff(DeathMark.BUFF_TTL) == DeathMark.DURATION_TICKS,
                        "DeathMark syncs 60-tick HUD timer");
            }
            if (tick == 10) {
                var q1 = AbilityRuntime.context(actorNoBack, FirstGroupSkills.node("yingxiao", 2));
                q1.damageRapid(targetNoBack, 100, DamageCalc.Kind.PHYSICAL);
                // Magic/true damage must NOT charge DeathMark
                q1.damageRapid(targetNoBack, 100, DamageCalc.Kind.MAGIC);
                h.assertTrue(PlayerDataProvider.get(actorNoBack).getBuff(DeathMark.BUFF_STORED) == 28,
                        "Rank-1 DeathMark stores 28% of direct physical damage (28)");

                var q3 = AbilityRuntime.context(actorBack, FirstGroupSkills.node("yingxiao", 2));
                q3.damageRapid(targetBack, 100, DamageCalc.Kind.PHYSICAL); // from behind -> +15% -> 55%
                h.assertTrue(PlayerDataProvider.get(actorBack).getBuff(DeathMark.BUFF_BACKSTAB) == 1
                        && PlayerDataProvider.get(actorBack).getBuff(DeathMark.BUFF_STORED) == 55,
                        "Rank-3 DeathMark with backstab stores 55% (55) and flags backstab");
            }
            if (tick == 60) {
                h.assertTrue(DeathMark.isActive(actorNoBack, targetNoBack), "DeathMark active until tick 60");
            }
            if (tick == 62) {
                h.assertTrue(!DeathMark.isActive(actorNoBack, targetNoBack)
                        && PlayerDataProvider.get(actorNoBack).getBuff(DeathMark.BUFF_TTL) == 0,
                        "DeathMark expires after 60 ticks and clears HUD");
                h.assertTrue(Math.abs((targetNoBack.getMaxHealth() - targetNoBack.getHealth()) - 228.0) < 0.05,
                        "Target without backstab took 100 phys + 100 magic + 28 detonation = 228; lost="
                                + (targetNoBack.getMaxHealth() - targetNoBack.getHealth()));
                h.assertTrue(Math.abs((targetBack.getMaxHealth() - targetBack.getHealth()) - 155.0) < 0.05,
                        "Target with backstab took 100 phys + 55 detonation = 155; lost="
                                + (targetBack.getMaxHealth() - targetBack.getHealth()));
            }
        }
    }

    /** 切片 3：Q 主匕+影匕同步甩匕、18 格联动半径、独立背刺增伤、60%衰减与+0.5s减速、背刺返 Q 1.5s CD、风墙拦截与刻衡缓时。 */
    private final class DaggerSynchronizationLane {
        private final Vec3 origin;
        private final ServerPlayer actor, target, windActor, windTarget, windWallOwner;
        private final ServerPlayer slowActor, slowTarget, slowEnemy;
        private int initialCd;
        private boolean verifiedMultiHit;

        DaggerSynchronizationLane(int index) {
            origin = prepareLane(index);
            // Sub-lane A: main dagger (front) + 18-block rear clone (backstab + P-A) + out-of-range (>18) clone ignored
            actor = spawnHero("yingxiao", origin, Faction.GUARDIAN, 1);
            target = spawnHero("tianxing", origin.add(0, 0, 5), Faction.DESTRUCTION, 1);
            target.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);

            // Sub-lane B: Wind Wall intercepts clone dagger while main dagger hits
            windActor = spawnHero("yingxiao", origin.add(8, 0, 0), Faction.GUARDIAN, 1);
            windTarget = spawnHero("tianxing", origin.add(8, 0, 4), Faction.DESTRUCTION, 1);
            windTarget.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
            windWallOwner = spawnHero("sulan", origin.add(8, 0, 7), Faction.DESTRUCTION, 1);
            windWallOwner.setYRot(180);

            // Sub-lane C: Keheng ActionTime slows clone dagger
            slowActor = spawnHero("yingxiao", origin.add(-8, 0, 0), Faction.GUARDIAN, 1);
            slowTarget = spawnHero("tianxing", origin.add(-8, 0, 4), Faction.DESTRUCTION, 1);
            slowTarget.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
            slowEnemy = spawnHero("keheng", origin.add(-10, 0, 8), Faction.DESTRUCTION, 7);
        }

        void step(int tick) {
            if (tick == 1) {
                var d = PlayerDataProvider.get(actor);
                d.setSkillLevel("g1_yingxiao_pa", 1); // +10% backstab
                d.setSkillLevel("g1_yingxiao_n1", 1); // 61.5 base
                actor.setYRot(0);
                target.setYRot(180); // facing actor (so main dagger is frontal, clone at z=9 is behind target!)
                // First put an ultimate clone out of 18-block range (20 blocks away)
                ShadowClones.spawnUltimate(actor, origin.add(0, 0, 20), new Vec3(0, 0, -1));
                // Put a regular clone behind target at z=9 (9 blocks from actor <= 18, 4 blocks behind target)
                ShadowClones.spawnRegular(actor, origin.add(0, 0, 9));

                SkillSystem.cast(actor, CharacterType.SLOT_Q);
                initialCd = d.getCooldown("g1_yingxiao_n1");
                h.assertTrue(initialCd == 180, "Q starts at 180-tick cooldown before impact");

                // Sub-lane B setup: WindWall at z=7 facing -Z (wall moves toward z=5)
                var wd = PlayerDataProvider.get(windActor);
                wd.setSkillLevel("g1_yingxiao_n1", 1);
                windActor.setYRot(0);
                windTarget.setYRot(180);
                ShadowClones.spawnRegular(windActor, origin.add(8, 0, 10)); // behind wind wall at z=5
                WindWallSystem.createWall(windWallOwner, PlayerDataProvider.get(windWallOwner), 60, false);
                SkillSystem.cast(windActor, CharacterType.SLOT_Q);

                // Sub-lane C setup: Keheng slows projectiles around slowTarget
                var sd = PlayerDataProvider.get(slowActor);
                sd.setSkillLevel("g1_yingxiao_n1", 1);
                slowActor.setYRot(0);
                slowTarget.setYRot(180);
                ShadowClones.spawnRegular(slowActor, origin.add(-8, 0, 12)); // 8 blocks from slowTarget
                var keheng = PlayerDataProvider.get(slowEnemy);
                keheng.setSkillLevel("keheng_chijie", 7);
                var fieldSkill = FirstGroupSkills.node("keheng", 4);
                slowEnemy.setPos(origin.add(-10, 0, 8));
                slowEnemy.setYRot(-90);
                slowEnemy.setXRot(45);
                SkillSystem.cast(slowEnemy, CharacterType.SLOT_E);
                AbilityRuntime.confirm(slowEnemy);
            }
            if (tick == 12) {
                // Sub-lane A: main dagger (61.5, front) + 1 clone dagger (61.5 * 0.60 * 1.10 = 40.59, behind) = 102.09!
                // Out-of-range (20-block) clone must NOT fire a 3rd dagger.
                double loss = target.getMaxHealth() - target.getHealth();
                h.assertTrue(Math.abs(loss - 102.09) < 0.15,
                        "Q main (61.5) + linked rear clone (61.5*0.6*1.1=40.59) = 102.09; got " + loss);
                int cdNow = PlayerDataProvider.get(actor).getCooldown("g1_yingxiao_n1");
                h.assertTrue(cdNow == initialCd - 11 - 30,
                        "Backstab by clone dagger refunds Q cooldown by 30 ticks (1.5s); cd=" + cdNow);
                h.assertTrue(AbilityRuntime.isSlowed(target), "Target is slowed after Q impact");
                verifiedMultiHit = true;

                // Sub-lane B: Wind wall blocked the clone dagger -> only main dagger (61.5) hits
                double windLoss = windTarget.getMaxHealth() - windTarget.getHealth();
                h.assertTrue(Math.abs(windLoss - 61.5) < 0.1,
                        "Enemy wind wall intercepts clone shadow dagger; windLoss=" + windLoss);
            }
            if (tick == 25) {
                // Cast Q on slowActor after Keheng's 1s warning has opened the slow field around slowTarget
                SkillSystem.cast(slowActor, CharacterType.SLOT_Q);
            }
            if (tick == 30) {
                // 5 ticks after cast: main dagger (4 blocks away, outside/edge) has hit (61.5),
                // clone dagger (8 blocks inside slow field) is still delayed by Keheng field!
                double slowLossAt30 = slowTarget.getMaxHealth() - slowTarget.getHealth();
                h.assertTrue(Math.abs(slowLossAt30 - 61.5) < 0.1,
                        "Keheng time field slows shadow dagger flight so it has not hit yet at +5t; loss=" + slowLossAt30);
            }
            if (tick == 38) {
                // Should remain slowed at tick 38 because main hit at ~t=4 (until 34) + 10t extension (until 44)!
                h.assertTrue(verifiedMultiHit && AbilityRuntime.isSlowed(target),
                        "Multi-dagger hit extends Q slow by +0.5s (10 ticks) beyond 30 ticks");
            }
            if (tick == 46) {
                h.assertTrue(!AbilityRuntime.isSlowed(target), "Extended Q slow expires after 40 ticks");
            }
            if (tick == 50) {
                // By tick 50 (25 ticks after cast), slowed clone dagger has traversed the Keheng field and arrived
                double slowLossAt50 = slowTarget.getMaxHealth() - slowTarget.getHealth();
                h.assertTrue(Math.abs(slowLossAt50 - (61.5 + 61.5 * 0.60)) < 0.1,
                        "Slowed shadow dagger arrives inside Keheng field for 60% damage; loss=" + slowLossAt50);
            }
        }
    }

    /** 切片 4：E-A 起点留影 + 45% 顺劈残影 + 背刺返 2s CD；E-B 起点留影 + 4.5s 回影 + 禁锢禁回 + 1.5s 离开点残影 AoE 与 Q 联动。 */
    private final class DashClonesLane {
        private final Vec3 origin;
        private final ServerPlayer eaActor;
        private final ServerPlayer eaTarget;
        private final ServerPlayer ebActor;
        private final ServerPlayer ebTarget;
        private final ServerPlayer ebRetarget;
        private int eaInitialCd;
        private int ebRemnantId;

        DashClonesLane(int index) {
            this.origin = prepareLane(index);
            eaActor = spawnHero("yingxiao", origin, Faction.GUARDIAN, 1);
            eaTarget = spawnHero("tianxing", origin.add(0, 0, 4), Faction.DESTRUCTION, 1);
            eaTarget.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);

            ebActor = spawnHero("yingxiao", origin.add(8, 0, 0), Faction.GUARDIAN, 1);
            ebTarget = spawnHero("tianxing", origin.add(9.0, 0, 3), Faction.DESTRUCTION, 1);
            ebTarget.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
            ebRetarget = spawnHero("tianxing", origin.add(6.0, 0, 7.2), Faction.DESTRUCTION, 1);
            ebRetarget.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
        }

        void step(int tick) {
            if (tick == 1) {
                var ead = PlayerDataProvider.get(eaActor);
                ead.setSkillLevel("g1_yingxiao_pa", 1);
                ead.setSkillLevel("g1_yingxiao_ma", 1);
                eaActor.setYRot(0);
                eaTarget.setYRot(0); // facing +Z -> both dash body and start clone hit from behind!
                SkillSystem.cast(eaActor, CharacterType.SLOT_E);
                eaInitialCd = ead.getCooldown("g1_yingxiao_ma");
                h.assertTrue(ShadowClones.count(eaActor) == 1, "E-A spawns regular shadow clone at dash origin");

                var ebd = PlayerDataProvider.get(ebActor);
                ebd.setSkillLevel("g1_yingxiao_pa", 1);
                ebd.setSkillLevel("g1_yingxiao_n1", 1);
                ebd.setSkillLevel("g1_yingxiao_mb", 1);
                ebActor.setYRot(0);
                ebActor.setXRot((float) Math.toDegrees(Math.atan2(ebActor.getEyeHeight(), 7.0)));
                ebTarget.setYRot(180); // facing ebActor (frontal)
                ebRetarget.setYRot(110); // facing -X/-Z -> remnant at (8,0,7) is behind, ebActor at (8,0,0) is frontal!
                SkillSystem.cast(ebActor, CharacterType.SLOT_E);
                AbilityRuntime.confirm(ebActor);
                ebActor.setXRot(0);
                h.assertTrue(ShadowClones.count(ebActor) == 1, "E-B spawns regular shadow clone at dash origin");
            }
            if (tick == 8) {
                // Verify E-A dash completed, start clone cleaved for 45% + backstab + 40t CD refund + no recast
                double eaLoss = eaTarget.getMaxHealth() - eaTarget.getHealth();
                h.assertTrue(Math.abs(eaLoss - (94.0 * 1.10 + 94.0 * 0.45 * 1.10)) < 0.15,
                        "E-A dash (103.4) + start clone cleave (46.53) = 149.93; got " + eaLoss);
                int eaCd = PlayerDataProvider.get(eaActor).getCooldown("g1_yingxiao_ma");
                h.assertTrue(eaCd == eaInitialCd - 7 - 40,
                        "E-A backstab refunds 40 ticks (2s) cooldown; cd=" + eaCd + " initial=" + eaInitialCd);
                h.assertTrue(AbilityRuntime.isSlowed(eaTarget), "E-A rear hit slows target");
                var maSkill = FirstGroupSkills.byId("g1_yingxiao_ma");
                h.assertTrue(!maSkill.recastAvailable(AbilityRuntime.context(eaActor, maSkill)), "E-A has no recast");

                // E-B recast while rooted must fail
                h.assertTrue(ebActor.position().distanceTo(origin.add(8, 0, 7)) < 0.15, "E-B reaches 7-block endpoint");
                // Keep the anchor instance fixed and change only the actual return condition.
                var data = PlayerDataProvider.get(ebActor);
                var landing = ebActor.position();
                ebActor.setPos(origin.add(8,0,19));
                ShadowClones.tick(ebActor);
                h.assertTrue(data.getDirectBuff(ShadowClones.RETURN_E) == ShadowClones.TOO_FAR, "Distant E anchor");
                ebActor.setPos(landing);
                BlockPos blocked = BlockPos.containing(origin.add(8,0,0));
                var previous = h.getLevel().getBlockState(blocked);
                h.getLevel().setBlockAndUpdate(blocked, Blocks.STONE.defaultBlockState());
                ShadowClones.tick(ebActor);
                h.assertTrue(data.getDirectBuff(ShadowClones.RETURN_E) == ShadowClones.UNSAFE, "Blocked E anchor");
                h.getLevel().setBlockAndUpdate(blocked, previous);
                PlayerDataProvider.get(ebActor).setBuff("g1_root", 20);
                ShadowClones.tick(ebActor);
                h.assertTrue(data.getDirectBuff(ShadowClones.RETURN_E) == ShadowClones.ROOTED, "Root blocks E return");
                SkillSystem.cast(ebActor, CharacterType.SLOT_E);
                h.assertTrue(ebActor.position().distanceTo(origin.add(8, 0, 7)) < 0.15,
                        "Rooted yingxiao cannot recast E-B return");
                PlayerDataProvider.get(ebActor).setBuff("g1_root", 0);
            }
            if (tick == 12) {
                // E-B valid recast: teleports to origin, leaves 1.5s remnant at z=7, deals 40% AoE (32.78) to ebRetarget
                SkillSystem.cast(ebActor, CharacterType.SLOT_E);
                h.assertTrue(ebActor.position().distanceTo(origin.add(8, 0, 0)) < 0.1,
                        "E-B recast teleports back to anchor clone");
                h.assertTrue(PlayerDataProvider.get(ebActor).getBuff("g1_yingxiao_mb_recast") == 0,
                        "E-B recast clears recast window buff");
                double retargetLoss = ebRetarget.getMaxHealth() - ebRetarget.getHealth();
                h.assertTrue(Math.abs(retargetLoss - (74.5 * 0.40 * 1.10)) < 0.1,
                        "E-B departure remnant deals 40% AoE with rear bonus (32.78); got " + retargetLoss);
                var clones = ShadowClones.active(ebActor);
                h.assertTrue(clones.size() == 1 && clones.getFirst().remainingTicks(h.getLevel().getGameTime()) == 30
                                && clones.getFirst().pos().distanceTo(origin.add(8, 0, 7)) < 0.15,
                        "E-B leaves 1.5s (30t) remnant clone at departure point");
                ebRemnantId = clones.getFirst().id();
            }
            if (tick == 13) {
                // Follow-up Q from ebActor must trigger shadow dagger from the 1.5s departure remnant!
                Vec3 toRetarget = ebRetarget.getBoundingBox().getCenter().subtract(ebActor.getEyePosition());
                float yaw = (float) Math.toDegrees(Math.atan2(-toRetarget.x, toRetarget.z));
                float pitch = (float) Math.toDegrees(-Math.atan2(toRetarget.y, Math.hypot(toRetarget.x, toRetarget.z)));
                ebActor.setYRot(yaw);
                ebActor.setXRot(pitch);
                SkillSystem.cast(ebActor, CharacterType.SLOT_Q);
                ebActor.setXRot(0);
            }
            if (tick == 25) {
                // Remnant dagger (2.01 blocks away, rear) lands first for 100%*1.10=67.65;
                // main dagger (7.47 blocks away, front) lands later as subsequent hit for 60%=36.90.
                double expectedTotal = 74.5 * 0.40 * 1.10 + 61.5 * 1.10 + 61.5 * 0.60;
                double actualTotal = ebRetarget.getMaxHealth() - ebRetarget.getHealth();
                h.assertTrue(Math.abs(actualTotal - expectedTotal) < 0.2,
                        "Q fires synchronized shadow dagger from E-B departure remnant (expected " + expectedTotal + ", got " + actualTotal + ")");
            }
            if (tick == 44) {
                h.assertTrue(!ShadowClones.isAlive(ebActor, ebRemnantId),
                        "E-B 1.5s (30t) departure remnant expires naturally after 30 ticks");
            }
        }
    }

    /** 切片 5：R-A 5s 大招影临时上限 2 + 3s 死影印记(28%+15%) + 4s 二段回影；R-B 解控换影/无影反冲 5.5 格 + 双影反斩(40%重叠) + 1s 短隐身无护盾。 */
    private final class UltimateClonesLane {
        private final Vec3 origin;
        private final ServerPlayer raActor;
        private final ServerPlayer raTarget;
        private final ServerPlayer rbSwapActor;
        private final ServerPlayer rbOverlapTarget;
        private final ServerPlayer rbRecoilActor;
        private final ServerPlayer rbRecoilTarget;
        private final ServerPlayer enemyKeheng;
        private double raHealthAfterQ;

        UltimateClonesLane(int index) {
            this.origin = prepareLane(index);
            raActor = spawnHero("yingxiao", origin, Faction.GUARDIAN, 1);
            raTarget = spawnHero("tianxing", origin.add(0, 0, 5), Faction.DESTRUCTION, 1);
            raTarget.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);

            rbSwapActor = spawnHero("yingxiao", origin.add(8, 0, 0), Faction.GUARDIAN, 1);
            rbOverlapTarget = spawnHero("tianxing", origin.add(8, 0, 2.5), Faction.DESTRUCTION, 1);
            rbOverlapTarget.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);

            rbRecoilActor = spawnHero("yingxiao", origin.add(-8, 0, 0), Faction.GUARDIAN, 1);
            rbRecoilTarget = spawnHero("tianxing", origin.add(-8, 0, -5.5), Faction.DESTRUCTION, 1);
            rbRecoilTarget.getAttribute(ModAttributes.PHYSICAL_DEFENSE).setBaseValue(0);
            enemyKeheng = spawnHero("keheng", origin.add(14, 0, 0), Faction.DESTRUCTION, 1);
        }

        void step(int tick) {
            if (tick == 1) {
                // Setup R-A with 1 existing regular clone behind raTarget
                var rad = PlayerDataProvider.get(raActor);
                rad.setSkillLevel("g1_yingxiao_pa", 1);
                rad.setSkillLevel("g1_yingxiao_n1", 1);
                rad.setSkillLevel("g1_yingxiao_ua", 1);
                ShadowClones.spawnRegular(raActor, origin.add(0, 0, 8));
                raActor.setYRot(0);
                raActor.setXRot((float) Math.toDegrees(Math.atan2(raActor.getEyeHeight() * 0.5, 5.0)));
                raTarget.setYRot(180); // facing -Z (so both blinked body at z~6.5 and clone at z=8 are behind!)
                SkillSystem.cast(raActor, CharacterType.SLOT_R);
                raActor.setXRot(0);

                // Setup R-B Swap while stunned + rooted, with existing regular clone at (8,0,5)
                var rbd = PlayerDataProvider.get(rbSwapActor);
                rbd.setSkillLevel("g1_yingxiao_ub", 1);
                rbd.setBuff("g1_stun", 40);
                rbd.setBuff("g1_root", 40);
                rbOverlapTarget.setYRot(90); // sideways (no backstab)
                ShadowClones.spawnRegular(rbSwapActor, origin.add(8, 0, 5));
                var needle = AbilityRuntime.context(enemyKeheng, FirstGroupSkills.node("keheng", 2));
                KehengTimeFields.needle(needle, rbSwapActor, .70);
                SkillSystem.cast(rbSwapActor, CharacterType.SLOT_R);
                h.assertTrue(rbd.getBuff("g1_stun") == 0 && rbd.getBuff("g1_root") == 0,
                        "R-B cleanses stun and root immediately on cast");
                h.assertTrue(ActionTime.multiplier(rbSwapActor.getUUID(), rbSwapActor.level().getGameTime()) == 1,
                        "R-B removes an existing needle's action slow");
                KehengTimeFields.needle(needle, rbSwapActor, .65);
                h.assertTrue(ActionTime.multiplier(rbSwapActor.getUUID(), rbSwapActor.level().getGameTime()) == .65,
                        "A new needle can slow R-B immediately after its cleanse");
                h.assertTrue(com.myriad.player.ModShieldSystem.value(rbSwapActor) == 0,
                        "R-B grants ZERO shield");
                h.assertTrue(rbSwapActor.hasEffect(MobEffects.INVISIBILITY),
                        "R-B grants 1s short invisibility");
                h.assertTrue(rbSwapActor.position().distanceTo(origin.add(8, 0, 5)) < 0.2,
                        "R-B swaps player to clone at (8,0,5)");
                double overlapLoss = rbOverlapTarget.getMaxHealth() - rbOverlapTarget.getHealth();
                h.assertTrue(Math.abs(overlapLoss - (168.5 + 168.5 * 0.40)) < 0.2,
                        "R-B twin 3.5-block spin deals 100% + 40% overlap (235.9); got " + overlapLoss);

                // Setup R-B Recoil with NO clones -> spawns 4.5s clone at (-8,0,0) and recoils backward 5.5 blocks to (-8,0,-5.5)
                var rcd = PlayerDataProvider.get(rbRecoilActor);
                rcd.setSkillLevel("g1_yingxiao_ub", 1);
                rbRecoilActor.setYRot(0); // facing +Z -> fallback backward recoil is -Z
                rbRecoilTarget.setYRot(90); // sideways
                SkillSystem.cast(rbRecoilActor, CharacterType.SLOT_R);
                h.assertTrue(ShadowClones.count(rbRecoilActor) == 1,
                        "R-B without clone spawns 1 regular 4.5s shadow clone at start");
            }
            if (tick == 6) {
                h.assertTrue(rbRecoilActor.position().distanceTo(origin.add(-8, 0, -5.5)) < 0.3,
                        "R-B without clone recoils 5.5 blocks backward; pos=" + rbRecoilActor.position().subtract(origin));
                double recoilLoss = rbRecoilTarget.getMaxHealth() - rbRecoilTarget.getHealth();
                h.assertTrue(Math.abs(recoilLoss - 168.5) < 0.2,
                        "R-B recoiled body spin hits target at -5.5 for 168.5; got " + recoilLoss);
                h.assertTrue(rbSwapActor.hasEffect(MobEffects.INVISIBILITY), "R-B short invisibility active at tick 6");
            }
            if (tick == 17) {
                // R-A windup (16t) resolved! Ult clone spawned at origin -> 2/2 cap! DeathMark applied!
                h.assertTrue(ShadowClones.count(raActor) == 2 && ShadowClones.cap(raActor) == 2,
                        "R-A spawns 5s ult clone coexisting with regular clone (2/2)");
                h.assertTrue(DeathMark.isActive(raActor, raTarget), "R-A applies 3s DeathMark to target");
                h.assertTrue(PlayerDataProvider.get(raActor).getBuff("g1_yingxiao_ua_recast") > 0,
                        "R-A opens 4s recast return window");
                double blinkLoss = raTarget.getMaxHealth() - raTarget.getHealth();
                h.assertTrue(Math.abs(blinkLoss - 219.0 * 1.10) < 0.2,
                        "R-A rear blink stab deals 219 * 1.10 = 240.9; got " + blinkLoss);
            }
            if (tick == 20) {
                // Aim at raTarget and fire Q while DeathMark is active (include every linked clone before the return)
                Vec3 to = raTarget.getBoundingBox().getCenter().subtract(raActor.getEyePosition());
                raActor.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
                raActor.setXRot((float) Math.toDegrees(-Math.atan2(to.y, Math.hypot(to.x, to.z))));
                SkillSystem.cast(raActor, CharacterType.SLOT_Q);
                raActor.setXRot(0);
            }
            if (tick == 26) {
                raHealthAfterQ = raTarget.getHealth();
                h.assertTrue(!rbSwapActor.hasEffect(MobEffects.INVISIBILITY), "R-B 1s short invisibility expires after 20 ticks");
                // R-A recast blocked while rooted, succeeds once root cleared
                PlayerDataProvider.get(raActor).setBuff("g1_root", 10);
                ShadowClones.tick(raActor);
                h.assertTrue(PlayerDataProvider.get(raActor).getDirectBuff(ShadowClones.RETURN_R) == ShadowClones.ROOTED,
                        "Root blocks R return independently of the victim countdown");
                SkillSystem.cast(raActor, CharacterType.SLOT_R);
                h.assertTrue(raActor.position().distanceTo(origin) > 3.0, "Rooted actor cannot R-A recast back");
                PlayerDataProvider.get(raActor).setBuff("g1_root", 0);
                SkillSystem.cast(raActor, CharacterType.SLOT_R);
                h.assertTrue(raActor.position().distanceTo(origin) < 0.15,
                        "R-A recast teleports actor safely back to origin ult clone");
                h.assertTrue(PlayerDataProvider.get(raActor).getBuff("g1_yingxiao_ua_recast") == 0,
                        "R-A recast clears recast window buff");
            }
            if (tick == 78) {
                // 60 ticks after tick 17: DeathMark has detonated for (28% + 15% = 43%) of stored direct physical damage
                h.assertTrue(!DeathMark.isActive(raActor, raTarget), "DeathMark expires after 60 ticks");
                double detonateDamage = raHealthAfterQ - raTarget.getHealth();
                h.assertTrue(detonateDamage > 20.0,
                        "DeathMark detonates stored Q physical damage with +15% backstab bonus; detonate=" + detonateDamage);
            }
        }
    }

    /** Authoritative cues: launch identity, concealment and contact are separate assertions. */
    private final class CueLane {
        final Vec3 origin;
        final ServerPlayer owner, target;
        int ult;

        CueLane(int lane) {
            origin = prepareLane(lane);
            owner = spawnHero("yingxiao", origin, Faction.GUARDIAN, 20);
            target = spawnHero("tianxing", origin.add(0, 0, 6), Faction.DESTRUCTION, 20);
            target.setYRot(180);
            var data = PlayerDataProvider.get(owner);
            for (String suffix : List.of("pa","n1","n2","ua")) data.setSkillLevel("g1_yingxiao_" + suffix, 1);
        }

        void step(int tick) {
            if (tick == 1) {
                var pos = target.position();
                for (int degrees : new int[]{59, 61, -59, -61}) {
                    double a = Math.toRadians(degrees);
                    h.assertTrue(ShadowClones.isBehind(pos.add(Math.sin(a),0,Math.cos(a)),target) == (Math.abs(degrees)<60),
                            "120 degree sector edge " + degrees);
                }
                ShadowClones.spawnRegular(owner, origin.add(-2,0,2));
                ult = ShadowClones.spawnUltimate(owner, origin.add(2,0,10), new Vec3(0,0,-1)).id();
                SkillSystem.cast(owner, CharacterType.SLOT_W);
            }
            if (tick == 9) {
                var self = received(owner, owner);
                for (int stage : new int[]{41,42})
                    h.assertTrue(self.stream().anyMatch(v -> v.personal() && v.angle()==stage), "Owner alone sees shadow identity");
                h.assertTrue(received(target,owner).stream().noneMatch(v -> v.kind()==AbilityVfxGeometry.BEAM || v.personal()),
                        "No standing shadow points back to the concealed caster");
                owner.setPos(origin.add(0,0,1));
                SkillSystem.cast(owner, CharacterType.SLOT_Q);
                h.assertTrue(ShadowClones.isAlive(owner,ult), "Active break replaces only the regular slot");
            }
            if (tick == 21) {
                var flights = received(target,owner).stream().filter(v -> v.kind()==AbilityVfxGeometry.FLIGHT).toList();
                for (int tag : new int[]{0,41,42})
                    h.assertTrue(flights.stream().anyMatch(v -> v.angle()==tag), "W into Q emits from source " + tag);
                h.assertTrue(flights.stream().map(AbilityVfxPayload::instance).distinct().count()==3, "Three distinct flights");
                h.assertTrue(received(target,owner).stream().anyMatch(v -> v.angle()==44 && v.anchor()==target.getId()),
                        "Rear ultimate dagger confirms a target-side accent");
                var hits = sounds.getOrDefault(target.getId(),List.of()).stream()
                        .filter(v -> v.getSound().value() == com.myriad.registry.ModSounds.Night.HIT.sound)
                        .filter(v -> Math.abs(v.getY()-origin.y)<4).count();
                h.assertTrue(hits > 0 && hits <= 2, "Same-tick main and regular contact share one impact, got " + hits);
                ShadowClones.spawnRemnant(owner, origin.add(0,0,3));
                h.assertTrue(received(owner,owner).stream().anyMatch(v -> v.personal() && v.angle()==43), "Departing remnant has its own seal");
            }
            if (tick == 30) {
                DeathMark.apply(owner,target,1);
                DeathMark.recordDirectPhysicalHit(owner,target,80,true);
            }
            if (tick == 36) {
                var pulses=received(target,target).stream().filter(v -> NightVfxGeometry.markTicks(v)>0).toList();
                h.assertTrue(pulses.size()==2 && NightVfxGeometry.markTicks(pulses.get(1))==55,
                        "Victim receives a 60-tick countdown and a five-tick renewal");
                h.assertTrue(pulses.stream().allMatch(v -> v.personal() && v.anchor()==target.getId()
                        && v.from().distanceToSqr(target.position()) < .05), "Victim warning reveals no caster position");
                target.setHealth(0);
            }
            if (tick == 38) {
                h.assertTrue(PlayerDataProvider.get(owner).getBuff(DeathMark.BUFF_TTL)==0, "Early target death clears mark");
            }
        }
    }

    private Vec3 prepareLane(int index) {
        BlockPos base = h.absolutePos(new BlockPos(8 + (index % 3) * 40, 12 + (index / 3) * 12, 4));
        CombatChunks.prepare(h.getLevel(), base);
        for (int x = -12; x <= 12; x++) {
            for (int z = -10; z <= 24; z++) {
                for (int y = 0; y <= 5; y++) {
                    BlockPos at = base.offset(x, y, z);
                    floor.putIfAbsent(at, h.getLevel().getBlockState(at));
                    h.getLevel().setBlockAndUpdate(at, (y == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base.above());
    }

    private final Map<Integer, List<AbilityVfxPayload>> visuals = new LinkedHashMap<>();
    private final Map<Integer, List<ClientboundSoundPacket>> sounds = new LinkedHashMap<>();

    private List<AbilityVfxPayload> received(ServerPlayer viewer, ServerPlayer owner) {
        return visuals.getOrDefault(viewer.getId(), List.of()).stream().filter(p -> p.owner() == owner.getId()).toList();
    }

    private ServerPlayer spawnHero(String role, Vec3 pos, Faction faction, int level) {
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), connection, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket payload
                        && payload.payload() instanceof AbilityVfxPayload v && v.theme() == 0) {
                    visuals.computeIfAbsent(p.getId(), key -> new ArrayList<>()).add(v);
                }
                if (packet instanceof ClientboundSoundPacket sound) {
                    sounds.computeIfAbsent(p.getId(), key -> new ArrayList<>()).add(sound);
                }
            }
        };
        p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        p.setNoGravity(true);
        p.setPos(pos);
        p.setYRot(0);
        p.setXRot(0);
        var d = PlayerDataProvider.get(p);
        d.setFaction(faction);
        d.setCharacterId(role);
        d.setLevel(level);
        d.setMana(700);
        com.myriad.character.FirstGroupGrowth.initialize(p, d);
        p.getAttribute(ModAttributes.HEALTH_REGEN).setBaseValue(0);
        p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(com.myriad.registry.ModItems.initialWeaponItem(role)));
        p.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        h.getLevel().addNewPlayer(p);
        players.add(p);
        return p;
    }

    private void cleanup() {
        for (ServerPlayer p : players) {
            AbilityRuntime.clear(p);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        players.clear();
        floor.forEach((pos, state) -> h.getLevel().setBlockAndUpdate(pos, state));
        floor.clear();
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen, h.getLevel().getServer());
        TrainingMode.setNoCooldown(noCd);
        TrainingMode.setNoMana(noMana);
        TrainingMode.setEnabled(training);
        ModState.setEnabled(mod);
    }
}
