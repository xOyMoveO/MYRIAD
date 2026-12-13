package com.myriad.client.gui.choice;

import com.myriad.client.gui.choice.SkillChoiceLayout.Box;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Character information & hero cultivation panel art (2:1 Xuan-stone bronze/jade sprites + subtle live motion). */
public final class SkillChoiceTheme {
    private static final Identifier PANEL = id("skill_choice/panel/myriad_default");
    private static final Identifier CREST = id("textures/gui/skill_choice/meridian_crest.png");
    private static final Identifier PANEL_FINIAL = id("match/panel_finial");
    private static final Identifier DIVIDER_ORNAMENT = id("match/divider_ornament");

    private static final Identifier CARD_IDLE = id("cultivation/card_idle");
    private static final Identifier CARD_HOVER = id("cultivation/card_hover");
    private static final Identifier CARD_LEARNED = id("cultivation/card_learned");
    private static final Identifier CARD_SELECTED = id("cultivation/card_selected");
    private static final Identifier CARD_LOCKED = id("cultivation/card_locked");

    private static final Identifier TAB_IDLE = id("cultivation/tab_idle");
    private static final Identifier TAB_HOVER = id("cultivation/tab_hover");
    private static final Identifier TAB_SELECTED = id("cultivation/tab_selected");

    private static final Identifier ICON_FRAME = id("cultivation/icon_frame_idle");
    private static final Identifier ICON_FRAME_GOLD = id("cultivation/icon_frame_gold");
    private static final Identifier ICON_FRAME_LOCKED = id("cultivation/icon_frame_locked");

    private static final Identifier TOOLTIP_PANEL = id("cultivation/tooltip_panel");
    private static final Identifier SCROLL_TRACK = id("cultivation/scrollbar_track");
    private static final Identifier SCROLL_THUMB = id("cultivation/scrollbar_thumb");

    public static final int GOLD = 0xFFE8CE90;
    public static final int GOLD_BRIGHT = 0xFFF9E5AA;
    public static final int JADE = 0xFF91D9CA;
    public static final int TEXT = 0xFFEDF2EC;
    public static final int MUTED = 0xFF869C9F;
    public static final int INK = 0xF00A1C22;
    public static final int HP_FILL = 0xFFD94A5A;
    public static final int HP_HI = 0xFFFF909A;
    public static final int MANA_FILL = 0xFF3E8BE0;
    public static final int MANA_HI = 0xFF8ED0FF;
    public static final int GOLD_COIN = 0xFFF7C95B;

    private SkillChoiceTheme() {}

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("myriad", path);
    }

    public static void backdrop(GuiGraphicsExtractor g, SkillChoiceLayout layout) {
        backdrop(g, layout, 0L);
    }

    public static void backdrop(GuiGraphicsExtractor g, SkillChoiceLayout layout, long openedAtMs) {
        var b = layout.panel();
        g.fill(b.x() - 2, b.y() - 2, b.right() + 2, b.bottom() + 2, 0x98040A0E);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL, b.x(), b.y(), b.w(), b.h());
        MenuMotion.drawPanelAtmosphere(g, b.x(), b.y(), b.w(), b.h(), false);
        if (b.w() >= 120 && b.h() >= 64) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL_FINIAL, b.x() + (b.w() - 48) / 2, b.bottom() - 3, 48, 6);
        }
        int h = Math.min(26, layout.titleY() - b.y() + 1);
        if (h >= 8) {
            int w = Math.round(h * 164f / 170f);
            int x = b.x() + (b.w() - w) / 2;
            float pulse = MenuMotion.breath(0.4);
            int auraA = Math.round(0x18 + pulse * 0x26);
            int auraW = Math.max(8, w - 4);
            g.fill(x + (w - auraW) / 2, b.y() + 1, x + (w + auraW) / 2, b.y() + Math.max(4, h / 2),
                    (auraA << 24) | 0x0088D9BE);
            g.blit(CREST, x, b.y() - 2, x + w, b.y() - 2 + h, 0, 1, 0, 1);
        }
        drawCornerJewelGlints(g, b.x(), b.y(), b.w(), b.h());
    }

    private static void drawCornerJewelGlints(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        if (w < 80 || h < 60) return;
        float pulse = MenuMotion.breath(1.1);
        int a = Math.round(0x2A + pulse * 0x56);
        int col = (a << 24) | 0x00DEFFF4;
        g.fill(x + 6, y + 6, x + 7, y + 7, col);
        g.fill(x + w - 7, y + 6, x + w - 6, y + 7, col);
        g.fill(x + 6, y + h - 7, x + 7, y + h - 6, col);
        g.fill(x + w - 7, y + h - 7, x + w - 6, y + h - 6, col);
    }

    public static void divider(GuiGraphicsExtractor g, int left, int right, int y, int color) {
        int span = right - left;
        if (span < 12) return;
        g.fill(left, y, right, y + 1, 0x76C6A268);
        g.fill(left, y + 1, right, y + 2, 0x8E070F14);
        if (span >= 92) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, DIVIDER_ORNAMENT,
                    left + (span - 64) / 2, y - 2, 64, 6);
        } else {
            int middle = (left + right) / 2;
            diamond(g, middle, y, GOLD);
        }
    }

    public static void diamond(GuiGraphicsExtractor g, int x, int y, int color) {
        g.fill(x, y - 2, x + 1, y + 3, color);
        g.fill(x - 2, y, x + 3, y + 1, color);
        g.fill(x - 1, y - 1, x + 2, y + 2, color);
        g.fill(x, y, x + 1, y + 1, 0xFFF8F4DC);
    }

    public static void plate(GuiGraphicsExtractor g, Box b, int border, int fill) {
        g.fill(b.x(), b.y(), b.right(), b.bottom(), border);
        g.fill(b.x() + 1, b.y() + 1, b.right() - 1, b.bottom() - 1, fill);
        if (b.w() > 6 && b.h() > 4) g.fill(b.x() + 3, b.y() + 3, b.right() - 3, b.y() + 4, 0x2949A99D);
    }

    public static void tooltipPanel(GuiGraphicsExtractor g, Box b) {
        g.fill(b.x() + 1, b.y() + 2, b.right() + 2, b.bottom() + 2, 0x9003080C);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, TOOLTIP_PANEL, b.x(), b.y(), b.w(), b.h());
    }

    public static void iconFrame(GuiGraphicsExtractor g, Box b, boolean gold, boolean locked) {
        Identifier sprite = locked ? ICON_FRAME_LOCKED : gold ? ICON_FRAME_GOLD : ICON_FRAME;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, b.x(), b.y(), b.w(), b.h());
    }

    public static void card(GuiGraphicsExtractor g, Box b, boolean selected, boolean learned, boolean locked, boolean hover) {
        Identifier sprite = selected ? CARD_SELECTED
                : locked ? CARD_LOCKED
                : hover ? CARD_HOVER
                : learned ? CARD_LEARNED
                : CARD_IDLE;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, b.x(), b.y(), b.w(), b.h());
        if (selected && !locked) {
            MenuMotion.drawRowHoverGlow(g, b.x(), b.y(), b.w(), b.h(), GOLD);
            float pulse = MenuMotion.breath(b.y() * 0.04);
            int rimA = Math.round(0x34 + pulse * 0x42);
            int rimCol = (rimA << 24) | 0x00FFF2BC;
            g.fill(b.x() + 5, b.y() + 1, b.right() - 5, b.y() + 2, rimCol);
            g.fill(b.x() + 5, b.bottom() - 2, b.right() - 5, b.bottom() - 1, rimCol);
        } else if (hover && !locked) {
            MenuMotion.drawRowHoverGlow(g, b.x(), b.y(), b.w(), b.h(), JADE);
        }
    }

    public static void card(GuiGraphicsExtractor g, Box b, boolean learned, boolean locked, boolean hover) {
        card(g, b, learned, learned, locked, hover);
    }

    public static void tab(GuiGraphicsExtractor g, Box b, boolean selected, boolean hover) {
        Identifier sprite = selected ? TAB_SELECTED : hover ? TAB_HOVER : TAB_IDLE;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, b.x(), b.y(), b.w(), b.h());
        if (selected) {
            MenuMotion.drawRowHoverGlow(g, b.x(), b.y(), b.w(), b.h(), GOLD);
            float pulse = MenuMotion.breath(0.8);
            int a = Math.round(0x48 + pulse * 0x58);
            g.fill(b.x() + 2, b.y() + 4, b.x() + 3, b.bottom() - 4, (a << 24) | 0x00FFF4C0);
        } else if (hover) {
            MenuMotion.drawRowHoverGlow(g, b.x(), b.y(), b.w(), b.h(), JADE);
        }
    }

    public static void panelButton(GuiGraphicsExtractor g, Font font, Box b, String text, boolean enabled, boolean hover, boolean selected) {
        panelButton(g, font, b, text, enabled, hover, selected, 0L);
    }

    public static void panelButton(GuiGraphicsExtractor g, Font font, Box b, String text, boolean enabled, boolean hover,
                                   boolean selected, long clickAtMs) {
        boolean compactClose = b.w() <= 18 && b.h() <= 18 && ("×".equals(text) || "X".equals(text));
        if (compactClose) {
            iconFrame(g, b, hover, !enabled);
            if (hover && enabled) {
                g.fill(b.x() + 2, b.y() + 2, b.right() - 2, b.bottom() - 2, 0x26FF9898);
            }
            int col = !enabled ? MUTED : hover ? 0xFFFFB4B4 : GOLD;
            g.text(font, text, b.x() + (b.w() - font.width(text)) / 2, b.y() + (b.h() - font.lineHeight) / 2, col);
            return;
        }
        LobbyTheme.drawButtonSurface(g, b.x(), b.y(), b.w(), b.h(), enabled, hover, selected);
        MenuMotion.drawButtonFx(g, b.x(), b.y(), b.w(), b.h(), enabled, selected, hover ? 1f : (selected ? 0.3f : 0f), clickAtMs);
        if (!text.isEmpty()) {
            String label = font.plainSubstrByWidth(text, Math.max(1, b.w() - 8));
            int tx = b.x() + (b.w() - font.width(label)) / 2;
            int ty = b.y() + (b.h() - font.lineHeight) / 2;
            int color = !enabled ? MUTED : selected ? GOLD_BRIGHT : hover ? GOLD_BRIGHT : TEXT;
            g.text(font, label, tx, ty, color);
        }
    }

    public static void button(GuiGraphicsExtractor g, Font font, Box b, String text, boolean enabled, boolean hover, boolean selected) {
        panelButton(g, font, b, text, enabled, hover, selected, 0L);
    }

    public static void scrollbar(GuiGraphicsExtractor g, Box track, Box thumb) {
        if (track.w() >= 4) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, SCROLL_TRACK, track.x(), track.y(), track.w(), track.h());
            g.blitSprite(RenderPipelines.GUI_TEXTURED, SCROLL_THUMB, thumb.x(), thumb.y(), thumb.w(), thumb.h());
        } else {
            g.fill(track.x(), track.y(), track.right(), track.bottom(), 0xAA071418);
            g.fill(thumb.x(), thumb.y(), thumb.right(), thumb.bottom(), 0xFFD2AE72);
        }
    }

    /** 紧凑型左对齐状态徽章（玄石底 + 彩边 + 可选呼吸玉钻点），返回实际绘制宽度。 */
    public static int pill(GuiGraphicsExtractor g, Font font, int x, int y, String text, int accent, boolean pulseDot) {
        int dotSpace = pulseDot ? 7 : 0;
        int pw = font.width(text) + 10 + dotSpace;
        int ph = 11;
        int border = (0xBE << 24) | (accent & 0x00FFFFFF);
        g.fill(x, y, x + pw, y + ph, 0xDC0B171E);
        g.fill(x, y, x + pw, y + 1, border);
        g.fill(x, y + ph - 1, x + pw, y + ph, (0x84 << 24) | (accent & 0x00FFFFFF));
        g.fill(x, y + 1, x + 1, y + ph - 1, border);
        g.fill(x + pw - 1, y + 1, x + pw, y + ph - 1, border);
        if (pulseDot) {
            float pulse = MenuMotion.breath(x * 0.07);
            int a = Math.round(0x9A + pulse * 0x65);
            int col = (a << 24) | (accent & 0x00FFFFFF);
            g.fill(x + 4, y + 4, x + 7, y + 7, col);
            g.fill(x + 5, y + 5, x + 6, y + 6, 0xFFF8FFF8);
        }
        g.text(font, text, x + 5 + dotSpace, y + 2, accent);
        return pw;
    }

    /** 精致斜角微进度条（青铜框 + 顶部高光 + 端头亮斑），用于生命/法力/经验/专精进度。 */
    public static void progressBar(GuiGraphicsExtractor g, int x, int y, int w, int h, float ratio, int fill, int hi) {
        if (w < 4 || h < 3) return;
        float clamped = Math.clamp(ratio, 0f, 1f);
        g.fill(x, y, x + w, y + h, 0xFF070D11);
        g.fill(x, y, x + w, y + 1, 0xAA8E714A);
        g.fill(x, y + h - 1, x + w, y + h, 0xAA4A3924);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xE60B151B);
        int innerW = w - 2;
        int fillW = Math.round(innerW * clamped);
        if (fillW > 0) {
            g.fill(x + 1, y + 1, x + 1 + fillW, y + h - 1, fill);
            if (h >= 4) {
                g.fill(x + 1, y + 1, x + 1 + fillW, y + 2, hi);
            }
            if (fillW >= 2) {
                g.fill(x + fillW, y + 1, x + 1 + fillW, y + h - 1, 0xCCFFF8DC);
            }
        }
    }
}
