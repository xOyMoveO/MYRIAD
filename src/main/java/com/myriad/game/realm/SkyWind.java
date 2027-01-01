package com.myriad.game.realm;

import java.util.UUID;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One life on a server-owned wind pad. Input events are supplied by the combat resolver. */
public final class SkyWind {
    public enum Action { NONE, DEPLOY, CANCEL, ATTACK, CAST, CONTROL, KNOCKBACK }
    public static final int RECHARGE = 100;
    private final ServerLevel level;
    private final UUID seat;
    public static final List<Vec3> STATIONS=List.of(
            new Vec3(-29.5,95,-27.5),new Vec3(30.5,95,-27.5),
            new Vec3(-29.5,94,29.5),new Vec3(30.5,94,29.5));
    private final List<AABB> pads;
    private SkyGlide wing = SkyGlide.EMPTY;
    private long nextCharge;
    private long lastTick = -1;
    private boolean closed;
    private boolean inside;

    public SkyWind(ServerLevel level, UUID seat, Vec3 center) {
        this(level,seat,List.of(center));
    }

    SkyWind(ServerLevel level, UUID seat, List<Vec3> centers) {
        this.level = level;
        this.seat = seat;
        pads = centers.stream().map(c->new AABB(c,c).inflate(1.25,.15,1.25)).toList();
    }

    public boolean charged() { return wing.charged(); }

    boolean active(long tick) { return !closed && wing.active(tick); }
    boolean ready(ServerPlayer player,long tick) {
        return !closed && !charged() && !active(tick) && tick>=nextCharge && standing(player);
    }

    private boolean standing(ServerPlayer actor) {
        if (!actor.onGround()) return false;
        for (var pad:pads) if (pad.contains(actor.position())) return true;
        return false;
    }

    void stop() { wing=SkyGlide.EMPTY; }

    /** Invoke before movement. A hit must never be overwritten by steering that same tick. */
    public boolean step(ServerPlayer actor, long tick, Action action) {
        return advance(actor,tick,action,true,false);
    }

    boolean advance(ServerPlayer actor,long tick,Action action,boolean automatic,boolean rise) {
        if (closed || tick <= lastTick || !seat.equals(actor.getUUID())) return false;
        if (!actor.isAlive() || actor.isSpectator() || actor.level() != level) {
            close();
            return false;
        }
        lastTick = tick;
        boolean standing = standing(actor);
        boolean entering = standing && !inside;
        inside = standing;
        if (actor.onGround() && !wing.charged()) wing = SkyGlide.EMPTY;
        if (action != Action.NONE && action != Action.DEPLOY) {
            wing = wing.cancel();
            return false;
        }
        if ((automatic && entering || rise && standing) && tick >= nextCharge && !wing.charged()) {
            wing = wing.wind(tick);
            nextCharge = tick + RECHARGE;
            actor.setDeltaMovement(0, 1.05, 0);
            actor.syncVelocity = true;
            actor.setOnGround(false);
            return true;
        }
        if (action == Action.DEPLOY) wing = wing.launch(tick, !actor.onGround());
        if (!wing.active(tick)) return false;
        Vec3 direction = Vec3.directionFromRotation(0, actor.getYRot());
        actor.setDeltaMovement(wing.steer(tick, direction, actor.getDeltaMovement()));
        actor.syncVelocity = true;
        actor.resetFallDistance();
        return true;
    }

    public void close() {
        closed = true;
        wing = SkyGlide.EMPTY;
    }
}
