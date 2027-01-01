package com.myriad.game.realm;

import java.util.Map;
import java.util.UUID;
import java.util.HashMap;
import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Per-match seat registry. A destination is reserved first, then rechecked on the transfer tick. */
public final class RealmTransit {
    public enum Place { FIELD, CITY }
    public record Position(Place space, Vec3 feet) {
        public Position {
            Objects.requireNonNull(space);
            if (!Double.isFinite(feet.lengthSqr())) throw new IllegalArgumentException("Bad position");
        }
    }
    public record Passage(UUID match, UUID seat, long sequence, Position to) {}
    public record Seat(Position at, long sequence, Passage pending, long respawnAt) {}
    public record Snapshot(UUID match, Map<UUID,Seat> seats, boolean frozen) {
        public Snapshot { seats = Map.copyOf(seats); }
    }
    private final UUID match;
    private final Map<UUID,Seat> seats = new HashMap<>();
    private boolean frozen;

    public RealmTransit(UUID match, Map<UUID,Position> roster) {
        this.match = Objects.requireNonNull(match);
        roster.forEach((id,p) -> seats.put(id,new Seat(p,0,null,-1)));
    }

    public Snapshot snapshot() { return new Snapshot(match,seats,frozen); }

    /** On reconnect, discard an unconfirmed transfer. Never replay the request from the old session. */
    public static RealmTransit recover(Snapshot saved, UUID match, Map<UUID,Position> fallback,
                                        Predicate<Position> valid) {
        if (!match.equals(saved.match) || !fallback.keySet().equals(saved.seats.keySet()))
            throw new IllegalArgumentException("Wrong roster");
        var instance = new RealmTransit(match,fallback);
        instance.frozen = saved.frozen;
        saved.seats.forEach((id,seat) -> {
            Position point = !saved.frozen && valid.test(seat.at) ? seat.at : fallback.get(id);
            if (!valid.test(point)) throw new IllegalStateException("No safe landing");
            instance.seats.put(id,new Seat(point,seat.sequence,null,seat.respawnAt));
        });
        return instance;
    }

    public Passage reserve(UUID id, Position to, long elapsed) {
        Seat old = seats.get(id);
        if (frozen || old==null || old.pending!=null || old.at.space==to.space || elapsed<old.respawnAt)
            return null;
        var request = new Passage(match,id,Math.incrementExact(old.sequence),to);
        seats.put(id,new Seat(old.at,request.sequence,request,old.respawnAt));
        return request;
    }

    public boolean arrive(Passage request, Predicate<Position> valid) {
        if (frozen || request==null) return false;
        var old = seats.get(request.seat);
        if (old==null || !request.equals(old.pending)) return false;
        boolean safe = valid.test(request.to);
        seats.put(request.seat,new Seat(safe ? request.to : old.at,old.sequence,null,old.respawnAt));
        return safe;
    }

    public void died(UUID id, Position spawn, long deadline) {
        if (!frozen) seats.computeIfPresent(id,(k,s) ->
                new Seat(spawn,s.sequence,null,Math.max(deadline,s.respawnAt)));
    }

    public void freeze(Map<UUID,Position> exits, Predicate<Position> valid) {
        if (frozen) return;
        if (!exits.keySet().equals(seats.keySet()) || exits.values().stream()
                .anyMatch(p -> p.space!=Place.FIELD || !valid.test(p))) throw new IllegalStateException("Unsafe exit");
        frozen = true;
        seats.replaceAll((id,s) -> new Seat(exits.get(id),s.sequence,null,s.respawnAt));
    }
}
