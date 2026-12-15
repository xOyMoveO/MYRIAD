package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import net.minecraft.world.phys.Vec3;

abstract class CrossingUltimate extends CenduSkill {
    public static final int LOCK_TICKS = 5;

    CrossingUltimate(Definition definition) { super(definition); }

    @Override public void preparing(Cast c) {
        CenduTideCrests.lock(c);
        c.memory().point = null;
        CenduVfx.charge(c, SpearCombat.aimFlat(c), .36, commitWindupTicks() - 1);
    }

    @Override public final void windupPose(Cast c, boolean winding) {
        if (!winding) { AbilityVisuals.cancelSkill(c); return; }
        if (c.memory().point == null && c.windupProgress() * commitWindupTicks() + 1e-5 >= commitWindupTicks() - LOCK_TICKS)
            c.memory().point = SpearCombat.aimFlat(c);
        preview(c, heading(c));
    }

    final Vec3 heading(Cast c) { return c.memory().point == null ? SpearCombat.aimFlat(c) : c.memory().point; }

    abstract void preview(Cast c, Vec3 heading);
}
