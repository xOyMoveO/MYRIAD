package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;

final class YieldShore extends CenduSkill {
    static final String ID = "cendu_yield_shore";

    YieldShore(Definition definition) { super(definition); }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") <= 0; }

    @Override public void release(Cast c) {
        SpearCombat.sound(c, SoundEvents.PLAYER_ATTACK_SWEEP, .34f, 1.46f);
        c.actionGroundDash(SpearCombat.aimFlat(c).scale(-4), 5, true, false, target -> {});
    }
}
