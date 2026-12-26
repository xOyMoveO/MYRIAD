package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import java.util.List;
import java.util.Map;

import static com.myriad.combat.DamageCalc.Kind.*;

/** P-A: 霜寒领域 — slowed/frosted basic attack +1 Frost stack (2.5s ICD); shatter deals bonus magic dmg & refunds Q/W 2s CD. */
public final class FrostStacksSkill extends AbilitySkill {
    public static final int BASIC_ICD_TICKS = 50;
    public static final int CD_REFUND_TICKS = 40;
    public static final int REFUND_INTERVAL_TICKS = 1;
    public static final int STACKS = FrostShatter.MAX_STACKS;
    public static final int STACK_WINDOW_TICKS = FrostShatter.STACK_WINDOW_TICKS;
    public static final int IMMUNITY_TICKS = FrostShatter.IMMUNITY_TICKS;
    public static final int ROOT_TICKS = FrostShatter.FREEZE_ROOT_TICKS;
    public static final int BRITTLE_TICKS = FrostShatter.BRITTLE_TICKS;

    private static final AbilityDamageFormula SHATTER_BONUS =
            AbilityDamageFormula.spellPower(MAGIC, 20, 10, .25f)
                    .segment("skill.myriad.damage.segment.shatter", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(SHATTER_BONUS);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "basic_icd", BASIC_ICD_TICKS / 20.0,
                "cd_refund", CD_REFUND_TICKS / 20.0,
                "stacks", STACKS,
                "root", ROOT_TICKS / 20.0,
                "brittle", BRITTLE_TICKS / 20.0,
                "immunity", IMMUNITY_TICKS / 20.0);
    }

    public FrostStacksSkill(Definition definition) {
        super(definition);
    }

    public static float shatterBonus(Cast c) {
        return SHATTER_BONUS.value(c);
    }

    @Override public void onHit(AbilityRuntime.Hit hit) {
        if (!hit.basic()) return;
        Cast cast = AbilityRuntime.context(hit.player(), this);
        var target = hit.target();
        if (!AbilityRuntime.isSlowed(target) && !FrostShatter.hasFrostOrBrittle(hit.player(), target)) {
            return;
        }
        var mem = cast.memory(target.getUUID().toString());
        long now = cast.now();
        if (now < mem.cooldown) return;
        mem.cooldown = now + BASIC_ICD_TICKS;
        FrostShatter.addStacks(cast, target, 1);
    }

    @Override public void release(Cast cast) {}
}
