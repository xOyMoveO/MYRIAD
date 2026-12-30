package com.myriad.client;

import com.myriad.client.intro.TrialClient;
import com.myriad.client.intro.TrialScreen;
import com.myriad.game.intro.Trial;
import java.nio.file.Files;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.storage.LevelResource;

@SuppressWarnings("UnstableApiUsage")
final class TrialSmoke {
    static void run(ClientGameTestContext context) {
        context.waitForScreen(TitleScreen.class);
        boolean recovery="1".equals(System.getenv("MYRIAD_TRIAL_RECOVERY"));
        if (recovery) cancellation(context);
        boolean flow="1".equals(System.getenv("MYRIAD_TRIAL_FLOW"));
        for (int i = 0; i < Integer.parseInt(System.getenv("MYRIAD_TRIAL_SMOKE")); i++) {
            if (flow) context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),TrialClient.entry().getString()));
            else context.runOnClient(mc -> TrialClient.open(mc.gui.screen()));
            context.waitForScreen(TrialScreen.class);
            String route="1".equals(System.getenv("MYRIAD_TRIAL_ROUTES")) ?
                    (i%2==0 ? "intro.sunset":"intro.dew") : System.getenv("MYRIAD_TRIAL_COURSE");
            String list=System.getenv("MYRIAD_TRIAL_LIST");
            String selected=list==null?route:list.split(",")[i];
            boolean p06="p06".equals(selected) && "1".equals(System.getenv("MYRIAD_TRIAL_PLAY"));
            var original = p06 ? context.computeOnClient(CooperationPlay::prepare) : null;
            if (p06) context.getInput().resizeWindow(1280,800);
            if (flow) {
                context.waitTicks(3);
                context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(), "开始新手教程"));
                context.waitTicks(4);
                context.runOnClient(mc -> {
                    var keyScreen=mc.gui.screen();
                    InterfaceCapture.press(keyScreen,com.myriad.MyriadClient.KEY_SKILL_Q.isUnbound()
                            ?"有技能未绑定 · 快捷绑键":"快捷绑定技能 / 修改按键");
                    if (!(mc.gui.screen() instanceof com.myriad.client.gui.SkillKeyScreen)) throw new AssertionError("Key editor unavailable");
                    mc.gui.screen().onClose();
                });
            }
            long start=System.nanoTime();
            if (flow) context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"确认并进入初境"));
            else context.runOnClient(mc -> TrialClient.start(mc.gui.screen(),selected));
            context.waitFor(mc -> mc.player != null && mc.level != null && (mc.gui.screen() == null
                    || mc.gui.screen() instanceof com.myriad.client.intro.Flyover),1200);
            com.myriad.Myriad.LOGGER.info("[trial-cost] loading_ms={}",(System.nanoTime()-start)/1_000_000);
            context.waitTicks(5);
            if ("1".equals(System.getenv("MYRIAD_CAMERA_INPUT")))
                context.runOnClient(com.myriad.client.intro.CameraInputChecks::verify);
            context.runOnClient(mc -> {
                if (mc.gui.screen() instanceof com.myriad.client.intro.Flyover opening) opening.onClose();
                if (mc.getCameraEntity()!=mc.player) throw new AssertionError("Opening retained camera");
            });
            var server = context.computeOnClient(mc -> mc.getSingleplayerServer());
            var path = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            var base = context.computeOnClient(mc -> mc.getLevelSource().getBaseDir().toAbsolutePath().normalize());
            if (!Trial.active(server) || !path.getFileName().toString().equals("trial")
                    || path.startsWith(base))
                throw new AssertionError("Unsafe world " + path);
            context.waitTicks(6);
            if ("1".equals(System.getenv("MYRIAD_TRIAL_CAPTURE")))
                System.out.println("[trial] "+context.takeScreenshot("trial-intro"));
            if (flow) {
                context.runOnClient(mc -> mc.pauseGame(false));
                context.waitForScreen(TrialScreen.class);
                context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"示范 / 帮助"));
                context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"观看示范"));
                context.waitTicks(8);
                int paused=server.getTickCount();
                context.waitTicks(16);
                if (server.getTickCount()!=paused) throw new AssertionError("Demo changed world time");
                context.runOnClient(mc -> mc.gui.screen().keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE,0,0)));
                context.waitFor(mc -> mc.gui.screen()==null,40);
            }
            if ("1".equals(System.getenv("MYRIAD_TRIAL_PLAY"))) TrialPlay.run(context,server,selected);
            context.runOnClient(mc -> mc.pauseGame(false));
            context.waitFor(mc -> mc.gui.screen() instanceof TrialScreen && mc.isPaused(), 80);
            context.waitTicks(5);
            int tick = server.getTickCount();
            context.waitTicks(8);
            if (server.getTickCount() != tick) throw new AssertionError("Server still ticking");
            if (flow) context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"退出初境"));
            else context.runOnClient(mc -> mc.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE));
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(10);
            context.runOnClient(mc -> com.myriad.Myriad.LOGGER.info("[trial] after exit active={} screen={} stopped={} path={}",
                    Trial.active(server), mc.gui.screen(), server.isShutdown(), Files.exists(path)));
            context.waitFor(mc -> !Trial.active(server) && !Files.exists(path.getParent()), 200);
            context.waitForScreen(TitleScreen.class);
            if (Trial.active(server) || Files.exists(path.getParent())) throw new AssertionError("Leaked " + path);
            if (Trial.view()!=null || com.myriad.game.ModState.isEnabled() || com.myriad.game.GameManager.get()!=null)
                throw new AssertionError("Trial state leaked to title");
            if (p06) {
                context.runOnClient(CooperationPlay::verify);
                context.runOnClient(mc->CooperationPlay.restore(mc,original));
                context.getInput().resizeWindow(854,480);
            }
            TrialMetrics.LESSON.report("lesson");
            TrialMetrics.HUD.report("hud");
            com.myriad.Myriad.LOGGER.info("[trial] returned safely cycle {}", i + 1);
            if (flow) {
                context.runOnClient(mc -> TrialClient.open(mc.gui.screen()));
                context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"试炼档案"));
                context.waitTicks(4);
                System.out.println("[trial] "+context.takeScreenshot("trial-journal"));
                context.runOnClient(mc -> mc.gui.screen().onClose());
                context.runOnClient(mc -> InterfaceCapture.press(mc.gui.screen(),"进阶与专项"));
                context.waitTicks(4);
                System.out.println("[trial] "+context.takeScreenshot("trial-catalogue"));
                context.runOnClient(mc -> { mc.gui.screen().onClose(); mc.gui.screen().onClose(); });
                context.waitForScreen(TitleScreen.class);
            }
        }
        if (recovery) ordinary(context);
    }

    private static void cancellation(ClientGameTestContext context) {
        var once=new java.util.concurrent.atomic.AtomicBoolean();
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((mc,page,w,h)->{
            if (page instanceof net.minecraft.client.gui.screens.LevelLoadingScreen && Trial.loadingPhase()!=null
                    && once.compareAndSet(false,true)) Trial.requestAbort();
        });
        context.runOnClient(mc -> TrialClient.open(mc.gui.screen()));
        context.runOnClient(mc -> TrialClient.start(mc.gui.screen(),"intro.thunder"));
        context.waitFor(mc -> once.get() && Trial.loadingPhase()==null && mc.gui.screen() instanceof TitleScreen,1200);
        if (!Trial.finished() || Trial.view()!=null) throw new AssertionError("Cancelled world survived");
        com.myriad.Myriad.LOGGER.info("[trial] load cancellation returned to title");
    }

    /** An unrelated integrated server, even named trial, must have neither combat nor trial access. */
    private static void ordinary(ClientGameTestContext context) {
        var temp=context.computeOnClient(mc -> mc.gameDirectory.toPath());
        var last=temp.resolve("config/myriad-last-world.txt");
        try {
            byte[] previous=Files.exists(last)?Files.readAllBytes(last):null;
            var store=new com.myriad.game.intro.TrialStore(temp,java.util.UUID.randomUUID());
            try (var lease=store.create()) {
                context.runOnClient(mc -> {
                    var storage=net.minecraft.world.level.storage.LevelStorageSource.createDefault(lease.root());
                    var settings=new net.minecraft.world.level.LevelSettings("Trial guard",
                            net.minecraft.world.level.GameType.SURVIVAL,net.minecraft.world.level.LevelSettings.DifficultySettings.DEFAULT,
                            false,net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
                    new net.minecraft.client.gui.screens.worldselection.WorldOpenFlows(mc,storage).createFreshLevel(
                            "trial",settings,new net.minecraft.world.level.levelgen.WorldOptions(10,false,false),
                            net.minecraft.world.level.levelgen.presets.WorldPresets::createTestWorldDimensions,mc.gui.screen());
                });
                context.waitFor(mc -> mc.player!=null && mc.gui.screen()==null,1200);
                context.waitTicks(12);
                context.runOnClient(mc -> {
                    if (Trial.active(mc.getSingleplayerServer()) || Trial.view()!=null || com.myriad.game.ModState.isEnabled()
                            || ClientDataHolder.modEnabled()) throw new AssertionError("Ordinary world inherited trial");
                    mc.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
                });
                context.waitForScreen(TitleScreen.class);
                context.waitTicks(12);
                context.runOnClient(mc -> {
                    if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.GenericMessageScreen)
                        mc.gui.setScreen(new TitleScreen(false));
                });
            } finally {
                if (previous!=null) Files.write(last,previous);
                else Files.deleteIfExists(last);
            }
            if (store.recover()!=0) throw new AssertionError("Ordinary control retained");
            com.myriad.Myriad.LOGGER.info("[trial] unrelated integrated world isolated");
        } catch (java.io.IOException error) { throw new AssertionError(error); }
    }
}
