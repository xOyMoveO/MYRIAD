package com.myriad.client.audio;

/** Clock and priority rules independent of the Minecraft sound engine. Times are monotonic milliseconds. */
final class AudioPolicy {
    enum Cue {
        SELECT(1, 2600), LOCK(2, 3100), MVP(3, 3800),
        KILL(4, 1800), LOSS(4, 1900), SHUTDOWN(5, 2000), DOUBLE(6, 1700), TRIPLE(7, 1800),
        QUADRA(8, 1800), PENTA(9, 2000), FIRST(6, 1800), WIPE(10, 2100), WIPED(10, 2100),
        OBJECTIVE(7, 2600), PUSH(8, 2100), TOWER(11, 2400), FALL(12, 2300), CRYSTAL(13, 2600),
        OPENING(14, 3200), COUNT(14, 950), START(14, 1600),
        VICTORY(15, 2800), DEFEAT(15, 2800), DRAW(15, 2800),
        DUEL(16, 2650), DUEL_COUNT(16, 950);

        final int priority;
        final int duration;

        Cue(int priority, int duration) {
            this.priority = priority;
            this.duration = duration;
        }

        boolean killNotice() {
            return switch (this) {
                case FIRST, KILL, LOSS, SHUTDOWN, DOUBLE, TRIPLE, QUADRA, PENTA, WIPE, WIPED -> true;
                default -> false;
            };
        }

        boolean duel() { return this == DUEL || this == DUEL_COUNT; }

        boolean hero() { return this == SELECT || this == LOCK || this == MVP; }
    }

    private final java.util.EnumMap<Cue, Long> repeatAfter = new java.util.EnumMap<>(Cue.class);
    private Cue active;
    private String current;
    private long expires;
    private long nextClick;
    private long nextHover;
    private long nextSelect;

    boolean hover(long now) {
        if (now < nextHover) return false;
        nextHover = now + 115;
        return true;
    }

    boolean click(long now) {
        if (now < nextClick) return false;
        nextHover = now + 130;
        nextClick = now + 75;
        return true;
    }

    /** No backlog. Suppressed messages are never replayed after a higher-priority alert. */
    boolean offer(Cue cue, String event, long raised, long now) {
        if (now - raised >= cue.duration || now < raised) return false;
        if (now < repeatAfter.getOrDefault(cue, Long.MIN_VALUE)) return false;
        if (cue == Cue.SELECT && now < nextSelect) return false;
        // KillFeed has already merged duplicates and applied the combat interval.
        // The voice's caption length must not silence a different credited kill.
        if (active != null && now < expires && !(cue.killNotice() && active.killNotice())
                && (active.priority > cue.priority || event.equals(current))) return false;
        if (cue == Cue.SELECT) nextSelect = now + 450;
        // Suppress repeated siege alarms even after an interruption. Never queue stale calls.
        if (cue == Cue.TOWER || cue == Cue.CRYSTAL)
            repeatAfter.put(cue, now + (cue == Cue.CRYSTAL ? 5000 : 7000));
        active = cue;
        current = event;
        expires = raised + cue.duration;
        return true;
    }

    Cue active(long now) { return now < expires ? active : null; }

    void clearVoice() {
        active = null;
        current = null;
        expires = nextSelect = 0;
    }

    static String count(int ticks) {
        return switch (ticks) {
            case 60 -> "three";
            case 40 -> "two";
            case 20 -> "one";
            default -> null;
        };
    }

    static Cue kill(int chain, boolean first, boolean shutdown, boolean wipe, boolean ally) {
        if (wipe) return ally ? Cue.WIPE : Cue.WIPED;
        if (first) return Cue.FIRST;
        return switch (chain) {
            case 2 -> Cue.DOUBLE;
            case 3 -> Cue.TRIPLE;
            case 4 -> Cue.QUADRA;
            case 5 -> Cue.PENTA;
            default -> shutdown ? Cue.SHUTDOWN : ally ? Cue.KILL : Cue.LOSS;
        };
    }

    void reset() {
        clearVoice();
        repeatAfter.clear();
        nextClick = nextHover = 0;
    }

    static float gain(int percent) { return Math.clamp(percent, 0, 100) / 100.0f; }

    /** Bound resource-pack strings before shaping; never bisect a supplementary character. */
    static String caption(String text) {
        int limit = 144;
        if (text.codePointCount(0, text.length()) <= limit) return text;
        return text.substring(0, text.offsetByCodePoints(0, limit - 1)) + "…";
    }
}
