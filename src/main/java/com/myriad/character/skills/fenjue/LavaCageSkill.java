package com.myriad.character.skills.fenjue;

import com.myriad.character.skills.fenjue.vfx.FlameMajorVfx;
import com.myriad.character.skills.fenjue.vfx.FlameSkillPresentation;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.InputFailure;
import com.myriad.combat.SkillTargets;
import com.myriad.network.payload.FlameSkillViewPayload;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * E-A: 熔岩牢笼 — 0 mana, +30 heat. 0.5s warning then 3.8-block cage for 4s (25% slow + 4 pulses).
 * Enemy heroes crossing the perimeter (3.0-4.3 blocks) take rim burn + 0.7s root (max once per hero per cage).
 * In Red Blade (>=50), root extends to 1.0s and erupts a 2.5-block rim fissure for +35% AoE damage.
 */
public final class LavaCageSkill extends AbilitySkill {
    public static final int HEAT_GAIN = 30, WARNING_TICKS = 10, FIELD_TICKS = 80, PULSE_TICKS = 20,
            REFRESH_TICKS = 4, SLOW_TICKS = 8, ROOT_TICKS = 14, RED_ROOT_TICKS = 20;
    public static final double RANGE = 12, RADIUS = 3.8, RIM_MIN_RADIUS = 3.0, RIM_MAX_RADIUS = 4.3,
            RED_RIM_BURST_RADIUS = 2.5;
    public static final float SLOW_RATE = .25f, RED_RIM_BURST_SCALE = .35f;

    private static final AbilityDamageFormula PULSE_DAMAGE =
            AbilityDamageFormula.bonusPhysical(24, 9, .15f).segment("skill.myriad.damage.segment.pulse", 4);
    private static final AbilityDamageFormula RIM_DAMAGE =
            AbilityDamageFormula.bonusPhysical(55, 18, .40f).segment("skill.myriad.damage.segment.entry", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(PULSE_DAMAGE, RIM_DAMAGE);
    }

    public LavaCageSkill(Definition definition) {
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
        AbilityVisuals.warning(c, c.point, RADIUS, WARNING_TICKS);
    }

    @Override public boolean needsPoint() { return true; }

    @Override public double previewRadius(Cast c) { return RADIUS; }

    @Override public double pointRange(Cast c) { return RANGE; }

    @Override public void release(Cast c) {
        c.offensiveAction();
        boolean redBlade = FurnaceHeat.spendRedBladeAndAddHeat(c.player, HEAT_GAIN);
        if (redBlade) {
            FurnaceHeat.markHotCast(c.player, c.castId());
        }
        FlameSkillPresentation.play(c, FlameSkillViewPayload.CAGE_FIRE, 10);
        Vec3 at = c.point;
        FlameMajorAudio.cageCast(c, at);

        float pulseDmg = PULSE_DAMAGE.value(c);
        float rimDmg = RIM_DAMAGE.value(c);
        int rootDuration = redBlade ? RED_ROOT_TICKS : ROOT_TICKS;

        c.later(WARNING_TICKS, false, () -> {
            FlameMajorAudio.cageOpen(c, at);
            AbilityVisuals.field(c, at, RADIUS, FIELD_TICKS);
            c.repeat(FIELD_TICKS, 30, i -> FlameMajorAudio.burning(c, at));

            Map<UUID, Double> prevDist = new HashMap<>();
            Set<UUID> triggeredHeroes = new HashSet<>();
            AABB monitorBox = new AABB(at, at).inflate(RADIUS + 3.0, 3.0, RADIUS + 3.0);

            c.tickFor(FIELD_TICKS, age -> {
                if (age == FIELD_TICKS) {
                    FlameMajorAudio.cageExpire(c, at);
                    return;
                }
                if (age % REFRESH_TICKS == 0) {
                    c.ring(at, RADIUS, false);
                    for (var t : c.enemies(at, RADIUS)) {
                        c.slow(t, SLOW_RATE, SLOW_TICKS);
                    }
                }
                for (LivingEntity target : c.player.level().getEntitiesOfClass(LivingEntity.class, monitorBox,
                        t -> SkillTargets.enemy(c.player, t) && c.hero(t))) {
                    if (Math.abs(target.getY() - at.y) > 3.0) continue;
                    double dist = Math.hypot(target.getX() - at.x, target.getZ() - at.z);
                    Double prev = prevDist.put(target.getUUID(), dist);
                    if (prev == null || triggeredHeroes.contains(target.getUUID())) continue;
                    boolean crossedBoundary = (prev < RADIUS && dist >= RADIUS) || (prev >= RADIUS && dist < RADIUS);
                    boolean enteredFromInside = prev < RIM_MIN_RADIUS && dist >= RIM_MIN_RADIUS && dist <= RIM_MAX_RADIUS;
                    boolean enteredFromOutside = prev > RIM_MAX_RADIUS && dist <= RIM_MAX_RADIUS && dist >= RIM_MIN_RADIUS;
                    if (crossedBoundary || enteredFromInside || enteredFromOutside) {
                        triggeredHeroes.add(target.getUUID());
                        c.damageRapid(target, rimDmg, RIM_DAMAGE.kind());
                        c.root(target, rootDuration, false);
                        FlameMajorAudio.cageRim(c, target.position(), redBlade);
                        if (redBlade) {
                            AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, target.position().add(0, .06, 0),
                                    target.position().add(c.forward(1)), RED_RIM_BURST_RADIUS, FlameMajorVfx.WARN_RED, 9, false);
                            float fissureDmg = rimDmg * RED_RIM_BURST_SCALE;
                            for (var nearby : c.enemies(target.position(), RED_RIM_BURST_RADIUS)) {
                                if (nearby.getUUID().equals(target.getUUID())) {
                                    FurnaceFeedback.secondary(c, target, () -> c.damageRapid(nearby, fissureDmg, RIM_DAMAGE.kind()));
                                } else {
                                    c.damageRapid(nearby, fissureDmg, RIM_DAMAGE.kind());
                                }
                            }
                        } else {
                            AbilityVisuals.burst(c, target.position(), 1.1);
                        }
                    }
                }
            });
            c.repeat(FIELD_TICKS, PULSE_TICKS, i -> c.pulse(at, RADIUS, pulseDmg, PULSE_DAMAGE.kind()));
        });
    }
}
