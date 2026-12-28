package com.myriad.client.gui.polish;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.util.PngInfo;

/** One optional painting per visible screen. Only the background job touches the stream. */
final class PageTexture implements AutoCloseable {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final TextureMetadataSection SAMPLING =
            new TextureMetadataSection(true, true, MipmapStrategy.AUTO, 0);
    private Identifier requested;
    private Object generation;
    private CompletableFuture<NativeImage> pending;
    private SimpleTexture texture;

    // Called during GUI extraction, before the render pass. Never replace or release an Astral texture.
    SimpleTexture select(Identifier file, Object reload, ResourceProvider resources, Executor io) {
        if (file == null) {
            close();
            return null;
        }
        if (!file.equals(requested) || generation != reload) {
            close();
            requested = file;
            generation = reload;
            var result = new CompletableFuture<NativeImage>();
            pending = result;
            io.execute(() -> {
                if (result.isDone()) return;
                var image = read(resources, file);
                // close() can win even during decoding. A late image has no consumer.
                if (!result.complete(image) && image != null) image.close();
            });
        }
        if (pending != null && pending.isDone()) {
            NativeImage image = pending.getNow(null);
            pending = null; // Cache missing/corrupt results until selection or pack generation changes.
            if (image != null) {
                var painting = new SimpleTexture(file);
                try {
                    painting.apply(new TextureContents(image, SAMPLING)); // apply consumes the native pixels
                    texture = painting;
                } catch (RuntimeException failure) {
                    painting.close();
                    LogUtils.getLogger().warn("Cannot upload MYRIAD page background {}", file, failure);
                }
            }
        }
        return texture;
    }

    private static NativeImage read(ResourceProvider resources, Identifier file) {
        try {
            byte[] data;
            try (var in = resources.open(file)) {
                data = in.readNBytes(MAX_BYTES + 1);
            }
            if (data.length > MAX_BYTES) return null;
            var png = PngInfo.fromBytes(data);
            if (!usable(png.width(), png.height())) return null;
            return NativeImage.read(data);
        } catch (IOException | RuntimeException missing) {
            LogUtils.getLogger().debug("Using fallback for MYRIAD background {}", file, missing);
            return null;
        }
    }

    static boolean usable(int width, int height) {
        // Reject the missing-texture checker and pathological resource-pack replacements before decode.
        return width >= 32 && height >= 32 && width <= 4096 && height <= 4096
                && (long) width * height <= 3840L * 2160;
    }

    @Override public void close() {
        if (pending != null) {
            pending.complete(null);
            var image = pending.getNow(null);
            if (image != null) image.close();
            pending = null;
        }
        if (texture != null) {
            texture.close();
            texture = null;
        }
        requested = null;
        generation = null;
    }
}
