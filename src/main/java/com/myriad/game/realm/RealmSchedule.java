package com.myriad.game.realm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Server clock arbitration. Hold a channel for the whole warning so delays never shorten the response window. */
public final class RealmSchedule {
    public enum Kind { REBUILD, BOSS, ANOMALY, SUPPLY }
    public enum Channel { MAIN, LOCAL }
    public record Event(String key, Kind kind, Channel channel, long earliest, long deadline,
                        int notice, int duration, boolean writesTerrain) {
        public Event {
            if (key.isBlank() || earliest<0 || deadline<earliest || notice<1 || duration<1)
                throw new IllegalArgumentException("Invalid event");
        }
    }
    public record Slot(Event event, long begins, long ends) {}
    public record Update(List<Slot> advertised, List<Slot> committed, List<String> expired) {}
    private final List<Event> queue = new ArrayList<>();
    private final List<Slot> active = new ArrayList<>();
    private final Set<String> known = new HashSet<>();
    private long last = -1;
    private boolean stopped;

    public boolean offer(Event event) {
        if (stopped || !known.add(event.key)) return false;
        queue.add(event);
        queue.sort(Comparator.comparing(Event::kind).thenComparingLong(Event::earliest).thenComparing(Event::key));
        return true;
    }

    public void freeze() {
        stopped = true;
        active.clear();
        queue.clear();
    }

    public Update step(long elapsed) {
        if (stopped || elapsed<=last) return new Update(List.of(),List.of(),List.of());
        var expired = new ArrayList<String>();
        var started = new ArrayList<Slot>();
        var advertised = new ArrayList<Slot>();
        for (var iterator=active.iterator();iterator.hasNext();) {
            Slot slot=iterator.next();
            if (elapsed >= slot.ends) {
                iterator.remove();
                if (last<slot.begins) expired.add(slot.event.key);
            } else if (last<slot.begins && elapsed>=slot.begins) started.add(slot);
        }
        last=elapsed;
        for (var iterator=queue.iterator();iterator.hasNext();) {
            Event e = iterator.next();
            if (elapsed<e.earliest) continue;
            if (e.deadline-elapsed<e.notice) {
                iterator.remove();
                expired.add(e.key);
                continue;
            }
            if (active.stream().anyMatch(s -> s.event.channel==e.channel
                    || s.event.writesTerrain && e.writesTerrain)) continue;
            var slot = new Slot(e,elapsed+e.notice,Math.addExact(elapsed+e.notice,e.duration));
            active.add(slot);
            iterator.remove();
            advertised.add(slot);
        }
        return new Update(List.copyOf(advertised),List.copyOf(started),List.copyOf(expired));
    }
}
