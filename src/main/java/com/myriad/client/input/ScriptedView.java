package com.myriad.client.input;

import com.myriad.client.duel.DuelClient;
import com.myriad.client.intro.Flyover;
import com.myriad.client.state.MatchScene;
import com.myriad.client.state.ZhoutianChannelView;
import net.minecraft.client.Minecraft;

/** Screen and stage own the lock. There is no extra timer to outlive a skipped shot. */
public final class ScriptedView {
    private ScriptedView() {}

    public static boolean anchored() {
        var player = Minecraft.getInstance().player;
        return player != null && player.isAlive() && (MatchScene.cinematic() || DuelClient.holdingHud());
    }

    public static boolean locked() {
        var mc = Minecraft.getInstance();
        return anchored() || (mc.player != null && mc.player.isAlive() && mc.gui.screen() instanceof Flyover);
    }

    public static boolean locksTurn() {
        return locked() || ZhoutianChannelView.isActive();
    }
}
