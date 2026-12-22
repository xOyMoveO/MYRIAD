package com.myriad.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

/** Shared only by opt-in GameTest training shots. Does not change the server look vector. */
public final class TrainingCamera {
    private TrainingCamera() {}
    public record View(Vec3 eye, float yaw, float pitch) {}
    public static View view;

    static void capture(Minecraft mc, float partial, Path path, AtomicInteger completed) {
        var stamp = new Sample(partial);
        var renderer = mc.gameRenderer;
        renderer.update(stamp);
        renderer.extract(stamp, true);
        renderer.render();
        com.mojang.blaze3d.systems.RenderSystem.getDevice().createCommandEncoder().submit();
        net.minecraft.client.Screenshot.takeScreenshot(renderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(path);
                completed.incrementAndGet();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private record Sample(float value) implements net.minecraft.client.DeltaTracker {
        public float getGameTimeDeltaTicks(){return .5f;}
        public float getGameTimeDeltaPartialTick(boolean frozen){return value;}
        public float getRealtimeDeltaTicks(){return .5f;}
    }
}
