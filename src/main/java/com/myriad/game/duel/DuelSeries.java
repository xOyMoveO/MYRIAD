package com.myriad.game.duel;

import java.util.concurrent.atomic.AtomicLong;

/** All durations are authoritative server ticks. Pause is an overlay, never a phase restart. */
final class DuelSeries {
    private static final AtomicLong TOKENS = new AtomicLong();
    static long token() { return TOKENS.incrementAndGet(); }
    enum Phase { PICK, PREPARE, COUNTDOWN, FIGHT, BREAK }
    static final int FIGHT_TICKS = 90 * 20;
    static final int DRAW = -1, PENDING = -2, ABORT = -3;
    private final int[] wins = new int[2];
    private final int[] offline = { -1, -1 };
    private final boolean[] used = new boolean[2];
    private int resume;
    private boolean drawn;
    int bout = 1, round = 1, elapsed, duration;
    int result = PENDING, last = PENDING;
    int remaining = 600;
    String reason = "";
    boolean replay;
    Phase phase = Phase.PICK;
    long revision = token();

    boolean blue(int seat) { return seat == (bout - 1) % 2; }
    int wins(int seat) { return wins[seat]; }
    boolean away(int seat) { return offline[seat] >= 0; }
    boolean paused() { return away(0) || away(1) || resume > 0; }
    boolean fighting() { return !paused() && phase == Phase.FIGHT; }
    boolean ended() { return result != PENDING; }
    String display() { return resume > 0 ? "RESUME" : paused() ? "PAUSE" : phase.name(); }
    int ticks() { return resume > 0 ? resume : paused() ? Math.max(offline[0],offline[1]) : remaining; }

    static double radius(int elapsed) {
        return 24 - 18 * Math.clamp(elapsed - 1200, 0, 500) / 500.0;
    }

    void enter(Phase next, int ticks) {
        revision = token();
        phase = next;
        remaining = ticks;
    }

    void leave(int seat) {
        if (ended() || away(seat)) return;
        revision = token();
        resume = 0;
        offline[seat] = used[seat] ? 0 : 600;
        used[seat] = true;
    }

    boolean reconnect(int seat) {
        if (offline[seat] <= 0 || ended()) return false;
        revision = token();
        offline[seat] = -1;
        if (!away(1-seat)) resume = 60;
        return true;
    }

    /** An absent opponent cannot win on the first player's timeout until they themselves return. */
    int pauseTick() {
        if (resume > 0) {
            if (--resume == 0) revision = token();
        } else {
            for (int i = 0; i < 2; i++) if (offline[i] > 0) offline[i]--;
            if (offline[0] == 0 && offline[1] == 0) return ABORT;
            if (offline[0] == 0 && !away(1)) return 1;
            if (offline[1] == 0 && !away(0)) return 0;
        }
        return PENDING;
    }

    void prepare() {
        if (phase == Phase.BREAK) {
            bout++;
            replay = last == DRAW;
            if (!replay) round++;
        }
        elapsed = 0;
        enter(Phase.PREPARE, bout == 1 ? 900 : 500);
    }

    /** Evaluate only after both seats have finished their death-prevention hooks for this tick. */
    int judge(boolean firstDead, boolean secondDead, double firstHp, double secondHp) {
        if (firstDead && secondDead) return DRAW;
        if (firstDead || secondDead) return firstDead ? 1 : 0;
        if (elapsed < FIGHT_TICKS) return PENDING;
        return firstHp == secondHp ? DRAW : firstHp > secondHp ? 0 : 1;
    }

    void score(int winner) {
        last = winner;
        if (winner == DRAW) {
            if (drawn) finish(DRAW, "draw");
            drawn = true;
        } else if (++wins[winner] == 2) {
            finish(winner, "wins");
        }
        enter(Phase.BREAK, 60);
    }

    void finish(int winner, String cause) {
        result = winner;
        reason = cause;
    }
}
