package com.myriad.game.realm;

import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Server-thread command leases. The caller resolves live actors, distance and faction before admission. */
public final class CrewControl {
    public enum Station { DRIVER, GUNNER, ENGINEER }
    public record Lease(UUID vehicle, Station station, UUID actor, long epoch) {}
    private final UUID vehicle;
    private final Set<Station> installed;
    private final EnumMap<Station, Lease> seats = new EnumMap<>(Station.class);
    private final EnumMap<Station, Long> inputs = new EnumMap<>(Station.class);
    private boolean destroyed;
    private long epoch;

    public CrewControl(UUID vehicle, Set<Station> installed) {
        this.vehicle = java.util.Objects.requireNonNull(vehicle);
        this.installed = Set.copyOf(installed);
        if (!installed.contains(Station.DRIVER)) throw new IllegalArgumentException("No driver");
    }

    public boolean seated(UUID actor) {
        return seats.values().stream().anyMatch(l -> l.actor.equals(actor));
    }

    public Lease board(UUID actor, Station station) {
        if (destroyed || actor == null || !installed.contains(station) || seated(actor)
                || seats.containsKey(station)) return null;
        var lease = new Lease(vehicle,station,actor,++epoch);
        seats.put(station,lease);
        inputs.remove(station);
        return lease;
    }

    public boolean accept(UUID sender, Lease lease, long serial) {
        if (destroyed || lease == null || !lease.equals(seats.get(lease.station))
                || !lease.actor.equals(sender) || serial <= inputs.getOrDefault(lease.station,-1L)) return false;
        inputs.put(lease.station,serial);
        return true;
    }

    public boolean exit(Lease lease) {
        if (lease == null || !seats.remove(lease.station,lease)) return false;
        inputs.remove(lease.station);
        return true;
    }

    /** Immutable list of the original seats to evacuate once. */
    public List<Lease> destroy() {
        destroyed = true;
        var result = List.copyOf(seats.values());
        seats.clear();
        inputs.clear();
        return result;
    }
}
