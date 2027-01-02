package com.myriad.client.overlay;

import com.myriad.network.payload.KillAnnouncementPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/**
 * MYRIAD (万象) custom per-tier kill broadcast banners, gilded brush calligraphy titles,
 * high-DPI Noto Serif SC name styling, and procedural flowing-light VFX.
 */
final class KillBannerArt {
    private static final int GOLD = 0xFFD978;
    private static final Style NAME_STYLE = Style.EMPTY.withFont(
            new FontDescription.Resource(Identifier.fromNamespaceAndPath("myriad", "kill_name")));

    record InnerRect(int x, int y, int w, int h) {}
    record Sprite(Identifier texture, int w, int h) {}

    private static Sprite titleSprite(String name, int w, int h) {
        return new Sprite(Identifier.fromNamespaceAndPath("myriad", "textures/gui/kill_banner/titles/" + name + ".png"), w, h);
    }

    static final Sprite TITLE_FIRST_BLOOD = titleSprite("first_blood", 178, 92);
    static final Sprite TITLE_DOUBLE = titleSprite("double", 176, 80);
    static final Sprite TITLE_TRIPLE = titleSprite("triple", 186, 84);
    static final Sprite TITLE_QUADRA = titleSprite("quadra", 190, 86);
    static final Sprite TITLE_PENTA = titleSprite("penta", 254, 112);
    static final Sprite TITLE_SHUTDOWN = titleSprite("shutdown", 178, 90);
    static final Sprite TITLE_ACE = titleSprite("ace", 210, 114);

    static final Sprite BADGE_FIRST = titleSprite("badge_first", 110, 58);
    static final Sprite BADGE_2 = titleSprite("badge_2", 78, 48);
    static final Sprite BADGE_3 = titleSprite("badge_3", 78, 50);
    static final Sprite BADGE_4 = titleSprite("badge_4", 82, 50);
    static final Sprite BADGE_5 = titleSprite("badge_5", 86, 50);

    static boolean useChineseCalligraphy() {
        var mc = Minecraft.getInstance();
        var lang = mc.getLanguageManager().getSelected();
        return lang != null && lang.startsWith("zh");
    }

    static Component styledName(String text) {
        return Component.literal(text).withStyle(NAME_STYLE);
    }

    static Component styledTitle(Component base) {
        return base.copy().withStyle(NAME_STYLE);
    }

    /** Clips a player or hero name cleanly using the Noto Serif SC kill-name font metrics with ellipsis. */
    static Component fitName(Font font, String raw, int maxPx) {
        if (raw == null || raw.isEmpty() || maxPx <= 0) return Component.empty();
        var full = styledName(raw);
        if (font.width(full) <= maxPx) return full;
        var ellipsis = styledName("…");
        int ellW = font.width(ellipsis);
        if (ellW >= maxPx) return styledName(font.plainSubstrByWidth(raw, maxPx));
        int limit = maxPx - ellW;
        int end = raw.length();
        while (end > 1) {
            end = raw.offsetByCodePoints(end, -1);
            var candidate = styledName(raw.substring(0, end));
            if (font.width(candidate) <= limit) {
                return styledName(raw.substring(0, end) + "…");
            }
        }
        return ellipsis;
    }

    static Sprite titleFor(Tier tier) {
        return switch (tier) {
            case FIRST_BLOOD -> TITLE_FIRST_BLOOD;
            case DOUBLE -> TITLE_DOUBLE;
            case TRIPLE -> TITLE_TRIPLE;
            case QUADRA -> TITLE_QUADRA;
            case PENTA -> TITLE_PENTA;
            case SHUTDOWN -> TITLE_SHUTDOWN;
            case ACE -> TITLE_ACE;
            case SINGLE -> TITLE_FIRST_BLOOD;
        };
    }

    static Sprite badgeFor(int multiKill, boolean firstBlood) {
        if (multiKill >= 5) return BADGE_5;
        if (multiKill == 4) return BADGE_4;
        if (multiKill == 3) return BADGE_3;
        if (multiKill == 2) return BADGE_2;
        return firstBlood ? BADGE_FIRST : null;
    }

    static int spriteWidth(Sprite sprite, int targetH) {
        return Math.max(6, Math.round(targetH * (sprite.w() / (float) sprite.h())));
    }

    static int drawSprite(GuiGraphicsExtractor g, Sprite sprite, int x, int centerY, int targetH, float alpha) {
        int drawW = spriteWidth(sprite, targetH);
        if (alpha <= 0.02f) return drawW;
        g.blit(RenderPipelines.GUI_TEXTURED, sprite.texture(), x, centerY - targetH / 2, 0, 0,
                drawW, targetH, sprite.w(), sprite.h(), sprite.w(), sprite.h(),
                argb(Math.round(alpha * 255), 0xFFFFFF));
        return drawW;
    }

    enum Tier {
        SINGLE("kill_1", 512, 108, 0.1161f, 0.2107f, 0.8839f, 0.7851f, 0xF5DFA8, 0xE8C17A, 3600, 0, 2),
        FIRST_BLOOD("first_blood", 512, 134, 0.1448f, 0.3003f, 0.8552f, 0.6937f, 0xFFE0B2, 0xF2C272, 3200, 0, 3),
        DOUBLE("kill_2", 512, 132, 0.2011f, 0.2799f, 0.7981f, 0.7201f, 0xDCFBF6, 0xE8C980, 3000, 2, 3),
        TRIPLE("kill_3", 512, 170, 0.2254f, 0.4044f, 0.7698f, 0.6804f, 0xF3E2FF, 0xF0CA7A, 2800, 3, 4),
        QUADRA("kill_4", 512, 174, 0.1994f, 0.3616f, 0.8006f, 0.6522f, 0xFFE2B8, 0xF5C469, 2600, 4, 5),
        PENTA("kill_5", 768, 326, 0.2663f, 0.3989f, 0.7337f, 0.6047f, 0xFFF2C6, 0xF2CB74, 2300, 8, 5),
        SHUTDOWN("shutdown", 512, 166, 0.1992f, 0.3275f, 0.7992f, 0.6526f, 0xE6F6FF, 0xE8C17A, 3000, 2, 4),
        ACE("ace", 640, 244, 0.2492f, 0.4372f, 0.7508f, 0.6841f, 0xE4FFF9, 0xF2CB74, 2400, 6, 5);

        final Identifier texture;
        final int texW, texH;
        final float u0, v0, u1, v1;
        final int sheenRgb, auraRgb;
        final int cycleMs;
        final int sparks;
        final int rowVertPad;

        Tier(String file, int texW, int texH, float u0, float v0, float u1, float v1,
             int sheenRgb, int auraRgb, int cycleMs, int sparks, int rowVertPad) {
            this.texture = Identifier.fromNamespaceAndPath("myriad", "textures/gui/kill_banner/" + file + ".png");
            this.texW = texW;
            this.texH = texH;
            this.u0 = u0;
            this.v0 = v0;
            this.u1 = u1;
            this.v1 = v1;
            this.sheenRgb = sheenRgb;
            this.auraRgb = auraRgb;
            this.cycleMs = cycleMs;
            this.sparks = sparks;
            this.rowVertPad = rowVertPad;
        }

        static Tier forRow(int multiKill, int flags) {
            if (multiKill >= 5) return PENTA;
            if ((flags & KillAnnouncementPayload.WIPE) != 0) return ACE;
            if (multiKill == 4) return QUADRA;
            if (multiKill == 3) return TRIPLE;
            if (multiKill == 2) return DOUBLE;
            if ((flags & KillAnnouncementPayload.FIRST) != 0) return FIRST_BLOOD;
            if ((flags & KillAnnouncementPayload.SHUTDOWN) != 0) return SHUTDOWN;
            return SINGLE;
        }

        static Tier forFocus(int multiKill, int flags) {
            if (multiKill >= 5) return PENTA;
            if ((flags & KillAnnouncementPayload.WIPE) != 0) return ACE;
            if ((flags & KillAnnouncementPayload.FIRST) != 0) return FIRST_BLOOD;
            if (multiKill == 4) return QUADRA;
            if (multiKill == 3) return TRIPLE;
            if (multiKill == 2) return DOUBLE;
            return SHUTDOWN;
        }
    }

    private KillBannerArt() {}

    /** Draws a sleek, restrained per-tier kill row plate with a single silky brushed-gold glint. */
    static void drawRowBanner(GuiGraphicsExtractor g, Tier tier, int x, int y, int w, int h,
                              long ageMs, float alpha, boolean involved, boolean animate) {
        if (alpha <= 0.02f) return;
        // Restrained symmetric wing padding so stacked rows stay airy and never collide with neighbors or minimap.
        int wingPad = tier == Tier.SINGLE ? 6 : 9;
        int drawW = w + wingPad * 2;
        int drawX = x - wingPad;
        int drawH = h + tier.rowVertPad;
        int drawY = y - (drawH - h) / 2;

        g.blit(RenderPipelines.GUI_TEXTURED, tier.texture, drawX, drawY, 0, 0,
                drawW, drawH, tier.texW, tier.texH, tier.texW, tier.texH, argb(Math.round(alpha * 255), 0xFFFFFF));

        // Subtle vertical gold side pin for viewer-involved rows (understated, never cutting across ornate crests)
        if (involved) {
            int rimA = Math.round(alpha * 185);
            int glowCol = argb(rimA, GOLD);
            g.fill(x + 1, y + 3, x + 2, y + h - 3, glowCol);
            g.fill(x + w - 2, y + 3, x + w - 1, y + h - 3, glowCol);
        }

        // Understated luxury motion: one slow silk specular sheen, zero noisy spark clutter on regular rows.
        if (animate) {
            drawImpactFlash(g, x + 3, y + 2, w - 6, h - 4, ageMs, alpha, tier.sheenRgb, 160, 0.26f);
            drawDiagonalSheen(g, x + 4, y + 2, w - 8, h - 4, ageMs, tier.cycleMs, alpha * 0.36f, tier.sheenRgb, 16, false);
        }
    }

    /** Draws the spotlight focus banner beneath the feed with calm gold sheen and minimal stardust. */
    static void drawFocusBanner(GuiGraphicsExtractor g, Tier tier, int x, int y, int w, int h,
                                long ageMs, float alpha, boolean animate) {
        if (alpha <= 0.02f) return;
        int wingPad = tier == Tier.PENTA || tier == Tier.ACE ? 13 : 11;
        int drawW = w + wingPad * 2;
        int drawX = x - wingPad;
        float innerV = Math.max(0.24f, tier.v1 - tier.v0);
        int idealH = Math.round(h / innerV);
        int drawH = Math.clamp(idealH, h + 8, tier == Tier.PENTA ? 38 : 31);
        int drawY = y - Math.round((drawH - h) * (tier.v0 / Math.max(0.01f, 1f - innerV)));

        g.blit(RenderPipelines.GUI_TEXTURED, tier.texture, drawX, drawY, 0, 0,
                drawW, drawH, tier.texW, tier.texH, tier.texW, tier.texH, argb(Math.round(alpha * 255), 0xFFFFFF));

        if (animate) {
            drawImpactFlash(g, x + 3, y + 2, w - 6, h - 4, ageMs, alpha, GOLD, 190, 0.34f);
            drawDiagonalSheen(g, x + 4, y + 2, w - 8, h - 4, ageMs, Math.max(2000, tier.cycleMs - 300),
                    alpha * 0.50f, tier.sheenRgb, 20, false);
            drawRimRunners(g, x + 8, y + 1, w - 16, h - 2, ageMs, tier.cycleMs, alpha * 0.58f, 0xFFF4D0, GOLD);
            if (tier.sparks > 0) {
                drawSparks(g, drawX + 8, drawY, drawW - 16, drawH, ageMs, alpha * 0.65f,
                        Math.min(4, tier.sparks), 0xFFF3CE, GOLD, tier.ordinal() * 53 + 19);
            }
        }
    }

    /**
     * Draws the grand centerpiece celebration banner for Penta Kill (五杀) and Team Wipe (团灭).
     * Understated luxury VFX: lets the dragon/astrolabe painting shine with one silky champagne-gold sheen,
     * a hairline gold rim runner, and a handful of slow warm-gold stardust glints.
     */
    static InnerRect drawGrandBanner(GuiGraphicsExtractor g, Tier tier, int centerX, int topY, int maxWidth,
                                     long ageMs, float alpha, boolean animate) {
        boolean penta = tier == Tier.PENTA;
        int targetW = Math.min(maxWidth, penta ? 340 : 260);
        int targetH = Math.max(48, Math.round(targetW * (tier.texH / (float) tier.texW)));
        int drawX = centerX - targetW / 2;
        int drawY = topY;

        int innerX = drawX + Math.round(targetW * tier.u0);
        int innerY = drawY + Math.round(targetH * tier.v0);
        int innerW = Math.max(80, Math.round(targetW * (tier.u1 - tier.u0)));
        int innerH = Math.max(18, Math.round(targetH * (tier.v1 - tier.v0)));

        if (alpha <= 0.02f) return new InnerRect(innerX, innerY, innerW, innerH);

        // 1. Monumental Banana-crafted RGBA texture (pure open sky behind wings & astrolabe rays)
        g.blit(RenderPipelines.GUI_TEXTURED, tier.texture, drawX, drawY, 0, 0,
                targetW, targetH, tier.texW, tier.texH, tier.texW, tier.texH, argb(Math.round(alpha * 255), 0xFFFFFF));

        // 2. Refined champagne-gold flowing light (1 silk diagonal sheen + hairline rim glint + subtle gold motes)
        if (animate) {
            drawImpactFlash(g, innerX + 3, innerY + 2, innerW - 6, innerH - 4, ageMs, alpha, 0xFFF4D4, 240, 0.36f);
            drawDiagonalSheen(g, innerX + 4, innerY + 2, innerW - 8, innerH - 4,
                    ageMs, tier.cycleMs, alpha * 0.62f, tier.sheenRgb, penta ? 30 : 24, false);
            drawRimRunners(g, innerX + 8, innerY, innerW - 16, innerH, ageMs, tier.cycleMs + 150,
                    alpha * 0.68f, 0xFFF6D6, GOLD);
            drawSparks(g, drawX + 18, drawY + 10, targetW - 36, targetH - 20, ageMs, alpha * 0.72f,
                    penta ? 8 : 5, 0xFFF6D8, GOLD, penta ? 109 : 71);
        }

        return new InnerRect(innerX, innerY, innerW, innerH);
    }

    /** Crisp ease-out entrance flash that ignites the nameplate when a kill registers. */
    private static void drawImpactFlash(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                        long ageMs, float alpha, int rgb, int durationMs, float strength) {
        if (ageMs < 0 || ageMs >= durationMs || w <= 2 || h <= 2) return;
        float k = 1f - ageMs / (float) durationMs;
        float sq = k * k;
        int fillA = Math.round(alpha * strength * 115 * sq);
        if (fillA > 2) g.fill(x, y, x + w, y + h, argb(fillA, rgb));
        int edgeA = Math.round(alpha * strength * 210 * sq);
        if (edgeA > 2) {
            g.fill(x, y, x + w, y + 1, argb(edgeA, 0xFFFDF2));
            g.fill(x, y + h - 1, x + w, y + h, argb(edgeA, 0xFFFDF2));
        }
    }

    /**
     * Slanted metallic flowing light sweep (斜向流光扫掠), clipped mathematically per scanline so it never
     * bleeds outside the inner nameplate even under arbitrary HudLayoutConfig pose scaling.
     */
    private static void drawDiagonalSheen(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                          long timeMs, int cycleMs, float alpha, int rgb, int beamW, boolean reverse) {
        if (w <= 4 || h <= 2 || alpha <= 0.02f) return;
        float phase = (Math.floorMod(timeMs, cycleMs)) / (float) cycleMs;
        // Sweep across during first 62% of cycle, rest cleanly during remaining 38% for classy rhythm
        if (phase > 0.68f) return;
        float t = phase / 0.68f;
        // Smoothstep velocity curve
        t = t * t * (3f - 2f * t);
        if (reverse) t = 1f - t;

        int slant = Math.max(4, h / 2 + 3);
        float center = x - beamW - slant + t * (w + beamW * 2 + slant * 2);
        int coreW = Math.max(2, beamW / 4);
        int midW = Math.max(4, beamW / 2);
        int outerW = beamW;

        int outerA = Math.round(alpha * 42);
        int midA = Math.round(alpha * 78);
        int coreA = Math.round(alpha * 128);

        int step = h > 22 ? 2 : 1;
        for (int dy = 0; dy < h; dy += step) {
            int sh = Math.min(step, h - dy);
            float rowOffset = (reverse ? -1f : 1f) * (dy / (float) Math.max(1, h) - 0.5f) * slant;
            int cx = Math.round(center + rowOffset);
            drawClampedBand(g, x, x + w, y + dy, sh, cx - outerW / 2, outerW, argb(outerA, rgb));
            drawClampedBand(g, x, x + w, y + dy, sh, cx - midW / 2, midW, argb(midA, rgb));
            drawClampedBand(g, x, x + w, y + dy, sh, cx - coreW / 2, coreW, argb(coreA, 0xFFFDF5));
        }
    }

    /** Symmetrical energy runners racing from center toward both wings along the top & bottom golden rim. */
    private static void drawRimRunners(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                       long timeMs, int cycleMs, float alpha, int coreRgb, int tailRgb) {
        if (w <= 16 || alpha <= 0.02f) return;
        float t = (Math.floorMod(timeMs, cycleMs)) / (float) cycleMs;
        float half = w * 0.5f;
        int mid = x + w / 2;
        int travel = Math.round(t * half);
        int tailLen = Math.max(8, Math.min(28, w / 5));
        // Fade gracefully near start and end of travel
        float env = (float) Math.sin(Math.PI * t);
        int tailA = Math.round(alpha * 130 * env);
        int headA = Math.round(alpha * 220 * env);
        if (headA <= 3) return;

        // Rightward runner (top & bottom)
        int rHead = mid + travel;
        int rStart = Math.max(mid, rHead - tailLen);
        int rEnd = Math.min(x + w, rHead);
        if (rEnd > rStart) {
            g.fill(rStart, y, rEnd, y + 1, argb(tailA, tailRgb));
            g.fill(rStart, y + h - 1, rEnd, y + h, argb(tailA, tailRgb));
            int hStart = Math.max(rStart, rEnd - 4);
            g.fill(hStart, y, rEnd, y + 1, argb(headA, coreRgb));
            g.fill(hStart, y + h - 1, rEnd, y + h, argb(headA, coreRgb));
        }
        // Leftward runner (top & bottom)
        int lHead = mid - travel;
        int lStart = Math.max(x, lHead);
        int lEnd = Math.min(mid, lHead + tailLen);
        if (lEnd > lStart) {
            g.fill(lStart, y, lEnd, y + 1, argb(tailA, tailRgb));
            g.fill(lStart, y + h - 1, lEnd, y + h, argb(tailA, tailRgb));
            int hEnd = Math.min(lEnd, lStart + 4);
            g.fill(lStart, y, hEnd, y + 1, argb(headA, coreRgb));
            g.fill(lStart, y + h - 1, hEnd, y + h, argb(headA, coreRgb));
        }
    }

    /** Deterministic zero-allocation floating stardust & ember cross-star particles. */
    private static void drawSparks(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                   long timeMs, float alpha, int count, int primaryRgb, int secondaryRgb, int seed) {
        if (w <= 8 || h <= 4 || alpha <= 0.03f) return;
        for (int i = 0; i < count; i++) {
            int hash = (i * 73 + seed * 37) & 0x7FFF;
            int period = 2000 + (hash % 1200);
            float phase = (Math.floorMod(timeMs + hash * 19L, period)) / (float) period;
            float env = (float) Math.sin(Math.PI * phase);
            if (env <= 0.12f) continue;

            // Bias sparks slightly toward left/right wings and upper/lower crests so center text stays clean
            float baseU = ((hash * 29) % 1000) / 1000f;
            float sway = (float) Math.sin(phase * 6.283f + i) * 2.5f;
            int px = x + Math.round(baseU * w + sway);
            float startV = 0.25f + ((hash * 17) % 65) / 100f;
            int py = y + Math.round((startV - phase * 0.32f) * h);

            int rgb = (i & 1) == 0 ? primaryRgb : secondaryRgb;
            int a = Math.round(alpha * 195 * env);
            int softA = Math.round(alpha * 85 * env);
            if (a <= 4) continue;

            // Crisp 1x1 bright core + subtle cross-star twinkle on peak phase
            g.fill(px, py, px + 1, py + 1, argb(a, 0xFFFDF5));
            if (env > 0.68f) {
                g.fill(px - 1, py, px + 2, py + 1, argb(softA, rgb));
                g.fill(px, py - 1, px + 1, py + 2, argb(softA, rgb));
            }
        }
    }

    private static void drawClampedBand(GuiGraphicsExtractor g, int minX, int maxX, int y, int h,
                                        int bx, int bw, int color) {
        int x0 = Math.max(minX, bx);
        int x1 = Math.min(maxX, bx + bw);
        if (x1 > x0) g.fill(x0, y, x1, y + h, color);
    }

    static int argb(int a, int rgb) {
        return (Math.clamp(a, 0, 255) << 24) | (rgb & 0xFFFFFF);
    }
}
