package com.myriad.game.ai.tactics;

import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.LaneSystem;

/** Read-only opportunity costs. Never award income or infer a hidden last-hit window. */
final class AiLaneEconomy {
    private AiLaneEconomy() {}

    // Older lane implementations expose no radius. On those builds keep the
    // close formation rather than promising an unverified long-range share.
    private static final double REWARD_RADIUS = publishedRadius();

    private static double publishedRadius() {
        try {
            return LaneSystem.class.getField("MINION_REWARD_RADIUS").getDouble(null);
        } catch (NoSuchFieldException unavailable) {
            return 0;
        } catch (IllegalAccessException invalid) {
            throw new IllegalStateException(invalid);
        }
    }

    static double spacing(AiObservation obs, boolean exposed) {
        double close = obs.self().role().isRanged() ? 8.5 : exposed ? 7 : 2;
        if (!exposed || REWARD_RADIUS <= close) return close;
        // Leave space for formation spread and a moving wave. A healthy carry
        // still needs to be close enough to secure the basic.
        return Math.max(close, Math.min(REWARD_RADIUS - 4, obs.self().role().isRanged() ? 14 : 17));
    }

    static int sharedWaveXp(AiObservation obs) {
        var tempo = obs.arena().tempo();
        long elapsed = obs.arena().matchElapsedTicks();
        return LaneSystem.MELEE_PER_WAVE * sharedXp(LaneSystem.Kind.MELEE, tempo, elapsed)
                + LaneSystem.RANGED_PER_WAVE * sharedXp(LaneSystem.Kind.RANGED, tempo, elapsed);
    }

    private static int sharedXp(LaneSystem.Kind kind, MatchTempo tempo, long elapsed) {
        return LaneSystem.minionReward(LaneSystem.minionBaseXp(kind), false, true, elapsed, tempo);
    }

    static int campXp(AiObservation obs, MonsterType type) {
        return obs.arena().tempo().supply().campXp(type.getXp());
    }
}
