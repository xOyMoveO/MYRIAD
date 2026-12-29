package com.myriad.game.lobby;

import com.myriad.character.CharacterType;
import com.myriad.game.GameManager;
import com.myriad.game.duel.DuelLobby;
import com.myriad.game.ModState;
import com.myriad.game.arena.MatchArena;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.payload.LobbyPeople;
import com.myriad.network.payload.PartyStatePayload.Member;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Server-thread party lifecycle. Never assigns match factions or touches player state. */
public final class PartyLobby {
    private record Invitation(UUID leader, long token, long expiry) {}
    private static final class Party {
        final LinkedHashSet<UUID> members = new LinkedHashSet<>();
        final Set<UUID> ready = new HashSet<>();
        UUID leader;
        Party(UUID leader) { this.leader = leader; members.add(leader); }
    }

    private static final Map<UUID, Party> parties = new HashMap<>();
    private static final Map<UUID, Invitation> invitations = new HashMap<>();
    private static final Map<UUID, String> displays = new HashMap<>();
    private static final Map<UUID, Long> lastMessage = new HashMap<>();
    private record Pair(UUID sender,UUID recipient) {}
    private static final Map<Pair,Long> cooldowns = new HashMap<>();
    private static final Map<UUID,List<Long>> sends = new HashMap<>();
    private static long sequence;

    private PartyLobby() {}

    public static boolean grouped(UUID id) { return parties.containsKey(id); }
    static void clear() { parties.clear(); invitations.clear(); displays.clear(); lastMessage.clear(); cooldowns.clear(); sends.clear(); }
    static void expire(long now) {
        cooldowns.values().removeIf(until->until<=now);
        sends.values().removeIf(list->{list.removeIf(until->until<=now);return list.isEmpty();});
        if (invitations.values().removeIf(i -> i.expiry <= now)) QueueLobby.notifyLobbyChanged();
    }
    static long invitation(UUID id) { var i = invitations.get(id); return i == null ? 0 : i.token; }
    static UUID inviterId(UUID id) {
        var invite=invitations.get(id);
        return invite==null?new UUID(0,0):invite.leader;
    }
    static int remaining(UUID id,long now) {
        var invite=invitations.get(id);
        return invite==null?0:(int)Math.max(0,Math.ceilDiv(invite.expiry-now,20));
    }
    static int inviteSize(UUID id) {
        var invite=invitations.get(id);
        if(invite==null) return 0;
        var party=parties.get(invite.leader);
        return party==null?1:party.members.size();
    }
    static Set<UUID> recipients() { return Set.copyOf(invitations.keySet()); }

    private static boolean limit(UUID from,UUID to,long now) {
        var pair=new Pair(from,to);
        var recent=sends.computeIfAbsent(from,key->new ArrayList<>());
        recent.removeIf(until->until<=now);
        if(recent.size()>=5 || cooldowns.getOrDefault(pair,0L)>now) return false;
        recent.add(now+100);
        cooldowns.put(pair,now+60);
        return true;
    }
    static String inviter(MinecraftServer server, UUID id) {
        var invite = invitations.get(id);
        var leader = invite == null ? null : server.getPlayerList().getPlayer(invite.leader);
        return leader == null ? "" : leader.getGameProfile().name();
    }
    static List<Member> view(MinecraftServer server, UUID id) {
        var party = parties.get(id);
        if (party == null) return List.of();
        var rows = new ArrayList<Member>();
        for (var member : party.members) {
            var player = server.getPlayerList().getPlayer(member);
            if (player != null) rows.add(new Member(member, player.getGameProfile().name(),
                    displays.getOrDefault(member, ""), party.leader.equals(member), party.ready.contains(member)));
        }
        return List.copyOf(rows);
    }
    private static void changed(Party party) {
        for (UUID id : party.members) QueueLobby.invalidateAction(id);
        QueueLobby.notifyLobbyChanged();
    }
    static void leave(UUID id) {
        invitations.remove(id);
        invitations.values().removeIf(i -> i.leader.equals(id));
        displays.remove(id);
        lastMessage.remove(id);
        var party = parties.remove(id);
        if (party != null) {
            party.members.remove(id);
            party.ready.remove(id);
            if (party.members.size() < 2) party.members.forEach(parties::remove);
            else if (party.leader.equals(id)) party.leader = party.members.getFirst();
            changed(party);
        }
        QueueLobby.invalidateAction(id);
        QueueLobby.notifyLobbyChanged();
    }

    private static boolean eligible(ServerPlayer p) {
        return p != null && ModState.isActiveFor(p) && !(p instanceof com.myriad.game.ai.AiHeroPlayer)
                && !GameManager.get().isParticipant(p.getUUID()) && !QueueLobby.queued(p.getUUID())
                && !DuelLobby.reserved(p.getUUID())
                && !AiLobbyManager.isInActiveInvite(p.getUUID());
    }
    static LobbyPeople page(ServerPlayer viewer, long request, int page) {
        var id=viewer.getUUID();
        var mine=parties.get(id);
        boolean invite=eligible(viewer) && (mine==null || id.equals(mine.leader) && mine.members.size()<MatchArena.active().teamSize);
        var online=viewer.level().getServer().getPlayerList().getPlayers().stream()
                .filter(p->p!=viewer && ModState.isActiveFor(p) && !(p instanceof com.myriad.game.ai.AiHeroPlayer))
                .sorted(java.util.Comparator.comparing(ServerPlayer::getUUID)).toList();
        var rows=online.stream().skip((long)page*LobbyPeople.SIZE).limit(LobbyPeople.SIZE)
                .map(p->new LobbyPeople.Row(p.getUUID(),p.getGameProfile().name(),grouped(p.getUUID()),
                        invite && eligible(p) && !grouped(p.getUUID()) && !invitations.containsKey(p.getUUID()))).toList();
        return new LobbyPeople(request,page,online.size(),rows);
    }

    private static UUID target(String raw) {
        try { return UUID.fromString(raw); }
        catch (IllegalArgumentException ex) { return null; }
    }
    private static void message(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(Component.translatable("archive.myriad." + key, args));
    }

    static boolean handle(ServerPlayer player, LobbyNetworking.Action request, long now) {
        UUID id = player.getUUID();
        var server = player.level().getServer();
        var group = parties.get(id);
        int capacity = MatchArena.active().teamSize;
        boolean leader = group == null || id.equals(group.leader);
        String value = request.value();
        if (request.action().equals("showcase")) {
            var hero = CharacterType.byId(value);
            if (hero == null) return false;
            displays.put(id, hero.getId());
            if (group != null) QueueLobby.notifyLobbyChanged();
            return true;
        }
        if (request.action().equals("party_chat")) {
            if (group == null || value.isBlank() || value.chars().anyMatch(c -> c < 32 || c == 127 || c == 167)
                    || now - lastMessage.getOrDefault(id, now - 10) < 10) return false;
            lastMessage.put(id, now);
            for (var recipient : group.members) {
                var member = server.getPlayerList().getPlayer(recipient);
                if (member != null && ModState.isActiveFor(member))
                    message(member, "message", player.getGameProfile().name(), value.strip());
            }
            return true;
        }
        if (!eligible(player)) return false;
        switch (request.action()) {
            case "party_invite" -> {
                UUID to = target(value);
                var other = to == null ? null : server.getPlayerList().getPlayer(to);
                if (!leader || to == null || to.equals(id) || !eligible(other) || grouped(to)
                        || group != null && group.members.size() >= capacity || invitations.containsKey(to) || !limit(id,to,now)) return false;
                invitations.put(to, new Invitation(id, ++sequence, now + 600));
                // The recipient filters the private snapshot locally. No parallel chat disclosure.
                message(player, "sent", other.getGameProfile().name());
            }
            case "party_accept", "party_decline" -> {
                var invitation = invitations.get(id);
                if (group != null || invitation == null || now >= invitation.expiry || request.token() != invitation.token)
                    return false;
                invitations.remove(id);
                QueueLobby.notifyLobbyChanged();
                if (request.action().equals("party_decline")) return true;
                UUID from = invitation.leader;
                if (!eligible(server.getPlayerList().getPlayer(from))) return false;
                Party joined = parties.get(from);
                if (joined == null) joined = new Party(from);
                if (!from.equals(joined.leader) || joined.members.size() >= capacity) return false;
                invitations.remove(from);
                invitations.values().removeIf(i -> i.leader.equals(id));
                cooldowns.remove(new Pair(from,id));
                joined.members.add(id);
                if (joined.members.size()>=capacity) invitations.values().removeIf(i->i.leader.equals(from));
                joined.ready.clear();
                parties.put(from, joined);
                parties.put(id, joined);
                changed(joined);
            }
            case "party_ready" -> {
                if (group == null || leader) return false;
                if ("on".equals(value)) group.ready.add(id); else group.ready.remove(id);
                changed(group);
            }
            case "party_disband" -> {
                if (group==null || !leader) return false;
                for (var member : List.copyOf(group.members)) leave(member);
            }
            case "party_leave" -> {
                if (group == null) return false;
                leave(id);
            }
            case "party_kick", "party_promote" -> {
                UUID to = target(value);
                if (!leader || group == null || id.equals(to) || !group.members.contains(to)) return false;
                if ("party_kick".equals(request.action())) leave(to);
                else {
                    group.leader = to;
                    group.ready.clear();
                    invitations.values().removeIf(i -> i.leader.equals(id));
                    changed(group);
                }
            }
            default -> { return false; }
        }
        QueueLobby.notifyLobbyChanged();
        return true;
    }

    static List<ServerPlayer> submission(ServerPlayer actor) {
        var id = actor.getUUID();
        var party = parties.get(id);
        if (party == null) return List.of(actor);
        var server = actor.level().getServer();
        if (!party.leader.equals(id) || party.members.size() > MatchArena.active().teamSize) return List.of();
        var players = new ArrayList<ServerPlayer>();
        for (var member : party.members) {
            var player = server.getPlayerList().getPlayer(member);
            if (!eligible(player) || !member.equals(id) && !party.ready.contains(member)) return List.of();
            players.add(player);
        }
        return players;
    }

    static void admitted(UUID id) {
        var party = parties.get(id);
        if (party != null) party.ready.clear();
    }

    static void enrolled(UUID id) {
        invitations.remove(id);
        invitations.values().removeIf(i -> i.leader.equals(id));
    }

    /**
     * Strict FIFO. Only the first 2N tickets are eligible. Neither an oversized party at the
     * boundary nor an indivisible combination (e.g. three pairs in 3v3) may be skipped.
     */
    public static List<UUID> matching(List<UUID> queue, int teamSize) {
        int capacity = 2 * teamSize;
        if (teamSize < 1 || teamSize > 5 || queue.size() < capacity) return List.of();
        var prefix = queue.subList(0, capacity);
        var available = new HashSet<>(prefix);
        if (available.size() != capacity) return List.of();
        var seen = new HashSet<UUID>();
        List<List<UUID>> groups = new ArrayList<>();
        for (var id : prefix) {
            if (!seen.add(id)) continue;
            var party = parties.get(id);
            if (party == null) groups.add(List.of(id));
            else {
                if (!available.containsAll(party.members)) return List.of();
                seen.addAll(party.members);
                groups.add(List.copyOf(party.members));
            }
        }
        return match(groups, teamSize);
    }

    /** A subset of exactly N players defines one side. Every other group belongs to the other. */
    static List<UUID> match(List<List<UUID>> groups, int size) {
        int[] subsets = new int[size + 1];
        subsets[0] = 1;
        int count = 0;
        for (int i = 0; i < groups.size(); i++) {
            int n = groups.get(i).size();
            count += n;
            if (n < 1 || n > size || count > size * 2) return List.of();
            for (int k = size; k >= n; k--)
                if (subsets[k] == 0 && subsets[k - n] != 0) subsets[k] = subsets[k - n] | (2 << i);
        }
        int mask = subsets[size];
        if (count != size * 2 || mask == 0) return List.of();
        var blue = new ArrayList<UUID>();
        var red = new ArrayList<UUID>();
        for (int i = 0; i < groups.size(); i++)
            ((mask & (2 << i)) != 0 ? blue : red).addAll(groups.get(i));
        blue.addAll(red);
        return blue;
    }

    public static List<ServerPlayer> shuffledTeams(List<ServerPlayer> players) {
        var order = new ArrayList<>(players);
        Collections.shuffle(order);
        if (players.stream().noneMatch(p -> grouped(p.getUUID()))) return order;
        var ids = matching(order.stream().map(ServerPlayer::getUUID).toList(), order.size() / 2);
        if (ids.size() != players.size()) return List.of();
        if (java.util.concurrent.ThreadLocalRandom.current().nextBoolean()) Collections.rotate(ids, ids.size() / 2);
        var result = new ArrayList<ServerPlayer>();
        for (var id : ids) result.add(players.stream().filter(p -> p.getUUID().equals(id)).findFirst().orElseThrow());
        return result;
    }
}
