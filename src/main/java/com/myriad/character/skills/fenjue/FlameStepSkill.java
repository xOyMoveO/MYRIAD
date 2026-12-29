package com.myriad.character.skills.fenjue;

import com.myriad.character.skills.fenjue.vfx.FlameStepVfx;
import com.myriad.character.skills.fenjue.vfx.FlameRouteVfx;
import com.myriad.character.skills.fenjue.vfx.FlameTrails;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.InputFailure;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * W: 炎步 — 0 mana, +25 heat. 8-block dash leaving a real 3s Flame Trail (slow + DoT).
 * In Red Blade (>=50), upgrades to Magma Trail (30% slow, +50% DoT), triggers a 3-block finish ring,
 * and grants +15% move speed for 2s on hitting an enemy hero.
 */
public final class FlameStepSkill extends AbilitySkill {
    public static final int DASH_TICKS = 6, HEAT_GAIN = 25, RED_HASTE_TICKS = 40;
    public static final double DISTANCE = 8, PATH_RADIUS = 1.2, RED_FINISH_RADIUS = 3.0;
    public static final float RED_HASTE_RATE = 0.15f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(40, 14, .40f).segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula TRAIL_DAMAGE =
            AbilityDamageFormula.bonusPhysical(16, 6, .15f)
                    .segment("skill.myriad.damage.segment.pulse", FlameTrails.DURATION_TICKS / FlameTrails.PULSE_INTERVAL_TICKS);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, TRAIL_DAMAGE);
    }

    public FlameStepSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void present(Cast c) {
        AbilityVisuals.burst(c, c.player.position(), .8);
    }

    @Override public boolean canRelease(Cast c) {
        return FurnaceHeat.canCastMinor(c.player) && c.data.getBuff("g1_root") == 0;
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return c.data.getBuff("g1_root") > 0 ? InputFailure.ROOT : InputFailure.CHANNEL;
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        boolean redBlade = FurnaceHeat.spendRedBladeAndAddHeat(c.player, HEAT_GAIN);
        if (redBlade) {
            FurnaceHeat.markHotCast(c.player, c.castId());
        }
        Vec3 startPos = c.player.position();
        Vec3 delta = c.forward(DISTANCE);
        boolean begins = AbilityTargeting.clearSweep(c.player, delta.scale(1.0 / DASH_TICKS));
        if (begins) {
            FlameStepVfx.follow(c, 0);
            FlameStepAudio.start(c);
        }
        Set<UUID> hitTargets = new HashSet<>();
        float dashDmg = DAMAGE.value(c);
        float trailTickDmg = TRAIL_DAMAGE.value(c);

        c.actionDash(delta, DASH_TICKS, PATH_RADIUS,
                (t, first) -> {
                    hitTargets.add(t.getUUID());
                    c.damage(t, dashDmg, DAMAGE.kind());
                    if (redBlade && c.hero(t)) {
                        c.haste(RED_HASTE_RATE, RED_HASTE_TICKS);
                    }
                },
                () -> {
                    Vec3 endPos = c.player.position();
                    Vec3 trailEnd = startPos.distanceToSqr(endPos) < 0.25
                            ? startPos.add(delta.normalize().scale(1.5))
                            : endPos;
                    boolean interrupted = !AbilityRuntime.valid(c.player) || c.data.getBuff("g1_stun") > 0
                            || c.data.getBuff("g1_root") > 0;
                    if (begins && interrupted) AbilityVisuals.cancelSkill(c);
                    FlameTrails.spawn(c, startPos, trailEnd, redBlade, trailTickDmg);
                    if (!begins || interrupted) return;
                    if (redBlade) {
                        AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, endPos, endPos,
                                RED_FINISH_RADIUS, FlameRouteVfx.LAND, 7, false);
                        for (var target : c.enemies(endPos, RED_FINISH_RADIUS)) {
                            if (hitTargets.add(target.getUUID())) {
                                c.damage(target, dashDmg, DAMAGE.kind());
                                if (c.hero(target)) {
                                    c.haste(RED_HASTE_RATE, RED_HASTE_TICKS);
                                }
                            }
                        }
                    }
                    var from = c.player.getEyePosition();
                    AbilityVisuals.emit(c, AbilityVfxGeometry.ARC, from, from.add(delta.normalize()), 2.2, 1, 8, false);
                    FlameStepAudio.finish(c);
                }, false, false);

        if (begins) {
            c.whileActive(24, age -> {
                if (!AbilityRuntime.moving(c.player)) return false;
                if (age > 0 && age % 2 == 0) FlameStepVfx.follow(c, 2);
                return true;
            });
        }
    }
}
