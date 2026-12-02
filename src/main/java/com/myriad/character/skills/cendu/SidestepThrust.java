package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import java.util.List;

final class SidestepThrust extends CenduSkill {
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(105, 20, .50f);

    SidestepThrust(Definition definition) { super(definition); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") <= 0; }

    @Override public void release(Cast c) {
        Vec3 forward = SpearCombat.aimFlat(c);
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        double side = c.player.getLastClientMoveIntent().dot(right) < -.01 ? -1 : 1;
        SpearCombat.sound(c, SoundEvents.PLAYER_ATTACK_SWEEP, .35f, 1.36f);
        // Let the post-sidestep look update arrive before committing the thrust direction.
        c.actionGroundDash(right.scale(3 * side), 5, false, false,
                ignored -> c.actionLater(1, () -> thrustFromCurrentView(c)));
    }

    private void thrustFromCurrentView(Cast c) {
        if (!canRelease(c) || c.data.getBuff("g1_stun") > 0) return;
        SpearCombat.thrust(c, c.player.getLookAngle(), 4.5, DAMAGE, false,
                hit -> SpearCombat.hit(c, hit, DAMAGE, false), null);
    }
}
