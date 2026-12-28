package com.myriad.client.gui.lobby;

import com.myriad.character.CharacterType;
import com.myriad.client.audio.InterfaceAudio;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.gui.polish.PolishControls.Page;
import com.myriad.game.ai.AiHeroPool;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import static com.myriad.client.gui.lobby.HeroArchiveScreen.label;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Browsing is local. Only explicitly saving a selection updates the party showcase. */
final class ShowcaseDrawer extends PanelScreen {
    private final LobbyScreen lobby;
    private final HeroFilters filters=new HeroFilters();
    private final HeroStage stage=new HeroStage();
    private CharacterType selection;
    private int x,y,w,offset;
    private boolean dirty,failed;
    private List<CharacterType> roles=List.of();

    ShowcaseDrawer(LobbyScreen lobby) {
        super(label("showcase"),PanelAudio.Scene.LOBBY);
        this.lobby=lobby;
        selection=HeroJournal.get().showcase();
    }

    @Override public void removed() { InterfaceAudio.skipHero(); super.removed(); }
    @Override public void onClose() { minecraft.gui.setScreen(lobby); }
    @Override public void tick() {
        if(dirty) {dirty=false; offset=0; rebuildWidgets();}
    }
    private void preview(CharacterType next) {
        selection=next;
        stage.play(false);
        InterfaceAudio.showcase(next.getId());
        failed=false;
        rebuildWidgets();
    }
    private void reset() { filters.clear(); offset=0; rebuildWidgets(); }
    private void page(int delta) { offset+=delta; rebuildWidgets(); }

    @Override protected void buildPanel() {
        w=Math.min(width-16,Math.min(720,height*2));
        int cols=Math.clamp(w/98,3,6);
        int rows=height>=320?3:2;
        int tileH=Math.clamp(height/8,31,48);
        int tileW=(w-12)/cols;
        x=(width-w)/2;
        y=height-(rows*tileH+71);
        int sx=x+8, sw=(w-24)/3;
        place("search",ui.search(sx,y+7,sw,19,label("search"),filters.search,v->{filters.search=v;dirty=true;}));
        place("filter",filters.button(sx+sw+4,y+7,sw,19,()->{offset=0;rebuildWidgets();}));
        place("clear",ui.button(sx+2*sw+8,y+7,sw,19,label("reset"),Kind.SECONDARY,this::reset));
        roles=filters.matches();
        Page page=Page.of(roles.size(),rows*cols,offset);
        offset=page.index();
        for(int n=page.first();n<page.end();n++) {
            var role=roles.get(n);
            int index=n-page.first();
            var portrait=Identifier.parse("myriad:textures/gui/sprites/portraits/"+role.getId()+".png");
            place(role.getId(),ui.card(sx+index%cols*tileW,y+31+index/cols*tileH,tileW-4,tileH-3,
                    Component.translatable(role.nameKey()),label(AiHeroPool.roleOf(role).name()),portrait,
                    ()->preview(role)).selected(selection==role));
        }
        int foot=height-30;
        place("prev",ui.button(sx,foot,22,20,Component.literal("‹"),Kind.SECONDARY,()->page(-1))).active=page.hasPrevious();
        place("next",ui.button(sx+26,foot,22,20,Component.literal("›"),Kind.SECONDARY,()->page(1))).active=page.hasNext();
        int bw=(w-78)/3;
        place("random",ui.button(sx+53,foot,bw,20,label("random"),Kind.SECONDARY,
                ()->preview(roles.get(ThreadLocalRandom.current().nextInt(roles.size()))))).active=!roles.isEmpty();
        place("back",ui.button(sx+57+bw,foot,bw,20,label("back"),Kind.SECONDARY,this::onClose));
        place("save",ui.button(sx+61+bw*2,foot,bw,20,label("setDefault"),Kind.PRIMARY,()->{
            if(lobby.saveHero(selection)) onClose();
            else failed=true;
        })).active=roles.contains(selection);
        primary("search");
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        art.draw(g,width,height,PageArt.Theme.HERO);
        stage.draw(g,selection,width/2-y/2,0,y,y);
        int room=(w-y)/2;
        if(room>40) {
            text(g,title,x+8,13,room-8,GOLD);
            text(g,Component.translatable(selection.nameKey()),x+8,30,room-8,TEXT);
            wrapped(g,label(AiHeroPool.roleOf(selection).name()).copy().append("  ·  ").append(label(HeroFilters.difficulty(selection))),
                    x+8,44,room-8,26,JADE);
        }
        panel(g,x,y,w,height-y-4);
        if(roles.isEmpty()) text(g,label("empty"),x+10,y+42,w-20,MUTED);
        if(failed) text(g,Component.translatable("screen.myriad.report.io_error"),x+8,y-13,w-16,DANGER);
        super.extractRenderState(g,mx,my,dt);
    }
}
