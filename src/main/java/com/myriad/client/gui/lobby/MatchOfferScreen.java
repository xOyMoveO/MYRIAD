package com.myriad.client.gui.lobby;

import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** A modal on top of the retained browsing screen. Countdown and confirmation come from the server. */
public final class MatchOfferScreen extends Screen {
    private final Screen parent;
    private final long offer;
    private final long opened = MenuMotion.nowMs();
    private int x, y, w, h, lastAccepted;
    private float scale;
    private List<FormattedCharSequence> hint;
    private AstralButton accept, decline;
    private final long[] litAt = new long[10];

    public MatchOfferScreen(Screen parent, long offer) {
        super(HeroArchiveScreen.label(offer == 0 ? "small" : "match"));
        if (parent instanceof com.myriad.client.gui.SkillKeyScreen keys) keys.suspendForOffer();
        this.parent = parent;
        this.offer = offer;
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return offer == 0; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    private int u(int pixels) { return Math.round(pixels * scale); }

    @Override protected void init() {
        scale = Math.clamp(Math.min(width / 600f, height / 350f), 1f, 2.5f);
        w = Math.min(width - 16, u(354));
        x = (width - w) / 2;
        hint = font.split(Astral.body(HeroArchiveScreen.label(offer == 0 ? "smallHint" : "timeout")),
                (int) ((w - u(24)) / scale));
        h = u(123 + hint.size() * 11);
        y = (height - h) / 2;
        int bw = (w - u(26)) / 2;
        int by = y + h - u(34);
        accept = addRenderableWidget(new AstralButton(x + u(10), by, bw, u(23),
                HeroArchiveScreen.label(offer == 0 ? "stay" : "accept"), true, () -> respond(true)));
        decline = addRenderableWidget(new AstralButton(x + u(16) + bw, by, bw, u(23),
                HeroArchiveScreen.label("decline"), false, () -> respond(false)));
        accept.active = decline.active = pending();
    }

    private boolean pending() {
        var s = LobbyClient.snapshot();
        if (s == null || s.position() <= 0 || s.participant()) return false;
        if (offer == 0) return s.voteSeconds() >= 0;
        var p = LobbyClient.party();
        return p.offer() == offer && !p.confirmed();
    }

    private void respond(boolean yes) {
        if (!pending()) return;
        if (offer != 0) LobbyClient.send(yes ? "accept_match" : "decline_match", "");
        else if (yes) onClose(); // The short roster only requires staying in the original queue.
        else LobbyClient.send("leave", "");
    }

    @Override public void tick() {
        if (!pending()) onClose();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        accept.active = decline.active = pending();
        if (!accept.active) return;
        var s = LobbyClient.snapshot();
        var p = LobbyClient.party();
        boolean full = offer != 0;
        int n = full ? s.capacity() : s.count();
        g.fill(0, 0, width, height, 0xB6050B18);
        Astral.panel(g, x, y, w, h);
        Astral.label(g, Astral.heading(title), width / 2, y + u(17), w - u(16), scale * 1.43f, Astral.GOLD);
        Component timer = full ? HeroArchiveScreen.label("matchCounts", p.accepted(), n, p.seconds())
                : Component.translatable("lobby.myriad.proposal", n / 2, n / 2, s.voteSeconds());
        Astral.label(g, Astral.body(timer), width / 2, y + u(36), w - u(20), scale * 1.07f, Astral.WHITE);
        seats(g, n, full ? p.accepted() : 0);
        g.pose().pushMatrix().translate(width / 2, y + u(82)).scale(scale, scale);
        for (int i = 0; i < hint.size(); i++) {
            var row = hint.get(i);
            g.text(font, row, -font.width(row) / 2, i * 11, Astral.MUTED, false);
        }
        g.pose().popMatrix();
        super.extractRenderState(g, mx, my, partial);
    }

    /** Coloured trails are ornamental. The server sends a count, not player identities or assigned teams. */
    private void seats(GuiGraphicsExtractor g, int count, int confirmed) {
        if (count < 1 || count > litAt.length) return;
        long now = MenuMotion.nowMs();
        boolean motion = Astral.enabled() && Astral.motion() && !Option.FLASH_LIMIT.on();
        float speed = Option.UI_SPEED.value() / 100f;
        float elapsed = motion ? (now - opened) * speed : 1_000f;
        int cx = width / 2, cy = y + u(62);
        int pitch = Math.min(u(27), (w - u(42)) / count);
        int half = Math.min(u(9), pitch / 2 - u(2));
        if (half <= 0) return;

        // Draw converging light behind stable seats and outside the text and button rows.
        int range = w / 2 - u(12);
        g.fill(cx - range, cy, cx + range, cy + u(1), 0x644D7E99);
        float progress = Math.clamp(elapsed / 640f, 0f, 1f);
        if (progress < 1 && Option.UI_PARTICLES.on()) {
            int motes = 1 + Option.UI_PARTICLES.value() / 23;
            for (int side = -1; side <= 1; side += 2) {
                int color = side < 0 ? 0x50C6FF : 0xFF7278;
                for (int i = 0; i < motes; i++) {
                    float t = Math.clamp(progress * 1.3f - i * .065f, 0f, 1f);
                    float light = (float) Math.sin(Math.PI * t);
                    int px = cx + Math.round(side * range * (1 - t));
                    int py = cy + Math.round(side * light * (i % 2 == 0 ? -u(11) : u(11)));
                    int halfWidth = Math.min(Math.abs(cx + side * range - px), u(20));
                    int tail = px + side * halfWidth;
                    int left = Math.min(px, tail), right = Math.max(px, tail);
                    g.fill(left, py - u(2), right, py + u(2), Math.round(90 * light) << 24 | color);
                    g.fill(left, py, right, py + u(1), Math.round(210 * light) << 24 | color);
                }
            }
        }

        // An entrance wave reveals the rim. A check is never delayed or inferred from the animation.
        confirmed = Math.clamp(confirmed, 0, count);
        for (int i = lastAccepted; i < confirmed; i++) litAt[i] = now;
        lastAccepted = confirmed;
        for (int i = 0; i < count; i++) {
            int px = cx + (2 * i - count + 1) * pitch / 2;
            int depth = Math.min(i, count - i - 1);
            float reveal = MenuMotion.easeOutCubic((elapsed - 64 * depth) / 280f);
            boolean checked = i < confirmed;
            int tint = checked ? Astral.JADE : (Math.round(80 + reveal * 145) << 24) | 0xAAC7E8;
            int edge = half * 2;
            g.fill(px - half, cy - half, px + half, cy + half, checked ? 0xFF124E51 : Astral.INK);
            g.outline(px - half, cy - half, edge, edge, tint);
            if (checked) {
                Astral.icon(g, "check", px - half + u(2), cy - half + u(2), edge - u(4));
                float pulse = motion ? (now - litAt[i]) * speed / 310f : 1;
                if (pulse < 1) {
                    int lift = Math.round(u(4) * pulse);
                    g.outline(px - half - lift, cy - half - lift, edge + 2 * lift, edge + 2 * lift,
                            (Math.round((1 - pulse) * 140) << 24) | 0x92F8E7);
                }
            } else {
                int r = u(2);
                g.pose().pushMatrix().translate(px, cy).rotate(.7853982f);
                g.fill(-r, -r, r, r, tint);
                g.pose().popMatrix();
            }
        }
    }
}
