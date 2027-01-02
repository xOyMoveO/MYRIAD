package com.myriad.game.realm;

/** Room-level Realmfall world/variant selector shared by lobby room state, UI, and live session setup. */
public enum RealmWorldChoice {
    RANDOM("", null, "realmfallOnRandom", "realmfallWorldRandom", "realmfall.sky.live_locked"),
    SKY_NORMAL("sky_normal", Boolean.FALSE, "realmfallOnSkyNormal", "realmfallWorldSkyNormal",
            "realmfall.sky.live_locked_sky_normal"),
    SKY_STRONG("sky_strong", Boolean.TRUE, "realmfallOnSkyStrong", "realmfallWorldSkyStrong",
            "realmfall.sky.live_locked_sky_strong");

    private final String wireId;
    private final Boolean fixedStrong;
    private final String buttonKey;
    private final String settingKey;
    private final String lockMessageKey;

    RealmWorldChoice(String wireId, Boolean fixedStrong, String buttonKey, String settingKey, String lockMessageKey) {
        this.wireId = wireId;
        this.fixedStrong = fixedStrong;
        this.buttonKey = buttonKey;
        this.settingKey = settingKey;
        this.lockMessageKey = lockMessageKey;
    }

    public String wireId() { return wireId; }
    public Boolean fixedStrong() { return fixedStrong; }
    public String buttonKey() { return buttonKey; }
    public String buttonHintKey() { return buttonKey + "Hint"; }
    public String settingKey() { return settingKey; }
    public String lockMessageKey() { return lockMessageKey; }

    /** Strict parser for room protocol validation; returns null on unknown or legacy wire values. */
    public static RealmWorldChoice parse(String wire) {
        if (wire == null) return null;
        for (var choice : values()) {
            if (choice.wireId.equals(wire)) return choice;
        }
        return null;
    }

    /** Permissive parser for UI / session startup; falls back to RANDOM when absent or unrecognized. */
    public static RealmWorldChoice fromWireOrRandom(String wire) {
        var parsed = parse(wire);
        return parsed != null ? parsed : RANDOM;
    }
}
