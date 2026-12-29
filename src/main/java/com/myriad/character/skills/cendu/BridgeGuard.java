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
    public static final double STRIP_NEAR = 2.2, STRIP_FAR = 4.5, HALF_WIDTH = .75;
    public static final int PERFECT_TICKS = 4, PERFECT_GAIN = 3, PERFECT_WINDOW = 60;
    public static final float COUNTER_SCALE = 1.40f;
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(85, 17, .35f);
    private static final AABB STRIP = new AABB(-HALF_WIDTH, -.22, STRIP_NEAR, HALF_WIDTH, 1.88, STRIP_FAR);

    BridgeGuard(Definition definition) { super(definition); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }
    @Override public int commitWindupTicks() { return WINDUP_TICKS; }

    @Override public boolean recastDuringChannel() { return true; }
    @Override public boolean recastAvailable(Cast c) { return c.guarding(); }
    @Override public void recast(Cast c) { c.endGuard(); }
    @Override public float windupWalkFactor(Cast c) { return 1; }

    private boolean displaced(Cast c) {
        return c.player.position().distanceToSqr(c.memory().lastPosition) > .0025
                || c.player.getLastClientMoveIntent().horizontalDistanceSqr() > .01;
    }

    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) {
            c.buff("g1_cendu_guard", 0);
            AbilityVisuals.cancelSkill(c);
        } else if (c.committed() && displaced(c)) c.cancelCast();
        else {
            c.buff("g1_cendu_guard", c.committed() ? 30 : 10);
            warning(c, c.committed() ? c.memory().lastPosition : c.player.position(),
                    c.committed() ? c.memory().point : SpearCombat.aimFlat(c));
        }
    }

    private void warning(Cast c, Vec3 base, Vec3 forward) {
        var ground = base.add(0, .065, 0);
        var start = ground.add(forward.scale(STRIP_NEAR));
        var end = SpearCombat.limit(c, ground, ground.add(forward.scale(STRIP_FAR)), 0, false);
        if (end.subtract(start).dot(forward) > .01)
            AbilityVisuals.emit(c, BEAM,
                    start, end, HALF_WIDTH, c.committed() ? CenduVfx.BRACED : 0, 3, false);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        Vec3 base = c.player.position();
        Vec3 forward = SpearCombat.aimFlat(c);
        c.memory().point = forward;
        c.memory().lastPosition = base;
        Vec3 side = new Vec3(forward.z, 0, -forward.x);
        CenduAudio.play(c.player,"guard",.62f,false);
        c.guardGroundDash(GUARD_TICKS, (mover, step) -> {
            if (displaced(c) || !CenduRework.holdsSpear(c.player) || !SkillTargets.enemy(c.player, mover)) return false;
            var center = mover.position().add(0, mover.getBbHeight() * .5, 0);
            var offset = center.subtract(base);
            var from = local(offset, forward, side);
            var to = from.add(local(step, forward, side));
            if (from.z < STRIP_NEAR || STRIP.contains(from) || STRIP.clip(from, to).isEmpty()
                    || !c.player.hasLineOfSight(mover) || SpearCombat.blocker(c.player, c.player.getEyePosition(), center, 0) != null)
                return false;
            boolean perfect = c.windupProgress() * GUARD_TICKS < PERFECT_TICKS - 1e-5;
            c.cancelCast();
            SpearCombat.hit(c, mover, DAMAGE, true);
            c.root(mover, STUN_TICKS, true);
            CenduTideCrests.onBridgeGuardIntercept(c.player, perfect);
            CenduVfx.guardIntercept(c, mover, perfect);
            MatchAssists.controlled(c.player, mover);
            return true;
        });
    }

    private static Vec3 local(Vec3 v, Vec3 forward, Vec3 side) {
        return new Vec3(v.dot(side), v.y, v.dot(forward));
    }
}
