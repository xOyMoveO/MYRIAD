package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import net.minecraft.world.phys.Vec3;

abstract class CrossingUltimate extends CenduSkill {
    CrossingUltimate(Definition definition) { super(definition); }

    @Override public void preparing(Cast c) {
        CenduTideCrests.lock(c);
        c.memory().point = null;
        CenduVfx.charge(c, SpearCombat.aimFlat(c), .36, commitWindupTicks() - 1);
    }

    @Override public final void windupPose(Cast c, boolean winding) {
        if (!winding) { AbilityVisuals.cancelSkill(c); return; }
        if (c.windupProgress() * commitWindupTicks() < commitWindupTicks() - 5) return;
        if (c.memory().point == null) c.memory().point = SpearCombat.aimFlat(c);
        preview(c, c.memory().point);
    }

    final Vec3 heading(Cast c) { return c.memory().point == null ? SpearCombat.aimFlat(c) : c.memory().point; }

    abstract void preview(Cast c, Vec3 heading);
}
