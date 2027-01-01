package com.myriad.game.realm;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/** In-memory uniform template for P0. Single owner, on the level thread only.
 * A failure keeps the unverified cells for a later retry. No block entities or fluids.
 */
public final class TerrainPatch<P,S> {
    public interface Surface<P,S> {
        S read(P point);
        void set(P point, S state);
    }
    public enum Result { REJECTED, APPLIED, CLEAN, QUARANTINED }
    private final List<P> cells;
    private final ArrayList<P> owned=new ArrayList<>();
    private final S before;
    private final S after;
    private final Surface<P,S> surface;
    private final Predicate<P> allowed;

    public TerrainPatch(List<P> cells, S before, S after, Surface<P,S> surface, Predicate<P> allowed) {
        this.cells=List.copyOf(cells);
        this.before=Objects.requireNonNull(before);
        this.after=Objects.requireNonNull(after);
        this.surface=Objects.requireNonNull(surface);
        this.allowed=Objects.requireNonNull(allowed);
        if (before.equals(after) || cells.isEmpty() || new HashSet<>(cells).size()!=cells.size())
            throw new IllegalArgumentException("Invalid terrain template");
    }

    public Result install() {
        if (!owned.isEmpty()) return Result.REJECTED;
        for (P p : cells) if (!allowed.test(p) || !before.equals(surface.read(p))) return Result.REJECTED;
        try {
            for (P p : cells) {
                if (!allowed.test(p) || !before.equals(surface.read(p))) return restore();
                // Remember the intent even when the engine throws after placing the block.
                owned.add(p);
                surface.set(p,after);
                if (!after.equals(surface.read(p))) return restore();
            }
            for (P p : cells) if (!after.equals(surface.read(p))) return restore();
            return Result.APPLIED;
        } catch (RuntimeException failure) {
            if (restore()!=Result.CLEAN) failure.addSuppressed(new IllegalStateException("Quarantine terrain"));
            throw failure;
        }
    }

    public Result restore() {
        for (int i=owned.size()-1;i>=0;i--) {
            P p=owned.get(i);
            try {
                if (!allowed.test(p)) continue;
                if (after.equals(surface.read(p))) surface.set(p,before);
                if (before.equals(surface.read(p))) owned.remove(i);
            } catch (RuntimeException failure) {
                // Continue restoring unrelated cells. Retain this cell for verification on retry.
            }
        }
        return owned.isEmpty() ? Result.CLEAN : Result.QUARANTINED;
    }
}
