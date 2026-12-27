package com.myriad.client.gui;

import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.lobby.TeamManageScreen;
import com.myriad.game.GameRules;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

public final class SettingsScreen extends Screen {
    private Map<String, Integer> settings;
    private List<FormattedCharSequence> ruleLines = List.of();
    private int panelLeft, panelTop, panelW, panelH, contentX, contentW, ruleY, durationY, infoBottom;

    public SettingsScreen() {
        super(Component.translatable("screen.myriad.settings.title"));
    }

    public static void receiveSettings(Map<String, Integer> settings) {
        if (Minecraft.getInstance().gui.screen() instanceof SettingsScreen screen) {
            screen.settings = settings;
            screen.layout();
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        layout();
        Packets.sendToServer(new NetworkSetup.RequestGameSettingsPayload());
    }

    private void layout() {
        clearWidgets();
        panelW = Math.max(180, Math.min(368, width - 24));
        contentW = panelW - 28;
        Integer duration = settings == null ? null : settings.get("matchDuration");
        Component rule = settings == null ? Component.translatable("lobby.myriad.sync")
                : Component.translatable(duration == null ? "screen.myriad.settings.crystal_rule" : "screen.myriad.settings.timed_rule");
        ruleLines = font.split(rule, Math.max(24, contentW - 14));
        int infoH = 12 + ruleLines.size() * (font.lineHeight + 2) + (duration != null ? 26 : 4);
        panelH = Math.min(height - 20, 34 + infoH + 10 + 48 + 26);
        panelLeft = (width - panelW) / 2;
        panelTop = (height - panelH) / 2;
        contentX = panelLeft + 14;
        ruleY = panelTop + 38;
        durationY = ruleY + ruleLines.size() * (font.lineHeight + 2) + 5;
        infoBottom = panelTop + 32 + infoH;

        if (duration != null) {
            boolean editable = settings.getOrDefault("editable", 0) != 0;
            int resetW = Math.max(40, font.width(Component.translatable("controls.reset")) + 12);
            int controlsX = contentX + contentW - 7 - resetW - 52;
            durationButton(controlsX, durationY, 23, Component.literal("−"), duration - 60, editable && duration > 60);
            durationButton(controlsX + 26, durationY, 23, Component.literal("+"), duration + 60, editable && duration < 7200);
            durationButton(controlsX + 52, durationY, resetW, Component.translatable("controls.reset"),
                    GameRules.DEFAULT_MATCH_DURATION_SECONDS, editable && duration != GameRules.DEFAULT_MATCH_DURATION_SECONDS);
        }
        int btnY = infoBottom + 10;
        addRenderableWidget(LobbyTheme.button(contentX, btnY, contentW, 20,
                Component.translatable("screen.myriad.map_editor.open"),
                b -> Packets.sendToServer(new NetworkSetup.RequestMapFacilityEditorPayload())));
        addRenderableWidget(LobbyTheme.primaryButton(contentX, btnY + 24, contentW, 20,
                Component.translatable("lobby.myriad.arena.title"),
                b -> Minecraft.getInstance().setScreenAndShow(new TeamManageScreen())));
    }

    private void durationButton(int x, int y, int w, Component label, int seconds, boolean enabled) {
        var button = addRenderableWidget(LobbyTheme.button(x, y, w, 18, label,
                b -> Packets.sendToServer(new NetworkSetup.UpdateSettingPayload("matchDuration", seconds))));
        button.active = enabled;
    }

    private final long openedAtMs = MenuMotion.nowMs();

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelLeft, panelTop, panelW, panelH);
        Component badge = settings == null ? Component.translatable("lobby.myriad.sync") : null;
        LobbyTheme.header(gui, font, panelLeft, panelTop, panelW, title, badge, LobbyTheme.JADE);
        LobbyTheme.subpanel(gui, contentX, panelTop + 32, contentW, Math.max(20, infoBottom - (panelTop + 32)), false);
        LobbyTheme.divider(gui, panelLeft + 10, infoBottom + 4, panelW - 20);

        int y = ruleY;
        for (var line : ruleLines) {
            gui.text(font, line, contentX + 7, y, LobbyTheme.TEXT);
            y += font.lineHeight + 2;
        }
        if (settings != null && settings.containsKey("matchDuration")) {
            gui.text(font, Component.translatable("screen.myriad.settings.duration", settings.get("matchDuration")),
                    contentX + 7, durationY + 5, LobbyTheme.GOLD);
        }
        super.extractRenderState(gui, mouseX, mouseY, partialTick);
        gui.centeredText(font, Component.translatable("screen.myriad.settings.hint"),
                panelLeft + panelW / 2, panelTop + panelH - 16, LobbyTheme.MUTED);
        LobbyTheme.endFloating(gui);
    }
}
