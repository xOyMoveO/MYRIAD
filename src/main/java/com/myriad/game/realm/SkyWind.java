package com.myriad.game.realm;

import java.util.UUID;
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
    private final AABB pad;
    private SkyGlide wing = SkyGlide.EMPTY;
    private long nextCharge;
    private long lastTick = -1;
    private boolean closed;
    private boolean inside;

    public SkyWind(ServerLevel level, UUID seat, Vec3 center) {
        this.level = level;
        this.seat = seat;
        pad = new AABB(center, center).inflate(1.25, .15, 1.25);
    }

    public boolean charged() { return wing.charged(); }

    /** Invoke before movement. A hit must never be overwritten by steering that same tick. */
    public boolean step(ServerPlayer actor, long tick, Action action) {
        if (closed || tick <= lastTick || !seat.equals(actor.getUUID())) return false;
        if (!actor.isAlive() || actor.isSpectator() || actor.level() != level) {
            close();
            return false;
        }
        lastTick = tick;
        boolean standing = actor.onGround() && pad.contains(actor.position());
        boolean entering = standing && !inside;
        inside = standing;
        if (actor.onGround() && !wing.charged()) wing = SkyGlide.EMPTY;
        if (action != Action.NONE && action != Action.DEPLOY) {
            wing = wing.cancel();
            return false;
        }
        if (entering && tick >= nextCharge && !wing.charged()) {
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
