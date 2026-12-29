package com.myriad.client;

import com.myriad.client.state.ClientPreferences.Option;
import java.util.Arrays;
import java.util.Locale;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

/** Client GameTest only. Measures the CPU work inside HudOverlay, not the GPU, present, or a full match. */
public final class HudCostCapture {
    public static final boolean ENABLED = "1".equals(System.getenv("MYRIAD_HUD_CAPTURE"));
    private static final int WARMUP = 16;
    private static final int SAMPLES = 60;
    private static long sampleStart, elapsed;
    private static final long[] times = new long[SAMPLES];
    private static int count = SAMPLES;
    private static long start;

    public static void begin() {
        if (count < SAMPLES && Minecraft.getInstance().gui.screen() == null && ClientDataHolder.inGame())
            start = System.nanoTime();
    }

    public static void end() {
        if (start == 0) return;
        if (count == -1) sampleStart = start;
        if (count == SAMPLES - 1) elapsed = start - sampleStart;
        if (count >= 0 && count < SAMPLES) times[count] = System.nanoTime() - start;
        count++;
        start = 0;
    }

    static void record(ClientGameTestContext client) {
        if (!ENABLED) return;
        int previous = client.computeOnClient(mc -> Option.UI_MODE.value());
        int decor = client.computeOnClient(mc -> Option.HUD_DECOR.value());
        int scale = client.computeOnClient(mc -> mc.options.guiScale().get());
        try {
            client.getInput().resizeWindow(1920, 1080);
            client.runOnClient(mc -> {
                mc.options.guiScale().set(3);
                mc.resizeGui();
                Option.HUD_DECOR.set(1);
            });
            // Fixed order ABBA reduces the effect of ongoing compilation. Do not change match state.
            int[] order = {2, 0, 0, 2};
            for (int i = 0; i < order.length; i++) {
                int mode = order[i];
                client.runOnClient(mc -> {
                    Option.UI_MODE.set(mode);
                    count = -WARMUP;
                });
                client.waitFor(mc -> count == SAMPLES, 320);
                client.runOnClient(mc -> {
                    if (mc.gui.screen()!=null || !ClientDataHolder.inGame() || !ClientDataHolder.characterId().equals("fenjue"))
                        throw new AssertionError("Unexpected HUD sample context");
                    var w = mc.getWindow();
                    Arrays.sort(times);
                    System.out.printf(Locale.ROOT, "[combat-sample] %s frames=%d elapsedNs=%d meanFps=%.3f%n",
                            mode == 0 ? "full" : "classic", SAMPLES, elapsed, SAMPLES * 1e9 / elapsed);
                    System.out.printf(Locale.ROOT,
                            "[MYRIAD-HUD] %s %dx%d gui=%dx%d fps=%d samples=%d meanNs=%.1f medianNs=%d p95Ns=%d maxNs=%d%n",
                            mode == 0 ? "full" : "classic",w.getWidth(),w.getHeight(),w.getGuiScaledWidth(),
                            w.getGuiScaledHeight(),mc.getFps(),SAMPLES,Arrays.stream(times).average().orElseThrow(),
                            times[SAMPLES/2],times[SAMPLES*95/100-1],times[SAMPLES-1]);
                });
                if (i < 2) client.takeScreenshot(mode == 0 ? "hud-full" : "hud-classic");
            }
        } finally {
            client.runOnClient(mc -> {
                count = SAMPLES;
                start = 0;
                Option.UI_MODE.set(previous);
                Option.HUD_DECOR.set(decor);
                mc.options.guiScale().set(scale);
                mc.resizeGui();
            });
            client.getInput().resizeWindow(854, 480);
        }
    }
}
