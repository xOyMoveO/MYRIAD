package com.myriad.game.ai.tactics;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignals.MapOrder;
import com.myriad.network.payload.SignalAckRequest;
import com.myriad.network.payload.SignalAckRequest.Reply;
import java.util.EnumMap;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** A human pin can nominate a public anchor. It can never create a target or initiate a terrain query. */
public final class AiMapOrders {
    public record Decision(Reply reply, Vec3 goal, String reason, boolean retreat) {}
    private record Claim(UUID match, long serial, UUID seat, long until) {}
    private static final EnumMap<Faction, Claim> CLAIMS = new EnumMap<>(Faction.class);
    private MapOrder current;
    private Decision decision;
    private Reply sent;
    private long retry;

    static void clear() { CLAIMS.clear(); }

    void reset() {
        current = null;
        decision = null;
        sent = null;
        retry = 0;
    }

    private static double distance(MapOrder order, Vec3 pos) {
        double dx = pos.x - order.x(), dz = pos.z - order.z();
        return dx*dx + dz*dz;
    }

    private static boolean warning(int kind) {
        return kind == TeamSignalKind.RETREAT.ordinal() || kind == TeamSignalKind.DANGER.ordinal();
    }

    private static int priority(int kind) {
        if (warning(kind)) return 4;
        if (kind == TeamSignalKind.HELP.ordinal() || kind == SignalChoice.DEFEND) return 3;
        return TeamSignalKind.valid(kind) && kind != TeamSignalKind.MISSING.ordinal() ? 2 : 1;
    }

    /** Never revive an older invitation from the same sender after a correction. */
    public static MapOrder select(AiObservation obs, long now) {
        MapOrder chosen = null;
        for (var order : obs.mapOrders()) {
            if (order.until() <= now || order.sender().equals(obs.self().playerId())) continue;
            boolean replaced = false;
            for (var other : obs.mapOrders()) {
                if (other.serial() <= order.serial() || other.until() <= now) continue;
                if (other.sender().equals(order.sender()) || other.kind() == order.kind()
                        && Math.hypot(other.x()-order.x(), other.z()-order.z()) <= 12) {
                    replaced = true;
                    break;
                }
            }
            if (!replaced && (chosen == null || priority(order.kind()) > priority(chosen.kind())
                    || priority(order.kind()) == priority(chosen.kind()) && order.serial() > chosen.serial())) chosen = order;
        }
        return chosen;
    }

    /** Only public ally position and health from this seat's released frame participate in election. */
    private static UUID elect(AiObservation obs, MapOrder order) {
        var self = obs.self();
        double best = distance(order, self.pos()) + (self.hpRatio() < .35 ? 1e6 : 0);
        UUID id = self.playerId();
        for (var ally : obs.allies()) {
            var seat = AiMatchRuntime.seat(ally.id());
            if (seat == null || !seat.isAi() || !ally.alive() || seat.faction() != self.faction()) continue;
            double score = distance(order, ally.pos()) + (ally.hpRatio() < .35 ? 1e6 : 0);
            if (score < best || score == best && ally.id().compareTo(id) < 0) {
                id = ally.id();
                best = score;
            }
        }
        return id;
    }

    void observe(AiObservation obs, MatchSeat seat, long now) {
        var next = select(obs, now);
        if (next == null) { reset(); return; }
        var claim = CLAIMS.get(seat.faction());
        if (claim == null || !claim.match.equals(seat.matchId()) || claim.until <= now || next.serial() > claim.serial) {
            claim = new Claim(seat.matchId(), next.serial(), elect(obs, next), next.until());
            CLAIMS.put(seat.faction(), claim);
        }
        if (next.serial() != claim.serial || !claim.seat.equals(seat.playerId())) { reset(); return; }
        if (current == null || next.serial() != current.serial()) reset();
        current = next;
    }

    boolean changed(boolean following, long now) {
        if (current == null || current.until() <= now) return following;
        return decision == null;
    }

    private static Decision refuse(String reason) { return new Decision(Reply.UNAVAILABLE, null, reason, false); }
    private static Decision seen(String reason) { return new Decision(Reply.SEEN, null, reason, false); }

    public static Decision evaluate(AiObservation obs, MapOrder order, long now, boolean urgent, boolean localOrder) {
        var self = obs.self();
        if (!self.alive() || order.until() <= now) return null;
        if (urgent) return refuse("base_or_recovery");
        if (localOrder) return seen("near_order");
        if (priority(order.kind()) == 1) return seen("information");
        boolean retreat = warning(order.kind());
        if (!retreat && (self.hpRatio() < .35f || self.stunned() || self.rooted())) return refuse("unsafe_health");
        if (retreat && (distance(order, self.pos()) > 26*26 || self.inOwnFountain())) return seen("distant_warning");

        Vec3 anchor = null;
        double best = 18 * 18;
        if (retreat) {
            // Move toward a known lane point on the home side, never toward the warning itself.
            var home = obs.arena().ownFountain();
            for (var point : obs.arena().laneWaypoints()) {
                if (point.distanceToSqr(home) >= self.pos().distanceToSqr(home) || distance(order, point) < 8*8) continue;
                double d = Math.abs(self.pos().distanceTo(point) - 10);
                if (d < best) { best = d; anchor = point; }
            }
            if (anchor == null) anchor = home;
        } else {
            for (var point : obs.arena().laneWaypoints()) {
                double d = distance(order, point);
                if (d < best) { best = d; anchor = point; }
            }
            for (var site : obs.objectives()) {
                if (site.isMinion()) continue;
                double d = distance(order, site.pos());
                if (d < best) { best = d; anchor = site.pos(); }
            }
            for (var camp : obs.camps()) {
                if (camp.spawnPointId() == null || distance(order, camp.pos()) > 10*10) continue;
                if (!camp.alive() && camp.respawnAtTick() > now) return seen("not_spawned");
                if (distance(order, camp.pos()) < best) { anchor = camp.pos(); best = distance(order, anchor); }
            }
        }
        if (anchor == null) return seen("no_public_anchor");
        if (AiTerritorySafety.isInEnemyFountainZone(obs, anchor, 1)
                || AiTerritorySafety.isBehindFrontEnemyTower(obs, anchor, AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN)
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, anchor)) return refuse("unsafe_defense");
        var grid = AiArenaNavGrid.active();
        if (grid != null && (!grid.isWalkableNear(anchor) || AiRouteEstimate.disconnected(self.pos(), anchor)))
            return refuse("no_route");
        int eta = AiArrival.ticks(obs, self.pos(), self.role(), anchor);
        if (eta > order.until() - now) return retreat ? seen("distant_warning") : refuse("too_far");
        if (!retreat && obs.nearDanger(anchor, 1)) return refuse("hazard");
        return new Decision(retreat ? Reply.SEEN : Reply.COMING, anchor, retreat ? "map_warning" : "map_order", retreat);
    }

    Decision plan(AiObservation obs, long now, boolean urgent, boolean local) {
        if (current == null) return null;
        decision = evaluate(obs, current, now, urgent, local);
        if (decision != null && sent == Reply.COMING && decision.goal == null) decision = refuse(decision.reason);
        return decision;
    }

    boolean coming(long serial) {
        return current != null && current.serial() == serial && sent == Reply.COMING;
    }

    void answer(ServerPlayer actor, AiActionGateway gateway, long now) {
        if (current == null || decision == null || sent == decision.reply || now >= current.until() || now < retry) return;
        var request = new SignalAckRequest(current.version(), current.serial(), decision.reply);
        retry = now + 10;
        if (gateway.answerMapOrder(actor, request).accepted()) {
            sent = decision.reply;
            com.myriad.Myriad.LOGGER.debug("[map-order] serial={} hero={} reply={} reason={}",
                    current.serial(), actor.getUUID(), sent, decision.reason);
        }
    }
}
