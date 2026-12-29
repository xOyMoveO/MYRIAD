package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * 主要 B E-B：千丝渡厄（单核保 C · 远程抽苞急救）
 * 起手提供护盾，之后每秒治疗连线目标。灵苞绽放传导与每次连线的一次急救由 SpiritBuds 结算。
 */
public final class LifeThreadSkill extends AbilitySkill {
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 112.5f, 24.5f, 0.32f);
    private static final SupportAmount HEAL = new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 16.5f, 4.5f, 0.08f);
    public static final double CAST_RANGE = 12.0;
    public static final double BREAK_RANGE = 15.0;
    public static final int DURATION_TICKS = 80;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD, HEAL); }

    @Override public java.util.Map<String, Number> descriptionFields(int rank) {
        return java.util.Map.of(
                "relayPercent", Math.round(100 * SpiritBuds.THREAD_RELAY_RATIO),
                "rescueThreshold", Math.round(100 * SpiritBuds.THREAD_RESCUE_THRESHOLD),
                "rescuePercent", Math.round(100 * SpiritBuds.THREAD_RESCUE_RATIO));
    }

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
