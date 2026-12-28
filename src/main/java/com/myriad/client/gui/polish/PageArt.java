package com.myriad.client.gui.polish;

import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

/**
 * Opt-in backdrop. Keep one instance per screen, draw first during extraction and close in removed().
 * No world, roster, clock, button, player name or match state is part of the painting.
 */
public final class PageArt implements AutoCloseable {
    static final Identifier SKY = art("astral/starfield");
    static final Identifier CRYSTAL = art("astral/loading_crystal");
    static final Identifier THUNDER = art("astral/thunder");
    static final Identifier LANE = art("astral/lane");
    static final Identifier DUSK = art("lobby/background");

    private static Identifier art(String file) {
        return Identifier.fromNamespaceAndPath("myriad", "textures/gui/" + file + ".png");
    }

    public enum Theme {
        // Horizon, reading veil, optional alternate scene. The central stage stays open on showcase pages.
        LOBBY   (0xff31537f, 0x28051732, null),
        ARCHIVE (0xff403c62, 0xce0c172c, null),
        HERO    (0xff342f5b, 0x300e1432, null),
        AI      (0xff16485d, 0xd1061a2c, null),
        TRAINING(0xff174441, 0xdb061b29, LANE),
        HUB     (0xff1b4a61, 0xd2081429, null),
        SETTINGS(0xff1b344b, 0xe3091729, null),
        REPORT  (0xff493933, 0xd0091628, DUSK),
        VICTORY (0xff9e632e, 0x47412b18, null),
        DEFEAT  (0xff1e345a, 0x9b06193e, DUSK),
        HONORS  (0xff65503b, 0x3216142b, null);

        final int horizon, veil;
        private final Identifier scene;

        Theme(int horizon, int veil, Identifier scene) {
            this.horizon = horizon;
            this.veil = veil;
            this.scene = scene;
        }

        Identifier painting(boolean lite, String heroId) {
            if (lite) return null;
            if ((this == LOBBY || this == HERO || this == HONORS) && "tianxing".equals(heroId))
                return THUNDER;
            return scene;
        }
    }

    private final PageTexture painting = new PageTexture();

    public static boolean lightweight() {
        return Option.UI_MODE.value() != 0 || Option.UI_QUALITY.value() == 0;
    }

    public void draw(GuiGraphicsExtractor g, int w, int h, Theme theme) {
        draw(g, w, h, theme, lightweight());
    }

    /** Explicit quality for previews, including a draft which has not been applied yet. */
    public void draw(GuiGraphicsExtractor g, int w, int h, Theme theme, boolean lite) {
        draw(g, w, h, theme, lite, null);
    }

    /** For a single, explicitly selected hero only. False means the caller should draw its own model/portrait. */
    public boolean drawHero(GuiGraphicsExtractor g, int w, int h, Theme theme, String heroId) {
        return draw(g, w, h, theme, lightweight(), heroId);
    }

    private boolean draw(GuiGraphicsExtractor g, int w, int h, Theme theme, boolean lite, String heroId) {
        if (w <= 0 || h <= 0) {
            close();
            return false;
        }
        var mc = Minecraft.getInstance();
        var sky = mc.getTextureManager().getTexture(SKY);
        // Opening already owns this reloadable texture. Its view changes on every applied pack reload,
        // even when Minecraft keeps the same ReloadableResourceManager wrapper across F3+T.
        var generation = sky.getTextureView();
        var file = theme.painting(lite, heroId);
        var detail = painting.select(file, generation, mc.getResourceManager(), Util.ioPool());
        boolean portrait = detail != null && file == THUNDER;
        var texture = detail != null ? detail : sky;
        var view = texture.getTextureView();
        int sw = view.getWidth(0), sh = view.getHeight(0);
        g.fillGradient(0, 0, w, h, 0xff071526, theme.horizon);
        if (PageTexture.usable(sw, sh)) {
            var crop = crop(w, h, sw, sh, portrait);
            g.blit(view, texture.getSampler(), crop.left, 0, crop.right, h, crop.u0, crop.u1, crop.v0, crop.v1);
            if (crop.left > 0) { // Fade the sides of a full-height painted character into the extended sky.
                int fade = Math.max(1, (crop.right - crop.left) / 6);
                side(g, crop.left, fade, h, 0xff071526, 0x00071526);
                side(g, crop.right - fade, fade, h, 0x00071526, 0xff071526);
            }
        }
        g.fill(0, 0, w, h, theme.veil);
        if (!lite) ornament(g, w, h, theme);
        // Protect title, caption, menu and action rail, including inside a centered ultrawide layout.
        int edge = Math.min(w, Math.round(h * 16f / 9f));
        int margin = (w - edge) / 2;
        int band = Math.max(1, edge * 38 / 100);
        if (margin > 0) {
            g.fill(0, 0, margin, h, 0xde031126);
            g.fill(w - margin, 0, w, h, 0xc9030f23);
        }
        side(g, margin, band, h, 0xde031126, 0x00031126);
        side(g, w - margin - band, band, h, 0x00030f23, 0xc9030f23);
        g.fillGradient(0, 0, w, Math.max(1, h / 4), 0xdf040e20, 0x00040e20);
        g.fillGradient(0, h * 55 / 100, w, h, 0x00020d1f, 0xf5020d1f);
        return portrait;
    }

    record Crop(int left, int right, float u0, float u1, float v0, float v1) {}

    /** Preserve aspect ratio. Keep the dais at 72% height and never cut a painted hero's head on 32:9. */
    static Crop crop(int w, int h, int sw, int sh, boolean portrait) {
        int sourceWidth = Math.max(1, Math.round(h * (float) sw / sh));
        int width = portrait && sourceWidth < w - 2 ? sourceWidth : w;
        int left = (w - width) / 2;
        float ratio = width * (float) sh / (h * (float) sw);
        float du = Math.min(1f, ratio), dv = Math.min(1f, 1f / ratio);
        float u = (1 - du) * .5f, v = (1 - dv) * (portrait ? .25f : .72f);
        return new Crop(left, left + width, u, u + du, v, v + dv);
    }

    private static void side(GuiGraphicsExtractor g, int x, int width, int h, int start, int end) {
        g.pose().pushMatrix().translate(x, h).rotate(-(float) Math.PI / 2);
        g.fillGradient(0, 0, h, width, start, end);
        g.pose().popMatrix();
    }

    private static void ornament(GuiGraphicsExtractor g, int w, int h, Theme theme) {
        switch (theme) {
            case ARCHIVE, REPORT -> {
                // Binding lines sit in the outer 3% of the reading area, outside the cards.
                int edge = Math.min(w, Math.round(h * 16f / 9f));
                int inset = (w - edge) / 2 + edge / 48;
                int line = Math.max(1, edge / 1600);
                int ink = theme == Theme.ARCHIVE ? 0x3976f9e2 : 0x45f1d69e;
                for (int side = 0; side < 2; side++) {
                    int x = side == 0 ? inset : w - inset - line;
                    g.fill(x, h / 6, x + line, h * 5 / 6, ink);
                    for (int i = 2; i <= 10; i += 2) {
                        int y = h * i / 12;
                        g.fill(x - 2 * line, y, x + 3 * line, y + line, ink);
                    }
                }
            }
            case AI -> { // Quiet parallel guides of a tactical board. No positions or player markers.
                int step = Math.max(1, h / 10);
                g.pose().pushMatrix().translate(w * .5f, h * .52f).scale(1, .42f).rotate((float) Math.PI / 4);
                for (int i = -7; i <= 7; i++) {
                    int at = i * step;
                    g.fill(at, -7 * step, at + 1, 7 * step, 0x0976f9e2);
                    g.fill(-7 * step, at, 7 * step, at + 1, 0x0976f9e2);
                }
                g.pose().popMatrix();
            }
            case HUB, TRAINING -> {
                var crystal = Minecraft.getInstance().getTextureManager().getTexture(CRYSTAL).getTextureView();
                if (!PageTexture.usable(crystal.getWidth(0), crystal.getHeight(0))) return;
                int size = Math.max(1, h * 9 / 10);
                g.blit(RenderPipelines.GUI_TEXTURED, CRYSTAL, (w - size) / 2, (h - size) / 2, 0, 0,
                        size, size, size, size, theme == Theme.HUB ? 0x1476f9e2 : 0x0ff1d69e);
            }
            case HONORS, VICTORY -> {
                int horizon = h * 72 / 100;
                int amber = theme == Theme.VICTORY ? 0x75f5b454 : 0x38f3c477;
                g.fillGradient(0, h / 3, w, horizon, amber & 0xffffff, amber);
                g.fillGradient(0, horizon, w, h, amber, amber & 0xffffff);
            }
            default -> { }
        }
    }

    @Override public void close() {
        painting.close();
    }
}
