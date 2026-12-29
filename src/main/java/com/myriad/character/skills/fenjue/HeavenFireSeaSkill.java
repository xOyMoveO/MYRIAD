package com.myriad.character.skills.fenjue;

import com.myriad.character.skills.fenjue.vfx.FlameMajorVfx;
import com.myriad.character.skills.fenjue.vfx.FlameSkillPresentation;
import com.myriad.character.skills.fenjue.vfx.FlameTrails;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.network.payload.FlameSkillViewPayload;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * R-A: 焚天火海 — 0 mana, allowed during Overheat.
 * Normal (<50): +30 heat, 5-block leap impact + 4s Fire Sea + auto-ignites nearby W Flame Trails.
 * Red Blade (50-99): vents heat to 0, +25% landing damage, 6-block sea, 40% slow (1.5s).
 * Overheat (100): immediately clears Overheat & vents to 0, +45% landing damage, 6-block sea, 0.6s stun.
 */
public final class HeavenFireSeaSkill extends AbilitySkill {
    public static final int FIELD_TICKS = 80, PULSE_TICKS = 20, FLIGHT_TICKS = 18,
            HEAT_GAIN_NORMAL = 30, RED_SLOW_TICKS = 30, OVERHEAT_STUN_TICKS = 12;
    public static final double RANGE = 14, MIN_HEIGHT = 5, IMPACT_RADIUS = 5, ENHANCED_RADIUS = 6;
    public static final float RED_LANDING_BONUS = 0.25f, OVERHEAT_LANDING_BONUS = 0.45f, RED_SLOW_RATE = 0.40f;

    private static final AbilityDamageFormula LANDING =
            AbilityDamageFormula.bonusPhysical(135, 60, .75f).segment("skill.myriad.damage.segment.landing", 1);
    private static final AbilityDamageFormula PULSE =
            AbilityDamageFormula.bonusPhysical(30, 13, .18f).segment("skill.myriad.damage.segment.pulse", 4);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(LANDING, PULSE);
    }

    /** Compensate a downhill landing so the takeoff-relative midpoint still reaches at least five blocks. */
    public static double arcHeight(Vec3 origin, Vec3 destination) {
        return MIN_HEIGHT + Math.max(0, origin.y - destination.y) * .5;
    }

    public HeavenFireSeaSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void present(Cast c) {
        // Persistent landing outline is emitted in release() so it survives slow-time flight and clears on impact/cancel.
    }

    @Override public boolean requiresStandingPoint() { return true; }

    @Override public boolean needsPoint() { return true; }

    @Override public double pointRange(Cast c) { return RANGE; }

    @Override public double previewRadius(Cast c) {
        return (FurnaceHeat.isRedBlade(c.player) || FurnaceHeat.isOverheated(c.player)) ? ENHANCED_RADIUS : IMPACT_RADIUS;
    }

    @Override public boolean canRelease(Cast c) {
        return c.data.getBuff("g1_root") == 0 && c.point != null
                && AbilityTargeting.clearArc(c.player, c.point, FLIGHT_TICKS, arcHeight(c.player.position(), c.point));
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        boolean wasOverheat = FurnaceHeat.isOverheated(c.player);
        boolean wasRedBlade = FurnaceHeat.isRedBlade(c.player);
        if (wasOverheat || wasRedBlade) {
            FurnaceHeat.markHotCast(c.player, c.castId());
            FurnaceHeat.ventHeat(c.player, false);
        } else {
            FurnaceHeat.addHeat(c.player, HEAT_GAIN_NORMAL);
        }

        double radius = (wasOverheat || wasRedBlade) ? ENHANCED_RADIUS : IMPACT_RADIUS;
        float landingDmg = LANDING.value(c) * (wasOverheat ? (1.0f + OVERHEAT_LANDING_BONUS)
                : wasRedBlade ? (1.0f + RED_LANDING_BONUS) : 1.0f);
        float pulseDmg = PULSE.value(c);
        float trailDmg = FlameSlashSkill.trailDetonateDamage(c);

        Vec3 at = c.point;
        int landingOutline = FlameTrails.nextVisualId();
        int outlineSignal = wasOverheat ? FlameMajorVfx.WARN_OVERHEAT
                : wasRedBlade ? FlameMajorVfx.WARN_RED : FlameMajorVfx.WARN_NORMAL;
        AbilityVisuals.groundSeal(c, at, radius, outlineSignal, 120, landingOutline);
        FlameMajorAudio.seaJump(c);
        int gesture = FlameSkillPresentation.play(c, FlameSkillViewPayload.SEA_FLIGHT, 32);
        boolean[] landedOnce = {false};

        c.actionLeap(at, FLIGHT_TICKS, arcHeight(c.player.position(), at), () -> {
            landedOnce[0] = true;
            AbilityVisuals.finishFlight(c, landingOutline);
            FlameSkillPresentation.play(c, FlameSkillViewPayload.SEA_LAND, 10, gesture);
            Vec3 landed = c.player.position();
            FlameMajorAudio.seaImpact(c, landed);
            AbilityVisuals.field(c, landed, radius, FIELD_TICKS);
            Set<UUID> struck = new HashSet<>();
            for (var enemy : c.enemies(landed, radius)) struck.add(enemy.getUUID());
            c.area(landed, radius, landingDmg, LANDING.kind());
            if (wasOverheat) {
                AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, landed.add(0, .06, 0), landed.add(c.forward(1)),
                        radius, FlameMajorVfx.WARN_OVERHEAT, 10, false);
                FlameMajorAudio.seaOverheatStun(c, landed);
                for (var enemy : c.enemies(landed, radius)) {
                    c.root(enemy, OVERHEAT_STUN_TICKS, true);
                }
            } else if (wasRedBlade) {
                AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, landed.add(0, .06, 0), landed.add(c.forward(1)),
                        radius, FlameMajorVfx.WARN_RED, 9, false);
                for (var enemy : c.enemies(landed, radius)) {
                    c.slow(enemy, RED_SLOW_RATE, RED_SLOW_TICKS);
                }
            }
            FlameTrails.detonateInRadius(c, landed, radius, trailDmg, struck);
            c.repeat(FIELD_TICKS, 30, i -> FlameMajorAudio.burning(c, landed));
            int[] lastPulse = {0};
            c.repeat(FIELD_TICKS, PULSE_TICKS, pulse -> {
                if (pulse <= lastPulse[0]) return;
                lastPulse[0] = pulse;
                c.pulse(landed, radius, pulseDmg, PULSE.kind());
            });
        });

        Runnable clearAir = () -> {
            if (landedOnce[0]) return;
            AbilityVisuals.finishFlight(c, landingOutline);
            FlameSkillPresentation.play(c, FlameSkillViewPayload.CANCEL, 0, gesture);
        };
        c.whileActive(80, age -> {
            if (landedOnce[0]) return false;
            if (age > 0 && !AbilityRuntime.moving(c.player)) {
                clearAir.run();
                return false;
            }
            return true;
        }, clearAir);
    }
}
