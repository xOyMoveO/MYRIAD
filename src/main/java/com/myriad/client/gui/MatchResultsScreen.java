package com.myriad.client.gui;

import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.LobbyClient;
import com.myriad.game.Faction;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** A read-only result sheet; only the team rows scroll. */
public final class MatchResultsScreen extends Screen {
    private record Row(List<FormattedCharSequence> heading, List<FormattedCharSequence> detail,
            int textColor, int background) {
        int height(int lineStep) { return 7 + (heading.size() + detail.size()) * lineStep; }
    }

    private final MatchResultsPayload results;
    private List<Row> rows = List.of();
    private List<FormattedCharSequence> summary = List.of();
    private int panelX, panelY, outerW, panelH;
    private final long openedAtMs = MenuMotion.nowMs();
    private int left, panelWidth, top, bottom, lineStep, scroll, maximum;

    public MatchResultsScreen(MatchResultsPayload results) {
        super(Component.translatable("screen.myriad.match_results.title"));
        this.results = results;
    }

    @Override protected void init() {
        outerW = Math.max(200, Math.min(548, width - 24));
        panelH = Math.max(160, Math.min(316, height - 24));
        panelX = (width - outerW) / 2;
        panelY = (height - panelH) / 2;
        panelWidth = Math.max(20, outerW - 20);
        left = panelX + 10;
        int wrap = Math.max(1, panelWidth - 22);
        lineStep = font.lineHeight + 3;
        int minutes = results.durationSeconds() / 60;
        int seconds = results.durationSeconds() % 60;
        var winner = Faction.byId(results.winner());
        Component summaryText = winner == null ? Component.translatable("screen.myriad.match_results.draw", minutes, seconds)
                : Component.translatable("screen.myriad.match_results.summary", winner.displayName(), minutes, seconds);
        if (results.hasAi() && results.aiSummary() != null && !results.aiSummary().isBlank()) {
            summaryText = summaryText.copy().append(" · ").append(results.aiSummary());
        }
        summary = font.split(summaryText, panelWidth - 4);
        top = panelY + 30 + summary.size() * lineStep + 4;
        bottom = Math.max(top + 16, panelY + panelH - 35);

        rows = wrapRows(results.entries(), font, wrap);
        int contentHeight = 6 + rows.stream().mapToInt(row -> row.height(lineStep)).sum();
        maximum = Math.max(0, contentHeight - Math.max(1, bottom - top - 6));
        scroll = Math.clamp(scroll, 0, maximum);

        int w = Math.min(112, (panelWidth - 8) / 2);
        int btnY = panelY + panelH - 27;
        addRenderableWidget(LobbyTheme.button(width / 2 - w - 3, btnY, w, 19,
                Component.translatable("lobby.myriad.results.lobby"), b -> LobbyClient.openLobby()));
        addRenderableWidget(LobbyTheme.primaryButton(width / 2 + 3, btnY, w, 19,
                Component.translatable(results.soloRematchAvailable() ? "lobby.myriad.results.solo_rematch" : "lobby.myriad.results.requeue"),
                b -> {
                    if (results.soloRematchAvailable()) {
                        LobbyClient.sendAiAction("solo_rematch", 0L, "", "");
                        LobbyClient.openLobby();
                    } else if (results.hasAi()) {
                        Minecraft.getInstance().setScreenAndShow(new com.myriad.client.gui.lobby.AiLobbyScreen(null));
                    } else {
                        LobbyClient.send("requeue", "");
                        LobbyClient.openLobby();
                    }
                }));
    }

    private static List<Row> wrapRows(List<MatchResultEntry> entries, Font font, int wrap) {
        var rows = new ArrayList<Row>();
        String currentFaction = null;
        for (var entry : entries.stream()
                .sorted(Comparator.comparing(MatchResultEntry::faction).thenComparing(MatchResultEntry::name)).toList()) {
            if (!entry.faction().equals(currentFaction)) {
                currentFaction = entry.faction();
                var team = Faction.byId(currentFaction);
                var teamName = team == null ? Component.literal("—") : team.displayName();
                rows.add(new Row(font.split(teamName, wrap), List.of(),
                        team == null ? 0xFFAAAAAA : team.argb(), 0xCC152536));
            }
            Component identity;
            if (entry.ai()) {
                // Avoid duplicating hero name since AI display name is already "[AI] <Hero>".
                String tag = entry.aiTag() == null || entry.aiTag().isBlank() ? "" : " · " + entry.aiTag();
                identity = Component.literal(entry.name() + tag)
                        .append(Component.translatable("screen.myriad.match_results.identity",
                                entry.level(), entry.kills(), entry.deaths(), entry.assists(), entry.gold()));
            } else {
                Component role = entry.character().isBlank() ? Component.literal("-")
                        : Component.translatable("character.myriad." + entry.character());
                identity = Component.literal(entry.name()).append(" · ").append(role)
                        .append(Component.translatable("screen.myriad.match_results.identity",
                                entry.level(), entry.kills(), entry.deaths(), entry.assists(), entry.gold()));
            }
            Component combat = Component.translatable("screen.myriad.match_results.combat",
                    entry.heroDamage(), entry.damageTaken(), entry.healingReceived());
            rows.add(new Row(font.split(identity, wrap), font.split(combat, wrap), 0xFFF2F4F7, 0xA8121B27));
        }
        return rows;
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() { Minecraft.getInstance().setScreenAndShow(null); }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0 || maximum == 0) return super.mouseScrolled(x, y, dx, dy);
        scroll = Math.clamp(scroll - (int) Math.round(dy * 28), 0, maximum);
        return true;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN) {
            int page = Math.max(1, bottom - top - lineStep);
            scroll = Math.clamp(scroll + (event.key() == InputConstants.KEY_PAGEUP ? -page : page), 0, maximum);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mouseX, int mouseY, float partialTick) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, panelX, panelY, outerW, panelH);
        LobbyTheme.header(gui, font, panelX, panelY, outerW, title, null, LobbyTheme.GOLD);
        var player=Minecraft.getInstance().player;
        if (player!=null && outerW>font.width(title)+60 && results.entries().stream().anyMatch(e ->
                e.character().equals("cendu") && e.faction().equals(results.winner())
                && e.name().equals(player.getGameProfile().name())))
            CenduEmblem.draw(gui,panelX+outerW-21,panelY+14,17,true);
        if (player!=null && outerW>font.width(title)+60 && results.entries().stream().anyMatch(e ->
                e.character().equals("sulan") && e.faction().equals(results.winner())
                && e.name().equals(player.getGameProfile().name())))
            SulanEmblem.draw(gui,panelX+outerW-21,panelY+14,17,true);
        int y = panelY + 30;
        for (var line : summary) {
            gui.centeredText(font, line, width / 2, y, LobbyTheme.TEXT);
            y += lineStep;
        }
        LobbyTheme.subpanel(gui, left, top, panelWidth, bottom - top, false);
        gui.enableScissor(left + 3, top + 3, left + panelWidth - 7, bottom - 3);
        y = top + 4 - scroll;
        for (Row row : rows) {
            int rowHeight = row.height(lineStep);
            if (y >= bottom) break;
            if (y + rowHeight > top) {
                gui.fill(left + 4, y, left + panelWidth - 8, y + rowHeight - 2, row.background());
                int lineY = y + 4;
                for (var line : row.heading()) {
                    gui.text(font, line, left + 9, lineY, row.textColor());
                    lineY += lineStep;
                }
                for (var line : row.detail()) {
                    gui.text(font, line, left + 9, lineY, LobbyTheme.MUTED);
                    lineY += lineStep;
                }
            }
            y += rowHeight;
        }
        gui.disableScissor();
        LobbyTheme.scrollbar(gui, left + panelWidth - 5, top + 4, bottom - top - 8, scroll, maximum,
                Math.max(1, bottom - top - 6));
        LobbyTheme.divider(gui, panelX + 10, panelY + panelH - 31, outerW - 20);
        super.extractRenderState(gui, mouseX, mouseY, partialTick);
        LobbyTheme.endFloating(gui);
    }
}
