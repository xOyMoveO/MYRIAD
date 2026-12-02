package com.myriad.character.skills.qingluo.rework;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.world.entity.LivingEntity;

/**
 * 被动 A：仁心（仁心续花·残血双保流）
 * - 己方灵苞自然成熟由 5 秒缩短至 4 秒（SpiritBuds.PA_GROW_TICKS）；
 * - 技能或灵苞实际治疗/护盾 <60% 生命友军时，额外急救 22 + 10(r-1) + 20%S 并加速 15% 持续 2 秒（同目标 4 秒冷却）；
 * - 盛开灵苞救治到 <60% 血量友军时，在青萝身边补种 1 株初生灵苞（内置 8 秒冷却，由 SpiritBuds 结算）。
 */
public final class KindHerbalistSkill extends AbilitySkill {
    private static final SupportAmount HEAL = new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 22, 10f, .20f);
    public static final float LOW_HP_THRESHOLD = 0.60f;
    public static final float HASTE_BONUS = 0.15f;
    public static final int HASTE_TICKS = 40;
    public static final int PER_TARGET_COOLDOWN_TICKS = 80;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(HEAL); }

    public KindHerbalistSkill(Definition definition) { super(definition); }

    @Override
    public void onSupport(Cast c, LivingEntity t) {
        var m = c.memory(t.getUUID().toString());
        if (t.getHealth() >= t.getMaxHealth() * LOW_HP_THRESHOLD || m.cooldown > c.now()) return;
        m.cooldown = c.now() + PER_TARGET_COOLDOWN_TICKS;
        c.heal(t, HEAL.value(c));
        c.slow(t, -HASTE_BONUS, HASTE_TICKS);
        HerbVisuals.restoration(c, t, .65);
    }

    @Override public void release(Cast c) {}
}
