package com.myriad.game.realm;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** One match. The caller supplies elapsed PLAYING ticks, never world time. */
public final class RealmClock {
    public enum Stage {
        DRAFT(-1), OPEN(0), SIGN(90), WARNING(180), ARRIVAL(210), ANOMALY(360), DEEP(480), FULL(720);
        final int tick;
        Stage(int seconds) { tick = seconds < 0 ? -1 : seconds * 20; }
        static Stage at(long tick) {
            Stage stage = DRAFT;
            for (Stage s : values()) if (tick>=s.tick) stage=s;
            return stage;
        }
    }
    public enum State { ACTIVE, FROZEN, QUARANTINED, RESTORED }
    public record Snapshot(int version, UUID match, String terrain, RealmPlan plan, long tick, State state) {}
    /** Explicit allow-list for presentation. No seed, future cards or private tier. */
    public record View(List<RealmPlan.World> candidates, Stage stage, List<RealmPlan.World> visible,
                       RealmPlan.Anomaly anomaly, boolean finale) {}
    private final UUID match;
    private final String terrain;
    private final RealmPlan plan;
    private long tick=-1;
    private State state=State.ACTIVE;

    public RealmClock(UUID match, String terrain, RealmPlan plan) {
        this.match=Objects.requireNonNull(match);
        if (terrain.isBlank()) throw new IllegalArgumentException("No map fingerprint");
        this.terrain=terrain;
        this.plan=Objects.requireNonNull(plan);
    }
    public Snapshot snapshot() { return new Snapshot(1,match,terrain,plan,tick,state); }
    public static RealmClock restore(Snapshot s, UUID match, String terrain) {
        if (s.version()!=1 || !match.equals(s.match()) || !terrain.equals(s.terrain()) || s.tick() < -1)
            throw new IllegalArgumentException("Incompatible realm checkpoint");
        RealmClock clock=new RealmClock(match,terrain,s.plan());
        clock.tick=s.tick();
        clock.state=Objects.requireNonNull(s.state());
        return clock;
    }

    /** Reconcile the current stage only. Missed one-shot effects must not be replayed. */
    public Optional<Stage> advance(long elapsed) {
        if (state!=State.ACTIVE || elapsed<=tick) return Optional.empty();
        Stage before=Stage.at(tick);
        tick=elapsed;
        Stage now=Stage.at(tick);
        return now==before ? Optional.empty() : Optional.of(now);
    }
    public void freeze() {
        if (state==State.ACTIVE) state=State.FROZEN;
    }
    public void finishCleanup(boolean verified) {
        if (state==State.ACTIVE) throw new IllegalStateException("Freeze before cleanup");
        if (state!=State.RESTORED) state=verified ? State.RESTORED : State.QUARANTINED;
    }
    public View view() {
        boolean fusion = tick>=Stage.ANOMALY.tick && plan.tier()==RealmPlan.Tier.FINAL;
        int known = tick<Stage.SIGN.tick ? 0 : !fusion ? 1 : tick<Stage.DEEP.tick ? 2 : 3;
        return new View(plan.candidates(),Stage.at(tick),List.copyOf(plan.worlds().subList(0,known)),
                tick>=Stage.ANOMALY.tick ? plan.anomaly() : null, fusion);
    }
}
