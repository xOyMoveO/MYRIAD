package com.myriad.client.gui.astral;

import com.myriad.client.state.ClientPreferences.Option;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import static com.myriad.client.gui.astral.Astral.*;

/** Adds background layers only. Original countdowns, cancellation and input are owned by the game. */
public final class ScreenDecorations {
    private ScreenDecorations() {}
    public static void register() {
        ScreenEvents.AFTER_INIT.register((mc,page,w,h)->{
            if (page instanceof TitleScreen) invalidate();
            if (page instanceof DeathScreen) {
                ScreenEvents.afterBackground(page).register((p,g,mx,my,dt)->{
                    if(!enabled() || !Option.UI_DEATH.on()) return;
                    g.fillGradient(0,0,w,h,0xba090e21,0x80491828);
                    image(g,"mark",w/2-17,4,34,34);
                });
            } else if (page instanceof ConnectScreen || page instanceof DisconnectedScreen || page instanceof LevelLoadingScreen
                    || page instanceof SafetyScreen || page instanceof CreateWorldScreen || page instanceof ConfirmScreen) {
                ScreenEvents.afterBackground(page).register((p,g,mx,my,dt)->{
                    if(!enabled() || !Option.UI_LOADING.on() || mc.level!=null && p instanceof ConfirmScreen) return;
                    if(p instanceof LevelLoadingScreen || p instanceof ConnectScreen) {
                        scene(g,"starfield",w,h);
                        if(motion()) Opening.stars(g,w,h,(System.nanoTime()%60000000000L)/1e9f,Option.UI_PARTICLES.value());
                        image(g,"sigil",w/2-h/9,h/9,h*2/9,h*2/9);
                    } else scene(g,"title",w,h);
                    g.fill(0,0,w,h,0xb0080f20);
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
}
