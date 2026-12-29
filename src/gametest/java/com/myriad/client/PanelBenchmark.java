package com.myriad.client;

import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.lobby.HeroArchiveScreen;
import com.myriad.client.gui.lobby.LobbyScreen;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.Screen;

/** Same disposable lobby and camera on both builds. CPU extraction, engine frame and open times are separate. */
@SuppressWarnings("UnstableApiUsage")
final class PanelBenchmark {
    private static final int FRAMES = 120;
    private final long[] extract = new long[FRAMES], frame = new long[FRAMES];
    private int sample = -30;
    private long start;

    private static void report(String page, String measure, long[] values) {
        var sorted = values.clone();
        Arrays.sort(sorted);
        System.out.printf(Locale.ROOT, "[panel-bench] %s %s n=%d first=%.4f mean=%.4f p95=%.4f max=%.4f ms%n",
                page, measure, values.length, values[0]/1e6, Arrays.stream(sorted).average().orElseThrow()/1e6,
                sorted[(int)Math.ceil(sorted.length*.95)-1]/1e6, sorted[sorted.length-1]/1e6);
    }

    private void sample(ClientGameTestContext ctx, String name, Supplier<Screen> factory) {
        var opens = new long[21];
        for (int n = 0; n < opens.length; n++) {
            opens[n] = ctx.computeOnClient(mc -> {
                long begin = System.nanoTime();
                Screen screen = factory.get();
                mc.gui.setScreen(screen);
                long took = System.nanoTime() - begin;
                if (screen.children().isEmpty()) throw new AssertionError("No controls on " + name);
                return took;
            });
        }
        report(name, "open", opens);
        ctx.runOnClient(mc -> {
            Screen current = mc.gui.screen();
            ScreenEvents.beforeExtract(current).register((s,g,x,y,dt) -> start = System.nanoTime());
            ScreenEvents.afterExtract(current).register((s,g,x,y,dt) -> {
                if (sample >= FRAMES) return;
                if (sample >= 0) {
                    extract[sample] = System.nanoTime() - start;
                    frame[sample] = mc.getFrameTimeNs();
                }
                sample++;
            });
        });
        ctx.waitFor(mc -> sample == FRAMES, 500);
        report(name, "cpuExtract", extract);
        report(name, "engineFrame", frame);
        ctx.takeScreenshot("bench-" + name);
        ctx.runOnClient(mc -> mc.gui.setScreen(null));
    }

    static void run(ClientGameTestContext ctx) {
        new PanelBenchmark().sample(ctx, "lobby", LobbyScreen::new);
        new PanelBenchmark().sample(ctx, "archive", () -> new HeroArchiveScreen(null));
        new PanelBenchmark().sample(ctx, "settings", () -> new ClientOptionsScreen(null));
        ctx.runOnClient(mc -> {
            var runtime = Runtime.getRuntime();
            for (int n = 0; n <= 100; n++) {
                if (n % 25 == 0) {
                    System.out.printf("[panel-bench] switches=%d heapBytes=%d (before GC)%n", n,
                            runtime.totalMemory()-runtime.freeMemory());
                }
                if (n != 100) mc.gui.setScreen(n%2 == 0 ? new LobbyScreen() : new ClientOptionsScreen(null));
            }
            mc.gui.setScreen(null);
        });
        // Test process only. Observe settled heap after repeated initialize / detach cycles.
        for (int round=0;round<=4;round++) {
            if (round>0) ctx.runOnClient(mc -> {
                for(int n=0;n<50;n++) mc.gui.setScreen(n%2==0 ? new LobbyScreen() : new ClientOptionsScreen(null));
                mc.gui.setScreen(null);
            });
            ctx.waitTicks(8);
            System.gc();
            ctx.waitTicks(3);
            var rt=Runtime.getRuntime();
            System.out.printf("[panel-retained] switches=%d bytes=%d%n",round*50,rt.totalMemory()-rt.freeMemory());
        }
    }
}
