package com.myriad.client.duel;

import static com.myriad.client.duel.DuelClient.*;
import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishControls.Page;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import com.myriad.network.payload.LobbyPeople;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Matchmaking, named challenges and AI challenges share the same one-match spectator consent. */
public final class DuelLobby extends PanelScreen {
    private static long sequence=1L<<40;
    private final Screen parent;
    private final Object connection;
    private final List<LobbyPeople.Row> incoming=new ArrayList<>();
    private List<LobbyPeople.Row> people=List.of();
    private static final String[] TABS={"random","invite","ai"};
    private int x,y,w,h,row,body,bottom,tab,frames,part=-1,page;
    private int opponent,difficulty=1,damage=100,durability=100;
    private String status="";
    private boolean consent;
    private long request,revision;
    private int pending;
    private PolishButton action,volume;

    DuelLobby(Screen parent) {
        super(text("title"),PanelAudio.Scene.AI);
        this.parent=parent;
        connection=minecraft.getConnection();
    }

    @Override public void onClose() {
        minecraft.setScreenAndShow(connection==minecraft.getConnection() && !active() ? parent : null);
    }

    private void poll(int index) {
        if(index==0) { incoming.clear(); request=++sequence; }
        part=index;
        Packets.sendToServer(new LobbyNetworking.Action("party_people",Integer.toString(index),request));
    }

    public void receive(LobbyPeople result) {
        if(tab!=1 || result.request()!=request || result.page()!=part || connection!=minecraft.getConnection()) return;
        incoming.addAll(result.players());
        if((long)(part+1)*LobbyPeople.SIZE<result.total()) { poll(part+1); return; }
        part=-1;
        if(!people.equals(incoming)) {
            people=List.copyOf(incoming);
            rebuildWidgets();
        }
    }

    private void select(int index) {
        tab=index;
        if(tab==1) poll(0);
        rebuildWidgets();
    }

    private boolean blocked() {
        var s=LobbyClient.snapshot();
        return s!=null && (s.participant() || s.position()>0 || !LobbyClient.party().members().isEmpty());
    }

    private boolean registered() {
        return switch(status) {
            case "searching","inviting","waiting","confirm","invited" -> true;
            default -> false;
        };
    }

    private boolean eligible() {
        return switch(status) {
            case "free","busy","watchable" -> !blocked();
            default -> false;
        };
    }

    @Override public void tick() {
        if(connection!=minecraft.getConnection() || minecraft.player==null) {
            minecraft.setScreenAndShow(null);
            return;
        }
        if(tab==1 && !registered() && ++frames%100==0) poll(0);
        var v=view();
        if(v==null || active()) return;
        if(!status.equals(v.status()) || consent!=v.consent() || revision!=v.revision()) {
            pending=0;
            rebuildWidgets();
        } else if(pending>0 && --pending==0) {
            send("refresh");
            rebuildWidgets();
        }
    }

    private void submit(String command) {
        var v=view();
        if(pending!=0 || active() || v==null || revision!=v.revision() || !status.equals(v.status())) return;
        pending=30;
        send(command);
        rebuildWidgets();
    }

    private PolishButton button(String id, int left, int top, int span, Component label, Kind kind, Runnable click) {
        return place(id,ui.button(left,top,span,row,label,kind,click).fitLabel());
    }

    @Override protected void buildPanel() {
        w=Math.min(width-16,Math.min(568,height*8/5));
        h=Math.min(height-12,340);
        x=(width-w)/2;
        y=(height-h)/2;
        row=Math.clamp((h-86)/7,14,27);
        body=y+36+row;
        bottom=y+h-8-row;
        action=null;
        int third=(w-24)/3, half=(w-20)/2;
        var v=view();
        status=v==null?"sync":v.status();
        consent=v!=null && v.consent();
        revision=v==null ? 0 : v.revision();
        button("back",x+8,bottom,third,text("back"),Kind.SECONDARY,this::onClose);
        button("history",x+12+third,bottom,third,text("history"),Kind.SECONDARY,()->DuelResults.openHistory(this));
        volume=button("volume",x+16+third*2,bottom,third,DuelAudio.volumeLabel(),Kind.SECONDARY,
                ()->volume.setMessage(DuelAudio.cycleVolume()));
        if(v==null || "missing".equals(status)) {
            button("refresh",x+8,bottom-row-6,w-16,text("refresh"),Kind.SECONDARY,()->send("refresh"));
            return;
        }
        int acceptY=bottom-2*(row+5);
        var choice=button("consent",x+8,bottom-row-5,half,text(consent?"consent.on":"consent.off"),Kind.TAB,
                ()->submit("consent")).selected(consent);
        choice.active=pending==0;
        choice.setTooltip(Tooltip.create(text("consent.hint")));
        var watch=button("watch",x+12+half,bottom-row-5,half,text("watch"),Kind.SECONDARY,()->submit("watch"));
        watch.active=pending==0 && "watchable".equals(status);
        if(registered()) {
            if(offer()) {
                button("decline",x+8,acceptY,half,text("decline"),Kind.DANGER,
                        ()->submit("decline")).active=pending==0;
                action=button("accept",x+12+half,acceptY,half,text("accept"),Kind.PRIMARY,()->submit("accept"));
                action.active=pending==0 && !blocked();
                primary("decline");
            } else {
                button("cancel",x+8,acceptY,w-16,text("cancel"),Kind.DANGER,()->submit("cancel")).active=pending==0;
            }
            return;
        }
        for(int i=0;i<TABS.length;i++) {
            int index=i;
            button(TABS[i],x+8+(third+4)*i,y+30,third,text(TABS[i]),Kind.TAB,()->select(index)).selected(i==tab);
        }
        if(tab==0) action=button("search",x+8,acceptY,w-16,text("search"),Kind.PRIMARY,()->submit("search"));
        if(tab==1) people(acceptY);
        if(tab==2) configure(acceptY);
        if(action!=null) action.active=eligible() && pending==0;
        primary(TABS[tab]);
    }

    private void people(int last) {
        int slots=Math.max(1,(last-body-14)/(row+2));
        var slice=Page.of(people.size(),slots,page);
        page=slice.index();
        for(int i=slice.first();i<slice.end();i++) {
            var person=people.get(i);
            var label=text(person.grouped() ? "grouped" : "challenge",person.name());
            button("invite."+person.id(),x+8,body+14+(i-slice.first())*(row+2),w-16,label,Kind.ROW,
                    ()->submit("invite:"+person.name())).active=eligible() && !person.grouped() && pending==0;
        }
        int edge=(w-24)/4;
        button("prev",x+8,last,edge,Component.literal("‹"),Kind.SECONDARY,()->{page--;rebuildWidgets();}).active=slice.hasPrevious();
        button("next",x+w-8-edge,last,edge,Component.literal("›"),Kind.SECONDARY,()->{page++;rebuildWidgets();}).active=slice.hasNext();
        button("reload",x+12+edge,last,w-24-edge*2,text("reload",page+1,Math.max(1,slice.count())),Kind.SECONDARY,()->poll(0));
    }

    private void configure(int last) {
        var roles=CharacterType.playableValues();
        var choices=new ArrayList<Component>();
        choices.add(text("opponent.random"));
        choices.add(text("opponent.mirror"));
        for(var role:roles) choices.add(Component.translatable(role.nameKey()));
        int half=(w-20)/2, start=body+14;
        place("opponent",ui.dropdown(x+8,start,half,row,choices,opponent,i->opponent=i));
        place("difficulty",ui.dropdown(x+12+half,start,half,row,
                List.of(text("difficulty.0"),text("difficulty.1"),text("difficulty.2")),difficulty,i->difficulty=i));
        int slider=last-row-4;
        place("damage",ui.slider(x+8,slider,half,row,text("damage"),50,200,5,damage,
                value->Component.literal(value+"%"),value->damage=value));
        place("durability",ui.slider(x+12+half,slider,half,row,text("durability"),50,200,5,durability,
                value->Component.literal(value+"%"),value->durability=value));
        action=button("fight",x+8,last,w-16,text("fight"),Kind.PRIMARY,()-> {
            String target=opponent==0?"random":opponent==1?"mirror":roles[opponent-2].getId();
            submit("ai:"+target+":"+difficulty+":"+damage+":"+durability);
        });
    }

    private void line(GuiGraphicsExtractor g,Component msg,int cy,int color) {
        Astral.label(g,msg,width/2,cy,w-24,Math.clamp(w/410f,1,1.25f),color);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        var v=view();
        art.draw(g,width,height,PageArt.Theme.AI);
        PolishDraw.panel(g,x,y,w,h);
        Astral.label(g,title,width/2,y+15,w-18,Math.clamp(w/275f,1.25f,1.75f),Astral.GOLD);
        int last=bottom-2*(row+5);
        if(v==null || "missing".equals(status)) {
            line(g,text("status."+status),y+h/2-16,Astral.GOLD);
            if(v!=null) line(g,text("missing."+(v.other().isEmpty()?"missing":v.other())),y+h/2+5,Astral.WHITE);
        } else if(registered()) {
            line(g,text("status."+status,v.other()),y+40,Astral.JADE);
            if (v.ticks()>0) {
                int seconds=Math.ceilDiv(v.ticks(),20), cy=(y+43+last)/2-6;
                Astral.label(g,Component.literal(Integer.toString(seconds)),width/2,cy,w-20,2.2f,Astral.GOLD);
                PolishDraw.progress(g,x+w/4,cy+14,w/2,2,(double)seconds/("confirm".equals(status)?15:30),Astral.GOLD);
            }
            line(g,v.ai()?modifiers(v):text(blocked()?"status.blocked":"consent.hint"),last-10,Astral.MUTED);
        } else {
            line(g,blocked()?text("status.blocked"):text("status."+status),body+4,Astral.JADE);
            if(tab==0) {
                int cy=(body+last)/2;
                line(g,text("rules"),cy-7,Astral.WHITE);
                line(g,text("queue.hint"),cy+10,Astral.MUTED);
            } else if(tab==1 && people.isEmpty()) line(g,text("alone"),(body+last)/2+4,Astral.MUTED);
            else if(tab==2) {
                int half=(w-20)/2;
                for(int i=0;i<2;i++) Astral.label(g,text(i==0?"damage":"durability"),
                        x+8+half/2+(half+4)*i,(body+last+10)/2,half-6,1,Astral.GOLD);
            }
        }
        super.extractRenderState(g,mx,my,dt);
    }
}
