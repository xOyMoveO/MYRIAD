package com.myriad.character.skills.xuanchen;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;

/** E-B 墨灵护阵：在选定区域开启护盾/减伤/减速法阵；若存在墨门，同步在最远端墨门展开 70% 半径、60% 护盾与减伤的镜像子阵（重叠取大不叠加）。 */
public final class InkProtectionArraySkill extends AbilitySkill {
    public static final double RANGE = 14.0;
    public static final double RADIUS = 4.0;
    public static final double MIRROR_RADIUS_SCALE = 0.70;
    public static final float MIRROR_EFFECT_SCALE = 0.60f;
    public static final int WARNING_TICKS = 10;
    public static final int FIELD_TICKS = 80;
    public static final int SHIELD_TICKS = 60;
    public static final int REFRESH_TICKS = 4;
    public static final int GUARD_TICKS = 6;
    public static final float SLOW = 0.30f;
    public static final int SLOW_TICKS = 8;

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "pointRange", RANGE,
                "radius", RADIUS,
                "warningSeconds", WARNING_TICKS / 20.0,
                "fieldSeconds", FIELD_TICKS / 20.0,
                "shieldSeconds", SHIELD_TICKS / 20.0,
                "guardPercent", Math.round(100 * (1 - AbilityRuntime.GUARD_18_DAMAGE_TAKEN)),
                "slowPercent", Math.round(100 * SLOW),
                "mirrorRadiusPercent", Math.round(100 * MIRROR_RADIUS_SCALE),
                "mirrorScalePercent", Math.round(100 * MIRROR_EFFECT_SCALE));
    }

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 60, 20.7f, 0.35f);

    @Override public List<SupportAmount> supportAmounts() { return List.of(SHIELD); }

    public InkProtectionArraySkill(Definition definition) { super(definition); }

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
            if (mirror != null) {
                InkVisuals.field(c, mirror, mirrorRadius, FIELD_TICKS, true);
            }
            float shield = SHIELD.value(c);
            for (var ally : InkPortals.alliesVisibleFrom(c, at, RADIUS)) {
                c.shield(ally, shield, SHIELD_TICKS);
            }
            if (mirror != null) {
                for (var ally : InkPortals.alliesVisibleFrom(c, mirror, mirrorRadius)) {
                    c.shield(ally, shield * MIRROR_EFFECT_SCALE, SHIELD_TICKS);
                }
            }
            c.tickFor(FIELD_TICKS, age -> {
                if (age % REFRESH_TICKS == 0) {
                    for (var ally : InkPortals.alliesVisibleFrom(c, at, RADIUS)) {
                        PlayerDataProvider.get(ally).setBuff("g1_guard18", GUARD_TICKS);
                    }
                    for (var t : InkPortals.enemiesVisibleFrom(c, at, RADIUS)) {
                        c.slow(t, SLOW, SLOW_TICKS);
                    }
                    if (mirror != null) {
                        for (var ally : InkPortals.alliesVisibleFrom(c, mirror, mirrorRadius)) {
                            PlayerDataProvider.get(ally).setBuff("g1_guard_ink_sub", GUARD_TICKS);
                        }
                        for (var t : InkPortals.enemiesVisibleFrom(c, mirror, mirrorRadius)) {
                            c.slow(t, SLOW, SLOW_TICKS);
                        }
                    }
                }
            });
        });
    }
}
