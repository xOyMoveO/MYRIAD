package com.myriad.game.combat;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.client.render.HealthBarMotion;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.HitBloodVisuals;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.payload.HitBloodPayload;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerHealthSystem;
import com.myriad.registry.ModEntities;
import io.netty.buffer.Unpooled;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * 验证血条掉血动画（停顿、三次缓出、连击连续性、受击瞬闪、有界微震归零、治疗与破盾）
 * 与击中溅血特效（仅真实扣血触发、护盾全吸收不溅血、防御塔不溅血、频控预算与战争迷雾隔离）。
 */
public final class HitBloodAndHealthAnimChecks {
    private record Viewer(ServerPlayer player, List<CustomPacketPayload> packets) {
        List<HitBloodPayload> bloods() {
            return packets.stream().filter(HitBloodPayload.class::isInstance)
                    .map(HitBloodPayload.class::cast).toList();
        }
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @SuppressWarnings("unchecked")
    private static Viewer makeViewer(GameTestHelper helper, Faction faction, String role, Vec3 pos)
            throws ReflectiveOperationException {
        var level = helper.getLevel();
        var player = (ServerPlayer) helper.makeMockServerPlayer(GameType.SURVIVAL);
        var packets = new ArrayList<CustomPacketPayload>();
        player.connection = new ServerGamePacketListenerImpl(level.getServer(),
                new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override
            public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) {
                    packets.add(custom.payload());
                }
            }
        };
        player.connection.handleAcceptPlayerLoad(
                new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        var addon = net.fabricmc.fabric.impl.networking.server.ServerNetworkingImpl.getAddon(player.connection);
        var channels = (Set<net.minecraft.resources.Identifier>) field(
                addon.getClass().getSuperclass(), "sendableChannels").get(addon);
        channels.add(HitBloodPayload.TYPE.id());
        var data = PlayerDataProvider.get(player);
        data.setFaction(faction);
        data.setCharacterId(role);
        ((Map<UUID, Faction>) field(GameManager.class, "factions").get(GameManager.get()))
                .put(player.getUUID(), faction);
        player.setPos(pos);
        PlayerHealthSystem.fill(player);
        level.addNewPlayer(player);
        return new Viewer(player, packets);
    }

    @SuppressWarnings("unchecked")
    public static void run(GameTestHelper helper) {
        checkHealthBarMotion(helper);
        checkBloodWireCodec(helper);
        checkBloodCadence(helper);

        var server = helper.getLevel().getServer();
        var online = server.getPlayerList();
        var savedById = new HashMap<>(online.getPlayersByUUID());
        var saved = GameManager.snapshot();
        boolean enabled = ModState.isEnabled();
        boolean training = TrainingMode.isEnabled();
        List<ServerPlayer> players = null;
        List<ServerPlayer> previous = null;
        var fixtures = new ArrayList<Viewer>();
        DefenseTowerEntity tower = null;

        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            HitBloodVisuals.clearAll();
            GameManager.create();
            GameManager.get().setServer(server);
            var phase = field(GameManager.class, "phase");
            phase.set(GameManager.get(), GameManager.Phase.PLAYING);
            players = (List<ServerPlayer>) field(net.minecraft.server.players.PlayerList.class, "players").get(online);
            previous = List.copyOf(players);

            Vec3 base = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 2, 3)));
            Viewer attacker = makeViewer(helper, Faction.GUARDIAN, "tianxing", base);
            Viewer victim = makeViewer(helper, Faction.DESTRUCTION, "fenjue", base.add(3, 0, 0));
            Viewer nearbyAlly = makeViewer(helper, Faction.GUARDIAN, "shuo", base.add(0, 0, 4));
            Viewer farEnemy = makeViewer(helper, Faction.DESTRUCTION, "sulan", base.add(60, 0, 0));
            fixtures.addAll(List.of(attacker, victim, nearbyAlly, farEnemy));
            for (Viewer v : fixtures) {
                players.add(v.player);
                online.getPlayersByUUID().put(v.player.getUUID(), v.player);
            }

            // 1. 护盾全吸收命中不应触发溅血
            ModShieldSystem.grant(victim.player, "blood-shield-test", 200.0F, 200);
            var cast = AbilityRuntime.context(attacker.player, FirstGroupSkills.node("tianxing", 2));
            attacker.packets.clear();
            victim.packets.clear();
            nearbyAlly.packets.clear();
            farEnemy.packets.clear();
            cast.damage(victim.player, 80.0F, DamageCalc.Kind.TRUE);
            helper.assertTrue(attacker.bloods().isEmpty() && victim.bloods().isEmpty(),
                    "Fully shield-absorbed damage must not emit blood splatter");

            // 2. 实际扣血命中触发定向溅血，可见观察者收到、远距观察者不收到
            victim.player.damageCooldownTime = 0;
            cast.damage(victim.player, 260.0F, DamageCalc.Kind.TRUE);
            helper.assertTrue(attacker.bloods().size() == 1
                            && victim.bloods().size() == 1
                            && nearbyAlly.bloods().size() == 1
                            && farEnemy.bloods().isEmpty(),
                    "Actual HP loss emits HitBloodPayload to visible nearby players only: atk="
                            + attacker.bloods().size() + " vic=" + victim.bloods().size()
                            + " ally=" + nearbyAlly.bloods().size() + " far=" + farEnemy.bloods().size());
            HitBloodPayload sent = attacker.bloods().getFirst();
            helper.assertTrue(sent.dirX() > 0.5F && sent.intensity() > 0.25F,
                    "Blood spray direction points along blow (+X) with positive intensity: " + sent);

            // 3. 防御塔实体不属于可溅血目标
            tower = new DefenseTowerEntity(ModEntities.DEFENSE_TOWER.get(), helper.getLevel());
            tower.setPos(base.add(4, 0, 2));
            helper.assertTrue(!HitBloodVisuals.eligibleTarget(tower),
                    "Defense towers and crystals must never emit blood splatter");

            System.out.println("[MYRIAD-HIT-BLOOD-HEALTH-ANIM] PASS: motion curves, recoil rest, wire codec, shield gate, visibility & tower exclusion");
            helper.succeed();
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        } finally {
            HitBloodVisuals.clearAll();
            if (tower != null) {
                tower.discard();
            }
            for (Viewer item : fixtures) {
                AbilityRuntime.clear(item.player);
                ModShieldSystem.clearFor(item.player);
                item.player.discard();
            }
            if (players != null && previous != null) {
                players.clear();
                players.addAll(previous);
            }
            online.getPlayersByUUID().clear();
            online.getPlayersByUUID().putAll(savedById);
            GameManager.restore(saved, server);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
    }

    private static void checkHealthBarMotion(GameTestHelper helper) {
        HealthBarMotion m = new HealthBarMotion();
        m.sample(1000.0F, 1000.0F, 150.0F, 1000L);
        helper.assertTrue(m.trailValue(1000.0F, 1000L) == 1000.0F
                        && m.flashAlpha(1000L) == 0.0F
                        && m.shakeOffsetPx(1000L, 2.0F) == 0,
                "Initial sample starts at rest with zero flash and zero recoil");

        // 首次受击：掉血 200 并破盾
        m.sample(800.0F, 1000.0F, 0.0F, 1100L);
        helper.assertTrue(m.trailValue(800.0F, 1100L) == 1000.0F
                        && m.trailValue(800.0F, 1100L + HealthBarMotion.HOLD_MS) == 1000.0F,
                "Trail holds at pre-hit HP throughout HOLD_MS");
        float midChase = m.trailValue(800.0F, 1100L + HealthBarMotion.HOLD_MS + HealthBarMotion.CHASE_MS / 2);
        // 三次缓出中点 (1 - 0.5)^3 = 0.125 -> 800 + 200 * 0.125 = 825，明显快于线性中点 900
        helper.assertTrue(Math.abs(midChase - 825.0F) < 0.5F,
                "Cubic ease-out trail drops quickly then settles smoothly (expected ~825, got " + midChase + ")");
        helper.assertTrue(m.trailValue(800.0F, 1100L + HealthBarMotion.HOLD_MS + HealthBarMotion.CHASE_MS) == 800.0F,
                "Trail settles exactly on current HP at end of CHASE_MS");
        helper.assertTrue(m.flashAlpha(1100L) > 0.5F
                        && m.flashAlpha(1100L + HealthBarMotion.FLASH_MS) == 0.0F,
                "Hit flash peaks on impact and decays cleanly to zero");
        helper.assertTrue(m.shakeIntensity(1100L) > 0.3F
                        && m.shakeOffsetPx(1100L + HealthBarMotion.SHAKE_MS, 2.0F) == 0,
                "Recoil triggers on heavy hit and returns to exact 0 at rest");
        helper.assertTrue(m.shieldBreakRemaining(1100L) == 1.0F
                        && m.shieldBreakRemaining(1100L + HealthBarMotion.SHIELD_BREAK_MS) == 0.0F,
                "Shield break flash tracks exact lifetime");

        // 30ms 后连击：不卡停、残影平滑衔接，且结束后精准归零
        m.sample(700.0F, 1000.0F, 0.0F, 1130L);
        helper.assertTrue(m.trailValue(700.0F, 1130L) >= 999.0F
                        && m.trailValue(700.0F, 1130L + HealthBarMotion.HOLD_MS + HealthBarMotion.CHASE_MS) == 700.0F
                        && m.shakeOffsetPx(1130L + HealthBarMotion.SHAKE_MS, 2.0F) == 0,
                "Overlapping hits 30ms apart stay continuous and settle cleanly to rest");

        // 治疗立即清除残影并触发治疗脉冲
        m.sample(860.0F, 1000.0F, 0.0F, 1200L);
        helper.assertTrue(m.trailValue(860.0F, 1200L) == 860.0F
                        && m.healedFrom() == 700.0F
                        && m.healAlpha(1200L) == 1.0F
                        && m.healAlpha(1200L + HealthBarMotion.HEAL_MS) == 0.0F,
                "Healing clears active damage trail and triggers bounded emerald shimmer");
    }

    private static void checkBloodWireCodec(GameTestHelper helper) {
        HitBloodPayload sample = new HitBloodPayload(12.5D, 65.25D, -8.75D,
                0.8F, 0.2F, -0.56F, 0.85F, HitBloodPayload.FLAG_CRIT | HitBloodPayload.FLAG_FATAL);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            HitBloodPayload.CODEC.encode(buf, sample);
            HitBloodPayload decoded = HitBloodPayload.CODEC.decode(buf);
            helper.assertTrue(sample.equals(decoded) && !buf.isReadable()
                            && decoded.isCrit() && decoded.isFatal() && !decoded.isPeriodic(),
                    "HitBloodPayload codec round-trip must preserve all fields and flags");
        } finally {
            buf.release();
        }
    }

    private static void checkBloodCadence(GameTestHelper helper) {
        HitBloodVisuals.Cadence cadence = new HitBloodVisuals.Cadence();
        UUID id = new UUID(0L, 42L);
        helper.assertTrue(cadence.allow(id, 100L, false, false), "First hit allowed");
        helper.assertTrue(!cadence.allow(id, 101L, false, false), "Normal hit throttled within 2 ticks");
        helper.assertTrue(cadence.allow(id, 101L, false, true), "Crit/fatal priority hit bypasses 2-tick throttle");
        helper.assertTrue(!cadence.allow(id, 103L, true, false), "Periodic hit throttled within 4 ticks");
        helper.assertTrue(cadence.allow(id, 105L, true, false), "Periodic hit allowed after 4 ticks");
    }
}
