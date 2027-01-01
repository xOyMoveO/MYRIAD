package com.myriad.game.realm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static com.myriad.game.realm.RealmClock.State.*;

/** One server-thread owner per arena. A receipt is the entitlement itself, never an external payment. */
public final class RealmRun {
    public record Receipt(String objective, int round, UUID seat) {
        public Receipt {
            if (objective.isBlank() || round < 0) throw new IllegalArgumentException("Invalid receipt");
            Objects.requireNonNull(seat);
        }
    }

    private record Save(int version, RealmClock.Snapshot clock, List<RealmPlan.Previous> history,
                        Set<Receipt> receipts, int ordinaryWeight, int finaleDenominator) {
        Save {
            if (version != 1 || history.size() > 3 || ordinaryWeight <= 0 || ordinaryWeight > 99
                    || (finaleDenominator != 0 && finaleDenominator != 99 && finaleDenominator != 100))
                throw new IllegalArgumentException("Invalid realm save");
            RealmClock.restore(clock, clock.match(), clock.terrain());
            history = List.copyOf(history);
            receipts = Set.copyOf(receipts);
        }
    }

    private final Path file;
    private RealmClock clock;
    private Save saved;

    private RealmRun(Path file, Save saved) {
        this.file = file;
        this.saved = saved;
        this.clock = RealmClock.restore(saved.clock, saved.clock.match(), saved.clock.terrain());
    }

    /** Called before showing the draft. A disconnected seat or a config reload cannot reroll it. */
    public static Optional<RealmRun> open(Path file, UUID match, String map, long seed,
                                          boolean enabled, RealmPlan.Pool allowed) throws IOException {
        List<RealmPlan.Previous> history = List.of();
        if (!Files.notExists(file)) {
            Save old = RealmFile.read(file, Save.class);
            if (!old.clock.terrain().equals(map)) throw new IOException("Map fingerprint changed");
            if (old.clock.match().equals(match)) return Optional.of(new RealmRun(file, old));
            if (old.clock.state() != RESTORED) throw new IOException("Arena still occupied");
            history = old.history;
        }
        if (!enabled) return Optional.empty();
        var result = RealmPlan.draw(seed, history, allowed);
        if (result.isEmpty()) return Optional.empty();
        var draw = result.get();
        var clock = new RealmClock(match, map, draw.plan());
        var save = new Save(1, clock.snapshot(), history, Set.of(), draw.ordinaryWeight(), draw.finaleDenominator());
        RealmFile.write(file, save);
        return Optional.of(new RealmRun(file, save));
    }

    public RealmClock.View view() { return clock.view(); }
    public RealmClock.Snapshot snapshot() { return clock.snapshot(); }
    public List<RealmPlan.Previous> history() { return saved.history; }
    public Set<Receipt> receipts() { return saved.receipts; }

    /** Use only elapsed PLAYING ticks. Reconcile from the authoritative match time after a restart. */
    public Optional<RealmClock.Stage> playing(long elapsed) throws IOException {
        var event = clock.advance(elapsed);
        if (event.isPresent()) persist(saved.history, saved.receipts);
        return event;
    }

    public boolean award(Receipt receipt) throws IOException {
        if (clock.snapshot().state() != ACTIVE || clock.snapshot().tick() < 0) return false;
        var next = new HashSet<>(saved.receipts);
        if (!next.add(receipt)) return false;
        persist(saved.history, next);
        return true;
    }

    public void freeze(boolean completed) throws IOException {
        if (clock.snapshot().state() != ACTIVE) return;
        var history = new ArrayList<>(saved.history);
        if (completed && clock.snapshot().tick() >= 0) {
            history.addFirst(new RealmPlan.Previous(clock.snapshot().plan()));
            if (history.size() > 3) history.removeLast();
        }
        clock.freeze();
        persist(history, saved.receipts);
    }

    public void cleanup(boolean verified) throws IOException {
        clock.finishCleanup(verified);
        persist(saved.history, saved.receipts);
    }

    private void persist(List<RealmPlan.Previous> history, Set<Receipt> receipts) throws IOException {
        Save next = new Save(1, clock.snapshot(), history, receipts, saved.ordinaryWeight, saved.finaleDenominator);
        try {
            if (!RealmFile.read(file, Save.class).equals(saved)) throw new IOException("Stale realm owner");
            RealmFile.write(file, next);
            saved = next;
        } catch (IOException | RuntimeException failure) {
            clock = RealmClock.restore(saved.clock, saved.clock.match(), saved.clock.terrain());
            throw failure;
        }
    }
}
