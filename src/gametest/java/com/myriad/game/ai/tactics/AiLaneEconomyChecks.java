package com.myriad.game.ai.tactics;

import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.arena.MonsterType;
import net.minecraft.gametest.framework.GameTestHelper;

/** Compare unassisted camp and lane choices in the same public V3 observation. */
public final class AiLaneEconomyChecks {
    private AiLaneEconomyChecks() {}

    public static void verify(GameTestHelper h, AiObservation start, AiObservation mid, AiObservation siege) {
        var opening = AiLaneEconomy.wave(start);
        var normal = AiLaneEconomy.wave(mid);
        var special = AiLaneEconomy.wave(siege);
        h.assertTrue(opening.sharedXp() == 252 && opening.sharedGold() == 20 && opening.lastHitGold() == 84,
                "35s ordinary V3 wave: nearby vs last hit, after per-unit rounding");
        h.assertTrue(normal.sharedXp() == 374 && normal.sharedGold() == 28,
                "10min: use current lane growth before comparing a trip");
        h.assertTrue(special.sharedXp() > normal.sharedXp() && special.sharedGold() > normal.sharedGold(),
                "observed siege and magic minions replace ordinary slots");
        var hare = MonsterType.CHERRY_FROST_HARE;
        var jade = MonsterType.CHERRY_JADE_BEAST;
        int xp = AiLaneEconomy.campXp(mid, hare), gold = AiLaneEconomy.campGold(mid, hare);
        h.assertTrue(xp == 192 && gold == 45 && AiLaneEconomy.campXp(mid, jade) == 349
                        && AiLaneEconomy.campGold(mid, jade) == 154,
                "camp comparison uses the same V3 supply and income scales as the lane");
        h.assertTrue(normal.score(0, 154, 1, 20) == normal.score(900, 154, 1, 20)
                        && normal.score(0, 154, 1, 20) > normal.score(2 * xp, 2 * gold, 1, 20)
                        && normal.score(0, 0, 1, 20) < 0,
                "max-level seats consider net gold rather than unused experience");
        h.assertTrue(normal.score(2 * xp, 2 * gold, 1, 10) > normal.score(2 * xp, gold, 1, 10)
                        && normal.score(2 * xp, 2 * gold, 1, 10) > special.score(2 * xp, 2 * gold, 1, 10)
                        && normal.score(normal.sharedXp(), normal.sharedGold(), 1, 10) == 0,
                "both receipts count, a richer defended wave costs more, equal income breaks even");
    }
}
