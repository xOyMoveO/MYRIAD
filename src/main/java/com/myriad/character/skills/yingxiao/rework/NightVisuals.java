package com.myriad.character.skills.yingxiao.rework;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Night-only event composition. Each independent skill decides when these cues occur. */
public final class NightVisuals {
    private NightVisuals(){}
    public static void daggerRelease(Cast c){
        Vec3 at=c.player.getEyePosition().add(c.player.getLookAngle().scale(.9)).add(0,-.42,0);
        AbilityVisuals.emit(c,ARC,at,at.add(c.forward(1)),.42,70,6,false);
    }
    public static void daggerReleaseAt(Cast c, Vec3 origin, Vec3 dir) {
        Vec3 at = origin.add(dir.scale(.9)).add(0, -.42, 0);
        AbilityVisuals.emit(c, ARC, at, at.add(dir), .38, 70, 6, false);
    }
    public static void vanish(Cast c){AbilityVisuals.burst(c,c.player.position().add(0,.3,0),.85);}
    public static void assault(Cast c){
        AbilityVisuals.arc(c,c.player.position(),.9,55);
        AbilityVisuals.burst(c,c.player.position().add(0,.3,0),.35);
    }
    public static void execution(Cast c,LivingEntity target){
        AbilityVisuals.following(c,SEAL,target,.9,ShadowExecutionSkill.WINDUP_TICKS);
        AbilityVisuals.emit(c,CHARGE,c.player.position(),c.player.position().add(c.forward(1)),.7,0,ShadowExecutionSkill.WINDUP_TICKS,false);
    }
    public static void executionHit(Cast c,LivingEntity target){
        Vec3 at=target.position().add(0,target.getBbHeight()*.48,0);
        AbilityVisuals.emit(c,ARC,at,at.add(c.forward(1)),.8,110,7,false);
        AbilityVisuals.emit(c,BURST,at,at.add(c.forward(1)),.72,0,9,false);
    }
    public static void returnAnchor(Cast c){
        var m=c.memory();
        c.whileActive(ShadowClones.REGULAR_TICKS,age->{if(m.until<=c.now()||m.point==null)return false;
            if(age%6==0)AbilityVisuals.emit(c,SEAL,m.point.add(0,.055,0),m.point.add(c.forward(1)),.65,0,8,false);
            return true;});
    }
    public static void cloneCleave(Cast c, Vec3 clonePos, LivingEntity target) {
        Vec3 at = target.position().add(0, target.getBbHeight() * .48, 0);
        Vec3 dir = at.subtract(clonePos).multiply(1, 0, 1);
        if (dir.lengthSqr() < 1.0E-6) dir = c.forward(1);
        AbilityVisuals.emit(c, BEAM, clonePos.add(0, .55, 0), at, .09, 0, 6, false);
        AbilityVisuals.emit(c, ARC, at, at.add(dir.normalize()), .72, 110, 7, false);
    }
    public static void remnantStrike(Cast c, Vec3 center, double radius) {
        Vec3 at = center.add(0, .42, 0);
        AbilityVisuals.emit(c, ARC, at, at.add(c.forward(1)), radius * .85, 360, 7, false);
        AbilityVisuals.emit(c, BURST, at, at.add(c.forward(1)), .68, 0, 7, false);
    }
    public static void twinSpin(Cast c, Vec3 bodyPos, Vec3 clonePos, double radius) {
        AbilityVisuals.emit(c, ARC, bodyPos.add(0, .42, 0), bodyPos.add(c.forward(1)).add(0, .42, 0), radius * .9, 360, 8, false);
        if (clonePos != null) {
            AbilityVisuals.emit(c, ARC, clonePos.add(0, .42, 0), clonePos.add(c.forward(1)).add(0, .42, 0), radius * .9, 360, 8, false);
        }
    }
    public static void deathMarkPulse(Cast c, LivingEntity target) {
        Vec3 at = target.position().add(0, target.getBbHeight() + .35, 0);
        AbilityVisuals.emit(c, SEAL, at, at.add(c.forward(1)), .45, 0, 7, false);
    }
    public static void deathMarkDetonate(Cast c, LivingEntity target, boolean backstabEnhanced) {
        Vec3 at = target.position().add(0, target.getBbHeight() * .5, 0);
        AbilityVisuals.emit(c, BURST, at, at.add(c.forward(1)), backstabEnhanced ? 1.05 : .82, 0, 10, false);
        AbilityVisuals.emit(c, ARC, at, at.add(c.forward(1)), .95, 160, 8, false);
    }
    public static void shield(Cast c){
        Vec3 at = c.player.position().add(0, .35, 0);
        AbilityVisuals.emit(c, BURST, at, at.add(c.forward(1)), .55, 0, 6, false);
    }
    public static void fizzle(Cast c,Vec3 point){AbilityVisuals.emit(c,BURST,point,point.add(c.forward(1)),.3,1,6,false);}
    public static void cloneSpawn(Cast c, ShadowClones.Clone clone) {
        AbilityVisuals.emit(c, BURST, clone.pos().add(0, .35, 0), clone.pos().add(clone.facing()).add(0, .35, 0),
                clone.isUltimate() ? .85 : .68, 0, 8, false);
        cloneStanding(c, clone);
    }
    public static void cloneStanding(Cast c, ShadowClones.Clone clone) {
        Vec3 at = clone.pos();
        AbilityVisuals.emit(c, SEAL, at.add(0, .055, 0), at.add(clone.facing()).add(0, .055, 0),
                clone.isUltimate() ? .78 : .65, 0, 8, false);
        if (clone.pos().distanceToSqr(c.player.position()) > 0.36
                && clone.pos().distanceToSqr(c.player.position()) <= ShadowClones.LINK_RANGE_SQR) {
            AbilityVisuals.emit(c, BEAM, at.add(0, .55, 0), c.player.position().add(0, .55, 0),
                    0.06, 0, 7, false);
        }
    }
    public static void cloneExpire(Cast c, Vec3 pos) {
        AbilityVisuals.emit(c, BURST, pos.add(0, .35, 0), pos.add(c.forward(1)).add(0, .35, 0),
                .42, 1, 7, false);
    }
}
