package com.myriad.client;

import com.myriad.client.gui.lobby.TutorialPromptScreen;
import com.myriad.client.gui.lobby.TutorialScreen;
import com.myriad.network.Packets;
import com.myriad.network.payload.TutorialActionPayload;
import com.myriad.network.payload.TutorialPromptPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;

/** Coordinates opening the onboarding prompt / illustrated tutorial cleanly outside chat and draft screens. */
@Environment(EnvType.CLIENT)
public final class TutorialClient {
    private static TutorialPromptPayload pending;
    private static int waitTicks;

    private TutorialClient() {}

    public static void receive(TutorialPromptPayload payload) {
        if (payload == null) {
            return;
        }
        if (payload.mode() == TutorialPromptPayload.MODE_PROMPT
                && Boolean.getBoolean("myriad.acceptance")
                && !Boolean.getBoolean("myriad.showHints")) {
            return;
        }
        pending = payload;
        waitTicks = 0;
    }

    public static void clear() {
        pending = null;
        waitTicks = 0;
    }

    public static void sendSkip() {
        Packets.sendToServer(new TutorialActionPayload(TutorialActionPayload.ACTION_SKIP));
    }

    public static void sendComplete() {
        Packets.sendToServer(new TutorialActionPayload(TutorialActionPayload.ACTION_COMPLETE));
    }

    public static void tick(Minecraft mc) {
        if (pending == null || mc == null) {
            return;
        }
        if (mc.player == null || mc.level == null) {
            return;
        }
        var screen = mc.gui.screen();
        if (screen instanceof ChatScreen) {
            return;
        }
        if (pending.mode() == TutorialPromptPayload.MODE_PROMPT) {
            if (!ClientDataHolder.modEnabled()) {
                if (++waitTicks > 40) {
                    clear();
                }
                return;
            }
            if (LobbyClient.drafting() || ClientDataHolder.pickActive()) {
                clear();
                return;
            }
            if (screen instanceof TutorialPromptScreen || screen instanceof TutorialScreen) {
                clear();
                return;
            }
            if (screen != null) {
                return;
            }
            TutorialPromptPayload request = pending;
            clear();
            mc.setScreenAndShow(new TutorialPromptScreen(request.isNewPlayer()));
            return;
        }

        TutorialPromptPayload request = pending;
        clear();
        mc.setScreenAndShow(new TutorialScreen(null, request.isNewPlayer()));
    }
}
