package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import java.util.Map;

public final class KeepDistance extends CenduSkill {
    public static final float BASIC_REFUND=.5f, BASIC_PERFECT=.75f, SKILL_PERFECT=1.25f;
    public static final int BASE_REFUND_TICKS = 12, RANK_REFUND_TICKS = 4;
    KeepDistance(Definition definition) { super(definition); }

    public static int refund(int rank) { return BASE_REFUND_TICKS + RANK_REFUND_TICKS * (rank - 1); }
    @Override public Map<String, Number> descriptionFields(int rank) { return Map.of("refund", refund(rank) / 20.0); }
    @Override public void release(Cast c) {
        refund(c,false,false);
    }

    static void refund(Cast c,boolean basic,boolean perfect) {
        int remaining = c.data.getCooldown(YieldShore.ID);
        if (remaining <= 0) return;
        float factor=basic ? (perfect ? BASIC_PERFECT : BASIC_REFUND) : (perfect ? SKILL_PERFECT : 1);
        c.data.setCooldown(YieldShore.ID, Math.max(0, remaining - Math.round(refund(c.rank)*factor)));
        CenduVfx.refund(c);
    }
}
