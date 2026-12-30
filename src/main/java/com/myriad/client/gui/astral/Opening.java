package com.myriad.client.gui.astral;

import com.myriad.client.state.ClientPreferences.Option;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;

import static com.myriad.client.gui.astral.Astral.*;

/** One cold-start reel shared by the loading overlay and the first title. Replays belong to their screen. */
public final class Opening {
    private static final int FULL = 7000;
    private static final float DIAGONAL = (float) (Math.PI / 4);
    private static final String[] LINES = {
            "voice.myriad.yike_select", "voice.myriad.shuo_select", "voice.myriad.xuanchen_select",
            "voice.myriad.qinuo_lock", "voice.myriad.rivet_lock", "voice.myriad.yunsheng_lock"
    };
    private static Playback startup;
    private static boolean claimed;
    private static final ClickGuard loadingClick = new ClickGuard();
    /** A press intercepted by LoadingOverlay does not update the title's native double-click history. */
    public static final class ClickGuard {
        private int button = -1;
        private long at;
        public void remember(int key, long now) {
            button = key;
            at = now;
        }
        public boolean consume(int key, long now) {
            boolean skip = button >= 0 && key == button && now - at >= 0 && now - at < 250_000_000L;
            button = -1;
            return skip;
        }
    }
    public static boolean consumeLoadingClick(int button) {
        return loadingClick.consume(button, System.nanoTime());
    }
    public static void skipLoading(int button) {
        if (startup == null || !startup.running) return;
        loadingClick.remember(button, System.nanoTime());
        startup.stop();
    }
    private Playback sequence;

    public static int durationMillis(int mode, boolean seen, boolean animate) {
        if (!animate || mode == 2) return 0;
        return mode == 0 && !seen ? FULL : 2000;
    }

    public static int percent(float progress) {
        return progress >= 0 && progress <= 1 ? (int) (100f * progress) : -1;
    }

    private static Playback initial() {
        if (startup == null) {
            startup = new Playback(durationMillis(Option.UI_INTRO.value(), Option.UI_SEEN.on(), motion()));
        }
        return startup;
    }

    /** Vanilla dispatches no Screen clicks while a reload owns the overlay. Leave its lifecycle alone. */
    public static void skipLoading() {
        if (startup != null) startup.stop();
    }

    public void enter() {
        if (claimed) return;
        claimed = true;
        sequence = initial();
        if (!Option.UI_SEEN.on()) Option.UI_SEEN.set(1);
    }

    public void replay() {
        skip();
        if (motion()) sequence = new Playback(FULL);
    }

    public boolean skip() {
        if (sequence == null) return false;
        boolean active = sequence.running;
        sequence.stop();
        if (sequence == startup) startup = null;
        sequence = null;
        return active;
    }

    /** Returns seconds on the seven-second storyboard. No visible frame is charged to a hidden title. */
    public float frame() {
        if (sequence == null) return 7;
        if (Minecraft.getInstance().gui.overlay() instanceof LoadingOverlay) {
            if (sequence != startup) return 7;
            // Leave vanilla loading untouched. Its fade may already be drawing the title behind it.
            if (!Option.UI_LOADING.on()) return sequence.running ? 0 : 7;
        } else if (startup == sequence) {
            startup = null;
        }
        float t = sequence.advance(true);
        if (!sequence.running) skip();
        return t;
    }

    private static final class Playback {
        private final double rate;
        private final Timeline timeline;
        private boolean running, ready;
        private long last;
        private double elapsed;

        Playback(int duration) {
            running = duration > 0;
            rate = FULL / (double) Math.max(1, duration) * Option.UI_SPEED.value() / 100;
            timeline = new Timeline(FULL, () -> (long) elapsed)
                    .at(2500, () -> { if (ready) UiSounds.crystal.run(); })
                    .at(5000, UiSounds.open);
        }

        float advance(boolean title) {
            if (!running) return 7;
            long now = System.nanoTime();
            if (last != 0) elapsed += (now - last) * rate / 1_000_000;
            last = now;
            // A slow pack holds the completed crystal. The world and calligraphy need real textures.
            if (!ready || !title) elapsed = Math.min(4000, elapsed);
            ready = title;
            float t = timeline.advance(motion(), 1) * 7;
            if (t >= 7) stop();
            return t;
        }

        void stop() {
            if (!running) return;
            running = false;
            timeline.close();
            if (ready) UiSounds.skip.run();
        }
    }

    // Like the vanilla logo, these two textures must be available before the first pack reload.
    public static void registerTextures(TextureManager manager) {
        for (String name : new String[]{"starfield", "loading_crystal"}) {
            var id = Identifier.fromNamespaceAndPath("myriad", "textures/gui/astral/" + name + ".png");
            manager.registerAndLoad(id, new SimpleTexture(id) {
                @Override public TextureContents loadContents(ResourceManager resources) throws IOException {
                    if (resources.getResource(id).isPresent()) return super.loadContents(resources);
                    try (var stream = Opening.class.getResourceAsStream("/assets/myriad/" + id.getPath())) {
                        if (stream == null) throw new IOException("Missing loading texture " + id);
                        return new TextureContents(NativeImage.read(stream), null);
                    }
                }
            });
        }
    }

    public static void terrain(GuiGraphicsExtractor g, LevelLoadTracker tracker) {
        int w = g.guiWidth(), h = g.guiHeight();
        float progress = tracker.hasProgress() ? tracker.serverProgress() : -1;
        int value = percent(progress);
        int y = h * 73 / 100;
        if (!com.myriad.client.gui.lobby.VersusCard.terrain(g, w, h))
            emblem(g, w, h, .35f, 1);
        var chunks = tracker.statusView();
        if (chunks != null) {
            // Keep the real chunk map, inset as a diamond mosaic above the status line.
            int side = 2 * chunks.radius() + 1;
            float cell = Math.min(w, h) * .088f / side;
            g.pose().pushMatrix().translate(w * .5f, h * .577f).rotate(DIAGONAL)
                    .scale(cell, cell).translate(-side * .5f, -side * .5f);
            g.fill(0, 0, side, side, 0x66225370);
            g.outline(0, 0, side, side, 0xb0e8c17a);
            for (int x = 0; x < side; x++) for (int z = 0; z < side; z++) {
                var status = chunks.get(x, z);
                if (status == null) continue;
                int color = status == ChunkStatus.FULL ? GOLD :
                        net.minecraft.util.ARGB.srgbLerp(status.getIndex() / (float) ChunkStatus.FULL.getIndex(), 0xff194359, JADE);
                g.fill(x, z, x + 1, z + 1, color);
            }
            g.pose().popMatrix();
        }
        var status = Component.translatable("multiplayer.downloadingTerrain");
        if (value >= 0) status.append("  " + value + "%");
        label(g, status, w / 2, y - Math.max(10, h / 19), w - 16, Math.max(1, h / 320f), WHITE);
        progressBar(g, w, h, y, value < 0 ? -1 : progress);
    }

    private static void emblem(GuiGraphicsExtractor g, int w, int h, float center, float growth) {
        int size = Math.round(Math.min(w * .54f, h * .34f) * growth);
        int bob = motion() && Option.UI_BACKGROUND.on() && !Option.FLASH_LIMIT.on()
                ? Math.round(size * .018f * (float) Math.sin(System.nanoTime() / 750000000.0)) : 0;
        image(g, "loading_crystal", (w - size) / 2, Math.round(h * center) - size / 2 + bob, size, size);
    }

    /** One instance per vanilla reload. F3+T neither restarts nor acquires the first title's clock. */
    public static final class Loading {
        private static final Component PROBE = Component.literal("Wi 012");
        private static final Component MISSING = PROBE.copy().withStyle(s -> s.withFont(
                new FontDescription.Resource(FontManager.MISSING_FONT)));
        private final Component probe = body(PROBE);
        private final long start = System.nanoTime();
        private final Playback intro = !claimed && !Minecraft.getInstance().isGameLoadFinished() ? initial() : null;

        public boolean showingIntro() {
            return intro != null && intro.ready;
        }

        private boolean textReady() {
            var font = Minecraft.getInstance().font;
            // The Font object exists even when FontManager can only return its missing-glyph provider.
            return font != null && Language.getInstance().has("myriad.ui.opening.loading")
                    && font.width(probe) != font.width(MISSING);
        }

        public void draw(GuiGraphicsExtractor g, float progress, boolean finished) {
            int w = g.guiWidth(), h = g.guiHeight();
            if (w <= 0 || h <= 0) return;
            long ms = (System.nanoTime() - start) / 1_000_000;
            float t = intro == null ? 7 : intro.advance(false);
            int value = percent(progress);
            boolean ready = textReady();
            g.nextStratum();
            backdrop(g, w, h, Math.min(4, t), .84f);
            emblem(g, w, h, .41f, .9f + .1f * ease(t / 4));
            int y = h * 81 / 100;
            if (!finished) progressBar(g, w, h, y, value < 0 ? -1 : progress);
            if (!ready) return;
            float scale = Math.max(1, h / 440f);
            if (!finished) {
                var status = text("opening.loading").copy();
                if (value >= 0) status.append("  " + value + "%");
                label(g, body(status), w / 2, y + Math.max(10, h / 22), w - 16, scale, WHITE);
                if (ms >= 3500) {
                    String line = LINES[(int) ((ms - 3500) / 4500 % LINES.length)];
                    if (Language.getInstance().has(line)) {
                        label(g, body(Component.translatable(line)), w / 2, y - Math.max(13, h / 16),
                                w * 3 / 4, scale * 1.15f, GOLD);
                    }
                }
            }
            if (t < 7) hint(g, w, h);
        }
    }

    private static void progressBar(GuiGraphicsExtractor g, int w, int h, int y, float progress) {
        int length = Math.min(w * 3 / 5, h * 2 / 3), x = (w - length) / 2;
        int thickness = Math.max(2, h / 220);
        // Recessed obsidian-bronze track with top/bottom hairlines
        g.fill(x - 1, y - 1, x + length + 1, y + thickness + 1, 0xaa050c19);
        g.fill(x, y, x + length, y + thickness, 0xd01b2e46);
        g.fill(x, y - 1, x + length, y, 0x66c8a86b);
        g.fill(x, y + thickness, x + length, y + thickness + 1, 0x44526d8a);
        if (progress >= 0) {
            int tip = x + Math.round(length * progress);
            if (tip > x) {
                g.fillGradient(x, y, tip, y + thickness, 0xff8dfaf0, 0xff29a8a6);
                g.fill(x, y, tip, y + 1, 0xdddcfffb);
            }
            if (motion() && !Option.FLASH_LIMIT.on() && tip > x + 10) {
                int shine = x + (int) ((tip - x - 6) * ((System.nanoTime() / 1800000000.0) % 1));
                g.fill(shine, y, shine + 6, y + thickness, 0x99fafffe);
            }
            diamond(g, tip, y + thickness * 0.5f, Math.max(4, h * .011f), 0x4451e6da);
            diamond(g, tip, y + thickness * 0.5f, Math.max(2, h * .0065f), WHITE);
        } else if (motion()) {
            float sweep = (float) ((System.nanoTime() / 1_400_000_000.0) % 1.0);
            int span = Math.max(18, length / 5);
            int head = x + Math.round((length - span) * sweep);
            g.fillGradient(head, y, head + span, y + thickness, 0x4451e6da, 0xff7ef7ec);
        }
        for (int i = 0; i < 2; i++) {
            int end = x + i * length;
            diamond(g, end, y + thickness * 0.5f, Math.max(3, h * .0085f), GOLD);
            diamond(g, end, y + thickness * 0.5f, Math.max(1, h * .004f), INK);
        }
    }

    private static float ease(float value) {
        float f = Math.clamp(value, 0, 1);
        return f * f * (3 - 2 * f);
    }

    private static int fade(int color, float amount) {
        return (Math.round((color >>> 24) * amount) << 24) | (color & 0xffffff);
    }

    public static void stars(GuiGraphicsExtractor g, int w, int h, float seconds, int count) {
        if (w <= 0 || h <= 0) return;
        for (int i = 0; i < count; i++) {
            int x = (i * 7919 + 17) % w, y = h - 1 - (int) ((i * 577L + seconds * (2 + i % 8)) % h);
            int size = i % 13 == 0 ? 2 : 1;
            g.fill(x, y, x + size, y + size, i % 5 == 0 ? 0xb5f5df96 : 0x8851e6da);
        }
    }

    private static void backdrop(GuiGraphicsExtractor g, int w, int h, float t, float sky) {
        // Reveal the controls only once the lettering has mostly cleared the first menu row.
        float opacity = 1 - ease((t - 6.58f) / .42f);
        if (sky > 0) {
            boolean animateBg = motion() && Option.UI_BACKGROUND.on() && !Option.FLASH_LIMIT.on();
            float drift = animateBg ? 1.035f - 0.025f * ease(Math.min(t, 4f) / 4f) : 1f;
            g.pose().pushMatrix().translate(w * .5f, h * .5f).scale(drift, drift).translate(-w * .5f, -h * .5f);
            scene(g, "starfield", w, h);
            g.pose().popMatrix();
            vignette(g, w, h, 0.78f * opacity);
        }
        float veil = Math.max(0f, opacity - sky);
        if (veil > 0.01f) g.fillGradient(0, 0, w, h, fade(0xff03091b, veil), fade(0xff152d51, veil));
        if (t > 4) {
            // The painted environment becomes a silhouette first, then resolves into the actual menu.
            // Reach the menu's exact crop before compositing it, so the crystal never doubles.
            float zoom = 1 + .14f * (1 - ease(t - 5));
            g.pose().pushMatrix().translate(w * .5f, h * .5f).scale(zoom, zoom).translate(-w * .5f, -h * .5f);
            sharpLayer(g, w, h, Math.round(56 * ease(t - 4) * opacity));
            g.pose().popMatrix();
            g.fillGradient(0, 0, w, h, fade(0x33080f20, opacity), fade(0xa6080f20, opacity));
        }
        boolean animate = motion() && Option.UI_BACKGROUND.on() && !Option.FLASH_LIMIT.on();
        int count = Option.UI_QUALITY.value() == 0 ? 0 : Option.UI_PARTICLES.value() * (Option.UI_QUALITY.value() + 1) / 2;
        for (int i = 0; i < count; i++) {
            int x = ((i * 0x9e3779b9 + 17) >>> 1) % w;
            int y = ((i * i * 0x45d9f3b + 47) >>> 1) % h;
            float glow = ease((t - i % 17 * .035f) * 2.4f);
            if (animate) glow *= .78f + .22f * (float) Math.cos(t * 2 + i);
            int color = fade(i % 7 == 0 ? GOLD : i % 3 == 0 ? JADE : WHITE, glow * opacity);
            int r = Math.max(1, h / 550);
            if (i % 9 == 0) {
                g.fill(x - 3 * r, y, x + 4 * r, y + r, fade(color, .4f));
                g.fill(x, y - 3 * r, x + r, y + 4 * r, fade(color, .4f));
            }
            g.fill(x, y, x + r, y + r, color);
        }
    }

    private static void diamond(GuiGraphicsExtractor g, float x, float y, float radius, int color) {
        float k = radius * .707107f;
        g.pose().pushMatrix().translate(x, y).scale(k, k).rotate(DIAGONAL);
        g.fill(-1, -1, 1, 1, color);
        g.pose().popMatrix();
    }

    private static void cubes(GuiGraphicsExtractor g, int w, int h, float t) {
        int count = 12 + Option.UI_QUALITY.value() * 4;
        for (int i = 0; i < count; i++) {
            float f = ease((t - 1 - i % 5 * .08f) / 1.18f);
            float radius = h * ((.65f + i % 3 * .12f) * (1 - f) + .02f);
            double angle = i * 2.39996 + f * 1.45;
            float size = h * (.009f + i % 4 * .004f) * ease((t - 1) * 4);
            size *= 1 - ease((t - 2.5f) * 3);
            if (size <= 0) continue;
            var pose = g.pose();
            pose.pushMatrix().translate(w * .5f + radius * (float) Math.cos(angle),
                    h * .44f + radius * .64f * (float) Math.sin(angle)).scale(size, size);
            for (int face = 0; face < 3; face++) {
                pose.pushMatrix().rotate(face * 2.094395f).translate(0, -.5f)
                        .scale(.612372f, .353553f).rotate(DIAGONAL);
                int color = face == 0 ? WHITE : face == 1 ? 0xff116d88 : i % 4 == 0 ? GOLD : JADE;
                g.fillGradient(-1, -1, 1, 1, color, fade(color, .7f));
                pose.popMatrix();
            }
            pose.popMatrix();
        }
    }

    private static void crystal(GuiGraphicsExtractor g, int w, int h, float t) {
        if (t > 1 && t < 2.84f) cubes(g, w, h, t);
        float gather = ease(t - 4);
        emblem(g, w, h, .41f - .104f * gather, ease((t - 2.5f) / 1.5f) * (1 - .45f * gather));
    }

    private static void hint(GuiGraphicsExtractor g, int w, int h) {
        label(g, body(text("skip")), w / 2, h - Math.max(11, h / 21), w - 16, Math.max(1, h / 490f), MUTED);
    }

    public void draw(GuiGraphicsExtractor g, int w, int h, TitleLayout layout, float t) {
        if (t >= 7) return;
        g.nextStratum();
        // Match the final reload frame before resolving into the title artwork.
        float sky = .84f * (1 - ease(t - 4));
        backdrop(g, w, h, t, sky);
        if (t < 5) {
            crystal(g, w, h, t);
        } else {
            float pull = ease((t - 6) / .9f);
            int start = Math.min(w, Math.round(h * .8f));
            int size = Math.round(start + (layout.logoWidth() - start) * pull);
            int x = Math.round((w - start) * .5f * (1 - pull) + layout.logoX() * pull);
            int y = Math.round((h - start * .75f) * .5f * (1 - pull) + layout.logoY() * pull);
            int split = y + size / 4;
            if (t < 6) {
                g.enableScissor(x, y, x + size, split);
                image(g, "logo", x, y, size, size * 3 / 4);
                g.disableScissor();
                int reveal = Math.round(size * ease(t - 5));
                if (reveal > 0) {
                    g.enableScissor(x, split, x + reveal, y + size * 3 / 4);
                    image(g, "logo", x, y, size, size * 3 / 4);
                    g.disableScissor();
                }
            } else image(g, "logo", x, y, size, size * 3 / 4);
        }
        if (t < 6) hint(g, w, h);
    }
}
