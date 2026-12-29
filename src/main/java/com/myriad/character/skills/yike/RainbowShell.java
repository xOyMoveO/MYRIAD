package com.myriad.character.skills.yike;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;

import com.myriad.character.ability.*;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.HeroProjectileTuning;
import java.util.List;
import java.util.Map;

/** The shell is paid at the muzzle, never when the Q input begins. */
public final class RainbowShell extends AbilitySkill {
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 95, 22.5f, .55f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.ofEntries(
                Map.entry("range_blocks", YikeStance.ShotForm.NORMAL.range),
                Map.entry("blast_radius_blocks", YikeStance.ShotForm.NORMAL.radius),
                Map.entry("flight_speed_blocks_per_second", YikeStance.ShotForm.NORMAL.speed * HeroProjectileTuning.SPEED),
                Map.entry("windup_seconds", commitWindupTicks() / 20.0),
                Map.entry("normal_cooldown_ticks", cooldownTicks(rank, false)),
                Map.entry("artillery_cooldown_ticks", cooldownTicks(rank, true)),
                Map.entry("max_refractions", YikeProjectiles.MAX_REFRACTIONS),
                Map.entry("first_refraction_bonus_percent", Math.round((YikeProjectiles.FIRST_REFRACTION_DAMAGE_MULTIPLIER - 1f) * 100f)),
                Map.entry("second_refraction_bonus_percent", Math.round((YikeProjectiles.SECOND_REFRACTION_DAMAGE_MULTIPLIER - YikeProjectiles.FIRST_REFRACTION_DAMAGE_MULTIPLIER) * 100f)),
                Map.entry("total_refraction_bonus_percent", Math.round((YikeProjectiles.SECOND_REFRACTION_DAMAGE_MULTIPLIER - 1f) * 100f)),
                Map.entry("refracted_speed_bonus_percent", Math.round((YikeProjectiles.REFRACTED_SPEED_MULTIPLIER - 1.0) * 100.0)),
                Map.entry("refracted_radius_bonus", YikeProjectiles.REFRACTED_RADIUS_BONUS));
    }

    public RainbowShell(Definition d){super(d);}
    @Override public int commitWindupTicks(){return 5;}
    @Override public float windupWalkFactor(AbilityRuntime.Cast c){return .5f;}
    @Override public boolean cooldownReady(AbilityRuntime.Cast c){return YikeStance.active(c.player)||super.cooldownReady(c);}
    @Override public int cooldownTicks(AbilityRuntime.Cast c){return cooldownTicks(c.rank, YikeStance.active(c.player));}
    public int cooldownTicks(int rank, boolean artillery) {
        return artillery ? 0 : getCooldownTicks(rank);
    }
    @Override public boolean canRelease(AbilityRuntime.Cast c){return c.data.skillLevel(getId())>0&&!PrismaticBeam.active(c.player)&&YikeStance.canFire(c);}
    @Override public void preparing(AbilityRuntime.Cast c){
        var eye=c.player.getEyePosition();var dir=YikeStance.active(c.player)?YikeStance.aim(c.player):c.player.getLookAngle();
        YikeVfx.event(c,"muzzle_charge",eye,YikeVfx.clipMuzzleAhead(c.player,eye,dir,.45),.35f,commitWindupTicks());
    }
    @Override public boolean hasOwnCastSound(){return true;}
    @Override public void release(AbilityRuntime.Cast c){
        c.offensiveAction();
        var p=c.player;var direction=YikeStance.active(p)?YikeStance.aim(p):p.getLookAngle();
        double range=YikeStance.shotRange(p),speed=YikeStance.shotSpeed(p),radius=YikeStance.shotRadius(p);
        float damage=DAMAGE.value(c)*YikeStance.multiplier(p);
        boolean artillery=YikeStance.active(p), mobile=YikeStance.mobile(p);int remaining=YikeStance.shots(p);
        if(artillery)YikeStance.shotCommitted(c);
        YikeProjectiles.shell(c,direction,range,speed,radius,damage,artillery,mobile);
        var recoil = !artillery ? Move.CANNON_SHOT : mobile ? Move.MOBILE_SHOT : Move.FIXED_SHOT;
        WeaponPosePayload.play(p, recoil, mobile ? 4 : 6);
        var eye=p.getEyePosition();
        YikeVfx.event(c,remaining==1&&artillery?"last_muzzle":"muzzle",eye,YikeVfx.clipMuzzleAhead(p,eye,direction,.45),.5f,5);
        YikeAudio.play(p,"shot_"+Math.floorMod(c.castId(),3),p.position(),.65f,1);
    }
}
