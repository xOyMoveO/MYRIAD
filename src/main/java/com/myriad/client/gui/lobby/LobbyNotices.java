package com.myriad.client.gui.lobby;

import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MatchResultsStore;
import com.myriad.client.state.PlayerContacts;
import com.myriad.network.payload.PartyStatePayload;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** A per-connection log of permitted events. History entries never retain executable actions. */
public final class LobbyNotices extends PanelScreen {
    public enum Level { URGENT, INVITATION, PARTY, INFO }
    private record Message(Level level,String id,Component text,long received) {}
    private static final List<Message> log=new ArrayList<>();
    private static final Map<UUID,Long> lastShown=new HashMap<>();
    private static long last,hidden;
    private static boolean permits;
    private final Screen parent;
    private int left,top,w,offset,visible;

    public static void register() {
        HudElementRegistry.addLast(Identifier.parse("myriad:party_invitation"), (g,dt)->{
            var mc=Minecraft.getInstance();
            var lobby=LobbyClient.snapshot();
            var p=LobbyClient.party();
            if (mc.gui.screen()!=null || mc.gui.overlay()!=null || lobby==null || lobby.participant()
                    || p.offer()!=0 || lobby.voteSeconds()>=0 || !active(p)) return;
            int width=Math.min(238,g.guiWidth()-16);
            int top=RoomClient.prompt()!=null?107:58;
            if(top+61>g.guiHeight()) return;
            g.nextStratum();
            notice(g,g.guiWidth()-8-width,top,width,58,
                    t("incoming",p.inviter(),p.inviteSeconds()),t("summary",lobby.arena(),p.inviteSize(),
                            com.myriad.MyriadClient.KEY_LOBBY.getTranslatedKeyMessage()),p.inviteSeconds()/30.0,GOLD);
        });
    }

    public static void clear() {
        log.clear();lastShown.clear();last=hidden=0;permits=false;
    }

    public static void record(Level level,String id,Component message) {
        log.removeIf(n->n.id.equals(id));
        if ((level == Level.PARTY || level == Level.INFO) && !Option.LOBBY_NOTICES.on()) return;
        log.addFirst(new Message(level,id,message,MenuMotion.nowMs()));
        if(log.size()>32)log.removeLast();
    }

    public static boolean active(PartyStatePayload p) {
        return p.invitation()!=0 && p.invitation()!=hidden && p.inviteSeconds()>0;
    }

    public static PartyStatePayload filter(PartyStatePayload old, PartyStatePayload next) {
        if(!next.members().equals(old.members())) record(Level.PARTY,"party",
                next.members().isEmpty()?t("left"):t("changed",next.members().size()));
        if (next.endedOffer()!=0 && next.endedOffer()!=old.endedOffer()) {
            var s=LobbyClient.snapshot();
            var cause=Component.translatable("myriad.queue."+next.endReason());
            var result=s!=null && s.position()>0
                    ? Component.translatable("myriad.queue.retained",cause,s.position())
                    : Component.translatable("myriad.queue.withdrawn",cause);
            record(Level.URGENT,"match:"+next.endedOffer(),result);
            var player=Minecraft.getInstance().player;
            if (player!=null && s!=null && !s.participant()) player.sendOverlayMessage(result);
        }
        if(next.offer()!=0 && next.offer()!=old.offer())
            record(Level.URGENT,"match:"+next.offer(),HeroArchiveScreen.label("match"));
        if(next.invitation()==0){
            if(old.invitation()!=0 && old.invitation()!=hidden) record(Level.INFO,"party:"+old.invitation(),t("ended"));
            return next;
        }
        if(next.invitation()!=last){
            last=next.invitation();
            long now=MenuMotion.nowMs();
            var archive=MatchResultsStore.archive(Minecraft.getInstance());
            var contacts=archive==null?null:new PlayerContacts(archive);
            UUID from=next.inviterId();
            permits=contacts!=null && !contacts.readOnly() && !contacts.blocked(from) && Option.PARTY_PRIVACY.value()!=2
                    && (Option.PARTY_PRIVACY.value()!=1 || contacts.favorite(from))
                    && now-lastShown.getOrDefault(from,now-121000)>=Option.PARTY_COOLDOWN.value()*1000L;
            if(permits){
                lastShown.put(from,now);
                record(Level.INVITATION,"party:"+last,HeroArchiveScreen.label("from",next.inviter()));
                PanelAudio.play(PanelAudio.Cue.PARTY_INVITE,"party:"+last);
            }
        }
        return permits && hidden!=last?next:next.withoutInvitation();
    }

    public static void reviewPrivacy() {
        var p = LobbyClient.party();
        if (!active(p) || Option.PARTY_PRIVACY.value() == 0) return;
        var archive = MatchResultsStore.archive(Minecraft.getInstance());
        if (Option.PARTY_PRIVACY.value() == 2 || archive == null || !new PlayerContacts(archive).favorite(p.inviterId()))
            ignore(p.invitation());
    }

    @Override public void tick() {
        long cutoff = MenuMotion.nowMs() - 1000L * Option.NOTICE_SECONDS.value();
        log.removeIf(m -> (m.level == Level.INFO || m.level == Level.PARTY)
                && (!Option.LOBBY_NOTICES.on() || m.received < cutoff));
        offset = Math.clamp(offset, 0, Math.max(0, log.size() - visible));
    }

    static void ignore(long token) {
        if(token==0 || LobbyClient.party().invitation()!=token)return;
        hidden=token;
        record(Level.INFO,"party:"+token,t("ignored"));
        LobbyClient.dismissInvitation(token);
    }

    static Component t(String name,Object... args) {return Component.translatable("myriad.party."+name,args);}
    LobbyNotices(Screen parent) {super(t("notices"),PanelAudio.Scene.LOBBY);this.parent=parent;}
    @Override public void onClose(){minecraft.gui.setScreen(parent);}
    @Override protected void buildPanel(){
        w=Math.min(450,width-24);
        left=(width-w)/2;
        top=Math.max(12,(height-310)/2);
        visible=Math.max(1,(height-top*2-112)/16);
        int half=(w-26)/2;
        place("privacy",ui.dropdown(left+10,top+32,half,20,List.of(t("all"),t("favorites"),t("deny")),
                Option.PARTY_PRIVACY.value(),i->{
            Option.PARTY_PRIVACY.set(i);
            reviewPrivacy();
        }));
        place("limit",ui.slider(left+16+half,top+32,half,20,t("limit"),0,120,5,
                Option.PARTY_COOLDOWN.value(),v->t("seconds",v),Option.PARTY_COOLDOWN::set));
        place("ai",ui.toggle(left+10,top+58,half,20,RoomClient.t("alerts"),Option.AI_INVITES.on(),
                v->Option.AI_INVITES.set(v?1:0)));
        place("blocks",ui.button(left+16+half,top+58,half,20,t("blocked"),Kind.SECONDARY,
                ()->minecraft.gui.setScreen(new ProfileScreen(this,4))));
        place("back",ui.button(left+10,height-top-28,w-20,19,Component.translatable("gui.back"),Kind.SECONDARY,this::onClose));
    }
    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        offset=Math.clamp(offset-(int)Math.signum(dy),0,Math.max(0,log.size()-visible));return true;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt){
        art.draw(g,width,height,PageArt.Theme.SETTINGS);
        panel(g,left,top,w,height-2*top);
        text(g,title,left+10,top+10,w-20,GOLD);
        int y=top+85;
        if(log.isEmpty()) text(g,t("empty"),left+10,y,w-20,MUTED);
        for(var item:log.stream().sorted(Comparator.comparing(Message::level)).skip(offset).limit(visible).toList()){
            int tint=switch(item.level){case URGENT->DANGER;case INVITATION->GOLD;case PARTY->JADE;case INFO->MUTED;};
            text(g,t("event",Math.max(0,(MenuMotion.nowMs()-item.received)/1000),item.text),left+10,y,w-20,tint);
            y+=16;
        }
        super.extractRenderState(g,mx,my,dt);
    }
}
