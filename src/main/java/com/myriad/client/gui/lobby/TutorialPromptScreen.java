package com.myriad.client.gui.lobby;

import com.myriad.Myriad;
import com.myriad.MyriadClient;
import com.myriad.client.TutorialClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Floating onboarding prompt shown when MYRIAD is enabled for a new player.
 * Lets each player choose to view the illustrated tutorial or skip it (persisting
 * their non-new status locally on the host server).
 */
public final class TutorialPromptScreen extends Screen {
    private static final Identifier BANNER =
            Identifier.fromNamespaceAndPath(Myriad.MODID, "textures/gui/tutorial/welcome.png");

    private final boolean isNewPlayer;
    private final long openedAtMs = MenuMotion.nowMs();
    private int left, top, panelW, panelH;

    public TutorialPromptScreen(boolean isNewPlayer) {
        super(Component.translatable("tutorial.myriad.prompt.title"));
        this.isNewPlayer = isNewPlayer;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        panelW = Math.min(392, Math.max(284, width - 28));
        panelH = Math.min(266, Math.max(216, height - 20));
        left = (width - panelW) / 2;
        top = (height - panelH) / 2;

        int footerY = top + panelH - 30;
        int gap = 10;
        int btnW = (panelW - 28 - gap) / 2;
        addRenderableWidget(LobbyTheme.button(
                left + 14, footerY, btnW, 20,
                Component.translatable("tutorial.myriad.prompt.skip"),
                b -> {
                    TutorialClient.sendSkip();
                    onClose();
                }));
        addRenderableWidget(LobbyTheme.primaryButton(
                left + 14 + btnW + gap, footerY, btnW, 20,
                Component.translatable("tutorial.myriad.prompt.start"),
                b -> Minecraft.getInstance().setScreenAndShow(new TutorialScreen(null, isNewPlayer))));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        LobbyTheme.beginFloating(g, openedAtMs, width, height);
        LobbyTheme.panel(g, false, left, top, panelW, panelH);

        Component badge = Component.translatable(
                isNewPlayer ? "tutorial.myriad.badge.new" : "tutorial.myriad.badge.guide");
        LobbyTheme.header(g, font, left, top, panelW, title, badge,
                isNewPlayer ? LobbyTheme.JADE : LobbyTheme.GOLD);

        int innerX = left + 14;
        int innerW = panelW - 28;
        int bannerMaxH = Math.max(82, panelH - 126);
        int imgH = Math.min(bannerMaxH, innerW * 9 / 16);
        int imgW = Math.min(innerW, imgH * 16 / 9);
        int imgX = left + (panelW - imgW) / 2;
        int imgY = top + 30;

        g.fill(imgX - 1, imgY - 1, imgX + imgW + 1, imgY + imgH + 1, 0xCC9A7B4F);
        g.blit(BANNER, imgX, imgY, imgX + imgW, imgY + imgH, 0f, 1f, 0f, 1f);

        // Full-width highlight ribbon cleanly below banner (never overflows image frame)
        int ribbonY = imgY + imgH + 4;
        g.fill(innerX, ribbonY, innerX + innerW, ribbonY + 13, 0xCC0A181F);
        g.fill(innerX, ribbonY, innerX + innerW, ribbonY + 1, 0x60C4A068);
        g.fill(innerX, ribbonY + 12, innerX + innerW, ribbonY + 13, 0x50425B60);
        String highlights = font.plainSubstrByWidth(
                Component.translatable("tutorial.myriad.prompt.highlights").getString(), innerW - 8);
        g.centeredText(font, highlights, left + panelW / 2, ribbonY + 3, LobbyTheme.GOLD);

        // Concise welcome body & host-local skip note
        int textY = ribbonY + 17;
        int maxTextY = top + panelH - 36;
        String lobbyKey = TutorialScreen.keyLabel(MyriadClient.KEY_LOBBY, "H");
        Component body = Component.translatable("tutorial.myriad.prompt.body", lobbyKey);
        for (var line : font.split(body, innerW)) {
            if (textY + 10 > maxTextY) {
                break;
            }
            g.text(font, line, innerX, textY, LobbyTheme.TEXT);
            textY += 10;
        }
        textY += 2;
        if (textY + 10 <= maxTextY) {
            Component note = Component.translatable("tutorial.myriad.prompt.skip_note");
            for (var line : font.split(note, innerW)) {
                if (textY + 10 > maxTextY) {
                    break;
                }
                g.text(font, line, innerX, textY, LobbyTheme.MUTED);
                textY += 10;
            }
        }

        LobbyTheme.divider(g, left + 10, top + panelH - 35, panelW - 20);
        super.extractRenderState(g, mx, my, partial);
        LobbyTheme.endFloating(g);
    }
}
