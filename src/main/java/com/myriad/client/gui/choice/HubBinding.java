package com.myriad.client.gui.choice;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.platform.KeyInput;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.HubShortcut;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

/** The first tap never constructs a screen. Only the single-tap timeout opens one. */
public final class HubBinding {
    private static final HubShortcut pair = new HubShortcut();
    private static final BuildApplication application = new BuildApplication();
    private static net.minecraft.client.player.LocalPlayer player;
    private static String role;

    private HubBinding() {}

    public static void press(Minecraft mc) {
        var data = ClientDataHolder.currentPlayerSnapshot(mc);
        if (!Option.HUB_DOUBLE_APPLY.on() || !BuildPanel.available(data)) {
            mc.setScreenAndShow(FirstGroupScreen.openSmart());
            return;
        }
        HubOrder.observe(data);
        player = mc.player;
        role = data.characterId();
        pair.arm(Util.getMillis());
    }

    // Includes mouse remaps. Let vanilla release the first key, but swallow repeat events.
    public static boolean intercept(KeyInput input) {
        if ((!pair.armed() && !applying()) || !input.matches(MyriadClient.KEY_INFO)) return false;
        if (input.getAction() == InputConstants.RELEASE) {
            pair.release();
            return false;
        }
        var mc = Minecraft.getInstance();
        if (!valid(mc)) { clear(); return false; }
        if (input.getAction() != InputConstants.PRESS || applying()) return true;
        if (!pair.press(Util.getMillis())) {
            mc.setScreenAndShow(FirstGroupScreen.openSmart());
            return true;
        }
        if (FirstGroupScreen.progressGate().pending()) {
            player = null;
            mc.player.sendSystemMessage(Component.translatable("screen.myriad.g1.wait_server"));
        } else {
            application.start(ClientDataHolder.currentPlayerSnapshot(mc));
            feedback(mc);
        }
        return true;
    }

    private static boolean valid(Minecraft mc) {
        return mc.player != null && mc.player == player && mc.player.isAlive() && mc.isWindowActive()
                && role.equals(ClientDataHolder.characterId()) && mc.gui.screen() == null && mc.gui.overlay() == null && Option.HUB_DOUBLE_APPLY.on()
                && BuildPanel.available(ClientDataHolder.currentPlayerSnapshot(mc));
    }

    public static void tick(Minecraft mc) {
        HubOrder.checkDeadline();
        if (player == null) return;
        if (!valid(mc)) { clear(); return; }
        if (pair.expired(Util.getMillis())) {
            clear();
            mc.setScreenAndShow(FirstGroupScreen.openSmart());
        } else if (!pair.armed()) {
            application.tick();
            feedback(mc);
        }
    }

    private static void feedback(Minecraft mc) {
        if (applying()) return;
        if (application.visible()) {
            mc.player.sendSystemMessage(application.amount().copy().append(" · ").append(application.status()));
            application.dismiss();
        }
        player = null;
    }

    static boolean applying() { return application.running(); }

    static void receipt(long sequence, boolean ok, long paid, Component notice) {
        application.receipt(sequence, ok, paid, notice);
    }

    static void clear() {
        player = null;
        pair.cancel();
        application.leave();
    }
}
