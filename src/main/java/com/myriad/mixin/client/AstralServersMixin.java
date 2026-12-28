package com.myriad.mixin.client;

import com.myriad.client.gui.astral.*;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.ServerPresence;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.NetworkServerEntry;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.OnlineServerEntry;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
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
    @Shadow @Final private HeaderAndFooterLayout layout;
    @Shadow protected ServerSelectionList serverSelectionList;
    @Shadow public abstract ServerList getServers();
    @Shadow public abstract void join(ServerData data);
    @Unique private ServerBookmarks myriad$marks;
    @Unique private EditBox myriad$query;
    @Unique private AstralButton myriad$star,myriad$join,myriad$pin,myriad$category,myriad$next;
    @Unique private Button myriad$nativeAdd, myriad$nativeDirect;
    @Unique private AstralButton myriad$add, myriad$direct, myriad$scanButton;
    @Unique private ServerScan myriad$scan;
    @Unique private ServerPane myriad$pane;
    @Unique private int myriad$kind, myriad$refreshTicks;
    @Unique private boolean myriad$failed;
    @Unique private ServerData myriad$last, myriad$drag;
    @Unique private double myriad$startY;
    @Unique private boolean myriad$noMatch;
    protected AstralServersMixin(Component title) { super(title); }
    @Unique private boolean myriad$wide() { return width>=520 && height>=260; }
    @Unique private ServerData myriad$entry() {
        return serverSelectionList.getSelected() instanceof OnlineServerEntry entry?entry.getServerData():null;
    }
    @Unique private static ServerPresence myriad$presence(ServerData data) {
        if(data==null || data.state()!=ServerData.State.SUCCESSFUL) return null;
        return ServerPresence.get(data.players);
    }
    @Inject(method="editServerCallback",at=@At("HEAD"))
    private void myriad$edited(boolean saved,CallbackInfo ci) {
        // Vanilla edits the existing data object. A later ping may omit the entire players section.
        if(saved && myriad$entry()!=null) ServerPresence.forget(myriad$entry().players);
    }
    @Inject(method="removed",at=@At("HEAD"))
    private void myriad$stopScan(CallbackInfo ci) {
        myriad$scan=null;
    }
    @Unique private void myriad$filter() {
        myriad$scan=null;
        if(myriad$kind!=6) {
            myriad$seek(false);
            return;
        }
        // Do not move keyboard focus to the list or select a row as a side effect of discovery.
        serverSelectionList.setFocused(null);
        serverSelectionList.setSelected(null);
        myriad$scan=new ServerScan(myriad$query.getValue(),serverSelectionList);
        myriad$noMatch=myriad$scan.complete() && myriad$scan.found()==0;
    }
    @Unique private void myriad$scanAction() {
        if(myriad$scan==null) return;
        if(myriad$scan.complete()) myriad$seek(false);
        else if(myriad$scan.running()) myriad$scan.pause();
        else myriad$scan.resume();
    }
    @Inject(method="tick",at=@At("TAIL"))
    private void myriad$pollResults(CallbackInfo ci) {
        if(myriad$scan!=null) {
            myriad$scan.tick(serverSelectionList);
            myriad$noMatch=myriad$scan.complete() && myriad$scan.found()==0;
        }
        if(myriad$marks!=null && myriad$noMatch && myriad$kind==5
                && serverSelectionList.getSelected()==null && ++myriad$refreshTicks>=10) {
            myriad$refreshTicks=0;
            myriad$seek(false);
        }
    }
    @Unique private void myriad$seek(boolean next) {
        if(myriad$scan!=null) myriad$scan.pause();
        String filter=myriad$query.getValue().strip().toLowerCase(Locale.ROOT);
        var entries=serverSelectionList.children();
        var candidates=new ArrayList<ServerSelectionList.Entry>();
        for(var entry:entries) {
            if(entry instanceof NetworkServerEntry lan && (myriad$kind==0 || myriad$kind==5)
                    && lan.getServerNarration().getString().toLowerCase(Locale.ROOT).contains(filter)) {
                candidates.add(lan);
            }
            if(!(entry instanceof OnlineServerEntry online) || myriad$kind==5) continue;
            var d=online.getServerData();
            if(!d.name.toLowerCase(Locale.ROOT).contains(filter)) continue;
            if(myriad$kind==1 && !myriad$marks.has(d)) continue;
            if(myriad$kind==2 && (myriad$last==null || !myriad$last.ip.equals(d.ip))) continue;
            if(myriad$kind==6 && myriad$presence(d)==null) continue;
            candidates.add(online);
        }
        if(myriad$kind==3) candidates.sort(Comparator.comparing(
                e->((OnlineServerEntry)e).getServerData().name,String.CASE_INSENSITIVE_ORDER));
        if(myriad$kind==4) candidates.sort(Comparator.comparingLong(e->{
            var d=((OnlineServerEntry)e).getServerData();
            return d.state()==ServerData.State.SUCCESSFUL?d.ping:Long.MAX_VALUE;
        }));
        myriad$noMatch=candidates.isEmpty();
        if(myriad$noMatch) { serverSelectionList.setSelected(null); return; }
        int i=next?candidates.indexOf(serverSelectionList.getSelected())+1:0;
        var choice=candidates.get(i%candidates.size());
        serverSelectionList.setSelected(choice);
        serverSelectionList.setScrollAmount(serverSelectionList.scrollAmount()
                +choice.getY()-serverSelectionList.getY()-5);
    }
    @Unique private void myriad$move(ServerData data,int to) {
        var list=getServers();
        if(data==null || to<0 || to>=list.size()) return;
        int from=0;
        while(from<list.size() && list.get(from)!=data) from++;
        if(from==list.size() || from==to) return;
        int step=Integer.signum(to-from);
        for(int j=from;j!=to;j+=step) list.replace(j,list.get(j+step));
        list.replace(to,data);
        list.save();
        // updateOnlineServers creates new icon holders. Release the discarded ones before rebuilding.
        for(var entry:serverSelectionList.children()) if(entry instanceof OnlineServerEntry online) online.close();
        double scroll=serverSelectionList.scrollAmount();
        serverSelectionList.updateOnlineServers(list);
        serverSelectionList.setSelected(serverSelectionList.children().get(to));
        serverSelectionList.setScrollAmount(to==0?0:scroll);
    }
    @Unique private OnlineServerEntry myriad$at(double x,double y) {
        if(!serverSelectionList.isMouseOver(x,y)) return null;
        return serverSelectionList.getChildAt(x,y).orElse(null) instanceof OnlineServerEntry row?row:null;
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if(myriad$scan!=null) myriad$scan.pause();
        return super.mouseScrolled(x,y,dx,dy);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event,boolean twice) {
        if(myriad$scan!=null && serverSelectionList.isMouseOver(event.x(),event.y())) myriad$scan.pause();
        myriad$drag=null;
        if(myriad$marks!=null && event.button()==0 && !twice) {
            var row=myriad$at(event.x(),event.y());
            // Leave the native join/reorder icon and scrollbar fully in charge of their clicks.
            if(row!=null && event.x()>=row.getContentX()+34 && event.x()<row.getContentRight()) {
                myriad$drag=row.getServerData();
                myriad$startY=event.y();
            }
        }
        return super.mouseClicked(event,twice);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        boolean handled=super.mouseReleased(event);
        var data=myriad$drag;
        myriad$drag=null;
        if(data!=null && event.button()==0 && Math.abs(myriad$startY-event.y())>5) {
            var row=myriad$at(event.x(),event.y());
            if(row!=null) {
                int index=serverSelectionList.children().indexOf(row);
                if(index>=0 && index<getServers().size() && getServers().get(index)==row.getServerData()) {
                    myriad$move(data,index);
                    return true;
                }
            }
        }
        return handled;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float delta) {
        super.extractRenderState(g,x,y,delta);
        if(myriad$drag==null || Math.abs(myriad$startY-y)<=5) return;
        var row=myriad$at(x,y);
        if(row==null || row.getServerData()==myriad$drag) return;
        int edge=y>myriad$startY?row.getContentBottom():row.getContentY();
        int line=Math.clamp(edge,serverSelectionList.getY(),serverSelectionList.getBottom()-2);
        g.fill(row.getContentX(),line,row.getContentRight(),line+2,JADE);
    }
    @Unique private Button myriad$native(String key) {
        var label=Component.translatable(key);
        for(var child:children()) if(child instanceof Button button && label.equals(button.getMessage())) return button;
        return null;
    }
    @Unique private AstralButton myriad$shortcut(Button target) {
        if(target==null) return null;
        return addRenderableWidget(new AstralButton(0,0,120,20,target.getMessage(),false,()->{
            if(target.active && target.visible) target.onPress(new KeyEvent(257,0,0));
        }));
    }
    @Inject(method="init",at=@At("TAIL"))
    private void myriad$tools(CallbackInfo ci) {
        myriad$marks=null;
        myriad$scan=null;
        myriad$query=null;
        myriad$drag=null;
        if(!enabled() || !Option.UI_LISTS.on()) return;
        layout.visitWidgets(widget -> {
            if (widget instanceof Button.Plain action) AstralButton.style(action);
            if (widget instanceof net.minecraft.client.gui.components.StringWidget title) {
                title.setMessage(heading(title.getMessage()).copy().withColor(GOLD));
            }
        });
        myriad$kind=0;
        myriad$noMatch=false;
        myriad$nativeAdd=myriad$native("selectServer.add");
        myriad$nativeDirect=myriad$native("selectServer.direct");
        myriad$add=myriad$shortcut(myriad$nativeAdd);
        myriad$direct=myriad$shortcut(myriad$nativeDirect);
        myriad$marks=new ServerBookmarks();
        myriad$last=ReturnTargets.server(minecraft);
        myriad$query=addRenderableWidget(new EditBox(font,7,7,Math.min(186,width/4),18,text("search_server")));
        myriad$query.setHint(text("search_server"));
        myriad$query.setResponder(q->myriad$filter());
        myriad$category=addRenderableWidget(new AstralButton(width-width/4-40,7,width/4,18,
                text("filter0").copy().append(" ▾"),false,()-> Dropdown.open(myriad$category,7,myriad$kind,
                i -> text("filter" + i), i -> {
                    myriad$kind = i;
                    myriad$category.setMessage(text("filter" + i).copy().append(" ▾"));
                    myriad$filter();
                })));
        myriad$next=addRenderableWidget(new AstralButton(width-36,7,30,18,Component.literal("›"),false,()->myriad$seek(true)));
        myriad$scanButton=addRenderableWidget(new AstralButton(0,0,120,18,text("server_probe_pause"),false,this::myriad$scanAction));
        myriad$scanButton.visible=false;
        myriad$star=addRenderableWidget(new AstralButton(0,0,80,18,text("favorite"),false,()->myriad$failed=!myriad$marks.toggle(myriad$entry())));
        myriad$join=addRenderableWidget(new AstralButton(0,0,80,18,Component.translatable("selectServer.select"),false,()->{
            var d=myriad$entry();
            if(d!=null) join(d);
            else if(serverSelectionList.getSelected() instanceof NetworkServerEntry lan) lan.join();
        }));
        myriad$pin=addRenderableWidget(new AstralButton(0,0,80,18,text("pin"),false,()->myriad$move(myriad$entry(),0)));
        myriad$pin.setTooltip(Tooltip.create(text("server_drag")));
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
        myriad$pane=null;
        myriad$join.visible=wide;
        if(myriad$add!=null) myriad$add.visible=false;
        if(myriad$direct!=null) myriad$direct.visible=false;
        int top=layout.getHeaderHeight(), h=layout.getContentHeight();
        serverSelectionList.updateSizeAndPosition(wide?listWidth:width,wide?h:h-24,0,top);
        if(!wide) {
            myriad$scanButton.setRectangle(107,18,width-112,top+h-21);
            myriad$star.setRectangle(52,18,width-112,top+h-21);
            myriad$pin.setRectangle(52,18,width-57,top+h-21);
            return;
        }
        var p=myriad$pane=ServerPane.of(listWidth+4,top,width-listWidth-12,h-3);
        int left=p.left()+p.inset(), right=left+p.room()-p.half(), unit=p.unit(18);
        myriad$scanButton.setRectangle(p.room(),unit,left,p.emptyY());
        myriad$star.setRectangle(p.half(),unit,left,p.actionsY());
        myriad$pin.setRectangle(p.half(),unit,right,p.actionsY());
        if(myriad$direct!=null) myriad$direct.setRectangle(p.half(),unit,left,p.emptyY());
        if(myriad$add!=null) myriad$add.setRectangle(p.half(),unit,right,p.emptyY());
    }
    @Unique private Component myriad$badge(ServerPresence presence) {
        return text("server_badge",presence.mode().equals("unavailable")?text("server_unavailable"):presence.mode());
    }
    @Unique private Component myriad$summary(ServerPresence presence) {
        return text("server_count",presence.lobby(),presence.matches());
    }
    @Unique private Component myriad$empty() {
        if(serverSelectionList.getSelected() instanceof NetworkServerEntry lan) return lan.getServerNarration();
        if(myriad$scan!=null && !myriad$noMatch)
            return text("server_probe",myriad$scan.checked(),myriad$scan.total(),myriad$scan.found());
        if(myriad$noMatch) return text("server_none");
        return text(getServers().size()==0?"empty_server":"select_server");
    }
    @Unique private void myriad$emptyPane(GuiGraphicsExtractor g,ServerPane p,boolean lan) {
        int cx=p.center(),cy=p.top()+p.height()*52/100;
        int size=p.emptyIcon();
        image(g,"sigil",cx-size/2,p.top()+p.height()*16/100,size,size);
        label(g,heading(myriad$empty()),cx,cy,p.room(),1.52f*p.scale(),GOLD);
        String hint=myriad$scanButton.visible?"server_probe_hint":lan || (getServers().size()>0 && !myriad$noMatch)?"server_choose_hint":
                myriad$noMatch?"server_search_hint":"server_new_hint";
        label(g,body(text(hint)),cx,p.top()+p.height()*62/100,p.room(),p.scale(),MUTED);
    }
    @Unique private void myriad$compact(GuiGraphicsExtractor g,ServerData d,ServerPresence presence,
                                       boolean ping,Component elapsed) {
        int room=width-120, cy=serverSelectionList.getBottom()+12;
        Component message;
        if(d==null) message=myriad$empty();
        else if(myriad$failed) message=Component.translatable("myriad.options.failed");
        else if(presence!=null) message=myriad$badge(presence).copy().append("  ").append(myriad$summary(presence));
        else if(ping && d.version!=null) message=d.version.copy().append("  ").append(elapsed);
        else message=d.status==null?Component.literal(d.name):d.status;
        label(g,message,room/2+4,cy,room,1,myriad$failed?RED:presence==null?WHITE:JADE);
    }
    @Override public void extractBackground(GuiGraphicsExtractor g,int x,int y,float delta) {
        if(myriad$marks==null) { super.extractBackground(g,x,y,delta); return; }
        var d=myriad$entry();
        var presence=myriad$presence(d);
        scene(g,presence==null?"title":"lobby",width,height);
        g.fill(0,0,width,height,0xce080f20);
        var p=myriad$pane;
        boolean lan=serverSelectionList.getSelected() instanceof NetworkServerEntry;
        boolean scanning=myriad$scan!=null && d==null && !lan && !myriad$noMatch;
        myriad$scanButton.visible=scanning;
        if(scanning) myriad$scanButton.setMessage(text(myriad$scan.complete()?"server_probe_found":
                myriad$scan.running()?"server_probe_pause":"server_probe_more"));
        myriad$next.active=myriad$scan==null || myriad$scan.found()>0;
        boolean empty=p!=null && d==null && !lan && !scanning;
        if(myriad$add!=null) myriad$add.visible=empty && myriad$nativeAdd.active && myriad$nativeAdd.visible;
        if(myriad$direct!=null) myriad$direct.visible=empty && myriad$nativeDirect.active && myriad$nativeDirect.visible;
        myriad$star.visible=myriad$pin.visible=!scanning && (p==null || d!=null);
        myriad$join.visible=p!=null && (d!=null || lan);
        myriad$star.active=d!=null;
        myriad$join.active=d!=null || lan;
        myriad$pin.active=d!=null && getServers().size()>0 && getServers().get(0)!=d;
        myriad$star.setMessage(text(myriad$marks.has(d)?"unfavorite":"favorite"));
        boolean ping=d!=null && d.state()==ServerData.State.SUCCESSFUL;
        Component elapsed=ping?Component.literal(d.ping+" ms"):Component.empty();
        if(p==null) { myriad$compact(g,d,presence,ping,elapsed); return; }
        int left=p.left()+p.inset(), right=left+p.room(), cx=p.center(), top=p.top();
        float scale=p.scale();
        panel(g,p.left(),top,p.width(),p.height());
        myriad$join.setRectangle(p.room(),p.unit(20),left,lan?p.emptyY():p.joinY());
        if(d==null) {
            myriad$emptyPane(g,p,lan);
            return;
        }
        int extra=p.banner();
        if(presence!=null && extra>0) {
            int imageH=p.room()*9/16, edge=top+p.unit(28)+extra;
            g.enableScissor(left,top+p.inset(),right,edge);
            image(g,"lane",left,top+p.unit(18)+(extra-imageH)/2,p.room(),imageH);
            g.disableScissor();
            g.fillGradient(left,top+p.inset(),right,edge,0x30091120,0xed091120);
        }
        var icon=((ServerIconAccessor)serverSelectionList.getSelected()).myriad$serverIcon();
        int size=p.unit(extra>=p.unit(28)?32:18), nameY=top+p.unit(18)+extra;
        if(!icon.isClosed()) {
            g.blit(RenderPipelines.GUI_TEXTURED,icon.textureLocation(),left,nameY-size/2,0,0,size,size,size,size);
        }
        label(g,heading(Component.literal(d.name)),cx+size/2,nameY,p.room()-size-p.unit(6),1.5f*scale,GOLD);
        int bottom=p.versionY();
        if(presence!=null) {
            image(g,"mark",left,bottom-p.unit(34),p.unit(16),p.unit(16));
            label(g,myriad$badge(presence),cx+p.unit(9),bottom-p.unit(26),p.room()-p.unit(24),scale,JADE);
            label(g,myriad$summary(presence),cx,bottom-p.unit(13),p.room(),scale,WHITE);
        }
        if(d.motd!=null) {
            int first=nameY+size/2+p.unit(6);
            int rows=(bottom-p.unit(presence==null?7:36)-first)/p.unit(10);
            int row=0;
            g.pose().pushMatrix().translate(left,first).scale(scale,scale);
            for(var line:font.split(d.motd,(int)(p.room()/scale))) {
                if(row>=rows) break;
                g.text(font,line,0,row++*10,WHITE,false);
            }
            g.pose().popMatrix();
        }
        if(d.version!=null && (ping || d.state()==ServerData.State.INCOMPATIBLE)) {
            label(g,d.version,cx,bottom,p.room(),scale,MUTED);
        }
        int statusRoom=ping || myriad$failed?p.half():p.room(), statusY=bottom+p.unit(13);
        if(d.status!=null) label(g,d.status,left+statusRoom/2,statusY,statusRoom,scale,WHITE);
        if(myriad$failed) label(g,Component.translatable("myriad.options.failed"),right-p.half()/2,statusY,p.half(),scale,RED);
        else if(ping) label(g,elapsed,right-p.half()/2,statusY,p.half(),scale,JADE);
    }
}
