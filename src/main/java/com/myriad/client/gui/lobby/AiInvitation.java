package com.myriad.client.gui.lobby;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.input.SkillKeyGuide;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.client.platform.KeyInput;
import net.minecraft.client.input.KeyEvent;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchScene;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.network.payload.AiLobbySnapshotPayload;
import com.myriad.network.payload.AiLobbySnapshotPayload.SlotView;
import java.util.Arrays;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** A passive lobby notification. Only the explicit cursor action opens a screen. */
public final class AiInvitation {
    private static final InvitationState state = new InvitationState();
    private static final int HEIGHT = 104;
    private static final KeyMapping[] actions = {
            MyriadClient.KEY_AI_IGNORE, MyriadClient.KEY_AI_DETAIL, MyriadClient.KEY_AI_JOIN, MyriadClient.KEY_AI_FOCUS
    };
    private static final String[] labels = {"ignore","details","join","focus"};
    private static long toastUntil;
    private static Component toast;
    private static Screen paintedOn;
    private static int requests;

    private AiInvitation() {}
    private static long now() { return MenuMotion.nowMs(); }
    static Component text(String key, Object... args) { return Component.translatable("myriad.invite." + key,args); }

    private static boolean page(Screen s) {
        return s instanceof LobbyScreen || s instanceof PartyScreen || s instanceof HeroArchiveScreen
                || s instanceof TrainScreen || s instanceof TrainingConsole || s instanceof ProfileScreen || s instanceof ShowcaseDrawer || s instanceof ClientOptionsScreen || s instanceof Focus;
    }

    public static void register() {
        HudElementRegistry.addLast(Identifier.parse("myriad:lobby_invitation"), (g,dt) -> {
            if (Minecraft.getInstance().gui.screen() == null) draw(g,null,-1,-1);
        });
        ScreenEvents.AFTER_INIT.register((mc,screen,w,h) -> {
            if (!page(screen)) return;
            ScreenEvents.afterForeground(screen).register((s,g,mx,my,dt) -> draw(g,s,mx,my));
            ScreenMouseEvents.allowMouseClick(screen).register((s,event) -> {
                if (!allowed(mc) || !state.visible(now()) || paintedOn != s) return true;
                var rect = new Card(s.width);
                if (!rect.contains(event.x(),event.y())) return true;
                int index = rect.hit(event.x(),event.y());
                if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && index >= 0) activate(mc,index);
                return false;
            });
            ScreenMouseEvents.allowMouseScroll(screen).register((s,mx,my,dx,dy) ->
                    !allowed(mc) || !state.visible(now()) || !new Card(s.width).contains(mx,my));
        });
    }

    public static void clear() {
        state.clear();
        paintedOn = null;
        toast = null;
        requests = 0;
    }
    public static int submittedCount() { return requests; }
    public static boolean shown() { return state.visible(now()) && allowed(Minecraft.getInstance()); }
    static boolean pending() { return state.pending(); }

    public static void update(AiLobbySnapshotPayload snap) {
        var mc = Minecraft.getInstance();
        state.observe(mc.getConnection(), snap.inviteActive() ? snap.inviteToken() : 0, snap.remainingSeconds(), now());
    }

    private static boolean eligible(Minecraft mc) {
        var lobby = LobbyClient.snapshot();
        return mc.player != null && mc.level != null && ClientDataHolder.modEnabled() && lobby != null
                && !lobby.participant() && !"disabled".equals(lobby.reason()) && lobby.voteSeconds() < 0
                && !SkillKeyGuide.locked() && !MatchScene.cinematic() && LobbyClient.party().offer() == 0
                && LobbyClient.party().members().isEmpty();
    }

    private static boolean joinable(Minecraft mc) {
        var snap = LobbyClient.aiSnapshot();
        return eligible(mc) && snap != null && snap.inviteActive() && snap.canJoinInvite() && !snap.inInvite()
                && !snap.isHost() && !snap.soloMode() && snap.remainingSeconds() > 0 && !snap.queueFullRedirect();
    }

    private static boolean allowed(Minecraft mc) {
        Screen screen = mc.gui.screen();
        return Option.AI_INVITES.on() && joinable(mc) && mc.gui.overlay() == null
                && !(screen instanceof ClientOptionsScreen options && options.modal())
                && !TacticalMapInput.isOpen() && !TeamSignalWheel.isOpen() && !TacticalSupplyWheel.isOpen()
                && (screen == null || page(screen) && !Dropdown.active(screen) && !(screen.getFocused() instanceof EditBox));
    }

    public static void tick(Minecraft mc) {
        if (state.refresh(now()) && mc.getConnection() != null) LobbyClient.sendAiAction("refresh",0,"","");
        if (!allowed(mc) || !state.visible(now()) || paintedOn != mc.gui.screen()) {
            state.suspend();
            if (mc.gui.screen() instanceof Focus focus && (!shown() || !focus.valid())) focus.onClose();
        }
    }

    private static boolean usable(KeyMapping mapping) {
        if (mapping.isUnbound()) return false;
        var options = Minecraft.getInstance().options;
        for (var other : options.keyMappings) if (other != mapping && KeyInput.sameBinding(mapping,other)
                && !Arrays.asList(options.debugKeys).contains(other)) return false;
        return true;
    }

    public static boolean handle(KeyInput key) {
        // Physical presses only. Ignore repeats even if the next offer arrives before release.
        if (key.getAction() != InputConstants.PRESS || state.actionable(now()) == 0) return false;
        var mc = Minecraft.getInstance();
        if (paintedOn != mc.gui.screen() || !allowed(mc)) return false;
        if (mc.gui.screen() instanceof Focus focus && !focus.valid()) return false;
        for (int i = 0; i < actions.length; i++) if (key.matches(actions[i]) && usable(actions[i])) {
            activate(mc, i);
            return true;
        }
        // Confirm only a deliberately focused action, on a physical press for this painted offer.
        if (mc.gui.screen() instanceof Focus focus && focus.cursor >= 0 && (key.getKey() == InputConstants.KEY_RETURN
                || key.getKey() == InputConstants.KEY_NUMPADENTER || key.getKey() == InputConstants.KEY_SPACE)) {
            activate(mc, focus.cursor);
            return true;
        }
        return false;
    }

    private static void activate(Minecraft mc, int action) {
        long token = state.actionable(now());
        if (token == 0 || !allowed(mc)) return;
        Screen screen = mc.gui.screen();
        if (screen instanceof Focus current && !current.valid()) return;
        if (action == 3) {
            if (screen == null) mc.gui.setScreen(new Focus(token));
            else if (screen instanceof Focus focus) focus.onClose();
            return;
        }
        if (screen instanceof Focus focus) { focus.onClose(); screen = null; }
        switch (action) {
            case 0 -> { state.ignore(token); PanelAudio.play(PanelAudio.Cue.BACK); }
            case 1 -> mc.gui.setScreen(new AiLobbyScreen(screen, token));
            case 2 -> join(screen, token, true);
            default -> throw new IllegalArgumentException();
        }
    }

    static void join(Screen parent, long token, boolean fromCard) {
        var mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        if (!joinable(mc) || !state.current(connection, token, now()) || state.pending()) return;
        SkillKeyGuide.before(parent, () -> {
            if (mc.getConnection() != connection || !joinable(mc) || mc.gui.screen() != parent
                    || fromCard && (!Option.AI_INVITES.on() || !state.visible(now()))) return;
            long id = state.join(connection,token,now());
            if (id == 0) return;
            requests++;
            Packets.sendToServer(new AiLobbyActionPayload("invite_join",token,"","",id));
        });
    }

    public static void receive(LobbyNetworking.JoinResult reply) {
        var mc = Minecraft.getInstance();
        if (!state.reply(mc.getConnection(),reply.token(),reply.requestId())) return;
        String key = reply.joined() ? "joined" : switch (reply.reason()) {
            case "invite_full_use_queue" -> "full";
            case "stale_invite" -> "expired";
            default -> "unavailable";
        };
        toast = text(key);
        toastUntil = now() + 2400;
        PanelAudio.play(reply.joined() ? PanelAudio.Cue.CONFIRM : PanelAudio.Cue.ERROR,
                "ai-reply:" + reply.token() + ":" + reply.requestId());
        if (mc.gui.screen() instanceof AiLobbyScreen screen) screen.update();
    }

    private record Card(int x, int y, int width) {
        Card(int screen) { this(screen - Math.min(258, screen-16) - 8, 58, Math.min(258, screen-16)); }
        boolean contains(double mx, double my) { return mx >= x && mx < x + width && my >= y && my < y + HEIGHT; }
        int edge(int i) { return x + 7 + (width-10) * i / 3; }
        int hit(double mx, double my) {
            if (my >= y+76 && my < y+97) for (int i = 0; i < 3; i++)
                if (mx >= edge(i) && mx < edge(i+1)-4) return i;
            return -1;
        }
    }

    private static void draw(GuiGraphicsExtractor g, Screen screen, int mx, int my) {
        var mc = Minecraft.getInstance();
        if (screen != mc.gui.screen() || !eligible(mc)) return;
        if (!allowed(mc) || !state.visible(now())) {
            if (toast != null && now() < toastUntil && mc.gui.overlay() == null)
                PolishDraw.notice(g,g.guiWidth()-208,58,200,41,text("title"),toast,Double.NaN,JADE);
            return;
        }
        var snap = LobbyClient.aiSnapshot();
        long token = snap.inviteToken();
        if (screen instanceof Focus focus && !focus.valid()) return;
        paintedOn = screen;
        if (state.paint(now())) {
            PanelAudio.play(PanelAudio.Cue.AI_INVITE, "ai-invite:" + token);
            LobbyNotices.record(LobbyNotices.Level.INVITATION,"ai:"+token,text("host",snap.hostName()));
        }
        var rect = new Card(g.guiWidth());
        int x=rect.x(), y=rect.y(), w=rect.width(), count=0;
        boolean assist=false;
        String difficulty=null;
        for (SlotView seat : snap.slots()) {
            if (seat.human()) count++;
            else {
                assist |= seat.hasNonDefaultAssist();
                if (difficulty == null) difficulty = seat.effectiveDifficulty();
                else if (!difficulty.equals(seat.effectiveDifficulty())) difficulty = "custom";
            }
        }
        int max = AiLobbyManager.MAX_INVITE_HUMANS;
        int seconds = Math.max(1, state.left(now()));
        g.nextStratum();
        panel(g,x,y,w,HEIGHT);
        Astral.icon(g,"friends",x+8,y+6,12);
        PolishDraw.text(g,text("title"),x+24,y+8,w-82,JADE);
        Component timer = text("seconds",seconds);
        g.text(mc.font,timer,x+w-9-mc.font.width(timer),y+8,GOLD,false);
        g.fill(x+8,y+22,x+w-8,y+23,RULE);
        PolishDraw.text(g,text("host",snap.hostName()),x+8,y+28,w-16,TEXT);
        var diff = Component.translatable("lobby.myriad.ai.diff." + difficulty);
        PolishDraw.text(g,text(assist?"mode_assist":"mode",diff),x+8,y+40,w-16,assist?GOLD:MUTED);
        var seats = text("seats",count,max,max-count);
        PolishDraw.text(g,seats,x+8,y+52,w-16,TEXT);
        if (screen == null && usable(actions[3])) {
            var hint = text("focus", actions[3].getTranslatedKeyMessage());
            int length = mc.font.width(hint);
            if (length + mc.font.width(seats) + 20 <= w) g.text(mc.font,hint,x+w-8-length,y+52,JADE,false);
        }
        progress(g,x+8,y+66,w-16,3,seconds/(double)(seconds+30-Math.min(30,snap.hardCapRemainingSeconds())),JADE);
        int hovered = rect.hit(mx,my);
        for (int i=0;i<3;i++) {
            int bx=rect.edge(i), bw=rect.edge(i+1)-bx-4;
            boolean hot=hovered==i && !state.pending();
            ButtonSkin.draw(g,i==2 ? Face.PRIMARY : i==1 ? Face.SECONDARY : Face.BACK,
                    bx,y+76,bw,21,!state.pending(),hot,false,
                    hot && mc.mouseHandler.isLeftPressed(),
                    screen instanceof Focus focus && focus.cursor == i && !state.pending());
            Component action = state.pending() && i==2 ? text("pending") : text(labels[i]);
            if (!state.pending() && usable(actions[i])) action=Component.literal("[").append(actions[i].getTranslatedKeyMessage())
                    .append("] ").append(action);
            Astral.label(g,action,bx+bw/2,y+86,bw-6,1f,state.pending()?MUTED:hot?JADE:TEXT);
        }
    }

    private static final class Focus extends Screen {
        private final long token;
        private int cursor = -1;
        Focus(long token) { super(text("title")); this.token=token; }

        @Override public boolean keyPressed(KeyEvent event) {
            if (event.key() == InputConstants.KEY_TAB || event.key() == InputConstants.KEY_LEFT
                    || event.key() == InputConstants.KEY_RIGHT) {
                if (valid() && !state.pending() && paintedOn == this && allowed(minecraft)) {
                    boolean back = event.key() == InputConstants.KEY_LEFT
                            || event.key() == InputConstants.KEY_TAB && event.hasShiftDown();
                    // The first stop is a non-committing view. No default Enter-to-join.
                    cursor = cursor < 0 ? 1 : Math.floorMod(cursor + (back ? -1 : 1), 3);
                }
                return true;
            }
            return super.keyPressed(event);
        }
        boolean valid() { return state.current(minecraft.getConnection(),token,now()); }
        @Override public boolean isPauseScreen() { return false; }
        @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float dt) {}
    }
}
