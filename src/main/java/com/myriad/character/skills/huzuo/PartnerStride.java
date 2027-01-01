package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.ActionTime;
import com.myriad.game.ai.engine.AiNavigator;
import com.myriad.game.lane.NpcNavigation;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/** The reserve is a NoAI mob. Drive it once per owner tick, without running a second player tick. */
final class PartnerStride {
    // The maximum flat arc at the shared crossover is under 4.8 blocks.
    private static final double RUNWAY = 4.8;
    private static final double JUMP_VELOCITY = .42;
    private Vec3 heading;
    private double lift, momentum;
    private int retry;

    void reset(ActorEntity actor) {
        heading = null;
        lift = momentum = 0;
        retry = 0;
        if (actor != null && actor.isSprinting()) actor.setSprinting(false);
    }

    private static double rate(TwinState s) {
        return Math.min(AbilityRuntime.ordinarySlowRate(s.actor), ActionTime.multiplier(s.actor.getUUID(), s.now()));
    }

    private static boolean runway(TwinState s, Vec3 dir) {
        var a = s.actor;
        var from = a.position();
        var travel = dir.scale(RUNWAY);
        if (!AiNavigator.jumpClear(s.level, from, travel) || !NpcNavigation.clearWalk(a, from.add(travel))) return false;
        // A clear bounding box can still be propped up by the edges of a hole.
        for (int i = 1; i <= 12; i++) {
            if (!AbilityTargeting.supported(s.p, from.add(travel.scale(i / 12.0)))) return false;
        }
        return s.legal(from.add(travel));
    }

    /** Continue a committed arc. Orders, control and collisions may cut it short. */
    boolean airborne(TwinState s, Vec3 goal) {
        if (heading == null) return false;
        return jumpStep(s, goal, false);
    }

    private boolean jumpStep(TwinState s, Vec3 goal, boolean launching) {
        var a = s.actor;
        var from = a.position();
        double ahead = goal.subtract(from).dot(heading);
        if (!launching && momentum > 0) momentum += .026;
        double step = Math.clamp(ahead, 0, momentum * rate(s));
        if (step < .001) momentum = 0;
        var next = from.add(heading.scale(step));
        if (!s.level.hasChunkAt(net.minecraft.core.BlockPos.containing(next))) {
            reset(a);
            return false;
        }
        a.move(MoverType.SELF, heading.scale(step).add(0, lift, 0));
        s.partner.walking = a.position().subtract(from).horizontalDistanceSqr() > 1e-6;
        lift = (lift - .08) * .98;
        if (a.verticalCollision && lift > 0) lift = 0;
        if (a.horizontalCollision || ahead <= step) momentum = 0;
        else momentum *= launching ? .546 : .91;
        if (a.onGround()) {
            heading = null;
            lift = 0;
        }
        return true;
    }

    boolean takeOff(TwinState s, Vec3 goal, double speed) {
        if (retry > 0) { retry--; return false; }
        var a = s.actor;
        var delta = goal.subtract(a.position()).multiply(1, 0, 1);
        if (delta.lengthSqr() < RUNWAY * RUNWAY || !AiNavigator.travelJumpFaster(speed)
                || speed < .09 || rate(s) < .99 || a.horizontalCollision || s.warning > s.now() || s.alarm > s.now()
                || Math.abs(goal.y - a.getY()) > 1.35) return false;
        var dir = delta.normalize();
        if (!runway(s, dir)) { retry = 4; return false; }
        heading = dir;
        lift = JUMP_VELOCITY;
        // Ground acceleration, sprint impulse and drag on takeoff. Air acceleration
        // and gravity are applied separately on the remaining ticks of the arc.
        momentum = Math.min(.30, momentum) + 1.25 * speed + .2;
        a.setSprinting(true);
        a.setYRot((float)Math.toDegrees(Math.atan2(-dir.x, dir.z)));
        a.setYHeadRot(a.getYRot());
        return jumpStep(s, goal, true);
    }

    double ground(TwinState s, Vec3 goal, double speed) {
        boolean sprint = s.actor.position().subtract(goal).horizontalDistanceSqr() > 3.2;
        if (s.actor.isSprinting() != sprint) s.actor.setSprinting(sprint);
        double step = speed * (sprint ? 2.75 : 2.1) * rate(s);
        momentum = step * .546;
        return step;
    }
}
