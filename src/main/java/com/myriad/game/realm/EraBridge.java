package com.myriad.game.realm;

import com.myriad.character.ability.ActionTime;
import java.util.UUID;

/** Two versions of a single bridge. Never copy or rewind player or arena state. */
public final class EraBridge {
    public enum Phase { STABLE, NOTICE, COLLAPSE, REBUILD }
    public record View(long cycle, Phase phase, boolean past, boolean walkable) {}
    private long reinforced = -1;
    private long tick = -1;

    public View advance(long elapsed) {
        if (elapsed < 0) throw new IllegalArgumentException("Negative match time");
        tick = Math.max(tick,elapsed);
        long cycle = tick/1800;
        int t = (int)(tick%1800);
        Phase phase = t < 1400 ? Phase.STABLE : t < 1640 ? Phase.NOTICE
                : t < 1700 ? Phase.COLLAPSE : Phase.REBUILD;
        boolean past = cycle%2 == 0;
        return new View(cycle,phase,past,(past || reinforced == cycle) && t<1640);
    }

    public boolean reinforce() {
        if (tick<0 || tick/1800%2!=0 || tick%1800>=1400 || reinforced==tick/1800+1) return false;
        reinforced = tick/1800+1;
        return true;
    }

    /** One flight owns its own pause window. Local time never drives bridge phases. */
    public static final class Flight {
        private final UUID id;
        private final ActionTime.Progress action;
        private long thaw = -1;
        public Flight(UUID id, long start) {
            this.id = id;
            action = new ActionTime.Progress(start);
        }
        public boolean pause(long now) {
            if (thaw >= 0 || now<0) return false;
            thaw = Math.addExact(now,40);
            return true;
        }
        public double step(long now, double range) {
            return step(now, range, now, 1, true);
        }

        /** Independent real-time source expiry and encounter-relative work. A slow beats any haste.
         * A dispelled field releases this flight immediately, without replenishing its pause. */
        public double step(long now, double range, long worldTick, double localRate, boolean field) {
            if (!(localRate > 0 && localRate <= 1.25)) throw new IllegalArgumentException("Invalid local rate");
            if (!field && thaw >= 0) thaw = Math.min(thaw, now);
            double rate = ActionTime.multiplier(id, worldTick);
            double advance = rate < 1 ? Math.min(localRate, rate) : localRate;
            action.advance(now, now < thaw ? 0 : advance, range);
            return action.completed();
        }
    }
}
