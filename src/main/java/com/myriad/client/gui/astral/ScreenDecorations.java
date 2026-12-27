package com.myriad.client.gui.astral;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.RespawnSpectatorView;
import com.myriad.client.gui.lobby.DraftScreen;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.lobby.PartyScreen;
import com.myriad.client.state.ClientPreferences.Option;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import static com.myriad.client.gui.astral.Astral.*;

/** Screen-local decoration. The game owns countdowns, cancellation and transitions. */
public final class ScreenDecorations {
    private ScreenDecorations() {}
    public static void register() {
        ScreenEvents.AFTER_INIT.register((mc,page,w,h)->{
            if (page instanceof TitleScreen) invalidate();
            if (page instanceof DeathScreen death) {
                decorateDeath(death);
            } else if (page instanceof ConnectScreen connecting) {
                decorateConnection(mc,connecting);
            } else if (page instanceof DisconnectedScreen || page instanceof LevelLoadingScreen
                    || page instanceof SafetyScreen || page instanceof CreateWorldScreen || page instanceof ConfirmScreen) {
                if (page instanceof LevelLoadingScreen && com.myriad.game.intro.Trial.loadingPhase()!=null) {
                    ScreenKeyboardEvents.allowKeyPress(page).register((p,key)->{
                        if (key.key()!=InputConstants.KEY_ESCAPE || mc.gui.screen()!=p) return true;
                        com.myriad.game.intro.Trial.requestAbort();
                        return false;
                    });
                }
                if(enabled() && Option.UI_LOADING.on() && !(mc.level!=null && page instanceof ConfirmScreen))
                    styleActions(page);
                ScreenEvents.afterBackground(page).register((p,g,mx,my,dt)->{
                    if(!enabled() || !Option.UI_LOADING.on() || mc.level!=null && p instanceof ConfirmScreen) return;
                    if(p instanceof LevelLoadingScreen) {
                        scene(g,"starfield",w,h);
                        if(motion()) Opening.stars(g,w,h,(System.nanoTime()%60000000000L)/1e9f,Option.UI_PARTICLES.value());
                        image(g,"sigil",w/2-h/9,h/9,h*2/9,h*2/9);
                    } else scene(g,"title",w,h);
                    g.fill(0,0,w,h,0xb0080f20);
                    var phase=com.myriad.game.intro.Trial.loadingPhase();
                    if (p instanceof LevelLoadingScreen && phase!=null) {
                        label(g,Component.literal("✦  星璃 · "+phase),w/2,h-30,w-18,1,GOLD);
                        label(g,Component.literal("Esc 取消加载，等待本地服务器安全关闭。"),w/2,h-15,w-18,1,WHITE);
                    }
                });
            } else if (page instanceof ChatScreen) {
                ScreenEvents.afterBackground(page).register((p,g,mx,my,dt)->{
                    if(!enabled() || !Option.UI_CHAT.on() || com.myriad.client.overlay.CombatChat.current(mc)!=null) return;
                    g.fill(0,h-16,w,h,0xc1080f20);
                    g.fill(0,h-16,w,h-15,JADE);
                });
            }
        });
    }

    public static boolean themedFields(Screen page) {
        return page instanceof ThemeScreen || page instanceof HeroArchiveScreen || page instanceof DraftScreen
                || page instanceof PartyScreen || page instanceof WorldBrowser || page instanceof WorldPresets
                || page instanceof JoinMultiplayerScreen && enabled() && Option.UI_LISTS.on()
                || page instanceof CreateWorldScreen && enabled() && Option.UI_LOADING.on();
    }

    private static void styleActions(Screen page) {
        for (var child : page.children()) {
            if (child instanceof Button.Plain button) AstralButton.style(button);
            if (page instanceof SafetyScreen) {
                if (child instanceof StringWidget title)
                    title.setMessage(heading(title.getMessage()).copy().withColor(GOLD));
                if (child instanceof FittingMultiLineTextWidget message)
                    message.setMessage(body(message.getMessage()));
            }
        }
    }

    private static boolean backgroundMotion() {
        return motion() && Option.UI_BACKGROUND.on() && !Option.FLASH_LIMIT.on();
    }

    private static void decorateConnection(Minecraft mc,ConnectScreen page) {
        if(!enabled() || !Option.UI_LOADING.on()) return;
        for(var child:page.children()) {
            if(!(child instanceof Button cancel) || !CommonComponents.GUI_CANCEL.equals(cancel.getMessage())) continue;
            // 26.3 draws the status at h/2-50. Its h/4+132 cancel button can overlap it or leave a short window.
            int bw=Math.min(cancel.getWidth(),Math.max(1,page.width-12));
            int y=Math.max(0,Math.min(page.height-cancel.getHeight()-6,page.height/2+28));
            cancel.setRectangle(bw,cancel.getHeight(),(page.width-bw)/2,y);
            ScreenKeyboardEvents.allowKeyPress(page).register((p,key)->{
                if(key.key()!=InputConstants.KEY_ESCAPE || mc.gui.screen()!=p || !enabled() || !Option.UI_LOADING.on()
                        || !cancel.visible || !cancel.active) return true;
                cancel.onPress(key); // Invoke vanilla abort, including any outstanding channel future.
                return false;
            });
            break;
        }
        var opening=new Timeline(420);
        ScreenEvents.afterBackground(page).register((p,g,mx,my,dt)->{
            if(!enabled() || !Option.UI_LOADING.on()) return;
            int w=p.width,h=p.height;
            if(w<=0 || h<=0) return;
            boolean animate=backgroundMotion();
            scene(g,"starfield",w,h);
            if(animate) Opening.stars(g,w,h,(System.nanoTime()%60000000000L)/1e9f,Option.UI_PARTICLES.value());
            g.fill(0,0,w,h,0x99080f20);
            int space=h/2-50;
            int r=Math.min(Math.min(w/5,h/8),(space-12)/2);
            if(r>=6) rift(g,w/2,space/2,r,Timeline.ease(opening.advance(animate,Option.UI_SPEED.value()/100f)));
        });
    }

    private static void rift(GuiGraphicsExtractor g,int x,int y,int r,float t) {
        int gap=Math.round(r*.24f*t);
        // Separate the two halves of the seal and reveal a faceted seam between them.
        for(int side=-1;side<=1;side+=2) {
            int split=x+side*gap;
            g.enableScissor(side<0?split-r:split,y-r,side<0?split:split+r,y+r);
            image(g,"sigil",split-r,y-r,r*2,r*2);
            g.disableScissor();
        }
        if(gap==0) return;
        var pose=g.pose();
        pose.pushMatrix().translate(x,y).scale(gap/12f,r/17f).rotate((float)Math.PI/4);
        g.fillGradient(-12,-12,12,12,0x1355e8ff,0x4051e6da);
        g.fillGradient(-8,-8,8,8,0xff87fff3,0xff06476b);
        g.fill(0,0,8,8,0xdd2d9ead);
        g.fill(-4,-4,4,4,0xffdcfffa);
        pose.popMatrix();
    }

    private static void decorateDeath(DeathScreen page) {
        if(!enabled() || !Option.UI_DEATH.on() || RespawnSpectatorView.isActive()) return;
        styleActions(page);
        // The native screen creates its own localized title per death, including hardcore.
        if(page.getClass()==DeathScreen.class && page.getTitle() instanceof MutableComponent title
                && title.getStyle().isEmpty() && Option.UI_FONT.on()) {
            title.setStyle(heading(title).getStyle());
        }
        var fade=new Timeline(580);
        ScreenEvents.afterBackground(page).register((p,g,mx,my,dt)->{
            if(!enabled() || !Option.UI_DEATH.on() || RespawnSpectatorView.isActive()) return;
            boolean animate=backgroundMotion();
            float t=Timeline.ease(fade.advance(animate,Option.UI_SPEED.value()/100f));
            g.fillGradient(0,0,p.width,p.height,Math.round(185*t)<<24 | 0x090e21,Math.round(132*t)<<24 | 0x41182a);
            // Keep the entire ornament above the vanilla title (y=60), cause, score and buttons.
            int cx=p.width/2, arm=Math.min(cx-12,Math.min(160,p.height/3));
            if(arm<24 || p.height<120) return;
            shard(g,cx,27,16,0,t);
            int pieces=animate?2+Option.UI_PARTICLES.value()/20:2;
            for(int side=-1;side<=1;side+=2) {
                for(int i=1;i<=pieces;i++) {
                    float distance=i/(float)pieces;
                    float x=cx+side*(12+(arm-12)*distance*(.36f+.64f*t));
                    float y=27+((i%2==0?1:-1)*(4+i)+i*t-3)*t;
                    shard(g,x,y,10-7*distance,side*(.35f+t*distance),t*(1-.56f*distance));
                }
            }
        });
    }

    private static void shard(GuiGraphicsExtractor g,float x,float y,float size,float angle,float opacity) {
        int a=Math.round(235*opacity)<<24;
        var pose=g.pose();
        pose.pushMatrix().translate(x,y).rotate(angle).scale(size/27,size/11).rotate((float)Math.PI/4);
        g.fillGradient(-8,-8,8,8,a | 0xe87569,a | 0x581731);
        g.fill(-8,-8,0,0,a | 0xffb08c);
        g.fill(0,0,8,8,a | 0x7d2038);
        g.outline(-8,-8,16,16,a | 0xc4544c);
        pose.popMatrix();
    }
}
