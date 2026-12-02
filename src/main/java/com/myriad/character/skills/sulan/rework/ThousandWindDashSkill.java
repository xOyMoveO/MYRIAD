package com.myriad.character.skills.sulan.rework;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.InputFailure;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * R-A: 御风千里 — requires >=1 unobstructed friendly Wind Eye within 18 blocks and not rooted.
 * After an 8-action-tick interruptible windup, chains sequentially through up to 3 valid eyes (nearest to farthest),
 * cutting enemies along each leg and detonating each eye in a 3.5-block storm burst (100% / 65% / 50% repeat scaling).
 */
public final class ThousandWindDashSkill extends AbilitySkill {
    public static final int WINDUP_TICKS = 8, SLOW_TICKS = 30, MAX_EYES = 3;
    public static final double RANGE = 18, PATH_RADIUS = 1.4, IMPACT_RADIUS = 3.5;
    public static final float SLOW_RATE = .30f;

    public static float repeatScale(int hitIndex) {
        return hitIndex <= 1 ? 1.0f : hitIndex == 2 ? 0.65f : 0.50f;
    }

    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(125, 55, .70f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public ThousandWindDashSkill(Definition definition) {
        super(definition);
    }

    @Override public void windupPose(Cast c, boolean winding) {
        WindCastCues.windup(c, winding);
    }

    @Override public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        WindWalkingBladeSkill.trackSkillDash(c, phase);
        WindCastCues.dash(c, phase, direction);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.charging(c, WINDUP_TICKS, RANGE, .35);
    }

    @Override public boolean canRelease(Cast c) {
        return c.data.getBuff("g1_root") == 0
                && !WindEyes.withinRange(c.player, c.player.position(), RANGE, true).isEmpty();
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return c.data.getBuff("g1_root") > 0 ? InputFailure.ROOT : InputFailure.TARGET;
    }

    @Override public void release(Cast c) {
        c.windup(WINDUP_TICKS, 0, () -> launchChain(c));
    }

    private void launchChain(Cast c) {
        if (c.data.getBuff("g1_root") > 0 || c.data.getBuff("g1_stun") > 0) {
            dashPose(c, DashPose.CANCEL, c.forward(1));
            return;
        }
        List<WindEyes.Eye> found = WindEyes.withinRange(c.player, c.player.position(), RANGE, true);
        if (found.isEmpty()) {
            dashPose(c, DashPose.CANCEL, c.forward(1));
            return;
        }
        List<WindEyes.Eye> locked = found.size() > MAX_EYES ? List.copyOf(found.subList(0, MAX_EYES)) : List.copyOf(found);
        List<Vec3> waypoints = locked.stream().map(WindEyes.Eye::pos).toList();
        float baseDamage = DAMAGE.value(c);
        Map<UUID, Integer> hitCounts = new HashMap<>();
        Set<UUID> legDamaged = new HashSet<>();
        int[] activeLeg = {0};

        c.actionDashChain(waypoints, PATH_RADIUS,
                (target, legIndex) -> {
                    if (legIndex != activeLeg[0]) {
                        activeLeg[0] = legIndex;
                        legDamaged.clear();
                    }
                    applyChainHit(c, target, baseDamage, hitCounts, legDamaged);
                },
                legIndex -> {
                    if (legIndex != activeLeg[0]) {
                        activeLeg[0] = legIndex;
                        legDamaged.clear();
                    }
                    WindEyes.Eye eye = locked.get(legIndex);
                    if (WindEyes.detonate(c.player, eye.id())) {
                        for (var target : c.enemies(eye.pos(), IMPACT_RADIUS)) {
                            applyChainHit(c, target, baseDamage, hitCounts, legDamaged);
                        }
                        boolean finalEye = legIndex == locked.size() - 1;
                        WindVisuals.chainBurst(c, eye.pos(), IMPACT_RADIUS, finalEye);
                    }
                    legDamaged.clear();
                },
                completed -> {
                    if (!completed) {
                        AbilityVisuals.burst(c, c.player.position(), .85);
                    }
                });
    }

    private void applyChainHit(Cast c, LivingEntity target, float baseDamage,
            Map<UUID, Integer> hitCounts, Set<UUID> legDamaged) {
        if (!legDamaged.add(target.getUUID())) return;
        int hitIndex = hitCounts.merge(target.getUUID(), 1, Integer::sum);
        float scaled = baseDamage * repeatScale(hitIndex);
        if (c.damageRapid(target, scaled, DAMAGE.kind())) {
            WindVisuals.cut(c, target, .75, 110);
        }
        c.slow(target, SLOW_RATE, SLOW_TICKS);
    }
}
