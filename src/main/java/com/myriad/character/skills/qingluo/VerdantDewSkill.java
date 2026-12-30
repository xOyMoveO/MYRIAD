package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.world.entity.LivingEntity;

/**
 * 常规一 Q：青藤玉露（指花瞬爆 / 指友催熟）
 * 1) 准星指向 14 格内己方灵苞：瞬间催熟并原地绽放，且返还 Q 当前冷却 2 秒（40 刻）；
 * 2) 未指向灵苞时，直接治疗 12 格内指向的可见友军（无则自身）并加速 15% 持续 1.5s，
 *    同时使受疗目标 3.5 格内所有己方初生灵苞获得 +50% 成长进度。
 */
public final class VerdantDewSkill extends AbilitySkill {
    private static final SupportAmount HEAL = new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 42f, 9f, 0.13f);
    public static final float DEBT_RESCUE = .10f;
    public static final double BUD_AIM_RANGE = 14.0;
    public static final double ALLY_RANGE = 12.0;
    public static final int BUD_COOLDOWN_REFUND_TICKS = 40;
    public static final double NEARBY_BUD_RADIUS = 3.5;
    public static final float NEARBY_BUD_GROWTH = 50f;
    public static final float HASTE_BONUS = 0.15f;
    public static final int HASTE_TICKS = 30;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(HEAL); }

    public VerdantDewSkill(Definition definition) { super(definition); }

    @Override
    public void release(Cast c) {
        SpiritBuds.Bud aimed = SpiritBuds.findAimedBud(c.player, BUD_AIM_RANGE);
        if (aimed != null) {
            c.offensiveAction();
            StaffHandCues.release(c, false);
            com.myriad.network.payload.WeaponPosePayload.aimed(c.player,
                    com.myriad.network.payload.WeaponPosePayload.Move.NEEDLE, 10,
                    aimed.pos.subtract(c.player.position()));
            com.myriad.network.payload.WeaponPosePayload.play(c.player,
                    com.myriad.network.payload.WeaponPosePayload.Move.MARK_TICK, 4);
            HerbVisuals.beam(c, c.player.position().add(0, 1.0, 0), aimed.pos.add(0, 0.55, 0), .14, 0, 8);
            SpiritBuds.forceBloom(c, aimed);
            int remaining = c.data.getCooldown(getId());
            if (remaining > 0) {
                c.data.setCooldown(getId(), Math.max(0, remaining - BUD_COOLDOWN_REFUND_TICKS));
            }
            return;
        }
        LivingEntity ally = c.target(ALLY_RANGE, true);
        if (ally == null) ally = c.player;
        StaffHandCues.release(c, ally == c.player);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                ally == c.player
                        ? com.myriad.network.payload.WeaponPosePayload.Move.BOUNDARY
                        : com.myriad.network.payload.WeaponPosePayload.Move.CLEAVE,
                11);
        float before = ally.getHealth();
        float heal = HEAL.value(c);
        if (ally instanceof net.minecraft.server.level.ServerPlayer target && BorrowedLife.claimDew(c.player, target))
            heal += target.getMaxHealth() * DEBT_RESCUE;
        c.heal(ally, heal);
        if (ally.getHealth()>before) com.myriad.game.intro.Trial.healed(c.player,ally,false);
        c.slow(ally, -HASTE_BONUS, HASTE_TICKS);
        SpiritBuds.accelerateNear(c.player, ally.position(), NEARBY_BUD_RADIUS, NEARBY_BUD_GROWTH);
        HerbVisuals.targetBeam(c, ally, c.player.position().add(0, 1, 0), ally.position().add(0, 1, 0), .12, 0, 6, 0);
        HerbVisuals.restoration(c, ally, .9);
    }

    @Override public void present(Cast c) { AbilityVisuals.seal(c, c.player.position(), .7, false); }
}
