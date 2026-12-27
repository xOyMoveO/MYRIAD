package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.registry.ModAttributes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * 被动 B：采灵化露（以敌养花·采露回蓝流）
 * - 普攻或技能直接命中敌方单位攒 1 枚药露（最多 3 枚）；命中敌方英雄同时为 18 格内己方初生灵苞 +20% 成长进度；
 * - 下次治疗/护盾技能或灵苞绽放消耗全部药露：每枚额外治疗 15 + 6(r-1) + 12%S 并为青萝回复 12 点法力。
 */
public final class HerbalEssenceSkill extends AbilitySkill {
    private static final SupportAmount HEAL = new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 11.25f, 4.5f, 0.09f);
    public static final int MAX_STACKS = 3;
    public static final float MANA_PER_STACK = 12f;
    public static final double HERO_HIT_BUD_RADIUS = 18.0;
    public static final float HERO_HIT_BUD_GROWTH = 20f;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(HEAL); }

    public HerbalEssenceSkill(Definition definition) { super(definition); }

    @Override
    public void onHit(AbilityRuntime.Hit h) {
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (c.now() - m.last < 4 || (!h.basic() && m.tag.equals(h.skillId() + "/" + AbilityRuntime.sourceCast()))) return;
        m.last = c.now();
        m.tag = h.basic() ? "" : h.skillId() + "/" + AbilityRuntime.sourceCast();
        m.count = Math.min(MAX_STACKS, m.count + 1);
        c.buff(getId() + "_ready", m.count > 0 ? 200 : 0);
        c.data.setBuff("g2_qingluo_pb_stacks", m.count);
        if (h.target() instanceof ServerPlayer) {
            SpiritBuds.accelerateNear(h.player(), h.player().position(), HERO_HIT_BUD_RADIUS, HERO_HIT_BUD_GROWTH);
        }
    }

    @Override
    public void onSupport(Cast c, LivingEntity t) {
        var m = c.memory();
        int stacks = m.count;
        if (stacks <= 0) return;
        m.count = 0;
        c.buff(getId() + "_ready", 0);
        c.data.setBuff("g2_qingluo_pb_stacks", 0);
        c.heal(t, stacks * HEAL.value(c));
        float maxMana = (float) c.player.getAttributeValue(ModAttributes.MAX_MANA);
        c.data.setMana(Math.min(maxMana, c.data.getMana() + stacks * MANA_PER_STACK));
        AbilityVisuals.cancelSkill(c);
        HerbVisuals.dewClearSound(c);
        HerbVisuals.restoration(c, t, .8);
    }

    @Override public void release(Cast c) {}

    @Override
    public void tickPassive(Cast c) {
        int count = c.memory().count;
        c.buff(getId() + "_ready", count > 0 ? 20 : 0);
        c.data.setBuff("g2_qingluo_pb_stacks", count);
        if (count > 0 && c.now() % 6 == 0) HerbVisuals.essence(c, count);
    }
}
