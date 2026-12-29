package com.myriad.character.skills.xuanchen;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** R-B 封界符牢：0.65s 预警后爆发高伤+1.6s 禁锢与 4s 35% 减速；若有墨门，同步在最远端墨门展开 70% 半径、60% 伤害与禁锢的镜像牢狱（重叠高禁锢、叠伤减半）。 */
public final class SealedBoundarySkill extends AbilitySkill {
    public static final double RANGE = 15.0;
    public static final double RADIUS = 4.5;
    public static final double MIRROR_RADIUS_SCALE = 0.70;
    public static final float MIRROR_EFFECT_SCALE = 0.60f;
    public static final float OVERLAP_DAMAGE_SCALE = 0.50f;
    public static final int WARNING_TICKS = 13;
    public static final int FIELD_TICKS = 80;
    public static final int ROOT_TICKS = 32;
    public static final int REFRESH_TICKS = 4;
    public static final float SLOW = 0.35f;
    public static final int SLOW_TICKS = 8;

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "pointRange", RANGE,
                "radius", RADIUS,
                "warningSeconds", WARNING_TICKS / 20.0,
                "fieldSeconds", FIELD_TICKS / 20.0,
                "rootSeconds", ROOT_TICKS / 20.0,
                "slowPercent", Math.round(100 * SLOW),
                "mirrorRadiusPercent", Math.round(100 * MIRROR_RADIUS_SCALE),
                "mirrorScalePercent", Math.round(100 * MIRROR_EFFECT_SCALE),
                "overlapDiminishPercent", Math.round(100 * OVERLAP_DAMAGE_SCALE));
    }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 170, 74.75f, 1.1f);

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }

    public SealedBoundarySkill(Definition definition) { super(definition); }

    @Override
    public void present(Cast c) {
        InkVisuals.warn(c, c.point, RADIUS, WARNING_TICKS, false);
        Vec3 mirror = InkPortals.fartherPortal(c.player, c.point);
        if (mirror != null) {
            InkVisuals.warn(c, mirror, RADIUS * MIRROR_RADIUS_SCALE, WARNING_TICKS, true);
        }
    }

    @Override public boolean needsPoint() { return true; }
    @Override public double previewRadius(Cast c) { return RADIUS; }
    @Override public double pointRange(Cast c) { return RANGE; }
    @Override public void selectionPose(Cast c, boolean selecting) { InkCastCues.select(c, selecting); }

    @Override
    public void release(Cast c) {
        c.offensiveAction();
        InkCastCues.release(c);
        Vec3 at = c.point;
        Vec3 mirror = InkPortals.fartherPortal(c.player, at);
        double mirrorRadius = RADIUS * MIRROR_RADIUS_SCALE;
        c.later(WARNING_TICKS, false, () -> {
            InkCastCues.activate(c);
            InkVisuals.field(c, at, RADIUS, FIELD_TICKS, false);
            InkVisuals.closeBoundary(c, at, RADIUS);
            float dmg = DAMAGE.value(c);
            Set<UUID> hitByMain = new HashSet<>();
            for (var t : InkPortals.enemiesVisibleFrom(c, at, RADIUS)) {
                hitByMain.add(t.getUUID());
                c.damageRapid(t, dmg, DAMAGE.kind());
                c.root(t, ROOT_TICKS, false);
                InkVisuals.binding(c, t, ROOT_TICKS);
            }
            if (mirror != null) {
                InkVisuals.field(c, mirror, mirrorRadius, FIELD_TICKS, true);
                InkVisuals.closeBoundary(c, mirror, mirrorRadius);
                int mirrorRootTicks = Math.round(ROOT_TICKS * MIRROR_EFFECT_SCALE);
                for (var t : InkPortals.enemiesVisibleFrom(c, mirror, mirrorRadius)) {
                    boolean overlap = hitByMain.contains(t.getUUID());
                    float mirrorDmg = dmg * MIRROR_EFFECT_SCALE * (overlap ? OVERLAP_DAMAGE_SCALE : 1.0f);
                    c.damageRapid(t, mirrorDmg, DAMAGE.kind());
                    if (!overlap) {
                        c.root(t, mirrorRootTicks, false);
                        InkVisuals.binding(c, t, mirrorRootTicks);
                    }
                }
            }
            c.tickFor(FIELD_TICKS, age -> {
                if (age % REFRESH_TICKS == 0) {
                    for (var t : InkPortals.enemiesVisibleFrom(c, at, RADIUS)) {
                        c.slow(t, SLOW, SLOW_TICKS);
                    }
                    if (mirror != null) {
                        for (var t : InkPortals.enemiesVisibleFrom(c, mirror, mirrorRadius)) {
                            c.slow(t, SLOW, SLOW_TICKS);
                        }
                    }
                }
            });
        });
    }
}
