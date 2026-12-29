package com.myriad.client.duel;

import static com.myriad.client.duel.DuelClient.*;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishDraw;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Confirmation is bound to the same seat and stage that opened it. */
final class DuelMenu extends PanelScreen {
    private final Screen parent;
    private final boolean confirm;
    private final long revision;
    private final int openedTicks;
    private int x,y,w,h;
    private boolean sent;

    DuelMenu(Screen parent, boolean confirm) {
        super(text(confirm ? "surrender" : "camera"), PanelAudio.Scene.MATCH);
        this.parent = parent;
        this.confirm = confirm;
        revision = view().revision();
        openedTicks = view().ticks();
    }

    private boolean valid() {
        return active() && (confirm ? view().canSurrender() && view().revision() == revision
                && openedTicks - view().ticks() < 200 : view().spectating());
    }

    @Override public void tick() { if (!valid()) minecraft.setScreenAndShow(null); }
    @Override public void onClose() { minecraft.setScreenAndShow(valid() ? parent : null); }

    @Override protected void buildPanel() {
        if (!valid()) return;
        w = Math.min(382,width-16);
        h = confirm ? 100 : 130;
        x = (width-w)/2;
        y = (height-h)/2;
        int half = (w-24)/2;
        if (confirm) {
            place("back",ui.button(x+10,y+65,half,22,text("back"),Kind.SECONDARY,this::onClose));
            place("surrender",ui.button(x+14+half,y+65,half,22,title,Kind.DANGER,()->submit("surrender")));
            primary("back");
        } else {
            var options = new String[]{"stands","free","left","right"};
            for (int i=0;i<options.length;i++) {
                String option=options[i];
                Component label=i<2 ? text("camera."+option)
                        : text("follow",i==2 ? view().self().name() : view().rival().name());
                place(option,ui.button(x+10+(i%2)*(half+4),y+34+i/2*25,half,22,label,Kind.TAB,
                        ()->submit("camera:"+option)).selected(option.equals(view().camera())).fitLabel());
            }
            place("back",ui.button(x+10,y+96,half,22,text("back"),Kind.SECONDARY,this::onClose));
            place("leave",ui.button(x+14+half,y+96,half,22,text("leave"),Kind.DANGER,()->submit("leave")));
        }
    }

    private void submit(String action) {
        if (sent || !valid()) return;
        sent=true;
        send(action);
        minecraft.setScreenAndShow(null);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        if (!valid()) return;
        g.fill(0,0,width,height,0x8506101c);
        PolishDraw.panel(g,x,y,w,h);
        Astral.label(g,title,width/2,y+16,w-28,1.25f,Astral.GOLD);
        if (confirm) Astral.label(g,text("surrender.warning"),width/2,y+43,w-20,1,Astral.WHITE);
        super.extractRenderState(g,mx,my,dt);
    }
}
