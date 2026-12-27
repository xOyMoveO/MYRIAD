package com.myriad.client.gui;

import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.payload.MatchReportPayload.Seat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Read-only display metrics from a frozen report. The server is the sole authority for honors and grades. */
final class ResultMetrics {
    private ResultMetrics() {}

    // Keep the two reported sources next to total hero damage, outside the MVP selection.
    private static final List<Integer> COMPARISONS = List.of(0, 11, 12, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10);

    static int nextMetric(int current) {
        return COMPARISONS.get((COMPARISONS.indexOf(current) + 1) % COMPARISONS.size());
    }

    static int value(MatchResultEntry r, Seat s, int key) {
        return switch (key) {
            case 0 -> r.heroDamage();
            case 1 -> r.damageTaken();
            case 2 -> s == null ? -1 : s.healing();
            case 3 -> s == null ? -1 : s.shielding();
            case 4 -> s == null ? -1 : s.control();
            case 5 -> s == null ? -1 : s.building();
            case 6 -> r.gold();
            case 7 -> r.healingReceived();
            case 8 -> s == null ? -1 : s.camps();
            case 9 -> s == null ? -1 : s.casts();
            case 10 -> r.kills() + r.assists();
            case 11 -> s == null ? -1 : s.basicDamage();
            case 12 -> s == null ? -1 : s.skillDamage();
            default -> -1;
        };
    }

    record Highlight(int metric, int value, double share) {}

    // Compare a player's share within each metric. Raw gold and a count of assists have different units.
    // No points for incoming heals or merely pressing a skill button. Missing teammates invalidate a share.
    private static final List<Integer> CONTRIBUTIONS = List.of(0, 2, 3, 5, 4, 10, 1, 8, 6);

    static List<Highlight> top(List<MatchResultEntry> rows, List<Seat> stats, int player) {
        if (rows.size() != stats.size() || player < 0 || player >= rows.size()) return List.of();
        var row = rows.get(player);
        var candidates = new ArrayList<Highlight>();
        for (int key : CONTRIBUTIONS) {
            int own = value(row, stats.get(player), key);
            if (own <= 0) continue;
            long total = 0;
            for (int i = 0; i < rows.size(); i++) {
                if (!row.faction().equals(rows.get(i).faction())) continue;
                int part = value(rows.get(i), stats.get(i), key);
                if (part < 0) { total = 0; break; }
                total += part;
            }
            if (total > 0) candidates.add(new Highlight(key, own, own / (double) total));
        }
        candidates.sort(Comparator.comparingDouble(Highlight::share).reversed());
        return List.copyOf(candidates.subList(0, Math.min(3, candidates.size())));
    }
}
