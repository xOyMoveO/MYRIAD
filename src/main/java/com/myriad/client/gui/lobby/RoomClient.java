package com.myriad.client.gui.lobby;

import com.myriad.MyriadClient;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.client.state.PlayerContacts;
import com.myriad.network.Packets;
import com.myriad.network.RoomProtocol.*;
import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Per-connection state; no successful operation is inferred from an animation or a timeout. */
public final class RoomClient {
    private RoomClient() {}
    static View view;
    static String mode="3v3", error="";
    static long pending, received, changed;
    private static long sequence, serial, started, loaded, lastInput, lastWake, notified, invite, hidden;
    private static Op operation;
    private static long regained;
    private static final Set<Integer> swallowed=new HashSet<>();
    public static Component t(String key,Object... args) { return Component.translatable("room.myriad."+key,args); }
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(RoomState.TYPE,(state,ctx)->accept(state));
        HudElementRegistry.addLast(Identifier.parse("myriad:room"),(g,dt)->{
            if (Minecraft.getInstance().gui.screen()==null) draw(g);
        });
        ScreenEvents.AFTER_INIT.register((mc,s,w,h)->ScreenEvents.afterExtract(s).register((screen,g,mx,my,dt)->draw(g)));
    }
    public static void clear() {
        view=null; regained=serial=pending=loaded=received=changed=lastInput=lastWake=invite=hidden=notified=0;
        error=""; operation=null; swallowed.clear();
    }
    public static View snapshot() { return view; }
    public static boolean shortcut(com.myriad.client.platform.KeyInput input) {
        if (input.getAction()!=com.mojang.blaze3d.platform.InputConstants.PRESS || view==null
                || Minecraft.getInstance().gui.screen()!=null || pending!=0) return false;
        var prompt=prompt();
        if (prompt==null || !prompt.invitation()) return false;
        if (input.matches(MyriadClient.KEY_AI_JOIN)) submit(Op.ACCEPT,0,0,""+prompt.token());
        else if (input.matches(MyriadClient.KEY_AI_IGNORE)) submit(Op.DECLINE,0,0,""+prompt.token());
        else if (input.matches(MyriadClient.KEY_AI_DETAIL) || input.matches(MyriadClient.KEY_AI_FOCUS)) show();
        else return false;
        return true;
    }
    public static boolean canPass() { return view!=null && view.skip(); }
    public static boolean member() { return view!=null && view.member(); }
    static Component map(View v) { return t(v.duel()?"duel":v.cloud()?"cloud":"cherry"); }
    static Component summary() {
        if (view==null || view.room()==0) return t(mode);
        var slots=view.seats();
        return t("summary",map(view),slots.stream().filter(s->!s.empty()).count(),slots.size(),
                slots.stream().filter(Seat::ready).count());
    }
    static Component main() {
        if (pending!=0) return t("pending");
        if (view==null) return t("refresh");
        if (view.room()==0 && prompt()!=null) return t("requests");
        if (view.room()==0) return view.create()?t("create").copy().append(" · "+mode):t("locked");
        return t(view.member()?"return":view.full()?"view":"join");
    }
    static void open() {
        if (view==null) { LobbyClient.send("refresh",""); return; }
        if (view.room()!=0 || prompt()!=null) show();
        else if (view.create()) {
            if (view.organize() || !LobbyClient.party().members().isEmpty()) show();
            else submit(Op.CREATE,-1,-1,mode);
        }
    }
    public static void replay() {
        LobbyClient.openLobby();
        if (view!=null && view.room()==0 && view.create() && view.rematch()) submit(Op.REMATCH,-1,-1,"");
        else if (view!=null && view.room()!=0) show();
    }
    /** Both clicks carry the report UUID, even before the first room broadcast reaches the other client. */
    public static void voteDuel(UUID match, boolean accept) {
        started=MenuMotion.nowMs();
        error=""; operation=Op.DUEL_REMATCH; pending=++sequence;
        Packets.sendToServer(new RoomRequest(pending,0,0,operation,accept?1:0,-1,match.toString()));
    }
    static void show() { Minecraft.getInstance().gui.setScreen(new RoomScreen()); }
    static void submit(Op op,int from,int to,String value) {
        if (view==null || pending!=0) return;
        var mc=Minecraft.getInstance();
        if (mc.player==null) return;
        long version=view.revision();
        if (op==Op.READY) {
            var s=view.self(mc.player.getUUID());
            if (s==null) return;
            version=s.consent();
        }
        started=MenuMotion.nowMs();
        error=""; operation=op;
        pending=++sequence;
        Packets.sendToServer(new RoomRequest(pending,view.room(),version,op,from,to,value));
    }
    private static void accept(RoomState s) {
        if (s.serial()<=serial) return;
        serial=s.serial();
        var mc=Minecraft.getInstance();
        var old=view;
        view=s.view();
        if (old!=null && old.control().taken() && !view.control().taken() && view.control().epoch()!=0) regained=MenuMotion.nowMs()+1200;
        received=MenuMotion.nowMs();
        if (old==null || old.revision()!=view.revision() || old.room()!=view.room()) {
            changed=received;
            if (old!=null && old.member() && !view.member() && !LobbyClient.drafting())
                LobbyNotices.record(LobbyNotices.Level.INFO,"room",t("closed"));
        }
        if (view.member() && old!=null && old.busy() && !view.busy())
            LobbyNotices.record(LobbyNotices.Level.URGENT,"released",t("released"));
        var offer=prompt();
        if (offer!=null && !offer.kind().equals("SENT") && offer.token()!=notified) {
            notified=offer.token();
            LobbyNotices.record(LobbyNotices.Level.INVITATION,"room"+notified,promptText(offer));
            PanelAudio.play(PanelAudio.Cue.PARTY_INVITE,"room"+notified);
        }
        boolean voteReply=s.reply()!=0 && s.reply()==pending && (operation==Op.DUEL_REMATCH || operation==Op.ACCEPT);
        if (s.reply()!=0 && s.reply()==pending) {
            pending=0; error=s.error();
            if (!error.isEmpty()) PanelAudio.play(PanelAudio.Cue.ERROR);
            else if (mc.gui.screen() instanceof RoomScreen || mc.gui.screen() instanceof RoomEditor) {
                if (view.room()==0) {
                    if (!LobbyClient.drafting() && !com.myriad.client.duel.DuelClient.active()) LobbyClient.openLobby();
                } else if (mc.gui.screen() instanceof RoomScreen page) page.acknowledged(operation);
                else show();
            } else if (view.member() && (mc.gui.screen() instanceof LobbyScreen || operation==Op.ACCEPT && mc.gui.screen()==null) && operation!=Op.REFRESH) show();
        }
        if (mc.gui.screen() instanceof com.myriad.client.duel.DuelResults result
                && result.rematchState(view.duelRematch(),view.member(),voteReply?s.error():null)) show();
    }
    static Prompt prompt() {
        if (view==null) return null;
        for (var p:view.prompts()) {
            if (p.invitation()) {
                if (invite!=p.token()) {
                    invite=p.token();
                    var archive=MatchResultsStore.archive(Minecraft.getInstance());
                    var c=archive==null?null:new PlayerContacts(archive);
                    if (!Option.AI_INVITES.on() || c==null || c.readOnly() || c.blocked(p.inviter()) || Option.PARTY_PRIVACY.value()==2
                            || Option.PARTY_PRIVACY.value()==1 && !c.favorite(p.inviter())) hidden=invite;
                }
                if (hidden==invite) continue;
            }
            return p;
        }
        return null;
    }
    public static Prompt duelInvite(UUID match) {
        if (view==null || !match.equals(view.duelRematch())) return null;
        var p=prompt();
        return p!=null && p.duelInvitation()?p:null;
    }
    public static boolean replyDuel(UUID match,long token,boolean accept) {
        var p=duelInvite(match);
        if (p==null || p.token()!=token) return false;
        started=MenuMotion.nowMs(); error=""; operation=accept?Op.ACCEPT:Op.DECLINE; pending=++sequence;
        Packets.sendToServer(new RoomRequest(pending,view.room(),view.revision(),operation,0,0,Long.toString(token)));
        return true;
    }
    public static Component promptText(Prompt p) {
        return t("request."+p.kind(),p.name(),p.seconds(),seatLabel(p.from()),seatLabel(p.to()));
    }
    static Component seatLabel(int i) {
        if (view==null || i<0 || i>=view.seats().size()) return Component.empty();
        int n=view.seats().size()/2;
        return t(i<n?"guard":"destroy").copy().append(" "+(i%n+1)).withColor(i<n?0xff87d4ff:0xffffa091);
    }
    public static void tick(Minecraft mc) {
        if (view==null || mc.player==null || mc.getConnection()==null) return;
        if (pending!=0 && MenuMotion.nowMs()-started>6000) {
            pending=0; error="timeout"; LobbyClient.send("refresh","");
        }
        if (mc.gui.screen() instanceof LevelLoadingScreen || mc.gui.overlay()!=null) return;
        if (view.control().epoch()!=0 && loaded!=view.control().epoch()) {
            loaded=view.control().epoch(); signal(Op.LOADED);
        }
        if (mc.gui.screen()==null && !view.control().taken() && (mc.options.keyUp.isDown()
                || mc.options.keyDown.isDown() || mc.options.keyLeft.isDown() || mc.options.keyRight.isDown()
                || mc.options.keyAttack.isDown() || mc.options.keyUse.isDown())) input(0,1);
    }
    private static void signal(Op op) {
        Packets.sendToServer(new RoomRequest(0,view.room(),view.control().epoch(),op,0,0,""));
    }
    public static boolean input(int key,int action) {
        if (action==0) return swallowed.remove(key);
        if (swallowed.contains(key)) return true;
        if (view==null || !view.member() && view.control().epoch()==0) return false;
        var mc=Minecraft.getInstance();
        if (mc.player==null || !mc.isWindowActive() || mc.getConnection()==null) return false;
        long now=MenuMotion.nowMs();
        if (view.control().taken()) {
            if (key!=0) swallowed.add(key);
            if (loaded==view.control().epoch() && now-lastWake>=200) { lastWake=now; signal(Op.WAKE); }
            return true;
        }
        if (now-lastInput>=250) { lastInput=now; signal(Op.INPUT); }
        return false;
    }
    public static boolean swallowText() {
        return view!=null && (view.control().taken() || !swallowed.isEmpty());
    }
    public static String localizedTag(String tag) {
        String data=tag.startsWith("AI · ")?tag.substring(5):tag;
        var bot=RoomScreen.tagBot(data);
        if (bot==null) return tag;
        int pos=data.indexOf(' ');
        return RoomScreen.aiLabel(data).getString()+(pos<0?"":data.substring(pos));
    }
    public static boolean observerTab() {
        return view!=null && !view.observed().isEmpty();
    }
    private static void draw(GuiGraphicsExtractor g) {
        if (view==null || Minecraft.getInstance().player==null) return;
        int x=g.guiWidth()/2,y=g.guiHeight()/2;
        var screen=Minecraft.getInstance().gui.screen();
        var control=view.control();
        if (control.taken() || control.recovery()>0) {
            g.nextStratum();
            int w=Math.min(256,g.guiWidth()-20);
            PolishDraw.panel(g,x-w/2,y-30,w,60);
            int glow=MenuMotion.reducedMotion()?w/3:(int)(w*(.3+.09*MenuMotion.breath(0)));
            g.fill(x-glow,y-29,x+glow,y-27,Astral.JADE);
            Astral.label(g,t(control.taken()?"taken":"recover"),x,y-9,w-8,1.45f,Astral.GOLD);
            Astral.label(g,control.taken()?t("wake"):t("seconds",control.recovery()),x,y+12,w-8,1,Astral.WHITE);
        } else if (screen==null && observerTab() && Minecraft.getInstance().options.keyPlayerList.isDown()) {
            g.nextStratum();
            int w=Math.min(278,g.guiWidth()-12), h=30+view.observed().size()*16;
            int line=y-h/2+14;
            PolishDraw.panel(g,x-w/2,y-h/2,w,h);
            Astral.label(g,t("taken"),x,line,w-12,1,Astral.GOLD);
            for (var row:view.observed()) {
                line+=16;
                SeatMarks.name(g,Component.literal(row.name()),x-w/4,line,w/2-12,.9f,SeatMarks.TAKEOVER);
                Astral.label(g,Component.literal(localizedTag(row.tag())),x+w/4,line,w/2-12,.9f,Astral.JADE);
            }
        } else if (regained>MenuMotion.nowMs()) {
            g.nextStratum();
            g.fill(x-70,25,x+70,44,0xec0a2231);
            Astral.label(g,t("restored"),x,34,132,1,Astral.JADE);
        } else if (control.warn() || view.warning()>0) {
            g.nextStratum();
            g.fill(x-125,24,x+125,43,0xf4331f22);
            Astral.label(g,control.warn()?t("idle"):t(view.host()?"ownerIdle":"memberIdle",view.warning()),x,33,242,1,PolishDraw.DANGER);
        } else if (screen==null && (prompt()!=null || member())) {
            var p=prompt();
            int w=Math.min(250,g.guiWidth()-14);
            g.nextStratum();
            PolishDraw.notice(g,g.guiWidth()-w-6,50,w,45,p==null?summary():promptText(p),
                    p!=null && p.invitation() && !MyriadClient.KEY_AI_JOIN.isUnbound() && !MyriadClient.KEY_AI_IGNORE.isUnbound()
                            ? t("inviteKeys",MyriadClient.KEY_AI_JOIN.getTranslatedKeyMessage(),MyriadClient.KEY_AI_IGNORE.getTranslatedKeyMessage())
                            : t("hotkey",MyriadClient.KEY_LOBBY.getTranslatedKeyMessage(),map(view)),p==null?1:p.seconds()/30.0,Astral.GOLD);
        }
    }
}
