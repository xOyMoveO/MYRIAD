package com.myriad.character.skills.keheng;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.character.ability.*;
import com.myriad.combat.DamageCalc;
import java.util.List;
public final class BeyondOneSecondSkill extends KehengSkill {
    public static final double RANGE = 12, RADIUS = 5;
    public static final int WARNING_TICKS = 13, DURATION_TICKS = 60, PULSE_MARKS_EVERY = 2, SHATTER_CAP = KehengTimeFields.DOME_SHATTER_CAP;
    public static double flightRate(int rank) { return .4 - .05 * (rank - 1); }
    public static double actionRate(int rank) { return flightRate(rank) - .05; }
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 24, 9.2f, .12f)
            .segment("skill.myriad.damage.per_pulse", 6);
    private static final AbilityDamageFormula SHATTER_DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 35, 15f, .18f)
            .segment("skill.myriad.damage.segment.chrono_shatter", SHATTER_CAP);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, SHATTER_DAMAGE);
    }

    public BeyondOneSecondSkill(Definition d){super(d);}
    @Override public boolean needsPoint(){return true;}
    @Override public double pointRange(AbilityRuntime.Cast c){return RANGE;}
    @Override public double previewRadius(AbilityRuntime.Cast c){return RADIUS;}
    @Override public void release(AbilityRuntime.Cast c){c.offensiveAction();WeaponPosePayload.play(c.player, Move.DOME, 12);
        KehengTimeFields.dome(c,c.point,RADIUS,WARNING_TICKS,DURATION_TICKS,actionRate(c.rank),flightRate(c.rank),DAMAGE.value(c),SHATTER_DAMAGE.value(c));}
}
