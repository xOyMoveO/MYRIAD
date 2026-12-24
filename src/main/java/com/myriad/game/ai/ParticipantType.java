package com.myriad.game.ai;

/** Distinguishes a connected human seat from a server-managed clientless AI seat. */
public enum ParticipantType {
    HUMAN("human"),
    AI("ai");

    private final String id;

    ParticipantType(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static ParticipantType byId(String id) {
        if (id == null) return null;
        for (ParticipantType type : values()) {
            if (type.id.equalsIgnoreCase(id)) return type;
        }
        return null;
    }
}
