package com.myriad.game;

import com.myriad.game.ai.AiHeroPool;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.payload.MatchReportPayload.Seat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Post-match feedback only. No rewards, matchmaker or gameplay hooks. */
public final class MatchHonors {
    public record Award(String grade, List<String> titles) {}
    private static final Award NONE = new Award("", List.of());
    private MatchHonors() {}

    /** Provisional calibration. Only games with at least two minutes and actual combat qualify. */
    public static List<Award> evaluate(MatchResultsPayload sheet, List<Seat> stats) {
        var rows = sheet.entries();
        int n = rows.size();
        List<Award> empty = Collections.nCopies(n, NONE);
        if (n < 2 || n != stats.size() || sheet.durationSeconds() < 120
                || Faction.byId(sheet.winner()) == null || rows.stream().anyMatch(r -> r.character().isBlank()
                || Faction.byId(r.faction()) == null || r.level() < 1 || r.gold() < 0)
                || rows.stream().map(MatchResultEntry::faction).distinct().count() != 2
                || stats.stream().anyMatch(s -> s.healing() < 0 || s.samples().size() < 2)
                || rows.stream().mapToInt(MatchResultEntry::heroDamage).sum() < 1000) return empty;

        // Columns are normalized against the observed match, never a fictional reference game.
        double[][] metrics = new double[n][];
        for (int i = 0; i < n; i++) {
            var r = rows.get(i);
            var s = stats.get(i);
            int kills = rows.stream().filter(e -> e.faction().equals(r.faction())).mapToInt(MatchResultEntry::kills).sum();
            metrics[i] = new double[] {
                    r.heroDamage(), r.damageTaken() / (1 + r.deaths() * .18),
                    s.healing() + s.shielding(), r.assists(), s.building(), s.control(),
                    (r.kills() + r.assists()) / (double)Math.max(1, kills), s.camps(),
                    (r.heroDamage() + s.building() + s.healing() + s.shielding()) / (double)Math.max(500, r.gold())
            };
        }
        double[] peak = new double[metrics[0].length];
        for (var row : metrics) for (int j = 0; j < peak.length; j++) peak[j] = Math.max(peak[j], row[j]);
        double[] scores = new double[n];
        for (int i = 0; i < n; i++) {
            var role = AiHeroPool.roleOfId(rows.get(i).character());
            int[] weights = role.isFrontline() ? new int[]{15,24,6,8,11,11,12,5,8}
                    : role == AiHeroPool.Role.SUPPORT ? new int[]{9,9,23,13,5,14,14,4,9}
                    : new int[]{25,10,4,7,14,7,15,7,11};
            double total = 0;
            for (int j = 0; j < weights.length; j++) if (peak[j] > 0) {
                total += weights[j];
                scores[i] += weights[j] * metrics[i][j] / peak[j];
            }
            scores[i] /= Math.max(1, total);
        }
        var awards = new ArrayList<Award>();
        boolean comeback = comeback(sheet, stats);
        String[] labels = {"damage", "tank", "heal", "assist", "siege", "control", "wealth"};
        int[] floor = {1000, 1000, 500, 3, 500, 3, 2500};
        for (int i = 0; i < n; i++) {
            var r = rows.get(i);
            if (r.ai() || scores[i] <= 0) {
                awards.add(NONE);
                continue;
            }
            var titles = new ArrayList<String>();
            boolean best = scores[i] >= .4;
            for (int j = 0; j < n; j++) if (j != i && rows.get(j).faction().equals(r.faction())
                    && scores[j] >= scores[i]) best = false;
            if (best) {
                boolean won = r.faction().equals(sheet.winner());
                titles.add(won ? "mvp" : "svp");
                if (won && comeback) titles.add("comeback");
            }
            for (int k = 0; k < labels.length; k++) {
                int amount = value(k, r, stats.get(i));
                boolean leader = amount >= floor[k];
                for (int j = 0; j < n && leader; j++)
                    if (i != j && value(k, rows.get(j), stats.get(j)) >= amount) leader = false;
                if (leader) titles.add(labels[k]);
            }
            double score = scores[i];
            awards.add(new Award(score >= .85 ? "S+" : score >= .7 ? "S" : score >= .5 ? "A"
                    : score >= .3 ? "B" : "C", List.copyOf(titles)));
        }
        return awards;
    }

    private static int value(int column, MatchResultEntry row, Seat seat) {
        return switch (column) {
            case 0 -> row.heroDamage();
            case 1 -> row.damageTaken();
            case 2 -> seat.healing();
            case 3 -> row.assists();
            case 4 -> seat.building();
            case 5 -> seat.control();
            default -> row.gold();
        };
    }

    /** A complete simultaneous sample after minute five showing a 20% deficit. */
    private static boolean comeback(MatchResultsPayload sheet, List<Seat> stats) {
        for (var time : stats.getFirst().samples()) {
            if (time.second() < 300) continue;
            long winners = 0, losers = 0;
            boolean complete = true;
            for (int i = 0; i < stats.size(); i++) {
                var sample = stats.get(i).samples().stream().filter(s -> s.second() == time.second()).findFirst();
                if (sample.isEmpty()) { complete = false; break; }
                if (sheet.entries().get(i).faction().equals(sheet.winner())) winners += sample.get().gold();
                else losers += sample.get().gold();
            }
            if (complete && losers > 0 && winners * 5 <= losers * 4) return true;
        }
        return false;
    }
}
