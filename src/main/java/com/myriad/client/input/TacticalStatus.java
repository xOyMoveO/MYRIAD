package com.myriad.client.input;

import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.input.TacticalMapGesture.Share;
import com.myriad.game.signal.SignalStatus;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Preview from the owner's HUD. Only the server may publish a status. */
public final class TacticalStatus {
    private TacticalStatus() {}

    public static List<Share> choices() {
        var mc = Minecraft.getInstance();
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        var result = new ArrayList<Share>(4);
        if (data != null && mc.player.isAlive() && !mc.player.isSpectator()) {
            var ranks = data.skillLevels();
            var ult = FirstGroupSkills.selected(data.characterId(), 6, ranks);
            int rank = ult == null ? 0 : ranks.getOrDefault(ult.getId(), 0);
            if (ult != null && (rank > 0 || ult.baseAvailable()) && ClientDataHolder.buffTicks(ult.getId() + "_recast") <= 0) {
                int ticks = ClientDataHolder.cooldownTicks(3);
                if (ticks > 0) result.add(new Share(SignalStatus.COOLDOWN, Math.ceilDiv(ticks, 20)));
                else if (data.mana() >= ult.manaCost(Math.max(1, rank))) result.add(new Share(SignalStatus.READY, 0));
            }
            if (SignalStatus.shortOfMana(data.characterId(), ranks, data.mana()))
                result.add(new Share(SignalStatus.LOW_MANA, 0));
        }
        result.add(new Share(SignalStatus.RECALL, 0));
        result.add(new Share(SignalStatus.AVAILABLE, 0));
        return result;
    }

    public static Component label(Share share) {
        return Component.translatable("signal.myriad.map.status." + share.status().name().toLowerCase(java.util.Locale.ROOT),
                share.seconds());
    }
}
