package com.myriad.character.skills.xuanchen.rework;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;

import java.util.List;
import java.util.Map;

/** W 墨门：脚下与最远 13+r 格布设 8s 双向墨门，友军下蹲穿行获盾与加速，并作为 Q/E-A 穿门折射与双阵镜像枢纽。 */
public final class PairedPortalSkill extends AbilitySkill {
    public static final int RANGE_BASE = 13;
    public static final int DURATION_TICKS = InkPortals.PORTAL_DURATION_TICKS;
    public static final int SHIELD_TICKS = 50;
    public static final float HASTE = 0.15f;
    public static final int HASTE_TICKS = 30;

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 75, 24, 0.45f);

    public static int range(int rank) { return RANGE_BASE + rank; }
    public static float shieldAmount(Cast c) { return SHIELD.value(c); }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "pointRange", range(rank),
                "durationSeconds", DURATION_TICKS / 20.0,
                "reuseSeconds", InkPortals.PORTAL_REUSE_TICKS / 20.0,
                "shieldSeconds", SHIELD_TICKS / 20.0,
                "hastePercent", Math.round(100 * HASTE),
                "hasteSeconds", HASTE_TICKS / 20.0);
    }

    public PairedPortalSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean requiresStandingPoint() { return true; }
    @Override public boolean needsPoint() { return true; }
    @Override public double pointRange(Cast c) { return range(c.rank); }
    @Override public void selectionPose(Cast c, boolean selecting) { InkCastCues.select(c, selecting); }

    @Override
    public boolean canRelease(Cast c) {
        return c.point != null && c.safe(c.point) && c.safe(c.player.position());
    }

    @Override
    public void release(Cast c) {
        AbilityVisuals.cancelSkill(c);
        InkCastCues.release(c);
        InkPortals.deploy(c, c.player.position(), c.point, DURATION_TICKS);
    }
}
