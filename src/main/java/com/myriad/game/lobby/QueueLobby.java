package com.myriad.game.lobby;

import com.myriad.game.EarlyRemake;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.duel.DuelLobby;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.training.TrainingGround;
import com.myriad.integration.RealmSession;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import com.myriad.network.payload.PartyStatePayload;
import net.minecraft.network.chat.Component;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Shared lobby navigation, party and draft views. MatchRooms owns all admission. */
public final class QueueLobby {
    private static final int MAP_POLL_TICKS=100;
    private static final Map<UUID, Long> actionTokens = new HashMap<>();
    private static final Map<UUID, LobbyNetworking.Snapshot> lastSent = new HashMap<>();
    private static final Map<UUID, PartyStatePayload> lastParty = new HashMap<>();
    private static MatchArena.Mode selected;
    private static boolean ready;
    private static List<MatchArena.ConfigStamp> mapStamp = List.of();
    private static long lastMapPoll;
    private static boolean lobbyChanged;
    private static GameManager.Phase publishedPhase;
    private static long publishedTurn;
    private static long publishedPreparation;
    private static long publishedSecond = -1;
    private static long seatsToken;
    private static List<LobbyNetworking.Seat> draftSeats = List.of();
    private static long nextToken;

    private QueueLobby() {}

    public record HologramStatus(
            boolean modEnabled,
            MatchArena.Mode arena,
            int count,
            int capacity,
            int voteSeconds,
            GameManager.Phase phase,
            boolean ready) {}

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(QueueLobby::tick);
        ServerPlayerEvents.JOIN.register(QueueLobby::sync);
        ServerPlayerEvents.LEAVE.register(QueueLobby::onDisconnect);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
    }

    private static void clear() {
        MatchRooms.clear();
        actionTokens.clear();
        lastSent.clear();
        lastParty.clear();
        PartyLobby.clear();
        DuelLobby.clear();
        selected = null;
        ready = false;
        mapStamp = List.of();
        draftSeats = List.of();
        publishedPhase = null;
        publishedSecond = -1;
        lobbyChanged = true;
    }

    /** Explicit administrative reset invalidates all outstanding menu actions before returning. */
    public static void reset(MinecraftServer server) {
        clear();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) sync(player);
    }

    static void invalidateAction(UUID id) { actionTokens.remove(id); }

    public static void removeMember(UUID id) {
        if (id == null) return;
        DuelLobby.remove(id);
        PartyLobby.leave(id);
        actionTokens.remove(id);
        lastSent.remove(id);
        lastParty.remove(id);
        MatchRooms.exit(id);
    }

    public static void clearClient(ServerPlayer player) {
        if (player == null) return;
        UUID id = player.getUUID();
        actionTokens.remove(id);
        lastSent.remove(id);
        lastParty.remove(id);
        Packets.sendToPlayer(player, new LobbyNetworking.Snapshot(
                "", "", 0, 0, 0, 0, -1, "realm_clear",
                false, false, false, 0, 0, "", false, false, 0,
                List.of(), "", -1, -1, -1, -1, "", false, false, false));
    }
    private static void onDisconnect(ServerPlayer player) {
        UUID id = player.getUUID();
        DuelLobby.remove(id);
        PartyLobby.leave(id);
        actionTokens.remove(id);
        lastSent.remove(id);
        lastParty.remove(id);
        MatchRooms.disconnect(player);
        if (GameManager.get()!=null) GameManager.get().pickDisconnect(id);
    }

    private static void selectMode(MatchArena.Mode mode) {
        if (selected!=mode) { actionTokens.clear(); selected=mode; lobbyChanged=true; }
    }

    /** The selector has just validated this exact map. */
    public static void arenaSelected(MinecraftServer server) {
        selectMode(MatchArena.active());
        recordReadiness(server, selected != MatchArena.Mode.RIFT || MatchArena.refreshReadiness(server));
    }

    private static void ensureMode(MinecraftServer server) {
        if (selected == MatchArena.active()) return;
        selectMode(MatchArena.active());
        validateArena(server);
    }

    private static boolean validateArena(MinecraftServer server) {
        boolean available = MatchArena.refreshReadiness(server);
        recordReadiness(server, available);
        return available;
    }

    private static void recordReadiness(MinecraftServer server, boolean available) {
        mapStamp = MatchArena.configurationStamp(server);
        lastMapPoll = server.overworld().getGameTime();
        if (ready != available) {
            ready = available;
            lobbyChanged=true;
        }
    }

    private static void checkMapChanges(MinecraftServer server, long now) {
        if (selected == MatchArena.Mode.RIFT) {
            boolean available = MatchArena.refreshReadiness(server);
            if (available != ready) recordReadiness(server,available);
            return;
        }
        if (!MatchRooms.waiting()) return;
        if (now >= lastMapPoll && now - lastMapPoll < MAP_POLL_TICKS) return;
        lastMapPoll = now;
        if (!mapStamp.equals(MatchArena.configurationStamp(server))) validateArena(server);
    }

    public static void tick(MinecraftServer server) {
        if (com.myriad.game.intro.Trial.active(server)) return;
        if (!ModState.isEnabled()) {
            if (selected != null) reset(server);
            return;
        }
        ensureMode(server);
        long now = server.overworld().getGameTime();
        GameManager manager = GameManager.get();
        if (manager == null) return;
        PartyLobby.expire(now);
        MatchRooms.tick(server,now);
        if (manager.getPhase()==GameManager.Phase.WAITING) checkMapChanges(server,now);

        var phase = manager.getPhase();
        long turn = manager.queuePickToken();
        long preparation = manager.queuePreparationDeadline();
        long second = now / 20;
        boolean clockChanged = second != publishedSecond;
        boolean draftChanged = turn != publishedTurn || preparation != publishedPreparation;
        if (lobbyChanged || phase != publishedPhase) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!RealmSession.isManaged() || RealmSession.isMember(player.getUUID())) {
                    sendChanged(player);

                }
            }
        } else {
            if (clockChanged) {
                for(UUID id:PartyLobby.recipients()) {
                    var recipient=server.getPlayerList().getPlayer(id);
                    if(recipient!=null && ModState.isActiveFor(recipient)) syncParty(recipient,false);
                }
            }
            if (clockChanged && manager.remakeView().active()) {
                for (UUID id : manager.queuePickOrder()) sendOnline(server, id);
            }
            if ((clockChanged || draftChanged) && phase == GameManager.Phase.PICKING && manager.isQueuedMatch()) {
                for (var seat : draftSeats(manager)) sendOnline(server, seat.id());
            }
        }
        lobbyChanged = false;
        publishedPhase = phase;
        publishedTurn = turn;
        publishedPreparation = preparation;
        publishedSecond = second;
        LobbyEntities.refreshHologram(server);
    }

    public static void remakeChanged() {
        lobbyChanged = true;
    }

    public static void notifyLobbyChanged() {
        lobbyChanged = true;
    }

    public static boolean isArenaReadyCached() {
        return ready;
    }

    private static void sendOnline(MinecraftServer server, UUID id) {
        if (RealmSession.isManaged() && !RealmSession.isMember(id)) return;
        ServerPlayer player = server.getPlayerList().getPlayer(id);
        if (player != null) sendChanged(player);
    }

    private static void sendChanged(ServerPlayer player) {
        var state = snapshot(player);
        if (!state.equals(lastSent.get(player.getUUID()))) send(player, state);
        else syncParty(player, false);
    }

    public static void handle(ServerPlayer player, LobbyNetworking.Action request) {
        if (com.myriad.game.intro.Trial.owns(player)) return;
        if ("refresh".equals(request.action())) {
            sync(player);
            return;
        }
        MinecraftServer server = player.level().getServer();
        if (!ModState.isActiveFor(player) || GameManager.get() == null) {
            sync(player);
            return;
        }
        ensureMode(server);
        GameManager manager = GameManager.get();
        long now = server.overworld().getGameTime();
        if (com.myriad.game.duel.Duels.spectator(player.getUUID())
                && !"exit_realm".equals(request.action()) && !"stop_spectating".equals(request.action())) return;
        if ("dummy_count".equals(request.action())) {
            if (!manager.isParticipant(player.getUUID())) {
                int count = com.myriad.game.arena.JiarenManager.ownedHere(player);
                Packets.sendToPlayer(player, new com.myriad.network.NetworkSetup.DummyReply(request.token(), false, true, count));
            }
            return;
        }
        if ("practice_stats".equals(request.action())) {
            com.myriad.game.training.PracticeStats.handle(player,request.value(),request.token());
            return;
        }
        if ("party_people".equals(request.action())) {
            if (!manager.isParticipant(player.getUUID())) {
                int page;
                try { page=Integer.parseInt(request.value()); }
                catch (NumberFormatException badPage) { return; }
                if(page>=0 && page<=server.getPlayerList().getMaxPlayers())
                    Packets.sendToPlayer(player,PartyLobby.page(player,request.token(),page));
            }
            return;
        }
        if ("watch_info".equals(request.action())) {
            boolean permitted = MatchSpectators.canObserve(player);
            boolean duel = com.myriad.game.duel.Duels.active();
            var roles = !permitted ? List.<String>of()
                    : duel ? com.myriad.game.duel.Duels.publicRoles()
                    : manager.queuePickOrder().stream().limit(10)
                            .map(manager::queuePickedRole).filter(id -> id != null && !id.isBlank()).toList();
            long ticks = !permitted ? -1
                    : duel ? com.myriad.game.duel.Duels.elapsedTicks() : manager.getMatchElapsedTicks(now);
            Packets.sendToPlayer(player, new LobbyNetworking.WatchInfo(request.token(),
                    ticks < 0 ? -1 : (int)(ticks / 20), roles));
            return;
        }
        var before = snapshot(player);
        switch (request.action()) {
            case "party_invite", "party_accept", "party_decline", "party_leave",
                    "party_kick", "party_promote", "party_disband", "party_chat", "showcase" -> {
                boolean invitation = request.action().equals("party_accept") || request.action().equals("party_decline");
                if (!before.participant() && (invitation || request.token() == before.queueToken())
                        && !PartyLobby.handle(player, request, now))
                    player.sendSystemMessage(Component.translatable("archive.myriad.denied"));
            }
            case "exit_realm" -> {
                if (RealmSession.isManaged() && RealmSession.isMember(player.getUUID())) {
                    RealmSession.exitPlayer(player);
                    return;
                }
            }
            case "pass", "preselect", "lock", "show_pick" -> {
                if (before.queuedMatch() && before.participant() && request.token() == before.pickToken()
                        && manager.getPhase() == GameManager.Phase.PICKING) {
                    if ("pass".equals(request.action())) manager.pass(player);
                    else if ("preselect".equals(request.action())) manager.queuePreselect(player, request.value());
                    else if ("show_pick".equals(request.action())) manager.queueShowPick(player, request.value());
                    else manager.queueLock(player, request.value());
                }
            }
            case "coop_end" -> {
                if (before.participant() && request.token() == before.queueToken()) {
                    manager.requestCoopEnd(player);
                }
            }
            case "remake" -> manager.requestRemake(player, request.value(), request.token());
            case "train", "practice", "return", "spectate", "stop_spectating" -> {
                if (before.participant() || request.token() != before.queueToken()) break;
                switch (request.action()) {
                    case "spectate" -> {
                        if (MatchSpectators.enter(player)) actionTokens.remove(player.getUUID());
                    }
                    case "stop_spectating" -> {
                        if (!com.myriad.game.duel.Duels.leaveSpectator(player)) MatchSpectators.leave(player);
                        actionTokens.remove(player.getUUID());
                    }
                    case "train" -> {
                        var intent=com.myriad.character.CharacterType.byId(request.value());
                        if(!request.value().isEmpty()&&intent==null)break;
                        if(!before.training()){
                            if(!TrainingGround.enter(player))break;
                            actionTokens.remove(player.getUUID());
                        }
                        if(!request.value().isEmpty()&&TrainingGround.isTraining(player))
                            com.myriad.character.CharacterActions.chooseCharacter(player,intent);
                    }
                    case "practice" -> {
                        if(before.training()){
                            boolean ok=com.myriad.game.training.PracticeLab.action(player,request.value());
                            player.sendSystemMessage(Component.translatable(ok?"myriad.lab.applied":"myriad.lab.rejected"));
                        }
                    }
                    case "return" -> {
                        if (before.training()) TrainingGround.leave(player);
                        else LobbySystem.teleportToLobby(player);
                        actionTokens.remove(player.getUUID());
                    }
                }
            }
            default -> { }
        }
        // Publish the authoritative state before processing subsequent client intents.
        var previousDelivery = lastSent.get(player.getUUID());
        tick(server);
        if (previousDelivery == lastSent.get(player.getUUID())) sync(player);
    }

    private static int secondsRemaining(long deadline, long now) {
        return deadline < 0 ? -1 : (int) Math.max(0, (deadline - now + 19) / 20);
    }

    public static HologramStatus hologramStatus(MinecraftServer server) {
        boolean enabled = ModState.isEnabled();
        if (enabled && server != null) ensureMode(server);
        MatchArena.Mode active = MatchArena.active();
        GameManager manager=GameManager.get();
        var phase=manager==null?GameManager.Phase.WAITING:manager.getPhase();
        return new HologramStatus(enabled,active,MatchRooms.occupied(),MatchRooms.capacity(),-1,phase,!enabled || ready);
    }

    public static LobbyNetworking.Snapshot snapshot(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        boolean enabled = ModState.isActiveFor(player);
        if (enabled) ensureMode(server);
        MatchArena.Mode active = MatchArena.active();
        UUID id = player.getUUID();
        long now = server.overworld().getGameTime();
        GameManager manager = GameManager.get();
        boolean occupied = manager == null || manager.getPhase() != GameManager.Phase.WAITING;
        boolean participant = manager != null && manager.isParticipant(id) && occupied;
        String reason;
        if (!enabled) reason = "disabled";
        else if (participant) reason = "participant";
        else if (MatchSpectators.watching(player)) reason = "watching";
        else if (!ready) reason="unready";
        else if (occupied) reason="occupied";
        else reason="";
        boolean queuedMatch = participant && manager.isQueuedMatch();
        String preselected = queuedMatch ? manager.queuePreselected(id) : "";
        boolean draft = queuedMatch && manager.getPhase() == GameManager.Phase.PICKING;
        List<LobbyNetworking.Seat> seats = draft ? draftSeatsForViewer(manager, id)
                : "watching".equals(reason) ? spectatorSkins(player, manager) : List.of();
        UUID picker = draft ? manager.queueCurrentPicker() : null;
        var remake = queuedMatch ? manager.remakeView() : EarlyRemake.View.NONE;
        boolean canRemake = remake.side() != null && remake.side() == manager.queueFaction(id) && !com.myriad.game.ai.MatchControl.absent(id);
        return new LobbyNetworking.Snapshot(active.id,"",MatchRooms.occupied(),6,0,0,-1,
                reason,false,participant,TrainingGround.isTraining(player),
                actionTokens.computeIfAbsent(id, key -> ++nextToken), queuedMatch ? manager.queuePickToken() : 0,
                preselected == null ? "" : preselected, queuedMatch, TrainingGround.isSparring(player),
                0, seats, picker == null ? "" : picker.toString(),
                draft ? secondsRemaining(manager.queueDeadline(), now) : -1,
                draft ? secondsRemaining(manager.queuePreparationDeadline(), now) : -1,
                Math.min(20, secondsRemaining(remake.readyAt(), now)), secondsRemaining(remake.offerUntil(), now),
                canRemake ? remake.offerId() : "", RealmSession.isManaged() && RealmSession.isMember(id),
                MatchArena.cloudforge(),false);
    }

    private static List<LobbyNetworking.Seat> spectatorSkins(ServerPlayer viewer, GameManager manager) {
        if (manager == null || manager.getPhase() != GameManager.Phase.PLAYING || !manager.isAiMatch()
                || !viewer.isSpectator() || TrainingGround.isTraining(viewer)
                || !MatchArena.isArenaLevel(viewer.level())) return List.of();
        var appearances = new ArrayList<LobbyNetworking.Seat>();
        for (var ai : AiMatchRuntime.aiPlayers()) {
            if (ai.level() != viewer.level() || ai.isRemoved() || ai.hasDisconnected()
                    || !AiMatchRuntime.isRegisteredAiForCurrentMatch(ai) || !manager.isParticipant(ai.getUUID())) continue;
            var seat = AiMatchRuntime.seat(ai.getUUID());
            if (seat != null && seat.isAi() && !seat.lockedCharacterId().isBlank())
                appearances.add(new LobbyNetworking.Seat(ai.getUUID(), "", "", seat.lockedCharacterId(), "", true, ""));
        }
        return List.copyOf(appearances);
    }

    private static List<LobbyNetworking.Seat> draftSeatsForViewer(GameManager manager, UUID viewerId) {
        return manager.queuePickOrder().stream().map(seatId -> {
            Faction faction = manager.queueFaction(seatId);
            var seatInfo = com.myriad.game.ai.AiMatchRuntime.seat(seatId);
            boolean isAi = seatInfo != null && seatInfo.isAi();
            String aiTag="";
            if (isAi) {
                var a=seatInfo.statAssist();
                aiTag=seatInfo.difficulty().id()+(a.isDefault()?"":" "+a.damagePercent()+"/"+a.tankinessPercent()+"/"+
                        a.incomePercent()+"/"+a.xpPercent()+"%");
            }
            String shown = manager.queueShownPickForViewer(seatId, viewerId);
            return new LobbyNetworking.Seat(seatId, manager.queueName(seatId),
                    faction == null ? "" : faction.getName(), manager.queuePickedRole(seatId),
                    shown, isAi, aiTag);
        }).toList();
    }

    private static List<LobbyNetworking.Seat> draftSeats(GameManager manager) {
        long token = manager.queuePickToken();
        if (draftSeats.isEmpty() || token != seatsToken) {
            draftSeats = manager.queuePickOrder().stream().map(seat -> {
                Faction faction = manager.queueFaction(seat);
                return new LobbyNetworking.Seat(seat, manager.queueName(seat),
                        faction == null ? "" : faction.getName(), manager.queuePickedRole(seat));
            }).toList();
            seatsToken = token;
        }
        return draftSeats;
    }

    public static void sync(ServerPlayer player) {
        if (player == null) return;
        MinecraftServer server = player.level().getServer();
        if (RealmSession.isRealmHost(server) && (!ModState.isEnabled() || !RealmSession.isMember(player.getUUID()))) {
            clearClient(player);
            return;
        }
        send(player, snapshot(player));
        MatchRooms.sync(player);
    }

    public static PartyStatePayload partyState(ServerPlayer player) {
        var server = player.level().getServer();
        if (!ModState.isActiveFor(player) || selected == null) return PartyStatePayload.EMPTY;
        UUID id = player.getUUID();
        if (!PartyLobby.grouped(id) && PartyLobby.invitation(id)==0) return PartyStatePayload.EMPTY;
        return new PartyStatePayload(PartyLobby.view(server,id),PartyLobby.inviter(server,id),PartyLobby.invitation(id),
                0,-1,0,false,false,PartyLobby.inviterId(id),PartyLobby.remaining(id,server.overworld().getGameTime()),
                PartyLobby.inviteSize(id),0,0,"");
    }

    private static void syncParty(ServerPlayer player, boolean force) {
        var state = partyState(player);
        if (!state.equals(lastParty.put(player.getUUID(), state)) || force)
            Packets.sendToPlayer(player, state);
    }

    private static void send(ServerPlayer player, LobbyNetworking.Snapshot state) {
        lastSent.put(player.getUUID(), state);
        Packets.sendToPlayer(player, state);
        syncParty(player, false);
    }
}
