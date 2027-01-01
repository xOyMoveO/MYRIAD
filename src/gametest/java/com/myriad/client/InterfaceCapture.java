package com.myriad.client;

import com.myriad.client.gui.astral.AstralButton;
import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.Arrays;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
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
    private final long[] openings = new long[100];
    private static final int[][] SIZES = {{960,540,2},{1280,720,3},{960,600,3},{1260,540,3},{1600,450,3}};
    private static final String[] SCENES = {"1080p","1440p","16x10","21x9","32x9"};
    private long baseline;
    private ServerSocket loopback;
    private ServerData target;
    private int connectionWaitTicks;
    private long awaitingRefusal;
    private static long heapUsed() {
        return Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory();
    }
    private static final boolean CLOSEOUT = "1".equals(System.getenv("MYRIAD_INTERFACE_FINISH"));
    static boolean start() {
        if (!CLOSEOUT && !"1".equals(System.getenv("MYRIAD_INTERFACE_CAPTURE"))) return false;
        var probe = new InterfaceCapture();
        ClientTickEvents.END_CLIENT_TICK.register(probe::tick);
        return true;
    }
    private void tick(Minecraft mc) {
        if (mc.gui.overlay() != null) return;
        int n = ticks++;
        if (CLOSEOUT) {
            closeout(mc,n);
            return;
        }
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
        if (n == 11) {
            press(title,"myriad.ui.replay");
            var enter=new KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN,0,0);
            if (!title.keyPressed(enter) || !title.keyPressed(enter) || !title.keyReleased(enter)
                    || mc.gui.screen()!=title) throw new AssertionError("Intro skip activated a title action");
        }
        if (n == 14) press(title,"myriad.ui.replay");
        if (n == 24 || n == 51 || n == 79 || n == 105 || n == 123 || n == 143 || n == 150) shot(mc,"opening-"+n);
        if (n == 180) shot(mc, "title");
        if (n == 275) {
            var w = mc.getWindow();
            System.out.printf("[UI-PROBE] %dx%d GUI %dx%d scale=%d fps=%d samples=%d meanExtractNs=%.1f%n",
                    w.getWidth(),w.getHeight(),title.width,title.height,w.getGuiScale(),mc.getFps(),samples,
                    Arrays.stream(elapsed,0,samples).average().orElse(-1));
            press(title, "myriad.ui.archive");
        }
        if (n == 277) press(mc.gui.screen(), "character.myriad.tianxing");
        if (n == 279) press(mc.gui.screen(),"archive.myriad.model");
        if (n == 286) shot(mc,"cold-model");
        if (n == 289) {
            mc.gui.setScreen(title);
            long entered=System.nanoTime();
            press(title, "menu.options");
            if(!(mc.gui.screen() instanceof com.myriad.client.gui.astral.ThemeScreen))
                throw new AssertionError("Theme screen unavailable");
            System.out.println("[UI-PROBE] first settings synchronous open ns="+(System.nanoTime()-entered));
        }
        if (n == 300) shot(mc, "settings");
        if (n == 302) press(mc.gui.screen(),"myriad.ui.ui_mode");
        if (n == 306) shot(mc,"settings-lite");
        if (n == 308) press(mc.gui.screen(),"myriad.ui.undo");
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
        if (n == 408) {
            var wall = mc.gui.screen();
            var first = wall.children().stream().filter(c -> c instanceof Button b
                    && b.getMessage().getString().equals(Component.translatable("character.myriad.yike").getString()))
                    .map(Button.class::cast).findFirst().orElseThrow();
            var window = mc.getWindow();
            mc.mouseHandler.onMove(window.handle(), (first.getX()+first.getWidth()/2d)*window.getScreenWidth()/wall.width,
                    (first.getY()+first.getHeight()/2d)*window.getScreenHeight()/wall.height,0,0);
        }
        if (n == 413) shot(mc,"archive");
        if (n == 416) press(mc.gui.screen(), "character.myriad.tianxing");
        if (n == 420) press(mc.gui.screen(),"archive.myriad.skills");
        if (n == 426) mc.mouseHandler.onMove(mc.getWindow().handle(),4,4,0,0);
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
        if (n>=564) matrix(mc,n-564);
    }

    private void matrix(Minecraft mc,int n) {
        int index=n/32, step=n%32;
        var window=mc.getWindow();
        if(index<SIZES.length) {
            int[] size=SIZES[index];
            if(step==0) {
                window.setWindowed(size[0],size[1]);
                mc.options.guiScale().set(size[2]);
                mc.resizeGui();
                mc.gui.setScreen(new TitleScreen(false));
            }
            if(step==10) shot(mc,SCENES[index]);
            if(step==14) press(mc.gui.screen(),"menu.options");
            if(step==25) shot(mc,SCENES[index]+"-settings");
            return;
        }
        int t=n-SIZES.length*32;
        if(t==0) {
            window.setWindowed(960,540);
            mc.options.guiScale().set(3);
            mc.resizeGui();
            mc.gui.setScreen(new TitleScreen(false));
        }
        if(t==8) {
            var screen=mc.gui.screen();
            var layout=com.myriad.client.gui.astral.TitleLayout.of(screen.width,screen.height);
            double x=layout.left()+layout.width()/2.0, y=layout.y(1)+layout.height()/2.0;
            // A hidden SDL window receives pointer coordinates but may skip mouseMoved dispatch.
            mc.setLastInputType(net.minecraft.client.InputType.KEYBOARD_TAB);
            mc.mouseHandler.onMove(window.handle(),x*window.getScreenWidth()/screen.width,
                    y*window.getScreenHeight()/screen.height,0,0);
            screen.mouseMoved(x,y);
        }
        if(t==15) {
            if(mc.getLastInputType().isKeyboard()) throw new AssertionError("Stale keyboard highlight");
            for(var child : mc.gui.screen().children())
                if(child instanceof AstralButton b && b.isSelected())
                    throw new AssertionError("Title action permanently selected: "+b.getMessage().getString());
            var hovered=mc.gui.screen().children().stream()
                    .filter(c -> c instanceof Button b && b.isHovered()).toList();
            if(hovered.size()!=1 || !((Button)hovered.getFirst()).getMessage().getString()
                    .equals(Component.translatable("menu.singleplayer").getString()))
                throw new AssertionError("Expected only singleplayer under the pointer");
            shot(mc,"hover");
        }
        if(t==18) {
            mc.mouseHandler.onMove(window.handle(),4,4,0,0);
            mc.setLastInputType(net.minecraft.client.InputType.KEYBOARD_TAB);
            mc.gui.setScreen(new TitleScreen(false));
        }
        if(t==23) {
            var screen=mc.gui.screen();
            if(!(screen.getFocused() instanceof Button b) || !b.active
                    || !b.getMessage().getString().equals(Component.translatable("menu.multiplayer").getString()))
                throw new AssertionError("Expected initial multiplayer keyboard focus");
            shot(mc,"focus");
        }
        if(t==26) baseline=heapUsed();
        if(t>=26 && t<126) {
            var current=mc.gui.screen();
            long before=System.nanoTime();
            press(current,"menu.options");
            openings[t-26]=System.nanoTime()-before;
            if (mc.gui.screen()==current) throw new AssertionError("Settings action was lost");
            mc.gui.screen().onClose();
            if(!(mc.gui.screen() instanceof TitleScreen)) throw new AssertionError("Return failed");
        }
        if(t==134) {
            Arrays.sort(openings);
            System.out.printf("[UI-PROBE] 100 settings cycles: medianNs=%d p95Ns=%d maxNs=%d heapBefore=%d heapAfter=%d%n",
                    openings[49],openings[94],openings[99],baseline,heapUsed());
        }
        if (t>=135) checkLocalConnection(mc,t-135);
    }

    /** A bound loopback endpoint deliberately delays the handshake. Closing it causes a real refusal on retry. */
    private void checkLocalConnection(Minecraft mc,int t) {
        t -= connectionWaitTicks;
        try {
            if(t==0) {
                loopback=new ServerSocket(0,2,InetAddress.getByName("127.0.0.1"));
                target=new ServerData("UI check","127.0.0.1:"+loopback.getLocalPort(),ServerData.Type.OTHER);
                connect(mc);
            }
            if(t==9) shot(mc,"connecting");
            if(t==13) {
                if(!(mc.gui.screen() instanceof ConnectScreen)) throw new AssertionError("Missing cancel screen");
                press(mc.gui.screen(),"gui.cancel");
                if(mc.gui.screen()!=title) throw new AssertionError("Cancel did not return to parent");
                loopback.close();
            }
            if(t==20) connect(mc);
            if(t==55 || t==101) {
                // Networking is asynchronous. Do not block the render thread waiting for its own callback.
                if (!(mc.gui.screen() instanceof DisconnectedScreen)) {
                    if (awaitingRefusal==0) awaitingRefusal=System.nanoTime();
                    if (!(mc.gui.screen() instanceof ConnectScreen) || System.nanoTime()-awaitingRefusal>10_000_000_000L)
                        throw new AssertionError("Expected refusal, got " + mc.gui.screen());
                    connectionWaitTicks++;
                    return;
                }
                awaitingRefusal=0;
            }
            if (t==58 || t==104) {
                if (!(mc.gui.screen() instanceof DisconnectedScreen)) throw new AssertionError("Refusal screen disappeared");
                shot(mc,t==58?"failure":"retry");
            }
            if(t==60) {
                press(mc.gui.screen(),"myriad.ui.retry");
                if(!(mc.gui.screen() instanceof ConnectScreen)) throw new AssertionError("Retry did not reconnect");
            }
            if(t==110) {
                System.out.println("[UI-PROBE] loopback cancel, refusal, retry and second refusal passed");
                mc.getWindow().setWindowed(640,480);
                mc.options.guiScale().set(4);
                mc.resizeGui();
            }
            if (t==118) {
                StringBuilder reason=new StringBuilder();
                for (int i=1;i<=35;i++) reason.append("Layout probe ").append(i).append('\n');
                mc.gui.setScreen(new DisconnectedScreen(title,Component.translatable("connect.failed"),
                        Component.literal(reason.toString())));
            }
            if (t==125) {
                Screen screen=mc.gui.screen();
                int buttons=0;
                boolean scroll=false;
                for (var child:screen.children()) {
                    if (child instanceof Button button && button.visible) {
                        if (button.getY()<0 || button.getBottom()>screen.height || button.getX()<0
                                || button.getRight()>screen.width) throw new AssertionError("Recovery action clipped");
                        buttons++;
                    }
                    if(child instanceof net.minecraft.client.gui.components.FittingMultiLineTextWidget reason)
                        scroll=reason.showingScrollBar();
                }
                if (buttons != 3 || !scroll || screen.children().stream().noneMatch(c -> c instanceof Button b
                        && b.active && b.getMessage().getString().equals(Component.translatable("myriad.ui.detail_copy").getString())))
                    throw new AssertionError("Long reason displaced recovery actions or copy details");
                shot(mc,"long-error");
            }
            if(t==132) mc.gui.setScreen(ResultArchiveChecks.celebration());
            if(t==150) shot(mc,"small-photo");
            if(t==155) press(mc.gui.screen(),"screen.myriad.report.show_mvp");
            if(t==171) shot(mc,"small-mvp");
            if(t==174) {
                mc.getWindow().setWindowed(960,540);
                mc.options.guiScale().set(3);
                mc.resizeGui();
            }
            if(t==192) shot(mc,"mvp");
            if(t==197) press(mc.gui.screen(),"screen.myriad.report.skip");
            if(t==202) mc.gui.setScreen(new com.myriad.client.gui.lobby.HeroArchiveScreen(
                    title, com.myriad.character.CharacterType.RIVET));
            if(t>=205 && t<221 && (t-205)%2==0) {
                int key=com.mojang.blaze3d.platform.InputConstants.KEY_1+(t-205)/2;
                if(!mc.gui.screen().keyPressed(new KeyEvent(key,0,0))) throw new AssertionError("Archive digit ignored");
            }
            if(t==222) mc.gui.screen().keyPressed(new KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_4,0,0));
            if(t==224) mc.mouseHandler.onMove(mc.getWindow().handle(),4,4,0,0);
            if(t==230) shot(mc,"rivet-archive");
            if(t==234) mc.gui.setScreen(new com.myriad.client.gui.lobby.HeroArchiveScreen(
                    title, com.myriad.character.CharacterType.HUZUO));
            if(t==238) mc.gui.screen().keyPressed(new KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_3,0,0));
            if(t==247) {
                com.myriad.client.gui.lobby.ArchiveDiagramChecks.verifyTwinText();
                shot(mc,"twin-cost");
            }
            if(t==251) mc.stop();
        } catch(IOException e) {
            throw new AssertionError("Loopback probe unavailable",e);
        } catch(RuntimeException | Error e) {
            if(loopback!=null) try { loopback.close(); } catch(IOException close) { e.addSuppressed(close); }
            throw e;
        }
    }
    private void connect(Minecraft mc) {
        ConnectScreen.startConnecting(title,mc,ServerAddress.parseString(target.ip),target,false,null);
    }

    private int originalAccent;
    private void closeout(Minecraft mc, int n) {
        var screen = mc.gui.screen();
        var accent = com.myriad.client.state.ClientPreferences.Option.UI_ACCENT;
        switch (n) {
            case 0 -> {
                mc.getWindow().setWindowed(960,540);
                mc.options.guiScale().set(3);
                mc.resizeGui();
            }
            case 6 -> {
                originalAccent = accent.value();
                mc.gui.setScreen(new com.myriad.client.gui.astral.ThemeScreen(new TitleScreen(false)));
            }
            case 12 -> shot(mc,"theme");
            case 14 -> press(screen,"myriad.ui.ui_accent");
            case 20 -> {
                if (accent.value() != (originalAccent+1)%3) throw new AssertionError("Accent did not apply");
                shot(mc,"accent");
            }
            case 22 -> press(screen,"myriad.ui.undo");
            case 24 -> {
                if (accent.value() != originalAccent) throw new AssertionError("Accent undo failed");
                press(screen,"myriad.options.editor");
            }
            case 29 -> {
                if (!(screen instanceof com.myriad.client.gui.HudEditorScreen)) throw new AssertionError("Editor route failed");
                shot(mc,"editor");
            }
            case 31 -> screen.onClose();
            case 34 -> {
                if (!(screen instanceof com.myriad.client.gui.astral.ThemeScreen)) throw new AssertionError("Editor return failed");
                mc.gui.setScreen(ResultArchiveChecks.preview());
            }
            case 40 -> press(screen,"screen.myriad.report.compare");
            case 42 -> pressMetric(screen,0,11);
            case 47 -> shot(mc,"basic");
            case 49 -> pressMetric(screen,11,12);
            case 54 -> shot(mc,"skill");
            case 56 -> press(screen,"screen.myriad.report.events");
            case 61 -> shot(mc,"events");
            case 63 -> press(screen,"screen.myriad.report.event.first");
            case 68 -> shot(mc,"first");
            case 70 -> press(screen,"gui.back");
            case 72 -> press(screen,"screen.myriad.report.event.resource");
            case 77 -> shot(mc,"zero");
            case 79 -> {
                mc.getWindow().setWindowed(640,480);
                mc.options.guiScale().set(4);
                mc.resizeGui();
            }
            case 85 -> shot(mc,"small-event");
            case 87 -> press(screen,"gui.back");
            case 89 -> mc.gui.setScreen(new com.myriad.client.gui.astral.ThemeScreen(new TitleScreen(false)));
            case 94 -> shot(mc,"small-theme");
            case 96 -> press(screen,"myriad.ui.hud_edit");
            case 102 -> {
                if (!(screen instanceof com.myriad.client.gui.HudEditorScreen)) throw new AssertionError("Narrow editor route failed");
                mc.stop();
            }
        }
    }

    private static void pressMetric(Screen screen, int from, int to) {
        var current = Component.translatable("screen.myriad.report.metric",
                Component.translatable("screen.myriad.report.stat." + from)).getString();
        var target = Component.translatable("screen.myriad.report.metric",
                Component.translatable("screen.myriad.report.stat." + to)).getString();
        var button = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.active && b.getMessage().getString().startsWith(current)).findFirst().orElseThrow();
        button.onPress(new KeyEvent(13,13,0));
        var mc = Minecraft.getInstance();
        for (int key : new int[]{InputConstants.KEY_DOWN, InputConstants.KEY_RETURN}) {
            var event = new KeyEvent(key, key, 0);
            mc.keyboardHandler.keyPress(mc.getWindow().handle(), InputConstants.PRESS, event);
            mc.keyboardHandler.keyPress(mc.getWindow().handle(), InputConstants.RELEASE, event);
        }
        if (screen.children().stream().noneMatch(c -> c instanceof Button b && b.getMessage().getString().startsWith(target)))
            throw new AssertionError("Metric dropdown did not switch to " + target);
    }

    static void press(Screen screen,String key,Object... args) {
        for (var child:screen.children()) {
            if (child instanceof Button button && button.active && button.getMessage().getString().equals(Component.translatable(key,args).getString())) {
                button.onPress(new KeyEvent(13,13,0));
                return;
            }
        }
        throw new AssertionError("Missing action: "+key+" in "+screen.getClass().getName());
    }
    private static void shot(Minecraft mc, String name) {
        var w=mc.getWindow();
        System.out.printf("[UI-PROBE] %s %s %dx%d GUI %dx%d scale=%d%n",name,
                mc.gui.screen().getClass().getSimpleName(),w.getWidth(),w.getHeight(),
                w.getGuiScaledWidth(),w.getGuiScaledHeight(),w.getGuiScale());
        Screenshot.grab(mc.gameDirectory,"interface-"+name+".png",mc.gameRenderer.mainRenderTarget(),1,
                message -> System.out.println("[UI-PROBE] "+message.getString()));
    }
}
