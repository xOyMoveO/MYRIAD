package com.myriad.game.duel;

import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.game.GameManager;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** The list order is the original seat order. Neither changing gates nor a mirror pick changes it. */
public record DuelReport(UUID id, long endedAt, int durationTicks, List<Seat> seats,
                         int winner, String reason, List<Bout> bouts) {
    private static final Set<String> OUTCOMES = Set.of("wins", "draw", "surrender", "disconnect");
    private static final Set<String> CAUSES = Set.of("death", "timeout", "double_ko", "tie", "surrender", "disconnect");

    public DuelReport {
        Objects.requireNonNull(id);
        seats = List.copyOf(seats);
        bouts = List.copyOf(bouts);
        if (endedAt < 0 || durationTicks < 0 || seats.size() != 2 || bouts.size() > 4
                || seats.get(0).id.equals(seats.get(1).id) || seats.stream().allMatch(Seat::ai)
                || !OUTCOMES.contains(reason) || winner < -1 || winner > 1 || (winner == -1) != reason.equals("draw"))
            throw new IllegalArgumentException("Invalid duel result");
    }

    public record Seat(UUID id, String name, String hero, int wins, String difficulty, int damage, int toughness) {
        public Seat {
            Objects.requireNonNull(id);
            if (name.isBlank() || name.length() > 64 || name.chars().anyMatch(c -> c < 32 || c == 167)
                    || !hero.matches("[a-z0-9_]{0,48}") || wins < 0 || wins > 2
                    || !Set.of("", "easy", "normal", "hard").contains(difficulty)
                    || !difficulty.isEmpty() && (!assist(damage) || !assist(toughness)))
                throw new IllegalArgumentException("Invalid duel seat");
        }
        private static boolean assist(int percent) { return percent >= 50 && percent <= 200 && percent % 5 == 0; }
        public boolean ai() { return !difficulty.isEmpty(); }
    }

    public record Bout(int round, int ticks, int winner, String reason, List<Stats> stats) {
        public Bout {
            stats = List.copyOf(stats);
            if (round < 1 || round > 3 || ticks < 0 || ticks > 1800 || winner < -1 || winner > 1
                    || !CAUSES.contains(reason) || stats.size() != 2)
                throw new IllegalArgumentException("Invalid duel bout");
        }
    }

    public record Stats(int dealt, int taken, int healed, int absorbed, int controlTicks, String build) {
        public Stats {
            if (dealt < 0 || taken < 0 || healed < 0 || absorbed < 0 || controlTicks < 0 || build.length() > 128
                    || build.chars().anyMatch(c -> c < 32 || c > 126))
                throw new IllegalArgumentException("Invalid duel statistics");
        }
        public static Stats capture(ServerPlayer player, String build) { return capture(player.getUUID(), build); }
        public static Stats capture(UUID id, String build) {
            var base = counters.get(id);
            if (base == null) return new Stats(0, 0, 0, 0, 0, build);
            var gm = GameManager.get();
            return new Stats(Math.max(0, gm.heroDamageOf(id) - base.dealt),
                    Math.max(0, gm.damageTakenOf(id) - base.taken),
                    Math.max(0, gm.healingReceivedOf(id) - base.healed),
                    (int) Math.round(base.absorbed), base.control, build);
        }
    }

    // Only the server thread mutates these counters, and only the active bout owns entries.
    private static final Map<UUID, Counter> counters = new HashMap<>();
    private static final class Counter {
        final int dealt, taken, healed;
        double absorbed;
        int control;
        long lastControl = Long.MIN_VALUE;
        Counter(UUID id) {
            var gm = GameManager.get();
            dealt = gm.heroDamageOf(id);
            taken = gm.damageTakenOf(id);
            healed = gm.healingReceivedOf(id);
        }
    }
    public static void beginStats(UUID first, UUID second) {
        counters.clear();
        counters.put(first, new Counter(first));
        counters.put(second, new Counter(second));
    }
    public static void clearStats() { counters.clear(); }
    public static void absorbed(ServerPlayer victim, float amount) {
        var counter = counters.get(victim.getUUID());
        if (counter != null && amount > 0 && Float.isFinite(amount)) counter.absorbed += amount;
    }
    public static void tick(ServerPlayer player, ServerPlayer enemy) {
        if (player == null || enemy == null) return;
        var counter = counters.get(player.getUUID());
        if (counter == null || !counters.containsKey(enemy.getUUID())) return;
        long now = player.level().getGameTime();
        var control = ControlStatusSystem.controls(enemy);
        if (now != counter.lastControl && (control.stun() > 0 || control.root() > 0 || control.silence() > 0)) {
            counter.lastControl = now;
            counter.control++;
        }
    }

    public int seat(UUID player) {
        for (int i = 0; i < seats.size(); i++)
            if (!seats.get(i).ai() && seats.get(i).id.equals(player)) return i;
        return -1;
    }
    public boolean ai() { return seats.stream().anyMatch(Seat::ai); }
    public record Summary(int games, int wins, int losses, int draws) {
        public int decided() { return wins + losses; }
        public String rate() {
            return decided() == 0 ? "—" : String.format(java.util.Locale.ROOT, "%.1f%%", 100d * wins / decided());
        }
    }
    public static Summary summarize(List<DuelReport> reports, UUID player, boolean ai) {
        int wins = 0, losses = 0, draws = 0;
        var seen = new java.util.HashSet<UUID>();
        for (var record : reports) {
            int seat = record.seat(player);
            if (seat < 0 || record.ai() != ai || !seen.add(record.id)) continue;
            if (record.winner == -1) draws++;
            else if (record.winner == seat) wins++;
            else losses++;
        }
        return new Summary(wins + losses + draws, wins, losses, draws);
    }

    public void freeze(MinecraftServer server) { DuelOutbox.of(server).freeze(this); }
    public static void deliver(ServerPlayer player, boolean live, Consumer<String> send) {
        var server = player.level().getServer();
        if (server.getPlayerList().getPlayer(player.getUUID()) == player && com.myriad.game.ModState.isActiveFor(player))
            DuelOutbox.of(server).deliver(player.getUUID(), live, send);
    }
    public static void ack(ServerPlayer player, String id) {
        if (id.length() != 36) return;
        try {
            DuelOutbox.of(player.level().getServer()).ack(player.getUUID(), UUID.fromString(id));
        } catch (IllegalArgumentException ignored) { }
    }
}
