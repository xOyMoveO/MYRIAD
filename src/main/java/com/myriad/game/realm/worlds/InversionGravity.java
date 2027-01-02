package com.myriad.game.realm.worlds;

import com.myriad.game.realm.RealmFrame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * One seat, Q254–257. The local collision body and the upright vanilla player share a centre.
 * Sweep both shapes, so a server-only trial never parks the vanilla client inside a wall.
 */
final class InversionGravity {
    static final int HEIGHT = 10;
    private static final double EDGE = 7.5;
    private static final double RANGE = 12;
    private static final int RECHARGE = 360;
    private static final int TURN = 12;
    private static final int SEA = 100;

    record Surface(Direction up, Vec3 soles, BlockPos block, BlockState material) {}
    private record Passage(Vec3 origin, Direction end, long begins) {}

    private final Site site;
    private ServerPlayer rider;
    private boolean oldGravity;
    private Vec3 velocity = Vec3.ZERO;
    private Direction up = Direction.UP;
    private Surface target;
    private Passage passage;
    private long ready, refill, commit, protectedUntil;
    private int charges = 2;
    long stableUntil;

    InversionGravity(Site site) { this.site = site; }
    Direction up() { return up; }
    int charges() { return charges; }
    boolean busy() { return passage != null || target != null; }
    long until() { return passage == null ? commit : passage.begins + SEA; }

    private static RealmFrame axes(Direction up) {
        return new RealmFrame(up, up.getAxis() == Direction.Axis.Z ? Direction.EAST : Direction.SOUTH);
    }

    boolean inside(ServerPlayer p) {
        var d = p.position().subtract(site.center());
        return p.level() == site.level() && Math.abs(d.x) <= EDGE && Math.abs(d.z) <= EDGE
                && d.y >= -.1 && d.y + p.getBbHeight() <= HEIGHT + .1;
    }

    private static Vec3 pivot(ServerPlayer p) { return p.position().add(0, p.getBbHeight() / 2, 0); }

    private static AABB body(ServerPlayer p, Direction up, Vec3 centre) {
        Vec3 feet = centre.subtract(up.getUnitVec3().scale(p.getBbHeight() / 2));
        return axes(up).box(feet, p.getBbWidth(), p.getBbHeight());
    }

    Surface aim(ServerPlayer p, long now, boolean upperOpen) {
        if (!inside(p) || busy() || now < ready || charges == 0) return null;
        var eye = p.getEyePosition();
        var ray = site.level().clip(new ClipContext(eye, eye.add(p.getLookAngle().scale(RANGE)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (ray.getType() != HitResult.Type.BLOCK || ray.getDirection() == up) return null;
        Direction normal = ray.getDirection();
        var face = ray.getLocation();
        var d = face.subtract(site.center());
        boolean marked = switch (normal) {
            case DOWN -> Math.abs(d.y - HEIGHT) < .001 && (upperOpen || Math.abs(d.z) <= 2);
            case UP -> Math.abs(d.y) < .001;
            case NORTH, SOUTH -> Math.abs(d.z + normal.getStepZ() * EDGE) < .001 && Math.abs(d.x) < 4;
            case EAST, WEST -> Math.abs(d.x + normal.getStepX() * EDGE) < .001 && Math.abs(d.z) > 1.5;
        };
        if (!marked || Math.abs(d.x) > EDGE || Math.abs(d.z) > EDGE) return null;
        var s = new Surface(normal, face, ray.getBlockPos(), site.level().getBlockState(ray.getBlockPos()));
        return valid(p, s) ? s : null;
    }

    private boolean valid(ServerPlayer p, Surface s) {
        if (!site.level().getBlockState(s.block).equals(s.material)
                || s.soles.distanceToSqr(p.getEyePosition()) > RANGE * RANGE + .01) return false;
        var centre = s.soles.add(s.up.getUnitVec3().scale(p.getBbHeight() / 2));
        return vacant(p, centre, s.up) && clearPath(p, centre);
    }

    private boolean vacant(ServerPlayer p, Vec3 centre, Direction next) {
        var box = body(p, next, centre);
        return site.level().noCollision(p, box) && site.level().noCollision(p, body(p, Direction.UP, centre))
                && axes(next).sweep(site.level(), box, new Vec3(0, -.05, 0)).lengthSqr() < 1e-8;
    }

    private boolean clearPath(ServerPlayer p, Vec3 centre) {
        var delta = centre.subtract(pivot(p));
        return delta.lengthSqr() <= 256 && site.level().noCollision(p, p.getBoundingBox().expandTowards(delta));
    }

    void start(Surface s, long now) {
        target = s;
        commit = now + TURN;
    }

    private static Vec3 limit(Vec3 v, double cap) {
        return v.lengthSqr() <= cap * cap ? v : v.normalize().scale(cap);
    }

    private void move(ServerPlayer p, Vec3 centre) {
        if (rider == null) {
            rider = p;
            oldGravity = p.isNoGravity();
            p.setNoGravity(true);
        }
        if (centre.distanceToSqr(pivot(p)) > 1e-10) {
            var dest = centre.add(0, -p.getBbHeight() / 2, 0);
            if (p.connection == null || p instanceof com.myriad.game.ai.AiHeroPlayer) p.setPos(dest);
            else {
                boolean sprint = p.isSprinting();
                p.teleportTo(dest.x, dest.y, dest.z);
                p.setSprinting(sprint);
            }
        }
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance = 0;
    }

    private void mount(ServerPlayer p, Vec3 centre, Direction next) {
        velocity = limit(velocity.add(p.getDeltaMovement()), .55);
        move(p, centre);
        up = next;
        if (up == Direction.UP) {
            p.setDeltaMovement(velocity);
            p.syncVelocity = true;
            detach();
        }
    }

    private Vec3 landing(ServerPlayer p, Direction normal) {
        var d = pivot(p).subtract(site.center());
        double half = p.getBbHeight() / 2;
        return switch (normal) {
            case UP, DOWN -> site.center().add(d.x, normal == Direction.UP ? half : HEIGHT - half, d.z);
            case EAST, WEST -> site.center().add(normal.getStepX() * (half - EDGE), d.y, d.z);
            case NORTH, SOUTH -> site.center().add(d.x, d.y, normal.getStepZ() * (half - EDGE));
        };
    }

    boolean canReach(ServerPlayer p, Direction normal) {
        if (!inside(p)) return false;
        var end = landing(p, normal);
        return vacant(p, end, normal) && clearPath(p, end);
    }

    boolean force(ServerPlayer p, Direction normal, long now) {
        if (now < Math.max(stableUntil, protectedUntil) || busy() || !canReach(p, normal)) return false;
        mount(p, landing(p, normal), normal);
        protectedUntil = now + 200;
        return true;
    }

    void cross(ServerPlayer p, Direction end, long begins) {
        target = null;
        if (!canReach(p, end)) return;
        passage = new Passage(pivot(p), end, begins);
        move(p, pivot(p));
    }

    private void drift(ServerPlayer p, long now, boolean canAct) {
        var end = landing(p, passage.end);
        double phase = Math.clamp((now - passage.begins) / (double) SEA, 0, 1);
        Vec3 next = pivot(p).add(0, passage.origin.y + (end.y - passage.origin.y) * phase - pivot(p).y, 0);
        if (canAct && phase < 1) {
            var correction = input(p, Direction.UP).scale(.035);
            var delta = next.add(correction).subtract(site.center());
            if (Math.abs(delta.x) <= 7 && Math.abs(delta.z) <= 7) next = next.add(correction);
        }
        if (!clearPath(p, next) || !vacant(p, end, passage.end)) {
            release();
            return;
        }
        if (phase < 1) move(p, next);
        else {
            var normal = passage.end;
            passage = null;
            velocity = Vec3.ZERO;
            mount(p, end, normal);
        }
    }

    private static Vec3 input(ServerPlayer p, Direction normal) {
        var keys = p.getLastClientInput();
        Vec3 vertical = normal.getUnitVec3();
        Vec3 forward = RealmFrame.heading(normal,p.getLookAngle());
        var right = forward.cross(vertical);
        return forward.scale((keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0))
                .add(right.scale((keys.right() ? 1 : 0) - (keys.left() ? 1 : 0))).normalize();
    }

    /** A moving tread runs flush against the solid ceiling. It carries neither a jump nor
     * a body whose swept path is blocked, even for one partial block. */
    void carry(ServerPlayer p,Vec3 from,Vec3 to) {
        if (rider!=p || up!=Direction.DOWN || busy() || p.getLastClientInput().jump()
                || p.getDeltaMovement().y<-.05 || velocity.y<-.05) return;
        var centre=pivot(p);
        var contact=centre.add(0,p.getBbHeight()/2,0);
        var delta=to.subtract(from);
        if (Math.abs(contact.y-from.y)>.01 || Math.abs(contact.z-from.z)>.9
                || Math.abs(contact.x-from.x)>1.25 || delta.lengthSqr()>.011) return;
        var dest=centre.add(delta);
        if (clearPath(p,dest) && vacant(p,dest,up)) move(p,dest);
    }

    private void travel(ServerPlayer p, boolean canAct) {
        var axes = axes(up);
        var local = axes.local(velocity.add(p.getDeltaMovement()));
        var box = body(p, up, pivot(p));
        boolean grounded = axes.sweep(site.level(), box, new Vec3(0, -.04, 0)).lengthSqr() < 1e-8;
        var keys = p.getLastClientInput();
        double vertical = grounded && canAct && keys.jump() ? .42 : local.y - .08;
        Vec3 step = new Vec3(local.x * .62, vertical, local.z * .62);
        if (canAct) step = step.add(axes.local(input(p, up)).scale(keys.sprint() ? .105 : .078));
        var result = axes.sweep(site.level(), box, limit(step, .65));
        result = axes.sweep(site.level(), p.getBoundingBox(), result);
        velocity = axes.world(result);
        var centre = pivot(p).add(velocity);
        if (!site.level().noCollision(p, body(p, up, centre))
                || !site.level().noCollision(p, body(p, Direction.UP, centre))) {
            velocity = Vec3.ZERO;
            return;
        }
        move(p, centre);
        if (!inside(p)) release();
    }

    void update(Member member, long now) {
        var p = member.player();
        while (charges < 2 && now >= refill) {
            charges++;
            refill += RECHARGE;
        }
        if (rider != null && rider != p) detach();
        if (!inside(p) || p.isPassenger()) {
            detach();
            return;
        }
        boolean canAct = member.canAct() && !member.interrupted();
        if (target != null && !canAct) target = null;
        if (target != null && now >= commit) {
            var surface = target;
            target = null;
            if (valid(p, surface)) {
                mount(p, surface.soles.add(surface.up.getUnitVec3().scale(p.getBbHeight() / 2)), surface.up);
                if (charges-- == 2) refill = now + RECHARGE;
                ready = now + 30;
                return;
            }
        }
        if (passage != null) drift(p, now, canAct);
        else if (rider != null) travel(p, canAct);
    }

    void release() {
        if (rider != null && rider.isAlive() && !rider.isRemoved() && !rider.isPassenger()
                && canReach(rider, Direction.UP)) {
            move(rider, landing(rider, Direction.UP));
        }
        detach();
    }

    void disconnect(ServerPlayer player) {
        if (rider!=player) return;
        if (inside(player) && !player.isPassenger() && canReach(player,Direction.UP)) {
            player.setPos(landing(player,Direction.UP).add(0,-player.getBbHeight()/2,0));
            player.setDeltaMovement(Vec3.ZERO);
            player.fallDistance=0;
        }
        detach();
    }

    void detach() {
        if (rider != null) rider.setNoGravity(oldGravity);
        rider = null;
        up = Direction.UP;
        velocity = Vec3.ZERO;
        target = null;
        passage = null;
    }
}
