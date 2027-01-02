package com.myriad.game.realm;

import com.myriad.game.ModEntityTracker;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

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
                        List<Receipt> receipts, int ordinaryWeight, int finaleDenominator, RealmCleanup pending) {
        Save {
            if (version != 2 || history.size() > 3 || ordinaryWeight <= 0 || ordinaryWeight > 99
                    || !receipts.isEmpty() && clock.tick() < 0 || new HashSet<>(receipts).size() != receipts.size()
                    || clock.state() == RESTORED && !RealmCleanup.EMPTY.equals(pending)
                    || (finaleDenominator != 0 && finaleDenominator != 99 && finaleDenominator != 100))
                throw new IllegalArgumentException("Invalid realm save");
            RealmClock.restore(clock, clock.match(), clock.terrain());
            history = List.copyOf(history);
            receipts = List.copyOf(receipts);
            Objects.requireNonNull(pending);
        }
    }

    // Keep an independent occupancy marker: a missing run file must not look like a new arena.
    private record Occupancy(UUID match, String map) {
        Occupancy(Save state) { this(state.clock.match(), state.clock.terrain()); }
    }

    private static Path marker(Path file) { return file.resolveSibling(file.getFileName() + ".occupied"); }

    private static Save read(Path file) throws IOException {
        Save state = RealmFile.read(file, Save.class);
        Path lock = marker(file);
        if (!Files.notExists(lock)) {
            if (!new Occupancy(state).equals(RealmFile.read(lock, Occupancy.class)))
                throw new IOException("Arena occupancy does not match checkpoint");
            // Replay the final unlink if a process stopped after the verified checkpoint.
            if (state.clock.state() == RESTORED) Files.delete(lock);
        } else if (state.clock.state() != RESTORED) {
            throw new IOException("Missing arena occupancy");
        }
        return state;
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
            Save old = read(file);
            if (!old.clock.terrain().equals(map)) throw new IOException("Map fingerprint changed");
            if (old.clock.match().equals(match)) return Optional.of(new RealmRun(file, old));
            if (old.clock.state() != RESTORED) throw new IOException("Arena still occupied");
            history = old.history;
        }
        if (!Files.notExists(marker(file))) throw new IOException("Lost occupied arena checkpoint");
        if (!enabled) return Optional.empty();
        var result = RealmPlan.draw(seed, history, allowed);
        if (result.isEmpty()) return Optional.empty();
        var draw = result.get();
        var clock = new RealmClock(match, map, draw.plan());
        var save = new Save(2, clock.snapshot(), history, List.of(), draw.ordinaryWeight(),
                draw.finaleDenominator(), RealmCleanup.EMPTY);
        RealmFile.write(marker(file), new Occupancy(save));
        RealmFile.write(file, save);
        return Optional.of(new RealmRun(file, save));
    }

    /** Recovery is never a request to draw. A lost or mismatched checkpoint keeps the arena blocked. */
    public static RealmRun resume(Path file, UUID match, String map) throws IOException {
        var prior = read(file);
        if (!prior.clock.match().equals(match) || !prior.clock.terrain().equals(map))
            throw new IOException("Wrong realm checkpoint");
        return new RealmRun(file, prior);
    }

    public RealmClock.View view() { return clock.view(); }
    public RealmClock.Snapshot snapshot() { return clock.snapshot(); }
    public List<RealmPlan.Previous> history() { return saved.history; }
    public Set<Receipt> receipts() { return Set.copyOf(saved.receipts); }

    /** Use only elapsed PLAYING ticks. Reconcile from the authoritative match time after a restart. */
    public Optional<RealmClock.Stage> playing(long elapsed) throws IOException {
        var event = clock.advance(elapsed);
        if (event.isPresent()) persist(saved.history, saved.receipts, saved.pending);
        return event;
    }

    public boolean award(Receipt receipt) throws IOException {
        if (clock.snapshot().state() != ACTIVE || clock.snapshot().tick() < 0) return false;
        if (saved.receipts.contains(receipt)) return false;
        var next = new ArrayList<>(saved.receipts);
        next.add(Objects.requireNonNull(receipt));
        persist(saved.history, next, saved.pending);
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
        persist(history, saved.receipts, saved.pending);
    }

    private boolean active(ServerLevel level) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Off-thread realm operation");
        return clock.snapshot().state() == ACTIVE && clock.snapshot().tick() >= 0;
    }

    /** Record obligations before touching the world. Failures retain the reservation for recovery. */
    public TerrainPatch.Result install(ServerLevel level, RealmTerrain patch) throws IOException {
        if (!active(level) || !patch.available()) return TerrainPatch.Result.REJECTED;
        String binding = patch.binding(file, snapshot(), level);
        if (saved.pending.terrain().contains(binding)) return TerrainPatch.Result.REJECTED;
        persist(saved.history, saved.receipts, saved.pending.reserve(binding));
        return patch.install();
    }

    public boolean spawn(ServerLevel level, Entity actor) throws IOException {
        if (!active(level) || actor instanceof Player || actor.level() != level
                || level.getEntity(actor.getUUID()) != null || saved.pending.generated().contains(actor.getUUID()))
            return false;
        persist(saved.history, saved.receipts, saved.pending.spawn(actor.getUUID()));
        actor.addTag(RealmCleanup.tag(snapshot().match()));
        return level.addFreshEntity(ModEntityTracker.markGenerated(actor));
    }

    public boolean gravity(ServerLevel level, Player player, boolean disabled) throws IOException {
        if (!active(level) || level.getEntity(player.getUUID()) != player) return false;
        persist(saved.history, saved.receipts, saved.pending.remember(player));
        player.setNoGravity(disabled);
        return true;
    }

    public void cleanup(boolean verified) throws IOException {
        if (verified && !saved.pending.equals(RealmCleanup.EMPTY))
            throw new IOException("Pending realm obligations require world verification");
        if (snapshot().state() == RESTORED || !verified && snapshot().state() == QUARANTINED) return;
        clock.finishCleanup(verified);
        persist(saved.history, saved.receipts, saved.pending);
    }

    /** Only a successful world save and verified journals release a run with world changes. */
    public boolean cleanup(ServerLevel level, List<RealmTerrain> templates) throws IOException {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Off-thread realm cleanup");
        requireCurrent();
        if (snapshot().state() == RESTORED) return true;
        cleanup(false);
        if (!saved.pending.restore(file, snapshot(), level, List.copyOf(templates))) return false;
        clock.finishCleanup(true);
        persist(saved.history, saved.receipts, RealmCleanup.EMPTY);
        return true;
    }

    private void requireCurrent() throws IOException {
        if (!read(file).equals(saved)) throw new IOException("Stale realm owner");
    }

    private void persist(List<RealmPlan.Previous> history, List<Receipt> receipts, RealmCleanup pending)
            throws IOException {
        try {
            Save next = new Save(2, clock.snapshot(), history, receipts, saved.ordinaryWeight,
                    saved.finaleDenominator, pending);
            requireCurrent();
            RealmFile.write(file, next);
            saved = next;
            if (next.clock.state() == RESTORED) Files.delete(marker(file));
        } catch (IOException | RuntimeException failure) {
            clock = RealmClock.restore(saved.clock, saved.clock.match(), saved.clock.terrain());
            throw failure;
        }
    }
}
