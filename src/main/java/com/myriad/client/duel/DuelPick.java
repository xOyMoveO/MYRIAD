package com.myriad.client.duel;

import static com.myriad.client.duel.DuelClient.*;
import com.myriad.character.CharacterType;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton;
import com.myriad.client.gui.polish.PolishDraw;
import com.myriad.client.overlay.CharacterPortrait;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Preselection is private. Only lock the hero acknowledged by the server. */
final class DuelPick extends PanelScreen {
    private final List<Button> roles = new ArrayList<>();
    private int top, left, w, h;
    private String pending;
    private int awaiting;
    private PolishButton lock;

    DuelPick() { super(text("pick"),PanelAudio.Scene.MATCH); }
    @Override public boolean shouldCloseOnEsc() { return false; }

    @Override protected void buildPanel() {
        roles.clear();
        w = Math.min(width-12,Math.min(680,height*3/2));
        h = Math.min(height-8,436);
        top = (height-h)/2;
        left = (width-w)/2;
        int dx = (w-12)/5, dy = (h-84)/4;
        int i=0;
        for (var type : CharacterType.playableValues()) {
            var card = new Role(type,left+7+(i%5)*dx,top+43+(i/5)*dy,dx-2,dy-2);
            roles.add(place("role."+type.getId(),card));
            i++;
        }
        lock=place("lock",ui.button(left+w/2+1,top+h-32,w/2-10,23,text("lock"),PolishButton.Kind.PRIMARY,()->{
            if (phase("PICK") && !view().self().ready() && !view().self().hero().isEmpty() && pending==null) {
                send("lock");
                awaiting=30;
                pending="lock";
                update();
            }
        }));
        update();
    }

    private void choose(CharacterType type) {
        if (!phase("PICK") || view().self().ready() || "lock".equals(pending)) return;
        pending=type.getId();
        awaiting=30;
        send("pick:"+pending);
        update();
    }

    @Override public void tick() {
        if (!phase("PICK")) return;
        if (pending!=null && (--awaiting<=0 || pending.equals(view().self().hero()) || view().self().ready()))
            pending=null;
        update();
    }

    private void update() {
        if (!phase("PICK")) return;
        var self=view().self();
        lock.active=!self.ready() && !self.hero().isEmpty() && pending==null;
        lock.setMessage(text(self.ready()?"locked":"lock"));
        for (var button:roles) button.active=!self.ready() && !"lock".equals(pending);
    }

    private final class Role extends Button {
        private final CharacterType type;
        Role(CharacterType role,int x,int y,int w,int h) {
            super(x,y,w,h,hero(role.getId()),button->choose(role),DEFAULT_NARRATION);
            type=role;
            setTooltip(Tooltip.create(HeroArchiveScreen.pickTooltip(role)));
        }

        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float dt) {
            int x=getX(), y=getY(), w=getWidth(), h=getHeight();
            boolean chosen=type.getId().equals(view().self().hero());
            boolean hot=isHoveredOrFocused();
            int color=chosen ? Astral.GOLD : hot ? Astral.JADE : 0xff40617b;
            g.fillGradient(x,y,x+w,y+h,chosen?0xea765132:0xee153550,0xf409192c);
            g.outline(x,y,w,h,color);
            boolean compact=h<34;
            int size=Math.max(1,Math.min(w-6,h-(compact?4:16)));
            CharacterPortrait.draw(g,type,compact?x+2:x+(w-size)/2,y+2,size,1);
            int start=compact ? x+size+3 : x;
            Astral.label(g,getMessage(),(x+w+start)/2,compact?y+h/2:y+h-7,x+w-start-5,1,chosen?color:Astral.WHITE);
            if(chosen) g.fill(x+2,y+h-2,x+w-2,y+h-1,color);
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        if (!phase("PICK")) return;
        var v=view();
        art.draw(g,width,height,PageArt.Theme.AI);
        PolishDraw.panel(g,left,top,w,h);
        Astral.label(g,text("pick.time",Math.ceilDiv(Math.max(v.ticks(),0),20)),width/2,top+13,w-20,1.35f,Astral.GOLD);
        Astral.label(g,v.ai()?modifiers(v):text("pick.hint"),width/2,top+30,w-20,1,Astral.MUTED);
        Astral.label(g,hero(v.self().hero()),left+w/4,top+h-21,w/2-20,1.1f,Astral.JADE);
        super.extractRenderState(g,mx,my,dt);
    }
}
