package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.game.Faction;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.MinimapProjection;
import com.myriad.network.payload.MapIntelPayload;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchProgress;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.SignalStatus;
import com.myriad.network.payload.SignalAckRequest.Reply;
import com.myriad.network.payload.SignalStatusRequest;
import com.myriad.network.payload.TeamSignalsPayload.Replies;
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
    private record Viewer(ServerPlayer player, List<TeamSignalsPayload> signals, List<MinimapSnapshotPayload> maps, List<MapIntelPayload> views) {
        MapIntelPayload view() { return views.getLast(); }
        TeamSignalsPayload latest() { return signals.getLast(); }
        long version() { return maps.getLast().mapVersion(); }
        boolean mark(long version) { return TeamSignals.request(player, new MapSignalRequest(version, 1, 0, 6)); }
        boolean ack(long version, long serial) {
            return TeamSignals.acknowledge(player, new SignalAckRequest(version, serial));
        }
        boolean reply(long version, long serial, Reply choice) {
            return TeamSignals.acknowledge(player, new SignalAckRequest(version, serial, choice));
        }
        boolean share(long version, SignalStatus status) {
            return TeamSignals.request(player, new SignalStatusRequest(version, status));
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
        String legacy = System.getProperty("myriad.legacyTacticalMap");
        List<ServerPlayer> players = null;
        try {
            System.clearProperty("myriad.legacyTacticalMap");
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
            expanded(blue, viewers.get(2), viewers.get(3), red);
            sight(blue, red);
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
            if (legacy == null) System.clearProperty("myriad.legacyTacticalMap");
            else System.setProperty("myriad.legacyTacticalMap", legacy);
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
                && ally.latest().entries().isEmpty() && ally.latest().mapEntries().equals(blue.latest().mapEntries())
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
        h.assertTrue(ally.ack(version, point.serial()) && ally.ack(version, point.serial())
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
        h.assertTrue(!TeamSignals.request(ally.player, new MapSignalRequest(version, 0, 1, 12)) && ally.mark(version),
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
        var invalid = new TeamSignalsPayload.MapEntry(1, blue.player.getUUID(), "MapSeat", 1, Double.NaN, 1, 10, Replies.NONE, false);
        var bad = new TeamSignalsPayload(full.dimension(), full.faction(), List.of(), version, List.of(invalid), List.of(), 1);
        try {
            wire(bad, TeamSignalsPayload.CODEC);
            h.fail("Accepted non-finite marker coordinate");
        } catch (IllegalArgumentException expected) {
            // Decoder must not expose an invalid point to the renderer.
        }
        var malformed = new ArrayList<>(full.mapEntries());
        malformed.add(full.mapEntries().getFirst());
        try {
            new TeamSignalsPayload(full.dimension(), full.faction(), full.entries(), version, malformed, List.of(), 1);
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

    private void expanded(Viewer author, Viewer one, Viewer two, Viewer red) {
        at(700);
        MapSystem.tick(level);
        long version = author.version();
        h.assertTrue(version > 0 && author.maps.getLast().expanded(), "E3 map advertises extended input");
        var order = new MapSignalRequest(version, .25, .75, SignalChoice.SUSPECTED_WARD);
        wire(order, MapSignalRequest.CODEC);
        h.assertTrue(TeamSignals.request(author.player, order), "E5 extended map command");
        long serial = author.latest().mapEntries().getFirst().serial();
        wire(new SignalAckRequest(version, serial, Reply.UNAVAILABLE), SignalAckRequest.CODEC);
        h.assertTrue(one.reply(version, serial, Reply.COMING) && two.reply(version, serial, Reply.COMING)
                && !author.reply(version, serial, Reply.COMING) && !red.reply(version, serial, Reply.COMING),
                "E4 same tick, same team only");
        var before = author.latest();
        h.assertTrue(one.reply(version, serial, Reply.COMING) && before == author.latest(),
                "E4 identical retry has no effect");
        h.assertTrue(one.reply(version, serial, Reply.UNAVAILABLE) && !one.ack(version, serial)
                && one.latest().mapEntries().getFirst().replies().equals(new Replies(0, 1, 1, Reply.UNAVAILABLE))
                && two.latest().mapEntries().getFirst().replies().mine() == Reply.COMING
                && author.latest().mapEntries().getFirst().replies().equals(new Replies(0, 1, 1, null)),
                "E4 only the recipient knows their own choice, two accepted changes per second");
        wire(one.latest(), TeamSignalsPayload.CODEC);
        at(720);
        h.assertTrue(one.ack(version, serial) && author.latest().mapEntries().getFirst().remaining() == 80
                && author.latest().mapEntries().getFirst().replies().equals(new Replies(1, 1, 0, null)),
                "E4 changing a plan does not extend the ping");
        var data = PlayerDataProvider.get(author.player);
        h.assertTrue(!author.share(version, SignalStatus.READY) && !author.share(version, SignalStatus.COOLDOWN)
                && !author.share(version - 1, SignalStatus.RECALL) && !author.share(version, SignalStatus.LOW_MANA),
                "E5 unlearned ultimate, sufficient mana and stale versions rejected");
        String ult = FirstGroupSkills.node("shuo", 6).getId();
        data.setSkillLevel(ult, 1);
        data.setMana(1000);
        data.setCooldown(ult, 37);
        wire(new SignalStatusRequest(version, SignalStatus.COOLDOWN), SignalStatusRequest.CODEC);
        int enemies = red.signals.size();
        h.assertTrue(!author.share(version, SignalStatus.READY) && author.share(version, SignalStatus.COOLDOWN)
                && !author.wheel() && one.latest().statuses().getFirst().ticks() == 37
                && !one.ack(version, one.latest().statuses().getFirst().serial()) && red.signals.size() == enemies,
                "E5 actual ticks, shared budget, no status replies or cross-team delivery");
        wire(one.latest(), TeamSignalsPayload.CODEC);
        at(757);
        h.assertTrue(one.latest().statuses().isEmpty(), "E5 zero expires without announcing readiness");
        data.setCooldown(ult, 0);
        h.assertTrue(author.share(version, SignalStatus.READY) && !author.mark(version), "E5 server-ready ultimate");
        at(800);
        h.assertTrue(!one.reply(version, serial, Reply.COMING) && author.share(version, SignalStatus.AVAILABLE)
                && TeamSignals.activeSignalsFor(Faction.GUARDIAN, level).isEmpty(), "E4 expired, no AI follow-up");
        var other = PlayerDataProvider.get(two.player);
        other.setSkillLevel(ult, 1);
        other.setMana(0);
        h.assertTrue(!two.share(version, SignalStatus.READY) && two.share(version, SignalStatus.LOW_MANA)
                && one.latest().statuses().getLast().status() == SignalStatus.LOW_MANA, "E5 actual resource shortage");
        other.setMana(1000);
        at(801);
        h.assertTrue(one.latest().statuses().stream().noneMatch(s -> s.status() == SignalStatus.LOW_MANA),
                "E5 mana replenishment retires obsolete status");
        at(820);
        System.setProperty("myriad.legacyTacticalMap", "true");
        MapSystem.tick(level);
        h.assertTrue(!author.maps.getLast().expanded() && !TeamSignals.request(author.player, order)
                && !author.share(version, SignalStatus.RECALL) && author.mark(version), "E3 rollback keeps seven orders");
        long next = author.latest().mapEntries().getLast().serial();
        h.assertTrue(!one.reply(version, next, Reply.COMING) && one.ack(version, next), "E4 rollback keeps Seen");
        System.clearProperty("myriad.legacyTacticalMap");
        at(930);
    }

    private void sight(Viewer blue, Viewer red) {
        var enemy = red.player;
        var site = origin.offset(-2, 0, 3);
        var old = System.getProperty("myriad.disableMapIntel");
        var brushes = new com.google.gson.JsonObject();
        var list = new com.google.gson.JsonArray();
        var brush = new com.google.gson.JsonObject();
        brush.addProperty("id", "map_test");
        for (int i : new int[]{1, 2}) {
            brush.addProperty("x" + i, site.getX());
            brush.addProperty("y" + i, site.getY() + (i - 1) * 3);
            brush.addProperty("z" + i, site.getZ() + (i - 1) * 2);
        }
        list.add(brush);
        brushes.add("brushes", list);
        try {
            at(1000);
            enemy.setPos(Vec3.atBottomCenterOf(site));
            MapSystem.tick(level);
            var visible = blue.view();
            h.assertTrue(visible.enemies().size() == 1 && visible.enemies().getFirst().id().equals(enemy.getUUID())
                    && visible.eye() == blue.player.getId() && viewers.get(6).views.isEmpty(), "E2 eligible viewers only");
            int fullBytes = wire(visible, MapIntelPayload.CODEC);
            // Float positions lose the half-block above 2^23. A signed click must survive the wire exactly.
            var farContact = new MapIntelPayload.Contact(enemy.getUUID(), "shuo", -12792478.5, 11500000.5);
            wire(new MapIntelPayload(visible.version(), visible.session(), visible.dimension(), visible.faction(),
                    visible.eye(), visible.tick(), visible.previous(), visible.changedRows(), visible.rows(),
                    List.of(farContact), List.of(), List.of()), MapIntelPayload.CODEC);
            var uv = MinimapProjection.of(blue.maps.getLast()).project(enemy.getX(), enemy.getZ());
            var request = new MapSignalRequest(blue.version(), uv[0], uv[1], 0, visible.session(), visible.tick());
            wire(request, MapSignalRequest.CODEC);
            h.assertTrue(!TeamSignals.request(viewers.get(2).player, request) && !TeamSignals.request(blue.player,
                    new MapSignalRequest(blue.version(), .8, .4, 0, visible.session(), visible.tick())), "E2 forged point or session");
            VisionSystem.activateBrushes(VisionSystem.decodeBrushes(brushes));
            h.assertTrue(!TeamSignals.request(blue.player, request), "E2 release revoked before next snapshot");
            at(1005);
            MapSystem.tick(level);
            var hidden = blue.view();
            System.out.printf("[MYRIAD-MAP-INTEL] fullVisible=%d hiddenDelta=%d bytes%n",
                    fullBytes, wire(hidden, MapIntelPayload.CODEC));
            enemy.setPos(Vec3.atBottomCenterOf(site.south()));
            at(1010);
            MapSystem.tick(level);
            h.assertTrue(hidden.enemies().isEmpty() && blue.view().enemies().isEmpty()
                    && blue.view().changedRows() == 0 && hidden.camps().equals(blue.view().camps())
                    && hidden.buildings().equals(blue.view().buildings()), "E2 hidden motion changes no visible facts");
            VisionSystem.activateBrushes(Map.of());
            enemy.setInvisible(true);
            at(1015);
            MapSystem.tick(level);
            h.assertTrue(blue.view().enemies().isEmpty(), "E2 invisibility stays hidden");
            enemy.setInvisible(false);
            at(1020);
            MapSystem.tick(level);
            var again = blue.view();
            h.assertTrue(!again.enemies().isEmpty() && !TeamSignals.request(blue.player, request),
                    "E2 reappearance cannot revive an old press");
            var point = MinimapProjection.of(blue.maps.getLast()).project(enemy.getX(), enemy.getZ());
            enemy.setPos(Vec3.atBottomCenterOf(site));
            h.assertTrue(TeamSignals.request(blue.player, new MapSignalRequest(blue.version(), point[0], point[1], 0,
                    again.session(), again.tick())) && Math.abs(blue.latest().mapEntries().getLast().z() - site.getZ() - 1.5) < .01,
                    "E2 authorized release locks the originally seen point");
            System.setProperty("myriad.disableMapIntel", "true");
            at(1040);
            MapSystem.tick(level);
            h.assertTrue(blue.maps.getLast().sightSession() == 0 && blue.maps.getLast().expanded()
                    && !TeamSignals.request(blue.player, request) && blue.mark(blue.version()), "E2 independent A1 fallback");
            System.clearProperty("myriad.disableMapIntel");
            // A small local arena for cost sampling. Never use the 4096-block unloaded projection as a load test.
            var corner = origin.offset(-64,0,-64);
            MapSystem.activate(new MapSystem.Layout(Map.of(1, corner, 2, corner.east(128),
                    3, corner.east(128).south(128), 4, corner.south(128)), null));
            long[] nanos = new long[24];
            for (int i = -8; i < nanos.length; i++) {
                clock.setGameTime(start + 1100 + (i+8)*5);
                long before = System.nanoTime();
                MapSystem.tick(level);
                if (i >= 0) nanos[i] = System.nanoTime() - before;
            }
            Arrays.sort(nanos);
            System.out.printf("[MYRIAD-MAP-INTEL] 128x128 six seats n=%d median_ns=%d p95_ns=%d%n",
                    nanos.length, nanos[12], nanos[22]);
            MapSystem.activate(layout);
            MapSystem.tick(level);
        } finally {
            if (old == null) System.clearProperty("myriad.disableMapIntel");
            else System.setProperty("myriad.disableMapIntel", old);
            VisionSystem.activateBrushes(Map.of());
            enemy.setInvisible(false);
            at(1300);
        }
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
        var views = new ArrayList<MapIntelPayload>();
        player.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) {
                    if (custom.payload() instanceof TeamSignalsPayload payload) signals.add(payload);
                    if (custom.payload() instanceof MinimapSnapshotPayload map) maps.add(map);
                    if (custom.payload() instanceof MapIntelPayload view) views.add(view);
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
        return new Viewer(player, signals, maps, views);
    }
}
