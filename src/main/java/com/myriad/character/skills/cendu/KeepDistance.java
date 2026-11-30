package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import java.util.Map;

final class KeepDistance extends CenduSkill {
    KeepDistance(Definition definition) { super(definition); }

    private static int refund(int rank) { return 12 + 4 * (rank - 1); }
    @Override public Map<String, Number> descriptionFields(int rank) { return Map.of("refund", refund(rank) / 20.0); }
    @Override public void release(Cast c) {
        int remaining = c.data.getCooldown(YieldShore.ID);
        if (remaining <= 0) return;
        c.data.setCooldown(YieldShore.ID, Math.max(0, remaining - refund(c.rank)));
        CenduVfx.refund(c);
    }
}
