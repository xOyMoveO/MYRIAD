package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import java.util.List;

public final class SidestepThrust extends CenduSkill {
    public static final double STEP_RANGE = 3.0, THRUST_RANGE = 4.5, TIP_START = 3.1;
    public static final int STEP_TICKS = 5, CREST_GAIN = 2;
    public static final float TIP_COOLDOWN_REFUND = 0.30f;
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
        c.actionGroundDash(right.scale(STEP_RANGE * side), STEP_TICKS, false, false,
                ignored -> c.actionLater(1, () -> thrustFromCurrentView(c)));
    }

    private void thrustFromCurrentView(Cast c) {
        if (!canRelease(c) || c.data.getBuff("g1_stun") > 0) return;
        Vec3 from = c.player.getEyePosition().add(0, -.12, 0);
        SpearCombat.thrust(c, c.player.getLookAngle(), THRUST_RANGE, DAMAGE, false, hit -> {
            boolean tip = Math.max(hit.distance(), hit.target().getBoundingBox().getCenter().distanceTo(from)) >= TIP_START;
            if (!SpearCombat.hit(c, hit, DAMAGE, tip) || !c.hero(hit.target())) return;
            if (tip) {
                CenduTideCrests.onTipHit(c, hit.target(), true, CREST_GAIN);
                int remaining = c.data.getCooldown(getId());
                if (remaining > 0) {
                    c.data.setCooldown(getId(), Math.max(0, remaining - Math.round(remaining * TIP_COOLDOWN_REFUND)));
                    CenduVfx.refund(c);
                }
            } else {
                CenduTideCrests.onShaftHit(c, hit.target(), true);
            }
        }, null);
    }
}
