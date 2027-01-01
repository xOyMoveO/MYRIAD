package com.myriad.client.gui.lobby;

import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Administrative installation selector. Public match setup belongs to the room. */
public final class TeamManageScreen extends Screen {
    private String selected;
    private boolean duelAvailable;
    private int panelLeft, panelTop, panelW, panelH;
    private final long openedAtMs = MenuMotion.nowMs();

    public TeamManageScreen() {
        super(Component.translatable("lobby.myriad.arena.title"));
    }

    @Override protected void init() {
        Packets.sendToServer(new NetworkSetup.RequestTeamListPayload());
        layout();
    }

    public static void receiveTeamList(Map<String, Integer> teams, String arena, boolean available) {
        if (Minecraft.getInstance().gui.screen() instanceof TeamManageScreen screen) {
            screen.selected = arena;
            screen.duelAvailable = available;
            screen.layout();
        }
    }

    private void layout() {
        clearWidgets();
        panelW = Math.min(width - 24, 224);
        panelH = 128;
        panelLeft = (width - panelW) / 2;
        panelTop = (height - panelH) / 2;
        int w = panelW - 28;
        int x = panelLeft + 14;
        int y = panelTop + 34;
        for (String id : new String[]{"3v3", "5v5"}) {
            boolean isCurrent = id.equals(selected);
            Button button = addRenderableWidget(LobbyTheme.tabButton(x, y, w, 20,
                    id.equals("5v5")?RoomClient.t("5v5"):Component.translatable("arena.myriad." + id), isCurrent, b -> {
                        selected = null;
                        layout();
                        Packets.sendToServer(new NetworkSetup.SelectArenaPayload(id));
                    }));
            button.active=!isCurrent && selected!=null && duelAvailable && id.equals("3v3");
            y += 24;
        }
        addRenderableWidget(LobbyTheme.button(x, panelTop + panelH - 27, w, 19,
                Component.translatable("gui.done"), b -> onClose()));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int x, int y, float partial) {
        LobbyTheme.beginFloating(g, openedAtMs, width, height);
        LobbyTheme.panel(g, false, panelLeft, panelTop, panelW, panelH);
        Component badge = selected != null ? Component.translatable("arena.myriad." + selected) : null;
        LobbyTheme.header(g, font, panelLeft, panelTop, panelW, title, badge, LobbyTheme.JADE);
        LobbyTheme.divider(g, panelLeft + 10, panelTop + panelH - 32, panelW - 20);
        super.extractRenderState(g, x, y, partial);
        LobbyTheme.endFloating(g);
    }
}
