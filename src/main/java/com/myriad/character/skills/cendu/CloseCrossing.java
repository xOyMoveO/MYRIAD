package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.skills.rivet.RivetPush;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import static com.myriad.character.ability.AbilityVfxGeometry.ARC;

final class CloseCrossing extends CrossingUltimate {
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(145, 50, .55f);
    private static final double REACH = 5.2, EDGE = 3.6, DEGREES = 110, COS = Math.cos(Math.toRadians(DEGREES / 2));

    CloseCrossing(Definition definition) { super(definition); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }
    @Override public int commitWindupTicks() { return 11; }

    @Override void preview(Cast c, Vec3 heading) {
        Vec3 from = c.player.position().add(0, .07, 0);
        AbilityVisuals.emit(c, ARC, from, from.add(heading), REACH, DEGREES, 3, false);
        AbilityVisuals.emit(c, ARC, from, from.add(heading), EDGE, DEGREES, 3, false);
    }

    @Override public void release(Cast c) {
        AbilityVisuals.cancelSkill(c);
        Vec3 from = c.player.position().add(0, 1, 0), heading = heading(c);
        for (var target : c.enemies(c.player.position(), REACH + 1)) {
            var bounds = target.getBoundingBox();
            if (bounds.minY > from.y + .75 || bounds.maxY < from.y - .75) continue;
            var direction = bounds.getCenter().subtract(from).multiply(1, 0, 1);
            var nearest = new Vec3(Math.clamp(from.x, bounds.minX, bounds.maxX), from.y,
                    Math.clamp(from.z, bounds.minZ, bounds.maxZ));
            double range = from.distanceTo(nearest);
            if (range > REACH || direction.lengthSqr() < 1e-6 || direction.normalize().dot(heading) < COS) continue;
            boolean edge = range >= EDGE;
            if (SpearCombat.hit(c, target, DAMAGE, edge) && edge && c.hero(target))
                RivetPush.displace(c, target, direction, 1.4);
        }
        AbilityVisuals.emit(c, ARC, from, from.add(heading), REACH, DEGREES, 10, false);
        SpearCombat.sound(c, SoundEvents.PLAYER_ATTACK_SWEEP, .65f, .8f);
    }
}
