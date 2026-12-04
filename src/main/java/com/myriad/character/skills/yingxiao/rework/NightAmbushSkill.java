package com.myriad.character.skills.yingxiao.rework;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;

import java.util.List;
import java.util.Map;

/** P-B「孤影伏击」：孤立敌方英雄 4 格内无其他敌方英雄时首次直接伤害追加物理伤害（每目标 6s ICD）；影分身技能命中独立再触发一次 50% 威力。 */
public final class NightAmbushSkill extends AbilitySkill {
    public static final double ISOLATION_RADIUS = 4.0;
    public static final int ICD_TICKS = 120;
    public static final float CLONE_POWER_RATIO = 0.50f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.physicalFromSpell(30, 16f, .25f, .35f);

    public NightAmbushSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "isolationRadius", ISOLATION_RADIUS,
                "icdSeconds", ICD_TICKS / 20.0,
                "clonePercent", Math.round(100 * CLONE_POWER_RATIO));
    }

    @Override
    public void onHit(AbilityRuntime.Hit h) {
        if (!h.direct()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        if (!c.hero(h.target())) return;
        if (c.enemies(h.target().position(), ISOLATION_RADIUS).stream().anyMatch(t -> t != h.target() && c.hero(t))) {
            return;
        }
        boolean fromClone = ShadowClones.isCloneAttack();
        var m = c.memory(fromClone ? "clone" : "body");
        if (m.targets.getOrDefault(h.target().getUUID(), 0L) > c.now()) return;
        m.targets.put(h.target().getUUID(), c.now() + ICD_TICKS);
        AbilityVisuals.burst(c, h.target().position().add(0, h.target().getBbHeight() * .45, 0), .65);
        float amount = DAMAGE.value(c) * (fromClone ? CLONE_POWER_RATIO : 1.0f);
        c.damage(h.target(), amount, DAMAGE.kind(), false);
    }

    @Override
    public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
