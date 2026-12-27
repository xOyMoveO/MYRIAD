package com.myriad.client;

import java.util.Arrays;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Opt-in, isolated physical client. The elapsed times here are CPU extraction only, excluding GPU presentation. */
final class InterfaceCapture {
    private final long[] elapsed = new long[120];
    private long start;
    private int samples, ticks;
    private TitleScreen title;
    static boolean start() {
        if (!"1".equals(System.getenv("MYRIAD_INTERFACE_CAPTURE"))) return false;
        var probe = new InterfaceCapture();
        ClientTickEvents.END_CLIENT_TICK.register(probe::tick);
        return true;
    }
    private void tick(Minecraft mc) {
        if (mc.gui.overlay() != null) return;
        int n = ticks++;
        if (n == 0) {
            mc.getWindow().setWindowed(1920,1080);
            mc.options.guiScale().set(3);
            mc.resizeGui();
        }
        if (n == 10) {
            title = new TitleScreen(false);
            mc.gui.setScreen(title);
            ScreenEvents.beforeExtract(title).register((screen, gui, x, y, delta) -> start = System.nanoTime());
            ScreenEvents.afterExtract(title).register((screen, gui, x, y, delta) -> {
                if (ticks > 170 && samples < elapsed.length) elapsed[samples++] = System.nanoTime() - start;
            });
        }
        if (n == 180) shot(mc, "title");
        if (n == 275) {
            var w = mc.getWindow();
            System.out.printf("[UI-PROBE] %dx%d GUI %dx%d scale=%d fps=%d samples=%d meanExtractNs=%.1f%n",
                    w.getWidth(),w.getHeight(),title.width,title.height,w.getGuiScale(),mc.getFps(),samples,
                    Arrays.stream(elapsed,0,samples).average().orElse(-1));
            press(title, "myriad.ui.archive");
        }
        if (n == 279) press(mc.gui.screen(),"archive.myriad.model");
        if (n == 286) shot(mc,"cold-model");
        if (n == 289) {
            mc.gui.setScreen(title);
            press(title, "menu.options");
        }
        if (n == 300) shot(mc, "settings");
        if (n == 309) mc.gui.screen().onClose();
        if (n == 320) press(mc.gui.screen(), "menu.singleplayer");
        if (n == 345) shot(mc,"worlds");
        if (n == 348) press(mc.gui.screen(),"myriad.ui.world.new");
        if (n == 354) shot(mc,"presets");
        if (n == 356) mc.gui.setScreen(new TitleScreen(false));
        if (n == 358) press(mc.gui.screen(),"menu.multiplayer");
        if (n == 380) shot(mc,"multiplayer");
        if (n == 382) mc.gui.setScreen(new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(title));
        if (n == 389) shot(mc,"servers");
        if (n == 395) mc.gui.setScreen(new TitleScreen(false));
        if (n == 400) press(mc.gui.screen(),"myriad.ui.archive");
        if (n == 413) shot(mc,"archive");
        if (n == 420) press(mc.gui.screen(),"archive.myriad.skills");
        if (n == 435) shot(mc,"skills");
        if (n == 440) press(mc.gui.screen(),"archive.myriad.model");
        if (n == 460) shot(mc,"model");
        if (n == 470) mc.gui.setScreen(ResultArchiveChecks.preview());
        if (n == 492) shot(mc, "results");
        if (n == 498) press(mc.gui.screen(), "screen.myriad.report.personal");
        if (n == 510) shot(mc, "results-personal");
        if (n == 518) {
            mc.gui.setScreen(new TitleScreen(false));
            mc.getWindow().setWindowed(640,480);
            mc.options.guiScale().set(4);
            mc.resizeGui();
        }
        if (n == 535) shot(mc,"small");
        if (n == 540) press(mc.gui.screen(),"menu.options");
        if (n == 552) shot(mc,"small-settings");
        if (n == 564) mc.stop();
    }
    private static void press(Screen screen,String key) {
        for (var child:screen.children()) {
            if (child instanceof Button button && button.active && button.getMessage().getString().equals(Component.translatable(key).getString())) {
                button.onPress(new KeyEvent(13,13,0));
                return;
            }
        }
        System.out.println("[UI-PROBE] Missing action: "+key);
    }
    private static void shot(Minecraft mc, String name) {
        System.out.println("[UI-PROBE] "+name+" "+mc.gui.screen());
        Screenshot.grab(mc.gameDirectory,"interface-"+name+".png",mc.gameRenderer.mainRenderTarget(),1,
                message -> System.out.println("[UI-PROBE] "+message.getString()));
    }
}
