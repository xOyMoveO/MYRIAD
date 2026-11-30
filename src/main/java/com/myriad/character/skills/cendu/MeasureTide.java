package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.rework.FirstGroupSkills;
import java.util.List;

final class MeasureTide extends CenduSkill {
    private static final AbilityDamageFormula SHAFT = AbilityDamageFormula.bonusPhysical(75, 15, .30f)
            .segment("damage.myriad.cendu.shaft", 1);
    private static final AbilityDamageFormula TIP = SHAFT.scaled(1.4f).segment("damage.myriad.cendu.tip", 1);

    MeasureTide(Definition definition) { super(definition); }

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(SHAFT, TIP); }
    @Override public int commitWindupTicks() { return 4; }
    @Override public void preparing(Cast c) {
        c.memory().point = c.player.getLookAngle();
        CenduVfx.charge(c, c.memory().point, .21, 5);
    }
    @Override public boolean bufferDuringMotion(Cast c) { return canRelease(c) && c.bufferFromGroundMotion(YieldShore.ID, 2); }

    @Override public void release(Cast c) {
        AbilityVisuals.cancelSkill(c);
        SpearCombat.thrust(c, c.memory().point, 4.8, SHAFT, true, hit -> {
            boolean tip = hit.distance() >= 3.4;
            if (!SpearCombat.hit(c, hit, tip ? TIP : SHAFT, tip) || !c.hero(hit.target())) return;
            var passive = FirstGroupSkills.node(role(), tip ? 0 : 1);
            if (c.data.skillLevel(passive.getId()) > 0) passive.release(AbilityRuntime.context(c.player, passive));
        }, null);
    }

    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) AbilityVisuals.cancelSkill(c);
    }
}
