package com.myriad.character.skills.luoxia;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.HeroProjectileTuning;
import java.util.List;
import java.util.Map;

public final class LastSun extends LuoxiaSkill {
    public static final double RANGE = 26;
    public static final double PIERCE_CONTINUE_RANGE = 8;
    public static final float PIERCE_FALLOFF_SCALE = 0.75f;
    public static final float MARK_MISSING_HP_PCT = 0.12f;
    public static final float MONSTER_EXECUTE_CAP = 240.0f;
    private static final double BASE_FLIGHT_SPEED = 3;

    public static double speedBlocksPerActionTick() {
        return BASE_FLIGHT_SPEED * HeroProjectileTuning.SPEED;
    }

    public static double entityPaddingBlocks() {
        return LuoxiaArrow.entityPadding(LuoxiaArrow.Shape.LAST_SUN);
    }
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(150, 6.75f, .50f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("range_blocks", RANGE, "windup_seconds", commitWindupTicks() / 20.0,
                "pierce_blocks", PIERCE_CONTINUE_RANGE, "pierce_damage_ratio", PIERCE_FALLOFF_SCALE,
                "mark_execute_ratio", MARK_MISSING_HP_PCT, "monster_execute_cap_hp", MONSTER_EXECUTE_CAP);
    }

    LastSun(Definition definition) { super(definition); }
    @Override public int commitWindupTicks() { return 10; }
    @Override public float windupWalkFactor(Cast c) { return .60f; }
    @Override public void windupPose(Cast c, boolean winding) {
        LuoxiaBowPose.windup(c, winding, null);
        if (winding) LuoxiaVfx.charge(c, false);
    }

    @Override public void release(Cast c) {
        LuoxiaBowPose.skill(c, com.myriad.network.LuoxiaBowPosePayload.Phase.RELEASE, 1, c.player.getLookAngle());
        LuoxiaVfx.shot(c, true, .90f);
        boolean[] pierced = {false};
        LuoxiaArrow.launchResolved(c, c.player.getLookAngle(), RANGE, BASE_FLIGHT_SPEED, LuoxiaArrow.Shape.LAST_SUN,
                false, 0, false, target -> {
                    if (!pierced[0]) {
                        boolean marked = DuskMark.hasActiveMark(c.player, target);
                        float damage = DAMAGE.value(c);
                        if (marked) {
                            damage += SteadyDusk.executeBonus(target, MARK_MISSING_HP_PCT, MONSTER_EXECUTE_CAP);
                        }
                        boolean hit = c.damage(target, damage, DamageCalc.Kind.PHYSICAL);
                        if (hit && marked) {
                            pierced[0] = true;
                            return new LuoxiaArrow.Impact(false, LuoxiaArrow.Feedback.HIT, PIERCE_CONTINUE_RANGE);
                        }
                        return new LuoxiaArrow.Impact(true, hit ? LuoxiaArrow.Feedback.HIT : LuoxiaArrow.Feedback.GRAZE);
                    }
                    boolean hit = c.damage(target, DAMAGE.value(c) * PIERCE_FALLOFF_SCALE, DamageCalc.Kind.PHYSICAL);
                    return new LuoxiaArrow.Impact(false, hit ? LuoxiaArrow.Feedback.HIT : LuoxiaArrow.Feedback.GRAZE);
                });
    }
}
