package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.world.phys.Vec3;

/**
 * 主要 A E-A：护心丹阵（温室双苞护盾阵）
 * 14 格内选点展开半径 4.5 格护心丹阵持续 4 秒，每秒为阵内友军刷新 80 + 25(r-1) + 35%S 护盾（持续 1.25s）；
 * 展开瞬间在阵边缘对称种下 2 株初生灵苞，阵存续期间阵内己方灵苞成长速度翻倍（2.5 秒成熟）且免疫敌方踩踏破坏。
 */
public final class HeartPillArraySkill extends AbilitySkill {
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 80, 25f, .35f);
    public static final double RANGE = 14.0;
    public static final double RADIUS = 4.5;
    public static final int DURATION_TICKS = 80;
    public static final int SHIELD_TICKS = 25;
    public static final double BUD_EDGE_OFFSET = 3.5;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }

    public HeartPillArraySkill(Definition definition) { super(definition); }

    @Override public boolean needsPoint() { return true; }
    @Override public double pointRange(Cast c) { return RANGE; }
    @Override public double previewRadius(Cast c) { return RADIUS; }
    @Override public void selectionPose(Cast c, boolean active) { StaffHandCues.select(c, active); }

    @Override
    public void release(Cast c) {
        StaffHandCues.release(c);
        Vec3 at = c.point;
        SpiritBuds.registerArray(c.player, at, RADIUS, DURATION_TICKS);
        Vec3 fwd = c.forward(1);
        Vec3 side = new Vec3(-fwd.z, 0, fwd.x);
        if (side.lengthSqr() < 1e-4) side = new Vec3(1, 0, 0);
        else side = side.normalize();
        SpiritBuds.spawn(c.player, at.add(side.scale(BUD_EDGE_OFFSET)), 0f);
        SpiritBuds.spawn(c.player, at.subtract(side.scale(BUD_EDGE_OFFSET)), 0f);

        pulse(c, at);
        c.repeat(DURATION_TICKS, 20, i -> pulse(c, at));
    }

    @Override public void present(Cast c) { AbilityVisuals.field(c, c.point, RADIUS, DURATION_TICKS); }

    private static void pulse(Cast c, Vec3 at) {
        float amount = SHIELD.value(c);
        boolean shieldedSelf = false;
        for (var ally : c.allies(at, RADIUS)) {
            c.shield(ally, amount, SHIELD_TICKS);
            AbilityVisuals.shield(c, ally);
            if (ally == c.player) shieldedSelf = true;
        }
        if (!shieldedSelf && c.player.isAlive() && c.player.position().distanceToSqr(at) <= RADIUS * RADIUS) {
            c.shield(c.player, amount, SHIELD_TICKS);
            AbilityVisuals.shield(c, c.player);
        }
        AbilityVisuals.burst(c, at, 4.2);
    }
}
