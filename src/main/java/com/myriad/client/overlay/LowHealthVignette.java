package com.myriad.client.overlay;

import com.myriad.client.ClientDataHolder;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.GameManager;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;

public final class LowHealthVignette {
    private static LocalPlayer owner;
    private static long lastFrame;
    private static double phase;

    private LowHealthVignette() {}

    public static void reset() {
        owner = null;
        lastFrame = 0;
        phase = 0;
    }

    public static double currentRatio() {
        var client = Minecraft.getInstance();
        var data = ClientDataHolder.currentPlayerSnapshot(client);
        if (data == null || !data.modEnabled() || !data.combatActive() || data.training()
                || ClientDataHolder.phase() != GameManager.Phase.PLAYING
                || !FirstGroupSkills.active(data.characterId()) || client.player.isSpectator()
                || !client.player.isAlive() || data.buffs().getOrDefault("hero_respawn", 0) > 0
                || !(data.maxHealth() > 0) || !(data.health() > 0 && data.health() < data.maxHealth() * .30F)) return -1;
        return data.health() / (double) data.maxHealth();
    }

    /** Heartbeat keeps its independent 30% threshold. Only the screen edge uses the classic 20%. */
    public static double visualRatio() {
        double ratio = currentRatio();
        return ratio < .20 ? ratio : -1;
    }

    public static void render(GuiGraphicsExtractor gui, DeltaTracker delta) {
        var client = Minecraft.getInstance();
        double ratio = visualRatio();
        if (ratio < 0 || client.gui.screen() != null || com.myriad.client.state.MatchScene.cinematic()) {
            reset();
            return;
        }
        long now = System.nanoTime();
        if (owner != client.player) {
            reset();
            owner = client.player;
            lastFrame = now;
        }
        double period = Math.clamp(1.0 + 7.5 * ratio, 1.0, 2.5);
        phase = (phase + (now - lastFrame) * 1E-9 / period) % 1.0;
        lastFrame = now;
        double amount = client.options.hideLightningFlash().get() || !com.myriad.client.gui.astral.Astral.motion() ? .55 : .5 - .5 * Math.cos(Math.TAU * phase);
        int alpha = (int) Math.round(122 * amount * com.myriad.client.state.ClientPreferences.Option.VIGNETTE.value() / 100.0);
        if (alpha == 0) return;
        int width = gui.guiWidth(), height = gui.guiHeight();
        int depth = Math.max(1, Math.min(width, height) / 5);
        int edge = alpha << 24 | 0x820919;
        int clear = 0x00820919;
        gui.fillGradient(0, 0, width, depth, edge, clear);
        gui.fillGradient(0, height - depth, width, height, clear, edge);
        gui.pose().pushMatrix();
        gui.pose().translate(width, 0);
        gui.pose().rotate((float) (Math.PI / 2));
        gui.fillGradient(0, 0, height, depth, edge, clear);
        gui.fillGradient(0, width - depth, height, width, clear, edge);
        gui.pose().popMatrix();
    }
}
