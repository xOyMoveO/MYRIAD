package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.combat.InputFailure;

abstract class CenduSkill extends AbilitySkill {
    CenduSkill(Definition definition) { super(definition); }

    @Override public boolean hasOwnCastSound() { return true; }
    @Override public boolean canRelease(Cast c) { return CenduRework.holdsSpear(c.player); }
    @Override public boolean motionAvailable(Cast c) { return CenduRework.holdsSpear(c.player); }

    @Override public InputFailure releaseRejection(Cast c) {
        return c.data.getBuff("g1_root") > 0 ? InputFailure.ROOT : super.releaseRejection(c);
    }
}
