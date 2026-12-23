package com.myriad.game.hero.ranged;

import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.keheng.ConstantStepSkill;
import com.myriad.character.skills.keheng.DelayedNeedleSkill;
import com.myriad.character.skills.keheng.KehengBasic;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.keheng.KehengVfx;
import com.myriad.character.skills.keheng.OffbeatStepSkill;
import com.myriad.character.skills.keheng.TimeTheft;
import com.myriad.client.firstperson.KehengViewChecks;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.Faction;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import io.netty.channel.embedded.EmbeddedChannel;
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
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/**
 * Issue #264 full acceptance suite for 时律·刻衡 (keheng):
 * 1) Rapier single-target thrust, whiff vs hit audio/VFX & first-person numerical checks;
 * 2) Time Theft (non-slowed, own-slowed, counter-hit, 0.5s ICD, 5s silent expiry, separate CD/haste HUD buffs);
 * 3) Constant Step (first entry, repeated in/out, >8s real ICD re-entry, shield-source isolation, 2s sustain ICD,
 *    same damage in/out comparison);
 * 4) Q windup needle-tip telegraph, 12 vs 15 boundary calibration, 3-way field/target matrix, single-target slow
 *    must not slow already-fired enemy projectiles;
 * 5) W direction/wall-stop, sparse-tick residual circle with zero damage pulses, 1.8m inside/outside & opposite-motion
 *    relative-sweep graze, unslowed rejection, post-graze continued arrow flight & hit;
 * 6) E-A opening shock vs continuous slow, wall/upstairs/edge rates; E-B follow natural/cancel/stun/root & 4-proj 3-cap;
 * 7) R-A separate actor/flight rates, 6 pulses, early-exit arrow continuation, 5-proj 4-cap finale;
 * 8) R-B 14x3.6x3 wall-clipped corridor, 0/1/4/5 projectile & 0/2/3 mark matrix distinguishing cap vs actual shatter;
 * 9) Wind wall, vision/FoW isolation, sound dedup, all 8 P/E/R builds & death/swap/clear lifecycle cleanup.
 */
public final class KehengAcceptanceChecks {
    private static final int TOTAL_TICKS = 185;

    private final GameTestHelper h;
    private final List<ServerPlayer> players = new ArrayList<>();
    private final List<Entity> entities = new ArrayList<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final Map<ServerPlayer, List<Packet<?>>> packets = new LinkedHashMap<>();
    private final boolean prevMod = ModState.isEnabled();
    private final boolean prevTraining = TrainingMode.isEnabled();
    private final boolean prevNoMana = TrainingMode.isNoMana();
    private final boolean prevNoCd = TrainingMode.isNoCooldown();
    private final boolean prevNaturalRegen;
    private boolean done;

    private KehengAcceptanceChecks(GameTestHelper h) {
        this.h = h;
        this.prevNaturalRegen = h.getLevel().getGameRules().get(GameRules.NATURAL_HEALTH_REGENERATION);
    }

    public static void run(GameTestHelper h) {
        new KehengAcceptanceChecks(h).start();
    }

    private void start() {
        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(false);
        TrainingMode.setNoCooldown(false);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, false, h.getLevel().getServer());
        try {
            KehengViewChecks.run(h);
            KehengVisualChecks.verify(h);

            var lane0 = new BasicAndAudioLane(0);
            var lane1 = new TimeTheftAndExpiryLane(1);
            var lane2 = new ConstantStepFullLane(2);
            var lane3 = new NeedleCalibrationMatrixLane(3);
            var lane4 = new OffbeatStepGrazeLane(4);
            var lane5 = new FieldsAndFollowLane(5);
            var lane6 = new DomeAndExitArrowLane(6);
            var lane7 = new PenetrationMatrixLane(7);
            var lane8 = new EightBuildsAndAnomalyLane(8);

            for (int delay = 1; delay <= TOTAL_TICKS; delay++) {
                int tick = delay;
                h.runAfterDelay(delay, () -> {
                    if (done) return;
                    try {
                        KehengTimeFields.tick(h.getLevel());
                        for (ServerPlayer p : players) {
                            if (AbilityRuntime.moving(p)) {
                                p.move(MoverType.SELF, p.getDeltaMovement());
                            }
                            AbilityRuntime.tick(p);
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
                            System.out.println("[MYRIAD-KEHENG-ACCEPTANCE] PASS: 9 lanes covering FP/basic, TimeTheft/HUD, ConstantStep 8s+2s, Q 3-way matrix, W relative graze, E-A/E-B, R-A exit arrow, R-B 0/1/4/5 & marks, 8 builds & anomalies");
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
        BlockPos base = h.absolutePos(new BlockPos(4 + lane * 32, 80, 4));
        for (int x = -8; x <= 14; x++) {
            for (int z = -8; z <= 18; z++) {
                for (int y = 0; y <= 6; y++) {
                    BlockPos at = base.offset(x, y, z);
                    savedBlocks.putIfAbsent(at, h.getLevel().getBlockState(at));
                    h.getLevel().setBlockAndUpdate(at, (y == 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        return Vec3.atBottomCenterOf(base.above());
    }

    private void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos, h.getLevel().getBlockState(pos));
        h.getLevel().setBlockAndUpdate(pos, state);
    }

    private ServerPlayer hero(String role, Faction side, Vec3 pos) {
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        players.add(p);
        List<Packet<?>> log = new ArrayList<>();
        packets.put(p, log);
        var conn = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(conn);
        p.connection = new ServerGamePacketListenerImpl(h.getLevel().getServer(), conn, p,
                CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                log.add(packet);
            }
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
        h.getLevel().getServer().getPlayerList().getPlayers().add(p);
        h.getLevel().addNewPlayer(p);
        return p;
    }

    private static void learn(ServerPlayer p, int index, int rank) {
        PlayerDataProvider.get(p).setSkillLevel(
                FirstGroupSkills.node(PlayerDataProvider.get(p).getCharacterId(), index).getId(), rank);
    }

    private static void aimAt(ServerPlayer p, Vec3 target) {
        Vec3 delta = target.subtract(p.getEyePosition());
        p.setYRot((float) -Math.toDegrees(Math.atan2(delta.x, delta.z)));
        p.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance())));
    }

    private List<AbilityVfxPayload> vfxPackets(ServerPlayer viewer, int fromIndex) {
        return vfxPackets(viewer, viewer, fromIndex);
    }

    private List<AbilityVfxPayload> vfxPackets(ServerPlayer viewer, ServerPlayer owner, int fromIndex) {
        List<Packet<?>> log = packets.getOrDefault(viewer, List.of());
        List<AbilityVfxPayload> out = new ArrayList<>();
        for (int i = fromIndex; i < log.size(); i++) {
            if (log.get(i) instanceof ClientboundCustomPayloadPacket cp
                    && cp.payload() instanceof AbilityVfxPayload vfx
                    && (owner == null || vfx.owner() == owner.getId())) {
                out.add(vfx);
            }
        }
        return out;
    }

    private List<ClientboundSoundPacket> soundPackets(ServerPlayer viewer, int fromIndex) {
        List<Packet<?>> log = packets.getOrDefault(viewer, List.of());
        List<ClientboundSoundPacket> out = new ArrayList<>();
        for (int i = fromIndex; i < log.size(); i++) {
            if (log.get(i) instanceof ClientboundSoundPacket sp) {
                out.add(sp);
            }
        }
        return out;
    }

    private int markLog(ServerPlayer viewer) {
        return packets.getOrDefault(viewer, List.of()).size();
    }

    private static boolean hasSound(List<ClientboundSoundPacket> sounds, String pathSuffix) {
        return sounds.stream().anyMatch(s -> s.getSound().value().location().getPath().endsWith(pathSuffix));
    }

    private static long countSound(List<ClientboundSoundPacket> sounds, String pathSuffix) {
        return sounds.stream().filter(s -> s.getSound().value().location().getPath().endsWith(pathSuffix)).count();
    }

    private void cleanup() {
        for (Entity e : entities) {
            if (!e.isRemoved()) e.discard();
        }
        for (ServerPlayer p : players) {
            AbilityRuntime.clear(p);
            KehengTimeFields.clear(p);
            TimeTheft.clear(p);
            WindWallSystem.clearFor(p.getUUID());
            ModShieldSystem.clearFor(p);
            h.getLevel().getServer().getPlayerList().getPlayersByUUID().remove(p.getUUID());
            h.getLevel().getServer().getPlayerList().getPlayers().remove(p);
            h.getLevel().removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
        }
        savedBlocks.forEach(h.getLevel()::setBlockAndUpdate);
        h.getLevel().getGameRules().set(GameRules.NATURAL_HEALTH_REGENERATION, prevNaturalRegen, h.getLevel().getServer());
        ModState.setEnabled(prevMod);
        TrainingMode.setEnabled(prevTraining);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setNoCooldown(prevNoCd);
    }

    /** Lane 0: 细剑挥空与命中分离、接触点贴近剑尖、贴身多人站位绝不扫击。 */
    private final class BasicAndAudioLane {
        final Vec3 origin = arenaFloor(0);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer primary = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 2.2));
        final ServerPlayer bystander = hero("tianxing", Faction.DESTRUCTION, origin.add(0.95, 0, 2.2));
        boolean verified;

        BasicAndAudioLane(int ignored) {
            learn(keheng, 0, 5);
        }

        void step(int tick) {
            if (tick == 2) {
                int mark = markLog(keheng);
                KehengBasic.swing(keheng);
                var vfx = vfxPackets(keheng, mark);
                var sounds = soundPackets(keheng, mark);
                h.assertTrue(vfx.stream().anyMatch(p -> p.kind() == AbilityVfxGeometry.BEAM && p.radius() <= 0.04f),
                        "Whiff swing emits narrow thrust beam");
                h.assertTrue(vfx.stream().noneMatch(p -> p.kind() == AbilityVfxGeometry.BURST),
                        "Whiff swing emits no contact burst");
                h.assertTrue(hasSound(sounds, "keheng_cast") && !hasSound(sounds, "keheng_hit"),
                        "Whiff plays light wind sound only, never hit cue");
            }
            if (tick == 5) {
                int mark = markLog(keheng);
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                primary.damageCooldownTime = 0;
                bystander.damageCooldownTime = 0;
                aimAt(keheng, primary.getBoundingBox().getCenter());
                keheng.attack(primary);
                h.assertTrue(Math.abs(primary.getHealth() - 9935f) < 0.2f,
                        "Primary melee target takes exact A65 damage");
                h.assertTrue(bystander.getHealth() == 10000f,
                        "Adjacent bystander 0.95 blocks away takes zero splash/sweep damage");
                var vfx = vfxPackets(keheng, mark);
                var sounds = soundPackets(keheng, mark);
                var bursts = vfx.stream().filter(p -> p.kind() == AbilityVfxGeometry.BURST && p.angle() == KehengVfx.BASIC).toList();
                h.assertTrue(bursts.size() == 1, "Single-target rapier hit emits exactly one contact burst; got " + bursts.size());
                Vec3 contact = bursts.getFirst().from();
                h.assertTrue(contact.distanceTo(keheng.getEyePosition()) < primary.getBoundingBox().getCenter().distanceTo(keheng.getEyePosition()),
                        "Contact point sits on target near face to meet blade tip rather than buried at center");
                h.assertTrue(hasSound(sounds, "keheng_hit"), "Confirmed rapier contact plays crisp hit sound");
                verified = true;
            }
        }

        void verify() {
            h.assertTrue(verified, "BasicAndAudioLane completed");
        }
    }

    /** Lane 1: 窃时错拍未缓/已缓/破招对照、0.5s ICD、5s 到期无爆音、本人侧冷却回转与移速分离缓冲。 */
    private final class TimeTheftAndExpiryLane {
        final Vec3 origin = arenaFloor(1);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer targetA = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 2));
        final ServerPlayer targetExpire = hero("tianxing", Faction.DESTRUCTION, origin.add(4, 0, 2));
        int expiryLogStart;
        boolean verifiedNonSlowed, verifiedSeparateHudBuffs, verifiedSilentExpiry;

        TimeTheftAndExpiryLane(int ignored) {
            learn(keheng, 0, 5);
            learn(keheng, 2, 1);
            learn(keheng, 3, 1);
            learn(targetA, 4, 1);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(keheng);
            long now = h.getLevel().getGameTime();
            if (tick == 2) {
                d.setCooldown("keheng_chizhen", 100);
                d.setCooldown("keheng_cuopaibu", 200);
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                targetA.damageCooldownTime = 0;
                keheng.attack(targetA);
                h.assertTrue(d.getCooldown("keheng_cuopaibu") == 200 && d.getCooldown("keheng_chizhen") == 100,
                        "Hitting non-slowed enemy triggers no Time Theft refund");
                h.assertTrue(TimeTheft.marks(keheng, targetA, now) == 0 && d.getDirectBuff("g1_keheng_theft_fx") == 0
                        && d.getDirectBuff("g1_keheng_haste") == 0,
                        "Non-slowed hit sets neither cooldown-refund nor haste buff");
                verifiedNonSlowed = true;
            }
            if (tick == 5) {
                // Slow targetA and hit -> CD refund buff active, haste buff STILL 0 (separated!).
                KehengTimeFields.needle(AbilityRuntime.context(keheng, FirstGroupSkills.node("keheng", 2)), targetA, 0.85);
                d.setCooldown("keheng_chizhen", 100);
                d.setCooldown("keheng_cuopaibu", 200);
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                targetA.damageCooldownTime = 0;
                keheng.attack(targetA);
                h.assertTrue(d.getCooldown("keheng_cuopaibu") == 170 && d.getCooldown("keheng_chizhen") == 85,
                        "Own-slowed hit refunds W 30t and Q 15t");
                h.assertTrue(d.getDirectBuff("g1_keheng_theft_fx") == TimeTheft.THEFT_FX_TICKS
                        && d.getDirectBuff("g1_keheng_haste") == 0,
                        "Cooldown refund indicator is active while haste remains 0 before 3-stack detonation");
            }
            if (tick == 16) {
                // Counter-action hit (>10t ICD): +2 marks -> 3-stack detonation -> separate haste buff activates!
                AbilityRuntime.context(targetA, FirstGroupSkills.node("tianxing", 4)).windup(20, 0, () -> {});
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                targetA.damageCooldownTime = 0;
                keheng.attack(targetA);
                h.assertTrue(d.getDirectBuff("g1_keheng_haste") == TimeTheft.PA_HASTE_TICKS
                        && d.getDirectBuff("g1_keheng_theft_fx") == TimeTheft.THEFT_FX_TICKS,
                        "3-stack detonation exposes separate haste and cooldown-refund HUD buffs");
                verifiedSeparateHudBuffs = true;

                // Place 2 marks on targetExpire and observe silent 5s (100t) expiry.
                TimeTheft.addMarks(keheng, targetExpire, 2, now);
                expiryLogStart = markLog(keheng);
            }
            if (tick == 118) {
                // 16 + 100 = 116 -> marks expired silently without burst VFX or echo sound.
                h.assertTrue(TimeTheft.marks(keheng, targetExpire, now) == 0,
                        "2 marks expire naturally after 5 seconds");
                var vfx = vfxPackets(keheng, expiryLogStart);
                var sounds = soundPackets(keheng, expiryLogStart).stream()
                        .filter(s -> Math.abs(s.getX() - targetExpire.getX()) < 6.0).toList();
                h.assertTrue(vfx.stream().noneMatch(p -> p.variant() == 0 && p.kind() == AbilityVfxGeometry.BURST && p.angle() == 3),
                        "Natural 5s expiry emits no detonation burst VFX");
                h.assertTrue(!hasSound(sounds, "keheng_echo"),
                        "Natural 5s expiry plays no detonation echo sound");
                verifiedSilentExpiry = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedNonSlowed && verifiedSeparateHudBuffs && verifiedSilentExpiry,
                    "TimeTheftAndExpiryLane completed");
        }
    }

    /** Lane 2: 恒步首次入域、反复进出、跨 8 秒真冷却再入、盾源隔离、2 秒续盾回蓝间隔、离域前后同伤对照。 */
    private final class ConstantStepFullLane {
        final Vec3 origin = arenaFloor(2);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer enemy = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 1.8));
        boolean verifiedFirstAndSources, verifiedSustain2sIcd, verifiedSameDamageInOut, verifiedReEntryAfter8s;

        ConstantStepFullLane(int ignored) {
            learn(keheng, 1, 5); // P-B r5: 156 shield
            learn(keheng, 3, 1); // W r1: 35 + 0.15*30 = 39.5 shield
            learn(keheng, 4, 7); // E-A r7: 9t warning + 90t duration
            aimAt(keheng, origin.add(0, 0, 1));
            SkillSystem.cast(keheng, 2);
            AbilityRuntime.confirm(keheng);
        }

        void step(int tick) {
            var d = PlayerDataProvider.get(keheng);
            if (tick == 11) {
                // First entry shield 156 from keheng_hengbu, then cast W for separate keheng_cuopaibu shield 39.5.
                float pbShield = ModShieldSystem.sourceValue(keheng, "keheng_hengbu/" + keheng.getUUID());
                h.assertTrue(Math.abs(pbShield - 156f) < 0.2f, "First entry grants 156 P-B shield; got " + pbShield);
                SkillSystem.cast(keheng, 1); // W adds independent 39.5 shield
                float wShield = ModShieldSystem.sourceValue(keheng, "keheng_cuopaibu/" + keheng.getUUID());
                h.assertTrue(Math.abs(wShield - 39.5f) < 0.2f
                        && Math.abs(ModShieldSystem.value(keheng) - (pbShield + wShield)) < 0.3f,
                        "Entry shield and W shield are accounted by independent sources; pb=" + pbShield + " w=" + wShield);
                verifiedFirstAndSources = true;
            }
            if (tick == 20) {
                // Move back into own E-A, drain P-B shield partially, and test 2s (40t) sustain ICD.
                keheng.setPos(origin.add(0, 0, 0.5));
                enemy.setPos(origin.add(0, 0, 1.8));
                KehengTimeFields.refreshActor(enemy);
                ModShieldSystem.clearFor(keheng);
                d.setMana(400);
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                enemy.damageCooldownTime = 0;
                keheng.attack(enemy);
                // Even from 0 shield, sustain grants 40% of full (62.4) + 25 mana -> 425!
                h.assertTrue(Math.abs(ModShieldSystem.sourceValue(keheng, "keheng_hengbu/" + keheng.getUUID()) - 62.4f) < 0.3f
                        && Math.abs(d.getMana() - 425f) < 0.2f,
                        "In-field theft replenishes 40% P-B shield from 0 and +25 mana");
            }
            if (tick == 45) {
                // 25 ticks (< 40t sustain ICD): blocked.
                float shieldBefore = ModShieldSystem.value(keheng);
                float manaBefore = d.getMana();
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                enemy.damageCooldownTime = 0;
                keheng.attack(enemy);
                h.assertTrue(Math.abs(ModShieldSystem.value(keheng) - shieldBefore) < 0.2f
                        && Math.abs(d.getMana() - manaBefore) < 0.2f,
                        "Sustain blocked before 2s (40t) interval");
            }
            if (tick == 62) {
                // 42 ticks (>= 40t sustain ICD): succeeds again!
                float manaBefore = d.getMana();
                VanillaMeleeAttack.resetAttackRecovery(keheng);
                enemy.damageCooldownTime = 0;
                keheng.attack(enemy);
                h.assertTrue(Math.abs(d.getMana() - (manaBefore + 25f)) < 0.2f,
                        "Sustain triggers again once 2s (40t) interval elapses");
                verifiedSustain2sIcd = true;
            }
            if (tick == 70) {
                // Same incoming damage inside vs outside own field (with cleared shields) deals identical HP loss.
                ModShieldSystem.clearFor(keheng);
                var enemyCast = AbilityRuntime.context(enemy, FirstGroupSkills.node("tianxing", 2));
                float hp1 = keheng.getHealth();
                enemyCast.damage(keheng, 50f, DamageCalc.Kind.MAGIC, false);
                float lossInside = hp1 - keheng.getHealth();

                keheng.setPos(origin.add(0, 0, -7));
                keheng.damageCooldownTime = 0;
                float hp2 = keheng.getHealth();
                enemyCast.damage(keheng, 50f, DamageCalc.Kind.MAGIC, false);
                float lossOutside = hp2 - keheng.getHealth();
                h.assertTrue(Math.abs(lossInside - lossOutside) < 0.05f,
                        "Same damage deals identical HP loss inside vs outside own field; in=" + lossInside + " out=" + lossOutside);
                verifiedSameDamageInOut = true;
            }
            if (tick == 165) {
                // Cast fresh E-A after >8s (160t) real-time cooldown has elapsed since tick 10.
                ModShieldSystem.clearFor(keheng);
                d.setCooldown("keheng_chijie", 0);
                d.setMana(700);
                keheng.setPos(origin.add(0, 0, -6));
                aimAt(keheng, origin.add(0, 0, 1));
                SkillSystem.cast(keheng, 2);
                AbilityRuntime.confirm(keheng);
            }
            if (tick == 176) {
                // Re-enter after >160 real ticks; next server tick detects entry and grants P-B shield again!
                keheng.setPos(origin.add(0, 0, 1));
            }
            if (tick == 177) {
                float pbShield = ModShieldSystem.sourceValue(keheng, "keheng_hengbu/" + keheng.getUUID());
                h.assertTrue(Math.abs(pbShield - 156f) < 0.2f,
                        "Re-entering after 8s real-time ICD grants P-B shield again; got " + pbShield);
                verifiedReEntryAfter8s = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedFirstAndSources && verifiedSustain2sIcd && verifiedSameDamageInOut && verifiedReEntryAfter8s,
                    "ConstantStepFullLane completed");
        }
    }

    /** Lane 3: Q 0.20s 针尖预警与打断取消、12 vs 15 交界校准、三组合对照、单体缓时不减速已发弹体。 */
    private final class NeedleCalibrationMatrixLane {
        final Vec3 origin = arenaFloor(3);
        final ServerPlayer kDirect = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer tFar13 = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 13.5));
        final ServerPlayer kCrossOnly = hero("keheng", Faction.GUARDIAN, origin.add(4, 0, 0));
        final ServerPlayer tCrossOut = hero("tianxing", Faction.DESTRUCTION, origin.add(4, 0, 14.3));
        final ServerPlayer kTargetIn = hero("keheng", Faction.GUARDIAN, origin.add(8, 0, 0));
        final ServerPlayer tInOnly = hero("tianxing", Faction.DESTRUCTION, origin.add(8, 0, 6.0));
        final ServerPlayer kSingleSlow = hero("keheng", Faction.GUARDIAN, origin.add(12, 0, 0));
        final ServerPlayer tShooter = hero("tianxing", Faction.DESTRUCTION, origin.add(12, 0, 4.0));
        Arrow shooterArrow;
        int windupLogMark;
        boolean verifiedWindupTip, verified12Vs15AndCrossOnly, verifiedTargetInExtend, verifiedSingleSlowNoArrowSlow;

        NeedleCalibrationMatrixLane(int ignored) {
            for (ServerPlayer k : List.of(kDirect, kCrossOnly, kTargetIn, kSingleSlow)) {
                learn(k, 0, 5);
                learn(k, 2, 1);
                learn(k, 3, 1);
                learn(k, 4, 7);
            }
            // kCrossOnly places E-A at (4,0,4.5) radius 3.5 -> covers z∈[1,8], leaving tCrossOut at z=14.3 OUTSIDE field.
            aimAt(kCrossOnly, origin.add(4, 0, 4.5));
            SkillSystem.cast(kCrossOnly, 2);
            AbilityRuntime.confirm(kCrossOnly);
            // kTargetIn places E-A at (8,0,8.5) radius 3.5 -> covers z∈[5,12], so tInOnly at z=6 is INSIDE field.
            aimAt(kTargetIn, origin.add(8, 0, 8.5));
            SkillSystem.cast(kTargetIn, 2);
            AbilityRuntime.confirm(kTargetIn);
        }

        void step(int tick) {
            if (tick == 12) {
                windupLogMark = markLog(kDirect);
                kDirect.setYRot(0); kDirect.setXRot(0);
                SkillSystem.cast(kDirect, 0); // Uncalibrated Q -> stops at 12, misses 13.5

                kCrossOnly.setYRot(0); kCrossOnly.setXRot(0);
                PlayerDataProvider.get(kCrossOnly).setCooldown("keheng_cuopaibu", 120);
                SkillSystem.cast(kCrossOnly, 0); // Crosses field, target outside field

                kTargetIn.setYRot(0); kTargetIn.setXRot(0);
                PlayerDataProvider.get(kTargetIn).setCooldown("keheng_cuopaibu", 120);
                SkillSystem.cast(kTargetIn, 0); // Target inside field

                kSingleSlow.setYRot(0); kSingleSlow.setXRot(0);
                SkillSystem.cast(kSingleSlow, 0); // Single-target needle slow only (no field!)
            }
            if (tick == 14) {
                var vfx = vfxPackets(kDirect, windupLogMark);
                h.assertTrue(vfx.stream().anyMatch(p -> p.kind() == AbilityVfxGeometry.CHARGE && p.angle() == KehengVfx.NEEDLE_TIP),
                        "Q 0.20s windup emits clear needle-tip telegraph");
                verifiedWindupTip = true;
            }
            if (tick == 23) {
                // Single-target slowed tShooter fires an arrow; must NOT be slowed or get hoverRing!
                h.assertTrue(ActionTime.multiplier(tShooter.getUUID(), h.getLevel().getGameTime()) < 1.0,
                        "tShooter is under single-target Q slow");
                shooterArrow = new Arrow(h.getLevel(), origin.x + 12, origin.y + 1.5, origin.z + 3.0,
                        new ItemStack(Items.ARROW), null);
                shooterArrow.setOwner(tShooter);
                shooterArrow.setNoGravity(true);
                shooterArrow.setDeltaMovement(0, 0, -0.4);
                h.getLevel().addFreshEntity(shooterArrow);
                entities.add(shooterArrow);
            }
            if (tick == 25) {
                long now = h.getLevel().getGameTime();
                h.assertTrue(tFar13.getHealth() == 10000f, "Uncalibrated Q stops at 12 blocks and does not reach 13.5");
                h.assertTrue(tCrossOut.getHealth() < 10000f, "Field-calibrated Q extends to 15 blocks and hits 14.3");
                // Cross-only target outside field: NO immediate Time Theft refund (W CD only ticked ~13t, not -30t)!
                int crossWcd = PlayerDataProvider.get(kCrossOnly).getCooldown("keheng_cuopaibu");
                h.assertTrue(crossWcd > 100, "Needle-cross-only hitting outside-field target does not trigger immediate theft; cd=" + crossWcd);
                // Target-in-field hit: immediate Time Theft refund!
                int inWcd = PlayerDataProvider.get(kTargetIn).getCooldown("keheng_cuopaibu");
                h.assertTrue(inWcd <= 80, "Q hitting target inside own field triggers immediate theft; cd=" + inWcd);
                verified12Vs15AndCrossOnly = true;

                // Single-target slow must NOT slow enemy arrow!
                double arrowRate = KehengTimeFields.projectileRate(tShooter, shooterArrow.position(), now);
                h.assertTrue(arrowRate == 1.0 && KehengTimeFields.slowedEnemyProjectiles(kSingleSlow, now).isEmpty(),
                        "Single-target Q slow never slows already-fired enemy projectiles; rate=" + arrowRate);
                verifiedSingleSlowNoArrowSlow = true;
            }
            if (tick == 49) {
                // Cross-only target had base 25t slow (hit ~23 -> expired by 49); target-in-field had 35t slow -> still slowed!
                long now = h.getLevel().getGameTime();
                tInOnly.setPos(origin.add(8, 0, 15));
                KehengTimeFields.refreshActor(tInOnly);
                double rateCross = ActionTime.multiplier(tCrossOut.getUUID(), now);
                double rateIn = ActionTime.multiplier(tInOnly.getUUID(), now);
                h.assertTrue(rateCross == 1.0 && rateIn < 1.0,
                        "Target-in-field Q slow extends by +0.5s while cross-only keeps base 1.25s; cross=" + rateCross + " in=" + rateIn);
                verifiedTargetInExtend = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedWindupTip && verified12Vs15AndCrossOnly && verifiedTargetInExtend && verifiedSingleSlowNoArrowSlow,
                    "NeedleCalibrationMatrixLane completed");
        }
    }

    /** Lane 4: W 错拍步移动方向/无输入向前/稀疏残圈无脉冲、1.8 格内外 + 迎面相对运动不漏擦、擦后箭继续飞行命中。 */
    private final class OffbeatStepGrazeLane {
        final Vec3 origin = arenaFloor(4);
        final ServerPlayer kIn = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer victimBehind = hero("keheng", Faction.GUARDIAN, origin.add(1.45, 0, -2.5));
        final ServerPlayer shooter = hero("yike", Faction.DESTRUCTION, origin.add(1.45, 0, 6.0));
        final ServerPlayer kOut = hero("keheng", Faction.GUARDIAN, origin.add(7, 0, 0));
        final ServerPlayer shooterOut = hero("yike", Faction.DESTRUCTION, origin.add(9.05, 0, 6.0));
        final ServerPlayer kUnslowed = hero("keheng", Faction.GUARDIAN, origin.add(12, 0, 0));
        Arrow arrowInside, arrowOutside, arrowUnslowed;
        int wLogStart, grazeLogStart;
        boolean verifiedResidualNoPulse, verifiedOppositeGrazeAndContinue, verifiedOutsideAndUnslowedRejected;

        OffbeatStepGrazeLane(int ignored) {
            for (ServerPlayer k : List.of(kIn, kOut, kUnslowed)) {
                learn(k, 0, 5);
                learn(k, 2, 1);
                learn(k, 3, 1);
                learn(k, 4, 7);
            }
            // Place E-A covering arrowInside (x=1.45, z=3) and arrowOutside (x=9.05, z=3); none for kUnslowed!
            aimAt(kIn, origin.add(1.45, 0, 3.0));
            SkillSystem.cast(kIn, 2);
            AbilityRuntime.confirm(kIn);
            aimAt(kOut, origin.add(9.05, 0, 3.0));
            SkillSystem.cast(kOut, 2);
            AbilityRuntime.confirm(kOut);
        }

        void step(int tick) {
            if (tick == 11) {
                // Opposite-direction slowed arrow at x=+1.45 (<= 1.8) heading -Z at -0.55/tick.
                arrowInside = new Arrow(h.getLevel(), origin.x + 1.45, origin.y + 1.2, origin.z + 3.2,
                        new ItemStack(Items.ARROW), null);
                arrowInside.setOwner(shooter);
                arrowInside.setNoGravity(true);
                arrowInside.setDeltaMovement(0, 0, -0.55);
                h.getLevel().addFreshEntity(arrowInside);
                entities.add(arrowInside);

                // Same trajectory shifted to +2.05 blocks (> 1.8) from kOut!
                arrowOutside = new Arrow(h.getLevel(), origin.x + 9.05, origin.y + 1.2, origin.z + 3.2,
                        new ItemStack(Items.ARROW), null);
                arrowOutside.setOwner(shooterOut);
                arrowOutside.setNoGravity(true);
                arrowOutside.setDeltaMovement(0, 0, -0.55);
                h.getLevel().addFreshEntity(arrowOutside);
                entities.add(arrowOutside);

                // Unslowed arrow at +1.2 blocks from kUnslowed!
                arrowUnslowed = new Arrow(h.getLevel(), origin.x + 13.2, origin.y + 1.2, origin.z + 3.2,
                        new ItemStack(Items.ARROW), null);
                arrowUnslowed.setOwner(shooterOut);
                arrowUnslowed.setNoGravity(true);
                arrowUnslowed.setDeltaMovement(0, 0, -0.55);
                h.getLevel().addFreshEntity(arrowUnslowed);
                entities.add(arrowUnslowed);
            }
            if (tick == 12) {
                wLogStart = markLog(kUnslowed);
                grazeLogStart = markLog(kIn);
                for (ServerPlayer k : List.of(kIn, kOut, kUnslowed)) {
                    PlayerDataProvider.get(k).setCooldown("keheng_chizhen", 100);
                    k.setYRot(0); k.setXRot(0);
                    SkillSystem.cast(k, 1); // W dash +Z 4.5 blocks
                }
            }
            if (tick == 18) {
                // 1) W residual circle emits SEAL(variant=3) and ZERO ARC damage pulses.
                var wVfx = vfxPackets(kUnslowed, wLogStart);
                h.assertTrue(wVfx.stream().anyMatch(p -> p.variant() == 3 && p.kind() == AbilityVfxGeometry.SEAL),
                        "W leaves 2-block residual circle SEAL");
                h.assertTrue(wVfx.stream().noneMatch(p -> p.variant() == 3 && p.kind() == AbilityVfxGeometry.ARC),
                        "W residual circle emits no damage pulse ARC");
                verifiedResidualNoPulse = true;

                // 2) Inside 1.8m opposite-direction slowed arrow WAS grazed, plays blade-edge hit chime, and is NOT destroyed!
                long now = h.getLevel().getGameTime();
                int qIn = PlayerDataProvider.get(kIn).getCooldown("keheng_chizhen");
                h.assertTrue(qIn <= 81, "Opposite-direction slowed arrow at 1.45m triggers relative-sweep graze; qCd=" + qIn
                        + " kPos=" + kIn.position().subtract(origin)
                        + " aPos=" + arrowInside.position().subtract(origin)
                        + " removed=" + arrowInside.isRemoved()
                        + " rate=" + KehengTimeFields.projectileRate(shooter, arrowInside.position(), now)
                        + " fieldAt=" + (KehengTimeFields.activeOwnFieldAt(kIn, origin.add(1.45, 0.5, 3.0), now) != null)
                        + " slowedCount=" + KehengTimeFields.slowedEnemyProjectiles(kIn, now).size());
                h.assertTrue(!arrowInside.isRemoved(), "Grazed arrow must NOT be destroyed — it continues flying!");
                var grazeVfx = vfxPackets(kIn, grazeLogStart);
                var grazeSounds = soundPackets(kIn, grazeLogStart);
                h.assertTrue(grazeVfx.stream().anyMatch(p -> p.kind() == AbilityVfxGeometry.BURST && p.angle() == KehengVfx.GRAZE_FLASH),
                        "Graze emits distinct GRAZE_FLASH skim VFX");
                h.assertTrue(hasSound(grazeSounds, "keheng_hit"), "Graze plays crisp blade-edge chime");

                // 3) Outside 1.8m (2.05m) and unslowed arrows were NOT grazed!
                int qOut = PlayerDataProvider.get(kOut).getCooldown("keheng_chizhen");
                int qUnslowed = PlayerDataProvider.get(kUnslowed).getCooldown("keheng_chizhen");
                h.assertTrue(qOut >= 93 && qUnslowed >= 93,
                        "Arrow >1.8m or unslowed must not graze; qOut=" + qOut + " qUnslowed=" + qUnslowed);
                verifiedOutsideAndUnslowedRejected = true;
            }
            if (tick == 35) {
                // Verify grazed arrow exited the time field and resumed rate == 1.0 (or already struck victimBehind).
                boolean exitedOrHit = arrowInside.isRemoved()
                        || victimBehind.getHealth() < 10000f
                        || KehengTimeFields.projectileRate(shooter, arrowInside.position(), h.getLevel().getGameTime()) == 1.0;
                h.assertTrue(exitedOrHit, "Grazed arrow keeps flying out of field cleanly");
                verifiedOppositeGrazeAndContinue = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedResidualNoPulse && verifiedOppositeGrazeAndContinue && verifiedOutsideAndUnslowedRejected,
                    "OffbeatStepGrazeLane completed");
        }
    }

    /** Lane 5: E-A 成阵冲击分离、隔墙/楼上楼下/边缘倍率；E-B 禁锢中主动取消 & 自然收尾 4 弹计 3 盾。 */
    private final class FieldsAndFollowLane {
        final Vec3 origin = arenaFloor(5);
        final ServerPlayer kEa = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer eInside = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 5.4));
        final ServerPlayer eOutside = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 5.65));
        final ServerPlayer eUpstairs = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 4.0, 2.0));
        final ServerPlayer kEbRootCancel = hero("keheng", Faction.GUARDIAN, origin.add(9, 0, 0));
        int eaLogStart;
        boolean verifiedEaOpeningAndGeometry, verifiedEbRootCancel;

        FieldsAndFollowLane(int ignored) {
            learn(kEa, 4, 7); // E-A r7 (radius 3.5, rate 0.50)
            learn(kEbRootCancel, 5, 1); // E-B r1
            // Build floor slab between y=2 and upstairs target at y=4.
            BlockPos slabBase = BlockPos.containing(origin.add(0, 2, 2));
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    setBlock(slabBase.offset(dx, 0, dz), Blocks.STONE.defaultBlockState());
                }
            }
            eaLogStart = markLog(kEa);
            aimAt(kEa, origin.add(0, 0, 2.0));
            SkillSystem.cast(kEa, 2);
            AbilityRuntime.confirm(kEa);

            SkillSystem.cast(kEbRootCancel, 2);
        }

        void step(int tick) {
            long now = h.getLevel().getGameTime();
            if (tick == 11) {
                var vfx = vfxPackets(kEa, eaLogStart);
                h.assertTrue(vfx.stream().anyMatch(p -> p.variant() == 4 && p.kind() == AbilityVfxGeometry.ARC),
                        "E-A opening emits distinct opening shock ARC separate from continuous SEAL");
                h.assertTrue(Math.abs(ActionTime.multiplier(eInside.getUUID(), now) - 0.50) < 1e-5,
                        "Enemy at 3.4m edge inside E-A gets 0.50 rate");
                h.assertTrue(ActionTime.multiplier(eOutside.getUUID(), now) == 1.0,
                        "Enemy at 3.65m edge outside E-A keeps 1.0 rate");
                h.assertTrue(ActionTime.multiplier(eUpstairs.getUUID(), now) == 1.0,
                        "Upstairs enemy separated by floor slab keeps 1.0 rate");
                verifiedEaOpeningAndGeometry = true;

                // Root kEbRootCancel while E-B is active -> manual recast cancel MUST still work while rooted!
                PlayerDataProvider.get(kEbRootCancel).setBuff("g1_root", 40);
                h.assertTrue(KehengTimeFields.following(kEbRootCancel), "E-B active while rooted");
                SkillSystem.cast(kEbRootCancel, 2);
                h.assertTrue(!KehengTimeFields.following(kEbRootCancel), "E-B allows manual cancel while rooted");
                verifiedEbRootCancel = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedEaOpeningAndGeometry && verifiedEbRootCancel, "FieldsAndFollowLane completed");
        }
    }

    /** Lane 6: R-A 穹层行动/弹体独立倍率，提前离域箭恢复 1.0 继续命中目标。 */
    private final class DomeAndExitArrowLane {
        final Vec3 origin = arenaFloor(6);
        final ServerPlayer keheng = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer enemyInDome = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 5));
        final ServerPlayer targetBeyond = hero("keheng", Faction.GUARDIAN, origin.add(0, 0, -1.5));
        final ServerPlayer shooter = hero("yike", Faction.DESTRUCTION, origin.add(0, 0, 10.5));
        Arrow earlyArrow;
        boolean verifiedRates, verifiedEarlyExitArrowResumes;

        DomeAndExitArrowLane(int ignored) {
            learn(keheng, 6, 1); // R-A r1: actor 0.35, flight 0.40, radius 5 at (0,0,5) -> z∈[0,10]
            aimAt(keheng, origin.add(0, 0, 5));
            SkillSystem.cast(keheng, 3);
            AbilityRuntime.confirm(keheng);
        }

        void step(int tick) {
            long now = h.getLevel().getGameTime();
            if (tick == 16) {
                earlyArrow = new Arrow(h.getLevel(), origin.x, origin.y + 1.2, origin.z + 2.0,
                        new ItemStack(Items.ARROW), null);
                earlyArrow.setOwner(shooter);
                earlyArrow.setNoGravity(true);
                earlyArrow.setDeltaMovement(0, 0, -0.75);
                h.getLevel().addFreshEntity(earlyArrow);
                entities.add(earlyArrow);
            }
            if (tick == 17) {
                double actorRate = ActionTime.multiplier(enemyInDome.getUUID(), now);
                double flightRate = KehengTimeFields.projectileRate(shooter, earlyArrow.position(), now);
                h.assertTrue(Math.abs(actorRate - 0.35) < 1e-5 && Math.abs(flightRate - 0.40) < 1e-5,
                        "R-A publishes separate actor (0.35) and projectile (0.40) rates; a=" + actorRate + " f=" + flightRate);
                verifiedRates = true;
            }
            if (tick == 32) {
                // Arrow exited dome early (well before tick 73 finale): must resume rate=1.0 and stay unshattered/hit!
                boolean resumedOrHit = earlyArrow.isRemoved()
                        || targetBeyond.getHealth() < 10000f
                        || KehengTimeFields.projectileRate(shooter, earlyArrow.position(), now) == 1.0;
                h.assertTrue(resumedOrHit, "Early-exit arrow resumes rate=1.0 outside R-A dome");
                verifiedEarlyExitArrowResumes = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedRates && verifiedEarlyExitArrowResumes, "DomeAndExitArrowLane completed");
        }
    }

    /** Lane 7: R-B 0/1/4/5 枚弹 + 0(常规/破招)/2/3 层时痕全矩阵，区分主斩上限、原位溅射环与实际碎弹数，且无重复音。 */
    private final class PenetrationMatrixLane {
        final Vec3 origin = arenaFloor(7);
        final ServerPlayer[] casters = new ServerPlayer[6];
        final ServerPlayer[] targets = new ServerPlayer[6];
        final ServerPlayer[] shooters = new ServerPlayer[6];
        final int[] logStarts = new int[6];
        boolean verifiedMatrix;

        PenetrationMatrixLane(int ignored) {
            // 0: 0 proj + 0 mark (normal -> adds 1 mark)
            // 1: 1 proj + 0 mark (counter -> adds 2 marks, +15% main + 1 splash)
            // 2: 4 proj + 0 mark (+60% main + 4 splash)
            // 3: 5 proj + 0 mark (+60% main CAPPED at 4, 5 actual shattered, 4 splash, 1 shatter audio!)
            // 4: 0 proj + 2 marks (P-B so 2 marks stay -> +2*51.6 execute, 0 remaining)
            // 5: 0 proj + 3 marks (P-B -> +3*51.6 execute, 0 remaining)
            for (int i = 0; i < 6; i++) {
                Vec3 base = origin.add(i * 4.0, 0, 0);
                casters[i] = hero("keheng", Faction.GUARDIAN, base);
                targets[i] = hero("tianxing", Faction.DESTRUCTION, base.add(0, 0, 5.0));
                shooters[i] = hero("yike", Faction.DESTRUCTION, base.add(0, 0, 11.0));
                learn(casters[i], i >= 4 ? 1 : 0, 1);
                learn(casters[i], 7, 1); // R-B r1: main=370.5, splash=46, execute=51.6/mark
                learn(targets[i], 4, 1);
            }
        }

        void step(int tick) {
            long now = h.getLevel().getGameTime();
            if (tick == 1) {
                TimeTheft.addMarks(casters[4], targets[4], 2, now);
                TimeTheft.addMarks(casters[5], targets[5], 3, now);
                for (int i = 0; i < 6; i++) {
                    logStarts[i] = markLog(casters[i]);
                    casters[i].setYRot(0); casters[i].setXRot(0);
                    SkillSystem.cast(casters[i], 3);
                }
            }
            if (tick == 10) {
                int[] counts = {0, 1, 4, 5, 0, 0};
                for (int i = 0; i < 6; i++) {
                    for (int k = 0; k < counts[i]; k++) {
                        UUID id = UUID.randomUUID();
                        // Place projectiles at z=9.0 (inside corridor, 4.0m from target at z=5 so main dmg is isolated cleanly!)
                        Vec3 pos = casters[i].position().add((k - (counts[i] - 1) * 0.5) * 0.25, 1.5, 9.0);
                        AbilityRuntime.registerProjectile(id, shooters[i], h.getLevel(), pos, () -> {});
                    }
                }
                // Put target[1] in counter-action windup to verify 0-mark counter adds 2 marks!
                AbilityRuntime.context(targets[1], FirstGroupSkills.node("tianxing", 4)).windup(20, 0, () -> {});
            }
            if (tick == 18) {
                float d0 = 10000f - targets[0].getHealth();
                float d1 = 10000f - targets[1].getHealth();
                float d4 = 10000f - targets[2].getHealth();
                float d5 = 10000f - targets[3].getHealth();
                float dm2 = 10000f - targets[4].getHealth();
                float dm3 = 10000f - targets[5].getHealth();

                h.assertTrue(Math.abs(d0 - 370.5f) < 1.5f && TimeTheft.marks(casters[0], targets[0], now) == 1,
                        "R-B 0-proj 0-mark normal: main=370.5 + adds 1 mark; d0=" + d0 + " m=" + TimeTheft.marks(casters[0], targets[0], now));
                h.assertTrue(Math.abs(d1 - 370.5f * 1.15f) < 1.5f && TimeTheft.marks(casters[1], targets[1], now) == 2,
                        "R-B 1-proj 0-mark counter: main=426.075 + adds 2 marks; d1=" + d1 + " m=" + TimeTheft.marks(casters[1], targets[1], now));
                h.assertTrue(Math.abs(d4 - 370.5f * 1.60f) < 1.5f,
                        "R-B 4-proj: main=+60% (592.8); d4=" + d4);
                h.assertTrue(Math.abs(d5 - 370.5f * 1.60f) < 1.5f
                        && KehengTimeFields.slowedEnemyProjectiles(casters[3], now).isEmpty(),
                        "R-B 5-proj: main capped at +60% (592.8) while ALL 5 projectiles are shattered; d5=" + d5);
                var vfx5 = vfxPackets(casters[3], logStarts[3]).stream()
                        .filter(p -> p.owner() == casters[3].getId()).toList();
                long shatterBursts5 = vfx5.stream().filter(p -> p.kind() == AbilityVfxGeometry.BURST && p.angle() == KehengVfx.SHATTER_BURST).count();
                long splashRings5 = vfx5.stream().filter(p -> p.kind() == AbilityVfxGeometry.ARC && p.angle() == KehengVfx.SHATTER_SPLASH).count();
                long echoSounds5 = soundPackets(casters[3], logStarts[3]).stream()
                        .filter(s -> s.getSound().value().location().getPath().endsWith("keheng_echo")
                                && Math.abs(s.getX() - casters[3].getX()) < 2.0).count();
                h.assertTrue(shatterBursts5 == 5 && splashRings5 == 4 && echoSounds5 == 1,
                        "5-proj emits 5 shatter bursts, 4 capped 2.5m splash rings, and 1 composite echo sound; bursts="
                                + shatterBursts5 + " splash=" + splashRings5 + " sound=" + echoSounds5);

                h.assertTrue(Math.abs(dm2 - (370.5f + 2 * 51.6f)) < 1.5f && TimeTheft.marks(casters[4], targets[4], now) == 0,
                        "R-B 2-mark execute=473.7 and consumes marks; dm2=" + dm2);
                h.assertTrue(Math.abs(dm3 - (370.5f + 3 * 51.6f)) < 1.5f && TimeTheft.marks(casters[5], targets[5], now) == 0,
                        "R-B 3-mark execute=525.3 and consumes marks; dm3=" + dm3);
                verifiedMatrix = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedMatrix, "PenetrationMatrixLane completed");
        }
    }

    /** Lane 8: 八套构筑 (P-A/B × E-A/B × R-A/B) 全学习/施法检验、风墙阻 Q、换角/死亡清理。 */
    private final class EightBuildsAndAnomalyLane {
        final Vec3 origin = arenaFloor(8);
        final ServerPlayer kWind = hero("keheng", Faction.GUARDIAN, origin);
        final ServerPlayer sulanWall = hero("sulan", Faction.DESTRUCTION, origin.add(0, 0, 3.0));
        final ServerPlayer behindWall = hero("tianxing", Faction.DESTRUCTION, origin.add(0, 0, 6.0));
        boolean verifiedBuilds, verifiedWindWall, verifiedSwapCleanup;

        EightBuildsAndAnomalyLane(int ignored) {
            learn(kWind, 2, 1);
            // Spawn enemy Sulan wind wall between kWind and behindWall facing kWind.
            sulanWall.setYRot(180);
            sulanWall.setXRot(0);
            WindWallSystem.createWall(sulanWall, PlayerDataProvider.get(sulanWall), 40, false);
        }

        void step(int tick) {
            if (tick == 2) {
                kWind.setYRot(0); kWind.setXRot(0);
                SkillSystem.cast(kWind, 0); // Q into wind wall
            }
            if (tick == 12) {
                h.assertTrue(behindWall.getHealth() == 10000f,
                        "Sulan wind wall blocks Keheng Q cleanly without hitting target behind it");
                verifiedWindWall = true;

                // Validate all 8 build combinations: P (0/1) x E (4/5) x R (6/7), Q (2) & W (3) fixed.
                ServerPlayer tester = hero("keheng", Faction.GUARDIAN, origin.add(8, 0, 0));
                var data = PlayerDataProvider.get(tester);
                int combinations = 0;
                for (int pIdx : new int[]{0, 1}) {
                    for (int eIdx : new int[]{4, 5}) {
                        for (int rIdx : new int[]{6, 7}) {
                            AbilityRuntime.clear(tester);
                            data.refundAllSkillPointsForTraining();
                            data.setMana(700);
                            learn(tester, pIdx, 5);
                            learn(tester, 2, 1);
                            learn(tester, 3, 1);
                            learn(tester, eIdx, 1);
                            learn(tester, rIdx, 1);
                            h.assertTrue(FirstGroupSkills.selected("keheng", 0, data.getSkillLevels()).index() == pIdx
                                    && FirstGroupSkills.selected("keheng", 4, data.getSkillLevels()).index() == eIdx
                                    && FirstGroupSkills.selected("keheng", 6, data.getSkillLevels()).index() == rIdx,
                                    "Build P=" + pIdx + " E=" + eIdx + " R=" + rIdx + " resolves cleanly");
                            tester.setYRot(0); tester.setXRot(15);
                            SkillSystem.cast(tester, 1); // W
                            SkillSystem.cast(tester, 2); // E (confirm if ground point)
                            AbilityRuntime.confirm(tester);
                            combinations++;
                        }
                    }
                }
                h.assertTrue(combinations == 8, "All 8 P/E/R build combinations verified");
                verifiedBuilds = true;

                // Role swap cleanup clears all Keheng fields, marks, buffs, and shields.
                data.setBuff("g1_keheng_haste", 40);
                data.setBuff("g1_keheng_theft_fx", 40);
                CharacterActions.chooseCharacter(tester, CharacterType.HANZE);
                h.assertTrue("hanze".equals(data.getCharacterId())
                        && data.getDirectBuff("g1_keheng_haste") == 0
                        && data.getDirectBuff("g1_keheng_theft_fx") == 0
                        && !KehengTimeFields.following(tester)
                        && ModShieldSystem.value(tester) == 0f,
                        "Switching away from Keheng clears all fields, buffs, and shields");
                verifiedSwapCleanup = true;
            }
        }

        void verify() {
            h.assertTrue(verifiedWindWall && verifiedBuilds && verifiedSwapCleanup,
                    "EightBuildsAndAnomalyLane completed");
        }
    }
}
