package com.myriad.client.state;

import com.myriad.network.payload.MapIntelPayload;
import com.myriad.network.payload.MapIntelPayload.Camp;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** No world lookups. Only an accepted frame can advance knowledge or refresh a last-known point. */
public final class MapKnowledge {
    public record Last(double x, double z, long tick) {}
    public record Site(float x, float z) {}
    public record Known(Camp camp, long tick) {}
    private final int[] rows = new int[MapIntelPayload.SIZE];
    private final Map<UUID, Last> seen = new HashMap<>();
    private final Map<Site, Known> sites = new HashMap<>();
    private final Map<UUID, MapMotion> previous = new HashMap<>();
    private MapIntelPayload frame;
    private long received, newest = -1;

    public void reset() {
        newest = -1;
        clear();
    }

    private void clear() {
        frame = null;
        previous.clear();
        seen.clear();
        sites.clear();
        Arrays.fill(rows, 0);
    }

    public boolean accept(MapIntelPayload next, long localTick) {
        if (next.tick() <= newest) return false;
        newest = next.tick();
        if (frame != null && (frame.session() != next.session() || frame.version() != next.version()
                || frame.faction() != next.faction() || frame.eye() != next.eye()
                || !frame.dimension().equals(next.dimension()) || !fresh(localTick))) clear();
        if (next.previous() >= 0 && (frame == null || frame.tick() != next.previous())) {
            clear(); // A missing delta must not leave any old cells lit.
            return false;
        }
        int index = 0;
        for (int i = 0; i < rows.length; i++) {
            if ((next.changedRows() & 1 << i) != 0) rows[i] = next.rows().get(index++);
        }
        previous.clear();
        if (frame != null && next.tick() - frame.tick() == MapIntelPayload.INTERVAL) {
            for (var contact : next.enemies()) for (var old : frame.enemies()) {
                if (old.id().equals(contact.id()) && old.role().equals(contact.role())) {
                    previous.put(contact.id(), MapMotion.of(old));
                    break;
                }
            }
        }
        frame = next;
        received = localTick;
        seen.values().removeIf(last -> next.tick() - last.tick >= MapIntelPayload.MEMORY);
        for (var c : next.enemies()) seen.put(c.id(), new Last(c.x(), c.z(), next.tick()));
        sites.values().removeIf(last -> next.tick() - last.tick >= 100);
        for (var c : next.camps()) sites.put(new Site(c.x(), c.z()), new Known(c, next.tick()));
        return true;
    }

    public boolean fresh(long now) {
        if (frame == null) return false;
        if (now < received || now - received > MapIntelPayload.STALE) {
            clear();
            return false;
        }
        return true;
    }

    /** Iterate the live frame only. Lost contacts have no segment, even if a memory marker still exists. */
    public MapMotion position(MapIntelPayload.Contact contact, double now) {
        if (!fresh((long) now) || !frame.enemies().contains(contact)) return null;
        return MapMotion.between(previous.get(contact.id()), MapMotion.of(contact), now - received, MapIntelPayload.INTERVAL);
    }

    public long time(long now) { return frame.tick() + Math.max(0, now - received); }
    public MapIntelPayload frame() { return frame; }
    public int row(int i) { return rows[i]; }
    public List<Last> memory(long now) {
        if (!fresh(now)) return List.of();
        return seen.values().stream().filter(last -> last.tick < frame.tick()
                && time(now) - last.tick < MapIntelPayload.MEMORY).toList();
    }

    public Known site(float x, float z, long now) {
        if (!fresh(now)) return null;
        var known = sites.get(new Site(x, z));
        return known != null && time(now) - known.tick < 100 ? known : null;
    }
}
