package com.myriad.character.skills.fenjue;

import com.myriad.character.skills.fenjue.vfx.FlameSkillPresentation;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.network.payload.FlameSkillViewPayload;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/**
 * R-B: 赤焰战甲 — 0 mana, allowed during Overheat.
 * Grants a 5s bonus-AD shield that pulses 3.5-block physical AoE + 20% slow every 1s while active (up to 4 pulses).
 * Normal (<50): pushes heat directly to 50 (Red Blade).
 * Red Blade or Overheat: clears Overheat, grants +30% shield, and locks heat at 75 (state=3) for 5s (100t)
 * where Q/W/E all receive Red Blade effects and cannot Overheat.
 */
public final class FlameArmorSkill extends AbilitySkill {
    public static final int SHIELD_TICKS = 100, PULSE_TICKS = 20, LAST_PULSE_TICK = SHIELD_TICKS - PULSE_TICKS,
            SLOW_TICKS = 24, LOCK_HEAT = FurnaceHeat.LOCKED_RED_HEAT, LOCK_TICKS = FurnaceHeat.LOCKED_RED_TICKS;
    public static final double RADIUS = 3.5;
    public static final float SLOW_RATE = 0.20f, ENHANCED_SHIELD_MULTIPLIER = 1.30f;

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.BONUS_PHYSICAL, 180f, 75f, .75f);

    @Override public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(32, 14, .22f).segment("skill.myriad.damage.segment.shield_pulse", 4);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public FlameArmorSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void present(Cast c) {
        AbilityVisuals.seal(c, c.player.position(), RADIUS, false);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        boolean hot = FurnaceHeat.isRedBlade(c.player) || FurnaceHeat.isOverheated(c.player);
        if (hot) {
            FurnaceHeat.markHotCast(c.player, c.castId());
            FurnaceHeat.lockRedBlade(c.player, LOCK_TICKS);
        } else {
            FurnaceHeat.setHeat(c.player, FurnaceHeat.RED_BLADE_THRESHOLD);
        }

        FlameMajorAudio.armor(c);
        FlameSkillPresentation.play(c, FlameSkillViewPayload.ARMOR, 18);
        float shieldAmount = SHIELD.value(c) * (hot ? ENHANCED_SHIELD_MULTIPLIER : 1.0f);
        c.shield(c.player, shieldAmount, SHIELD_TICKS);
        c.buff(getId(), SHIELD_TICKS);
        if (hot) {
            AbilityVisuals.following(c, AbilityVfxGeometry.SHIELD, c.player, .75, 1, 10);
        }

        // Separate shield-shell / burn-pulse exit from the 100-tick locked furnace core.
        c.whileActive(SHIELD_TICKS, age -> {
            if (age > 0 && age < SHIELD_TICKS && !c.ownShield(c.player)) {
                AbilityVisuals.cancelSkill(c);
                FlameMajorAudio.armorBreak(c);
                return false;
            }
            if (hot && age > 0 && age % 6 == 0 && c.ownShield(c.player)) {
                AbilityVisuals.following(c, AbilityVfxGeometry.SHIELD, c.player, .75, 1, 8);
            }
            return true;
        });

        float pulseDmg = DAMAGE.value(c);
        c.repeat(LAST_PULSE_TICK, PULSE_TICKS, i -> {
            if (c.ownShield(c.player)) {
                Vec3 at = c.player.position();
                c.pulse(at, RADIUS, pulseDmg, DAMAGE.kind());
                for (var enemy : c.enemies(at, RADIUS)) {
                    c.slow(enemy, SLOW_RATE, SLOW_TICKS);
                }
            }
        });
    }
}
