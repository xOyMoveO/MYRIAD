package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import static com.myriad.client.gui.lobby.LobbyNotices.t;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.network.payload.PartyStatePayload;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.label;

/** Party management is a separate view of the authoritative waiting room. */
public final class PartyScreen extends PanelScreen {
    private final Screen parent;
    private int x, y, w, h, row;
    private PartyStatePayload state;
    private String target = "", chat = "", message = "";
    private boolean queued;
    private long sent, confirmUntil, version, memberLock;

    private void reviewMember(PartyStatePayload.Member member, boolean promote) {
        var members = java.util.List.copyOf(state.members());
        long original = version;
        var title = Component.translatable(promote ? "myriad.ui.promote" : "myriad.ui.remove");
        var detail = Component.translatable(promote ? "myriad.ui.lead_confirm" : "myriad.ui.remove_confirm", member.name());
        minecraft.gui.setScreen(new com.myriad.client.gui.polish.ActionReview(this, title, detail, title, () -> {
            var lobby = LobbyClient.snapshot();
            if (lobby == null || lobby.queueToken() != original || lobby.position() > 0
                    || !members.equals(LobbyClient.party().members())) return;
            memberLock = MenuMotion.nowMs() + 3000;
            LobbyClient.send(promote ? "party_promote" : "party_kick", member.id().toString());
            rebuildWidgets();
        }));
    }
    private void answer(long invitation, String action) {
        if (invitation == 0 || sent == invitation || !LobbyNotices.active(LobbyClient.party())
                || LobbyClient.party().invitation()!=invitation) return;
        sent=invitation;
        if ("ignore".equals(action)) LobbyNotices.ignore(invitation);
        else Packets.sendToServer(new LobbyNetworking.Action(action,"",invitation));
    }
    PartyScreen(Screen parent) { super(label("party"), PanelAudio.Scene.LOBBY); this.parent = parent; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
    private void action(int x, int y, int w, String text, boolean enabled, Runnable press) {
        place(text+y,ui.button(x,y,w,18,label(text), text.equals("accept") || text.equals("ready")
                ? Kind.PRIMARY : text.equals("kick") ? Kind.DANGER : Kind.SECONDARY, () -> {
            var now = LobbyClient.snapshot();
            if (now != null && now.queueToken()==version && state.members().equals(LobbyClient.party().members()))
                press.run();
        })).active = enabled;
    }
    @Override protected void buildPanel() {
        state = LobbyClient.party();
        var s = LobbyClient.snapshot();
        version = s == null ? 0 : s.queueToken();
        queued = s != null && s.position() > 0;
        w = Math.min(width - 16, 420);
        h = Math.min(height - 12, state.members().isEmpty() ? 114 : 116 + state.members().size() * 28);
        x = (width - w) / 2;
        y = (height - h) / 2;
        row = Math.clamp((h - 116) / Math.max(1, state.members().size()), 18, 28);
        if (minecraft.player == null) return;
        UUID self = minecraft.player.getUUID();
        var me = state.members().stream().filter(m -> m.id().equals(self)).findFirst().orElse(null);
        action(x + w - 60, y + 6, 52, "back", true, this::onClose);
        place("privacy",ui.button(x+w-162,y+6,97,18,t("notices"),Kind.TAB,
                ()->minecraft.gui.setScreen(new LobbyNotices(this))));
        if (LobbyNotices.active(state)) {
            long token=state.invitation();
            action(x+w-167,y+30,52,"accept",sent!=token,()->answer(token,"party_accept"));
            action(x+w-112,y+30,51,"refuse",sent!=token,()->answer(token,"party_decline"));
            place("ignore",ui.button(x+w-58,y+30,50,18,t("ignore"),Kind.SECONDARY,
                    ()->answer(token,"ignore")));
        } else if (me == null || me.leader()) {
            var field = place("target",ui.search(x+9,y+30,w-175,18,label("target"),target,v->target=v));
            field.setMaxLength(16);
            place("online",ui.button(x+w-160,y+30,71,18,t("online"),Kind.SECONDARY,
                    ()->minecraft.gui.setScreen(new ProfileScreen(this,2))));
            action(x + w - 85, y + 30, 77, "invite", !queued && s != null && state.members().size() < s.capacity() / 2, () -> {
                var info = minecraft.getConnection() == null ? null : minecraft.getConnection().getPlayerInfo(target.strip());
                if (info == null) message = "notFound";
                else { LobbyClient.invite(info.getProfile().id()); message = ""; }
            });
        } else {
            place("room",ui.button(x+9,y+30,w-18,18,RoomClient.main(),Kind.SECONDARY,RoomClient::open));
        }
        if (me != null) {
            if (me.leader()) for (int i = 0; i < state.members().size(); i++) {
                var member = state.members().get(i);
                if (member.leader()) continue;
                int cy = y + 54 + i * row;
                place("lead." + member.id(), ui.button(x + w - 148, cy, 68, 18, Component.translatable("myriad.ui.promote"),
                        Kind.SECONDARY, () -> reviewMember(member, true))).active = !queued && memberLock == 0;
                place("kick." + member.id(), ui.button(x + w - 70, cy, 62, 18, Component.translatable("myriad.ui.remove"),
                        Kind.DANGER, () -> reviewMember(member, false))).active = !queued && memberLock == 0;
            }
            if (me.leader() && !queued) {
                int leaderRow=state.members().indexOf(me);
                boolean armed=confirmUntil>MenuMotion.nowMs();
                place("disband",ui.button(x+w-98,y+54+leaderRow*row,90,18,t(armed?"confirm":"disband"),Kind.DANGER,()->{
                    if (!state.members().equals(LobbyClient.party().members()) || LobbyClient.snapshot()==null
                            || LobbyClient.snapshot().queueToken()!=version) return;
                    if (armed && confirmUntil>MenuMotion.nowMs()) {
                        confirmUntil=0;
                        LobbyClient.send("party_disband","");
                    } else confirmUntil=MenuMotion.nowMs()+4000;
                    rebuildWidgets();
                }));
            }
            var field = place("chat",new EditBox(font, x + 9, y + h - 51, w - 158, 18, label("chat")));
            field.setHint(label("chat"));
            field.setMaxLength(64);
            field.setValue(chat);
            field.setResponder(v -> chat = v);
            action(x + w - 144, y + h - 51, 56, "send", true, () -> {
                if (!chat.isBlank()) { LobbyClient.send("party_chat", chat); field.setValue(""); }
            });
            action(x + w - 84, y + h - 51, 76, queued ? "decline" : "leave", true,
                    () -> LobbyClient.send(queued ? "leave" : "party_leave", ""));
        }
    }

    @Override public void tick() {
        var s = LobbyClient.snapshot();
        if (s == null || minecraft.player == null || s.participant()) { onClose(); return; }
        var live=LobbyClient.party();
        boolean changed = !state.members().equals(live.members());
        boolean unlock = memberLock > 0 && (changed || MenuMotion.nowMs() >= memberLock);
        if (unlock) memberLock = 0;
        if (changed || unlock || LobbyNotices.active(state) != LobbyNotices.active(live) || state.invitation()!=live.invitation()
                || queued!=(s.position()>0) || version!=s.queueToken() || confirmUntil!=0 && confirmUntil<=MenuMotion.nowMs()) {
            confirmUntil=0;
            rebuildWidgets();
        } else state=live;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
        art.draw(g,width,height,PageArt.Theme.LOBBY);
        Astral.panel(g, x, y, w, h);
        g.text(font, title, x + 12, y + 11, Astral.GOLD);
        if (LobbyNotices.active(state)) Astral.label(g,t("incoming",state.inviter(),state.inviteSeconds()),
                x+(w-162)/2,y+39,w-180,1f,Astral.JADE);
        int cy = y + 54;
        for (var m : state.members()) {
            CharacterPortrait.draw(g, CharacterType.byId(m.showcase()), x + 9, cy, row - 2, 1);
            var line = label("member", m.name(), m.leader()?label("leader"):RoomClient.t("member"));
            Astral.label(g, line, x + row + 10 + (w - 164 - row) / 2, cy + 9, w - 164 - row, 1, Astral.WHITE);
            cy += row;
        }
        if (state.members().isEmpty()) {
            var s=LobbyClient.snapshot();
            var hint=state.invitation()==0 || s==null ? label("soloHint")
                    : t("hint",state.inviteSize(),s.capacity()/2,label(s.arena()));
            Astral.label(g,hint,width/2,cy+20,w-16,1,Astral.MUTED);
        }
        String hint = !message.isEmpty() ? message : queued ? "queuedHint" : "groupHint";
        Astral.label(g, confirmUntil>0?t("warning"):label(hint), width / 2, y + h - 15, w - 18, 1f, Astral.MUTED);
        super.extractRenderState(g, mx, my, partial);
    }
}
