package com.myriad.character.skills.rivet;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.hanze.IceBarriers;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.ArrayList;
import java.util.List;

/** A visible device, a clear body sweep and a collision-free chest-aligned endpoint are required. */
public final class TowCable extends RivetSkill {
    public static final double RANGE = 15;
    public static final int MOTION_TICKS = 10;
    public static final int LOCK = 2;
    public static final double OFFSET = 1.5, GLIDE = 2.5;
    private static final double CHEST_OFFSET = .55, CLEARANCE = .002;
    private static final double[][] ENDPOINT_OFFSETS = {
            {.45, 0}, {.60, 0}, {.45, .20}, {.45, -.20},
            {.45, .40}, {.45, -.40}, {.60, .20}, {.60, -.20},
            {.60, .40}, {.60, -.40}, {.75, 0}, {.75, .20},
            {.75, -.20}, {.75, .40}, {.75, -.40}
    };
    private static final String RECAST = "rivet_tow_cable_recast";

    public TowCable(Definition definition) { super(definition); }
    @Override public boolean recastWhileMoving() { return true; }
    @Override public boolean recastAvailable(AbilityRuntime.Cast c) {
        return RivetInertia.isTowing(c.player);
    }
    @Override public void recast(AbilityRuntime.Cast c) {
        Pull pull = RivetInertia.pull(c.player);
        if (pull != null) pull.release();
    }

    static boolean canChain(AbilityRuntime.Cast c) {
        Pull pull = RivetInertia.pull(c.player);
        return pull != null && (pull.released ? pull.motion.valid() : pull.live());
    }

    static void cut(AbilityRuntime.Cast c, boolean hammer) {
        Pull pull = RivetInertia.pull(c.player);
        if (pull == null) return;
        if (hammer && RivetInertia.isTowing(c.player) && pull.live()) {
            // Leave room for the hammer to connect instead of lunging through a close target.
            Vec3 forward = c.forward(1);
            double distance = .5 + .25 * (RivetInertia.tier(c.player) - 1);
            Vec3 chest = c.player.position().add(0,.85,0);
            for (var enemy : c.enemies(c.player.position(), 2)) {
                var body = enemy.getBoundingBox().inflate(c.player.getBbWidth() * .5);
                if (body.contains(chest)) { distance = 0; break; }
                var hit = body.clip(chest, chest.add(forward.scale(distance)));
                if (hit.isPresent()) distance = chest.distanceTo(hit.get());
            }
            if (distance > .001) pull.motion.step(forward.scale(distance));
        }
        pull.finish(false);
    }

    // Integral of a continuous speed ramp with knots at 15%, 60% and 85%.
    public static double path(double t) {
        if (t < .15) return .2*t/.625;
        if (t < .60) return (.03 + .2*(t-.15) + .4/.45*(t-.15)*(t-.15))/.625;
        if (t < .85) return (.30 + t-.60)/.625;
        return (.55 + (t-.85) - .5/.15*(t-.85)*(t-.85))/.625;
    }

    /** Shared anchor, range, line-of-sight, endpoint and sweep reachability used by cast and HUD state. */
    public static boolean canReach(net.minecraft.server.level.ServerPlayer player) {
        if (player == null) return false;
        var data = com.myriad.player.PlayerDataProvider.get(player);
        return data.getBuff("g1_root") <= 0 && data.getBuff("g1_stun") <= 0 && destination(player) != null;
    }

    private static Vec3 destination(net.minecraft.server.level.ServerPlayer player) {
        if (player == null) return null;
        var anchor = TacticalAnchor.anchor(player);
        if (anchor == null || anchor.point().distanceToSqr(player.position()) > RANGE * RANGE + .0001) return null;
        if (!visible(player, anchor)) return null;
        Vec3 normal = anchor.normalVec();
        Vec3 side = new Vec3(-normal.z, 0, normal.x);
        // Align the actor's chest with the attachment where possible, but never inside the floor,
        // a ceiling or a side wall when the anchor sits low, high or near a corner.
        double desired = anchor.point().y - player.getBbHeight() * CHEST_OFFSET;
        double half = player.getBbWidth() * .5;
        for (double[] choice : ENDPOINT_OFFSETS) {
            double cx = anchor.point().x + normal.x * choice[0] + side.x * choice[1];
            double cz = anchor.point().z + normal.z * choice[0] + side.z * choice[1];
            if (!loadedColumns(player, cx, cz, half, desired)) continue;
            Double feet = fitFeet(player, cx, cz, desired);
            if (feet == null) continue;
            Vec3 to = new Vec3(cx, feet, cz);
            Vec3 delta = to.subtract(player.position());
            if (delta.length() < .1) return null;
            if (!clearPath(player, delta)) continue;
            return to;
        }
        return null;
    }

    private static boolean visible(net.minecraft.server.level.ServerPlayer player, TacticalAnchor.Anchor anchor) {
        Vec3 eye = player.getEyePosition(), point = anchor.point();
        var hit = TacticalAnchor.loadedBlocks(player.level()).clip(new ClipContext(eye, point,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.MISS) return true;
        double distance = hit.getLocation().distanceToSqr(point);
        if (distance <= .01) return true;
        // Non-cubic wall shapes can report a graze on the host block right at the attachment.
        return !anchor.barricade() && hit.getBlockPos().equals(anchor.block()) && distance <= .06;
    }

    private static boolean loadedColumns(net.minecraft.server.level.ServerPlayer player, double cx, double cz, double half, double y) {
        var level = player.level();
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                if (!level.hasChunkAt(BlockPos.containing(cx + sx * half, y, cz + sz * half))) return false;
            }
        }
        return true;
    }

    /** Nearest vertical placement at (cx, cz) to the chest-aligned height with standing room for the full body. */
    private static Double fitFeet(net.minecraft.server.level.ServerPlayer player, double cx, double cz, double desired) {
        var level = player.level();
        double half = player.getBbWidth() * .5, height = player.getBbHeight();
        double lo = Math.max(level.getMinY() + CLEARANCE, desired - height);
        double hi = Math.min(level.getMinY() + level.getHeight() - height - CLEARANCE, desired + height);
        if (lo > hi) return null;
        var region = new AABB(cx - half, lo, cz - half, cx + half, hi + height, cz + half);
        List<double[]> blocked = new ArrayList<>();
        for (var shape : level.getBlockCollisions(player, region)) {
            for (AABB box : shape.toAabbs()) {
                if (box.maxX <= cx - half || box.minX >= cx + half
                        || box.maxZ <= cz - half || box.minZ >= cz + half) continue;
                double low = box.minY - height - CLEARANCE, high = box.maxY + CLEARANCE;
                if (high <= lo || low >= hi) continue;
                blocked.add(new double[]{low, high});
            }
        }
        blocked.sort((a, b) -> Double.compare(a[0], b[0]));
        List<double[]> merged = new ArrayList<>();
        for (double[] span : blocked) {
            if (!merged.isEmpty() && span[0] <= merged.getLast()[1]) {
                merged.getLast()[1] = Math.max(merged.getLast()[1], span[1]);
            } else merged.add(new double[]{span[0], span[1]});
        }
        double best = Double.NaN, bestDistance = Double.MAX_VALUE, cursor = lo;
        for (double[] span : merged) {
            if (span[0] > hi) break;
            if (span[0] > cursor) {
                double end = Math.min(span[0], hi);
                double candidate = Math.clamp(desired, cursor, end);
                double distance = Math.abs(candidate - desired);
                if (distance < bestDistance) { best = candidate; bestDistance = distance; }
            }
            cursor = Math.max(cursor, span[1]);
            if (cursor > hi) break;
        }
        if (cursor <= hi) {
            double candidate = Math.clamp(desired, cursor, hi);
            double distance = Math.abs(candidate - desired);
            if (distance < bestDistance) { best = candidate; bestDistance = distance; }
        }
        if (Double.isNaN(best)) return null;
        var box = new AABB(cx - half, best, cz - half, cx + half, best + height, cz + half);
        if (!level.getWorldBorder().isWithinBounds(box) || !level.noCollision(player, box)) return null;
        return best;
    }

    private static boolean clearPath(net.minecraft.server.level.ServerPlayer player, Vec3 delta) {
        double length = delta.length();
        int pieces = Math.max(1, (int) Math.ceil(length / .2));
        Vec3 step = delta.scale(1.0 / pieces);
        for (int index = 0; index < pieces; index++) {
            Vec3 offset = step.scale(index);
            Vec3 next = player.position().add(offset).add(step);
            if (IceBarriers.blocksDash(player, next.subtract(step), next)
                    || RivetBarricades.blocksDash(player, next.subtract(step), next)
                    || !player.level().hasChunkAt(BlockPos.containing(next))
                    || !player.level().getWorldBorder().isWithinBounds(player.getBoundingBox().move(offset).move(step))
                    || !player.level().noCollision(player, player.getBoundingBox().move(offset).expandTowards(step))) return false;
        }
        return true;
    }
    @Override public boolean canRelease(AbilityRuntime.Cast c) {
        return canReach(c.player);
    }
    @Override public void release(AbilityRuntime.Cast c) {
        Vec3 to = destination(c.player);
        if (to == null) return;
        Pull pull = new Pull(c, to);
        RivetInertia.beginTow(c.player, pull);
        c.data.setBuff(RECAST, LOCK + pull.ticks);
        RivetVfx.cable(c, RivetVfx.ring(pull.anchor), -1);
        c.whileActive(2400, age -> pull.tick(age), () -> pull.finish(false));
    }

    static final class Pull {
        final AbilityRuntime.Cast c;
        final AbilityRuntime.Cast.GuidedMotion motion;
        final TacticalAnchor.Anchor anchor;
        final Vec3 origin, delta, side;
        final int ticks;
        double work, offset, glide;
        Vec3 velocity = Vec3.ZERO;
        boolean released, done;
        long last;

        Pull(AbilityRuntime.Cast c, Vec3 to) {
            this.c = c;
            anchor = TacticalAnchor.anchor(c.player);
            origin = c.player.position();
            delta = to.subtract(origin);
            side = new Vec3(delta.z, 0, -delta.x).normalize();
            ticks = Math.clamp((int)Math.ceil(delta.length() * .75), 4, MOTION_TICKS);
            motion = c.guide();
            last = c.now();
        }

        boolean live() {
            return motion.valid() && TacticalAnchor.anchor(c.player) == anchor;
        }

        void release() {
            if (done || released) return;
            if (!live()) { finish(false); return; }
            released = true;
            c.data.setBuff(RECAST, 0);
            RivetInertia.endTow(c.player, true);
            RivetVfx.cableEnd(c, false);
            glide = Math.min(GLIDE, velocity.length() * 1.6);
            if (glide < .01) finish(false);
        }

        boolean tick(int age) {
            if (done) return false;
            if (last == c.now()) return true;
            last = c.now();
            if (age >= 2400 || !(released ? motion.valid() : live())) return finish(false);
            var input = c.player.getLastClientInput();
            double rate = ActionTime.multiplier(c.player.getUUID(), last);
            if (released) {
                if (input.backward()) { velocity = Vec3.ZERO; return finish(false); }
                double step = Math.min(glide, Math.max(.12, velocity.length()*.8)*rate);
                if (!motion.step(velocity.normalize().scale(step))) { velocity = Vec3.ZERO; return finish(false); }
                glide -= step;
                if (glide <= .001) return finish(false);
                return true;
            }
            work = Math.min(LOCK + ticks, work + rate);
            double t = Math.max(0, work - LOCK)/ticks;
            if (t > 0 && input.left() != input.right())
                offset = Math.clamp(offset + (input.left() ? .3 : -.3)*rate, -OFFSET, OFFSET);
            Vec3 from = c.player.position();
            Vec3 next = origin.add(delta.scale(path(t))).add(side.scale(offset));
            if (!motion.step(next.subtract(from))) return finish(false);
            velocity = c.player.position().subtract(from);
            RivetInertia.advance(c.player, velocity.length());
            c.data.setBuff(RECAST, Math.max(1,(int)Math.ceil((LOCK + ticks - work)/rate)));
            RivetVfx.cable(c, RivetVfx.ring(anchor), Math.min(0, work/LOCK-1));
            if (t >= 1) return finish(true);
            return true;
        }

        boolean finish(boolean arrived) {
            if (done) return false;
            done = true;
            if (RivetInertia.pull(c.player) != this) return false;
            RivetInertia.detach(c.player);
            c.data.setBuff(RECAST, 0);
            if (!released) {
                RivetInertia.endTow(c.player, arrived);
                RivetVfx.cableEnd(c, !arrived);
            }
            double y = released && motion.valid() && !c.player.onGround() ? Math.clamp(velocity.y, -.4, .18) : 0;
            motion.finish(new Vec3(0, y, 0));
            return false;
        }
    }
}
