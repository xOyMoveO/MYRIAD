package com.myriad.client;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.BattleSnapshots;
import com.myriad.network.NetworkSetup;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** 通过真实同步入口验证 BattleSnapshots 的强制发送、逐刻去重、状态变化刷新与三类可见性。 */
public final class HudSyncChecks {
    private record Receiver(ServerPlayer player, List<NetworkSetup.PlayerDataPayload> payloads) {}

    private HudSyncChecks() {}

    @SuppressWarnings("unchecked")
    public static void run(GameTestHelper h) {
        var server = h.getLevel().getServer();
        boolean prevMod = ModState.isEnabled();
        boolean prevTraining = TrainingMode.isEnabled();
        var prevManager = GameManager.get();
        var receivers = new ArrayList<Receiver>();

        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            GameManager.create();
            var manager = GameManager.get();
            manager.setServer(server);

            var origin = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(4, 2, 4)));
            var participant = receiver(h, "HudParticipant", origin);
            var bystander = receiver(h, "HudBystander", origin.add(2, 0, 0));
            var trainee = receiver(h, "HudTrainee", origin.add(4, 0, 0));
            receivers.add(participant);
            receivers.add(bystander);
            receivers.add(trainee);

            PlayerDataProvider.get(participant.player).setCharacterId("luoxia");
            PlayerDataProvider.get(participant.player).setFaction(Faction.GUARDIAN);
            PlayerDataProvider.get(bystander.player).setCharacterId("shuo");

            // 1. 强制同步：相同 tick / 相同状态连续请求均必须发包
            participant.payloads.clear();
            participant.player.tickCount = 100;
            PlayerDataProvider.syncToClient(participant.player);
            BattleSnapshots.syncPlayerHud(participant.player, true);
            h.assertTrue(participant.payloads.size() == 2,
                    "Explicit forced syncs must always emit PlayerDataPayload");

            // 2. 逐刻去重：心跳窗口内同状态跳过，状态变更立即发包，达到心跳间隔补发
            participant.payloads.clear();
            participant.player.tickCount = 102;
            BattleSnapshots.syncPlayerHud(participant.player, false);
            h.assertTrue(participant.payloads.isEmpty(),
                    "Unchanged idle state within heartbeat window must be deduplicated");

            var pData = PlayerDataProvider.get(participant.player);
            int nextGold = pData.getGold() + 50;
            pData.setGold(nextGold);
            var ally = BattleSnapshots.spectatorHud(participant.player);
            h.assertTrue(ally.ownerEntityId() == participant.player.getId() && ally.gold() == nextGold
                            && ally.characterId().equals("luoxia") && ally.taken().isEmpty()
                            && participant.payloads.isEmpty(),
                    "Sampling an ally reads current combat data without sending or consuming their own HUD update");
            participant.player.tickCount = 103;
            BattleSnapshots.syncPlayerHud(participant.player, false);
            h.assertTrue(participant.payloads.size() == 1 && participant.payloads.getLast().gold() == nextGold,
                    "Changed state within heartbeat window must immediately emit updated HUD snapshot");

            participant.payloads.clear();
            participant.player.tickCount = 108;
            BattleSnapshots.syncPlayerHud(participant.player, false);
            h.assertTrue(participant.payloads.size() == 1,
                    "Idle state reaching HUD heartbeat interval must emit a refresh snapshot");

            checkDelivery(h, participant);

            // 3. 三类场景可见性：排队对局进行中，分别核对参赛者、候场者与训练场玩家
            setField(manager, "phase", GameManager.Phase.PLAYING);
            setField(manager, "guardianScore", 3);
            setField(manager, "destructionScore", 2);
            setField(manager, "matchStartTime", server.overworld().getGameTime());
            var queueRoster = (List<UUID>) getField(manager, "queueRoster");
            queueRoster.clear();
            queueRoster.add(participant.player.getUUID());
            var factions = (Map<UUID, Faction>) getField(manager, "factions");
            factions.clear();
            factions.put(participant.player.getUUID(), Faction.GUARDIAN);

            h.assertTrue(BattleSnapshots.shouldShowMatch(manager, false, true),
                    "Match participant visibility must show live match progress");
            h.assertTrue(!BattleSnapshots.shouldShowMatch(manager, false, false),
                    "Queued bystander visibility must hide live match progress");
            h.assertTrue(!BattleSnapshots.shouldShowMatch(manager, true, true),
                    "Training ground visibility must hide live match progress");

            participant.payloads.clear();
            bystander.payloads.clear();
            BattleSnapshots.syncPlayerHud(participant.player, true);
            BattleSnapshots.syncPlayerHud(bystander.player, true);

            int expectedRemain = (int) manager.getRemainingTicks(participant.player.level().getGameTime());
            var participantHud = participant.payloads.getLast();
            h.assertTrue(participantHud.phaseId() == NetworkSetup.phaseId(GameManager.Phase.PLAYING)
                            && participantHud.guardianScore() == 3
                            && participantHud.destructionScore() == 2
                            && participantHud.remainTicks() == expectedRemain
                            && (LaneSystem.hasCrystals() || participantHud.remainTicks() >= 0)
                            && !participantHud.training(),
                    "Match participant must see live match phase, scores and remaining ticks");

            var bystanderHud = bystander.payloads.getLast();
            h.assertTrue(bystanderHud.phaseId() == NetworkSetup.phaseId(GameManager.Phase.WAITING)
                            && bystanderHud.guardianScore() == 0
                            && bystanderHud.destructionScore() == 0
                            && bystanderHud.remainTicks() == -1
                            && !bystanderHud.training(),
                    "Queued match bystander must not receive active match scores or timer");

            boolean enteredTraining = server.getLevel(TrainingGroundMap.KEY) != null && TrainingGround.enter(trainee.player);
            if (!enteredTraining) {
                setField(manager, "phase", GameManager.Phase.WAITING);
                TrainingMode.setEnabled(true);
            }
            trainee.payloads.clear();
            BattleSnapshots.syncPlayerHud(trainee.player, true);
            var traineeHud = trainee.payloads.getLast();
            h.assertTrue(traineeHud.phaseId() == NetworkSetup.phaseId(GameManager.Phase.WAITING)
                            && traineeHud.guardianScore() == 0
                            && traineeHud.destructionScore() == 0
                            && traineeHud.remainTicks() == -1
                            && traineeHud.training()
                            && (!enteredTraining || traineeHud.taken().isEmpty()),
                    "Training player must see training mode with hidden match progress");

            System.out.println("[MYRIAD-HUD-SYNC] PASS: forced sync, tick dedup/delta/heartbeat, wire codec, and participant/bystander/training visibility");
            h.succeed();
        } finally {
            for (var r : receivers) {
                if (TrainingGround.isTraining(r.player)) {
                    TrainingGround.leave(r.player);
                }
                r.player.level().players().remove(r.player);
                server.getPlayerList().getPlayers().remove(r.player);
                server.getPlayerList().getPlayersByUUID().remove(r.player.getUUID());
                r.player.remove(Entity.RemovalReason.DISCARDED);
            }
            setStaticField(GameManager.class, "instance", prevManager);
            ModState.setEnabled(prevMod);
            TrainingMode.setEnabled(prevTraining);
        }
    }

    private static void checkDelivery(GameTestHelper h, Receiver receiver) {
        var player = receiver.player();
        var data = PlayerDataProvider.get(player);
        var packets = receiver.payloads();
        packets.clear();
        data.setBuff("g1_attribute_strength", 2);
        BattleSnapshots.syncPlayerHud(player, false);
        player.tickCount++;
        BattleSnapshots.syncPlayerHud(player, false);
        h.assertTrue(packets.size() == 1, "An unchanged rank is not a ticking buff");
        data.setBuff("g1_attribute_strength", 3);
        BattleSnapshots.syncPlayerHud(player, false);
        data.setBuff("g1_stun", 10);
        BattleSnapshots.syncPlayerHud(player, false);
        player.tickCount++;
        BattleSnapshots.syncPlayerHud(player, false);
        h.assertTrue(packets.size() == 4, "Rank changes and refreshed duration corrections are immediate");
        data.setBuff("g1_attribute_strength", 0);
        data.setBuff("g1_stun", 0);

        var delivery = BattleSnapshots.of(player);
        var dim = player.level().dimension().identifier();
        var id = player.getUUID();
        var bar = new EnemyHealthPayload.Entry(1, id, 15, 20, true, 0, EnemyHealthPayload.Controls.NONE);
        var hit = new EnemyHealthPayload.Entry(1, id, 14, 20, true, 0, EnemyHealthPayload.Controls.NONE);
        var stun = new EnemyHealthPayload.Entry(1, id, 14, 20, true, 0, new EnemyHealthPayload.Controls(5, 0, 0));
        h.assertTrue(delivery.sendHealth(new EnemyHealthPayload(dim, 1, List.of(bar)), 10, true)
                && !delivery.sendHealth(new EnemyHealthPayload(dim, 2, List.of(bar)), 14, false)
                && delivery.sendHealth(new EnemyHealthPayload(dim, 3, List.of(bar)), 15, false)
                && delivery.sendHealth(new EnemyHealthPayload(dim, 4, List.of(hit)), 16, false)
                && delivery.sendHealth(new EnemyHealthPayload(dim, 5, List.of()), 17, false)
                && delivery.sendHealth(new EnemyHealthPayload(dim, 6, List.of(stun)), 18, false)
                && delivery.sendHealth(new EnemyHealthPayload(dim, 7, List.of(stun)), 19, false),
                "Health heartbeat cannot hide damage, revocation or repeated control samples");
        var wire = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            var sample = packets.getLast();
            NetworkSetup.PlayerDataPayload.STREAM_CODEC.encode(wire, sample);
            int bytes = wire.readableBytes();
            h.assertTrue(sample.equals(NetworkSetup.PlayerDataPayload.STREAM_CODEC.decode(wire))
                    && !wire.isReadable(), "Complete owner snapshot round trip");
            System.out.println("[MYRIAD-HUD-SIZE] bytes=" + bytes);
            var edge = new NetworkSetup.PlayerDataPayload(20, 100, 400, Integer.MAX_VALUE, 15.25f,
                    0, 1, 5, 7, 1, "luoxia", 128, 0, 1, 300, 0, false, false, false, false,
                    Map.of("custom", -1), Map.of("shuo", true), 0, 0, Map.of("test", 5),
                    false, 0, true, -1, Map.of("signed", -0.0, "fraction", 0.0025,
                            "maxTag", 16382.0, "escape", 16383.0, "zero", 0.0,
                            "negative", -1.0, "precise", Math.nextUp(1.0)),
                    0, 0, 0, 20, 18, 20, 0, 20, player.getId(), dim, true, false);
            NetworkSetup.PlayerDataPayload.STREAM_CODEC.encode(wire, edge);
            h.assertTrue(edge.equals(NetworkSetup.PlayerDataPayload.STREAM_CODEC.decode(wire))
                    && !wire.isReadable(), "Compact attributes retain every double and signed sentinel");
        } finally {
            wire.release();
        }
    }

    private static Receiver receiver(GameTestHelper h, String name, Vec3 pos) {
        var payloads = new ArrayList<NetworkSetup.PlayerDataPayload>();
        var server = h.getLevel().getServer();
        var player = new ServerPlayer(server, server.overworld(),
                new com.mojang.authlib.GameProfile(UUID.randomUUID(), name),
                net.minecraft.server.level.ClientInformation.createDefault());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        player.connection = new net.minecraft.server.network.ServerGamePacketListenerImpl(server, connection, player,
                net.minecraft.server.network.CommonListenerCookie.createInitial(player.getGameProfile(), false)) {
            @Override
            public void send(net.minecraft.network.protocol.Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) {
                    var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(
                            io.netty.buffer.Unpooled.buffer(), h.getLevel().registryAccess());
                    try {
                        ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.encode(buffer, custom);
                        CustomPacketPayload decoded = ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC.decode(buffer).payload();
                        h.assertTrue(!buffer.isReadable(), "PlayerDataPayload wire codec must consume all bytes");
                        if (decoded instanceof NetworkSetup.PlayerDataPayload hud) {
                            payloads.add(hud);
                        }
                    } finally {
                        buffer.release();
                    }
                }
            }
        };
        player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        player.setPos(pos);
        player.setNoGravity(true);
        server.overworld().addNewPlayer(player);
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        return new Receiver(player, payloads);
    }

    private static Object getField(Object target, String name) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setField(Object target, String name, Object value) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void setStaticField(Class<?> owner, String name, Object value) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
