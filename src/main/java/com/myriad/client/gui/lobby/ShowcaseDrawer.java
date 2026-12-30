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
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import com.mojang.blaze3d.platform.InputConstants;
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
    private int x,y,w,offset,pages;
    private boolean dirty,failed,locate = true;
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
    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean twice) {
        if (super.mouseClicked(event, twice)) return true;
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || event.y() >= y || Math.abs(event.x() - width / 2.0) > y / 2.0) return false;
        stage.perform();
        return true;
    }

    private void preview(CharacterType next) {
        selection=next;
        locate=true;
        stage.perform();
        InterfaceAudio.showcase(next.getId());
        failed=false;
        rebuildWidgets();
    }
    private void reset() { filters.clear(); offset=0; rebuildWidgets(); }
    private void page(int delta) { offset+=delta; rebuildWidgets(); }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN) {
            page(event.key() == InputConstants.KEY_PAGEUP ? -1 : 1);
            return true;
        }
        if ("search".equals(focusedAction()) && (event.key() == InputConstants.KEY_RETURN
                || event.key() == InputConstants.KEY_NUMPADENTER)) {
            if (dirty) tick();
            if (!roles.isEmpty()) {
                CharacterType match = roles.getFirst();
                if (roles.size() == 1) preview(match);
                else if (offset != 0) { offset = 0; rebuildWidgets(); }
                focusAction(match.getId());
            }
            return true;
        }
        return super.keyPressed(event);
    }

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
        place("filter",filters.panelButton(sx+sw+4,y+7,sw,19,()->{offset=0;rebuildWidgets();}));
        place("clear",ui.button(sx+2*sw+8,y+7,sw,19,label("reset"),Kind.SECONDARY,this::reset));
        roles=filters.matches();
        if (locate) {
            offset = Math.max(0, roles.indexOf(selection)) / (rows * cols);
            locate = false;
        }
        Page page=Page.of(roles.size(),rows*cols,offset);
        offset=page.index();
        pages=page.count();
        for(int n=page.first();n<page.end();n++) {
            var role=roles.get(n);
            int index=n-page.first();
            var portrait=Identifier.parse("myriad:textures/gui/sprites/portraits/"+role.getId()+".png");
            place(role.getId(),ui.card(sx+index%cols*tileW,y+31+index/cols*tileH,tileW-4,tileH-3,
                    Component.translatable(role.nameKey()),label(AiHeroPool.roleOf(role).name()),portrait,
                    ()->preview(role)).selected(selection==role));
        }
        int foot=height-30;
        var prev=place("prev",ui.button(sx,foot,21,20,Component.literal("‹"),Kind.SECONDARY,()->page(-1)));
        var next=place("next",ui.button(sx+54,foot,21,20,Component.literal("›"),Kind.SECONDARY,()->page(1)));
        prev.active=page.hasPrevious();
        next.active=page.hasNext();
        prev.setTooltip(Tooltip.create(label("previousPage")));
        next.setTooltip(Tooltip.create(label("nextPage")));
        int bw=(w-103)/3;
        place("random",ui.button(sx+79,foot,bw,20,label("random"),Kind.SECONDARY,
                ()->preview(roles.get(ThreadLocalRandom.current().nextInt(roles.size()))))).active=!roles.isEmpty();
        place("back",ui.button(sx+83+bw,foot,bw,20,label("back"),Kind.SECONDARY,this::onClose));
        var save=place("save",ui.button(sx+87+bw*2,foot,bw,20,label("setDefault"),Kind.PRIMARY,()->{
            if (dirty || !roles.contains(selection)) return;
            if(lobby.saveHero(selection)) onClose();
            else failed=true;
        }));
        save.active=roles.contains(selection) && selection!=HeroJournal.get().showcase();
        save.setTooltip(Tooltip.create(label(!roles.contains(selection) ? "pickMatch" :
                save.active ? "commitShowcase" : "alreadyDefault")));
        primary("search");
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float dt) {
        art.draw(g,width,height,PageArt.Theme.HERO);
        stage.showcase(g,selection,width/2-y/2,0,y,y);
        int room=Math.max((w-y)/2, Math.min(w/3,132));
        if(room>40) {
            g.fillGradient(x+3,6,x+room,78,0xcd07172b,0x6007172b);
            text(g,title,x+8,13,room-8,GOLD);
            text(g,Component.translatable(selection.nameKey()),x+8,30,room-8,TEXT);
            wrapped(g,label(AiHeroPool.roleOf(selection).name()).copy().append("  ·  ").append(label(HeroFilters.difficulty(selection))),
                    x+8,44,room-8,26,JADE);
        }
        boolean visible=roles.contains(selection);
        boolean current=selection==HeroJournal.get().showcase();
        int statusX=x+w-room+4;
        g.fillGradient(statusX-4,6,x+w-3,78,0xcd07172b,0x6007172b);
        text(g,label(current?"alreadyDefault":"previewOnly"),statusX,13,room-12,current?JADE:GOLD);
        wrapped(g,label(!visible?"pickMatch":current?"previewHint":"commitShowcase"),statusX,30,room-12,42,TEXT);
        panel(g,x,y,w,height-y-4);
        com.myriad.client.gui.astral.Astral.label(g,Component.literal((offset+1)+"/"+pages),
                x+45,height-20,31,1,GOLD);
        if(roles.isEmpty()) text(g,label("empty"),x+10,y+42,w-20,MUTED);
        if(failed) text(g,Component.translatable("screen.myriad.report.io_error"),x+8,y-13,w-16,DANGER);
        super.extractRenderState(g,mx,my,dt);
    }
}
