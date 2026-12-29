package com.myriad.game.combat;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import com.myriad.client.state.RecapAnalysis;
import com.myriad.client.state.RecapAnalysis.By;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.DeathRecapPayload.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;

final class RecapAnalysisChecks {
    private RecapAnalysisChecks() {}

    static void run(GameTestHelper test) {
        UUID self = new UUID(1, 40);
        var source = new Source(new UUID(1, 41), "A", "tianxing", "skill_a", 0, false);
        var other = new Source(source.id(), source.name(), source.role(), "skill_b", 0, false);
        var opening = new Hit(200, source, 0, 20, 0, false, 2, 100);
        var fatal = new Hit(0, other, 0, 106, 0, true, 8, 0);
        var gained = new Vital(0, 5, Change.SHIELD, 0, 30);
        var heal = new Vital(0, 6, Change.HEAL, 100, 106);
        var absorbed = new Hit(0, other, 1, 0, 30, false, 7, 106);
        var life = new Life(self, 500, List.of(gained, heal));
        var sample = new DeathRecapPayload(true, false, List.of(opening, absorbed, fatal),
                List.of(new Control(200, 1, source, 4, 1), new Control(60, 40, source, 5, 3),
                        new Control(40, 30, other, 6, 4)), null, life);
        var entire = RecapAnalysis.of(sample, 200);
        var clip = RecapAnalysis.of(sample, 60);
        test.assertTrue(entire.controlledTicks() == 51 && clip.controlledTicks() == 50
                && RecapAnalysis.of(sample, 20).controlledTicks() == 10,
                "CC union clips crossing effects at the selected bounds: 2 + 1.5 - 1 = 2.5 seconds");
        test.assertTrue(entire.total() == 156 && clip.total() == 136 && clip.healing() == 6 && clip.granted() == 30,
                "The hit at exactly ten seconds counts only in the full window");
        test.assertTrue(clip.events().subList(2, 6).equals(List.of(gained, heal, absorbed, fatal)),
                "Shield, treatment, absorption and lethal damage retain the original order in a single tick");
        test.assertTrue(entire.groups(By.ATTACKER).size() == 1 && entire.groups(By.SKILL).size() == 2
                && entire.groups(By.TYPE).size() == 2
                && entire.groups(By.TYPE).getFirst().hits().equals(List.of(opening, fatal))
                && entire.groups(By.SKILL).getFirst().hits().equals(List.of(absorbed, fatal)),
                "All three breakdowns refer to the same immutable receipts");
        var empty = RecapAnalysis.of(new DeathRecapPayload(true, false, List.of(), List.of(), "", life), 200);
        test.assertTrue(empty.groups(By.TYPE).isEmpty() && !Double.isFinite(empty.fraction(entire.groups(By.TYPE).getFirst())),
                "No percentage is emitted when no damage was recorded");
        var gson = new Gson();
        test.assertTrue(sample.equals(gson.fromJson(gson.toJson(sample), DeathRecapPayload.class))
                && sample.belongsTo(self) && !sample.belongsTo(source.id()), "Archive values retain their private owner");
        var old = JsonParser.parseString(gson.toJson(sample)).getAsJsonObject();
        old.remove("life");
        old.getAsJsonArray("hits").forEach(hit -> {
            hit.getAsJsonObject().remove("order");
            hit.getAsJsonObject().remove("healthAfter");
        });
        old.getAsJsonArray("controls").forEach(control -> control.getAsJsonObject().remove("order"));
        var legacy = RecapAnalysis.of(gson.fromJson(old, DeathRecapPayload.class), 200);
        test.assertTrue(!legacy.measured() && legacy.total() == entire.total(),
                "The old last-death-only schema retains damage and marks new measurements unavailable");
        boolean rejected = false;
        try { new Vital(201, 1, Change.HEAL, 1, 2); }
        catch (IllegalArgumentException expected) { rejected = true; }
        test.assertTrue(rejected, "A receipt outside the ten-second window must not be accepted");
    }
}
