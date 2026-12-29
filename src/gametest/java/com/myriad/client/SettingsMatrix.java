package com.myriad.client;

import com.myriad.client.gui.*;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.SettingsCatalog;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

final class SettingsMatrix {
    private SettingsMatrix(){}
    static void capture(ClientGameTestContext ctx){
        for(int pass=0;pass<3;pass++){
            int index=pass;
            int w=new int[]{1920,1280,2560}[pass],h=new int[]{1080,960,720}[pass],scale=new int[]{3,4,2}[pass];
            ctx.getInput().resizeWindow(w,h);
            var future=ctx.computeOnClient(mc->{
                mc.options.guiScale().set(scale);mc.resizeGui();
                mc.getLanguageManager().setSelected(index==0?"zh_cn":"en_us");
                return mc.reloadResourcePacks();
            });
            ctx.waitFor(mc->future.isDone()&&mc.gui.overlay()==null,400);
            future.join();
            ctx.runOnClient(mc->{
                long start=System.nanoTime();
                mc.gui.setScreen(new ClientOptionsScreen(null));
                long open=System.nanoTime();
                int matches=SettingsCatalog.search(index==0?"音量":"volume").size();
                long search=System.nanoTime();
                if(matches<1)throw new AssertionError("Settings query returned no controls");
                System.out.printf(java.util.Locale.ROOT,"[settings-matrix] %dx%d GUI=%d openMs=%.3f queryMs=%.3f matches=%d%n",
                        w,h,scale,(open-start)/1e6,(search-open)/1e6,matches);
            });
            shot(ctx,"home",pass);
            ctx.runOnClient(mc->((ClientOptionsScreen)mc.gui.screen()).openOption(Option.HERO_VOLUME));
            shot(ctx,"sound",pass);
            ctx.runOnClient(mc->mc.gui.setScreen(new SkillKeyScreen(new ClientOptionsScreen(null),null)));
            shot(ctx,"bindings",pass);
            ctx.runOnClient(mc->InterfaceCapture.press(mc.gui.screen(),"myriad.bindings.presets"));
            shot(ctx,"keys-presets",pass);
            ctx.runOnClient(mc->mc.gui.setScreen(new HudEditorScreen(null)));
            shot(ctx,"hud",pass);
            ctx.runOnClient(mc->mc.gui.setScreen(null));
        }
    }
    private static void shot(ClientGameTestContext ctx,String name,int pass){
        ctx.waitTicks(7);
        System.out.println("[settings] "+ctx.takeScreenshot("settings-"+name+"-"+pass));
    }
}
