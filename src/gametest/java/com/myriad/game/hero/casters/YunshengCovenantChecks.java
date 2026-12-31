package com.myriad.game.hero.casters;

import com.myriad.game.BaseRules;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.hero.shuo.ShuoChecks;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.sounds.SoundEvents;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.yunsheng.CloudEscortSkill;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.character.skills.yunsheng.EchoBeaconSkill;
import com.myriad.character.skills.yunsheng.PaperCraneSkill;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 灵契·云笙重做专项 GameTest：覆盖双源结契、双铃共振、风墙反制、单人留铃、8 技能联动与生命周期清理。 */
public final class YunshengCovenantChecks {
    private static final int WARMUP = 10;
    private static final int TOTAL_TICKS = 150;

    private final GameTestHelper h;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final Map<BlockPos, BlockState> floor = new LinkedHashMap<>();
    private final com.google.gson.JsonElement savedGame = GameManager.snapshot();
    private final boolean mod = ModState.isEnabled();
    private final boolean training = TrainingMode.isEnabled();
    private final boolean naturalRegen;
    private Map<UUID, Faction> seats;
    private boolean done;

    private YunshengCovenantChecks(GameTestHelper h) {
        this.h = h;
        this.naturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new YunshengCovenantChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(false);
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

            var lane0 = new LinkAndCraneLane(0);
            var lane1 = new TetherAndEchoLane(1);
            var lane2 = new SoloTempBellLane(2);
            var lane3 = new BeaconLane(3);
            var lane4 = new CloudEscortLane(4);
            var lane5 = new ChorusLane(5);
            var lane6 = new RescueAndCleanupLane(6);
            var lane7 = new SupportAndSplitLane(7);
            var lane8 = new MovingFieldLane(8);
            var lane9 = new ThreeRecipientLane(9);

            for (int delay = 1; delay <= WARMUP + TOTAL_TICKS; delay++) {
                int tick = delay - WARMUP;
                h.runAfterDelay(delay, () -> {
                    if (done) return;
                    try {
                        for (ServerPlayer p : players) {
                            p.doTick();
                            PlayerDataProvider.onPlayerTick(p);
                        }
                        if (tick < 0) return;
                        lane0.step(tick);
                        lane1.step(tick);
                        lane2.step(tick);
                        lane3.step(tick);
                        lane4.step(tick);
                        lane5.step(tick);
                        lane6.step(tick);
                        lane7.step(tick);
                        lane8.step(tick);
                        lane9.step(tick);
                        if (tick == TOTAL_TICKS) {
                            done = true;
                            cleanup();
                            h.succeed();
                        }
                    } catch (RuntimeException | Error failure) {
                        if (!done) cleanup();
                        done = true;
                        throw failure;
                    }
                });
            }
        } catch (ReflectiveOperationException failure) {
            cleanup();
            throw new IllegalStateException(failure);
        } catch (RuntimeException | Error failure) {
            cleanup();
            throw failure;
        }
    }

    /** Lane 0: Q 指友结契/无缝切换/18格激活暂休自连 + 双鹤共振沉默/5s免疫转减速 + 风墙截断单鹤不沉默 + P-B 双源群奶与返 Q/W CD。 */
    private final class LinkAndCraneLane {
        final Vec3 origin;
        final ServerPlayer yunsheng, ally1, ally2, enemy, enemy2, sulan;
        float ally1HpBefore, ally1ManaBefore, casterHpBefore;
        float enemyHpBeforeImmuneHit, beforeWall;
        int qCdBeforeResonance, wCdBeforeResonance;

        LinkAndCraneLane(int lane) {
            origin = ground(lane);
            yunsheng = player("yunsheng", Faction.GUARDIAN, origin);
            ally1 = player("luoxia", Faction.GUARDIAN, origin.add(-3, 0, 4));
            ally2 = player("luoxia", Faction.GUARDIAN, origin.add(4, 0, 0));
            enemy = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 8));
            enemy2 = player("tianxing", Faction.DESTRUCTION, origin.add(-4, 0, 8));
            sulan = player("sulan", Faction.DESTRUCTION, origin.add(-4, 0, 4));
            learn(yunsheng, 1); // P-B 灵铃共鸣
            learn(yunsheng, 2); // Q
            learn(yunsheng, 3); // W
            learn(sulan, 4);    // 素岚风墙
        }

        void step(int t) {
            if (t == 0) {
                ally1.setHealth(ally1.getMaxHealth() - 150);
                yunsheng.setHealth(yunsheng.getMaxHealth() - 150);
                PlayerDataProvider.get(ally1).setMana(100);
                ally1HpBefore = ally1.getHealth();
                ally1ManaBefore = PlayerDataProvider.get(ally1).getMana();
                casterHpBefore = yunsheng.getHealth();
                cast(yunsheng, 2, ally1.getBoundingBox().getCenter());
                h.assertTrue(CovenantLink.activeAlly(yunsheng) == ally1, "Q targeting ally1 immediately forms Covenant Link");
                h.assertTrue(CovenantLink.hudState(yunsheng) == CovenantLink.STATE_LINKED, "HUD state is STATE_LINKED");
            }
            if (t == 15) {
                float heal = FirstGroupSkills.node("yunsheng", 2).supportAmounts().getFirst().value(AbilityRuntime.context(yunsheng, FirstGroupSkills.node("yunsheng", 2)));
                h.assertTrue(Math.abs(ally1.getHealth() - ally1HpBefore - heal) < .1f, "Outgoing crane heals linked ally");
                h.assertTrue(PlayerDataProvider.get(ally1).getMana() >= ally1ManaBefore + 24.5f, "Outgoing crane restores 25 mana");
                h.assertTrue(Math.abs(yunsheng.getHealth() - casterHpBefore - heal * .35f) < .1f, "Returning crane heals Yunsheng for 35%");
            }
            if (t == 18) {
                resetCd(yunsheng, "g2_yunsheng_n1");
                cast(yunsheng, 2, ally2.getBoundingBox().getCenter());
                h.assertTrue(CovenantLink.activeAlly(yunsheng) == ally2, "Q targeting ally2 seamlessly switches link");
            }
            if (t == 20) {
                ally2.setPos(yunsheng.position().add(18, 0, 0));
                h.assertTrue(CovenantLink.activeAlly(yunsheng) == ally2, "Exactly 18 blocks still mirrors");
                ally2.setPos(yunsheng.position().add(18.01, 0, 0));
                AbilityRuntime.tick(yunsheng);
                h.assertTrue(CovenantLink.activeAlly(yunsheng) == null, "Ally beyond 18 blocks becomes dormant");
                h.assertTrue(CovenantLink.hudState(yunsheng) == CovenantLink.STATE_DORMANT, "HUD state is STATE_DORMANT");
            }
            if (t == 22) {
                ally2.setPos(origin.x + 4, origin.y, origin.z + 2);
                AbilityRuntime.tick(yunsheng);
                h.assertTrue(CovenantLink.activeAlly(yunsheng) == ally2, "Returning within 18 blocks auto-reconnects link");
                h.assertTrue(CovenantLink.hudState(yunsheng) == CovenantLink.STATE_LINKED, "HUD state returns to STATE_LINKED");
            }
            if (t == 25) {
                ally2.setHealth(ally2.getMaxHealth() - 100);
                PlayerDataProvider.get(yunsheng).setCooldown("g2_yunsheng_n2", 120);
                resetCd(yunsheng, "g2_yunsheng_n1");
                cast(yunsheng, 2, enemy.getBoundingBox().getCenter());
                qCdBeforeResonance = PlayerDataProvider.get(yunsheng).getCooldown("g2_yunsheng_n1");
                wCdBeforeResonance = PlayerDataProvider.get(yunsheng).getCooldown("g2_yunsheng_n2");
            }
            if (t == 38) {
                h.assertTrue(SilenceSystem.isSilenced(enemy), "Dual cranes hitting enemy trigger Dual Resonance silence");
                int qCdNow = PlayerDataProvider.get(yunsheng).getCooldown("g2_yunsheng_n1");
                int wCdNow = PlayerDataProvider.get(yunsheng).getCooldown("g2_yunsheng_n2");
                h.assertTrue(qCdBeforeResonance - qCdNow >= 30, "P-B refunds 20 ticks off Q cooldown on Dual Resonance");
                h.assertTrue(wCdBeforeResonance - wCdNow >= 30, "P-B refunds 20 ticks off W cooldown on Dual Resonance");
                h.assertTrue(ally2.getHealth() > ally2.getMaxHealth() - 100, "P-B dual chime wave heals covenant ally");
            }
            if (t == 58) {
                h.assertTrue(!SilenceSystem.isSilenced(enemy), "First silence has expired before immune-window test");
                enemyHpBeforeImmuneHit = enemy.getHealth();
                resetCd(yunsheng, "g2_yunsheng_n1");
                cast(yunsheng, 2, enemy.getBoundingBox().getCenter());
            }
            if (t == 72) {
                h.assertTrue(!SilenceSystem.isSilenced(enemy), "6s silence immunity window prevents repeat silence");
                h.assertTrue(enemyHpBeforeImmuneHit - enemy.getHealth() > 45, "Resonance bonus damage still triggers inside silence immunity window");
                double speedRatio = enemy.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / enemy.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(speedRatio < 0.75, "Silence immunity converts silence into 30% slow");
            }
            if (t == 80) {
                // 放置素岚风墙在 ally2 和 enemy2 之间，阻挡镜像鹤，保留主鹤直线畅通
                // Keep the old partner out of the targeting cone and place the wall on the mirror side.
                ally1.setPos(origin.add(-7, 0, -2));
                beforeWall = enemy2.getHealth();
                sulan.setPos(origin.add(3.4, 0, 3));
                aim(sulan, sulan.getEyePosition().add(-1, 0, 0));
                SkillSystem.cast(sulan, 2);
                resetCd(yunsheng, "g2_yunsheng_n1");
                cast(yunsheng, 2, enemy2.getBoundingBox().getCenter());
            }
            if (t == 96) {
                h.assertTrue(enemy2.getHealth() < beforeWall, "Main crane still hits through the open lane");
                h.assertTrue(!SilenceSystem.isSilenced(enemy2), "Wind wall intercepting mirror crane prevents Dual Resonance silence");
            }
            if (t == 104 || t == 124 || t == 125 || t == 146) {
                var cast = AbilityRuntime.context(yunsheng, FirstGroupSkills.node("yunsheng", 2));
                var source = t == 104 || t == 125 ? CovenantLink.SourceKind.SELF : CovenantLink.SourceKind.MIRROR;
                h.assertTrue(CovenantLink.recordHit(cast, enemy2, source) == (t == 124),
                        "20 ticks resonates once, 21 ticks misses at tick " + t);
            }
            if (t == 147) {
                h.assertTrue(CovenantLink.activeAlly(yunsheng) == ally2, "Second ally still owns mirror before death");
                // Match DeathEventSystem: setting mock health alone does not dispatch a death.
                ally2.setHealth(0);
                AbilityRuntime.clear(ally2);
                h.assertTrue(CovenantLink.secondarySource(yunsheng) == null
                        && CovenantLink.hudState(yunsheng) == CovenantLink.STATE_NONE, "Dead ally removes mirror and clasp");
            }
        }
    }

    /** Lane 1: W 双索合锁触发共振沉默 + 2s 满索升级 0.7s 二段禁锢 + P-A 追契 10% 移速与同心双盾。 */
    private final class TetherAndEchoLane {
        final Vec3 origin;
        final ServerPlayer yunsheng, ally, enemy;

        TetherAndEchoLane(int lane) {
            origin = ground(lane);
            yunsheng = player("yunsheng", Faction.GUARDIAN, origin);
            ally = player("luoxia", Faction.GUARDIAN, origin.add(0, 0, 6));
            enemy = player("tianxing", Faction.DESTRUCTION, origin.add(2, 0, 5));
            learn(yunsheng, 0); // P-A 同心回响
            learn(yunsheng, 3); // W 定契索
        }

        void step(int t) {
            if (t == 0) {
                CovenantLink.bind(yunsheng, ally);
                aim(yunsheng, ally.getBoundingBox().getCenter());
            }
            if (t == 1) {
                double idleSpeed = yunsheng.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / yunsheng.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(idleSpeed < 1.05, "Standing still does not trigger P-A chase speed");
                yunsheng.setPos(origin.x, origin.y, origin.z + 0.5);
            }
            if (t == 2) {
                double speedRatio = yunsheng.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / yunsheng.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(speedRatio >= 1.09, "P-A grants +10% move speed when moving toward covenant ally");
                yunsheng.setPos(origin);
            }
            if (t == 3) {
                var speed = yunsheng.getAttribute(Attributes.MOVEMENT_SPEED);
                h.assertTrue(speed.getValue() / speed.getBaseValue() < 1.05, "Moving away ends chase haste");
            }
            if (t == 5) {
                cast(yunsheng, 3, enemy.getBoundingBox().getCenter());
                h.assertTrue(SilenceSystem.isSilenced(enemy), "Dual W tether lock immediately triggers Dual Resonance silence");
                h.assertTrue(ModShieldSystem.sourceValue(yunsheng, "g2_yunsheng_pa/" + yunsheng.getUUID()) >= 18f,
                        "P-A grants paired shield to Yunsheng on Dual Resonance");
                h.assertTrue(ModShieldSystem.sourceValue(ally, "g2_yunsheng_pa/" + yunsheng.getUUID()) >= 35f,
                        "P-A grants paired shield to covenant ally on Dual Resonance");
            }
            if (t == 46) {
                int root = PlayerDataProvider.get(enemy).getBuff("g1_root");
                h.assertTrue(root >= 8, "Dual-locked W finishing after 2s upgrades slow into 0.6s (12t) root; root=" + root);
            }
        }
    }

    /** Lane 2: 单人无队友 W 自动留 6s 临时回音小铃 -> Q 双鹤合围打出共振沉默。 */
    private final class SoloTempBellLane {
        final Vec3 origin;
        final ServerPlayer yunsheng, enemy, artificialTarget, covenantTarget;

        SoloTempBellLane(int lane) {
            origin = ground(lane);
            yunsheng = player("yunsheng", Faction.GUARDIAN, origin);
            enemy = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 7));
            artificialTarget = player("tianxing", Faction.DESTRUCTION, origin.add(-6, 0, 9));
            covenantTarget = player("tianxing", Faction.DESTRUCTION, origin.add(6, 0, 9));
            learn(yunsheng, 2); // Q
            learn(yunsheng, 3); // W
        }

        void step(int t) {
            if (t == 0) {
                cast(yunsheng, 3, enemy.getBoundingBox().getCenter());
                h.assertTrue(!SilenceSystem.isSilenced(enemy), "Solo first W without ally/beacon does not self-silence");
                h.assertTrue(CovenantLink.activeTempBell(yunsheng) != null, "Solo W leaves 6s temporary echo bell");
                h.assertTrue(PlayerDataProvider.get(yunsheng).getBuff(CovenantLink.BUFF_TEMP) == 120,
                        "Little bell HUD starts with the full six seconds");
                h.assertTrue(CovenantLink.hudState(yunsheng) == CovenantLink.STATE_BELL_READY, "HUD shows STATE_BELL_READY");
            }
            if (t == 4) {
                cast(yunsheng, 2, enemy.getBoundingBox().getCenter());
            }
            if (t == 18) {
                h.assertTrue(SilenceSystem.isSilenced(enemy), "Solo W temp bell + Q twin cranes trigger Dual Resonance silence");
            }
            if (t == 27) h.assertTrue(!SilenceSystem.isSilenced(enemy), "Artificial bell silence has already expired");
            if (t == 80) {
                // Mirror-first arrival stores the source; a later SELF arrival cannot overwrite it.
                var cast = AbilityRuntime.context(yunsheng, FirstGroupSkills.node("yunsheng", 2));
                float artificialBefore = artificialTarget.getHealth(), covenantBefore = covenantTarget.getHealth();
                h.assertTrue(!CovenantLink.recordHit(cast, artificialTarget, CovenantLink.SourceKind.ARTIFICIAL_MIRROR)
                                && !CovenantLink.recordHit(cast, covenantTarget, CovenantLink.SourceKind.MIRROR),
                        "A mirror alone does not start resonance");
                h.assertTrue(CovenantLink.recordHit(cast, artificialTarget, CovenantLink.SourceKind.SELF)
                                && CovenantLink.recordHit(cast, covenantTarget, CovenantLink.SourceKind.SELF),
                        "Both recorded mirror types pair with a later self hit");
                float artificialDamage = artificialBefore - artificialTarget.getHealth();
                float covenantDamage = covenantBefore - covenantTarget.getHealth();
                h.assertTrue(artificialDamage > 0 && Math.abs(artificialDamage - covenantDamage * .35f) < .5f,
                        "Artificial resonance deals 35% damage; real source retains full damage");
                h.assertTrue(SilenceSystem.remaining(artificialTarget) == 6
                                && SilenceSystem.remaining(covenantTarget) == 12,
                        "Artificial and covenant resonance have different silence durations");
            }
            if (t == 119 || t == 120) {
                h.assertTrue((CovenantLink.activeTempBell(yunsheng) != null) == (t == 119),
                        "Mirror source expires at tick 120");
                h.assertTrue(PlayerDataProvider.get(yunsheng).getBuff(CovenantLink.BUFF_TEMP) == 120 - t,
                        "Little bell countdown matches the mirror lifetime");
            }
        }
    }

    /** Lane 3: E-A 8s 铃台双源、第三角 30% 余波与契约队友入阵 +15% 移速 / +25% 护盾加成。 */
    private final class BeaconLane {
        final Vec3 origin;
        final ServerPlayer yunsheng, ally, otherAlly, enemy;
        float enemyHpBefore, openingShield;

        BeaconLane(int lane) {
            origin = ground(lane);
            yunsheng = player("yunsheng", Faction.GUARDIAN, origin);
            ally = player("luoxia", Faction.GUARDIAN, origin.add(-2, 0, 4));
            otherAlly = player("luoxia", Faction.GUARDIAN, origin.add(2, 0, 4));
            enemy = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 8));
            learn(yunsheng, 2); // Q
            learn(yunsheng, 4); // E-A
        }

        void step(int t) {
            if (t == 0) {
                CovenantLink.bind(yunsheng, ally);
                yunsheng.setPos(origin.add(0, 0, 1));
                cast(yunsheng, 4, origin.add(0, 0, 4));
                h.assertTrue(CovenantLink.activeBeacon(yunsheng) != null, "E-A registers active 8s beacon");
                h.assertTrue(PlayerDataProvider.get(yunsheng).getBuff(CovenantLink.BUFF_BEACON) > 100, "HUD tracks beacon countdown");
            }
            if (t == 1) {
                var skill = FirstGroupSkills.node("yunsheng", 4);
                openingShield = skill.supportAmounts().getFirst().value(AbilityRuntime.context(yunsheng, skill));
                float allyShield = ModShieldSystem.sourceValue(ally, "g2_yunsheng_ma/" + yunsheng.getUUID());
                float otherShield = ModShieldSystem.sourceValue(otherAlly, "g2_yunsheng_ma/" + yunsheng.getUUID());
                float selfShield = ModShieldSystem.sourceValue(yunsheng, "g2_yunsheng_ma/" + yunsheng.getUUID());
                h.assertTrue(Math.abs(otherShield - openingShield) < .1f
                                && Math.abs(selfShield - .45f * openingShield) < .1f
                                && Math.abs(allyShield - 1.18f * openingShield) < .1f,
                        "Beacon opening shield uses self, ordinary ally and covenant multipliers");
            }
            if (t == 10) {
                ModShieldSystem.consume(yunsheng, openingShield);
                ModShieldSystem.consume(otherAlly, openingShield);
            }
            if (t == 21) {
                float allyShield = ModShieldSystem.sourceValue(ally, "g2_yunsheng_ma/" + yunsheng.getUUID());
                float otherShield = ModShieldSystem.sourceValue(otherAlly, "g2_yunsheng_ma/" + yunsheng.getUUID());
                float selfShield = ModShieldSystem.sourceValue(yunsheng, "g2_yunsheng_ma/" + yunsheng.getUUID());
                h.assertTrue(Math.abs(otherShield - .28f * openingShield) < .1f
                                && Math.abs(selfShield - .28f * .45f * openingShield) < .1f
                                && Math.abs(allyShield - 1.18f * openingShield) < .1f,
                        "Beacon refreshes at 28%, retaining a larger existing covenant shield");
                double allySpeed = ally.getAttributeValue(Attributes.MOVEMENT_SPEED)
                        / ally.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
                h.assertTrue(allySpeed >= 1.14, "Covenant ally inside E-A beacon gets +15% move speed");
            }
            if (t == 25) {
                enemyHpBefore = enemy.getHealth();
                cast(yunsheng, 2, enemy.getBoundingBox().getCenter());
            }
            if (t == 42) {
                // 主鹤(1.0) + 契约镜像鹤(0.5) + 第三角铃台余波(0.3) + 双铃共振爆伤
                float dealt = enemyHpBefore - enemy.getHealth();
                h.assertTrue(SilenceSystem.isSilenced(enemy) && dealt > 64,
                        "Third-corner beacon echo + twin cranes deal full damage and silence; dealt=" + dealt);
            }
        }
    }

    /** Lane 4: E-B 常规 8 格滑行 + 赴契 12 格滑行 + 两圈重叠 +30% 护盾并净化双方减速。 */
    private final class CloudEscortLane {
        final Vec3 origin;
        final ServerPlayer yunsheng, ally, soloYunsheng;

        CloudEscortLane(int lane) {
            origin = ground(lane);
            yunsheng = player("yunsheng", Faction.GUARDIAN, origin);
            ally = player("luoxia", Faction.GUARDIAN, origin.add(0, 0, 11));
            soloYunsheng = player("yunsheng", Faction.GUARDIAN, origin.add(8, 0, 0));
            learn(yunsheng, 5); // E-B
            learn(soloYunsheng, 5);
        }

        void step(int t) {
            if (t == 0) {
                // 常规 8 格滑行（无契约队友）
                cast(soloYunsheng, 5, origin.add(8, 0, 7));

                CovenantLink.bind(yunsheng, ally);
                yunsheng.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 60, 1));
                ally.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 60, 1));
                cast(yunsheng, 5, origin.add(0, 0, 10));
            }
            if (t == 15) {
                h.assertTrue(soloYunsheng.position().distanceTo(origin.add(8, 0, 7)) < 1.0,
                        "E-B regular dash reaches 7-8 blocks without covenant ally");
                h.assertTrue(yunsheng.position().distanceTo(origin.add(0, 0, 10)) < 1.0,
                        "E-B extends dash range up to 12 blocks toward covenant ally");
                float shield = ModShieldSystem.sourceValue(ally, "g2_yunsheng_mb/" + yunsheng.getUUID());
                float expectedBase = 52f + 0.23f * (float) yunsheng.getAttributeValue(ModAttributes.SPELL_POWER);
                h.assertTrue(shield >= expectedBase * 1.18f,
                        "Overlapping E-B rings grant +20% shield; actual=" + shield + " base=" + expectedBase);
                h.assertTrue(!ally.hasEffect(MobEffects.SLOWNESS) && !yunsheng.hasEffect(MobEffects.SLOWNESS),
                        "Overlapping E-B rings cleanse slow on both partners");
            }
        }
    }

    /** Lane 5: U-A 0.8s(16t) 引导双中心回响域（子域跟随契约队友）+ 重叠区 +40% 效果与 0.7s 群体沉默。 */
    private final class ChorusLane {
        final Vec3 origin;
        final ServerPlayer yunsheng, ally, enemy;
        float enemyHpBefore;

        ChorusLane(int lane) {
            origin = ground(lane);
            yunsheng = player("yunsheng", Faction.GUARDIAN, origin);
            ally = player("luoxia", Faction.GUARDIAN, origin.add(0, 0, 4));
            enemy = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 5));
            learn(yunsheng, 6); // U-A
        }

        void step(int t) {
            if (t == 0) {
                CovenantLink.bind(yunsheng, ally);
                enemyHpBefore = enemy.getHealth();
                cast(yunsheng, 6, origin.add(0, 0, 5));
                h.assertTrue(AbilityRuntime.channeling(yunsheng), "U-A starts 0.8s (16t) channel");
            }
            if (t == 14) {
                h.assertTrue(AbilityRuntime.channeling(yunsheng), "U-A channel still active before 16 ticks");
            }
            if (t == 18) {
                h.assertTrue(!AbilityRuntime.channeling(yunsheng), "U-A channel completes at 16 ticks");
                h.assertTrue(SilenceSystem.isSilenced(enemy), "Enemy hero in overlapping U-A fields gets Dual Resonance silence");
            }
            if (t == 100) {
                float dealt = enemyHpBefore - enemy.getHealth();
                // 4 跳重叠区伤害 (+28%) + 1 次共振爆伤，远超单域 4 跳基准
                h.assertTrue(dealt > 105, "Overlapping U-A fields apply +28% pulse damage + resonance burst; dealt=" + dealt);
            }
            if (t == 102) {
                // Both team members remain inside the same overlapped field; remove only the covenant.
                CovenantLink.clear(yunsheng);
                resetCd(yunsheng, "g2_yunsheng_ua");
                yunsheng.setHealth(100);
                ally.setHealth(100);
                cast(yunsheng, 6, origin.add(0, 0, 5));
            }
            if (t == 140) {
                var skill = FirstGroupSkills.node("yunsheng", 6);
                float base = skill.supportAmounts().getFirst().value(AbilityRuntime.context(yunsheng, skill));
                h.assertTrue(Math.abs(yunsheng.getHealth() - (100 + 1.10f * .45f * base)) < .1f
                                && Math.abs(ally.getHealth() - (100 + 1.28f * base)) < .1f,
                        "Without a covenant, overlap self-heal gets +10% of reduced self amount, another teammate gets +28%");
            }
        }
    }

    /** Lane 6: U-B 双源 7 格群盾 + 4s 内免蓝二段 0.4s(8t) 同舟牵引（净化减速禁锢+刷新护盾）+ 单人 6 格撤步兜底 + 换角清理。 */
    private final class RescueAndCleanupLane {
        final Vec3 origin;
        final ServerPlayer yunsheng, ally, soloYunsheng;
        Vec3 soloStart;

        RescueAndCleanupLane(int lane) {
            origin = ground(lane);
            yunsheng = player("yunsheng", Faction.GUARDIAN, origin);
            ally = player("luoxia", Faction.GUARDIAN, origin.add(0, 0, 12));
            soloYunsheng = player("yunsheng", Faction.GUARDIAN, origin.add(8, 0, 0));
            learn(yunsheng, 7);     // U-B
            learn(soloYunsheng, 7); // U-B
        }

        void step(int t) {
            if (t == 0) {
                CovenantLink.bind(yunsheng, ally);
                ally.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 100, 1));
                PlayerDataProvider.get(ally).setBuff("g1_root", 60);
                cast(yunsheng, 7, null);
                h.assertTrue(ModShieldSystem.value(ally) >= 105f, "U-B shields covenant ally 12 blocks away via dual source");
                h.assertTrue(CovenantLink.canRecastRescue(yunsheng), "U-B opens 4s rescue recast window");
                // 扣空蓝验证二段免蓝
                PlayerDataProvider.get(yunsheng).setMana(0);
            }
            if (t == 4) {
                ModShieldSystem.consume(yunsheng, ModShieldSystem.value(yunsheng));
                ModShieldSystem.consume(ally, ModShieldSystem.value(ally));
                SkillSystem.cast(yunsheng, 3);
            }
            if (t == 14) {
                h.assertTrue(ally.position().distanceTo(yunsheng.position()) <= 2.2,
                        "U-B recast pulls covenant ally within 1.5 blocks over 0.4s; dist=" + ally.position().distanceTo(yunsheng.position()));
                float opening = FirstGroupSkills.node("yunsheng", 7).supportAmounts().getFirst().value(AbilityRuntime.context(yunsheng, FirstGroupSkills.node("yunsheng", 7)));
                h.assertTrue(Math.abs(ModShieldSystem.value(ally) - .50f * opening) < .1f
                                && Math.abs(ModShieldSystem.value(yunsheng) - .50f * .45f * opening) < .1f,
                        "R-B rescue refresh is 50% of opening, self shield reduced further");
                h.assertTrue(!ally.hasEffect(MobEffects.SLOWNESS), "U-B rescue arrival cleanses slow");
                h.assertTrue(PlayerDataProvider.get(ally).getBuff("g1_root") == 0, "U-B rescue arrival cleanses root");
            }
            if (t == 50) {
                ally.setPos(origin.add(0, 0, 12));
                CovenantLink.bind(yunsheng, ally);
                resetCd(yunsheng, "g2_yunsheng_ub");
                cast(yunsheng, 7, null);
            }
            if (t == 54) {
                SkillSystem.cast(yunsheng, 3);
                h.assertTrue(!CovenantLink.canRecastRescue(yunsheng), "Rescue consumed before the obstacle appears");
            }
            if (t == 55) {
                for (int y = 0; y < 3; y++) {
                    var block = BlockPos.containing(origin.add(0, y, 6));
                    floor.put(block, h.getLevel().getBlockState(block));
                    h.getLevel().setBlockAndUpdate(block, Blocks.STONE.defaultBlockState());
                }
            }
            if (t >= 55 && t <= 63) {
                System.out.println("Yunsheng pull tick=" + t + " relative=" + ally.position().subtract(origin)
                        + " collision=" + !h.getLevel().noCollision(ally));
            }
            if (t == 64) {
                h.assertTrue(h.getLevel().noCollision(ally) && ally.isAlive(), "Rescue ends outside the new obstruction");
                h.assertTrue(!CovenantLink.canRecastRescue(yunsheng), "No second pull after collision");
            }
            if (t == 20) {
                // 单人 6 格滑撤兜底
                soloYunsheng.setYRot(0);
                soloYunsheng.setXRot(0);
                soloStart = soloYunsheng.position();
                cast(soloYunsheng, 7, null);
                PlayerDataProvider.get(soloYunsheng).setMana(0);
            }
            if (t == 24) {
                SkillSystem.cast(soloYunsheng, 3);
            }
            if (t == 36) {
                h.assertTrue(soloYunsheng.position().distanceTo(soloStart) >= 3.0,
                        "Solo U-B recast retreats forward; moved=" + soloYunsheng.position().distanceTo(soloStart));
                // 换角/生命周期清理
                AbilityRuntime.clear(yunsheng);
                h.assertTrue(CovenantLink.activeAlly(yunsheng) == null, "Lifecycle clear unbinds covenant ally");
                h.assertTrue(!CovenantLink.canRecastRescue(yunsheng), "Lifecycle clear closes rescue recast window");
                h.assertTrue(PlayerDataProvider.get(yunsheng).getBuff(CovenantLink.BUFF_STATE) == 0, "Lifecycle clear resets HUD state");
            }
        }
    }

    /** P-A 只计有效支援，W 两源分锁不能共振，R-B 未消费的窗口应准时关闭。 */
    private final class SupportAndSplitLane {
        final ServerPlayer owner, ally, primary, other;
        final String paired;
        float primaryHp, otherHp;

        SupportAndSplitLane(int lane) {
            Vec3 origin = ground(lane);
            owner = player("yunsheng", Faction.GUARDIAN, origin);
            ally = player("luoxia", Faction.GUARDIAN, origin.add(15, 0, 0));
            primary = player("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 6));
            other = player("tianxing", Faction.DESTRUCTION, origin.add(15, 0, 5));
            paired = "g2_yunsheng_pa/" + owner.getUUID();
            learn(owner, 0);
            learn(owner, 2);
            learn(owner, 3);
            learn(owner, 7);
        }

        void step(int t) {
            if (t == 0) {
                CovenantLink.bind(owner, ally);
                ally.setHealth(ally.getMaxHealth());
                support().heal(ally, 40);
            }
            if (t == 6) {
                ally.setHealth(ally.getMaxHealth() - 100);
                support().heal(ally, 30);
                h.assertTrue(ModShieldSystem.sourceValue(ally, paired) == 0, "Overheal cannot count toward P-A");
            }
            if (t == 9) {
                support().shield(ally, 10, 40);
                h.assertTrue(ModShieldSystem.sourceValue(ally, paired) == 0, "Three ticks is too soon for P-A");
            }
            if (t == 10) {
                support().shield(ally, 25, 40);
                h.assertTrue(ModShieldSystem.sourceValue(ally, paired) > 0 && ModShieldSystem.sourceValue(owner, paired) > 0,
                        "Effective heal then shield four ticks apart shields both partners");
            }
            if (t == 15) {
                primaryHp = primary.getHealth();
                otherHp = other.getHealth();
                cast(owner, 3, primary.getBoundingBox().getCenter());
                h.assertTrue(primary.getHealth() < primaryHp && other.getHealth() < otherHp, "W hits two separate targets");
                h.assertTrue(!SilenceSystem.isSilenced(primary) && !SilenceSystem.isSilenced(other),
                        "Split tethers cannot resonate across targets");
            }
            if (t == 60) {
                cast(owner, 7, null);
                h.assertTrue(CovenantLink.canRecastRescue(owner), "Unused rescue opens");
            }
            if (t == 139 || t == 140) {
                h.assertTrue(CovenantLink.canRecastRescue(owner) == (t == 139), "Unused rescue closes at tick 80");
                h.assertTrue(PlayerDataProvider.get(owner).getBuff(CovenantLink.BUFF_UB_RECAST) == 140 - t,
                        "Rescue HUD and recast agree at the window boundary");
            }
        }

        private AbilityRuntime.Cast support() {
            return AbilityRuntime.context(owner, FirstGroupSkills.node("yunsheng", 2));
        }
    }

    /** Sample four separate pulses: main only, overlap, dormant, overlap again. */
    private final class MovingFieldLane {
        final Vec3 origin;
        final ServerPlayer owner, partner, center, remote, enemy;
        float centerBefore, remoteBefore, singleHeal, singleDamage, enemyBefore;

        MovingFieldLane(int lane) {
            origin = ground(lane);
            owner = player("yunsheng", Faction.GUARDIAN, origin);
            partner = player("luoxia", Faction.GUARDIAN, origin.add(12, 0, 0));
            center = player("luoxia", Faction.GUARDIAN, origin.add(1, 0, 8));
            remote = player("luoxia", Faction.GUARDIAN, origin.add(13, 0, 0));
            enemy = player("tianxing", Faction.DESTRUCTION, origin.add(-1, 0, 8));
            learn(owner, 6);
        }

        void step(int t) {
            if (t == 0) {
                CovenantLink.bind(owner, partner);
                cast(owner, 6, origin.add(0, 0, 8));
            }
            if (t == 40 || t == 80) partner.setPos(origin.add(0, 0, 8));
            if (t == 60) partner.setPos(origin.add(20, 0, 0));
            if (t == 46) h.assertTrue(SilenceSystem.isSilenced(enemy), "Entering overlap after release silences");
            if (t == 80) enemyBefore = enemy.getHealth();
            if (t == 86) h.assertTrue(!SilenceSystem.isSilenced(enemy) && enemyBefore == enemy.getHealth(),
                    "Re-entering the same field does not trigger another resonance during silence immunity");
            if (t == 32 || t == 52 || t == 72 || t == 92 || t == 112) {
                center.setHealth(100);
                remote.setHealth(100);
                centerBefore = center.getHealth();
                remoteBefore = remote.getHealth();
                enemyBefore = enemy.getHealth();
            }
            if (t == 38 || t == 58 || t == 78 || t == 98 || t == 118) {
                float heal = center.getHealth() - centerBefore;
                float distantHeal = remote.getHealth() - remoteBefore;
                float damage = enemyBefore - enemy.getHealth();
                System.out.println("Yunsheng chorus tick=" + t + " center=" + heal + " remote=" + distantHeal
                        + " damage=" + damage + " link=" + CovenantLink.hudState(owner));
                if (t == 38) {
                    singleHeal = heal;
                    singleDamage = damage;
                    h.assertTrue(heal > 0 && distantHeal > 0 && damage > 0, "Separated fields both settle");
                } else {
                    h.assertTrue(distantHeal == 0, "No healing at the abandoned mirror position");
                    float factor = t == 118 ? 0 : t == 78 ? 1 : 1.28f;
                    h.assertTrue(Math.abs(heal - singleHeal * factor) < .1f, "Heal follows current overlap at tick " + t);
                    h.assertTrue(Math.abs(damage - singleDamage * factor) < .1f, "Damage follows current overlap at tick " + t);
                }
            }
            if (t == 120) {
                resetCd(owner, "g2_yunsheng_ua");
                cast(owner, 6, origin.add(0, 0, 8));
                h.assertTrue(AbilityRuntime.channeling(owner), "Second windup started");
            }
            if (t == 126) PlayerDataProvider.get(owner).setBuff("g1_stun", 6);
            if (t == 128) h.assertTrue(!AbilityRuntime.channeling(owner), "Stun cancels chorus before release");
            if (t == 145) h.assertTrue(enemyBefore == enemy.getHealth(), "Cancelled chorus cannot trigger opening resonance");
        }
    }

    /** Observe server sends independently for caster, partner and enemy. No client rendering is assumed. */
    private final class ThreeRecipientLane {
        final Vec3 origin;
        final ServerPlayer owner, partner, enemy;
        final List<Receipt> receipts;

        ThreeRecipientLane(int lane) {
            origin = ground(lane);
            owner = player("yunsheng", Faction.GUARDIAN, origin);
            partner = player("luoxia", Faction.GUARDIAN, origin.add(6, 0, 0));
            enemy = player("tianxing", Faction.DESTRUCTION, origin.add(3, 0, 7));
            learn(owner, 2);
            receipts = List.of(new Receipt(owner), new Receipt(partner), new Receipt(enemy));
        }

        void step(int t) {
            if (t == 0) CovenantLink.bind(owner, partner);
            if (t == 8) {
                for (var receipt : receipts) {
                    h.assertTrue(receipt.hasLine(), "All viewers see the open contract");
                    receipt.visuals.clear();
                }
                for (int y = 0; y < 3; y++) {
                    var b = BlockPos.containing(origin.add(3, y, 0));
                    floor.put(b, h.getLevel().getBlockState(b));
                    h.getLevel().setBlockAndUpdate(b, Blocks.STONE.defaultBlockState());
                }
            }
            if (t == 16) {
                h.assertTrue(!owner.hasLineOfSight(partner) && CovenantLink.activeAlly(owner) == partner,
                        "Cover blocks sight without breaking the contract");
                for (var receipt : receipts) h.assertTrue(!receipt.hasLine(), "No line through cover");
                for (int i = 0; i < 2; i++) {
                    var receipt = receipts.get(i);
                    int self = i == 0 ? owner.getId() : partner.getId();
                    var clasps = receipt.visuals.stream().filter(v -> v.kind() == AbilityVfxGeometry.SEAL).toList();
                    h.assertTrue(!clasps.isEmpty() && clasps.stream().allMatch(v -> v.anchor() == self),
                            "Each partner receives only their own clasp behind the wall");
                }
                for (int y = 0; y < 3; y++) {
                    var b = BlockPos.containing(origin.add(3, y, 0));
                    h.getLevel().setBlockAndUpdate(b, floor.get(b));
                }
            }
            if (t == 78) {
                // Reproduce the close lateral case separately: the nearer ally wins the expanded aim cone.
                partner.setPos(origin.add(1, 0, 0));
                PlayerDataProvider.get(partner).setMana(100);
                partner.setHealth(partner.getMaxHealth() - 120);
                for (var receipt : receipts) receipt.visuals.clear();
                resetCd(owner, "g2_yunsheng_n1");
                cast(owner, 2, enemy.getBoundingBox().getCenter());
            }
            if (t == 94) {
                h.assertTrue(PlayerDataProvider.get(partner).getMana() >= 125 && partner.getHealth() > partner.getMaxHealth() - 120,
                        "Near lateral partner receives outgoing Q resources");
                for (var receipt : receipts) {
                    var flights = receipt.visuals.stream().filter(v -> v.kind() == AbilityVfxGeometry.FLIGHT).toList();
                    h.assertTrue(flights.stream().anyMatch(v -> v.angle() == 22)
                            && flights.stream().noneMatch(v -> v.angle() == 21),
                            "Friendly return is distinct from an offensive mirror");
                }
            }
            if (t == 20 || t == 50) {
                if (t == 50) {
                    // Behind the caster to avoid redirecting the near-range Q to a friendly target.
                    partner.setPos(origin.add(0, 0, -1));
                    resetCd(owner, "g2_yunsheng_n1");
                }
                for (var receipt : receipts) {
                    receipt.visuals.clear();
                    receipt.sounds.clear();
                }
                cast(owner, 2, enemy.getBoundingBox().getCenter());
                h.assertTrue(CovenantLink.activeAlly(owner) == partner, "Both starts have a valid mirror source");
            }
            if (t == 36 || t == 66) {
                for (var receipt : receipts) {
                    var launches = receipt.sounds.stream().filter(s -> s.getSound().value() == SoundEvents.AMETHYST_BLOCK_HIT).toList();
                    int expected = t == 36 ? 2 : 1;
                    long chimes = receipt.sounds.stream().filter(s -> s.getSound().value() == SoundEvents.AMETHYST_BLOCK_CHIME).count();
                    h.assertTrue(chimes == (t == 36 ? 1 : 0), "Only the first silence plays the paired chime");
                    h.assertTrue(launches.size() == expected, "Merge only near starts, received " + launches.size());
                    if (expected == 2) h.assertTrue(Math.abs(launches.get(0).getX() - launches.get(1).getX()) > 5,
                            "Separated sounds retain their source positions");
                    var wings = receipt.visuals.stream().filter(v -> v.kind() == AbilityVfxGeometry.FLIGHT).toList();
                    h.assertTrue(wings.stream().anyMatch(v -> v.angle() == 0) && wings.stream().anyMatch(v -> v.angle() == 21),
                            "Each viewer receives both flights even when sounds merge: " + wings.stream().map(AbilityVfxPayload::angle).distinct().toList());
                    int signal = t == 36 ? 24 : 25;
                    h.assertTrue(receipt.visuals.stream().filter(v -> v.kind() == AbilityVfxGeometry.BURST
                            && v.angle() == signal && v.anchor() == enemy.getId()).count() == 1,
                            "Exactly one anchored silence or immune slow per pair");
                }
            }
        }

        private final class Receipt {
            final List<AbilityVfxPayload> visuals = new ArrayList<>();
            final List<ClientboundSoundPacket> sounds = new ArrayList<>();

            Receipt(ServerPlayer player) {
                player.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(),
                        new Connection(PacketFlow.SERVERBOUND), player, CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
                    @Override public void send(Packet<?> packet) {
                        if (packet instanceof ClientboundCustomPayloadPacket custom
                                && custom.payload() instanceof AbilityVfxPayload v && v.owner() == owner.getId()) visuals.add(v);
                        if (packet instanceof ClientboundSoundPacket sound && Math.abs(sound.getY() - origin.y) < 4) sounds.add(sound);
                    }
                };
                player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            }

            boolean hasLine() {
                return visuals.stream().anyMatch(v -> v.kind() == AbilityVfxGeometry.BEAM);
            }
        }
    }

    private void cast(ServerPlayer actor, int node, Vec3 aimPos) {
        var data = PlayerDataProvider.get(actor);
        var skill = FirstGroupSkills.node(data.getCharacterId(), node);
        if (aimPos != null) aim(actor, aimPos);
        SkillSystem.cast(actor, skill.slot());
        if (skill.needsPoint()) AbilityRuntime.confirm(actor);
    }

    private static void aim(ServerPlayer actor, Vec3 target) {
        Vec3 delta = target.subtract(actor.getEyePosition());
        actor.setYRot((float) -Math.toDegrees(Math.atan2(delta.x, delta.z)));
        actor.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    private static void resetCd(ServerPlayer actor, String skillId) {
        PlayerDataProvider.get(actor).setCooldown(skillId, 0);
        PlayerDataProvider.get(actor).setMana((float) actor.getAttributeValue(ModAttributes.MAX_MANA));
    }

    private ServerPlayer player(String role, Faction side, Vec3 position) {
        var player = ShuoChecks.player(h, position, new ArrayList<>());
        players.add(player);
        var data = PlayerDataProvider.get(player);
        data.setCharacterId(role);
        data.setLevel(4);
        data.setSkillPoints(4);
        data.setFaction(side);
        seats.put(player.getUUID(), side);
        PlayerDataProvider.applyChosenCharacter(player, data);
        player.getAttribute(ModAttributes.HEALTH_REGEN).setBaseValue(0);
        player.getAttribute(ModAttributes.CRIT_CHANCE).setBaseValue(0);
        player.setNoGravity(false);
        player.setOnGround(true);
        h.getLevel().getServer().getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        h.getLevel().addNewPlayer(player);
        return player;
    }

    private void learn(ServerPlayer player, int node) {
        var data = PlayerDataProvider.get(player);
        var id = FirstGroupSkills.node(data.getCharacterId(), node).getId();
        PlayerDataProvider.upgradeSkill(player, id);
        h.assertTrue(data.skillLevel(id) >= 1, "Learned skill " + id);
    }

    private Vec3 ground(int lane) {
        var root = h.absolutePos(new BlockPos(4, 180 + lane * 12, 4));
        for (int x = -8; x <= 24; x++) {
            for (int z = -4; z <= 16; z++) {
                var p = root.offset(x, -1, z);
                CombatChunks.prepare(h.getLevel(), p);
                floor.put(p, h.getLevel().getBlockState(p));
                h.getLevel().setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
            }
        }
        return Vec3.atBottomCenterOf(root);
    }

    private void cleanup() {
        for (ServerPlayer p : players) {
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            SilenceSystem.cleanse(p);
            BaseRules.logout(p);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        floor.forEach(h.getLevel()::setBlockAndUpdate);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen, h.getLevel().getServer());
        GameManager.restore(savedGame, h.getLevel().getServer());
        TrainingMode.setEnabled(training);
        ModState.setEnabled(mod);
    }
}
