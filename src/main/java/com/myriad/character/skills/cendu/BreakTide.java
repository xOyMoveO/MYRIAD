package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import java.util.List;

final class BreakTide extends CrossingUltimate {
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(175, 55, .75f);

    BreakTide(Definition definition) { super(definition); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }
    @Override public int commitWindupTicks() { return 13; }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") <= 0; }

    @Override void preview(Cast c, Vec3 heading) {
        var from = c.player.position().add(0, .12, 0);
        AbilityVisuals.beam(c, from, SpearCombat.reach(c, from, from.add(heading.scale(10.4))), .18);
    }

    @Override public void release(Cast c) {
        Vec3 heading = heading(c);
        SpearCombat.sound(c, SoundEvents.PLAYER_ATTACK_SWEEP, .65f, .92f);
        c.actionGroundDash(heading.scale(6), 8, false, true, target -> SpearCombat.thrust(c, heading, 4.4,
                DAMAGE, true, (hit, distance) -> SpearCombat.hit(c, hit, DAMAGE, true), target));
    }
}
