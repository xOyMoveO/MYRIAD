package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import java.util.List;

public final class SidestepThrust extends CenduSkill {
    public static final String ID = "cendu_sidestep_thrust";
    public static final float EVADE_REFUND = .40f;
    public static final int EVADE_GAIN = 3, ANGLE = 30;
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
        double intent = c.player.getLastClientMoveIntent().dot(forward);
        Vec3 direction = right.scale(side);
        if (Math.abs(intent) > .01)
            direction = direction.add(forward.scale(Math.copySign(Math.tan(Math.toRadians(ANGLE)), intent))).normalize();
        c.actionGroundDash(direction.scale(STEP_RANGE), STEP_TICKS, false, false,
                ignored -> thrustFromCurrentView(c));
    }

    private void thrustFromCurrentView(Cast c) {
        if (!canRelease(c) || c.data.getBuff("g1_stun") > 0) return;
        SpearCombat.thrust(c, c.player.getLookAngle(), THRUST_RANGE, DAMAGE, false, hit -> {
            var zone=TideRange.thrust(hit.distance(),true,false);
            boolean tip=zone!=TideRange.Zone.SHAFT;
            if (!SpearCombat.hit(c, hit, DAMAGE, zone) || !c.hero(hit.target())) return;
            if (tip) {
                boolean evaded = TideEvasion.counter(c, hit.target());
                CenduTideCrests.onTipHit(c, hit.target(), true, evaded ? EVADE_GAIN : CREST_GAIN,zone==TideRange.Zone.PERFECT);
                int remaining = c.data.getCooldown(getId());
                if (remaining > 0) {
                    c.data.setCooldown(getId(), Math.max(0, remaining - Math.round(remaining * (evaded ? EVADE_REFUND : TIP_COOLDOWN_REFUND))));
                    CenduVfx.refund(c);
                }
            } else {
                CenduTideCrests.onShaftHit(c, hit.target(), true);
            }
        }, null);
    }
}
