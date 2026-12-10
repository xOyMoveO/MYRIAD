package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;

public final class YieldShore extends CenduSkill {
    public static final String ID = "cendu_yield_shore";
    public static final double RETREAT_RANGE = 4.0;
    public static final int DASH_TICKS = 5, BUFFER_TICKS = 2;

    YieldShore(Definition definition) { super(definition); }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") <= 0; }

    @Override public void release(Cast c) {
        SpearCombat.sound(c, SoundEvents.PLAYER_ATTACK_SWEEP, .34f, 1.46f);
        c.actionGroundDash(SpearCombat.aimFlat(c).scale(-RETREAT_RANGE), DASH_TICKS, true, false,
                target -> CenduTideCrests.markYieldCompleted(c.player));
    }
}
