package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.NetworkSetup.MatchStartedPayload;
import com.myriad.network.payload.KillAnnouncementPayload;
import com.myriad.player.PlayerDataProvider;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.ServerLevelData;

/** D1/D2: use the production attribution, match recipients and registered play codecs. */
public final class KillAnnouncementChecks {
    private record Receiver(ServerPlayer player, List<KillAnnouncementPayload> kills, List<MatchStartedPayload> starts) {}

    private static Receiver viewer(GameTestHelper h, String role) {
        var server = h.getLevel().getServer();
        var p = (ServerPlayer) h.makeMockServerPlayer(GameType.SURVIVAL);
        var receiver = new Receiver(p, new ArrayList<>(), new ArrayList<>());
        p.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND),
                p, CommonListenerCookie.createInitial(p.getGameProfile(), false)) {
            @Override public void send(Packet<?> packet) {
                if (!(packet instanceof ClientboundCustomPayloadPacket custom)
                        || !(custom.payload() instanceof KillAnnouncementPayload || custom.payload() instanceof MatchStartedPayload))
                    return;
                var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
                try {
                    var codec = ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC;
                    codec.encode(b, custom);
                    var decoded = codec.decode(b).payload();
                    h.assertTrue(!b.isReadable() && decoded.equals(custom.payload()), "Play codec must consume the entire event");
                    if (decoded instanceof KillAnnouncementPayload kill) receiver.kills.add(kill);
                    if (decoded instanceof MatchStartedPayload start) receiver.starts.add(start);
                } finally { b.release(); }
            }
        };
        p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
        PlayerDataProvider.get(p).setCharacterId(role);
        server.getPlayerList().getPlayers().add(p);
        server.getPlayerList().getPlayersByUUID().put(p.getUUID(), p);
        return receiver;
    }

    public static void run(GameTestHelper h) {
        var server = h.getLevel().getServer();
        var saved = GameManager.snapshot();
        var respawns = HeroRespawnSystem.snapshot();
        var clock = (ServerLevelData) h.getLevel().getLevelData();
        long start = h.getLevel().getGameTime();
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        var viewers = new ArrayList<Receiver>();
        try {
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            var a = viewer(h, "cendu"); viewers.add(a);
            var b = viewer(h, "rivet"); viewers.add(b);
            var outside = viewer(h, "shuo"); viewers.add(outside);
            var round = UUID.randomUUID();
            var snapshot = MatchProgress.JSON.toJsonTree(new GameManager()).getAsJsonObject();
            snapshot.addProperty("phase", "PICKING");
            snapshot.addProperty("queueRound", round.toString());
            snapshot.addProperty("matchStartTime", start);
            for (var seat : List.of(a, b)) {
                var side = seat == a ? Faction.GUARDIAN : Faction.DESTRUCTION;
                var data = PlayerDataProvider.get(seat.player);
                data.setFaction(side);
                data.beginQueueRound(round);
                data.grantOpeningPurse();
                var id = seat.player.getUUID().toString();
                snapshot.getAsJsonObject("factions").addProperty(id, side.getName());
                snapshot.getAsJsonObject("charPicks").addProperty(data.getCharacterId(), id);
                snapshot.getAsJsonArray("queueRoster").add(id);
            }
            GameManager.restore(snapshot, server);
            GameManager.get().recordHeroDeath(b.player, a.player);
            snapshot.addProperty("phase", "PLAYING");
            GameManager.restore(snapshot, server);
            var gm = GameManager.get();
            gm.recordHeroDeath(b.player, null);
            gm.recordHeroDeath(b.player, outside.player);
            gm.recordHeroDeath(outside.player, a.player);
            h.assertTrue(a.kills.isEmpty() && b.kills.isEmpty() && gm.killsOf(a.player) == 0,
                    "Preparation, environment and a nonparticipant cannot earn first blood");

            MatchAssists.healthLost(a.player, b.player, 1);
            gm.recordVoidDeath(b.player);
            gm.recordHeroDeath(a.player, b.player);
            h.assertTrue(a.kills.size() == 2 && a.kills.getFirst().firstBlood() && a.kills.getFirst().killerFaction() == 1
                    && !a.kills.getLast().firstBlood() && a.kills.getLast().killerFaction() == 2,
                    "Last health contact wins first blood before the same-tick counterkill");
            var id = a.kills.getFirst().round();
            GameManager.restore(GameManager.snapshot(), server);
            gm = GameManager.get();
            gm.onPlayerJoin(a.player);
            h.assertTrue(a.starts.getLast().equals(new MatchStartedPayload(id, 2, true)),
                    "Rejoin after a checkpoint sets the cursor without replaying announcements");

            int[][] kills = {{0,1},{199,2},{399,3},{600,1},{601,2},{602,3},{603,4},{604,5},{605,5}};
            long elapsed = 0;
            for (var step : kills) {
                clock.setGameTime(start + step[0]);
                long before = System.nanoTime();
                gm.recordHeroDeath(b.player, a.player);
                elapsed += System.nanoTime() - before;
                h.assertTrue(a.kills.getLast().multiKill() == step[1], "Adjacent threshold/cap at +" + step[0]);
            }
            gm.recordHeroDeath(a.player, null);
            gm.recordHeroDeath(b.player, a.player);
            h.assertTrue(a.kills.getLast().multiKill() == 1 && gm.killsOf(a.player) == kills.length + 2,
                    "Any death ends the streak without resetting KDA");
            h.assertTrue(a.kills.equals(b.kills) && outside.kills.isEmpty()
                    && a.kills.size() == gm.killsOf(a.player) + gm.killsOf(b.player), "One copy per participant only");
            int bytes = 0;
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess());
            try {
                for (int i = 0; i < a.kills.size(); i++) {
                    var k = a.kills.get(i);
                    h.assertTrue(k.round().equals(id) && k.sequence() == i + 1 && k.firstBlood() == (i == 0),
                            "Unique settlement sequence across restore and streak resets");
                    buffer.clear();
                    KillAnnouncementPayload.CODEC.encode(buffer, k);
                    bytes += buffer.readableBytes();
                }
                buffer.clear();
                KillAnnouncementPayload.CODEC.encode(buffer, a.kills.getFirst());
                buffer.setByte(buffer.writerIndex() - 1, 6);
                boolean rejected = false;
                try { KillAnnouncementPayload.CODEC.decode(buffer); }
                catch (IllegalArgumentException invalid) { rejected = true; }
                h.assertTrue(rejected, "Malformed multi-kill tier is rejected");
                for (int flags : new int[]{0, KillAnnouncementPayload.FIRST | 8}) {
                    buffer.clear();
                    KillAnnouncementPayload.CODEC.encode(buffer, a.kills.getFirst());
                    buffer.readUUID();
                    buffer.readVarLong();
                    buffer.setByte(buffer.readerIndex(), flags);
                    buffer.readerIndex(0);
                    rejected = false;
                    try { KillAnnouncementPayload.CODEC.decode(buffer); }
                    catch (IllegalArgumentException invalid) { rejected = true; }
                    h.assertTrue(rejected, "Reject missing first blood or unknown notice flags");
                }
            } finally { buffer.release(); }
            System.out.printf("[kill-feed] recipients=2 events=%d payloadBytesPerRecipient=%d "
                    + "nineSettlementsWithRewardsAndCodecUs=%d%n", a.kills.size(), bytes, elapsed / 1000);
            gm.resetMatchObjectives();
            gm.recordHeroDeath(a.player, b.player);
            h.assertTrue(a.kills.getLast().firstBlood() && !id.equals(a.kills.getLast().round())
                    && a.kills.getLast().multiKill() == 1, "Round reset renews the identity, first blood and streak");
        } finally {
            clock.setGameTime(start);
            for (var seat : viewers) {
                var p = seat.player;
                server.getPlayerList().getPlayers().remove(p);
                server.getPlayerList().getPlayersByUUID().remove(p.getUUID(), p);
                p.discard();
            }
            HeroRespawnSystem.restore(respawns);
            GameManager.restore(saved, server);
            ModState.setEnabled(enabled);
            TrainingMode.setEnabled(training);
        }
        h.succeed();
    }
}
