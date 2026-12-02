package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import java.util.List;

final class BraceShore extends CenduSkill {
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 45, 17, .25f);

    BraceShore(Definition definition) { super(definition); }
    @Override public List<SupportAmount> supportAmounts() { return List.of(SHIELD); }
    @Override public void release(Cast c) { c.shield(c.player, SHIELD.value(c), 30); }
}
