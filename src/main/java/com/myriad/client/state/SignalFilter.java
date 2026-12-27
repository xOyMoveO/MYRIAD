package com.myriad.client.state;

import com.myriad.client.TeamSignalClient.MapSignal;
import com.myriad.client.overlay.MatchTabOverlay;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Presentation only. Never mutates authoritative entries, clocks, reply counts or the AI input. */
public final class SignalFilter {
    private final Set<Long> suppressed = new HashSet<>();
    private final Set<Long> checked = new HashSet<>();
    private long lastAi = Long.MIN_VALUE;

    public void clear() {
        suppressed.clear();
        checked.clear();
        lastAi = Long.MIN_VALUE;
    }

    public static boolean hidden(UUID id) {
        var filter = ClientPreferences.get().filter(id);
        return filter != null && filter.hide();
    }

    public static boolean muted(UUID id) {
        var filter = ClientPreferences.get().filter(id);
        return filter != null && (filter.mute() || filter.hide());
    }

    public List<MapSignal> select(List<MapSignal> all, long now) {
        var active = new HashSet<Long>();
        var eligible = new ArrayList<MapSignal>();
        int aiMode = ClientPreferences.Option.MAP_AI.value();
        for (var e : all) {
            active.add(e.serial());
            if (hidden(e.sender())) continue;
            if (checked.add(e.serial()) && MatchTabOverlay.players().stream().anyMatch(p -> p.ai() && p.id().equals(e.sender()))) {
                if (aiMode == 0 || aiMode == 1 && lastAi != Long.MIN_VALUE && now - lastAi < 160)
                    suppressed.add(e.serial());
                else lastAi = now;
            }
            if (!suppressed.contains(e.serial())) eligible.add(e);
        }
        checked.retainAll(active);
        suppressed.retainAll(active);
        return merge(eligible);
    }

    /** Input is serial-ordered. Keep only the most recent member of each nearby burst. */
    public static List<MapSignal> merge(List<MapSignal> signals) {
        var result = new ArrayList<MapSignal>();
        for (var e : signals) {
            result.removeIf(old -> old.kind() == e.kind() && Math.abs(old.remaining() - e.remaining()) <= 20
                    && Math.hypot(old.x()-e.x(), old.z()-e.z()) <= 4);
            result.add(e);
        }
        return List.copyOf(result);
    }
}
