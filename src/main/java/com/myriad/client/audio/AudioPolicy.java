package com.myriad.client.audio;

/** Clock and priority rules independent of the Minecraft sound engine. Times are monotonic milliseconds. */
final class AudioPolicy {
    enum Cue {
        SELECT(1, 2600), LOCK(2, 3100), MVP(3, 3800),
        KILL(4, 2300), DOUBLE(5, 2400), TRIPLE(6, 2400), QUADRA(7, 2500), PENTA(8, 2700),
        FIRST(9, 2600), TOWER(10, 2900), FALL(11, 2900), CRYSTAL(12, 3300),
        START(13, 2400), VICTORY(14, 3000), DEFEAT(14, 3000), DRAW(14, 3000);

        final int priority;
        final int duration;

        Cue(int priority, int duration) {
            this.priority = priority;
            this.duration = duration;
        }

        boolean killNotice() {
            return switch (this) {
                case FIRST, KILL, DOUBLE, TRIPLE, QUADRA, PENTA -> true;
                default -> false;
            };
        }

        boolean hero() { return this == SELECT || this == LOCK || this == MVP; }
    }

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
        if (cue == Cue.SELECT && now < nextSelect) return false;
        if (active != null && now < expires && (active.priority > cue.priority || event.equals(current))) return false;
        if (cue == Cue.SELECT) nextSelect = now + 450;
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

    static Cue kill(int chain, boolean first) {
        return switch (chain) {
            case 2 -> Cue.DOUBLE;
            case 3 -> Cue.TRIPLE;
            case 4 -> Cue.QUADRA;
            case 5 -> Cue.PENTA;
            default -> first ? Cue.FIRST : Cue.KILL;
        };
    }

    void reset() {
        clearVoice();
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
