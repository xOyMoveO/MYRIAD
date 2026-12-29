package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.SkillTargets;
import com.myriad.network.payload.ThunderSkillViewPayload;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * U-A: 九天神雷 — 14-block point cast, 5.5-block radius, 0.4s warning then 6 strikes every 0.5s (+1 Charged each, 0.8s root on 6th).
 * 1st strike plants 1 Thunder Wedge at domain center.
 * Strikes 1, 3, and 6 also call down 55% resonance bolts (+1 Charged) onto all friendly wedges and charged enemy heroes within 20 blocks.
 */
public final class NineThunderSkill extends ThunderSkill {
    public static final int WARNING_TICKS = 8, STRIKE_INTERVAL = 10, STRIKES = 6, ROOT_TICKS = 16;
    public static final double RANGE = 14, RADIUS = 5.5, RESONANCE_RANGE = 20.0, WEDGE_RESONANCE_RADIUS = 3.5;
    public static final float RESONANCE_RATIO = 0.55f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 45, 20, .25f)
                    .segment("skill.myriad.damage.segment.pulse", STRIKES);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public NineThunderSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void present(Cast c) {
        AbilityVisuals.groundSeal(c, c.point, RADIUS, ThunderVfxGeometry.WARNING, WARNING_TICKS, 0);
    }

    @Override public boolean needsPoint() { return true; }

    @Override public double previewRadius(Cast c) { return RADIUS; }

    @Override public double pointRange(Cast c) { return RANGE; }

    @Override public void release(Cast c) {
        c.offensiveAction();
        ThunderAudio.play(c, ThunderAudio.Cue.CHARGE);
        ThunderSkillPresentation.play(c, ThunderSkillViewPayload.NINE_FIRE, 10);
        Vec3 at = c.point;
        float strikeDmg = DAMAGE.value(c);
        c.later(WARNING_TICKS, false, () -> AbilityVisuals.field(c, at, RADIUS, (STRIKES - 1) * STRIKE_INTERVAL));

        for (int hit = 0; hit < STRIKES; hit++) {
            final int i = hit;
            c.later(WARNING_TICKS + hit * STRIKE_INTERVAL, false, () -> {
                if (i == STRIKES - 1) {
                    AbilityVisuals.groundSeal(c, at, RADIUS, ThunderVfxGeometry.COLLAPSE, 9, 0);
                    ThunderAudio.play(c, ThunderAudio.Cue.FINALE, at);
                } else ThunderAudio.play(c, ThunderAudio.Cue.PULSE, at);
                AbilityVisuals.emit(c, AbilityVfxGeometry.PILLAR, at.add(0, .05, 0), at.add(0, 6, 0),
                        RADIUS, i == STRIKES - 1 ? 1 : 0, 9, false);

                var mainTargets = c.enemies(at, RADIUS);
                Set<UUID> mainHitIds = new HashSet<>();
                boolean confirmed = c.areaDamage(at, RADIUS, strikeDmg, DAMAGE.kind());
                for (var t : mainTargets) {
                    mainHitIds.add(t.getUUID());
                    ThunderCircuit.addCharged(c, t, 1);
                }
                if (i == 0) {
                    ThunderCircuit.plantWedge(c.player, at, at);
                }
                if (i == STRIKES - 1) {
                    for (var t : c.enemies(at, RADIUS)) {
                        c.root(t, ROOT_TICKS, false);
                    }
                }
                if (i == 0 || i == 2 || i == 5) {
                    confirmed |= triggerResonanceBolts(c, at, strikeDmg * RESONANCE_RATIO, mainHitIds);
                }
                if (confirmed) ThunderAudio.play(c, ThunderAudio.Cue.HIT, at);
            });
        }
    }

    private boolean triggerResonanceBolts(Cast c, Vec3 center, float subDmg, Set<UUID> mainHitIds) {
        Set<UUID> alreadyStruck = new HashSet<>(mainHitIds);
        int resonantNodes = 0;
        boolean confirmed = false;

        for (var wedge : ThunderCircuit.wedgesInRange(c.player, center, RESONANCE_RANGE, false)) {
            if (wedge.pos().distanceToSqr(center) < 1.0) continue;
            resonantNodes++;
            Vec3 wPos = wedge.pos();
            AbilityVisuals.emit(c, AbilityVfxGeometry.PILLAR, wPos.add(0, .05, 0), wPos.add(0, 5.5, 0), WEDGE_RESONANCE_RADIUS, 0, 8, false);
            for (var enemy : c.enemies(wPos, WEDGE_RESONANCE_RADIUS)) {
                if (alreadyStruck.add(enemy.getUUID())) {
                    confirmed |= c.damage(enemy, subDmg, DAMAGE.kind(), false);
                    ThunderCircuit.addCharged(c, enemy, 1);
                }
            }
        }

        AABB globalBox = new AABB(center, center).inflate(RESONANCE_RANGE, 8, RESONANCE_RANGE);
        for (LivingEntity enemy : c.player.level().getEntitiesOfClass(LivingEntity.class, globalBox,
                e -> !alreadyStruck.contains(e.getUUID()) && SkillTargets.enemy(c.player, e)
                        && c.hero(e) && c.canAcquire(e) && ThunderCircuit.charged(c.player, e) > 0
                        && e.position().distanceToSqr(center) <= RESONANCE_RANGE * RESONANCE_RANGE + 1.0E-4)) {
            alreadyStruck.add(enemy.getUUID());
            resonantNodes++;
            AbilityVisuals.emit(c, AbilityVfxGeometry.PILLAR, enemy.position().add(0, .05, 0),
                    enemy.position().add(0, 5.5, 0), .55, 0, 8, false);
            confirmed |= c.damage(enemy, subDmg, DAMAGE.kind(), false);
            ThunderCircuit.addCharged(c, enemy, 1);
        }

        if (resonantNodes > 0) {
            ThunderResonanceSkill.onCircuitOrParalysis(c.player);
        }
        return confirmed;
    }
}
