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
        for (int i = 0; i < Integer.parseInt(System.getenv("MYRIAD_TRIAL_SMOKE")); i++) {
            context.runOnClient(mc -> TrialClient.open(mc.gui.screen()));
            context.waitForScreen(TrialScreen.class);
            String route="1".equals(System.getenv("MYRIAD_TRIAL_ROUTES")) ?
                    (i%2==0 ? "intro.sunset":"intro.dew") : System.getenv("MYRIAD_TRIAL_COURSE");
            String list=System.getenv("MYRIAD_TRIAL_LIST");
            String selected=list==null?route:list.split(",")[i];
            context.runOnClient(mc -> TrialClient.start(mc.gui.screen(),selected));
            context.waitFor(mc -> mc.player != null && mc.level != null && (mc.gui.screen() == null
                    || mc.gui.screen() instanceof com.myriad.client.intro.Flyover),1200);
            context.waitTicks(5);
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
            if ("1".equals(System.getenv("MYRIAD_TRIAL_PLAY"))) TrialPlay.run(context,server,selected);
            context.runOnClient(mc -> mc.pauseGame(false));
            context.waitFor(mc -> mc.gui.screen() instanceof TrialScreen && mc.isPaused(), 80);
            context.waitTicks(5);
            int tick = server.getTickCount();
            context.waitTicks(8);
            if (server.getTickCount() != tick) throw new AssertionError("Server still ticking");
            context.runOnClient(mc -> mc.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE));
            context.waitForScreen(TitleScreen.class);
            context.waitTicks(10);
            context.runOnClient(mc -> com.myriad.Myriad.LOGGER.info("[trial] after exit active={} screen={} stopped={} path={}",
                    Trial.active(server), mc.gui.screen(), server.isShutdown(), Files.exists(path)));
            context.waitFor(mc -> !Trial.active(server) && !Files.exists(path.getParent()), 200);
            context.waitForScreen(TitleScreen.class);
            if (Trial.active(server) || Files.exists(path.getParent())) throw new AssertionError("Leaked " + path);
            com.myriad.Myriad.LOGGER.info("[trial] returned safely cycle {}", i + 1);
        }
    }
}
