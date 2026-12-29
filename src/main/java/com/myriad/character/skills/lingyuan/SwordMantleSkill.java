package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.InputFailure;
import java.util.List;
import java.util.Map;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * W: 归剑化甲 — requires >=1 embedded sword within 22 blocks.
 * Recalls all embedded swords within 22 blocks dynamically over 5 action ticks toward Lingyuan's live position
 * (W->Q redirectable; stopped by walls/Wind Wall; 55% repeat; >=3 hits triggers 1.2s Sword Lock root + Q -30% CD).
 * Grants 4s shield (+20% per recalled sword up to 6 = +120%) and 2s 15% non-true damage reduction.
 */
public final class SwordMantleSkill extends AbilitySkill {
    public static final int SHIELD_TICKS = 80, GUARD_TICKS = 40,
            RECALL_TICKS = EmbeddedSwords.RECALL_ACTION_TICKS,
            MAX_SHIELD_SWORDS = 6,
            LOCK_SWORDS = EmbeddedSwords.SWORD_LOCK_MIN_HITS,
            LOCK_ROOT_TICKS = EmbeddedSwords.SWORD_LOCK_ROOT_TICKS;
    public static final double RECALL_RANGE = EmbeddedSwords.RECALL_RANGE, INCOMING_RATE = .85;
    public static final float SHIELD_BONUS_PER_SWORD = 0.20f, REPEAT_SCALE = EmbeddedSwords.RECALL_REPEAT_MULTIPLIER;

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 80, 30, .45f);

    @Override public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 45, 15, .32f).segment("skill.myriad.damage.segment.sword", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("range", RECALL_RANGE, "shield_time", SHIELD_TICKS / 20.0,
                "guard_time", GUARD_TICKS / 20.0, "guard_pct", (1 - INCOMING_RATE) * 100,
                "shield_bonus_pct", SHIELD_BONUS_PER_SWORD * 100, "root_time", LOCK_ROOT_TICKS / 20.0);
    }

    public SwordMantleSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean canRelease(Cast c) {
        return EmbeddedSwords.hasWithinRange(c.player, c.player.position(), RECALL_RANGE);
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return InputFailure.TARGET;
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        LingyuanHandCues.release(c);
        int recalled = EmbeddedSwords.recallToCaster(c, DAMAGE.value(c));
        float mult = 1.0f + SHIELD_BONUS_PER_SWORD * Math.min(MAX_SHIELD_SWORDS, recalled);
        c.shield(c.player, SHIELD.value(c) * mult, SHIELD_TICKS);
        c.memory().until = c.now() + GUARD_TICKS;
        SwordVisuals.mantle(c);
    }

    @Override public double incomingMultiplier(Cast c) {
        return c.memory().until > c.now() ? INCOMING_RATE : 1;
    }
}
