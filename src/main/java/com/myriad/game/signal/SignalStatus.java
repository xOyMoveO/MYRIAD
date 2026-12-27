package com.myriad.game.signal;

import com.myriad.character.FirstGroupSkills;
import com.myriad.network.payload.TeamStatusPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;

/** A request can name an intention or a fact, never supply a cooldown or resource value. */
public enum SignalStatus {
    READY, COOLDOWN, LOW_MANA, RECALL, AVAILABLE;

    public static boolean shortOfMana(String role, Map<String, Integer> ranks, float mana) {
        for (var skill : FirstGroupSkills.candidates(role)) {
            int rank = ranks.getOrDefault(skill.getId(), 0);
            if (skill.slot() >= 0 && (rank > 0 || skill.baseAvailable())
                    && skill.manaCost(Math.max(1, rank)) > mana) return true;
        }
        return false;
    }

    /** Negative means the requested category is no longer true. */
    public int sample(ServerPlayer player) {
        if (this == RECALL || this == AVAILABLE) return 0;
        if (!player.isAlive() || player.isSpectator()) return -1;
        var data = PlayerDataProvider.get(player);
        if (this == LOW_MANA)
            return shortOfMana(data.getCharacterId(), data.getSkillLevels(), data.getMana()) ? 0 : -1;
        var ult = TeamStatusPayload.sampleUltimate(player, data, data.getCharacterId());
        return switch (ult.state()) {
            case COOLDOWN -> this == COOLDOWN ? ult.cooldownTicks() : -1;
            case READY -> this == READY ? 0 : -1;
            default -> -1;
        };
    }
}
