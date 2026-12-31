package com.myriad.game.duel;

import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.training.TrainingMode;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.MatchSpectators;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.match.ArenaFixtureChecks;
import com.myriad.game.match.DuelArenaChecks;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.DuelActionPayload;
import io.netty.buffer.Unpooled;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Three distinct human connections. Observe the actual recipient projections after codec round trips. */
public final class DuelLobbyChecks {
    private final ArenaFixtureChecks.Suite suite;
    private final MinecraftServer server;
    private final Map<UUID, DuelView> views = new HashMap<>();
    private final Map<UUID, LobbyNetworking.WatchInfo> watchInfos = new HashMap<>();
    private long watchRequest;
    private UUID completed;

    private DuelLobbyChecks(MinecraftServer server) {
        this.server = server;
        suite = new ArenaFixtureChecks.Suite(server);
    }

    public static void run(GameTestHelper helper) {
        new DuelLobbyChecks(helper.getLevel().getServer()).exercise(helper);
    }

    private void exercise(GameTestHelper helper) {
        long before = server.overworld().getGameTime();
        var saved = GameManager.snapshot();
        boolean enabled = ModState.isEnabled();
        boolean training = TrainingMode.isEnabled();
        suite.check(!Duels.active() && !AiMatchRuntime.hasSeats(), "exclusive test server");
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            TrainingMode.setEnabled(false);
            suite.onSend = (who, packet) -> {
                if (!(packet instanceof ClientboundCustomPayloadPacket msg)) return;
                var payload = msg.payload();
                if (!(payload instanceof DuelView) && !(payload instanceof LobbyNetworking.WatchInfo)) return;
                var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
                try {
                    var codec = ClientboundCustomPayloadPacket.GAMEPLAY_STREAM_CODEC;
                    codec.encode(buffer, msg);
                    var decoded = codec.decode(buffer).payload();
                    if (decoded instanceof DuelView view) views.put(who.getUUID(), view);
                    else if (decoded instanceof LobbyNetworking.WatchInfo info) watchInfos.put(who.getUUID(), info);
                    suite.check(!buffer.isReadable(), "duel/watch projection consumed");
                } finally {
                    buffer.release();
                }
            };
            DuelArenaChecks.withCourt(helper, () -> {
                var a = suite.player(71);
                var b = suite.player(72);
                var c = suite.player(73);
                try {
                    emptyWatch(c);
                    challenges(a, b, c);
                    random(a, b, c);
                    publicMirror(a, b, c);
                    aiWatch(a, c);
                } finally {
                    Duels.abort(server);
                    if (completed != null) {
                        DuelReport.ack(a, completed.toString());
                        DuelReport.ack(b, completed.toString());
                    }
                    DuelLobby.clear();
                    if (MatchSpectators.watching(c)) MatchSpectators.leave(c);
                }
            });
        } catch (Exception ex) {
            throw new IllegalStateException("duel lobby journey", ex);
        } finally {
            QueueLobby.reset(server);
            suite.removePlayers();
            suite.clock(before);
            GameManager.restore(saved, server);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
    }

    private DuelView send(ServerPlayer player, long revision, String action) {
        views.remove(player.getUUID());
        suite.receive(player, new DuelActionPayload(revision, action));
        DuelView view = views.get(player.getUUID());
        suite.check(view != null, "sender receives authoritative state for " + action);
        return view;
    }

    private DuelView state(ServerPlayer player) { return send(player, 0, "refresh"); }
    private DuelView act(ServerPlayer player, String action) { return send(player, state(player).revision(), action); }

    private LobbyNetworking.WatchInfo watchInfo(ServerPlayer player) {
        long req = ++watchRequest;
        watchInfos.remove(player.getUUID());
        suite.receive(player, new LobbyNetworking.Action("watch_info", "", req));
        var info = watchInfos.get(player.getUUID());
        suite.check(info != null && info.request() == req, "watch_info response received");
        return info;
    }

    private void lobbyAction(ServerPlayer player, String action) {
        long token = QueueLobby.snapshot(player).queueToken();
        suite.receive(player, new LobbyNetworking.Action(action, "", token));
    }

    private void emptyWatch(ServerPlayer c) {
        var info = watchInfo(c);
        suite.check(info.seconds() < 0 && info.roles().isEmpty(), "empty watch state when no match is active");
        lobbyAction(c, "spectate");
        suite.check(!Duels.spectator(c.getUUID()) && !MatchSpectators.watching(c), "cannot spectate empty state");
    }

    private void challenges(ServerPlayer a, ServerPlayer b, ServerPlayer c) {
        String invite = "invite:" + b.getGameProfile().name();
        var asked = act(a, invite);
        suite.check(asked.status().equals("inviting") && asked.ticks() == 600, "30 second named challenge");
        suite.check(state(b).status().equals("invited") && state(c).other().isEmpty(), "recipient-only challenge");
        send(c, asked.revision(), "accept");
        suite.check(!DuelLobby.tryStart(server, null), "third seat cannot accept");
        act(b, "decline");
        suite.check(!DuelLobby.reserved(a.getUUID()) && !DuelLobby.reserved(b.getUUID()), "decline releases both");
        var second = act(a, invite);
        send(b, asked.revision(), "accept");
        suite.check(second.revision() != asked.revision() && !DuelLobby.tryStart(server, null), "old token refused");
        suite.clock(server.overworld().getGameTime() + 600);
        send(b, second.revision(), "accept");
        DuelLobby.poll(server, server.overworld().getGameTime());
        suite.check(!DuelLobby.tryStart(server, null) && !DuelLobby.reserved(a.getUUID()), "deadline is exclusive");
    }

    private void random(ServerPlayer a, ServerPlayer b, ServerPlayer c) {
        act(a, "search");
        act(b, "search");
        DuelLobby.poll(server, server.overworld().getGameTime());
        var first = state(a);
        suite.check(first.status().equals("confirm") && first.ticks() == 300
                && first.revision() == state(b).revision(), "15 second shared random confirmation");
        act(a, "accept");
        suite.clock(server.overworld().getGameTime() + 300);
        DuelLobby.poll(server, server.overworld().getGameTime());
        suite.check(state(a).status().equals("searching") && !DuelLobby.reserved(b.getUUID()),
                "only the confirmed seat stays in line on timeout");
        act(b, "search");
        DuelLobby.poll(server, server.overworld().getGameTime());
        act(b, "decline");
        suite.check(state(a).status().equals("searching"), "declined opponent may requeue");
        act(b, "search");
        DuelLobby.poll(server, server.overworld().getGameTime());
        act(a, "consent");
        act(a, "accept");
        suite.check(!DuelLobby.tryStart(server, null), "one confirmation cannot start a random pair");
        act(b, "accept");
        suite.check(!DuelLobby.tryStart(server, new DuelLobby.Priority(3, Long.MAX_VALUE, 0)),
                "three ready humans outrank a pair");
        act(b, "cancel");
        suite.check(state(a).status().equals("searching") && !DuelLobby.reserved(b.getUUID()),
                "a partner dropping a confirmed pair leaves the other ticket in line");
        act(b, "search");
        DuelLobby.poll(server, server.overworld().getGameTime());
        act(a, "accept");
        act(b, "accept");
        suite.check(DuelLobby.tryStart(server, new DuelLobby.Priority(1, 0, 0)) && Duels.active()
                && !Duels.open(), "human pair outranks one human and one consent stays private");
        act(c, "watch");
        suite.check(!Duels.spectator(c.getUUID()) && !MatchSpectators.watching(c), "private camera denied");
        var privateInfo = watchInfo(c);
        suite.check(privateInfo.seconds() < 0 && privateInfo.roles().isEmpty(),
                "private 1v1 stays hidden in watch screen");
        lobbyAction(c, "spectate");
        suite.check(!Duels.spectator(c.getUUID()) && !MatchSpectators.watching(c),
                "watch screen cannot bypass private 1v1 consent");
        Duels.abort(server);
        suite.check(!Duels.active() && GameManager.get().getPhase() == GameManager.Phase.WAITING,
                "aborting releases the match slot");
    }

    private void publicMirror(ServerPlayer a, ServerPlayer b, ServerPlayer c) {
        act(a, "consent");
        act(b, "consent");
        act(a, "invite:" + b.getGameProfile().name());
        act(b, "accept");
        QueueLobby.tick(server);
        suite.check(Duels.open() && Duels.participant(a.getUUID()) && Duels.participant(b.getUUID()),
                "named challenge enters through the queue");
        var pickWatch = watchInfo(c);
        suite.check(pickWatch.seconds() >= 0 && pickWatch.roles().isEmpty(),
                "open 1v1 appears in watch screen without leaking pick-stage heroes");
        suite.check(watchInfo(a).seconds() < 0, "1v1 participant cannot observe own match");
        views.remove(c.getUUID());
        lobbyAction(c, "spectate");
        suite.check(Duels.spectator(c.getUUID()) && MatchSpectators.watching(c) && c.isSpectator()
                && "watching".equals(QueueLobby.snapshot(c).reason())
                && views.get(c.getUUID()) != null && views.get(c.getUUID()).spectating(),
                "watch screen enters open PvP 1v1 spectating");
        lobbyAction(c, "stop_spectating");
        suite.check(!Duels.spectator(c.getUUID()) && !MatchSpectators.watching(c) && !c.isSpectator(),
                "stop_spectating exits 1v1 spectator mode cleanly");
        var watched = act(c, "watch");
        suite.check(watched.spectating() && MatchSpectators.watching(c) && c.isSpectator()
                && c.position().distanceToSqr(DuelArena.stands()) < .001, "both consent to a bounded third viewer");
        act(a, "pick:chixiao");
        act(a, "lock");
        var opponent = state(b);
        var audience = state(c);
        suite.check(opponent.phase().equals("PICK") && opponent.rival().hero().isEmpty()
                && opponent.rival().ready() && audience.self().hero().isEmpty() && audience.rival().hero().isEmpty()
                && audience.build().isEmpty(), "locked pick hidden from opponent and audience");
        act(b, "pick:chixiao");
        act(b, "lock");
        Duels.tick(server);
        var open = state(b);
        var gallery = state(c);
        suite.check(open.phase().equals("PREPARE") && open.self().hero().equals("chixiao")
                && open.self().hero().equals(open.rival().hero()) && !open.self().id().equals(open.rival().id()),
                "same role revealed independently for two distinct seats");
        suite.check(!open.build().isEmpty() && gallery.build().isEmpty() && !gallery.self().visible()
                && !gallery.rival().visible() && gallery.self().hp() == 0 && gallery.rival().resource() == 0,
                "spectator receives neither build nor hidden stats");
        act(a, "ready");
        act(b, "ready");
        for (int i = 0; i < 61; i++) Duels.tick(server);
        suite.check(Duels.fighting(), "both seats entered combat");
        var center = DuelArena.center();
        a.teleportTo(center.x - 3, center.y, center.z);
        b.teleportTo(center.x + 3, center.y, center.z);
        suite.check(VisionSystem.canSee(c, a) && VisionSystem.canSee(c, b), "shared open sight");
        c.setCamera(a);
        suite.check(c.getCamera() == c, "vanilla interaction cannot select a seat implicitly");
        act(c, "camera:left");
        suite.check(c.getCamera() == a, "authorized follow works in open sight");
        a.teleportTo(center.x, center.y, center.z + 17);
        b.teleportTo(center.x + 5, center.y, center.z + 17);
        suite.check(!VisionSystem.canSee(b, a) && !VisionSystem.canSee(c, a)
                && !state(c).self().visible(), "hidden body cannot be observed from stands");
        Duels.tick(server);
        suite.check(c.getCamera() == c && c.position().distanceToSqr(DuelArena.stands()) < .001,
                "losing sight detaches the camera and restores the stand");
        act(c, "camera:left");
        c.setCamera(a);
        c.connection.handleTeleportToEntityPacket(new ServerboundTeleportToEntityPacket(a.getUUID()));
        suite.check(c.getCamera() == c && c.position().distanceToSqr(DuelArena.stands()) < .001,
                "follow, interaction and vanilla spectator teleport cannot bypass brush");
        act(c, "leave");
        suite.check(!Duels.spectator(c.getUUID()) && !MatchSpectators.watching(c) && !c.isSpectator(),
                "spectator exit restores the original mode");
        var liveWatch = watchInfo(c);
        suite.check(liveWatch.seconds() >= 0 && liveWatch.roles().equals(java.util.List.of("chixiao", "chixiao")),
                "watch screen lists revealed PvP 1v1 heroes during live fight");
        completed = Duels.matchId();
        VisionSystem.revealCombatant(a, 200);
        DuelCombat.died(b, a);
        Duels.tick(server);
        for (int i = 0; i < 60; i++) Duels.tick(server);
        suite.check(!VisionSystem.revealed(a), "a fresh round clears previous reveals");
        act(b, "arm");
        act(b, "surrender");
        suite.check(!Duels.active(), "post-round surrender completes one series");
        suite.check(act(a, "rematch").status().equals("inviting"), "rematch sends a fresh invitation");
        act(b, "rematch");
        suite.check(DuelLobby.tryStart(server, null) && !Duels.open(), "rematch cannot inherit spectator consent");
        VisionSystem.revealCombatant(a, 3);
        VisionSystem.revealCombatant(c, 3);
        suite.check(Duels.disconnect(b) && Duels.paused(), "rematch disconnect starts a local pause");
        for (int i = 0; i < 4; i++) {
            suite.clock(server.overworld().getGameTime() + 1);
            DuelClock.startTick(server);
            VisionSystem.tick(server.overworld());
        }
        suite.check(VisionSystem.revealed(a) && !VisionSystem.revealed(c),
                "only duel bodies retain combat reveal while paused");
        Duels.abort(server);
        DuelLobby.clear();
    }

    private void aiWatch(ServerPlayer a, ServerPlayer c) {
        act(a, "ai:hanze:1:100:100");
        QueueLobby.tick(server);
        suite.check(Duels.active() && !Duels.open(), "AI 1v1 without consent stays private");
        var privateAi = watchInfo(c);
        suite.check(privateAi.seconds() < 0 && privateAi.roles().isEmpty(),
                "private AI 1v1 stays hidden in watch screen");
        lobbyAction(c, "spectate");
        suite.check(!Duels.spectator(c.getUUID()) && !MatchSpectators.watching(c),
                "private AI 1v1 denies watch screen entry");
        Duels.abort(server);
        var afterPrivate = watchInfo(c);
        suite.check(afterPrivate.seconds() < 0 && afterPrivate.roles().isEmpty(),
                "watch screen returns to empty state after AI duel ends");

        act(a, "consent");
        act(a, "ai:hanze:1:100:100");
        QueueLobby.tick(server);
        suite.check(Duels.active() && Duels.open(), "consented AI 1v1 is open to spectators");
        var aiPick = watchInfo(c);
        suite.check(aiPick.seconds() >= 0 && aiPick.roles().isEmpty(),
                "open AI 1v1 appears during pick without leaking hidden choices");
        act(a, "pick:chixiao");
        act(a, "lock");
        Duels.tick(server);
        var aiOpen = watchInfo(c);
        suite.check(aiOpen.seconds() >= 0 && aiOpen.roles().equals(java.util.List.of("chixiao", "hanze")),
                "open AI 1v1 shows revealed player and AI heroes in watch screen");
        views.remove(c.getUUID());
        lobbyAction(c, "spectate");
        suite.check(Duels.spectator(c.getUUID()) && MatchSpectators.watching(c) && c.isSpectator()
                && "watching".equals(QueueLobby.snapshot(c).reason())
                && views.get(c.getUUID()) != null && views.get(c.getUUID()).spectating()
                && views.get(c.getUUID()).ai(),
                "watch screen enters open AI 1v1 spectating");
        lobbyAction(c, "stop_spectating");
        suite.check(!Duels.spectator(c.getUUID()) && !MatchSpectators.watching(c) && !c.isSpectator(),
                "stop_spectating exits AI 1v1 spectator mode cleanly");
        Duels.abort(server);
        emptyWatch(c);
    }
}
