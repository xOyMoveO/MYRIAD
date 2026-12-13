package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.rivet.RivetPush;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import static com.myriad.character.ability.AbilityVfxGeometry.ARC;

public final class CloseCrossing extends CrossingUltimate {
    public static final String ID = "cendu_close_crossing";
    public static final double REACH = 5.2, EDGE = 3.6, DEGREES = 110, PUSH_DISTANCE = 1.4;
    public static final double EMPOWERED_REACH = 5.8, EMPOWERED_DEGREES = 140, PERFECT_TIP_LINE = 4.0;
    public static final float EMPOWERED_SLOW = 0.40f;
    public static final int WINDUP_TICKS = 11, EMPOWERED_SLOW_TICKS = 30;
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(145, 50, .55f);

    CloseCrossing(Definition definition) { super(definition); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }
    @Override public int commitWindupTicks() { return WINDUP_TICKS; }

    @Override void preview(Cast c, Vec3 heading) {
        boolean empowered = CenduTideCrests.empowered(c);
        double reach = empowered ? EMPOWERED_REACH : REACH;
        double degrees = empowered ? EMPOWERED_DEGREES : DEGREES;
        Vec3 from = c.player.position().add(0, .07, 0);
        AbilityVisuals.emit(c, ARC, from, from.add(heading), reach, degrees, 3, false);
        AbilityVisuals.emit(c, ARC, from, from.add(heading), empowered ? PERFECT_TIP_LINE : EDGE, degrees, 3, false);
    }

    @Override public void release(Cast c) {
        AbilityVisuals.cancelSkill(c);
        boolean empowered = CenduTideCrests.consumeFull(c);
        double reach = empowered ? EMPOWERED_REACH : REACH;
        double degrees = empowered ? EMPOWERED_DEGREES : DEGREES;
        double cos = Math.cos(Math.toRadians(degrees / 2));
        Vec3 from = c.player.position().add(0, 1, 0), heading = heading(c);
        LivingEntity tipHero = null, shaftHero = null;
        for (var target : c.enemies(c.player.position(), reach + 1)) {
            var bounds = target.getBoundingBox();
            if (bounds.minY > from.y + .75 || bounds.maxY < from.y - .75) continue;
            var direction = bounds.getCenter().subtract(from).multiply(1, 0, 1);
            var nearest = new Vec3(Math.clamp(from.x, bounds.minX, bounds.maxX), from.y,
                    Math.clamp(from.z, bounds.minZ, bounds.maxZ));
            double range = from.distanceTo(nearest);
            if (range > reach || direction.lengthSqr() < 1e-6 || direction.normalize().dot(heading) < cos) continue;
            boolean edge = range >= EDGE;
            boolean tip = empowered || edge;
            if (!TideRange.clear(c.player,from,nearest) || SpearCombat.blocker(c.player,from,nearest,0)!=null
                    || !SpearCombat.hit(c, new SpearCombat.Contact(target,nearest,range), DAMAGE, tip)) continue;
            if (empowered) {
                c.slow(target, EMPOWERED_SLOW, EMPOWERED_SLOW_TICKS);
                if (c.hero(target)) {
                    if (tipHero == null) tipHero = target;
                    double centerDist = range;
                    Vec3 radial = centerDist < 1e-4 ? heading : direction.normalize();
                    if (centerDist < PERFECT_TIP_LINE - 0.05) {
                        RivetPush.displace(c, target, radial, PERFECT_TIP_LINE - centerDist);
                    } else if (centerDist > PERFECT_TIP_LINE + 0.05) {
                        RivetPush.displace(c, target, radial.scale(-1), centerDist - PERFECT_TIP_LINE);
                    }
                }
            } else if (c.hero(target)) {
                if (edge) {
                    RivetPush.displace(c, target, direction, PUSH_DISTANCE);
                    if (tipHero == null) tipHero = target;
                } else if (shaftHero == null) {
                    shaftHero = target;
                }
            }
        }
        if (tipHero != null) {
            CenduTideCrests.onTipHit(c, tipHero, !empowered, 1);
        } else if (shaftHero != null) {
            CenduTideCrests.onShaftHit(c, shaftHero, !empowered);
        }
        com.myriad.character.skills.rivet.RivetBarricades.onSkillCone(c, c.player.position(), heading, reach, degrees);
        AbilityVisuals.emit(c, ARC, from, from.add(heading), reach, degrees, 10, false);
        if (empowered) CenduVfx.perfectLine(c, heading, PERFECT_TIP_LINE);
        SpearCombat.sound(c, SoundEvents.PLAYER_ATTACK_SWEEP, .65f, .8f);
    }
}
