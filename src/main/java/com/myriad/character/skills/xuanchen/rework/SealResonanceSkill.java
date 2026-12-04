package com.myriad.character.skills.xuanchen.rework;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.player.PlayerDataProvider;

import java.util.List;
import java.util.Map;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** P-B 符印共鸣：直接主动技能标记 4 秒，另一直接技能引爆（6 秒目标 ICD）；穿门挂『强效墨印』可由普攻引爆，穿门引爆 +25% 伤害并返还 W 2 秒冷却。 */
public final class SealResonanceSkill extends AbilitySkill {
    public static final int MARK_TICKS = 80;
    public static final int INTERNAL_COOLDOWN = 120;
    public static final float PORTALED_BONUS_DAMAGE = 1.25f;
    public static final int W_COOLDOWN_REFUND_TICKS = 40;
    private static final String PORTAL_SKILL_ID = "g1_xuanchen_n2";

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "markSeconds", MARK_TICKS / 20.0,
                "procSeconds", INTERNAL_COOLDOWN / 20.0,
                "portaledBonusPercent", Math.round(100 * (PORTALED_BONUS_DAMAGE - 1.0f)),
                "wRefundSeconds", W_COOLDOWN_REFUND_TICKS / 20.0);
    }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 35, 14.4f, 0.3f);

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public SealResonanceSkill(Definition definition) {
        super(definition);
    }

    @Override
    public void onHit(AbilityRuntime.Hit h) {
        Cast c = AbilityRuntime.context(h.player(), this);
        if (!c.hero(h.target())) return;
        var m = c.memory(h.target().getUUID().toString());
        if (m.cooldown > c.now()) return;
        boolean portaledHit = !h.basic() && InkPortals.isCurrentHitPortaled();

        if (m.until > c.now()) {
            boolean canDetonate = h.basic() ? m.count > 0 : !m.tag.equals(h.skillId());
            if (!canDetonate) {
                if (portaledHit && m.count == 0) {
                    m.count = 1;
                }
                return;
            }
            m.until = 0;
            m.tag = "";
            m.count = 0;
            m.cooldown = c.now() + INTERNAL_COOLDOWN;
            c.data.setBuff(InkPortals.BUFF_PB_CD, INTERNAL_COOLDOWN);
            float dmg = DAMAGE.value(c) * (portaledHit ? PORTALED_BONUS_DAMAGE : 1.0f);
            AbilityVisuals.burst(c, h.target().position(), portaledHit ? 0.95 : 0.75);
            c.damage(h.target(), dmg, DAMAGE.kind(), false);
            if (portaledHit) {
                int currentW = c.data.getCooldown(PORTAL_SKILL_ID);
                if (currentW > 0) {
                    c.data.setCooldown(PORTAL_SKILL_ID,
                            Math.max(0, currentW - W_COOLDOWN_REFUND_TICKS));
                }
            }
            PlayerDataProvider.syncToClient(c.player);
            return;
        }

        if (h.basic()) return;
        m.until = c.now() + MARK_TICKS;
        m.tag = h.skillId();
        m.count = portaledHit ? 1 : 0;
        var target = h.target();
        c.whileActive(MARK_TICKS, age -> {
            if (m.until <= c.now() || !target.isAlive()) return false;
            if (age % 5 == 0) InkVisuals.halfSeal(c, target);
            return true;
        });
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
