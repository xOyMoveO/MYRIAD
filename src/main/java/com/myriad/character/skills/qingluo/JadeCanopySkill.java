package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.List;

/**
 * 终极 B R-B：悬壶借命（逆天改命·悬壶借命救场）
 * 为自身及 8 格内可见友军施加 95 + 40(r-1) + 38%S 群奶、190 + 75(r-1) + 60%S 护盾（5s）与 20% 加速（3s）；
 * 同时为准星指向 12 格内 1 名友方英雄（未指向则自动选取 8 格内生命比例最低的友方英雄，单人选自身）施加 4 秒「悬壶借命」。
 */
public final class JadeCanopySkill extends AbilitySkill {
    private static final SupportAmount HEAL = new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 71.25f, 30f, 0.285f);
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 142.5f, 56.25f, 0.45f);
    public static final double AOE_RADIUS = 8.0;
    public static final double WARD_AIM_RANGE = 12.0;
    public static final int SHIELD_TICKS = 100; // 5s
    public static final float HASTE_BONUS = 0.20f;
    public static final int HASTE_TICKS = 60;   // 3s

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(HEAL, SHIELD); }

    public JadeCanopySkill(Definition definition) { super(definition); }

    @Override
    public void release(Cast c) {
        StaffHandCues.release(c);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.DOME, 16);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.MARK_TICK, 4);
        // 先选定借命目标（在群奶抬血前按当前生命比例判断）
        ServerPlayer wardTarget = selectWardTarget(c);

        float heal = HEAL.value(c);
        float shield = SHIELD.value(c);
        List<LivingEntity> allies = new ArrayList<>(c.allies(c.player.position(), AOE_RADIUS));
        if (!allies.contains(c.player)) allies.add(c.player);
        for (var ally : allies) {
            HerbVisuals.heal(c, ally, heal, .85);
            c.shield(ally, shield, SHIELD_TICKS);
            c.slow(ally, -HASTE_BONUS, HASTE_TICKS);
        }
        if (wardTarget != null) {
            BorrowedLife.apply(c.player, wardTarget);
        }
    }

    private static ServerPlayer selectWardTarget(Cast c) {
        LivingEntity aimed = c.target(WARD_AIM_RANGE, true);
        if (aimed instanceof ServerPlayer sp && sp.isAlive()) {
            return sp;
        }
        ServerPlayer lowest = c.player;
        float lowestRatio = c.player.getHealth() / Math.max(1f, c.player.getMaxHealth());
        for (var ally : c.allies(c.player.position(), AOE_RADIUS)) {
            if (ally instanceof ServerPlayer sp && sp.isAlive()) {
                float ratio = sp.getHealth() / Math.max(1f, sp.getMaxHealth());
                if (ratio < lowestRatio) {
                    lowestRatio = ratio;
                    lowest = sp;
                }
            }
        }
        return lowest;
    }

    @Override public void present(Cast c) { AbilityVisuals.field(c, c.player.position(), AOE_RADIUS, 24); }
}
