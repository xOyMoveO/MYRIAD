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
    public static final double EMPOWERED_REACH = 5.8, EMPOWERED_DEGREES = 140, PERFECT_TIP_LINE = 5.0;
    public static final int PURSUIT_TICKS = 40, PURSUIT_WINDUP = 2;
    public static final float EDGE_SCALE = 1.15f, REMAINING_REFUND = .5f;
    public static final float EMPOWERED_SLOW = 0.40f;
    public static final int WINDUP_TICKS = 11, EMPOWERED_SLOW_TICKS = 30;
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(145, 50, .55f);

    private static final AbilityDamageFormula OUTER = DAMAGE.scaled(EDGE_SCALE).segment("damage.myriad.cendu.outer", 1);

    CloseCrossing(Definition definition) { super(definition); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE, OUTER); }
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
        c.offensiveAction();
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
            Vec3 radial = direction.lengthSqr() < 1e-6 ? heading : direction.normalize();
            var nearest = new Vec3(Math.clamp(from.x, bounds.minX, bounds.maxX), from.y,
                    Math.clamp(from.z, bounds.minZ, bounds.maxZ));
            double range = from.distanceTo(nearest);
            if (range > reach + 1e-6 || radial.dot(heading) < cos - 1e-6) continue;
            boolean edge = range >= EDGE - 1e-6;
            boolean tip = empowered || edge;
            if (!TideRange.clear(c.player,from,nearest) || SpearCombat.blocker(c.player,from,nearest,0)!=null
                    || !SpearCombat.hit(c, new SpearCombat.Contact(target,nearest,range), tip ? OUTER : DAMAGE, tip)) continue;
            boolean movable = RivetPush.canDisplace(target);
            if (movable && target instanceof net.minecraft.server.level.ServerPlayer hero
                    && com.myriad.character.ability.AbilityRuntime.moving(hero)) {
                // Interrupt the current motion lease even on the inner band, without adding a stun.
                com.myriad.combat.effect.KnockbackBuffer.beginIndependent(hero);
                hero.setDeltaMovement(Vec3.ZERO);
                hero.syncVelocity = true;
            }
            if (empowered && movable) c.slow(target, EMPOWERED_SLOW, EMPOWERED_SLOW_TICKS);
            if (!c.hero(target)) continue;
            if (tip && tipHero == null) tipHero = target;
            if (!tip && shaftHero == null) shaftHero = target;
            if (!movable) continue;
            if (empowered) {
                // Q intersects the radial face of an AABB, not its closest corner.
                double half = Math.min(bounds.getXsize() / (2 * Math.abs(radial.x)),
                        bounds.getZsize() / (2 * Math.abs(radial.z)));
                double eye = c.player.getEyeY() - .12;
                double dy = eye - Math.clamp(eye, bounds.minY, bounds.maxY);
                double desired = Math.sqrt(Math.max(0, PERFECT_TIP_LINE * PERFECT_TIP_LINE - dy * dy)) + half;
                double shift = desired - direction.length();
                if (Math.abs(shift) > .01) RivetPush.displace(c,target,radial.scale(Math.signum(shift)),Math.abs(shift));
                TideDrill.logCloseCrossing(c, target);
            } else if (edge) RivetPush.displace(c,target,radial,PUSH_DISTANCE);
        }
        if (tipHero != null) {
            if (empowered) {
                int remaining = c.data.getCooldown(MeasureTide.ID);
                if (remaining > 0) c.data.setCooldown(MeasureTide.ID, remaining - Math.round(remaining * REMAINING_REFUND));
                SidestepThrust.refundRemainingCharge(c.player, REMAINING_REFUND);
                c.buff("g1_cendu_pursuit", PURSUIT_TICKS);
                CenduVfx.refund(c);
            }
            CenduTideCrests.onTipHit(c, tipHero, !empowered, 1);
        } else if (shaftHero != null) {
            CenduTideCrests.onShaftHit(c, shaftHero, !empowered);
        }
        com.myriad.character.skills.rivet.RivetBarricades.onSkillCone(c, c.player.position(), heading, reach, degrees);
        AbilityVisuals.emit(c, ARC, c.player.position(), c.player.position().add(heading), reach, degrees, 10, false);
        if (empowered) CenduVfx.perfectLine(c, heading, PERFECT_TIP_LINE);
        CenduAudio.play(c.player,"sweep",.62f,false);
    }
}
