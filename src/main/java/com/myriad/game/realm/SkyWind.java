package com.myriad.game.realm;

import com.myriad.game.GameManager;
import com.myriad.game.realm.SkyCamps.Form;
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
    private List<AABB> pads;
    private SkyGlide wing = SkyGlide.EMPTY;
    private long nextCharge;
    private Vec3 turnStart;
    private long turnUntil;
    private long lastTick = -1;
    private boolean closed;
    private boolean inside;

    public SkyWind(ServerLevel level, UUID seat, Vec3 center) {
        this(level,seat,List.of(center));
    }

    SkyWind(ServerLevel level, UUID seat, List<Vec3> centers) {
        this.level = level;
        this.seat = seat;
        stations(centers);
    }

    void stations(List<Vec3> centers) {
        pads = centers.stream().map(c->new AABB(c,c).inflate(1.25,.15,1.25)).toList();
    }

    public boolean charged() { return wing.charged(); }

    boolean active(long tick) { return !closed && wing.active(tick); }
    boolean ready(ServerPlayer player,long tick) {
        return !closed && !charged() && !active(tick) && tick>=nextCharge && standing(player);
    }

    boolean canDeploy(ServerPlayer player) {
        var camps = GameManager.skyCamps();
        return !closed && (charged() || camps != null && camps.has(player, Form.SPRITE));
    }

    /** A personal wind launch uses the existing RISE request. Never spend it on a regular pad. */
    boolean canSummon(ServerPlayer player, long tick) {
        var camps = GameManager.skyCamps();
        return !closed && !charged() && !active(tick) && player.onGround() && !standing(player)
                && camps != null && camps.has(player, Form.DRAKE)
                && level.noCollision(player, player.getBoundingBox().expandTowards(0, 2, 0));
    }

    private boolean standing(ServerPlayer actor) {
        if (!actor.onGround()) return false;
        for (var pad:pads) if (pad.contains(actor.position())) return true;
        return false;
    }

    void stop() {
        wing = SkyGlide.EMPTY;
        turnStart = null;
        turnUntil = 0;
    }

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
        if (actor.onGround() && !wing.charged()) stop();
        if (action != Action.NONE && action != Action.DEPLOY) {
            if (!wing.charged()) stop();
            return false;
        }
        var camps = GameManager.skyCamps();
        boolean regular = (automatic && entering || rise && standing) && tick >= nextCharge && !wing.charged();
        boolean summon = rise && !regular && camps != null && canSummon(actor, tick)
                && camps.spend(actor, Form.DRAKE);
        if (regular || summon) {
            wing = wing.wind(tick);
            nextCharge = tick + RECHARGE;
            actor.setDeltaMovement(0, 1.05, 0);
            actor.syncVelocity = true;
            actor.setOnGround(false);
            return true;
        }
        if (action == Action.DEPLOY && !actor.onGround() && !wing.active(tick)) {
            if (!wing.charged() && camps != null && camps.spend(actor, Form.SPRITE)) wing = wing.wind(tick);
            wing = wing.launch(tick, true);
            turnStart = null;
            turnUntil = 0;
        }
        if (!wing.active(tick)) return false;
        Vec3 direction = Vec3.directionFromRotation(0, actor.getYRot());
        // The baseline wing already turns instantly. Preserve extra horizontal speed through the
        // next sharp turn (at least 45 degrees) without extending the glide or negating a hit.
        if (turnStart == null) turnStart = direction;
        if (turnStart.dot(direction) <= Math.sqrt(.5)) {
            if (camps != null && camps.spend(actor, Form.FALCON)) turnUntil = tick + 5;
            turnStart = direction;
        }
        var motion = wing.steer(tick, direction, actor.getDeltaMovement());
        actor.setDeltaMovement(tick < turnUntil ? motion.multiply(1.25, 1, 1.25) : motion);
        actor.syncVelocity = true;
        actor.resetFallDistance();
        return true;
    }

    public void close() {
        closed = true;
        stop();
    }
}
