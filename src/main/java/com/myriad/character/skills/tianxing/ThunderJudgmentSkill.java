package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.SkillTargets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.*;
import static com.myriad.combat.DamageCalc.Kind.MAGIC;
import static com.myriad.network.payload.ThunderSkillViewPayload.*;

/**
 * U-B: 雷霆裁决 — 12-action-tick windup, 120-degree / 8-block sector spell-power-to-physical cleave + 0.8s stun.
 * Detonates all friendly Thunder Wedges and Charged enemies within 16 blocks:
 * each Charged stack adds +18% damage (consuming stacks) and extends sector stun to 1.1s (22t);
 * each consumed wedge erupts a 4.5-block magic aftershock.
 */
public final class ThunderJudgmentSkill extends ThunderSkill {
    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.physicalFromSpell(200, 90, 1.40f, .8f)
                    .segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula WEDGE_BURST =
            AbilityDamageFormula.spellPower(MAGIC, 75, 35, .55f)
                    .segment("skill.myriad.damage.segment.splash", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, WEDGE_BURST);
    }

    public static final int WINDUP = 12, STUN = 16, CHARGED_STUN = 22;
    public static final double RANGE = 8, ANGLE = 120, DETONATE_RANGE = 16.0, WEDGE_BURST_RADIUS = 4.5;
    public static final float BONUS_PER_CHARGED = 0.18f;

    public ThunderJudgmentSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    public static boolean inside(Vec3 delta, Vec3 facing) {
        if (delta.lengthSqr() > RANGE * RANGE + 1E-7) return false;
        var flat = delta.multiply(1, 0, 1);
        return flat.lengthSqr() < 1E-8 || flat.normalize().dot(facing) >= .5 - 1E-7;
    }

    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) {
            AbilityVisuals.cancelSkill(c);
            return;
        }
        Vec3 at = c.player.position().add(0, .07, 0);
        AbilityVisuals.emit(c, CHARGE, at, at.add(c.forward(1)), RANGE, ANGLE, 3, false);
    }

    @Override public void release(Cast c) {
        ThunderSkillPresentation.charged(c, WINDUP, JUDGMENT_READY, JUDGMENT_FIRE, () -> {
            AbilityVisuals.cancelSkill(c);
            ThunderAudio.play(c, ThunderAudio.Cue.JUDGMENT);
            Vec3 origin = c.player.position(), facing = c.forward(1);
            AbilityVisuals.emit(c, ARC, origin.add(0, .14, 0), origin.add(facing).add(0, .14, 0), RANGE, ANGLE, 12, false);

            // Snapshot & consume Charged on all enemies within 16 blocks.
            AABB detonateBox = new AABB(origin, origin).inflate(DETONATE_RANGE, 6, DETONATE_RANGE);
            Map<UUID, Integer> consumedStacks = new HashMap<>();
            Map<UUID, LivingEntity> chargedEntities = new HashMap<>();
            for (LivingEntity e : c.player.level().getEntitiesOfClass(LivingEntity.class, detonateBox,
                    t -> SkillTargets.enemy(c.player, t)
                            && t.position().distanceToSqr(origin) <= DETONATE_RANGE * DETONATE_RANGE + 1.0E-4)) {
                int stacks = ThunderCircuit.consumeCharged(c.player, e);
                if (stacks > 0) {
                    consumedStacks.put(e.getUUID(), stacks);
                    chargedEntities.put(e.getUUID(), e);
                }
            }

            float baseSector = DAMAGE.value(c);
            float baseBurst = WEDGE_BURST.value(c);
            boolean confirmed = false;
            Set<UUID> hitAny = new HashSet<>();

            for (var target : c.enemies(origin, RANGE + 1E-6)) {
                if (inside(target.position().subtract(origin), facing)) {
                    int stacks = consumedStacks.getOrDefault(target.getUUID(), 0);
                    float dmg = baseSector * (1.0f + BONUS_PER_CHARGED * stacks);
                    confirmed |= c.damage(target, dmg, DAMAGE.kind());
                    c.root(target, stacks > 0 ? CHARGED_STUN : STUN, true);
                    hitAny.add(target.getUUID());
                }
            }

            // Detonate and consume all friendly wedges within 16 blocks.
            var wedges = ThunderCircuit.wedgesInRange(c.player, origin, DETONATE_RANGE, false);
            int detonatedWedges = 0;
            for (var wedge : wedges) {
                if (!ThunderCircuit.consumeWedge(c.player, wedge.id())) continue;
                detonatedWedges++;
                Vec3 wPos = wedge.pos();
                AbilityVisuals.emit(c, BURST, wPos.add(0, .9, 0), wPos, WEDGE_BURST_RADIUS,
                        ThunderVfxGeometry.OVERLOAD, 9, false);
                for (var enemy : c.enemies(wPos, WEDGE_BURST_RADIUS)) {
                    int stacks = consumedStacks.getOrDefault(enemy.getUUID(), 0);
                    float aftershock = baseBurst * (1.0f + BONUS_PER_CHARGED * stacks);
                    confirmed |= c.damageRapid(enemy, aftershock, WEDGE_BURST.kind());
                    hitAny.add(enemy.getUUID());
                }
            }

            // Detonate remaining charged enemies within 16 blocks that were outside both sector and wedge aftershocks.
            for (var entry : chargedEntities.entrySet()) {
                if (hitAny.contains(entry.getKey())) continue;
                LivingEntity enemy = entry.getValue();
                if (!enemy.isAlive()) continue;
                int stacks = consumedStacks.get(entry.getKey());
                AbilityVisuals.pillar(c, enemy.position(), 3.6);
                confirmed |= c.damageRapid(enemy, baseBurst * (1.0f + BONUS_PER_CHARGED * stacks), WEDGE_BURST.kind());
                hitAny.add(entry.getKey());
            }

            if (confirmed) ThunderAudio.play(c, ThunderAudio.Cue.HIT, origin);
            if (detonatedWedges + hitAny.size() >= 2 && (detonatedWedges > 0 || !consumedStacks.isEmpty())) {
                ThunderResonanceSkill.onCircuitOrParalysis(c.player);
            }
        });
    }
}
