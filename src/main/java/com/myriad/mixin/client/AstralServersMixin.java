package com.myriad.mixin.client;

import com.myriad.client.gui.astral.*;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.OnlineServerEntry;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import static com.myriad.client.gui.astral.Astral.*;

/** Preserve native discovery, server editing, join permissions, row indices, and LAN entries. */
@Mixin(JoinMultiplayerScreen.class)
abstract class AstralServersMixin extends Screen {
    @Shadow protected ServerSelectionList serverSelectionList;
    @Shadow public abstract ServerList getServers();
    @Shadow public abstract void join(ServerData data);
    @Unique private ServerBookmarks myriad$marks;
    @Unique private EditBox myriad$query;
    @Unique private AstralButton myriad$star,myriad$join,myriad$pin,myriad$category,myriad$next;
    @Unique private int myriad$kind;
    @Unique private boolean myriad$failed;
    @Unique private ServerData myriad$last;
    protected AstralServersMixin(Component title) { super(title); }
    @Unique private boolean myriad$wide() { return width>=520 && height>=260; }
    @Unique private ServerData myriad$entry() {
        return serverSelectionList.getSelected() instanceof OnlineServerEntry entry?entry.getServerData():null;
    }
    @Unique private void myriad$seek(boolean next) {
        String filter=myriad$query.getValue().strip().toLowerCase(Locale.ROOT);
        var entries=serverSelectionList.children();
        var candidates=new ArrayList<OnlineServerEntry>();
        for(var entry:entries) if(entry instanceof OnlineServerEntry online) {
            var d=online.getServerData();
            if(!d.name.toLowerCase(Locale.ROOT).contains(filter)) continue;
            if(myriad$kind==1 && !myriad$marks.has(d)) continue;
            if(myriad$kind==2 && (myriad$last==null || !myriad$last.ip.equals(d.ip))) continue;
            candidates.add(online);
        }
        if(myriad$kind==3) candidates.sort(Comparator.comparing(e->e.getServerData().name,String.CASE_INSENSITIVE_ORDER));
        if(myriad$kind==4) candidates.sort(Comparator.comparingLong(e->e.getServerData().ping<0?Long.MAX_VALUE:e.getServerData().ping));
        if(candidates.isEmpty()) { serverSelectionList.setSelected(null); return; }
        int i=next?candidates.indexOf(serverSelectionList.getSelected())+1:0;
        var choice=candidates.get(i%candidates.size());
        serverSelectionList.setSelected(choice);
        serverSelectionList.setScrollAmount(0);
        serverSelectionList.setScrollAmount(serverSelectionList.getRowTop(entries.indexOf(choice))-serverSelectionList.getY()-5);
    }
    @Unique private void myriad$pin() {
        var d=myriad$entry();
        if(d==null) return;
        var list=getServers();
        int i=0;
        while(i<list.size() && list.get(i)!=d) i++;
        if(i==list.size() || i==0) return;
        for(int j=i;j>0;j--) list.replace(j,list.get(j-1));
        list.replace(0,d);
        list.save();
        serverSelectionList.updateOnlineServers(list);
        serverSelectionList.setScrollAmount(0);
        serverSelectionList.setSelected(serverSelectionList.children().getFirst());
    }
    @Inject(method="init",at=@At("TAIL"))
    private void myriad$tools(CallbackInfo ci) {
        if(!enabled() || !Option.UI_LISTS.on()) return;
        myriad$marks=new ServerBookmarks();
        myriad$last=ReturnTargets.server(minecraft);
        myriad$query=addRenderableWidget(new EditBox(font,7,7,Math.min(186,width/4),18,text("search_server")));
        myriad$query.setHint(text("search_server"));
        myriad$query.setResponder(q->myriad$seek(false));
        myriad$category=addRenderableWidget(new AstralButton(width-width/4-40,7,width/4,18,text("filter0"),false,()->{
            myriad$kind=(myriad$kind+1)%5;
            myriad$category.setMessage(text("filter"+myriad$kind));
            myriad$seek(false);
        }));
        myriad$next=addRenderableWidget(new AstralButton(width-36,7,30,18,Component.literal("›"),false,()->myriad$seek(true)));
        myriad$star=addRenderableWidget(new AstralButton(0,0,80,18,text("favorite"),false,()->myriad$failed=!myriad$marks.toggle(myriad$entry())));
        myriad$join=addRenderableWidget(new AstralButton(0,0,80,18,Component.translatable("selectServer.select"),true,()->{
            var d=myriad$entry();
            if(d!=null) join(d);
        }));
        myriad$pin=addRenderableWidget(new AstralButton(0,0,80,18,text("pin"),false,this::myriad$pin));
        myriad$arrange();
    }
    @Inject(method="repositionElements",at=@At("TAIL"))
    private void myriad$resize(CallbackInfo ci) {
        if(myriad$query!=null) {
            myriad$query.setWidth(Math.min(186,width/4));
            myriad$category.setRectangle(width/4,18,width-width/4-40,7);
            myriad$next.setX(width-36);
            myriad$arrange();
        }
    }
    @Unique private void myriad$arrange() {
        int listWidth=Math.max(330,width*57/100);
        boolean wide=myriad$wide();
        myriad$pin.visible=myriad$join.visible=myriad$star.visible=wide;
        if(!wide) return;
        serverSelectionList.setWidth(listWidth);
        serverSelectionList.setX(0);
        int w=width-listWidth-30;
        myriad$star.setRectangle(w/2-2,18,listWidth+12,height-111);
        myriad$pin.setRectangle(w/2-2,18,listWidth+15+w/2,height-111);
        myriad$join.setRectangle(w,20,listWidth+12,height-90);
    }
    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float delta) {
        if(myriad$marks==null) { super.extractBackground(g,x,y,delta); return; }
        scene(g,"title",width,height);
        g.fill(0,0,width,height,0xce080f20);
        if(!myriad$wide()) return;
        int l=serverSelectionList.getWidth()+4,w=width-l-8,h=height-96;
        panel(g,l,33,w,h);
        var d=myriad$entry();
        myriad$star.active=myriad$pin.active=myriad$join.active=d!=null;
        if(d==null) {
            label(g,text(getServers().size()==0?"empty_server":"select_server"),l+w/2,33+h/2-18,w-18,1,MUTED);
            return;
        }
        myriad$star.setMessage(text(myriad$marks.has(d)?"unfavorite":"favorite"));
        label(g,heading(Component.literal(d.name)),l+w/2,50,w-18,Math.min(2f,w/150f),GOLD);
        if(d.motd!=null) {
            int row=0;
            for(var line:font.split(d.motd,w-22)) {
                if(row>=Math.min(4,(h-121)/10)) break;
                g.text(font,line,l+11,66+row++*10,WHITE,false);
            }
        }
        int yb=height-150;
        if(d.version!=null) label(g,d.version,l+w/2,yb,w-20,1,MUTED);
        if(d.status!=null) label(g,d.status,l+w/2,yb+13,w-20,1,WHITE);
        if(myriad$failed) label(g,Component.translatable("myriad.options.failed"),l+w/2,yb+26,w-20,1,RED);
        else if(d.ping>0) label(g,Component.literal(d.ping+" ms"),l+w/2,yb+26,w-20,1,JADE);
    }
}
