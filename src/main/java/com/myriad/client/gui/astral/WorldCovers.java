package com.myriad.client.gui.astral;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.myriad.client.state.ClientPreferences.Option;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.PngInfo;
import net.minecraft.util.Util;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelSummary;

/** Page-local textures and an opt-in, single-player-only world thumbnail. */
public final class WorldCovers implements AutoCloseable {
    private record Preview(Identifier texture, int w, int h) {}
    private record Capture(Path target, CompletableFuture<NativeImage> image) {}
    private static Capture pending;
    private final Map<String, Preview> loaded = new HashMap<>();
    private final Map<String, CompletableFuture<NativeImage>> loading = new HashMap<>();

    static Path path(String id, boolean manual) {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config/myriad-world-covers")
                .resolve(ReturnTargets.key(id) + (manual ? "-manual.png" : "-exit.png"));
    }

    public static void onWorldFrame() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.screen() == null) {
            if (pending != null) pending.image.thenAccept(NativeImage::close);
            pending = null;
            return;
        }
        if (pending != null || !(mc.gui.screen() instanceof PauseScreen) || !Astral.title()
                || !Option.UI_LISTS.on() || !WorldLibrary.get().has("auto")) return;
        var server = mc.getSingleplayerServer();
        if (server == null || com.myriad.game.intro.Trial.active(server) || server.isPublished()) return;
        String id = server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString();
        var future = new CompletableFuture<NativeImage>();
        pending = new Capture(path(id, false), future);
        try {
            Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), frame -> {
                try (frame) {
                    future.complete(resize(frame));
                } catch (RuntimeException error) {
                    future.completeExceptionally(error);
                }
            });
        } catch (RuntimeException error) {
            future.completeExceptionally(error);
        }
    }

    public static void onExit(Minecraft mc) {
        Capture capture = pending;
        pending = null;
        if (capture == null) return;
        var server = mc.getSingleplayerServer();
        boolean save = server != null && !server.isPublished() && WorldLibrary.get().has("auto")
                && Astral.title() && Option.UI_LISTS.on()
                && capture.target.equals(path(server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString(), false));
        capture.image.thenAcceptAsync(image -> {
            try (image) {
                if (save) write(image, capture.target);
            } catch (IOException error) {
                LogUtils.getLogger().warn("Could not save MYRIAD exit thumbnail", error);
            }
        }, Util.ioPool());
    }

    private static NativeImage resize(NativeImage source) {
        int w = source.getWidth(), h = source.getHeight();
        float scale = Math.min(1F, 512F / Math.max(w, h));
        var image = new NativeImage(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), false);
        source.resizeSubRectTo(0, 0, w, h, image);
        return image;
    }

    private static void write(NativeImage image, Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        Path temp = Files.createTempFile(destination.getParent(), "cover", ".png");
        try {
            image.writeToFile(temp);
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static NativeImage read(Path file) {
        if (file == null || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return null;
        try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.size(file) > 12_000_000) return null;
            byte[] bytes = in.readNBytes(12_000_001);
            PngInfo info = PngInfo.fromBytes(bytes);
            if (bytes.length > 12_000_000 || (long)info.width() * info.height() > 16_777_216L) return null;
            try (var source = NativeImage.read(bytes)) {
                return resize(source);
            }
        } catch (IOException | RuntimeException error) {
            return null;
        }
    }

    static boolean importPng(Path source, Path destination) {
        try (var image = read(source)) {
            if (image == null) return false;
            write(image, destination);
            return true;
        } catch (IOException | RuntimeException error) {
            return false;
        }
    }

    void prepare(LevelSummary world) {
        String id = world.getLevelId();
        if (loaded.containsKey(id) || loading.containsKey(id)) return;
        Path manual = path(id, true), automatic = path(id, false);
        Path icon = world instanceof LevelSummary.SymlinkLevelSummary ? null : world.getIcon();
        loading.put(id, CompletableFuture.supplyAsync(() -> {
            var image = read(manual);
            if (image == null) image = read(automatic);
            return image != null ? image : read(icon);
        }, Util.ioPool()));
    }

    void tick(Minecraft mc) {
        var iter = loading.entrySet().iterator();
        while (iter.hasNext()) {
            var item = iter.next();
            if (!item.getValue().isDone()) continue;
            iter.remove();
            NativeImage image = item.getValue().getNow(null);
            Preview preview = null;
            if (image != null) {
                var id = Identifier.fromNamespaceAndPath("myriad", "world_cover/" + ReturnTargets.key(item.getKey()));
                mc.getTextureManager().register(id, new DynamicTexture(() -> "MYRIAD world cover", image));
                preview = new Preview(id, image.getWidth(), image.getHeight());
            }
            loaded.put(item.getKey(), preview);
        }
    }

    void draw(GuiGraphicsExtractor g, String id, int x, int y, int w, int h) {
        Preview preview = loaded.get(id);
        if (preview == null) {
            int sw = Math.max(w, Math.ceilDiv(16 * h, 9));
            int sh = Math.max(h, Math.ceilDiv(9 * w, 16));
            g.enableScissor(x, y, x + w, y + h);
            Astral.image(g, "title", x + w - sw, y + (h - sh) / 2, sw, sh);
            g.disableScissor();
            return;
        }
        float k = Math.max((float)w / preview.w, (float)h / preview.h);
        int sw = Math.max(1, Math.round(w / k)), sh = Math.max(1, Math.round(h / k));
        g.blit(RenderPipelines.GUI_TEXTURED, preview.texture, x, y, (preview.w - sw) / 2F, (preview.h - sh) / 2F,
                w, h, sw, sh, preview.w, preview.h);
    }

    void retain(Set<String> visible) {
        loaded.entrySet().removeIf(item -> {
            if (visible.contains(item.getKey())) return false;
            if (item.getValue() != null) Minecraft.getInstance().getTextureManager().release(item.getValue().texture);
            return true;
        });
        loading.entrySet().removeIf(item -> {
            if (visible.contains(item.getKey())) return false;
            item.getValue().thenAccept(image -> { if (image != null) image.close(); });
            return true;
        });
    }

    @Override public void close() { retain(Set.of()); }
}
