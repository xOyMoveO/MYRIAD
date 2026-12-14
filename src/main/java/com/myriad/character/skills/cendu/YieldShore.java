package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import com.myriad.character.ability.AbilityTargeting;

public final class YieldShore extends CenduSkill {
    public static final String ID = "cendu_yield_shore";
    public static final double RETREAT_RANGE = 4.0;
    public static final int DASH_TICKS = 5, BUFFER_TICKS = 4;
    public static final int FOLLOW_TICKS = 2, FOLLOW_GAIN = 2, DODGE_GAIN = 1;
    public static final double MIN_STOP = 1, ANGLE = 35;

    @Override public boolean recastWhileMoving() { return true; }
    @Override public boolean recastAvailable(Cast c) { return c.movingWith(this); }
    @Override public void recast(Cast c) { c.brakeGroundMotion(); }

    YieldShore(Definition definition) { super(definition); }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") <= 0; }

    /** Actual and predicted steps share the same floor, headroom and barrier checks. */
    public static Vec3 step(ServerPlayer p, Vec3 from, Vec3 delta) {
        Vec3 to = from.add(delta);
        if (!AbilityTargeting.finite(to) || !p.level().hasChunkAt(net.minecraft.core.BlockPos.containing(to))
                || !p.level().getWorldBorder().isWithinBounds(net.minecraft.core.BlockPos.containing(to))
                || com.myriad.character.skills.hanze.IceBarriers.blocksDash(p, from, to)
                || com.myriad.character.skills.rivet.RivetBarricades.blocksDash(p, from, to)) return null;
        var box = p.getBoundingBox().move(from.subtract(p.position()));
        var floor = new net.minecraft.world.phys.AABB(to.x-.01, to.y-.51, to.z-.01, to.x+.01, to.y+.51, to.z+.01);
        double height = Double.NEGATIVE_INFINITY;
        for (var shape : p.level().getBlockCollisions(p, floor)) {
            for (var part : shape.toAabbs()) if (part.intersects(floor)) height = Math.max(height, part.maxY);
        }
        double dy = height - from.y;
        if (Math.abs(dy) > .50001) return null;
        // Climb before the leading edge touches a slab. Descend once the trailing edge clears.
        for (double lift : new double[]{Math.max(0,dy), .5}) {
            if (!p.level().noCollision(p, box.expandTowards(0,lift,0))
                    || !p.level().noCollision(p, box.move(0,lift,0).expandTowards(delta))) continue;
            if (lift > Math.max(0,dy) && p.level().noCollision(p, box.move(delta))) continue;
            double y = lift;
            if (dy < lift && p.level().noCollision(p, box.move(delta).move(0,lift,0).expandTowards(0,dy-lift,0))) y = dy;
            return delta.add(0,y,0);
        }
        return null;
    }

    public static void preview(Cast c, Vec3 direction, double remaining) {
        var at = c.player.position();
        for (double left = remaining; left > .001; left -= .2) {
            var step = step(c.player, at, direction.scale(Math.min(left, .2)));
            if (step == null) break;
            at = at.add(step);
        }
        CenduVfx.retreat(c, at);
    }

    @Override public void release(Cast c) {
        SpearCombat.sound(c, SoundEvents.PLAYER_ATTACK_SWEEP, .34f, 1.46f);
        var forward = SpearCombat.aimFlat(c);
        var right = new net.minecraft.world.phys.Vec3(-forward.z, 0, forward.x);
        double intent = c.player.getLastClientMoveIntent().dot(right);
        var back = forward.scale(-1);
        if (Math.abs(intent) > .01)
            back = back.add(right.scale(Math.copySign(Math.tan(Math.toRadians(ANGLE)), intent))).normalize();
        c.actionGroundDash(back.scale(RETREAT_RANGE), DASH_TICKS, true, false,
                target -> CenduVfx.refund(c));
    }
}
