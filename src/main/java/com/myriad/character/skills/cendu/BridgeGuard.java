package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.SkillTargets;
import com.myriad.game.arena.MatchAssists;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import java.util.List;

import static com.myriad.character.ability.AbilityVfxGeometry.BEAM;

public final class BridgeGuard extends CenduSkill {
    public static final int GUARD_TICKS = 15, WINDUP_TICKS = 5, STUN_TICKS = 16, CREST_GAIN = 2;
    public static final double STRIP_NEAR = 2.5, STRIP_FAR = 4.5;
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(85, 17, .35f);
    private static final AABB STRIP = new AABB(-.55, -.22, STRIP_NEAR, .55, 1.88, STRIP_FAR);

    BridgeGuard(Definition definition) { super(definition); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }
    @Override public int commitWindupTicks() { return WINDUP_TICKS; }

    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) AbilityVisuals.cancelSkill(c);
        else warning(c, c.player.position(), c.committed() ? c.memory().point : SpearCombat.aimFlat(c));
    }

    private void warning(Cast c, Vec3 base, Vec3 forward) {
        var ground = base.add(0, .065, 0);
        var start = ground.add(forward.scale(2.5));
        var end = SpearCombat.reach(c, ground, ground.add(forward.scale(4.5)));
        if (end.subtract(start).dot(forward) > .01)
            AbilityVisuals.emit(c, BEAM,
                    start, end, .55, c.committed() ? CenduVfx.BRACED : 0, 3, false);
    }

    @Override public void release(Cast c) {
        Vec3 base = c.player.position();
        Vec3 forward = SpearCombat.aimFlat(c);
        c.memory().point = forward;
        Vec3 side = new Vec3(forward.z, 0, -forward.x);
        SpearCombat.sound(c, SoundEvents.SHIELD_BLOCK.value(), .42f, 1.22f);
        c.guardGroundDash(GUARD_TICKS, (mover, step) -> {
            if (!CenduRework.holdsSpear(c.player) || !SkillTargets.enemy(c.player, mover)) return false;
            var center = mover.position().add(0, mover.getBbHeight() * .5, 0);
            var offset = center.subtract(base);
            var from = local(offset, forward, side);
            var to = from.add(local(step, forward, side));
            if (STRIP.contains(from) || STRIP.clip(from, to).isEmpty() || !c.player.hasLineOfSight(mover)) return false;
            c.cancelCast();
            SpearCombat.hit(c, mover, DAMAGE, true);
            c.root(mover, STUN_TICKS, true);
            CenduTideCrests.onBridgeGuardIntercept(c.player);
            CenduVfx.guardIntercept(c, mover);
            MatchAssists.controlled(c.player, mover);
            return true;
        });
    }

    private static Vec3 local(Vec3 v, Vec3 forward, Vec3 side) {
        return new Vec3(v.dot(side), v.y, v.dot(forward));
    }
}
