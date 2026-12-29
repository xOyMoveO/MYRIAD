package com.myriad.character.skills.xuanchen;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** R-A 周天覆阵：0.8s 可打断引导后展开 5s 大阵（25% 减伤、35% 减速、5 轮脉冲），并延长墨门至阵终、两端墨门同频释放 3.5 格 60% 共振脉冲。 */
public final class HeavenCoverArraySkill extends AbilitySkill {
    public static final double RADIUS = 6.0;
    public static final double PORTAL_RESONANCE_RADIUS = 3.5;
    public static final float PORTAL_DAMAGE_SCALE = 0.60f;
    public static final float OVERLAP_DAMAGE_SCALE = 0.50f;
    public static final int WINDUP_TICKS = 16;
    public static final int FIELD_TICKS = 100;
    public static final int PULSE_TICKS = 20;
    public static final int REFRESH_TICKS = 4;
    public static final int GUARD_TICKS = 6;
    public static final float SLOW = 0.35f;
    public static final int SLOW_TICKS = 8;

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "radius", RADIUS,
                "windupSeconds", WINDUP_TICKS / 20.0,
                "fieldSeconds", FIELD_TICKS / 20.0,
                "pulseCount", FIELD_TICKS / PULSE_TICKS,
                "guardPercent", Math.round(100 * (1 - AbilityRuntime.GUARD_25_DAMAGE_TAKEN)),
                "slowPercent", Math.round(100 * SLOW),
                "portalPulseRadius", PORTAL_RESONANCE_RADIUS,
                "portalPulsePercent", Math.round(100 * PORTAL_DAMAGE_SCALE),
                "overlapDiminishPercent", Math.round(100 * OVERLAP_DAMAGE_SCALE));
    }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 45, 23, 0.3f)
                    .segment("skill.myriad.damage.segment.pulse", FIELD_TICKS / PULSE_TICKS);

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }

    public HeavenCoverArraySkill(Definition definition) { super(definition); }

    @Override public void present(Cast c) { AbilityVisuals.warning(c, c.player.position(), RADIUS, WINDUP_TICKS); }
    @Override public void windupPose(Cast c, boolean winding) { InkCastCues.charge(c, winding); }

    @Override
    public void release(Cast c) {
        c.windup(WINDUP_TICKS, 0, () -> {
            c.offensiveAction();
            InkCastCues.release(c);
            Vec3 at = c.player.position();
            // +1 tick so the 5th pulse at exactly c.now() + FIELD_TICKS still reads active portals before expiry.
            InkPortals.extendTo(c.player, c.now() + FIELD_TICKS + 1);
            InkVisuals.field(c, at, RADIUS, FIELD_TICKS, false);
            c.tickFor(FIELD_TICKS, age -> {
                if (age % REFRESH_TICKS == 0) {
                    for (var ally : InkPortals.alliesVisibleFrom(c, at, RADIUS)) {
                        PlayerDataProvider.get(ally).setBuff("g1_guard25", GUARD_TICKS);
                    }
                    for (var t : InkPortals.enemiesVisibleFrom(c, at, RADIUS)) {
                        c.slow(t, SLOW, SLOW_TICKS);
                    }
                }
            });
            c.repeat(FIELD_TICKS, PULSE_TICKS, i -> {
                float baseDmg = DAMAGE.value(c);
                Set<UUID> hitThisPulse = new HashSet<>();
                for (var target : InkPortals.enemiesVisibleFrom(c, at, RADIUS)) {
                    hitThisPulse.add(target.getUUID());
                    c.damage(target, baseDmg, DAMAGE.kind(), false);
                }
                InkVisuals.arrayPulse(c, at, (i - 1) * 90);
                for (Vec3 endpoint : InkPortals.activeEndpoints(c.player)) {
                    InkVisuals.portalResonancePulse(c, endpoint, PORTAL_RESONANCE_RADIUS, (i - 1) * 90);
                    for (var target : InkPortals.enemiesVisibleFrom(c, endpoint, PORTAL_RESONANCE_RADIUS)) {
                        boolean firstHit = hitThisPulse.add(target.getUUID());
                        float resonanceDmg = baseDmg * PORTAL_DAMAGE_SCALE
                                * (firstHit ? 1.0f : OVERLAP_DAMAGE_SCALE);
                        c.damage(target, resonanceDmg, DAMAGE.kind(), false);
                    }
                }
            });
        });
    }
}
