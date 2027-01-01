package com.myriad.game.realm.worlds;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.realm.IslandRoute;
import com.myriad.game.realm.RealmTerrain.Cell;
import com.myriad.game.realm.RealmTerrain.Tile;
import com.myriad.game.realm.RealmTransit;
import com.myriad.game.realm.worlds.RealmScene.Frame;
import com.myriad.game.realm.worlds.RealmScene.Member;
import com.myriad.game.realm.worlds.RealmScene.Site;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.RealmTransit.Place.*;
import static com.myriad.game.realm.RealmTransit.Position;

/** A sealed, walkable upper room in the arena transaction. No dimension, roster or respawn clock of its own. */
final class FoldedHall {
    private record Visit(RealmTransit transit, Vec3 origin, long until, IslandRoute ride, long start) {}
    private final Map<UUID, Visit> visits = new HashMap<>();
    private final Map<UUID, Member> present = new HashMap<>();
    private Site site;
    private long now;

    static void addRoom(Site site, List<Cell> cells, Tile wall) {
        var center = BlockPos.containing(site.center());
        for (int x = -8; x <= 8; x++) for (int z = -3; z <= 3; z++) for (int y = 5; y <= 9; y++) {
            if (Math.abs(x) < 8 && Math.abs(z) < 3 && y != 5 && y != 9) continue;
            Tile tile = y == 5 ? (z == 0 ? Tile.CARVED : Tile.TRIM) : wall;
            if (y == 9 && z == 0 && x % 3 == 0) tile = Tile.LIGHT;
            if (y == 7 && Math.abs(z) == 3 && x % 6 == 0) tile = Tile.INLAY;
            cells.add(new Cell(center.getX() + x, center.getY() + y, center.getZ() + z, tile));
        }
    }

    static boolean within(Site site, Vec3 p) {
        Vec3 d = p.subtract(site.center());
        return Math.abs(d.x) < 7.5 && Math.abs(d.z) < 2.5 && d.y >= 5.99 && d.y < 9;
    }

    static boolean safe(Site site, Iterable<Member> occupants, ServerPlayer p, Vec3 to) {
        var level = site.level();
        var below = BlockPos.containing(to).below();
        var body = p.getBoundingBox().move(to.subtract(p.position()));
        for (Member other : occupants) {
            var actor = other.player();
            if (actor != p && actor.isAlive() && !actor.isSpectator() && actor.getBoundingBox().intersects(body)) return false;
        }
        return p.level() == level && level.isLoaded(below) && !p.isPassenger()
                && level.getBlockState(below).isCollisionShapeFullBlock(level, below)
                && level.noCollision(p, body) && level.getEntitiesOfClass(ServerPlayer.class, body,
                    other -> other != p && other.isAlive() && !other.isSpectator()).isEmpty();
    }

    static boolean move(ServerPlayer p, Vec3 to, float yaw, Vec3 velocity) {
        boolean sprint = p.isSprinting();
        if (!p.teleportTo(p.level(), to.x, to.y, to.z, Set.of(), yaw, p.getXRot(), true)) return false;
        p.setSprinting(sprint);
        p.setDeltaMovement(velocity);
        p.syncVelocity = true;
        return true;
    }

    static void mark(Member m, ParticleOptions kind, Vec3 point) {
        var p = m.player();
        if (p.connection != null && !(p instanceof AiHeroPlayer) && m.feet().distanceToSqr(point) <= 32 * 32)
            p.level().sendParticles(p, kind, false, false, point.x, point.y + .25, point.z, 3, .12, .18, .12, .01);
    }

    boolean inside(Member m) {
        return visits.containsKey(m.id()) && within(site, m.feet());
    }

    boolean riding(Member m) { return riding(m.id()); }

    boolean riding(UUID id) {
        Visit v = visits.get(id);
        return v != null && v.ride != null;
    }

    int remaining(Member m) {
        Visit v = visits.get(m.id());
        return v == null ? 0 : (int)Math.max(0, v.until - now);
    }

    boolean enter(Member m, Vec3 origin, int side, int travel) {
        if (visits.containsKey(m.id()) || !m.canAct() || m.interrupted() || m.feet().distanceToSqr(origin) > 4) return false;
        Vec3 start = site.center().add(side * 6, 6, 0);
        Vec3 end = site.center().add(-side * 6, 6, 0);
        IslandRoute line = travel == 0 ? null : new IslandRoute(start, end, travel, 1);
        var transit = new RealmTransit(site.session(), Map.of(m.id(), new Position(FIELD, origin)));
        var request = transit.reserve(m.id(), new Position(CITY, start), now);
        if (!transit.arrive(request, dest -> land(m, dest.feet()))) return false;
        visits.put(m.id(), new Visit(transit, origin, now + (line == null ? 600 : travel + 1), line, now));
        return true;
    }

    private boolean land(Member m, Vec3 to) {
        return safe(site, present.values(), m.player(), to) && move(m.player(), to, m.player().getYRot(), Vec3.ZERO);
    }

    boolean leave(Member m, Vec3 destination) {
        Visit v = visits.get(m.id());
        if (v == null || !within(site, m.feet())) return false;
        for (var base : List.of(destination, v.origin, site.center())) {
            for (int offset : new int[]{0, -1, 1, -2, 2}) {
                Vec3 to = base.add(offset, 0, 0);
                if (Math.abs(to.x - site.center().x) > 10) continue;
                var request = v.transit.reserve(m.id(), new Position(FIELD, to), now);
                if (v.transit.arrive(request, dest -> land(m, dest.feet()))) {
                    visits.remove(m.id());
                    return true;
                }
            }
        }
        return false;
    }

    void step(Frame frame) {
        site = frame.site();
        now = frame.tick();
        present.clear();
        for (Member m : frame.members()) present.put(m.id(), m);
        for (Member m : frame.members()) {
            Visit v = visits.get(m.id());
            // Respawn and forced removal take precedence. Never pull a returned seat away from its fountain.
            if (!within(site, m.feet())) {
                visits.remove(m.id());
                continue;
            }
            if (v == null) {
                // A replaced scene or a stray entrant has no authority in this room.
                for (int i = -3; i <= 3; i++) if (land(m, site.center().add(i, 0, 0))) break;
                continue;
            }
            if (now >= v.until) {
                leave(m, v.ride == null ? v.origin : v.ride.east().add(0, -6, 0));
            } else if (v.ride != null) {
                Vec3 next = v.ride.at(now - v.start);
                if (m.interrupted() || !m.canAct() || next.distanceToSqr(m.feet()) > 4
                        || next.distanceToSqr(m.feet()) > .0001 && !land(m, next)) leave(m, v.origin);
            }
        }
        // A disconnected passenger cannot complete a ride or extend it by reconnecting.
        visits.replaceAll((id, v) -> !present.containsKey(id) && v.until > now
                ? new Visit(v.transit, v.origin, now, null, v.start) : v);
    }

    void close() {
        for (Member m : present.values()) {
            if (inside(m) && m.player().isAlive() && !m.player().isRemoved()) leave(m, visits.get(m.id()).origin);
        }
        visits.clear();
        present.clear();
    }
}
