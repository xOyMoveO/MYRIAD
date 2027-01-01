package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.world.phys.Vec3;

/**
 * 终极 A R-A：万木春晖（全图催熟·二段万苞连爆春林）
 * 14 格内选点唤出半径 7 格春林持续 5 秒，每秒为林中可见友军治疗 45 + 22(r-1) + 22%S（共 5 跳）；
 * 开启瞬间在林内对称补种 3 株灵苞（上限临时扩容至 5 株）并将 24 格内所有己方灵苞瞬间催熟且免疫敌踩；
 * 展开 1.5 秒后可二段主动引爆（或 5 秒结束自动触发）——同时引爆 24 格内全部己方灵苞（同目标后续株按 50% 衰减）。
 */
public final class SpringGroveSkill extends AbilitySkill {
    private static final SupportAmount HEAL = new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 33.75f, 16.5f, 0.165f);
    public static final double RANGE = 14.0;
    public static final double RADIUS = 7.0;
    public static final int DURATION_TICKS = 100; // 5s (5 pulses)
    public static final double SPAWN_RING_RADIUS = 3.2;
    public static final int SPAWN_COUNT = 3;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(HEAL); }

    public SpringGroveSkill(Definition definition) { super(definition); }

    @Override public boolean needsPoint() { return true; }
    @Override public double pointRange(Cast c) { return RANGE; }
    @Override public double previewRadius(Cast c) { return RADIUS; }
    @Override public void selectionPose(Cast c, boolean active) {
        StaffHandCues.select(c, active);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                active ? com.myriad.network.payload.WeaponPosePayload.Move.MOON_READY
                        : com.myriad.network.payload.WeaponPosePayload.Move.RELAX,
                active ? 8 : 3);
    }

    @Override public boolean recastAvailable(Cast c) { return SpiritBuds.canDetonateGrove(c.player); }
    @Override public boolean recastWhileMoving() { return true; }
    @Override public boolean recastWhileRooted() { return true; }

    @Override
    public void recast(Cast c) {
        c.offensiveAction();
        StaffHandCues.release(c);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.RECAST_LIFT, 13);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.MARK_TICK, 4);
        SpiritBuds.detonateGrove(c);
    }

    @Override
    public void release(Cast c) {
        StaffHandCues.release(c);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.FINAL, 16);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.MARK_TICK, 4);
        Vec3 at = c.point;
        SpiritBuds.registerGrove(c.player, at, DURATION_TICKS);
        for (int i = 0; i < SPAWN_COUNT; i++) {
            double angle = i * (Math.PI * 2.0 / SPAWN_COUNT);
            Vec3 offset = new Vec3(Math.cos(angle) * SPAWN_RING_RADIUS, 0, Math.sin(angle) * SPAWN_RING_RADIUS);
            SpiritBuds.spawn(c.player, BudPlacement.offset(c.player, at, offset), 100f);
        }
        c.repeat(DURATION_TICKS, 20, i -> {
            float amount = HEAL.value(c);
            boolean healedSelf = false;
            for (var ally : c.allies(at, RADIUS)) {
                HerbVisuals.heal(c, ally, amount, .74);
                if (ally == c.player) healedSelf = true;
            }
            if (!healedSelf && c.player.isAlive() && c.player.position().distanceToSqr(at) <= RADIUS * RADIUS) {
                HerbVisuals.heal(c, c.player, amount, .74);
            }
            AbilityVisuals.burst(c, at, 2);
        });
    }

    @Override public void present(Cast c) { AbilityVisuals.field(c, c.point, RADIUS, DURATION_TICKS); }
}
