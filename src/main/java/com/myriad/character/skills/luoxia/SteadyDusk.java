package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.MonsterManager;
import java.util.List;
import java.util.Map;
import net.minecraft.world.entity.LivingEntity;

final class SteadyDusk extends LuoxiaSkill {

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("full_draw_action_ticks", FULL_TICKS, "range_blocks", RANGE,
                "full_draw_damage_multiplier", multiplier(rank), "sweet_execute_ratio", SWEET_SPOT_MISSING_HP_PCT,
                "monster_execute_cap_hp", MONSTER_EXECUTE_CAP);
    }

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
