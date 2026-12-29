package com.myriad.game.duel;

import com.myriad.character.CharacterType;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.game.lobby.MatchSpectators;
import com.myriad.game.lobby.PartyLobby;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.network.Packets;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Distinct confirmation tokens for challenges and matchmaking. Only accepted lists compete for a start. */
public final class DuelLobby {
    private DuelLobby() {}
    record Ai(String opponent, int difficulty, int damage, int durability) {
        static Ai parse(String action) {
            String[] a = action.split(":", -1);
            if (a.length != 5 || !a[0].equals("ai") || !(a[1].equals("random") || a[1].equals("mirror")
                    || CharacterType.byId(a[1]) != null)) return null;
            try {
                int d = Integer.parseInt(a[2]), out = Integer.parseInt(a[3]), tank = Integer.parseInt(a[4]);
                return d >= 0 && d <= 2 && valid(out) && valid(tank) ? new Ai(a[1], d, out, tank) : null;
            } catch (NumberFormatException ignored) { return null; }
        }
        private static boolean valid(int n) { return n >= 50 && n <= 200 && n % 5 == 0; }
    }
    record Ticket(UUID first, UUID second, Ai ai, long time, long token) {
        int humans() { return ai == null ? 2 : 1; }
        boolean contains(UUID id) { return id.equals(first) || id.equals(second); }
        UUID other(UUID id) { return id.equals(first) ? second : first; }
    }
    private record Previous(UUID rival, Ai ai) {}
    private static final class Offer {
        final long token = DuelSeries.token();
        final UUID first, second;
        final boolean random;
        final long deadline;
        final Set<UUID> accepted = new HashSet<>();
        Offer(UUID a, UUID b, boolean random, long time) {
            first = a; second = b; this.random = random;
            deadline = time + (random ? 300 : 600);
            if (!random) accepted.add(a);
        }
        UUID other(UUID id) { return id.equals(first) ? second : first; }
    }

    private static final Set<UUID> consent = new HashSet<>();
    private static final Map<UUID, Long> search = new HashMap<>();
    private static final Map<UUID, Offer> offers = new HashMap<>();
    private static final Map<UUID, Previous> previous = new HashMap<>();
    private static final List<Ticket> ready = new ArrayList<>();
    private static final Map<UUID, DuelView> sent = new HashMap<>();
    public static void clear() {
        consent.clear(); search.clear(); offers.clear(); ready.clear(); previous.clear(); sent.clear();
    }

    public static boolean reserved(UUID id) {
        var offer = offers.get(id);
        return search.containsKey(id) || ticket(id) != null || offer != null && offer.first.equals(id);
    }
    private static Ticket ticket(UUID id) {
        for (var t : ready) if (t.contains(id)) return t;
        return null;
    }
    private static boolean eligible(ServerPlayer p) {
        if (p == null || !ModState.isActiveFor(p) || !p.isAlive() || MatchSpectators.watching(p)) return false;
        UUID id = p.getUUID();
        return !QueueLobby.queued(id) && !PartyLobby.grouped(id) && !AiLobbyManager.isInActiveInvite(id)
                && !GameManager.get().isParticipant(id) && !com.myriad.game.intro.Trial.owns(p);
    }
    public static void remove(UUID id) {
        cancel(id);
        sent.remove(id);
        consent.remove(id);
    }
    private static void cancel(UUID id) {
        Offer offer = offers.get(id);
        if (offer != null) release(offer);
        ready.removeIf(t -> t.contains(id));
        search.remove(id);
    }
    private static void release(Offer offer) {
        offers.remove(offer.first);
        offers.remove(offer.second);
    }
    private static void add(Offer offer) {
        offers.put(offer.first, offer);
        offers.put(offer.second, offer);
    }

    private static void invite(ServerPlayer from, ServerPlayer to, long now) {
        if (!eligible(to) || from == to || reserved(to.getUUID()) || offers.containsKey(to.getUUID())) return;
        add(new Offer(from.getUUID(), to.getUUID(), false, now));
        send(to, true);
    }

    static void handle(ServerPlayer player, long revision, String action) {
        var server = player.level().getServer();
        long now = server.overworld().getGameTime();
        UUID id = player.getUUID();
        var offer = offers.get(id);
        if (action.equals("refresh")) return;
        if (revision != token(id)) return;
        if (action.equals("cancel") || action.equals("decline")) {
            cancel(id);
            return;
        }
        if (!DuelArena.available(server) || !eligible(player)) return;
        if (action.equals("consent")) {
            if (!consent.remove(id)) consent.add(id);
            return;
        }
        if (offer != null) {
            if (action.equals("accept") || action.equals("rematch") && !offer.random
                    && new Previous(offer.other(id), null).equals(previous.get(id))) {
                if (now >= offer.deadline || !offer.accepted.add(id)) return;
                if (offer.accepted.size() == 2) {
                    release(offer);
                    // Keep both FIFO numbers until admission. A withdrawal only costs the withdrawing seat its place.
                    ready.add(new Ticket(offer.first, offer.second, null, now, DuelSeries.token()));
                }
            }
            return;
        }
        if (reserved(id)) return;
        if (action.equals("search")) search.put(id, DuelSeries.token());
        else if (action.startsWith("invite:")) invite(player, server.getPlayerList().getPlayers().stream()
                .filter(p -> p.getGameProfile().name().equalsIgnoreCase(action.substring(7))).findFirst().orElse(null), now);
        else if (action.equals("watch") && !TrainingGround.isTraining(player)) Duels.watch(player);
        else {
            Ai ai;
            if (action.equals("rematch")) {
                var last = previous.get(id);
                if (last == null) return;
                if (last.ai == null) {
                    invite(player, server.getPlayerList().getPlayer(last.rival), now);
                    return;
                }
                ai = last.ai;
            } else ai = Ai.parse(action);
            if (ai != null) ready.add(new Ticket(id, null, ai, now, DuelSeries.token()));
        }
    }

    /** More humans first, then oldest complete roster. Sequence resolves a tie within a server tick. */
    public record Priority(int humans, long readyAt, long sequence) implements Comparable<Priority> {
        public int compareTo(Priority b) {
            int order = Integer.compare(b.humans, humans);
            if (order == 0) order = Long.compare(readyAt, b.readyAt);
            return order == 0 ? Long.compare(sequence, b.sequence) : order;
        }
    }
    private static Priority priority(Ticket t) { return new Priority(t.humans(), t.time, t.token); }
    public static long sequence() { return DuelSeries.token(); }

    /** Maintain confirmations while the arena is occupied, but commit only from QueueLobby.tick. */
    public static void poll(MinecraftServer server, long now) {
        if ((!search.isEmpty() || !offers.isEmpty() || !ready.isEmpty()) && !DuelArena.available(server)) {
            // Do not trap an unavailable ticket behind a disabled mode button.
            offers.clear();
            ready.clear();
            search.clear();
            consent.clear();
        }
        for (Offer offer : new HashSet<>(offers.values())) {
            if (now < offer.deadline && eligible(server.getPlayerList().getPlayer(offer.first))
                    && eligible(server.getPlayerList().getPlayer(offer.second))) continue;
            release(offer);
            if (offer.random) {
                if (!offer.accepted.contains(offer.first)) search.remove(offer.first);
                if (!offer.accepted.contains(offer.second)) search.remove(offer.second);
            }
        }
        search.keySet().removeIf(id -> !eligible(server.getPlayerList().getPlayer(id)));
        ready.removeIf(t -> !eligible(server.getPlayerList().getPlayer(t.first))
                || t.second != null && !eligible(server.getPlayerList().getPlayer(t.second)));
        if (search.size() >= 2 && DuelArena.available(server)) {
            var waiting = search.keySet().stream().filter(id -> !offers.containsKey(id) && ticket(id) == null)
                    .sorted(Comparator.comparingLong(search::get)).toList();
            for (int i = 1; i < waiting.size(); i += 2) add(new Offer(waiting.get(i-1), waiting.get(i), true, now));
        }
        if (now % 10 == 0 || !offers.isEmpty() || !ready.isEmpty()) {
            for (var p : server.getPlayerList().getPlayers()) {
                if (ModState.isActiveFor(p) && !Duels.participant(p.getUUID()) && !Duels.spectator(p.getUUID())
                        && (now % 10 == 0 || offers.containsKey(p.getUUID()) || reserved(p.getUUID()))) send(p, false);
            }
        }
    }

    public static boolean tryStart(MinecraftServer server, Priority other) {
        if (ready.isEmpty() || !DuelArena.available(server)) return false;
        Ticket t = Collections.min(ready, Comparator.comparing(DuelLobby::priority));
        if (other != null && priority(t).compareTo(other) >= 0) return false;
        if (!DuelArena.verify(server)) return false;
        ready.remove(t);
        search.remove(t.first);
        if (t.second != null) search.remove(t.second);
        boolean open = consent.remove(t.first);
        if (t.second != null) open &= consent.remove(t.second);
        return Duels.start(server, t, open);
    }
    static void finished(Ticket t) {
        previous.put(t.first, new Previous(t.second, t.ai));
        if (t.second != null) previous.put(t.second, new Previous(t.first,null));
    }
    private static long token(UUID id) {
        var offer = offers.get(id);
        if (offer != null) return offer.token;
        var ticket = ticket(id);
        return ticket == null ? search.getOrDefault(id, 0L) : ticket.token;
    }
    private static String name(MinecraftServer server, UUID id) {
        var p = id == null ? null : server.getPlayerList().getPlayer(id);
        return p == null ? "" : p.getGameProfile().name();
    }
    static void send(ServerPlayer p, boolean force) {
        UUID id = p.getUUID();
        var server = p.level().getServer();
        var offer = offers.get(id);
        var t = ticket(id);
        Ai ai = t == null ? null : t.ai;
        String other = "";
        String status;
        int ticks = 0;
        if (!DuelArena.available(server)) { status = "missing"; other = DuelArena.issue(server); }
        else if (offer != null) {
            other = name(server, offer.other(id));
            status = offer.random ? offer.accepted.contains(id) ? "waiting" : "confirm"
                    : offer.first.equals(id) ? "inviting" : "invited";
            ticks = Math.max(0, (int)(offer.deadline - server.overworld().getGameTime()));
        } else if (t != null) {
            status = "waiting";
            other = name(server, t.other(id));
        } else if (search.containsKey(id)) status = "searching";
        else if (!eligible(p)) status = "blocked";
        else if (Duels.open()) status = "watchable";
        else status = GameManager.get().getPhase() == GameManager.Phase.WAITING ? "free" : "busy";
        var view = new DuelView("LOBBY", token(id), ticks, 0, 0, 0, 24, false, ai != null,
                ai == null ? 1 : ai.difficulty, ai == null ? 100 : ai.damage, ai == null ? 100 : ai.durability,
                false, Duels.open(), false, "", DuelView.Side.EMPTY, DuelView.Side.EMPTY, status, other, consent.contains(id), "");
        var prior = sent.put(id, view);
        if (force || !view.equals(prior)) Packets.sendToPlayer(p,view);
    }
}
