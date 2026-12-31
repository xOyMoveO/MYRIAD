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

/** Server-thread queue. A player keeps their original ticket when the host switches arenas. */
public final class QueueLobby {
    private static final int PROPOSAL_TICKS = 15 * 20;
    private static final int MAP_POLL_TICKS = 5 * 20;
    private static final EnumMap<MatchArena.Mode, Line> lines = new EnumMap<>(MatchArena.Mode.class);
    private static final Map<UUID, Ticket> lockedTickets = new HashMap<>();
    private static final Map<UUID, Long> actionTokens = new HashMap<>();
    private static final Map<UUID, LobbyNetworking.Snapshot> lastSent = new HashMap<>();
    private record Ended(long token, String reason) {}
    private static final Map<UUID, Ended> ended = new HashMap<>();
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

    private record Ticket(UUID player, MatchArena.Mode arena, long joinedAt, long sequence) {}

    private static final class Line {
        final Map<UUID, Ticket> players = new LinkedHashMap<>();
        long proposalToken;
        long sequence;
        long deadline = -1;
        long failedStartToken = -1;
        long checkedRoster = -1;
        MatchOffer offer;
        boolean waitingForFit;
        Map<UUID, Integer> positions;

        int position(UUID id) {
            if (positions == null) {
                positions = new HashMap<>();
                for (UUID player : players.keySet()) positions.put(player, positions.size() + 1);
            }
            return positions.getOrDefault(id, 0);
        }

        void invalidateProposal() {
            deadline = -1;
            proposalToken = ++nextToken;
            sequence = DuelLobby.sequence();
            positions = null;
            waitingForFit = false;
            if (offer != null && !players.keySet().containsAll(offer.roster)) offer = null;
            lobbyChanged = true;
        }
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(QueueLobby::tick);
        ServerPlayerEvents.JOIN.register(QueueLobby::sync);
        ServerPlayerEvents.LEAVE.register(QueueLobby::onDisconnect);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
    }

    private static void clear() {
        lines.clear();
        actionTokens.clear();
        lastSent.clear();
        lastParty.clear();
        ended.clear();
        PartyLobby.clear();
        DuelLobby.clear();
        lockedTickets.clear();
        selected = null;
        ready = false;
        mapStamp = List.of();
        draftSeats = List.of();
        publishedPhase = null;
        publishedSecond = -1;
        lobbyChanged = true;
        AiLobbyManager.clear();
    }

    /** Explicit administrative reset invalidates all outstanding menu actions before returning. */
    public static void reset(MinecraftServer server) {
        clear();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) sync(player);
    }

    private static Line line(MatchArena.Mode arena) {
        return lines.computeIfAbsent(arena, key -> new Line());
    }

    public static boolean queued(UUID id) { return ticket(id) != null; }
    static void invalidateAction(UUID id) { actionTokens.remove(id); }

    private static Ticket ticket(UUID player) {
        for (Line queue : lines.values()) {
            Ticket ticket = queue.players.get(player);
            if (ticket != null) return ticket;
        }
        return null;
    }

    public static void removeMember(UUID id) {
        if (id == null) return;
        DuelLobby.remove(id);
        leave(id);
        PartyLobby.leave(id);
        actionTokens.remove(id);
        lastSent.remove(id);
        lastParty.remove(id);
        ended.remove(id);
        AiLobbyManager.removeMember(null, id);
    }

    public static void clearClient(ServerPlayer player) {
        if (player == null) return;
        UUID id = player.getUUID();
        actionTokens.remove(id);
        lastSent.remove(id);
        lastParty.remove(id);
        ended.remove(id);
        Packets.sendToPlayer(player, new LobbyNetworking.Snapshot(
                "", "", 0, 0, 0, 0, -1, "realm_clear",
                false, false, false, 0, 0, "", false, false, 0,
                List.of(), "", -1, -1, -1, -1, "", false, false, false));
        AiLobbyManager.clearClient(player);
    }
    private static void onDisconnect(ServerPlayer player) {
        UUID id = player.getUUID();
        DuelLobby.remove(id);
        leave(id);
        PartyLobby.leave(id);
        actionTokens.remove(id);
        lastSent.remove(id);
        lastParty.remove(id);
        ended.remove(id);
        AiLobbyManager.onDisconnect(player.level().getServer(), id);
    }

    private static void interrupted(MatchOffer offer, UUID leaving, String reason) {
        if (offer == null || leaving != null && !offer.roster.contains(leaving)) return;
        for (var member : offer.roster) ended.put(member, new Ended(offer.token, reason));
    }

    private static void leave(UUID id) {
        Ticket previous = ticket(id);
        if (previous == null) return;
        Line queue = line(previous.arena);
        if (queue.offer != null && queue.offer.roster.contains(id) && !ended.containsKey(id))
            interrupted(queue.offer, id, "changed");
        queue.players.remove(id);
        queue.invalidateProposal();
        actionTokens.remove(id);
    }

    private static void selectMode(MatchArena.Mode mode) {
        if (selected == mode) return;
        for (Line queue : lines.values()) {
            queue.offer = null;
            queue.invalidateProposal();
        }
        // A map change invalidates old join buttons; an existing ticket still authorizes leaving.
        actionTokens.keySet().removeIf(id -> ticket(id) == null);
        selected = mode;
        lobbyChanged = true;
    }

    /** The selector has just validated this exact map. */
    public static void arenaSelected(MinecraftServer server) {
        selectMode(MatchArena.active());
        recordReadiness(server, selected != MatchArena.Mode.RIFT || MatchArena.refreshReadiness(server));
        AiLobbyManager.onArenaModeOrReadinessChanged(server);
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
            line(selected).offer = null;
            line(selected).invalidateProposal();
        }
    }

    private static void checkMapChanges(MinecraftServer server, long now) {
        if (selected == MatchArena.Mode.RIFT) {
            boolean available = MatchArena.refreshReadiness(server);
            if (available != ready) recordReadiness(server,available);
            return;
        }
        if (line(selected).players.isEmpty()) return;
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
        DuelLobby.poll(server, now);
        if (manager.getPhase() == GameManager.Phase.WAITING) {
            checkMapChanges(server, now);
            AiLobbyManager.tick(server, ready);
            var team = candidates(server, now);
            var ai = AiLobbyManager.priority(now);
            var line = line(selected);
            var humans = team.isEmpty() ? null : new DuelLobby.Priority(team.size(),
                    line.offer != null ? line.offer.confirmedAt : line.deadline, line.sequence);
            boolean preferTeam = humans != null && (ai == null || humans.compareTo(ai) <= 0);
            if (!DuelLobby.tryStart(server, preferTeam ? humans : ai)) {
                if (preferTeam) startTeam(server, manager, team);
                else if (ai != null) AiLobbyManager.tryLockInvite(server);
            }
        } else {
            var queue = line(selected);
            if (queue.offer != null && !queue.offer.complete() && now >= queue.offer.deadline) {
                var expired = queue.offer;
                interrupted(expired, null, "timeout");
                for (var id : expired.roster) if (!expired.accepted(id)) withdraw(id);
            }
        }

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
                    AiLobbyManager.sendChanged(player);
                }
            }
        } else {
            if (clockChanged) {
                for (Line queue : lines.values()) {
                    for (UUID id : queue.players.keySet()) sendOnline(server, id);
                }
                for(UUID id:PartyLobby.recipients()) {
                    var recipient=server.getPlayerList().getPlayer(id);
                    if(recipient!=null && ModState.isActiveFor(recipient)) syncParty(recipient,false);
                }
                if (AiLobbyManager.isInviteActive()) {
                    AiLobbyManager.broadcastSnapshots(server);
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

    public static int pureQueueCount(MatchArena.Mode mode) {
        Line q = lines.get(mode);
        return q == null ? 0 : q.players.size();
    }

    public static java.util.Set<UUID> pureQueueMembers(MatchArena.Mode mode) {
        Line q = lines.get(mode);
        return q == null ? java.util.Set.of() : java.util.Set.copyOf(q.players.keySet());
    }

    public static boolean isProposalActive(MatchArena.Mode mode) {
        Line q = lines.get(mode);
        return q != null && q.deadline >= 0;
    }

    /** Removes only the matched humans after an AI-fill match locks atomically; preserves external FIFO order. */
    public static void removeMatchedHumans(java.util.Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) return;
        for (UUID id : ids) {
            Ticket prev = ticket(id);
            if (prev != null) {
                Line q = line(prev.arena);
                q.players.remove(id);
                q.invalidateProposal();
            }
            actionTokens.remove(id);
        }
        lobbyChanged = true;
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

    private static List<Ticket> candidates(MinecraftServer server, long now) {
        Line queue = line(selected);
        int capacity = selected.teamSize * 2;
        boolean full = queue.players.size() >= capacity;
        if (!ready || queue.failedStartToken == queue.proposalToken
                || (!full && (queue.deadline < 0 || now < queue.deadline))) return List.of();
        List<Ticket> candidates;
        if (full) {
            if (queue.offer == null && queue.checkedRoster != queue.proposalToken) {
                queue.checkedRoster = queue.proposalToken;
                var ids = PartyLobby.matching(queue.players.keySet().stream().limit(capacity).toList(), selected.teamSize);
                queue.waitingForFit = ids.isEmpty();
                if (!ids.isEmpty()) {
                    ids.forEach(ended::remove);
                    queue.offer = new MatchOffer(++nextToken, now, ids);
                }
                lobbyChanged = true;
            }
            var offer = queue.offer;
            if (offer == null) return List.of();
            if (!offer.complete() && now >= offer.deadline) {
                interrupted(offer, null, "timeout");
                for (var id : offer.roster) {
                    if (!offer.accepted(id)) withdraw(id);
                }
                return List.of();
            }
            if (!offer.complete()) return List.of();
            candidates = queue.players.values().stream().filter(t -> offer.roster.contains(t.player)).toList();
        } else {
            candidates = List.copyOf(queue.players.values());
        }
        return candidates;
    }

    private static void startTeam(MinecraftServer server, GameManager manager, List<Ticket> candidates) {
        Line queue = line(selected);
        queue.offer = null;
        List<ServerPlayer> roster = new ArrayList<>(candidates.size());
        for (Ticket candidate : candidates) {
            ServerPlayer player = server.getPlayerList().getPlayer(candidate.player);
            if (player == null) {
                withdraw(candidate.player);
                return;
            }
            roster.add(player);
        }
        // GameManager validates the active arena again immediately before locking this roster.
        if (!manager.startQueuedMatch(server, roster)) {
            if (!validateArena(server)) return;
            // A rejected full roster must not retry and notify the same players every tick.
            queue.invalidateProposal();
            queue.failedStartToken = queue.proposalToken;
            return;
        }
        if (candidates.stream().anyMatch(c -> AiLobbyManager.isInActiveInvite(c.player)))
            AiLobbyManager.cancelOverlappingInvite(server);
        lockedTickets.clear();
        for (Ticket candidate : candidates) {
            PartyLobby.admitted(candidate.player);
            lockedTickets.put(candidate.player, candidate);
            queue.players.remove(candidate.player);
            actionTokens.remove(candidate.player);
        }
        queue.invalidateProposal();
    }

    /** Restore online seats in their original FIFO order if the match aborts during draft. */
    public static void restoreRoster(MinecraftServer server, List<UUID> ids) {
        MatchArena.Mode mode = MatchArena.active();
        Line queue = line(mode);
        long now = server.overworld().getGameTime();
        for (UUID id : ids) {
            if (server.getPlayerList().getPlayer(id) == null || ticket(id) != null) continue;
            Ticket previous = lockedTickets.get(id);
            queue.players.put(id, previous != null && previous.arena == mode ? previous
                    : new Ticket(id, mode, now, ++nextToken));
            actionTokens.remove(id);
        }
        var ordered = queue.players.values().stream().sorted(Comparator.comparingLong(Ticket::sequence)).toList();
        queue.players.clear();
        for (Ticket entry : ordered) queue.players.put(entry.player, entry);
        queue.invalidateProposal();
        lockedTickets.clear();
    }

    private static boolean eligibleCount(Line queue) {
        int n = queue.players.size();
        return (n == 2 || n == 4) && !PartyLobby.matching(List.copyOf(queue.players.keySet()), n / 2).isEmpty();
    }

    private static void withdraw(UUID id) {
        leave(id);
        if (PartyLobby.grouped(id)) PartyLobby.leave(id);
    }

    private static void join(ServerPlayer player, long now) {
        UUID id = player.getUUID();
        if (ticket(id) != null || DuelLobby.reserved(id)) return;
        Line queue = line(selected);
        ended.remove(id);
        PartyLobby.enrolled(id);
        queue.players.put(id, new Ticket(id, selected, now, ++nextToken));
        queue.invalidateProposal();
        actionTokens.remove(id);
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
        long deadline = line(selected).deadline;
        if (deadline >= 0 && now >= deadline) tick(server);
        var before = snapshot(player);
        switch (request.action()) {
            case "lane_map" -> {
                if (!before.switchable() || request.token() != before.queueToken()) break;
                if (!"cloudforge".equals(request.value()) && !"3v3".equals(request.value())) break;
                if (MatchArena.switchLane(server, "cloudforge".equals(request.value()))) {
                    actionTokens.clear();
                    lobbyChanged = true;
                } else player.sendSystemMessage(Component.translatable("message.myriad.arena_unavailable"));
            }
            case "accept_match", "decline_match" -> {
                var offer = line(selected).offer;
                if (before.participant() || offer == null || !offer.pending(player.getUUID(), request.token(), now)) break;
                if ("decline_match".equals(request.action())) {
                    interrupted(offer, player.getUUID(), "declined");
                    withdraw(player.getUUID());
                }
                else offer.accept(player.getUUID(), request.token(), now);
                lobbyChanged = true;
            }
            case "party_invite", "party_accept", "party_decline", "party_leave", "party_ready",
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
            case "preselect", "lock", "show_pick" -> {
                if (before.queuedMatch() && before.participant() && request.token() == before.pickToken()
                        && manager.getPhase() == GameManager.Phase.PICKING) {
                    if ("preselect".equals(request.action())) manager.queuePreselect(player, request.value());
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
            case "propose" -> {
                if (before.canPropose() && request.token() == before.proposalToken() && validateArena(server)) {
                    Line queue = line(selected);
                    queue.invalidateProposal();
                    queue.deadline = now + PROPOSAL_TICKS;
                }
            }
            case "join", "requeue", "leave", "train", "practice", "return", "spectate", "stop_spectating" -> {
                if (before.participant() || request.token() != before.queueToken()) break;
                switch (request.action()) {
                    case "join", "requeue" -> {
                        var party = PartyLobby.submission(player);
                        if (party.isEmpty()) player.sendSystemMessage(Component.translatable("archive.myriad.notReady"));
                        else for (var member : party) join(member, now);
                    }
                    case "leave" -> withdraw(player.getUUID());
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
        Line queue = line(active);
        GameManager manager = GameManager.get();
        GameManager.Phase phase = manager == null ? GameManager.Phase.WAITING : manager.getPhase();
        long now = server == null ? 0L : server.overworld().getGameTime();
        int voteSeconds = enabled && phase == GameManager.Phase.WAITING && queue.deadline >= 0
                ? secondsRemaining(queue.deadline, now) : -1;
        boolean arenaReady = !enabled || (ready && queue.failedStartToken != queue.proposalToken);
        return new HologramStatus(enabled, active, queue.players.size(), active.teamSize * 2,
                voteSeconds, phase, arenaReady);
    }

    public static LobbyNetworking.Snapshot snapshot(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        boolean enabled = ModState.isActiveFor(player);
        if (enabled) ensureMode(server);
        MatchArena.Mode active = MatchArena.active();
        UUID id = player.getUUID();
        long now = server.overworld().getGameTime();
        Ticket member = ticket(id);
        MatchArena.Mode mode = member == null ? active : member.arena;
        Line queue = line(mode);
        GameManager manager = GameManager.get();
        boolean occupied = manager == null || manager.getPhase() != GameManager.Phase.WAITING;
        boolean participant = manager != null && manager.isParticipant(id) && occupied;
        String reason;
        if (!enabled) reason = "disabled";
        else if (participant) reason = "participant";
        else if (MatchSpectators.watching(player)) reason = "watching";
        else if (mode != active) reason = "inactive";
        else if (!ready || queue.failedStartToken == queue.proposalToken) reason = "unready";
        else if (occupied) reason = "occupied";
        else reason = "";
        int position = member == null ? 0 : queue.position(id);
        boolean proposal = member != null && queue.deadline >= 0;
        boolean canPropose = member != null && mode == MatchArena.Mode.DUEL && reason.isEmpty()
                && queue.deadline < 0 && eligibleCount(queue);
        boolean queuedMatch = participant && manager.isQueuedMatch();
        String preselected = queuedMatch ? manager.queuePreselected(id) : "";
        boolean draft = queuedMatch && manager.getPhase() == GameManager.Phase.PICKING;
        List<LobbyNetworking.Seat> seats = draft ? draftSeatsForViewer(manager, id)
                : "watching".equals(reason) ? spectatorSkins(player, manager) : List.of();
        UUID picker = draft ? manager.queueCurrentPicker() : null;
        var remake = queuedMatch ? manager.remakeView() : EarlyRemake.View.NONE;
        boolean canRemake = remake.side() != null && remake.side() == manager.queueFaction(id);
        return new LobbyNetworking.Snapshot(active.id, member == null ? "" : mode.id,
                queue.players.size(), mode.teamSize * 2, position,
                member == null ? 0 : (int) Math.max(0, (now - member.joinedAt) / 20),
                proposal ? secondsRemaining(queue.deadline, now) : -1,
                reason, canPropose, participant, TrainingGround.isTraining(player),
                actionTokens.computeIfAbsent(id, key -> ++nextToken), queuedMatch ? manager.queuePickToken() : 0,
                preselected == null ? "" : preselected, queuedMatch, TrainingGround.isSparring(player),
                canPropose || proposal ? queue.proposalToken : 0, seats, picker == null ? "" : picker.toString(),
                draft ? secondsRemaining(manager.queueDeadline(), now) : -1,
                draft ? secondsRemaining(manager.queuePreparationDeadline(), now) : -1,
                Math.min(20, secondsRemaining(remake.readyAt(), now)), secondsRemaining(remake.offerUntil(), now),
                canRemake ? remake.offerId() : "", RealmSession.isManaged() && RealmSession.isMember(id),
                MatchArena.cloudforge(), enabled && !occupied && MatchArena.paired() && mode == active
                        && queue.players.isEmpty() && !AiLobbyManager.isInviteActive() && !MatchSpectators.watching(player));
    }

    /** Only identify the already public AI profiles for an admitted observer. Never send draft or score data. */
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
            String aiTag = isAi ? GameManager.formatAiSeatTag(seatInfo) : "";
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
        AiLobbyManager.sync(player);
    }

    public static PartyStatePayload partyState(ServerPlayer player) {
        var server = player.level().getServer();
        if (!ModState.isActiveFor(player) || selected == null) return PartyStatePayload.EMPTY;
        UUID id = player.getUUID();
        var queue = line(selected);
        var offer = queue.offer;
        boolean included = offer != null && offer.roster.contains(id);
        boolean waiting = queue.players.containsKey(id) && queue.waitingForFit;
        var failure = ended.get(id);
        if (failure == null && !included && !waiting && !PartyLobby.grouped(id) && PartyLobby.invitation(id) == 0)
            return PartyStatePayload.EMPTY;
        return new PartyStatePayload(PartyLobby.view(server, id), PartyLobby.inviter(server, id), PartyLobby.invitation(id),
                included ? offer.token : 0, included ? secondsRemaining(offer.deadline, server.overworld().getGameTime()) : -1,
                included ? offer.count() : 0, included && offer.accepted(id), waiting,
                PartyLobby.inviterId(id),PartyLobby.remaining(id,server.overworld().getGameTime()),PartyLobby.inviteSize(id),
                included ? offer.acceptedMask() : 0, failure == null ? 0 : failure.token(),
                failure == null ? "" : failure.reason());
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
