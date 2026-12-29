package com.myriad.character.skills.fenjue;

import com.myriad.character.skills.fenjue.vfx.FlameMajorVfx;
import com.myriad.character.skills.fenjue.vfx.FlameSkillPresentation;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.InputFailure;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/**
 * E-B: 焚诀爆发 — 0 mana. 0.55s (11 action ticks) mobile windup (25% walk speed, interruptible).
 * Normal (<50): +30 heat, 6-block shockwave.
 * Red Blade (>=50): vents heat to 0 (preventing Overheat), +6% damage per 10 heat vented (max +54%),
 * expands radius to 7 blocks, and slows enemies within inner 3.8 blocks by 40% for 1.5s.
 */
public final class FlameBurstSkill extends AbilitySkill {
    public static final int WINDUP_TICKS = 11, HEAT_GAIN_NORMAL = 30, VENT_HEAT_STEP = 10, INNER_SLOW_TICKS = 30;
    public static final float WINDUP_MOVE_RATE = .25f, INNER_SLOW_RATE = .40f;
    public static final double RADIUS = 6, RED_RADIUS = 7, INNER_SLOW_RADIUS = 3.8,
            VENT_BONUS_PER_STEP = .06, VENT_MAX_BONUS = .54;

    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(95, 26, .55f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public FlameBurstSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public boolean canRelease(Cast c) {
        return FurnaceHeat.canCastMinor(c.player);
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return InputFailure.CHANNEL;
    }

    @Override public void present(Cast c) {
        c.whileActive(WINDUP_TICKS * 4, age -> {
            if (!AbilityRuntime.channeling(c.player)) return false;
            if (age % 3 == 0) {
                boolean red = FurnaceHeat.isRedBlade(c.player);
                double previewRadius = red ? RED_RADIUS : RADIUS;
                Vec3 pos = c.player.position();
                AbilityVisuals.emit(c, AbilityVfxGeometry.CHARGE, pos.add(0, .04, 0), pos.add(c.forward(1)),
                        previewRadius, red ? 1 : 0, 4, false);
                AbilityVisuals.emit(c, AbilityVfxGeometry.SEAL, pos.add(0, .055, 0), pos.add(c.forward(1)),
                        previewRadius, red ? FlameMajorVfx.WARN_RED : FlameMajorVfx.WARN_NORMAL, 4, false);
            }
            return true;
        });
    }

    @Override public void release(Cast c) {
        FurnaceHeat.touch(c.player);
        FlameMajorAudio.burstCharge(c);
        FlameSkillPresentation.mobileBurst(c, () -> {
            c.offensiveAction();
            FlameMajorAudio.burstRelease(c);
            Vec3 center = c.player.position();
            if (FurnaceHeat.isRedBlade(c.player)) {
                FurnaceHeat.markHotCast(c.player, c.castId());
                int vented = FurnaceHeat.ventHeat(c.player, true);
                double bonus = Math.min(VENT_MAX_BONUS, Math.floor(vented / (double) VENT_HEAT_STEP) * VENT_BONUS_PER_STEP);
                float dmg = (float) (DAMAGE.value(c) * (1.0 + bonus));
                c.area(center, RED_RADIUS, dmg, DAMAGE.kind());
                AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, center.add(0, .06, 0), center.add(c.forward(1)),
                        INNER_SLOW_RADIUS, FlameMajorVfx.WARN_RED, 8, false);
                for (var enemy : c.enemies(center, INNER_SLOW_RADIUS)) {
                    c.slow(enemy, INNER_SLOW_RATE, INNER_SLOW_TICKS);
                }
            } else {
                FurnaceHeat.addHeat(c.player, HEAT_GAIN_NORMAL);
                c.area(center, RADIUS, DAMAGE.value(c), DAMAGE.kind());
            }
        });
    }
}
