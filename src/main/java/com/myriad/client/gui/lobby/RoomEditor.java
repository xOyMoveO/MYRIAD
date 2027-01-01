package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.*;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.overlay.CharacterPortrait;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.network.RoomProtocol.*;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.lobby.RoomClient.t;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Keeps an explicit draft tied to the selected snapshot. No live writes from sliders or hero search. */
public final class RoomEditor extends PanelScreen {
    private final RoomScreen parent;
    private final View base;
    private final int slot;
    private final long opened=MenuMotion.nowMs();
    private final HeroFilters filter=new HeroFilters();
    private final int[] original;
    private final int[] values={100,100,100,100};
    private final String[] keys={"power","tank","gold","xp"};
    private boolean enabled,heroes,dirty,wide;
    private String role="";
    private AiDifficulty difficulty;
    private int x,y,w,h,unit;
    private PolishButton uniform,saveButton;
    private int invalid=-1;
    private final EditBox[] fields=new EditBox[4];
    RoomEditor(RoomScreen parent,View base,int slot) {
        super(t(slot<0?"takeover":"edit"),PanelAudio.Scene.LOBBY);
        this.parent=parent; this.base=base; this.slot=slot;
        Bot bot=slot<0?base.takeover():base.seats().get(slot).bot();
        enabled=slot>=0 || bot!=null;
        if (bot==null) bot=Bot.NORMAL;
        difficulty=bot.difficulty(); role=bot.hero();
        var a=bot.assist();
        values[0]=a.damagePercent(); values[1]=a.tankinessPercent();
        values[2]=a.incomePercent(); values[3]=a.xpPercent();
        original=values.clone();
    }
    @Override public void onClose() {
        if (heroes) { heroes=false; rebuildWidgets(); }
        else minecraft.gui.setScreen(parent);
    }
    private boolean changed() {
        var v=RoomClient.view;
        if (v==null || v.room()!=base.room() || !Objects.equals(v.owner(),base.owner())
                || v.seats().size()!=base.seats().size()) return true;
        // Ready receipts update the room revision without replacing the AI being edited.
        if (slot<0) return !Objects.equals(v.takeover(),base.takeover());
        return !v.seats().get(slot).equals(base.seats().get(slot));
    }
    private Component heroName() {
        var hero=CharacterType.byId(role);
        return hero==null?t(role.equals("mirror")?"mirror":"auto"):Component.translatable(hero.nameKey());
    }
    private void save() {
        if (!base.host() || changed() || RoomClient.pending!=0) return;
        for (int i=0;i<(base.duel()?2:4);i++) {
            if (!AiStatAssist.isValidPercent(values[i])) {
                invalid=i; RoomClient.error="range"; focusAction("number"+i); return;
            }
        }
        Bot bot=new Bot(difficulty,role,new AiStatAssist(values[0],values[1],values[2],values[3]));
        RoomClient.submit(slot<0?Op.TAKEOVER:Op.AI,slot,-1,enabled?bot.encode():"off");
    }
    @Override protected void buildPanel() {
        wide=width>=660;
        w=Math.min(width-20,wide?Math.min(432,width/2):400); h=Math.min(height-12,326);
        unit=Math.clamp((h-69)/7,17,24);
        if (!heroes) h=Math.min(h,61+(base.duel()?4:6)*(unit+4)+unit);
        else {
            int rows=Math.max(1,Math.ceilDiv(filter.matches().size(),5));
            h=Math.min(h,2*unit+67+rows*50);
        }
        x=wide?width-w-20:(width-w)/2; y=(height-h)/2;
        int left=x+10,bottom=y+h-unit-9,half=(w-24)/2;
        place("back",ui.button(left,bottom,half,unit,t("cancel"),Kind.SECONDARY,this::onClose));
        primary("back");
        if (heroes) { heroGrid(); return; }
        int cy=y+30;
        var levels=Arrays.stream(AiDifficulty.values()).map(RoomScreen::difficulty).toList();
        place("level",ui.dropdown(left,cy,half,unit,levels,difficulty.ordinal(),i->difficulty=AiDifficulty.values()[i])).active=base.host();
        if (slot<0) place("enabled",ui.toggle(left+half+4,cy,half,unit,t("takeover"),enabled,b->enabled=b)).active=base.host();
        else place("hero",ui.button(left+half+4,cy,half,unit,heroName(),Kind.TAB,()->{heroes=true;rebuildWidgets();})).active=base.host();
        int rows=base.duel()?2:4;
        for (int i=0;i<rows;i++) {
            int k=i, line=cy+(unit+4)*(i+1);
            EditBox field=ui.search(left+w-62,line,42,unit,t(keys[k]),""+values[k],v->{});

            fields[k]=field;
            field.setMaxLength(3);
            field.setValue(""+values[k]);
            field.setResponder(v->{ if (invalid==k) {invalid=-1;RoomClient.error="";} values[k]=v.matches("[0-9]{1,3}")?Integer.parseInt(v):0; dirty=true; });
            field.setEditable(base.host());
            place("number"+k,field);
            place(keys[k],ui.slider(left+55,line,w-124,unit,t(keys[k]),50,200,5,values[k],
                    n->Component.literal(n==original[k]?"":original[k]+"% → ").withColor(MUTED)
                            .append(Component.literal(n+"%").withColor(n==100?MUTED:n>100?JADE:0xffffac81)),
                    n->{ values[k]=n;field.setValue(""+n);dirty=false;updateUniform(); }).inlineValue()).active=base.host();
        }
        cy+=(unit+4)*(rows+1);
        uniform=place("all",ui.dropdown(left,cy,half,unit,java.util.stream.IntStream.rangeClosed(10,40)
                .mapToObj(i->t("uniform",i*5)).toList(),Math.clamp(values[0]/5-10,0,30),i->{
            Arrays.fill(values,0,rows,50+i*5);rebuildWidgets();
        }));
        uniform.active=base.host(); updateUniform();
        place("defaults",ui.button(left+half+4,cy,half,unit,t("reset"),Kind.SECONDARY,()->{
            Arrays.fill(values,100);difficulty=AiDifficulty.NORMAL;role="";enabled=true;rebuildWidgets();
        })).active=base.host();
        if (base.host()) saveButton=place("apply",ui.button(left+half+4,bottom,half,unit,t("saveBot"),Kind.PRIMARY,this::save));
    }
    private void updateUniform() {
        if (uniform==null) return;
        boolean same=Arrays.stream(values,0,base.duel()?2:4).allMatch(v->v==values[0]);
        uniform.setMessage(same?t("uniform",values[0]):t("mixed"));
    }
    private void heroGrid() {
        int left=x+10,top=y+28,half=(w-24)/2;
        place("filter",filter.panelButton(left,top,half,unit,this::rebuildWidgets));
        place("search",ui.search(left+half+4,top,half,unit,t("search"),filter.search,v->{filter.search=v;dirty=true;}));
        var matches=filter.matches();
        if (matches.isEmpty()) place("clearFilter",ui.button(left,top+unit+9,w-20,unit,t("clearFilter"),Kind.TAB,()->{
            filter.clear(); rebuildWidgets();
        }));
        int cell=Math.min(50,Math.min((w-20)/5,(h-2*unit-67)/Math.max(1,Math.ceilDiv(matches.size(),5))));
        cell=Math.max(19,cell);
        for (int i=0;i<matches.size();i++) {
            var hero=matches.get(i);
            boolean taken=!base.duel() && java.util.stream.IntStream.range(0,base.seats().size())
                    .anyMatch(k->k!=slot && base.seats().get(k).bot()!=null && hero.getId().equals(base.seats().get(k).bot().hero()));
            int bx=x+(w-cell*5)/2+i%5*cell,by=top+unit+5+i/5*cell;
            var button=place(hero.getId(),new HallButton(bx,by,cell-2,cell-2,Component.translatable(hero.nameKey()),false,
                    ()->{role=hero.getId();onClose();}) {
                @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
                    backdrop(g,ButtonSkin.Face.CARD,role.equals(hero.getId()));
                    CharacterPortrait.draw(g,hero,bx+2,by+2,getHeight()-4,taken?.32f:1);
                    if (isHoveredOrFocused()) g.outline(bx,by,getWidth(),getHeight(),GOLD);
                }
            });
            button.active=!taken;
            button.setTooltip(Tooltip.create(taken?t("duplicate"):Component.translatable(hero.nameKey())));
        }
        int bottom=y+h-unit-9;
        place("auto",ui.button(left+half+4,bottom,base.duel()?half/2-2:half,unit,t("auto"),Kind.TAB,()->{role="";onClose();}));
        if (base.duel()) place("mirror",ui.button(left+half+6+half/2,bottom,half/2-2,unit,t("mirror"),Kind.TAB,
                ()->{role="mirror";onClose();}));
    }
    @Override public void tick() {
        if (saveButton!=null) saveButton.active=!changed() && RoomClient.pending==0;
        if (dirty && (heroes || !(getFocused() instanceof EditBox))) {dirty=false;rebuildWidgets();}
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        art.draw(g,width,height,PageArt.Theme.LOBBY);
        if (wide) {
            int left=20,span=x-left-14;
            PolishDraw.panel(g,left,y,span,h);
            Astral.label(g,RoomClient.map(base),left+span/2,y+21,span-12,1.1f,GOLD);
            for (int i=0;i<base.seats().size();i++) {
                Seat s=base.seats().get(i);
                int cy=y+40+i*((h-50)/Math.max(2,base.seats().size()));
                var hero=s.bot()==null?null:CharacterType.byId(s.bot().hero());
                Component label=s.empty()?t("vacant"):s.human()?Component.literal(s.name()):
                        hero==null?t("auto"):Component.translatable(hero.nameKey());
                if (slot==i) g.fill(left+9,cy-3,left+span-9,cy+16,0x4539f8dc);
                text(g,t(i<base.seats().size()/2?"guard":"destroy"),left+14,cy+2,span/3,i<base.seats().size()/2?JADE:DANGER);
                SeatMarks.name(g,label,left+span*2/3,cy+6,span*2/3-24,1,s.bot()!=null?SeatMarks.BOT:null,
                        base.owner().equals(s.id())?SeatMarks.HOST:null,s.offline()>0?SeatMarks.OFFLINE:null);
            }
        }
        g.pose().pushMatrix().translate((1-MenuMotion.openProgress(opened))*(wide?32:0),MenuMotion.openOffsetY(opened));
        PolishDraw.panel(g,x,y,w,h);
        Component heading=slot<0?title:t("seat",t(slot<base.seats().size()/2?"guard":"destroy"),slot%(base.seats().size()/2)+1);
        Astral.label(g,heading,x+w/2,y+15,w-20,1.12f,GOLD);
        if (!heroes) for (int i=0;i<(base.duel()?2:4);i++)
            Astral.label(g,t(keys[i]),x+36,y+30+(unit+4)*(i+1)+unit/2,48,1,MUTED);
        var msg=changed()?"changed":RoomClient.pending!=0?"pending":RoomClient.error.isEmpty()?"range":RoomClient.error;
        if (!heroes) Astral.label(g,t(msg),x+w/2,y+h-unit-18,w-18,1,msg.equals("range") && invalid<0?MUTED:msg.equals("pending")?GOLD:DANGER);
        super.extractRenderState(g,mx,my,dt);
        if (!heroes && invalid>=0) {
            var field=fields[invalid];
            g.outline(field.getX(),field.getY(),field.getWidth(),field.getHeight(),DANGER);
        }
        g.pose().popMatrix();
    }
}
