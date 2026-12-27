package com.myriad.client.gui.lobby;

import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.UiSounds;
import com.myriad.network.LobbyNetworking.Snapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Owned by its screen. The queue may be acknowledged after init, or change while an offer is open. */
public final class QueueStrip extends Button {
    private long token;
    private int seconds = -1, position;
    private String mode = "";
    private Component shortText = Component.empty();

    public QueueStrip(int right, int y, int width, int height) {
        super(right - width, y, width, height, Component.empty(), button -> ((QueueStrip) button).leave(), DEFAULT_NARRATION);
        refresh();
    }

    static boolean queued(Snapshot row) {
        return row != null && row.position() > 0 && !row.participant() && !"realm_clear".equals(row.reason());
    }

    static boolean canLeave(Snapshot row, long displayedToken) {
        return queued(row) && row.queueToken() == displayedToken;
    }

    private void leave() {
        if (visible && active && canLeave(LobbyClient.snapshot(), token)) LobbyClient.send("leave", "");
    }

    public void refresh() {
        var row = LobbyClient.snapshot();
        visible = active = Minecraft.getInstance().player != null && queued(row);
        if (!visible) return;
        token = row.queueToken();
        String arena = row.queuedArena().isBlank() ? row.arena() : row.queuedArena();
        if (row.waitedSeconds() == seconds && row.position() == position && mode.equals(arena)) return;
        seconds = Math.max(0, row.waitedSeconds());
        position = row.position();
        mode = arena;
        String time = (seconds / 60) + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
        setMessage(Component.translatable("lobby.myriad.queue_strip", mode, position, time));
        shortText = Component.translatable("lobby.myriad.queue_strip_short", mode, time);
        setTooltip(Tooltip.create(getMessage()));
    }

    @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) { UiSounds.confirm.run(); }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float dt) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean focus = isHoveredOrFocused();
        int tint = focus ? Astral.GOLD : Astral.accent();
        g.fill(x, y, x + w, y + h, focus ? 0xf0323451 : 0xef09243a);
        g.outline(x, y, w, h, tint);
        var full = Astral.body(getMessage());
        var shown = Minecraft.getInstance().font.width(full) <= w - 8 ? full : Astral.body(shortText);
        Astral.label(g, shown, x + w/2, y + h/2, w - 8, Math.max(1, h/18f), focus ? Astral.WHITE : tint);
    }
}
