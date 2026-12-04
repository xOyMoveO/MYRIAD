package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.game.JiarenManager;
import com.myriad.game.LaneSystem;
import com.myriad.game.MonsterManager;
import net.minecraft.world.entity.LivingEntity;
import java.util.List;

final class SteadyDusk extends LuoxiaSkill {
    SteadyDusk(Definition definition) { super(definition); }
    static final int FULL_TICKS = 20;
    static final double RANGE = 26;
    static final float SWEET_SPOT_MISSING_HP_PCT = 0.08f;
    static final float MONSTER_EXECUTE_CAP = 150.0f;
    private static final float INITIAL_MULTIPLIER = 1.21f;
    private static final float MULTIPLIER_PER_RANK = .05f;
    private static final AbilityDamageFormula FULL_DRAW =
            AbilityDamageFormula.physicalAttack(DamageCalc.Kind.PHYSICAL, 0, 0, INITIAL_MULTIPLIER)
                    .withScaleGrowth(MULTIPLIER_PER_RANK);

    static float multiplier(int rank) {
        return INITIAL_MULTIPLIER + MULTIPLIER_PER_RANK * Math.clamp(rank - 1, 0, 4);
    }

    static float missingHealth(LivingEntity target) {
        if (target == null || LaneSystem.isBuilding(target)) return 0f;
        if (JiarenManager.isJiaren(target.getUUID())) {
            return Math.max(0f, JiarenManager.MAX_HP - JiarenManager.hp(target.getUUID()));
        }
        if (MonsterManager.isMonster(target)) {
            return Math.max(0f, MonsterManager.modMaxHealth(target) - MonsterManager.modHealth(target));
        }
        if (LaneSystem.isManaged(target)) {
            return Math.max(0f, LaneSystem.maxHealth(target) - LaneSystem.health(target));
        }
        return Math.max(0f, target.getMaxHealth() - target.getHealth());
    }

    static float executeBonus(LivingEntity target, float missingPct, float monsterCap) {
        if (target == null || LaneSystem.isBuilding(target) || missingPct <= 0f) return 0f;
        float raw = missingHealth(target) * missingPct;
        if (MonsterManager.isMonster(target) && monsterCap > 0f) {
            raw = Math.min(raw, monsterCap);
        }
        return raw;
    }

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(FULL_DRAW);
    }
    @Override public void release(Cast c) {}
}
