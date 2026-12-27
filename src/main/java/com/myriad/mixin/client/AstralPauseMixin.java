package com.myriad.mixin.client;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.astral.*;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.lobby.HeroStage;
import com.myriad.client.hud.SkillIcon;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import static com.myriad.client.gui.astral.Astral.*;

@Mixin(PauseScreen.class)
abstract class AstralPauseMixin extends Screen {
    @Shadow public abstract boolean showsPauseMenu();
    @Unique private boolean myriad$themed;
    @Unique private final HeroStage myriad$model=new HeroStage();
    protected AstralPauseMixin(Component name) { super(name); }

    @Inject(method="init",at=@At("TAIL"))
    private void myriad$menu(CallbackInfo ci) {
        myriad$themed=showsPauseMenu() && enabled() && Option.UI_PAUSE.on() && height>=215 && width>=310;
        if(!myriad$themed) return;
        var nodes=List.copyOf(children());
        int count=2;
        for(var child:nodes) if (child instanceof Button && !(child instanceof SpriteIconButton)
                && !(child instanceof FriendsButton)) count++;
        int stride=(height*73/100)/count;
        if(stride<13) { myriad$themed=false; return; }
        int x=width/16,y=height/5,w=Math.min(width/3,Math.max(108,stride*5)),h=stride-2,icons=0;
        for(var child:nodes) {
            if(child instanceof StringWidget title) { removeWidget(title); continue; }
            if(!(child instanceof Button b)) continue;
            if(b instanceof SpriteIconButton || b instanceof FriendsButton) {
                b.setPosition(width/2-12,8+24*icons++);
                continue;
            }
            Component name=b.getMessage();
            boolean settings=name.getString().equals(Component.translatable("menu.options").getString());
            boolean resume=name.getString().equals(Component.translatable("menu.returnToGame").getString());
            removeWidget(b);
            var proxy=addRenderableWidget(new AstralButton(x,y,w,h,name,resume,()->{
                if(settings) minecraft.gui.setScreen(new ThemeScreen(this));
                else if(b.active) b.onPress(new KeyEvent(13,13,0));
            }));
            proxy.active=b.active;
            if(!b.active) proxy.setTooltip(Tooltip.create(name));
            y+=stride;
            if (settings) {
                addRenderableWidget(new AstralButton(x,y,w,h,text("myriad"),false,
                        ()->minecraft.gui.setScreen(new ClientOptionsScreen(this))));
                addRenderableWidget(new AstralButton(x,y+stride,w,h,text("archive"),false,
                        ()->minecraft.gui.setScreen(new HeroArchiveScreen(this))));
                y+=stride*2;
            }
        }
    }
    @Inject(method="extractRenderState",at=@At("HEAD"),cancellable=true)
    private void myriad$render(GuiGraphicsExtractor g,int mx,int my,float dt,CallbackInfo ci) {
        if(!myriad$themed) return;
        ci.cancel();
        int x=width/16;
        int logo=height/10;
        image(g,"sigil",x,height/30,logo,logo);
        label(g,heading(Component.literal("万象")),x+logo*2,height/12,logo*2,logo*.073f,GOLD);
        boolean paused=minecraft.hasSingleplayerServer() && !minecraft.getSingleplayerServer().isPublished();
        g.text(font,body(text(paused?"paused":"running")),x,height*15/100,paused?JADE:GOLD);
        int w=Math.min(width*41/100,height*4/5),h=height*8/10,l=width-x-w,t=height/10;
        panel(g,l,t,w,h);
        int mid=l+w/2;
        var p=ClientDataHolder.currentPlayerSnapshot(minecraft);
        CharacterType hero=p==null || !p.modEnabled()?null:CharacterType.byId(p.characterId());
        if(hero!=null) {
            myriad$model.drawWinner(g,hero,null,l+6,t+6,w-12,h*5/10);
            label(g,heading(Component.translatable(hero.nameKey())),mid,t+h*56/100,w-14,h*.007f,GOLD);
            label(g,text("level_score",p.level(),p.guardianScore(),p.destructionScore()),mid,t+h*67/100,w-16,h*.005f,WHITE);
            var snap=LobbyClient.snapshot();
            long tick=MatchTabOverlay.elapsedTicks();
            label(g,body(Component.literal((snap==null?"":snap.arena())+(tick>=0?"   "+MatchTabOverlay.formatTime(tick):""))),
                    mid,t+h*75/100,w-16,h*.005f,JADE);
            int size=Math.min((w-24)/5,h/7);
            for(int i=0;i<5;i++) {
                var ability=i==0?FirstGroupSkills.selected(hero.getId(),0,p.skillLevels()):FirstGroupSkills.resolve(hero,i-1,p.skillLevels());
                int sx=mid-(size+2)*5/2+i*(size+2),sy=t+h*82/100;
                if(ability!=null && p.skillLevels().getOrDefault(ability.getId(),0)>0) SkillIcon.drawArtwork(g,font,sx,sy,size,ability);
                else g.outline(sx,sy,size,size,0x886797ae);
            }
        } else {
            int s=Math.min(w-12,h/2);
            image(g,"sigil",mid-s/2,t+h/3-s/2,s,s);
            var server=minecraft.getCurrentServer();
            String world=minecraft.hasSingleplayerServer()?minecraft.getSingleplayerServer().getWorldData().getLevelName()
                    :server==null?"":server.name;
            label(g,heading(Component.literal(world)),mid,t+h*2/3,w-18,h*.007f,GOLD);
            if(minecraft.level!=null) label(g,body(Component.literal(minecraft.level.dimension().identifier().toString())),
                    mid,t+h*4/5,w-16,h*.005f,MUTED);
        }
        super.extractRenderState(g,mx,my,dt);
    }
}
