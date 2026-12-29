package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.gui.*;
import com.myriad.client.gui.polish.PolishSearch;
import com.myriad.client.gui.polish.PolishSlider;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.SettingsCatalog;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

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
                SettingsInteractionChecks.narrow(new ClientAssertions());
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
            if (pass < 2) draftInteraction(ctx, pass);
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
        var options=java.util.List.of(Option.UI_QUALITY,Option.ANIMATIONS,Option.FLASH_LIMIT);
        var original=ctx.computeOnClient(mc->options.stream().collect(java.util.stream.Collectors.toMap(o->o,Option::value)));
        try {
            ctx.runOnClient(mc -> com.myriad.client.state.ClientPreferences.get().updateOptions(
                    java.util.Map.of(Option.UI_QUALITY,0,Option.ANIMATIONS,0,Option.FLASH_LIMIT,1)));
            var language=ctx.computeOnClient(mc->{
                mc.getLanguageManager().setSelected("zh_cn");
                return mc.reloadResourcePacks();
            });
            ctx.waitFor(mc->language.isDone()&&mc.gui.overlay()==null,400);
            language.join();
            for (int[] spec : new int[][]{{854,480,2},{1440,900,3},{2520,1080,3},{2560,1440,4},{3840,2160,5}}) {
                ctx.getInput().resizeWindow(spec[0],spec[1]);
                ctx.runOnClient(mc->{
                    mc.options.guiScale().set(spec[2]);mc.resizeGui();
                    if (!com.myriad.client.gui.polish.PolishMotion.reduced()) throw new AssertionError("No motion fallback");
                    mc.gui.setScreen(new com.myriad.client.gui.lobby.LobbyScreen());
                });
                shot(ctx,"reduced-lobby",spec[0]);
                ctx.runOnClient(mc->mc.gui.setScreen(new ClientOptionsScreen(null)));
                shot(ctx,"reduced-options",spec[0]);
                ctx.runOnClient(mc->mc.gui.setScreen(null));
            }
        } finally {
            ctx.runOnClient(mc -> com.myriad.client.state.ClientPreferences.get().updateOptions(original));
        }
    }
    /** Exercise the normal and narrow previews, then discard. Never commit a captured adjustment. */
    private static void draftInteraction(ClientGameTestContext ctx, int pass) {
        int original = ctx.computeOnClient(mc -> Option.CAMERA.value());
        int adjust = original == 0 ? InputConstants.KEY_RIGHT : InputConstants.KEY_LEFT;
        int changed = original == 0 ? 1 : original - 1;
        ctx.runOnClient(mc -> {
            var screen = (ClientOptionsScreen) mc.gui.screen();
            int modifier = System.getProperty("os.name", "").startsWith("Mac") ? InputConstants.MOD_SUPER : InputConstants.MOD_CONTROL;
            if (!screen.keyPressed(new KeyEvent(InputConstants.KEY_F, 0, modifier)))
                screen.keyPressed(new KeyEvent(InputConstants.KEY_F, 0, InputConstants.MOD_CONTROL));
            if (!(screen.getFocused() instanceof PolishSearch field)) throw new AssertionError("Search shortcut lost focus");
            field.insertText(pass == 0 ? "镜头" : "camera");
        });
        shot(ctx, "search", pass);
        ctx.getInput().pressKey(InputConstants.KEY_RETURN);
        ctx.waitTicks(2);
        ctx.runOnClient(mc -> {
            var screen = (ClientOptionsScreen) mc.gui.screen();
            if (screen.getFocused() != camera(screen)) throw new AssertionError("Enter did not focus camera shake");
        });
        ctx.getInput().pressKey(adjust);
        ctx.waitTicks(2);
        ctx.runOnClient(mc -> {
            var screen = (ClientOptionsScreen) mc.gui.screen();
            if (camera(screen).value() != changed || Option.CAMERA.value() != original)
                throw new AssertionError("Slider did not edit the private draft");
            String expand = Component.translatable("myriad.settings461.expand").getString();
            if (screen.children().stream().anyMatch(c -> c instanceof Button b && b.visible && b.active
                    && b.getMessage().getString().equals(expand))) InterfaceCapture.press(screen, "myriad.settings461.expand");
        });
        shot(ctx, "draft-undo", pass);
        ctx.runOnClient(mc -> {
            var screen = (ClientOptionsScreen) mc.gui.screen();
            InterfaceCapture.press(screen, "myriad.settingsUx.revert");
            if (screen.modal()) screen.onClose();
            var slider = camera(screen);
            if (slider.value() != original) throw new AssertionError("Revert did not restore the saved value");
            slider.keyPressed(new KeyEvent(adjust, 0, 0));
            InterfaceCapture.press(screen, "myriad.settings461.undo");
            if (!screen.modal()) throw new AssertionError("Dirty exit needs confirmation");
        });
        shot(ctx, "cancel-dialog", pass);
        ctx.runOnClient(mc -> {
            var screen = (ClientOptionsScreen) mc.gui.screen();
            InterfaceCapture.press(screen, "myriad.settings461.stay");
            if (screen.modal() || camera(screen).value() != changed) throw new AssertionError("Keep editing lost the draft");
            InterfaceCapture.press(screen, "myriad.settings461.undo");
            InterfaceCapture.press(screen, "myriad.settings461.discard");
            if (mc.gui.screen() == screen || Option.CAMERA.value() != original)
                throw new AssertionError("Discard must close without applying");
            mc.gui.setScreen(new ClientOptionsScreen(null));
        });
    }

    private static PolishSlider camera(ClientOptionsScreen screen) {
        String name = Component.translatable("myriad.settings461.camera").getString();
        return screen.children().stream().filter(PolishSlider.class::isInstance).map(PolishSlider.class::cast)
                .filter(s -> s.getMessage().getString().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("Camera slider missing after search"));
    }

    private static void shot(ClientGameTestContext ctx,String name,int pass){
        ctx.waitTicks(7);
        System.out.println("[settings] "+ctx.takeScreenshot("settings-"+name+"-"+pass));
    }
}
