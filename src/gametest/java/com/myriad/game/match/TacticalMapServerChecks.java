package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.TacticalMap;
import com.myriad.game.signal.TeamSignals;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.NetworkSetup.MinimapSnapshotPayload;
import com.myriad.network.payload.MapSignalRequest;
import com.myriad.network.payload.SignalAckRequest;
import com.myriad.network.payload.TeamSignalRequest;
import com.myriad.network.payload.TeamSignalsPayload;
import com.myriad.player.PlayerDataProvider;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;

/** Synthetic queued seats, real server networking recipients, authority checks, expiry and wire codecs. */
public final class TacticalMapServerChecks {
    private record Viewer(ServerPlayer player, List<TeamSignalsPayload> signals, List<MinimapSnapshotPayload> maps) {
        TeamSignalsPayload latest() { return signals.getLast(); }
        long version() { return maps.getLast().mapVersion(); }
        boolean mark(long version) { return TeamSignals.request(player, new MapSignalRequest(version, 1, 0, 6)); }
        boolean ack(long version, long serial) {
            return TeamSignals.acknowledge(player, new SignalAckRequest(version, serial));
        }
        boolean wheel() {
            return TeamSignals.request(player, new TeamSignalRequest(0, player.getEyePosition().add(0, 0, 1)));
        }
    }

    private final GameTestHelper h;
    private final ServerLevel level;
    private final ServerLevelData clock;
    private final long start;
    private final BlockPos origin;
    private final List<Viewer> viewers = new ArrayList<>();
    private final UUID round = UUID.randomUUID();
    private final MapSystem.Layout layout;

    private TacticalMapServerChecks(GameTestHelper h) {
        this.h = h;
        level = h.getLevel();
        clock = (ServerLevelData) level.getLevelData();
        start = level.getGameTime();
        origin = h.absolutePos(new BlockPos(3, 4, 3));
        // Rotated, rectangular calibration, with (1,0) far outside the loaded test arena.
        layout = new MapSystem.Layout(Map.of(1, origin, 2, origin.offset(0, 0, 4096),
                3, origin.offset(-120, 0, 4096), 4, origin.offset(-120, 0, 0)), null);
    }

    public static void run(GameTestHelper h) {
        new TacticalMapServerChecks(h).exercise();
        h.succeed();
    }

    @SuppressWarnings("unchecked")
    private void exercise() {
        var server = level.getServer();
        var online = server.getPlayerList();
        var saved = GameManager.snapshot();
        var respawns = HeroRespawnSystem.snapshot();
        boolean enabled = ModState.isEnabled(), training = TrainingMode.isEnabled();
        String disabled = System.getProperty("myriad.disableTacticalMap");
        List<ServerPlayer> players = null;
        try {
            System.clearProperty("myriad.disableTacticalMap");
            ModState.setEnabled(true);
            TrainingMode.setEnabled(false);
            TeamSignals.clear();
            var field = PlayerList.class.getDeclaredField("players");
            field.setAccessible(true);
            players = (List<ServerPlayer>) field.get(online);
            var match = MatchProgress.JSON.toJsonTree(new GameManager()).getAsJsonObject();
            match.addProperty("queueRound", round.toString());
            match.addProperty("phase", "PLAYING");
            match.addProperty("matchStartTime", start);
            for (int i = 0; i < 7; i++) {
                var team = i == 5 ? Faction.DESTRUCTION : Faction.GUARDIAN;
                var viewer = viewer(i, team);
                viewers.add(viewer);
                var player = viewer.player;
                players.add(player);
                online.getPlayersByUUID().put(player.getUUID(), player);
                if (i != 6) {
                    match.getAsJsonObject("factions").addProperty(player.getUUID().toString(), team.getName());
                    match.getAsJsonArray("queueRoster").add(player.getUUID().toString());
                }
            }
            GameManager.restore(match, server);
            MapSystem.activate(layout);
            MapSystem.tick(level);
            var blue = viewers.get(0);
            var ally = viewers.get(1);
            var red = viewers.get(5);
            long version = blue.version();
            h.assertTrue(version > 0 && ally.version() == version && viewers.get(6).version() == 0,
                    "Only queued players have an active calibration");
            wire(blue.maps.getLast(), MinimapSnapshotPayload.STREAM_CODEC);
            fogAndReplies(blue, ally, red, version);
            limits(blue, ally, version);
            permissions(blue, ally, red, version);
            MapSystem.tick(level);
            long beforeRestart = blue.version();
            GameManager.restore(match, server);
            MapSystem.tick(level);
            TeamSignals.tick(server);
            h.assertTrue(beforeRestart > 0 && blue.version() != beforeRestart && !blue.mark(beforeRestart) && blue.mark(blue.version())
                    && blue.latest().mapEntries().size() == 1 && blue.latest().entries().isEmpty(),
                    "Recreated match with the same start tick invalidates old requests and snapshots");
            System.out.println("[MYRIAD-TACTICAL-MAP] PASS: static XZ, shared limits, queued seats, replies, AI isolation, reset");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        } finally {
            if (disabled == null) System.clearProperty("myriad.disableTacticalMap");
            else System.setProperty("myriad.disableTacticalMap", disabled);
            for (var viewer : viewers) {
                if (players != null) players.remove(viewer.player);
                online.getPlayersByUUID().remove(viewer.player.getUUID());
                level.removePlayerImmediately(viewer.player, Entity.RemovalReason.DISCARDED);
            }
            clock.setGameTime(start);
            TeamSignals.clear();
            HeroRespawnSystem.restore(respawns);
            GameManager.restore(saved, server);
            MapSystem.activate(new MapSystem.Layout(Map.of(), null));
            MapSystem.initialize(server);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
    }

    private void fogAndReplies(Viewer blue, Viewer ally, Viewer red, long version) {
        // GameTest can choose an origin beyond the half-block precision of the existing float wire format.
        var calibration = blue.maps.getLast();
        var far = BlockPos.containing(calibration.x2(), origin.getY(), calibration.z2());
        h.assertTrue(!level.hasChunkAt(far) && blue.mark(version) && !level.hasChunkAt(far),
                "Unloaded target stays unloaded after marking");
        var point = ally.latest().mapEntries().getLast();
        h.assertTrue(point.x() == calibration.x2() && point.z() == calibration.z2() && point.remaining() == 100
                && ally.latest().entries().isEmpty() && ally.latest().equals(blue.latest())
                && red.signals.isEmpty() && viewers.get(6).signals.isEmpty(), "Static XZ is sent only to teammates");
        int packet = wire(ally.latest(), TeamSignalsPayload.CODEC);
        int request = wire(new MapSignalRequest(version, 1, 0, 6), MapSignalRequest.CODEC);
        int reply = wire(new SignalAckRequest(version, point.serial()), SignalAckRequest.CODEC);
        System.out.printf("[MYRIAD-MAP-WIRE] request=%d ack=%d oneMarker=%d bytes%n", request, reply, packet);
        var foreign = viewers.get(6);
        h.assertTrue(!blue.ack(version, point.serial()) && !red.ack(version, point.serial())
                && !foreign.ack(version, point.serial()) && !foreign.mark(version) && !ally.ack(version + 1, point.serial()),
                "Author, opposite team, outsider and stale replies rejected");
        h.assertTrue(!blue.wheel(), "Map send blocks same-tick wheel");
        level.getChunk(far); // Explicit fixture setup after the unloaded assertion.
        at(19);
        h.assertTrue(!blue.wheel(), "Shared cooldown includes tick 19");
        at(20);
        h.assertTrue(blue.mark(version), "Empty loaded target accepts the same request");
        red.player.setPos(point.x(), origin.getY(), point.z());
        at(40);
        h.assertTrue(blue.mark(version), "An enemy occupying the same hidden point changes nothing");
        var points = ally.latest().mapEntries();
        h.assertTrue(points.size() == 3 && points.stream().allMatch(p -> p.x() == point.x() && p.z() == point.z()
                && p.kind() == point.kind()) && red.signals.isEmpty()
                && TeamSignals.activeSignalsFor(Faction.GUARDIAN, level).isEmpty(), "No world or AI point leaked");
        h.assertTrue(ally.ack(version, point.serial()) && !ally.ack(version, point.serial())
                && ally.ack(version, points.get(1).serial()) && !ally.ack(version, points.get(2).serial())
                && viewers.get(2).ack(version, point.serial()), "One per sender and two accepted per rolling second");
        var updated = blue.latest().mapEntries();
        h.assertTrue(updated.size() == 3 && updated.getFirst().acknowledgements() == 2
                && updated.getFirst().remaining() == 60, "Responses do not extend or recreate a marker");
        at(60);
        h.assertTrue(ally.ack(version, points.get(2).serial()) && !blue.wheel(), "Reply limit resets, shared send limit remains");
        at(99);
        h.assertTrue(!blue.wheel(), "Three sends per rolling 100 ticks");
        at(100);
        h.assertTrue(!viewers.get(3).ack(version, point.serial()) && blue.wheel()
                && blue.latest().mapEntries().size() == 2, "Expired marker rejected; wheel budget replenished");
        long wheel = blue.latest().entries().getFirst().serial();
        h.assertTrue(!blue.mark(version) && ally.ack(version, wheel) && blue.latest().entries().getFirst().acknowledgements() == 1
                && TeamSignals.activeSignalsFor(Faction.GUARDIAN, level).getFirst().acknowledgements() == 0,
                "Wheel blocks map, supports a reply, and keeps responses out of AI observations");
        wire(blue.latest(), TeamSignalsPayload.CODEC);
        red.player.setPos(Vec3.atBottomCenterOf(origin));
    }

    private void limits(Viewer blue, Viewer ally, long version) {
        at(200);
        h.assertTrue(blue.latest().entries().isEmpty() && blue.latest().mapEntries().isEmpty(), "All points expire");
        measureTick(0);
        for (double u : new double[]{-1, 1.001, Double.NaN, Double.POSITIVE_INFINITY}) {
            h.assertTrue(!TeamSignals.request(ally.player, new MapSignalRequest(version, u, 0, 0)), "Reject invalid u");
            h.assertTrue(!TeamSignals.request(ally.player, new TeamSignalRequest(SignalChoice.COUNT, Vec3.ZERO)), "Reject invalid wheel kind");
        }
        h.assertTrue(!ally.mark(version) && !ally.wheel(), "Both channels share eight attempts");
        at(220);
        h.assertTrue(!TeamSignals.request(ally.player, new MapSignalRequest(version, 0, 1, 7)) && ally.mark(version),
                "Attempts replenish after 20 ticks, invalid enum not accepted");
        for (int kind = 7; kind < SignalChoice.COUNT; kind++) {
            at(220 + 20 * (kind - 7));
            h.assertTrue(TeamSignals.request(blue.player, new TeamSignalRequest(kind, blue.player.getEyePosition().add(0, 0, 1)))
                    && TeamSignals.activeSignalsFor(Faction.GUARDIAN, level).isEmpty(), "Human-only wheel messages stay out of AI");
            var call = ally.latest().entries().getLast();
            h.assertTrue(call.kind() == kind && ally.ack(version, call.serial())
                    && blue.latest().entries().getLast().acknowledgements() == 1, "New wheel messages allow team replies");
            wire(blue.latest(), TeamSignalsPayload.CODEC);
        }
        long firstWorld = -1;
        for (int wave = 0; wave < 3; wave++) {
            at(340 + 20 * wave);
            for (int i = 0; i < 5; i++) {
                if (wave == 0 && i == 0) {
                    h.assertTrue(blue.wheel(), "Initial world order");
                    firstWorld = blue.latest().entries().getFirst().serial();
                } else {
                    h.assertTrue(viewers.get(i).mark(version), "Each queued teammate can send");
                }
            }
        }
        var full = blue.latest();
        h.assertTrue(full.entries().size() == 1 && full.mapEntries().size() == 11
                && TeamSignals.activeSignalsFor(Faction.GUARDIAN, level).getFirst().serial() == firstWorld,
                "At capacity, the oldest remote marker yields without removing the AI order");
        measureTick(12);
        int bytes = wire(full, TeamSignalsPayload.CODEC);
        System.out.printf("[MYRIAD-MAP-WIRE] full=%d bytes entries=%d%n", bytes, full.mapEntries().size() + full.entries().size());
        var invalid = new TeamSignalsPayload.MapEntry(1, blue.player.getUUID(), "MapSeat", 1, Double.NaN, 1, 10, 0);
        var bad = new TeamSignalsPayload(full.dimension(), full.faction(), List.of(), version, List.of(invalid));
        try {
            wire(bad, TeamSignalsPayload.CODEC);
            h.fail("Accepted non-finite marker coordinate");
        } catch (IllegalArgumentException expected) {
            // Decoder must not expose an invalid point to the renderer.
        }
        var malformed = new ArrayList<>(full.mapEntries());
        malformed.add(full.mapEntries().getFirst());
        try {
            new TeamSignalsPayload(full.dimension(), full.faction(), full.entries(), version, malformed);
            h.fail("Accepted more than 12 markers across both lists");
        } catch (IllegalArgumentException expected) {
            // Combined list cap also applies to server-created snapshots.
        }
    }

    /** Fixed-clock microbenchmark only. Include whether this server tick triggers the five-tick heartbeat. */
    private void measureTick(int active) {
        var server = level.getServer();
        long[] nanos = new long[512];
        for (int i = -64; i < nanos.length; i++) {
            long before = System.nanoTime();
            TeamSignals.tick(server);
            if (i >= 0) nanos[i] = System.nanoTime() - before;
        }
        Arrays.sort(nanos);
        System.out.printf("[MYRIAD-MAP-TICK] signals=%d heartbeat=%s n=%d median_ns=%d p95_ns=%d%n",
                active, server.getTickCount() % 5 == 0, nanos.length, nanos[nanos.length / 2], nanos[nanos.length * 95 / 100]);
    }

    private void permissions(Viewer blue, Viewer ally, Viewer red, long version) {
        at(500);
        h.assertTrue(blue.mark(version), "Fresh map mark");
        long serial = blue.latest().mapEntries().getLast().serial();
        var data = PlayerDataProvider.get(ally.player);
        data.setFaction(Faction.DESTRUCTION);
        h.assertTrue(!ally.mark(version) && !ally.ack(version, serial), "Reject mismatched faction");
        data.setFaction(Faction.GUARDIAN);
        data.beginQueueRound(UUID.randomUUID());
        h.assertTrue(!ally.mark(version) && !ally.ack(version, serial), "Reject stale player round");
        data.beginQueueRound(round);
        ally.player.setGameMode(GameType.SPECTATOR);
        ally.player.setCamera(blue.player);
        h.assertTrue(!ally.mark(version) && !ally.ack(version, serial), "Free spectator cannot impersonate a waiting teammate");
        ally.player.setGameMode(GameType.ADVENTURE);
        HeroRespawnSystem.begin(ally.player);
        var legal = HeroRespawnSystem.followedAlly(ally.player);
        ally.player.setCamera(red.player);
        h.assertTrue(legal != null && !ally.mark(version) && !ally.ack(version, serial), "Waiting cannot follow enemy");
        ally.player.setCamera(legal);
        h.assertTrue(ally.mark(version) && ally.ack(version, serial), "Waiting can follow the authorized ally");
        var byId = level.getServer().getPlayerList().getPlayersByUUID();
        byId.remove(blue.player.getUUID());
        TeamSignals.tick(level.getServer());
        h.assertTrue(!viewers.get(2).ack(version, serial), "Disconnected author's point expires");
        byId.put(blue.player.getUUID(), blue.player);
        at(540);
        MapSystem.activate(layout.edit(2, null));
        MapSystem.tick(level);
        h.assertTrue(blue.version() == 0 && !blue.mark(version) && blue.wheel(), "Missing calibration leaves the wheel available");
        MapSystem.activate(layout);
        MapSystem.tick(level);
        long next = blue.version();
        at(560);
        h.assertTrue(next > version && !blue.mark(version) && blue.mark(next), "Recalibration invalidates old coordinates");
        System.setProperty("myriad.disableTacticalMap", "true");
        MapSystem.tick(level);
        at(580);
        h.assertTrue(blue.version() == 0 && !blue.mark(next) && !ally.ack(next, serial) && blue.wheel(),
                "Rollback blocks map and replies but keeps original wheel");
        System.clearProperty("myriad.disableTacticalMap");
    }

    private void at(int offset) {
        clock.setGameTime(start + offset);
        TeamSignals.tick(level.getServer());
    }

    private <T> int wire(T message, StreamCodec<FriendlyByteBuf, T> codec) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(buffer, message);
            int size = buffer.readableBytes();
            h.assertTrue(message.equals(codec.decode(buffer)) && !buffer.isReadable(), "Wire round-trip " + message.getClass());
            return size;
        } finally {
            buffer.release();
        }
    }

    @SuppressWarnings("unchecked")
    private Viewer viewer(int i, Faction team) throws ReflectiveOperationException {
        var server = level.getServer();
        var profile = new GameProfile(UUID.randomUUID(), "MapSeat" + i);
        var player = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
        var signals = new ArrayList<TeamSignalsPayload>();
        var maps = new ArrayList<MinimapSnapshotPayload>();
        player.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) {
                    if (custom.payload() instanceof TeamSignalsPayload payload) signals.add(payload);
                    if (custom.payload() instanceof MinimapSnapshotPayload map) maps.add(map);
                }
            }
        };
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        var addon = net.fabricmc.fabric.impl.networking.server.ServerNetworkingImpl.getAddon(player.connection);
        var channels = addon.getClass().getSuperclass().getDeclaredField("sendableChannels");
        channels.setAccessible(true);
        ((Set<Identifier>) channels.get(addon)).add(TeamSignalsPayload.TYPE.id());
        player.setPos(Vec3.atBottomCenterOf(origin));
        var data = PlayerDataProvider.get(player);
        data.setFaction(team);
        data.setCharacterId("shuo");
        data.beginQueueRound(round);
        level.addNewPlayer(player);
        return new Viewer(player, signals, maps);
    }
}
