package com.myriad.game.ai;

import com.myriad.game.Faction;
import java.util.Objects;
import java.util.UUID;

/**
 * Authoritative per-match seat entry decoupling match participation from vanilla PlayerList login state.
 */
public record MatchSeat(
        UUID matchId,
        int seatIndex,
        ParticipantType type,
        UUID playerId,
        String profileName,
        String displayName,
        Faction faction,
        String lockedCharacterId,
        AiDifficulty difficulty,
        AiStatAssist statAssist) {

    public MatchSeat {
        Objects.requireNonNull(matchId, "matchId");
        if (seatIndex < 0) throw new IllegalArgumentException("Negative seatIndex: " + seatIndex);
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(playerId, "playerId");
        profileName = profileName == null ? "" : profileName;
        displayName = displayName == null || displayName.isBlank() ? profileName : displayName;
        Objects.requireNonNull(faction, "faction");
        lockedCharacterId = lockedCharacterId == null ? "" : lockedCharacterId;
        if (type == ParticipantType.HUMAN) {
            difficulty = null;
            if (statAssist != null && !statAssist.isDefault()) {
                throw new IllegalArgumentException("Human seat cannot have non-default AI stat assist: " + statAssist);
            }
            statAssist = AiStatAssist.NONE;
        } else {
            difficulty = difficulty == null ? AiDifficulty.DEFAULT : difficulty;
            statAssist = statAssist == null ? AiStatAssist.NONE : statAssist;
        }
    }

    public boolean isAi() {
        return type == ParticipantType.AI;
    }

    public boolean isHuman() {
        return type == ParticipantType.HUMAN;
    }

    public MatchSeat withLockedCharacter(String characterId, String updatedDisplayName) {
        String nextChar = characterId == null ? "" : characterId;
        String nextDisplay = updatedDisplayName == null || updatedDisplayName.isBlank() ? displayName : updatedDisplayName;
        return new MatchSeat(matchId, seatIndex, type, playerId, profileName, nextDisplay,
                faction, nextChar, difficulty, statAssist);
    }

    /** Input specification for admitting one seat into a match prior to round ID generation. */
    public record Spec(
            ParticipantType type,
            UUID playerId,
            String displayName,
            Faction faction,
            AiDifficulty difficulty,
            AiStatAssist statAssist) {

        public static Spec human(UUID playerId, String name, Faction faction) {
            return new Spec(ParticipantType.HUMAN, playerId, name, faction, null, AiStatAssist.NONE);
        }

        public static Spec ai(Faction faction, AiDifficulty difficulty, AiStatAssist statAssist) {
            return new Spec(ParticipantType.AI, null, "", faction,
                    difficulty == null ? AiDifficulty.DEFAULT : difficulty,
                    statAssist == null ? AiStatAssist.NONE : statAssist);
        }

        public static Spec ai(UUID explicitId, String displayName, Faction faction,
                AiDifficulty difficulty, AiStatAssist statAssist) {
            return new Spec(ParticipantType.AI, explicitId, displayName == null ? "" : displayName, faction,
                    difficulty == null ? AiDifficulty.DEFAULT : difficulty,
                    statAssist == null ? AiStatAssist.NONE : statAssist);
        }
    }
}
