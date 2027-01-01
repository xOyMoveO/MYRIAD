package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.network.LobbyNetworking;
import com.myriad.network.Packets;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Read-only summary. Enter still uses the normal server-side spectator admission. */
public final class WatchScreen extends PanelScreen {
    private static long next;
    private final Screen parent;
    private final long request=++next;
    private LobbyNetworking.WatchInfo info;
    private PolishButton watch;
    private int frame, x, y, w;
    private PolishButton back;
    private int panelHeight;
    private boolean waiting;
    private long sentAt;

    WatchScreen(Screen parent) {
        super(Component.translatable("lobby.myriad.spectate"), PanelAudio.Scene.LOBBY);
        this.parent=parent;
    }
    private static Component label(String key,Object... args) { return Component.translatable("myriad.watch."+key,args); }
    @Override public void onClose() { minecraft.gui.setScreen(parent); }
    @Override protected void buildPanel() {
        x=Math.max(12,(width-396)/2);
        w=width-2*x;
        y=(height-196)/2;
        back=place("back",ui.button(x+10,y+164,w/3,21,Component.translatable("gui.back"),PolishButton.Kind.SECONDARY,this::onClose));
        watch=place("watch",ui.button(x+w/2,y+164,w/2-10,21,title,PolishButton.Kind.PRIMARY,()->{
            if (info!=null && info.seconds()>=0 && !waiting) {
                waiting=true; sentAt=MenuMotion.nowMs();
                watch.setMessage(RoomClient.t("pending"));
                watch.active=false;
                LobbyClient.send("spectate","");
            }
        }));
        watch.active=false;
        info=null; sizeToContent();
        refresh();
    }
    private void sizeToContent() {
        boolean live=info!=null && info.seconds()>=0;
        panelHeight=live?(info.roles().size()>2?178:148):119;
        y=(height-panelHeight)/2;
        back.setY(y+panelHeight-32);
        watch.setY(back.getY());
        back.setWidth(live?w/3:w-20);
        watch.visible=live;
    }
    private void refresh() { Packets.sendToServer(new LobbyNetworking.Action("watch_info","",request)); }
    public void receive(LobbyNetworking.WatchInfo result) {
        if (result.request()!=request) return;
        info=result; sizeToContent();
        watch.active=!waiting && result.seconds()>=0;
    }
    @Override public void tick() {
        var s=LobbyClient.snapshot();
        if (s==null || s.participant() || "watching".equals(s.reason())) { minecraft.gui.setScreen(null); return; }
        if (waiting && MenuMotion.nowMs()-sentAt>=5000) {
            waiting=false; watch.setMessage(Component.translatable("lobby.myriad.retry")); refresh();
        } else if (!waiting && ++frame%20==0) refresh();
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        art.draw(g,width,height,PageArt.Theme.REPORT);
        panel(g,x,y,w,panelHeight);
        text(g,title,x+12,y+12,w-24,GOLD);
        var status=info==null?Component.translatable("lobby.myriad.sync"):info.seconds()<0?label("none")
                :label("live",info.seconds()/60,String.format(java.util.Locale.ROOT,"%02d",info.seconds()%60));
        wrapped(g,status,x+12,y+36,w-24,24,JADE);
        if(info!=null && info.seconds()>=0) {
            var roster=info.roles().stream().map(CharacterType::byId).filter(java.util.Objects::nonNull)
                    .map(t->Component.translatable(t.nameKey()).getString()).collect(Collectors.joining("  ·  "));
            wrapped(g,roster.isBlank()?label("unknown"):Component.literal(roster),x+12,y+65,w-24,54,TEXT);
        }
        wrapped(g,label("rule"),x+12,y+panelHeight-62,w-24,28,MUTED);
        super.extractRenderState(g,mx,my,dt);
    }
}
