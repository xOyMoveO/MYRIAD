package com.myriad.client.gui.lobby;

import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A modal on top of the retained browsing screen. Countdown and confirmation come from the server. */
public final class MatchOfferScreen extends Screen {
    private final Screen parent;
    private final long offer;
    private final long opened = MenuMotion.nowMs();
    private int x, y, w;
    private AstralButton accept, decline;

    public MatchOfferScreen(Screen parent, long offer) {
        super(HeroArchiveScreen.label(offer == 0 ? "small" : "match"));
        if (parent instanceof com.myriad.client.gui.SkillKeyScreen keys) keys.suspendForOffer();
        this.parent = parent;
        this.offer = offer;
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return offer == 0; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
    @Override protected void init() {
        w = Math.min(width - 16, 310);
        x = (width - w) / 2;
        y = (height - 128) / 2;
        int bw = (w - 26) / 2;
        accept = addRenderableWidget(new AstralButton(x + 10, y + 94, bw, 23, HeroArchiveScreen.label(
                offer == 0 ? "stay" : "accept"), true, () -> {
            if (offer == 0) onClose();
            else if (LobbyClient.party().offer() == offer) LobbyClient.send("accept_match", "");
        }));
        decline = addRenderableWidget(new AstralButton(x + 16 + bw, y + 94, bw, 23,
                HeroArchiveScreen.label("decline"), false, () -> {
            if (offer == 0) LobbyClient.send("leave", "");
            else if (LobbyClient.party().offer() == offer) LobbyClient.send("decline_match", "");
        }));
    }
    @Override public void tick() {
        var s = LobbyClient.snapshot();
        var p = LobbyClient.party();
        if (s == null || s.position() == 0 || (offer == 0 ? s.voteSeconds() < 0 : p.offer() != offer || p.confirmed()))
            onClose();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        var s = LobbyClient.snapshot();
        var p = LobbyClient.party();
        if (s == null) return;
        boolean full = offer != 0;
        int n = full ? s.capacity() : s.count();
        accept.active = decline.active = full ? p.offer() == offer && !p.confirmed() : s.voteSeconds() >= 0;
        g.fill(0, 0, width, height, 0xB6050B18);
        Astral.panel(g, x, y, w, 128);
        Astral.label(g, Astral.heading(title), width / 2, y + 17, w - 12, 1.3f, Astral.GOLD);
        int seconds = full ? p.seconds() : s.voteSeconds();
        Component timer = full ? HeroArchiveScreen.label("matchCounts", p.accepted(), n, seconds)
                : Component.translatable("lobby.myriad.proposal", n / 2, n / 2, seconds);
        Astral.label(g, timer, width / 2, y + 36, w - 16, 1, Astral.WHITE);
        int pitch = Math.min(25, (w - 26) / Math.max(n, 1));
        float t = Astral.motion() ? MenuMotion.easeOutCubic((MenuMotion.nowMs() - opened) / 500f) : 1;
        for (int i = 0; i < n; i++) {
            int px = (width - n * pitch) / 2 + i * pitch + Math.round((1 - t) * (i < n / 2 ? -18 : 18));
            int color = i < n / 2 ? 0xFF59C7FF : 0xFFFF7268;
            g.fill(px + 1, y + 51, px + pitch - 1, y + 66, color);
            if (!full || i >= p.accepted()) g.fill(px + 2, y + 52, px + pitch - 2, y + 65, Astral.INK);
            else Astral.icon(g, "check", px + pitch / 2 - 6, y + 52, 12);
        }
        Astral.label(g, HeroArchiveScreen.label(full ? "timeout" : "smallHint"), width / 2, y + 80, w - 16, 1, Astral.MUTED);
        super.extractRenderState(g, mx, my, partial);
    }
}
