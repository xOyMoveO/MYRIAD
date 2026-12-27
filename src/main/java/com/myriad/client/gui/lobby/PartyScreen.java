package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.network.payload.PartyStatePayload;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.label;

/** Party management is a separate view of the authoritative waiting room. */
public final class PartyScreen extends Screen {
    private final Screen parent;
    private int x, y, w, h, row;
    private PartyStatePayload state;
    private String target = "", chat = "", message = "";
    private boolean queued;
    PartyScreen(Screen parent) { super(label("party")); this.parent = parent; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
    private void action(int x, int y, int w, String text, boolean enabled, Runnable press) {
        addRenderableWidget(new AstralButton(x, y, w, 18, label(text), false, press)).active = enabled;
    }
    @Override protected void init() {
        state = LobbyClient.party();
        var s = LobbyClient.snapshot();
        queued = s != null && s.position() > 0;
        w = Math.min(width - 16, 420);
        h = Math.min(height - 12, 275);
        x = (width - w) / 2;
        y = (height - h) / 2;
        row = Math.min(28, (h - 116) / 5);
        UUID self = minecraft.player.getUUID();
        var me = state.members().stream().filter(m -> m.id().equals(self)).findFirst().orElse(null);
        action(x + w - 60, y + 6, 52, "back", true, this::onClose);
        if (state.invitation() != 0) {
            action(x + w - 127, y + 30, 57, "accept", true, () -> LobbyClient.send("party_accept", ""));
            action(x + w - 65, y + 30, 57, "refuse", true, () -> LobbyClient.send("party_decline", ""));
        } else if (me == null || me.leader()) {
            var field = addRenderableWidget(new EditBox(font, x + 9, y + 30, w - 100, 18, label("target")));
            field.setHint(label("target"));
            field.setMaxLength(16);
            field.setValue(target);
            field.setResponder(v -> target = v);
            action(x + w - 85, y + 30, 77, "invite", !queued && s != null && state.members().size() < s.capacity() / 2, () -> {
                var info = minecraft.getConnection() == null ? null : minecraft.getConnection().getPlayerInfo(target.strip());
                if (info == null) message = "notFound";
                else { LobbyClient.invite(info.getProfile().id()); message = ""; }
            });
        } else {
            action(x + 9, y + 30, w - 18, me.ready() ? "unready" : "ready", !queued,
                    () -> LobbyClient.send("party_ready", me.ready() ? "off" : "on"));
        }
        if (me != null) {
            if (me.leader()) for (int i = 0; i < state.members().size(); i++) {
                var member = state.members().get(i);
                if (member.leader()) continue;
                int cy = y + 54 + i * row;
                action(x + w - 116, cy, 57, "promote", !queued,
                        () -> LobbyClient.send("party_promote", member.id().toString()));
                action(x + w - 55, cy, 47, "kick", !queued,
                        () -> LobbyClient.send("party_kick", member.id().toString()));
            }
            var field = addRenderableWidget(new EditBox(font, x + 9, y + h - 51, w - 158, 18, label("chat")));
            field.setHint(label("chat"));
            field.setMaxLength(64);
            field.setValue(chat);
            field.setResponder(v -> chat = v);
            action(x + w - 144, y + h - 51, 56, "send", true, () -> {
                if (!chat.isBlank()) { LobbyClient.send("party_chat", chat); field.setValue(""); }
            });
            action(x + w - 84, y + h - 51, 76, "leave", true,
                    () -> LobbyClient.send(queued ? "leave" : "party_leave", ""));
        }
    }

    @Override public void tick() {
        var s = LobbyClient.snapshot();
        if (s == null || minecraft.player == null || s.participant()) { onClose(); return; }
        if (!state.equals(LobbyClient.party()) || queued != (s.position() > 0)) rebuildWidgets();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        g.fill(0, 0, width, height, 0xA3061227);
        Astral.panel(g, x, y, w, h);
        g.text(font, title, x + 12, y + 11, Astral.GOLD);
        if (state.invitation() != 0) Astral.label(g, label("from", state.inviter()),
                x + (w - 120) / 2, y + 39, w - 145, 1f, Astral.JADE);
        int cy = y + 54;
        for (var m : state.members()) {
            CharacterPortrait.draw(g, CharacterType.byId(m.showcase()), x + 9, cy, row - 2, 1);
            var line = label("member", m.name(), label(m.leader() ? "leader" : m.ready() ? "prepared" : "pending"));
            Astral.label(g, line, x + row + 10 + (w - 130 - row) / 2, cy + 9, w - 130 - row, 1, Astral.WHITE);
            cy += row;
        }
        if (state.members().isEmpty()) Astral.label(g, label("soloHint"), width / 2, cy + 20, w - 16, 1, Astral.MUTED);
        String hint = !message.isEmpty() ? message : queued ? "queuedHint" : "groupHint";
        Astral.label(g, label(hint), width / 2, y + h - 15, w - 18, 1f, Astral.MUTED);
        super.extractRenderState(g, mx, my, partial);
    }
}
