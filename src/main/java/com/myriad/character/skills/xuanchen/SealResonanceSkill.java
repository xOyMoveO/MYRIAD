package com.myriad.character.skills.xuanchen;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.sounds.SoundEvents;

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
                    int visual = (int) m.last;
                    if (visual <= 0) {
                        visual = c.newVisualInstance();
                        m.last = visual;
                    }
                    InkVisuals.halfSeal(c, h.target(), true, visual);
                    InkVisuals.soundAt(c, h.target().position().add(0, 0.9, 0),
                            SoundEvents.AMETHYST_BLOCK_CHIME, 0.45f, 1.25f);
                }
                return;
            }
            int visual = (int) m.last;
            m.until = 0;
            m.tag = "";
            m.count = 0;
            m.last = 0;
            m.cooldown = c.now() + INTERNAL_COOLDOWN;
            c.data.setBuff(InkPortals.BUFF_PB_CD, INTERNAL_COOLDOWN);
            if (visual > 0) AbilityVisuals.finishFlight(c, visual);
            float dmg = DAMAGE.value(c) * (portaledHit ? PORTALED_BONUS_DAMAGE : 1.0f);
            AbilityVisuals.burst(c, h.target().position(), portaledHit ? 0.95 : 0.75);
            InkVisuals.soundAt(c, h.target().position().add(0, 0.9, 0),
                    SoundEvents.AMETHYST_CLUSTER_BREAK, portaledHit ? 0.78f : 0.62f, portaledHit ? 1.42f : 1.22f);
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
        int visual = c.newVisualInstance();
        m.until = c.now() + MARK_TICKS;
        m.tag = h.skillId();
        m.count = portaledHit ? 1 : 0;
        m.last = visual;
        var target = h.target();
        InkVisuals.soundAt(c, target.position().add(0, 0.9, 0),
                SoundEvents.BOOK_PAGE_TURN, 0.46f, portaledHit ? 1.12f : 0.88f);
        c.whileActive(MARK_TICKS, age -> {
            if (m.until <= c.now() || m.last != visual || !target.isAlive()) {
                if (m.last == visual) m.last = 0;
                AbilityVisuals.finishFlight(c, visual);
                return false;
            }
            if (age % 5 == 0) InkVisuals.halfSeal(c, target, m.count > 0, visual);
            return true;
        }, () -> {
            if (m.last == visual) m.last = 0;
            AbilityVisuals.finishFlight(c, visual);
        });
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
