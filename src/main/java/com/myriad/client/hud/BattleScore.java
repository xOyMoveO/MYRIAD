package com.myriad.client.hud;

import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.network.payload.MatchTabPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/** Only the timed mode is decided by points. Crystal maps show public hero kills instead. */
public record BattleScore(boolean timed, long seconds, int guardian, int destruction) {
    public static BattleScore crystal(MatchTabPayload tab) {
        if (tab == null || tab.elapsedTicks() < 0) return null;
        int left = 0, right = 0;
        for (var seat : tab.players()) {
            if (seat.faction() == 1) left += seat.kills();
            if (seat.faction() == 2) right += seat.kills();
        }
        return new BattleScore(false, tab.elapsedTicks() / 20, left, right);
    }

    public static BattleScore timed(int remaining, int guardian, int destruction) {
        return new BattleScore(true, Math.ceilDiv(remaining, 20), guardian, destruction);
    }

    public Component title(String faction) {
        return Component.translatable(timed ? "hud.myriad.score.timed" : "hud.myriad.score.crystal", faction)
                .withStyle(ChatFormatting.BOLD);
    }

    public Component line() {
        var time = Component.literal(MatchTabOverlay.formatTime(seconds * 20)).withStyle(ChatFormatting.GOLD);
        var left = Component.literal(Integer.toString(guardian)).withStyle(ChatFormatting.AQUA);
        var right = Component.literal(Integer.toString(destruction)).withStyle(ChatFormatting.RED);
        return Component.translatable(timed ? "hud.myriad.score.points" : "hud.myriad.score.kills", time, left, right);
    }
}
