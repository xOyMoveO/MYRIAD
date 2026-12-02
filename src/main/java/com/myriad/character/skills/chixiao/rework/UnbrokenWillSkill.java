package com.myriad.character.skills.chixiao.rework;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * 被动 B「不屈锋骨」：
 * - 每损失 10% 最大生命，正面承伤蓄势效率提高 +12%；
 * - 自身生命 ≤50% 且通过 E/R 泄出 ≥50 豪烈势，或血线首次跌破 40% 承伤时（内置冷却 10s/200t），
 *   获得持续 3s 的 95 + 32(r-1) + 0.50×额外物攻 护盾并回复 8% 已损生命。
 */
public final class UnbrokenWillSkill extends AbilitySkill {
    public static final double VALOR_BONUS_PER_10_MISSING = 0.12;
    public static final double VENT_HEALTH_RATIO = 0.50;
    public static final double DROP_HEALTH_RATIO = 0.40;
    public static final int COOLDOWN_TICKS = 200;
    public static final int SHIELD_TICKS = 60;
    public static final float HEAL_MISSING_RATIO = 0.08f;

    private static final SupportAmount SHIELD = new SupportAmount(
            SupportEffect.SHIELD, SupportScaling.BONUS_PHYSICAL, 95, 32, 0.50f);

    public UnbrokenWillSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    public static void onVent(ServerPlayer player, int vented) {
        if (vented < ChixiaoValor.EMPOWERED_THRESHOLD) return;
        if (player.getHealth() <= player.getMaxHealth() * VENT_HEALTH_RATIO) {
            tryTrigger(player);
        }
    }

    public static void onLowHealthDamage(ServerPlayer player) {
        if (player.isAlive() && player.getHealth() <= player.getMaxHealth() * DROP_HEALTH_RATIO) {
            tryTrigger(player);
        }
    }

    private static void tryTrigger(ServerPlayer player) {
        if (!ChixiaoValor.hasSelectedPassive(player, UnbrokenWillSkill.class)) return;
        AbilitySkill skill = FirstGroupSkills.node("chixiao", 1);
        Cast c = AbilityRuntime.context(player, skill);
        var m = c.memory();
        if (m.cooldown > c.now()) return;
        m.cooldown = c.now() + COOLDOWN_TICKS;
        c.buff(ChixiaoValor.BUFF_PB_CD, COOLDOWN_TICKS);
        c.shield(c.player, SHIELD.value(c), SHIELD_TICKS);
        float missing = Math.max(0.0f, c.player.getMaxHealth() - c.player.getHealth());
        if (missing > 0.0f) {
            c.heal(c.player, missing * HEAL_MISSING_RATIO);
        }
        PlayerDataProvider.syncToClient(c.player);
    }

    @Override
    public void tickPassive(Cast c) {
        if (c.memory().cooldown <= c.now() && c.player.getHealth() <= c.player.getMaxHealth() * VENT_HEALTH_RATIO) {
            AbilityVisuals.ready(c);
        }
    }

    @Override
    public void release(Cast c) {}
}
