package com.myriad.character.skills.lingyuan.rework;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * E-B: 定岳剑阵 — 14-block point cast (ignores Wind Wall). Embeds 4 symmetric formation swords on 4-block ring.
 * Pulses every 20t up to 80t (+25% slow 20t) ONLY while >=2 of those 4 formation swords remain embedded.
 */
public final class SwordArraySkill extends AbilitySkill {
    public static final int DURATION_TICKS = 80, PULSE_TICKS = 20, SLOW_TICKS = 20,
            FORMATION_SWORDS = 4, MIN_ACTIVE_SWORDS = 2;
    public static final double POINT_RANGE = 14, RADIUS = 4;
    public static final float SLOW = .25f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 36, 12, .26f)
                    .segment("skill.myriad.damage.segment.pulse", DURATION_TICKS / PULSE_TICKS);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("point_range", POINT_RANGE, "radius", RADIUS, "duration", DURATION_TICKS / 20.0,
                "slow_pct", SLOW * 100, "swords", FORMATION_SWORDS, "min_swords", MIN_ACTIVE_SWORDS);
    }

    public SwordArraySkill(Definition definition) {
        super(definition);
    }

    @Override public boolean needsPoint() { return true; }

    @Override public double pointRange(Cast c) { return POINT_RANGE; }

    @Override public double previewRadius(Cast c) { return RADIUS; }

    @Override public void selectionPose(Cast c, boolean active) {
        LingyuanHandCues.aim(c, active);
    }

    @Override public void release(Cast c) {
        LingyuanHandCues.release(c);
        Vec3 at = c.point;
        Vec3 forward = c.forward(1);
        double baseYaw = Math.atan2(forward.z, forward.x);
        int formationId = EmbeddedSwords.nextFormationId();
        for (int i = 0; i < FORMATION_SWORDS; i++) {
            double angle = baseYaw + i * Math.PI * 0.5;
            Vec3 offset = new Vec3(Math.cos(angle) * RADIUS, 0, Math.sin(angle) * RADIUS);
            EmbeddedSwords.embed(c.player, at.add(offset), at, formationId);
        }
        float pulseDmg = DAMAGE.value(c);
        c.whileActive(DURATION_TICKS, age -> {
            if (EmbeddedSwords.countFormation(c.player, formationId) < MIN_ACTIVE_SWORDS) {
                AbilityVisuals.cancelSkill(c);
                return false;
            }
            if (age > 0 && age % PULSE_TICKS == 0) {
                c.pulse(at, RADIUS, pulseDmg, DAMAGE.kind());
                for (var t : c.enemies(at, RADIUS)) {
                    c.slow(t, SLOW, SLOW_TICKS);
                }
                SwordVisuals.arrayPulse(c, at, age / PULSE_TICKS);
            }
            return true;
        });
    }

    @Override public void present(Cast c) {
        SwordVisuals.array(c);
    }
}
