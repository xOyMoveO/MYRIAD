package com.myriad.client.state;

import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.DeathRecapPayload.*;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** Immutable, selected interval of one private life. All group drill-downs use the very same rows. */
public record RecapAnalysis(List<Receipt> events, double health, double absorbed, double healing,
                            double granted, int controlledTicks, boolean measured) {
    public enum By { TIME, ATTACKER, SKILL, TYPE }

    public record Group(List<Hit> hits, double health, double absorbed) {
        public double total() { return health + absorbed; }
    }

    public double total() { return health + absorbed; }

    public double fraction(Group group) { return total() > 0 ? group.total() / total() : Double.NaN; }

    /** Relative timestamps run backwards. A control [start, end) contributes the intersection
     * with the requested window once per server tick, even when several effects overlap. */
    public static RecapAnalysis of(DeathRecapPayload recap, int ticks) {
        if (ticks < 1 || ticks > DeathRecapPayload.WINDOW) throw new IllegalArgumentException("Invalid time range");
        var events = new ArrayList<Receipt>();
        double health = 0, absorbed = 0, healing = 0, granted = 0;
        for (var hit : recap.hits()) if (hit.before() <= ticks) {
            events.add(hit);
            health += hit.health();
            absorbed += hit.shield();
        }
        var active = new BitSet(ticks);
        for (var control : recap.controls()) {
            int start = Math.min(control.before(), ticks);
            int end = Math.max(0, control.before() - control.ticks());
            if (start <= end) continue;
            active.set(end, start);
            events.add(new Control(start, start - end, control.source(), control.kind(), control.order()));
        }
        if (recap.life() != null) for (var vital : recap.life().vitals()) if (vital.before() <= ticks) {
            events.add(vital);
            if (vital.change() == Change.HEAL) healing += vital.delta();
            if (vital.change() == Change.SHIELD) granted += vital.delta();
        }
        events.sort(Comparator.comparingInt(Receipt::before).reversed().thenComparingInt(Receipt::order));
        return new RecapAnalysis(List.copyOf(events), health, absorbed, healing, granted, active.cardinality(), recap.life() != null);
    }

    public List<Group> groups(By by) {
        if (by == By.TIME) return List.of();
        var groups = new LinkedHashMap<Object, List<Hit>>();
        for (var event : events) if (event instanceof Hit hit && hit.total() > 0) {
            var source = hit.source();
            Object key = switch (by) {
                case ATTACKER -> source.category() == 0 ? source.id() : source;
                case SKILL -> source.category() == 0 ? List.of(source.role(), source.skill(), source.basic()) : source;
                case TYPE -> hit.kind();
                default -> throw new IllegalStateException();
            };
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(hit);
        }
        return groups.values().stream().map(hits -> new Group(List.copyOf(hits),
                hits.stream().mapToDouble(Hit::health).sum(), hits.stream().mapToDouble(Hit::shield).sum()))
                .sorted(Comparator.comparingDouble(Group::total).reversed()).toList();
    }
}
