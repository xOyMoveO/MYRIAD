package com.myriad.game.ai.tactics;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.macro.JointPlanner;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** One-way, entity-free training boundary. Outcome labels belong to the offline join, never to Value. */
public final class MacroSamples {
    private MacroSamples() {}
    public record Sample(int schema, String tempo, long elapsed, JointPlanner.Window window,
                         List<List<JointPlanner.Bid>> options, JointPlanner.Result decision) {
        public Sample { options = options.stream().map(List::copyOf).toList(); }
    }

    private static final Map<Faction, Sample> latest = new EnumMap<>(Faction.class);
    private static Consumer<Sample> sink;

    /** Install on the server thread for an isolated experiment. No names, UUIDs or observations. */
    public static void listen(Consumer<Sample> listener) { sink = listener; }
    public static Sample latest(Faction team) { return latest.get(team); }
    static void clear() { latest.clear(); sink = null; }

    static void record(AiObservation obs, JointPlanner.Window window, JointPlanner.Result result,
                       List<List<JointPlanner.Bid>> menus) {
        if (sink == null && !AiMatchTelemetry.isFileExportEnabled()) return;
        var sample = new Sample(1, obs.arena().tempo().name(), obs.arena().matchElapsedTicks(), window, menus, result);
        latest.put(obs.self().faction(), sample);
        if (sink != null) sink.accept(sample);
    }
}
