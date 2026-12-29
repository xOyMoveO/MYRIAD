package com.myriad.character.skills.keheng;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.character.ability.*;
import com.myriad.combat.DamageCalc;
import java.util.List;
public final class FinalPenetrationSkill extends KehengSkill {
    public static final int SHATTER_CAP = KehengTimeFields.CORRIDOR_SHATTER_CAP;
    public static final double SPLASH_RADIUS = KehengTimeFields.CORRIDOR_SPLASH_RADIUS;
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 330, 125, 1.35f)
            .segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula SHATTER_SPLASH = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 40, 18f, .20f)
            .segment("skill.myriad.damage.segment.chrono_splash", SHATTER_CAP);
    private static final AbilityDamageFormula MARK_EXECUTE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 45, 20f, .22f)
            .segment("skill.myriad.damage.segment.mark_execute", TimeTheft.MAX_MARKS);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, SHATTER_SPLASH, MARK_EXECUTE);
    }

    public FinalPenetrationSkill(Definition d){super(d);}
    @Override public void windupPose(AbilityRuntime.Cast c, boolean active) {
        WeaponPosePayload.windup(c, Move.LINE_READY, 16, active);
    }
    @Override public void release(AbilityRuntime.Cast c){
        var field=KehengTimeFields.corridor(c,c.player.position(),c.forward(1));
        c.windup(16,0,()->{
            c.offensiveAction();
            KehengTimeFields.penetrate(field,DAMAGE.value(c),SHATTER_SPLASH.value(c),MARK_EXECUTE.value(c));
            KehengTimeFields.remove(field);
        });
    }
}
