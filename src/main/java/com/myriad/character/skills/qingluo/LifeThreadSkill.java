package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * 主要 B E-B：千丝渡厄（单核保 C · 远程抽苞急救）
 * 为指向的 12 格内友军（无则自身）施加 150 + 42(r-1) + 65%S 护盾 4 秒并维系 4 秒渡厄灵丝
 * （超过 15 格、隔墙或死亡断丝，每秒治疗 22 + 9(r-1) + 16%S）；
 * 灵丝期间场上任意己方灵苞绽放时远程传导 60% 盛放治疗与减速/禁锢净化；
 * 队友血量跌破 30% 时自动隔空引爆最近 1 株灵苞按盛开 80% 急救抬血（每次施法至多 1 次）。
 */
public final class LifeThreadSkill extends AbilitySkill {
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 112.5f, 31.5f, 0.4875f);
    private static final SupportAmount HEAL = new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 16.5f, 6.75f, 0.12f);
    public static final double CAST_RANGE = 12.0;
    public static final double BREAK_RANGE = 15.0;
    public static final int DURATION_TICKS = 80;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD, HEAL); }

    public LifeThreadSkill(Definition definition) { super(definition); }

    @Override
    public void release(Cast c) {
        LivingEntity picked = c.target(CAST_RANGE, true);
        final LivingEntity ally = picked == null ? c.player : picked;
        StaffHandCues.release(c, ally == c.player);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                ally == c.player
                        ? com.myriad.network.payload.WeaponPosePayload.Move.IAI_SWEEP
                        : com.myriad.network.payload.WeaponPosePayload.Move.IAI_GUARD,
                12);
        c.shield(ally, SHIELD.value(c), DURATION_TICKS);
        SpiritBuds.registerThread(c.player, ally, DURATION_TICKS);
        double breakSq = BREAK_RANGE * BREAK_RANGE;
        int visual = c.newVisualInstance();
        Runnable stop = () -> {
            SpiritBuds.clearThread(c.player);
            StaffHandCues.select(c, false);
            com.myriad.network.payload.WeaponPosePayload.play(c.player,
                    com.myriad.network.payload.WeaponPosePayload.Move.RELAX, 3);
            AbilityVisuals.finishFlight(c, visual);
        };
        c.whileActive(DURATION_TICKS, a -> {
            if (!ally.isAlive() || ally.level() != c.player.level()
                    || (ally != c.player && (ally.distanceToSqr(c.player) > breakSq || !c.player.hasLineOfSight(ally)))) {
                stop.run();
                c.player.level().playSound(null, c.player.getX(), c.player.getY(), c.player.getZ(),
                        SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.PLAYERS, 0.45f, 1.35f);
                return false;
            }
            if (a > 0 && a % 20 == 0) HerbVisuals.heal(c, ally, HEAL.value(c), .64);
            if (a >= DURATION_TICKS) {
                stop.run();
                return false;
            }
            if (a >= 8 && a % 4 == 0) {
                StaffHandCues.select(c, true);
                com.myriad.network.payload.WeaponPosePayload.play(c.player,
                        com.myriad.network.payload.WeaponPosePayload.Move.FOLLOW_READY, 8);
            }
            if (a % 4 == 0) {
                HerbVisuals.targetBeam(c, ally, c.player.position().add(0, .85, 0), ally.position().add(0, .85, 0),
                        .11, HerbVfxGeometry.ANGLE_THREAD_TETHER, 7, visual);
            }
            return true;
        }, stop);
    }

    @Override public void present(Cast c) { AbilityVisuals.seal(c, c.player.position(), 1, false); }
}
