package com.myriad.character.skills.sulan.rework;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.InputFailure;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Q: 疾风突刺 — manual 9-block dash; passing a Wind Eye detonates the first eye for a 3.2-block vortex slash and 80% CD refund. */
public final class GaleThrustSkill extends AbilitySkill {
    public static final int DASH_TICKS = 4, VORTEX_SLOW_TICKS = 20, MIN_REFUNDED_COOLDOWN_TICKS = 10;
    public static final double RANGE = 9, PATH_RADIUS = 1.5, VORTEX_RADIUS = 3.2, COOLDOWN_REFUND_RATE = .80;
    public static final float VORTEX_SLOW_RATE = .20f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(45, 16, .45f).segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula VORTEX_DAMAGE =
            AbilityDamageFormula.bonusPhysical(40, 14, .40f).segment("skill.myriad.damage.segment.splash", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, VORTEX_DAMAGE);
    }

    public GaleThrustSkill(Definition definition) {
        super(definition);
    }

    @Override public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        WindWalkingBladeSkill.trackSkillDash(c, phase);
        WindCastCues.dash(c, phase, direction);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.arc(c, c.player.position(), 1.4, 55);
    }

    @Override public boolean canRelease(Cast c) {
        return c.data.getBuff("g1_root") == 0;
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return InputFailure.ROOT;
    }

    @Override public void release(Cast c) {
        final boolean[] detonated = {false};
        c.actionDash(c.forward(RANGE), DASH_TICKS, PATH_RADIUS,
                (t, first) -> {
                    if (c.damage(t, DAMAGE.value(c), DAMAGE.kind())) WindVisuals.cut(c, t, .62, 55);
                },
                (from, to) -> {
                    if (!detonated[0]) tryDetonateEye(c, from, to, detonated);
                },
                () -> AbilityVisuals.burst(c, c.player.position(), .68),
                false, false);
    }

    private void tryDetonateEye(Cast c, Vec3 from, Vec3 to, boolean[] detonated) {
        WindEyes.Eye eye = WindEyes.findFirstOnSegment(c.player, from, to, WindEyes.TRIGGER_RADIUS, 0);
        if (eye == null || !WindEyes.detonate(c.player, eye.id())) return;
        detonated[0] = true;
        float vortexDmg = VORTEX_DAMAGE.value(c);
        for (var target : c.enemies(eye.pos(), VORTEX_RADIUS)) {
            c.damageRapid(target, vortexDmg, VORTEX_DAMAGE.kind());
            c.slow(target, VORTEX_SLOW_RATE, VORTEX_SLOW_TICKS);
        }
        WindVisuals.vortexDetonate(c, eye.pos(), VORTEX_RADIUS);
        int remaining = c.data.getCooldown(getId());
        if (remaining > 0) {
            int kept = Math.max(MIN_REFUNDED_COOLDOWN_TICKS, (int) Math.round(remaining * (1.0 - COOLDOWN_REFUND_RATE)));
            int next = Math.min(remaining, kept);
            c.data.setCooldown(getId(), next);
            if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
        }
    }
}
