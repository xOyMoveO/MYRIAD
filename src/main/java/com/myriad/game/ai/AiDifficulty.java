package com.myriad.game.ai;

/** Three reaction/decision difficulty tiers for AI seats (independent of stat assist). */
public enum AiDifficulty {
    EASY("easy"),
    NORMAL("normal"),
    HARD("hard");

    public static final AiDifficulty DEFAULT = NORMAL;

    private final String id;

    AiDifficulty(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static AiDifficulty byId(String id) {
        if (id == null) return null;
        for (AiDifficulty difficulty : values()) {
            if (difficulty.id.equalsIgnoreCase(id)) return difficulty;
        }
        return null;
    }
}
