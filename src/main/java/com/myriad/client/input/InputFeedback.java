package com.myriad.client.input;

import com.myriad.combat.InputFailure;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.hud.CombatHudLayout;
import com.myriad.client.hud.HudLayoutConfig;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

public final class InputFeedback {
    private static LocalPlayer owner;
    private static InputFailure.Window window;
    private static Component reminder;
    private static int reminderUntil;
    private InputFeedback() {}

    private static boolean allow(InputFailure reason) {
        var player = Minecraft.getInstance().player;
        if (player == null) return false;
        if (player != owner) {
            owner = player;
            window = new InputFailure.Window();
        }
        return window.allow(reason, player.tickCount);
    }

    public static void show(InputFailure reason) {
        var player = Minecraft.getInstance().player;
        // Both local and network action bars enter the same ALLOW_GAME listener.
        if (player != null) player.sendOverlayMessage(reason.text());
    }

    public static boolean allowMessage(Component message, boolean overlay) {
        if (!overlay || !(message.getContents() instanceof TranslatableContents text)) return true;
        // Vanilla positions its action bar on top of the classic hero resource row.
        var player = Minecraft.getInstance().player;
        if (text.getKey().startsWith("message.myriad.reminder.") && player != null
                && ClientDataHolder.modEnabled() && HudLayoutConfig.state(HudLayoutConfig.Element.COMBAT).visible()) {
            reminder = message;
            reminderUntil = player.tickCount + 60;
            return false;
        }
        var reason = InputFailure.forKey(text.getKey());
        return reason == null || allow(reason);
    }

    public static void drawReminder(GuiGraphicsExtractor gui, Font font, CombatHudLayout.Layout panel) {
        if (reminder == null) return;
        var player = Minecraft.getInstance().player;
        if (player == null || player.tickCount >= reminderUntil || player.tickCount < reminderUntil - 60
                || ClientDataHolder.phase() != com.myriad.game.GameManager.Phase.PLAYING) {
            reminder = null;
            return;
        }
        if (Minecraft.getInstance().gui.screen() != null) return;
        int width = font.width(reminder);
        float scale = Math.min(1F, (gui.guiWidth() - 16F) / Math.max(1, width));
        int y = gui.guiHeight() - 68;
        if (panel != null) {
            var b = panel.bounds();
            y = b.y() >= gui.guiHeight() / 2 + 32 ? b.y() - 15
                    : Math.min(gui.guiHeight() - 15, Math.max(gui.guiHeight() / 2 + 24, b.bottom() + 4));
        }
        gui.pose().pushMatrix().translate(gui.guiWidth() / 2F, y).scale(scale);
        gui.fill(-width / 2 - 3, -2, width / 2 + 3, font.lineHeight + 1, 0xBB08131B);
        gui.centeredText(font, reminder, 0, 0, 0xFFFFE8B2);
        gui.pose().popMatrix();
    }

    public static void clear() { owner = null; window = null; reminder = null; }
}
