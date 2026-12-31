package com.myriad.game.ai.tactics;

import com.myriad.game.GlobalBalance;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.LaneSystem;
import com.myriad.player.LevelSystem;

/** Read-only opportunity costs. Never award income or infer a hidden last-hit window. */
final class AiLaneEconomy {
    private AiLaneEconomy() {}

    static double spacing(AiObservation obs, boolean exposed) {
        double close = obs.self().role().isRanged() ? 8.5 : exposed ? 7 : 2;
        if (!exposed || LaneSystem.MINION_REWARD_RADIUS <= close) return close;
        // Leave space for formation spread and a moving wave. A healthy carry
        // still needs to be close enough to secure the basic.
        return Math.max(close, Math.min(LaneSystem.MINION_REWARD_RADIUS - 4, obs.self().role().isRanged() ? 14 : 17));
    }

    record Wave(int sharedXp, int sharedGold, int lastHitGold) {
        // A full wave of extra gold can offset at most 30% of a wave of XP.
        // Ignore seat-specific catch-up and assistance on both sides of the estimate.
        double score(double xp, double gold, double missed, int level) {
            double extraGold = gold - missed * sharedGold;
            double goldWaves = extraGold / Math.max(1, lastHitGold);
            // At cap neither option can buy another level. Compare the net
            // gold in units of a last-hit wave, keeping travel and safety costs.
            if (level >= LevelSystem.ACTIVE_HERO_MAX_LEVEL) return goldWaves;
            return xp / Math.max(1, sharedXp) - missed + .30 * Math.clamp(goldWaves, -1, 1);
        }
    }

    static Wave wave(AiObservation obs) {
        var tempo = obs.arena().tempo();
        long elapsed = obs.arena().matchElapsedTicks();
        // Upgrade at most one slot of each kind, and only on released evidence.
        boolean siege = false, magic = false;
        for (var unit : obs.objectives()) {
            if (unit.faction() == obs.self().faction() || unit.health() <= 0) continue;
            if ("SIEGE".equals(unit.kind())) siege = true;
            if ("MAGIC".equals(unit.kind())) magic = true;
        }
        int xp = 0, gold = 0, lastHit = 0;
        for (int i = 0; i < LaneSystem.MELEE_PER_WAVE + LaneSystem.RANGED_PER_WAVE; i++) {
            var kind = i < LaneSystem.MELEE_PER_WAVE
                    ? (siege && i == 0 ? LaneSystem.Kind.SIEGE : LaneSystem.Kind.MELEE)
                    : (magic && i == LaneSystem.MELEE_PER_WAVE ? LaneSystem.Kind.MAGIC : LaneSystem.Kind.RANGED);
            xp += LaneSystem.minionReward(LaneSystem.minionBaseXp(kind), false, true, elapsed, tempo);
            int base = LaneSystem.minionBaseGold(kind, tempo);
            gold += GlobalBalance.goldIncome(LaneSystem.minionReward(base, false, false, elapsed, tempo));
            lastHit += GlobalBalance.goldIncome(LaneSystem.minionReward(base, true, false, elapsed, tempo));
        }
        return new Wave(xp, gold, lastHit);
    }

    static int campGold(AiObservation obs, MonsterType type) {
        var tempo = obs.arena().tempo();
        return GlobalBalance.goldIncome(tempo.supply().campGold(type.goldFor(tempo)));
    }

    static int campXp(AiObservation obs, MonsterType type) {
        var tempo = obs.arena().tempo();
        return tempo.supply().campXp(type.xpFor(tempo));
    }
}
