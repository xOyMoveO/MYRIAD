package com.myriad.game.match;

import com.myriad.game.ai.engine.AiMicroEngine.Decision;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import java.util.*;

/** Observation is one-way. Only the requested tactical variant can change a decision. */
public final class ExperimentActions {
    private static final Map<UUID,ExperimentActions> BY_ID = new HashMap<>();
    private static final Map<AiHeroCombatRouter,ExperimentActions> BY_ROUTER = new IdentityHashMap<>();
    private final String strategy;
    private final Map<String,Integer> accepted = new TreeMap<>(), rejected = new TreeMap<>();
    private int engageCalls, changedCalls;

    public ExperimentActions(UUID id, AiHeroCombatRouter router, String strategy) {
        this.strategy = strategy;
        BY_ID.put(id,this);
        BY_ROUTER.put(router,this);
    }

    public int casts() { return accepted.entrySet().stream().filter(e->e.getKey().startsWith("skill_")).mapToInt(Map.Entry::getValue).sum(); }
    public static void clear() { BY_ID.clear(); BY_ROUTER.clear(); }

    public static void record(UUID id, String kind, int slot, boolean ok) {
        var sample = BY_ID.get(id);
        if (sample != null) (ok ? sample.accepted : sample.rejected).merge(kind+"_"+slot,1,Integer::sum);
    }

    public static Decision stance(AiHeroCombatRouter router, Decision intent) {
        var sample = BY_ROUTER.get(router);
        if (sample == null || intent == null || intent.stance()!=Stance.ENGAGE) return intent;
        sample.engageCalls++;
        if (!sample.strategy.equals("poke")) return intent;
        sample.changedCalls++;
        return new Decision(Stance.POKE,intent.focusEnemyId(),intent.protectAllyId(),intent.moveGoal(),
                intent.aimPoint(),intent.aimVelocity(),false,intent.blindCastOpportunity(),intent.protectConcealment());
    }
}
