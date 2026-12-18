package com.myriad.character.skills.fenjue;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.combat.DamageCalc.Kind;
import java.util.List;

/**
 * Passive B: 焚天战意 — basic attacks against enemy heroes deal bonus physical damage per 20 heat (up to 5 tiers).
 * During Overheat, grants +15% move speed, 15% non-true damage reduction, and widens Molten Cleave to 3.2 blocks
 * with bonus physical damage.
 */
public final class BurningLastStandSkill extends AbilitySkill {
    public static final int HEAT_STEP = 20, MAX_TIERS = 5;
    public static final float OVERHEAT_HASTE_RATE = 0.15f;
    public static final double OVERHEAT_DAMAGE_TAKEN = 0.85, OVERHEAT_CLEAVE_RADIUS = 3.2;

    private static final AbilityDamageFormula HEAT_BASIC_DAMAGE =
            AbilityDamageFormula.fixed(Kind.PHYSICAL, 4f, 1.5f)
                    .segment("skill.myriad.damage.segment.bonus_basic", MAX_TIERS);
    private static final AbilityDamageFormula OVERHEAT_CLEAVE_BONUS =
            AbilityDamageFormula.bonusPhysical(25f, 10f, .25f)
                    .segment("skill.myriad.damage.segment.splash", 1);

    public static float overheatBonusDamage(int rank, float bonusAD) {
        return OVERHEAT_CLEAVE_BONUS.value(Math.max(1, rank), 0, 0, bonusAD, 0);
    }

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(HEAT_BASIC_DAMAGE, OVERHEAT_CLEAVE_BONUS);
    }

    public BurningLastStandSkill(Definition definition) {
        super(definition);
    }

    public static int tiers(int heat) {
        return Math.clamp(heat / HEAT_STEP, 0, MAX_TIERS);
    }

    @Override public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic() || !h.direct()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        if (!c.hero(h.target())) return;
        int tiers = tiers(FurnaceHeat.heat(h.player()));
        if (tiers > 0) {
            if (!FurnaceHeat.isOverheated(h.player())) {
                FurnaceFeedback.sparks(h.player(), h.target(), net.minecraft.core.particles.ParticleTypes.FLAME, tiers, .18);
            }
            FurnaceFeedback.bonusHit(c, h.target(), HEAT_BASIC_DAMAGE.value(c) * tiers);
        }
    }

    @Override public double incomingMultiplier(Cast c) {
        return FurnaceHeat.isOverheated(c.player) ? OVERHEAT_DAMAGE_TAKEN : 1.0;
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
