package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.*;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.network.RoomProtocol.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.RoomClient.t;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Every secondary operation is a separate focus scope, never clickable through a modal. */
public final class RoomScreen extends PanelScreen {
    private enum Page { SEATS, ACTIONS, SIZE, MAP, FILL, APPLY, CONFIRM, INVITE, SHUFFLE, REQUEST, SETTINGS, PRESETS, ADMIN }
    private Page page=Page.SEATS;
    private record Step(Page page,String focus) {}
    private final Deque<Step> trail=new ArrayDeque<>();
    private View state;
    private int x,y,w,h,col,row,unit,bar,top,slot=-1,moving=-1,pressed=-1,choice;
    private double px,py;
    private boolean drag,previewCloud;
    private long opened=MenuMotion.nowMs(),token;
    private final long[] pulses=new long[6];
    private final HallButton[] cards=new HallButton[6];
    private String target="",question="";
    private RoomPlayerPicker picker;
    private long inviteReceipt;
    private boolean sentToAll;
    private Runnable commit;
    private Component targetLabel=Component.empty();
    private AiDifficulty level=AiDifficulty.DEFAULT;
    private Component heading,detail;
    public RoomScreen() { super(t("title"),PanelAudio.Scene.LOBBY); }
    private void go(Page next) {
        if (next==Page.ADMIN || next==Page.INVITE) target="";
        if (next==Page.SEATS) trail.clear();
        else if (next!=page) trail.push(new Step(page,focusedAction()));
        display(next);
    }
    private void display(Page next) {
        RoomClient.error=""; page=next; pressed=-1; drag=false; opened=MenuMotion.nowMs(); rebuildWidgets();
        if (next!=Page.SEATS && minecraft.getLastInputType().isKeyboard()) focusAction("cancel");
    }
    private void back() { moving=-1; go(Page.SEATS); }
    @Override public void onClose() {
        if (!trail.isEmpty()) {
            var step=trail.pop();
            display(step.page());
            if (step.focus()!=null && !Set.of("kick","disband","close","confirm","leave","remove").contains(step.focus())
                    && minecraft.getLastInputType().isKeyboard()) focusAction(step.focus());
        } else if (page!=Page.SEATS || moving>=0) back();
        else minecraft.gui.setScreen(new LobbyScreen());
    }
    void acknowledged(Op op) {
        if (op==Op.INVITE || op==Op.INVITE_ALL) {
            inviteReceipt=MenuMotion.nowMs()+3000;
            sentToAll=op==Op.INVITE_ALL;
        }
        if (op==Op.PREVIEW) go(Page.SHUFFLE);
        else {
            if (state!=null) for (int i=0;i<RoomClient.view.seats().size();i++)
                if (i>=state.seats().size() || !state.seats().get(i).equals(RoomClient.view.seats().get(i)))
                    pulses[i]=MenuMotion.nowMs();
            back();
        }
    }
    @Override public void tick() {
        var next=RoomClient.view;
        if (next==null || state==null || next.room()!=state.room()) {
            if (!LobbyClient.drafting() && !com.myriad.client.duel.DuelClient.active())
                minecraft.gui.setScreen(new LobbyScreen());
            return;
        }
        if (picker!=null) { picker.tick(); updateTarget(); }
        if (next.equals(state)) return;
        if (page==Page.REQUEST) {
            var current=RoomClient.prompt();
            if (current==null || current.token()!=token) { back(); RoomClient.error="expired"; return; }
            heading=RoomClient.promptText(current);
            state=next;
            return;
        }
        if (next.revision()!=state.revision()) {
            for (int i=0;i<next.seats().size();i++) if (i>=state.seats().size()
                    || !state.seats().get(i).equals(next.seats().get(i))) pulses[i]=MenuMotion.nowMs();
            boolean interrupted=page!=Page.SEATS;
            back();
            if (interrupted) RoomClient.error="changed";
        } else if (next.prompts().isEmpty()!=state.prompts().isEmpty()
                || !next.prompts().isEmpty() && next.prompts().getFirst().token()!=state.prompts().getFirst().token()
                || !next.blocked().equals(state.blocked())
                || next.admin()!=state.admin() || next.create()!=state.create()) rebuildWidgets();
        else state=next;
    }
    private void send(Op op,int from,int to,String v) {
        if (state.room()!=RoomClient.view.room() || state.revision()!=RoomClient.view.revision()) {
            back(); RoomClient.error="changed"; return;
        }
        if ((op==Op.ACCEPT || op==Op.DECLINE || op==Op.WITHDRAW) && (RoomClient.prompt()==null || RoomClient.prompt().token()!=token)) {
            back(); RoomClient.error="expired"; return;
        }
        RoomClient.submit(op,from,to,v);
    }
    private void send(Op op) { send(op,-1,-1,""); }
    private PolishButton button(String key,int left,int cy,int wide,Kind kind,Runnable press) {
        return place(key,ui.button(left,cy,wide,unit,t(key),kind,()->{ if (RoomClient.pending==0) press.run(); }));
    }
    private void confirm(String message,Runnable yes) { confirm(message,t("irreversible"),yes); }
    private void confirm(String message,Component target,Runnable yes) {
        question=message; targetLabel=target; commit=yes; go(Page.CONFIRM);
    }
    private int own() {
        if (minecraft.player!=null) for (int i=0;i<state.seats().size();i++)
            if (minecraft.player.getUUID().equals(state.seats().get(i).id())) return i;
        return -1;
    }
    @Override protected void buildPanel() {
        state=RoomClient.view;
        if (state==null) return;
        Arrays.fill(cards,null); needsTarget.clear(); picker=null;
        w=Math.min(width-16,Math.min(840,height*2)); h=Math.min(height-12,380);
        if (state.room()!=0 && page==Page.SEATS && !state.host()) h=Math.min(h,332);
        x=(width-w)/2; y=(height-h)/2;
        unit=Math.clamp(h/14,17,23); col=(w-30)/3; bar=y+h-unit-9;
        top=y+unit+34; row=(bar-unit-26-top)/3;
        heading=title; detail=Component.empty();
        if (page!=Page.SEATS || state.room()==0) { actions(); fitDialog(); return; }
        button("lobby",x+8,y+7,Math.min(85,w/4),Kind.SECONDARY,this::onClose);
        button("settings",x+w-8-Math.min(85,w/4),y+7,Math.min(85,w/4),Kind.TAB,()->go(Page.SETTINGS));
        int n=state.seats().size()/2;
        if (state.duel()) {
            h=Math.min(h,unit*3+171); y=(height-h)/2; bar=y+h-unit-9;
            top=y+unit+34; row=(bar-unit-26-top)/3;
            for (var child:children()) if (child instanceof net.minecraft.client.gui.components.AbstractWidget widget)
                widget.setY(y+7);
        }
        for (int i=0;i<n*2;i++) {
            int k=i, left=i<n?x+8:x+w-col-8;
            int cardHeight=n==1?Math.min(row*2,72):n==2?Math.min(row*3/2,96):row;
            int cy=top+(3*row-n*cardHeight)/2+(i%n)*cardHeight;
            var s=state.seats().get(i);
            cards[i]=place("seat"+i,new HallButton(left,cy,col,cardHeight-3,name(s),false,()->select(k)) {
                @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
                    backdrop(g,ButtonSkin.Face.CARD,moving==k || drag && isHovered());
                    int accent=k<n?0xff76c9ff:0xffff9488;
                    int w=getWidth(),h=getHeight();
                    var current=state.seats().get(k);
                    if (isHoveredOrFocused() && !current.equals(s)) setTooltip(Tooltip.create(tooltip(current)));
                    float progress=MenuMotion.openProgress(pulses[k]);
                    int inset=(int)((1-progress)*6);
                    g.fill(left+2,cy+3,left+4,cy+h-3,accent);
                    if ((drag && pressed!=k || moving>=0 && moving!=k) && (state.host() || current.bot()==null))
                        g.outline(left+2,cy+2,w-4,h-4,current.human()?GOLD:JADE);
                    if (progress<1) g.outline(left+1,cy+1,w-2,h-2,JADE);
                    if (current.empty()) {
                        Astral.label(g,t("vacant"),left+w/2,cy+h/2,w-10,1, MUTED); return;
                    }
                    int size=Math.min(Math.min(38,h-8),w/4);
                    int yy=cy+(h-size)/2;
                    if (current.human()) {
                        var info=minecraft.getConnection().getPlayerInfo(current.id());
                        PlayerFaceExtractor.extractRenderState(g,info==null?DefaultPlayerSkin.get(current.id()):info.getSkin(),left+7,yy,size);
                    } else {
                        var hero=CharacterType.byId(current.bot().hero());
                        if (hero!=null) CharacterPortrait.draw(g,hero,left+7,yy,size,1);
                        else {
                            g.fill(left+7,yy,left+7+size,yy+size,0x88203e55);
                            Astral.label(g,Component.literal("?"),left+7+size/2,cy+h/2,size,1.4f,GOLD);
                        }
                    }
                    int textX=left+size+10+inset,span=w-size-15-inset;
                    var status=status(current);
                    int tint=current.offline()>0 || current.away()?DANGER:current.ready()?JADE:MUTED;
                    SeatMarks.name(g,name(current),textX+span/2,cy+h/2-6,span,1,
                            state.owner().equals(current.id())?SeatMarks.HOST:null,
                            current.bot()!=null?SeatMarks.BOT:null,
                            current.offline()>0?SeatMarks.OFFLINE:current.away()?SeatMarks.AWAY:null,
                            current.bot()!=null && !current.bot().assist().isDefault()?SeatMarks.ASSIST:null);
                    Astral.label(g,status,textX+span/2,cy+h/2+6,span,1,tint);
                    if (current.ready()) g.fill(left+6,cy+h-3,left+6+(int)((w-12)*progress),cy+h-2,JADE);
                }
            });
            cards[i].setTooltip(Tooltip.create(tooltip(s)));
        }
        int middle=width/2-col/2;
        int mapH=state.duel() ? 3*row-unit-8 : 3*row-2*unit-12;
        place("map",new HallButton(middle,top,col,mapH,RoomClient.map(state),false,()->{
            if (state.host() && state.paired() && !state.duel()) { previewCloud=state.cloud();go(Page.MAP); }
        }) {
            @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
                backdrop(g,ButtonSkin.Face.CARD,false);
                LobbyScreen.landscape(g,state.duel()?"1v1":state.cloud()?"cloudforge":"3v3",middle+3,top+3,col-6,mapH-6);
                g.fillGradient(middle+3,top+4,middle+col-3,top+mapH-3,0x00091c2f,0xf8051224);
                Astral.label(g,RoomClient.map(state),middle+col/2,top+mapH-13,col-8,1.1f,TEXT);
                if (active) Astral.label(g,t("changeMap"),middle+col/2,top+12,col-10,1,GOLD);
            }
        }).active=state.host() && state.paired() && !state.duel();
        if (!state.duel()) {
            boolean rfOn = state.realmfall();
            String rfWorld = rfOn && state.realmfallWorld() != null ? state.realmfallWorld() : "";
            String rfKey = !rfOn ? "realmfallOff" : switch (rfWorld) {
                case "sky_normal" -> "realmfallOnSkyNormal";
                case "sky_strong" -> "realmfallOnSkyStrong";
                default -> "realmfallOnRandom";
            };
            String rfHint = !rfOn ? "realmfallOffHint" : switch (rfWorld) {
                case "sky_normal" -> "realmfallOnSkyNormalHint";
                case "sky_strong" -> "realmfallOnSkyStrongHint";
                default -> "realmfallOnRandomHint";
            };
            var rf=button(rfKey,middle,top+mapH+4,col,Kind.TAB,()->send(Op.REALMFALL,rfOn?0:1,-1,""));
            rf.active=state.host();
            rf.setTooltip(Tooltip.create(t(rfHint)));
            var bot=state.takeover();
            var b=button("takeover",middle,top+3*row-unit-3,col,Kind.TAB,()->edit(-1));
            b.setMessage(t("takeoverLevel",bot==null?t("off"):difficulty(bot.difficulty())));
            b.setTooltip(Tooltip.create(bot==null?t("off"):t("takeover").copy().withColor(GOLD)
                    .append("  ").append(difficulty(bot.difficulty()).copy().withColor(JADE)).append(breakdown(bot,false))));
        } else if (own()>=0) button(state.seats().get(own()).watch()?"watchOn":"watchOff",
                middle,top+3*row-unit-3,col,Kind.TAB,()->send(Op.WATCH));
        int tools=bar-unit-20;
        if (state.host()) {
            int count=state.duel()?3:4,wide=(w-16-(count-1)*4)/count;
            button("invite",x+8,tools,wide,Kind.SECONDARY,()->go(Page.INVITE)).active=!state.full();
            button("fill",x+12+wide,tools,wide,Kind.SECONDARY,()->go(Page.FILL));
            button("shuffle",x+16+2*wide,tools,wide,Kind.SECONDARY,()->send(Op.PREVIEW));
            if (!state.duel()) button("size",x+20+3*wide,tools,wide,Kind.SECONDARY,()->go(Page.SIZE));
        } else if (!state.member() && !LobbyClient.party().members().isEmpty())
            button("team",x+8,tools,col,Kind.SECONDARY,()->send(Op.TEAM));
        if (state.member()) button(state.host()?"disband":"leave",x+8,bar,col,Kind.DANGER,
                ()->confirm(state.host()?"disbandHint":"leaveHint",state.host()?t("disbandPeople",RoomClient.map(state),
                        state.seats().stream().filter(Seat::human).count()+(own()<0?1:0)):RoomClient.summary(),()->send(Op.LEAVE)));
        if (moving>=0) button("cancel",middle,bar,col,Kind.SECONDARY,this::back);
        else if (RoomClient.prompt()!=null) button(RoomClient.prompt().kind().equals("SENT")?"sent":"requests",middle,bar,col,Kind.TAB,()->go(Page.REQUEST));
        else if (state.member() && own()<0) detail=t("organizer");
        int right=x+w-col-8;
        if (state.host()) {
            button("start",right,bar,col,Kind.PRIMARY,()->send(Op.START)).active=state.blocked().isEmpty();
            primary("start");
        } else if (state.member()) {
            boolean ready=state.seats().get(own()).ready();
            button(ready?"unready":"ready",right,bar,col,Kind.PRIMARY,()->send(Op.READY,ready?0:1,-1,""));
            primary(ready?"unready":"ready");
        } else {
            button("quick",right,bar,col,Kind.PRIMARY,()->send(Op.JOIN)).active=!state.full();
            primary("quick");
        }
    }
    private void edit(int i) { minecraft.gui.setScreen(new RoomEditor(this,state,i)); }
    private void select(int i) {
        if (RoomClient.pending!=0) return;
        if (moving>=0) {
            if (moving==i) back(); else send(Op.MOVE,moving,i,"");
            return;
        }
        slot=i;
        var s=state.seats().get(i);
        if (s.empty() && !state.member()) send(Op.JOIN,i,-1,"");
        else if (s.empty() && !state.host()) send(Op.MOVE,own(),i,"");
        else go(Page.ACTIONS);
    }
    private int hit(double mx,double my) {
        for (int i=0;i<cards.length;i++) if (cards[i]!=null && cards[i].isMouseOver(mx,my)) return i;
        return -1;
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean twice) {
        int hit=hit(e.x(),e.y());
        if (hit>=0 && e.button()==com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && moving<0) {
            pressed=hit; px=e.x(); py=e.y(); setFocused(cards[hit]); return true;
        }
        return super.mouseClicked(e,twice);
    }
    @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy) {
        if (pressed<0) return super.mouseDragged(e,dx,dy);
        if (!state.seats().get(pressed).empty() && (state.host() || pressed==own())
                && Math.hypot(e.x()-px,e.y()-py)>4) drag=true;
        return true;
    }
    @Override public boolean mouseReleased(MouseButtonEvent e) {
        if (pressed<0) return super.mouseReleased(e);
        int i=pressed, where=hit(e.x(),e.y());
        pressed=-1;
        boolean moved=drag; drag=false;
        if (e.button()!=com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) return true;
        if (moved && where>=0 && i!=where && (state.host() || state.seats().get(where).bot()==null))
            send(Op.MOVE,i,where,"");
        else if (!moved && where==i) select(i);
        else if (moved) pulses[i]=MenuMotion.nowMs();
        return true;
    }
    private int actionY;
    private final List<PolishButton> needsTarget=new ArrayList<>();
    private void updateTarget() {
        for (var b:needsTarget) b.active=page==Page.ADMIN ? !target.isBlank() : picker.selected()!=null;
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (picker!=null && picker.key(event.key())) return true;
        return super.keyPressed(event);
    }
    private RoomPresets presets;
    private PolishButton option(String key,Runnable action) {
        int wide=Math.min(w-32,238);
        var b=button(key,width/2-wide/2,actionY,wide,Kind.SECONDARY,action);
        actionY+=unit+4; return b;
    }
    private int dialogWidth;
    /** Measure the actual controls after permission checks. */
    private void fitDialog() {
        var controls=children().stream().filter(net.minecraft.client.gui.components.AbstractWidget.class::isInstance)
                .map(net.minecraft.client.gui.components.AbstractWidget.class::cast).toList();
        int end=y+41, content=Math.max(font.width(heading)+26,font.width(detail)+24);
        for (var control:controls) {
            if (control.getY()==bar) continue;
            end=Math.max(end,control.getY()+control.getHeight());
            content=Math.max(content,2*Math.abs(control.getX()-width/2)+16);
            content=Math.max(content,2*Math.abs(control.getX()+control.getWidth()-width/2)+16);
        }
        dialogWidth=Math.clamp(content,Math.min(w,212),w);
        int old=y, oldBar=bar;
        int gap=RoomClient.error.isEmpty() && RoomClient.pending==0 ? 7 : 19;
        h=Math.min(height-8,end-y+gap+unit+9);
        y=(height-h)/2; bar=y+h-unit-9;
        for (var b:controls) b.setY(b.getY()==oldBar?bar:b.getY()+y-old);
    }

    private void actions() {
        actionY=y+48;
        int mid=width/2;
        button("cancel",mid-60,bar,120,Kind.SECONDARY,this::onClose); primary("cancel");
        if (page==Page.SEATS) {
            heading=t(RoomClient.mode); detail=t("chooseSeat");
            var play=option("create",()->send(Op.CREATE,-1,-1,RoomClient.mode));
            play.setMessage(t("participate")); play.active=state.create();
            if (!LobbyClient.party().members().isEmpty()) option("createTeam",()->send(Op.CREATE_TEAM,-1,-1,RoomClient.mode));
            if (state.organize()) option("organize",()->send(Op.HOST,-1,-1,RoomClient.mode)).active=state.create();
            if (state.admin()) option("manage",()->go(Page.ADMIN));
            return;
        }
        switch (page) {
            case SETTINGS -> {
                heading=t("settings"); detail=RoomClient.summary();
                if (!state.duel()) option(state.open()?"watchOn":"watchOff",()->send(Op.WATCH)).active=
                        state.host() && state.seats().stream().anyMatch(Seat::human);
                if (!state.duel() && state.realmfall()) {
                    var worldIds = List.of("", "sky_normal", "sky_strong");
                    var worldLabels = List.of(t("realmfallWorldRandom"),
                            t("realmfallWorldSkyNormal"), t("realmfallWorldSkyStrong"));
                    int currentIdx = Math.max(0, worldIds.indexOf(state.realmfallWorld() == null ? "" : state.realmfallWorld()));
                    int wide = Math.min(w - 32, 238);
                    var drop = place("realmfallWorld", ui.dropdown(mid - wide / 2, actionY, wide, unit,
                            worldLabels, currentIdx, i -> send(Op.REALMFALL, 2, -1, worldIds.get(i))));
                    drop.active = state.host();
                    drop.setTooltip(Tooltip.create(t("realmfallWorldHint")));
                    actionY += unit + 4;
                }
                if (state.host()) option("plans",()->{ presets=new RoomPresets(minecraft,state); go(Page.PRESETS); });
                if (state.admin()) option("manage",()->go(Page.ADMIN));
                if (state.duel()) detail=t("consent");
            }
            case PRESETS -> {
                heading=t("plans"); detail=t(presets.damaged()?"save":"plansHint");
                int left=mid-Math.min(300,w-36)/2,wide=mid-left;
                for (int i=0;i<3;i++) {
                    int k=i;
                    button("save"+i,left,actionY,wide-2,Kind.SECONDARY,()->confirm("savePlan",t("slotNumber",k+1),()->{
                        boolean success=presets.save(k,state);
                        onClose(); if (!success) RoomClient.error="save";
                    })).setMessage(t("saveSlot",i+1));
                    var load=button("load"+i,mid+2,actionY,wide-2,Kind.SECONDARY,
                            ()->confirm("loadPlan",t("slotNumber",k+1),()->send(Op.PRESET,-1,-1,presets.get(k))));
                    load.setMessage(t("loadSlot",i+1)); load.active=!presets.get(i).isBlank();
                    actionY+=unit+4;
                }
            }
            case ACTIONS -> {
                var s=state.seats().get(slot); heading=name(s); detail=description(s);
                if (s.empty()) {
                    if (own()>=0) option("moveHere",()->send(Op.MOVE,own(),slot,""));
                    if (state.host()) option("add",()->edit(slot));
                } else if (s.bot()!=null) {
                    option(state.host()?"edit":"details",()->edit(slot));
                    if (state.host()) {
                        option("move",()->{ moving=slot; go(Page.SEATS); });
                        option("remove",()->send(Op.REMOVE,slot,-1,""));
                    } else if (!state.member() && state.full()) option("replace",()->send(Op.REPLACE,slot,-1,""));
                } else {
                    if (slot!=own() && own()>=0) option("swap",()->send(Op.MOVE,own(),slot,""));
                    if (state.host() || slot==own()) option("move",()->{ moving=slot;go(Page.SEATS); });
                    if (state.host() && slot!=own()) {
                        option("transfer",()->send(Op.TRANSFER,slot,-1,""));
                        option("kick",()->confirm("kickHint",name(s),()->send(Op.KICK,slot,-1,"")));
                    }
                }
            }
            case FILL -> {
                heading=t("fill");
                detail=state.full()?t("fullHint"):t("fillCount",state.seats().stream().filter(Seat::empty).count());
                for (var d:AiDifficulty.values()) option("level"+d.id(),()->{
                    level=d;
                    if (state.full() || state.seats().stream().anyMatch(s->s.bot()!=null && s.bot().differs(level)))
                        go(Page.APPLY);
                    else send(Op.FILL,-1,-1,d.id());
                }).setMessage(difficulty(d));
            }
            case APPLY -> {
                long bots=state.seats().stream().filter(s->s.bot()!=null).count();
                long changed=state.seats().stream().filter(s->s.bot()!=null && s.bot().differs(level)).count();
                heading=t("override",difficulty(level),bots);
                detail=bots==0?t("noai"):changed==0?t("same"):t("differences",changed);
                if (!state.full()) option("onlyEmpty",()->send(Op.FILL,-1,-1,level.id()));
                option(state.full()?"overwrite":"unify",()->send(Op.UNIFY,-1,-1,level.id())).active=bots>0;
            }
            case SIZE -> {
                heading=t("size"); detail=t("clearReady");
                for (int i=1;i<=3;i++) {
                    int n=i;
                    option("size"+i,()->{
                        choice=n; confirm("resize",()->send(Op.SIZE,choice,1,""));
                        detail=removedBots(n);
                    }).setMessage(t("perSide",n));
                }
            }
            case MAP -> {
                heading=t("changeMap"); detail=t("clearReady");
                int size=Math.min((w-28)/2,bar-y-92);
                for (int i=0;i<2;i++) {
                    boolean cloud=i==1;
                    int left=cloud?mid+4:mid-4-size;
                    place("map"+i,new HallButton(left,actionY,size,size,t(cloud?"cloud":"cherry"),false,
                            ()->previewCloud=cloud) {
                        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
                            backdrop(g,ButtonSkin.Face.CARD,cloud==previewCloud);
                            LobbyScreen.landscape(g,cloud?"cloudforge":"3v3",left+4,getY()+4,size-8,size-8);
                            g.fill(left+3,getY()+size-20,left+size-3,getY()+size-3,0xe0071728);
                            Astral.label(g,getMessage(),left+size/2,getY()+size-12,size-8,1,cloud==previewCloud?JADE:TEXT);
                            if (cloud==state.cloud()) {
                                g.fill(left+4,getY()+4,left+46,getY()+19,0xe0071728);
                                Astral.label(g,t("activeMap"),left+25,getY()+11,40,.9f,GOLD);
                            }
                        }
                    });
                }
                actionY+=size+4;
                option("apply",()->{if (state.cloud()==previewCloud) back();else send(Op.MAP,previewCloud?1:0,-1,"");});
            }
            case SHUFFLE -> {
                heading=t("shuffle"); detail=t("clearReady");
                actionY+=16+(state.shuffle().size()/2)*16;
                option("apply",()->send(Op.SHUFFLE));
            }
            case CONFIRM -> { heading=t(question); detail=question.equals("resize")?removedBots(choice):targetLabel;
                var confirm=option("confirm",commit);
                if (question.equals("resize")) {
                    int n=state.seats().size()/2;
                    for (int i=0;i<2;i++) if (state.seats().subList(i*n,(i+1)*n).stream().filter(Seat::human).count()>choice)
                        confirm.active=false;
                }
            }
            case REQUEST -> {
                var p=RoomClient.prompt();
                if (p==null) { heading=t("expired"); return; }
                token=p.token(); heading=RoomClient.promptText(p); detail=RoomClient.summary();
                if (p.kind().equals("SENT") || p.kind().equals("MOVE")) {
                    detail=t("swapDetail",descriptionAt(p.from()),descriptionAt(p.to()));
                }
                if (p.kind().equals("SENT")) option("withdraw",()->send(Op.WITHDRAW,0,0,""+token));
                else {
                    option("accept",()->send(Op.ACCEPT,0,0,""+token));
                    option("decline",()->send(Op.DECLINE,0,0,""+token));
                }
            }
            case ADMIN, INVITE -> {
                boolean admin=page==Page.ADMIN;
                heading=t(admin?"manage":"invite"); detail=t(admin?"adminHint":"inviteHint");
                int left=mid-Math.min(300,w-36)/2,wide=2*(mid-left);
                int listWidth=Math.min(108,wide*2/5);
                var field=place("target",ui.search(left,actionY,wide-listWidth-4,unit,t(admin?"adminPlayer":"player"),target,v->{
                    target=v;
                    RoomClient.error="";
                    if (picker!=null) { picker.refresh(); updateTarget(); }
                }));
                field.setMaxLength(admin?36:16);
                var list=button("players",left+wide-listWidth,actionY,listWidth,Kind.DROPDOWN,()->picker.open());
                picker=new RoomPlayerPicker(admin,state,field,list);
                actionY+=unit+4;
                if (admin) {
                    String[] commands={"allow","deny","grant","revoke","appoint","kick","close",state.restricted()?"open":"restrict"};
                    for (int i=0;i<commands.length;i++) {
                        String cmd=commands[i];
                        var action=button(cmd,left+i%2*(wide/2+2),actionY+i/2*(unit+3),wide/2-2,Kind.SECONDARY,()->{
                            var selected=picker.selected();
                            String identity=selected==null?target.strip():selected.id().toString();
                            String args=cmd+(Set.of("open","restrict","close").contains(cmd)?"":" "+identity);
                            confirm(cmd,Set.of("open","restrict").contains(cmd)?t("scope"):cmd.equals("close")?RoomClient.summary():Component.literal(target.strip()),()->send(Op.ADMIN,0,0,args));
                        });
                        if (!Set.of("open","restrict","close").contains(cmd)) {
                            action.active=!target.isBlank(); needsTarget.add(action);
                        }
                    }
                } else {
                    needsTarget.add(button("sendInvite",left,actionY,wide,Kind.PRIMARY,()->{
                        var selected=picker.selected();
                        if (selected!=null) send(Op.INVITE,0,0,selected.id().toString());
                    }));
                    actionY+=unit+4;
                    button("inviteAll",left,actionY,wide,Kind.SECONDARY,()->send(Op.INVITE_ALL))
                            .setTooltip(Tooltip.create(t("inviteAllHint").copy().withColor(JADE)
                                    .append("\n").append(t("inviteHint").copy().withColor(MUTED))));
                }
                updateTarget();
            }
            default -> {}
        }
    }
    private Component descriptionAt(int index) {
        if (index<0 || index>=state.seats().size()) return t("vacant");
        return name(state.seats().get(index));
    }
    private Component removedBots(int size) {
        int n=state.seats().size()/2;
        var remove=new ArrayList<String>();
        for (int side=0;side<2;side++) {
            var team=state.seats().subList(side*n,side*n+n);
            int spare=size-(int)team.stream().filter(Seat::human).count();
            if (spare<0) return t(side==0?"blue":"red");
            for (int i=0;i<n;i++) if (team.get(i).bot()!=null && spare--<=0)
                remove.add((side*n+i+1)+" "+name(team.get(i)).getString());
        }
        return remove.isEmpty()?t("clearReady"):t("removing",String.join(" · ",remove));
    }
    static Component difficulty(AiDifficulty d) { return Component.translatable("lobby.myriad.ai.diff."+d.id()); }
    static Component stats(Bot b) {
        var a=b.assist();
        return t("stats",a.damagePercent(),a.tankinessPercent(),a.incomePercent(),a.xpPercent());
    }
    private Component name(Seat s) {
        if (s.empty()) return t("vacant");
        if (s.human()) return Component.literal(s.name());
        var hero=CharacterType.byId(s.bot().hero());
        return hero==null?t(s.bot().hero().equals("mirror")?"mirror":"auto"):Component.translatable(hero.nameKey());
    }
    private Component status(Seat s) {
        if (s.empty()) return t("empty");
        if (s.bot()!=null) return difficulty(s.bot().difficulty());
        if (s.offline()>0) return t("seconds",s.offline());
        return t(s.away()?"away":s.ready()?"prepared":"notReady");
    }
    static Component breakdown(Bot bot,boolean duel) {
        var values=bot.assist();
        int[] modifiers={values.damagePercent(),values.tankinessPercent(),values.incomePercent(),values.xpPercent()};
        String[] labels={"power","tank","gold","xp"};
        var list=Component.empty();
        for (int i=0;i<(duel?2:4);i++) {
            int v=modifiers[i];
            list.append("\n").append(t(labels[i]).copy().withColor(MUTED)).append("    ")
                    .append(Component.literal(v+"%").withColor(v==100?MUTED:v>100?JADE:0xffffac81));
        }
        return list;
    }
    static Component aiLabel(String tag) {
        var bot=tagBot(tag);
        return bot==null?Component.literal(tag):difficulty(bot.difficulty());
    }
    static com.myriad.network.RoomProtocol.Bot tagBot(String tag) {
        var fields=tag.split(" ");
        var d=AiDifficulty.byId(fields[0]);
        if (d==null) return null;
        var stats=com.myriad.game.ai.AiStatAssist.NONE;
        if (fields.length>1) {
            var n=fields[1].replace("%","").split("/");
            if (n.length==4) try {
                stats=new com.myriad.game.ai.AiStatAssist(Integer.parseInt(n[0]),Integer.parseInt(n[1]),Integer.parseInt(n[2]),Integer.parseInt(n[3]));
            } catch (IllegalArgumentException ignored) { return null; }
        }
        return new Bot(d,"",stats);
    }
    private Component tooltip(Seat seat) {
        var tip=name(seat).copy().withColor(TEXT);
        if (seat.empty()) return tip.append("\n").append(t(state.host()?"add":state.member()?"moveHere":"join").copy().withColor(JADE));
        if (seat.bot()!=null) {
            tip.append(Component.literal("  AI").withColor(GOLD)).append("\n")
                    .append(t("difficulty").copy().withColor(MUTED)).append("    ")
                    .append(difficulty(seat.bot().difficulty()).copy().withColor(JADE));
            if (!seat.bot().assist().isDefault()) tip.append(breakdown(seat.bot(),state.duel()));
            else tip.append("\n").append(t("standard").copy().withColor(MUTED));
        } else {
            if (seat.id().equals(state.owner())) tip.append("  ").append(t("owner").copy().withColor(GOLD));
            tip.append("\n").append(status(seat).copy().withColor(seat.offline()>0?DANGER:seat.away()?VIOLET:seat.ready()?JADE:MUTED));
        }
        if (state.host() || seat.id()!=null && minecraft.player.getUUID().equals(seat.id()))
            tip.append("\n").append(t("dragHint").copy().withColor(MUTED));
        return tip;
    }

    private Component description(Seat s) {
        var text=Component.empty().append(name(s)).append(" · ").append(status(s));
        if (s.bot()!=null) text.append(" · ").append(state.duel()?t("duelStats",s.bot().assist().damagePercent(),s.bot().assist().tankinessPercent()):stats(s.bot()));
        return text;
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        art.draw(g,width,height,PageArt.Theme.LOBBY);
        if (state==null) return;
        int mid=width/2;
        boolean main=page==Page.SEATS && state.room()!=0;
        int panel=main?w:dialogWidth;
        int inset=(int)MenuMotion.openOffsetY(opened);
        PolishDraw.panel(g,mid-panel/2,y+inset,panel,h-inset);
        if (main) {
            int titleW=w-2*Math.min(85,w/4)-28;
            SeatMarks.name(g,t("heading",state.duel()?"1v1":"3v3",state.hostName()),mid,y+7+unit/2,titleW,1,SeatMarks.HOST,state.hostOffline()>0?SeatMarks.OFFLINE:null);
            Astral.label(g,t("guard"),x+8+col/2,top-10,col,1.08f,0xff87d4ff);
            Astral.label(g,t("destroy"),x+w-8-col/2,top-10,col,1.08f,0xffffa091);
            Astral.label(g,t("perSide",state.seats().size()/2),mid,top-10,col,1,MUTED);
            if (!state.host()) Astral.label(g,RoomClient.summary(),mid,bar-unit/2-19,state.member()?panel-24:col,1,MUTED);
            if (own()<0 && state.member() && RoomClient.prompt()==null) Astral.label(g,detail,mid,bar+unit/2,col,1,GOLD);
        } else {
            Astral.label(g,heading,mid,y+18,panel-20,1.17f,GOLD);
            Astral.label(g,detail,mid,y+35,panel-20,1,MUTED);
        }
        if (page==Page.SHUFFLE) {
            int n=state.shuffle().size()/2;
            for (int team=0;team<2;team++) {
                int cx=mid+(team==0?-1:1)*panel/4;
                Astral.label(g,t(team==0?"guard":"destroy"),cx,y+54,panel/2-6,1,team==0?JADE:DANGER);
                for (int i=0;i<n;i++) {
                    int k=team*n+i;
                    var shown=state.shuffle().get(k);
                    boolean changed=!shown.equals(state.seats().get(k).name());
                    Astral.label(g,Component.literal(shown),cx,y+70+16*i,panel/2-8,1,changed?GOLD:TEXT);
                }
            }
        }
        super.extractRenderState(g,mx,my,dt);
        Component reason=Component.empty(); int color=MUTED;
        if (!main && (!RoomClient.error.isEmpty() || RoomClient.pending!=0)) {
            g.nextStratum();
            g.fill(mid-panel/2+5,y+27,mid+panel/2-5,y+44,PANEL);
        }
        if (RoomClient.pending!=0) reason=t("pending");
        else if (!RoomClient.error.isEmpty()) { reason=t(RoomClient.error); color=DANGER; }
        else if (main) {
            if (moving>=0) reason=t("destination");
            else if (RoomClient.prompt()!=null) {reason=RoomClient.promptText(RoomClient.prompt());color=GOLD;}
            else if (MenuMotion.nowMs()<inviteReceipt) { reason=t(sentToAll?"invitedAll":"invited"); color=JADE; }
            else if (MenuMotion.nowMs()-RoomClient.changed<2000 && Set.of("takeover","ai","map","size","shuffle","move","versus","transfer","realmfall").contains(state.event()))
                reason=t("event."+state.event());
            else if (!state.member() && state.full())
                reason=t(state.seats().stream().anyMatch(s->s.bot()!=null)?"replaceHint":"fullHuman");
            else if (!state.blocked().isEmpty()) reason=t(state.blocked());
            else { reason=t(state.host()?"canStart":"hostWait");color=JADE; }
        }
        Astral.label(g,reason,mid,main?bar-10:y+35,panel-24,1,color);
        if (drag && pressed>=0) {
            g.nextStratum();
            g.fill(mx-52,my-12,mx+52,my+10,0xed0b2138);
            Astral.label(g,name(state.seats().get(pressed)),mx,my,96,1,JADE);
        }
    }
}
