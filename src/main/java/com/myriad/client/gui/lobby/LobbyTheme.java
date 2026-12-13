package com.myriad.client.gui.lobby;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 万象菜单共享视觉系统（玄石深底 + 古青铜/鎏金包角 + 翠玉/白玉点缀，2:1 像素九宫格）。 */
public final class LobbyTheme {
    public static final int GOLD = 0xFFF3D492;
    public static final int JADE = 0xFF88D9BE;
    public static final int TEXT = 0xFFF2F0E6;
    public static final int MUTED = 0xFF9EB3B6;
    public static final int CRIMSON = 0xFFE87A84;
    public static final int DIVIDER = 0x66B09362;
    public static final int DIVIDER_SHADOW = 0x90070D12;
    public static final int SCRIM = 0x72060C12;

    private static final Identifier DRAFT = id("textures/gui/draft/background.png");
    private static final Identifier HALL_PANEL = id("lobby/panel");
    private static final Identifier DRAFT_PANEL = id("draft/panel");
    private static final Identifier SUBPANEL = id("match/subpanel");
    private static final Identifier SUBPANEL_HOVER = id("match/subpanel_hover");
    private static final Identifier BUTTON = id("match/button");
    private static final Identifier HOT = id("match/button_hover");
    private static final Identifier DISABLED = id("match/button_disabled");
    private static final Identifier PRIMARY = id("match/button_primary");
    private static final Identifier PRIMARY_HOT = id("match/button_primary_hover");
    private static final Identifier TOGGLE_ON = id("match/toggle_on");
    private static final Identifier TOGGLE_OFF = id("match/toggle_off");
    private static final Identifier TOGGLE_DISABLED = id("match/toggle_disabled");
    private static final Identifier SLIDER_TRACK = id("match/slider_track");
    private static final Identifier SLIDER_THUMB = id("match/slider_thumb");
    private static final Identifier SLIDER_THUMB_HOT = id("match/slider_thumb_hover");

    private LobbyTheme() {}
    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("myriad", path); }

    /** 半透明压暗遮罩：用于悬浮菜单，保留背后真实 3D 世界视野而非全屏遮挡。 */
    public static void scrim(GuiGraphicsExtractor g, int width, int height) {
        g.fill(0, 0, width, height, SCRIM);
    }

    /** 选角（draft=true）使用全屏舞台背景；主菜单（draft=false）保持半透明悬浮遮罩。 */
    public static void background(GuiGraphicsExtractor g, boolean draft, int width, int height) {
        if (!draft) {
            scrim(g, width, height);
            return;
        }
        float fill = Math.max(width / 960f, height / 540f);
        float u = Math.min(1f, width / (960f * fill)), v = Math.min(1f, height / (540f * fill));
        g.blit(DRAFT, 0, 0, width, height, (1 - u) / 2, (1 + u) / 2, (1 - v) / 2, (1 + v) / 2);
    }

    public static void panel(GuiGraphicsExtractor g, boolean draft, int x, int y, int w, int h) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, draft ? DRAFT_PANEL : HALL_PANEL, x, y, w, h);
    }

    public static void subpanel(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hover) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, hover ? SUBPANEL_HOVER : SUBPANEL, x, y, w, h);
    }

    public static void divider(GuiGraphicsExtractor g, int x, int y, int w) {
        if (w <= 0) return;
        g.fill(x, y, x + w, y + 1, DIVIDER);
        g.fill(x, y + 1, x + w, y + 2, DIVIDER_SHADOW);
    }

    /** 绘制统一悬浮窗顶栏：左侧金玉竖标 + 标题 + 右侧可选状态徽章 + 底部分隔线。 */
    public static void header(GuiGraphicsExtractor g, Font font, int x, int y, int w,
                              Component title, Component badge, int badgeColor) {
        g.fill(x + 10, y + 9, x + 12, y + 18, GOLD);
        g.fill(x + 10, y + 16, x + 12, y + 18, JADE);
        int badgeW = badge == null || badge.getString().isEmpty() ? 0 : font.width(badge) + 14;
        int maxTitle = Math.max(16, w - 26 - badgeW);
        String line = font.plainSubstrByWidth(title.getString(), maxTitle);
        g.text(font, line, x + 16, y + 10, GOLD);
        if (badgeW > 0) {
            pill(g, font, x + w - 10, y + 8, badge, badgeColor);
        }
        divider(g, x + 10, y + 24, w - 20);
    }

    public static void pill(GuiGraphicsExtractor g, Font font, int rightX, int y, Component text, int accent) {
        String s = text.getString();
        int pw = font.width(s) + 10;
        int px = rightX - pw;
        int ph = 12;
        int border = (0xCC << 24) | (accent & 0x00FFFFFF);
        g.fill(px, y, px + pw, y + ph, 0xD80E181E);
        g.fill(px, y, px + pw, y + 1, border);
        g.fill(px, y + ph - 1, px + pw, y + ph, border);
        g.fill(px, y + 1, px + 1, y + ph - 1, border);
        g.fill(px + pw - 1, y + 1, px + pw, y + ph - 1, border);
        g.text(font, s, px + 5, y + 2, accent);
    }

    public static void toggle(GuiGraphicsExtractor g, int x, int y, boolean on, boolean active) {
        Identifier sprite = !active ? TOGGLE_DISABLED : on ? TOGGLE_ON : TOGGLE_OFF;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, 24, 12);
    }

    public static void sliderTrack(GuiGraphicsExtractor g, int x, int y, int w, int h, double ratio) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, SLIDER_TRACK, x, y, w, h);
        int fillW = Math.clamp((int) Math.round((w - 4) * ratio), 0, Math.max(0, w - 4));
        if (fillW > 0 && h >= 4) {
            g.fill(x + 2, y + 2, x + 2 + fillW, y + h - 2, 0xFF3E8C7A);
            g.fill(x + 2, y + 2, x + 2 + fillW, y + 3, 0xFF88D9BE);
        }
    }

    public static void sliderThumb(GuiGraphicsExtractor g, int x, int y, boolean hover) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, hover ? SLIDER_THUMB_HOT : SLIDER_THUMB, x, y, 8, 16);
    }

    public static void scrollbar(GuiGraphicsExtractor g, int x, int y, int h, int scroll, int maximum, int viewportH) {
        if (maximum <= 0 || h <= 0) return;
        int thumb = Math.max(12, h * viewportH / (viewportH + maximum));
        int thumbY = y + (h - thumb) * scroll / maximum;
        g.fill(x, y, x + 3, y + h, 0xA0101A20);
        g.fill(x, thumbY, x + 3, thumbY + thumb, 0xFFC4A06A);
        g.fill(x, thumbY, x + 2, thumbY + Math.min(2, thumb), GOLD);
    }

    public static void drawButtonSurface(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                         boolean active, boolean hovered, boolean primary) {
        Identifier sprite = !active ? DISABLED
                : primary ? (hovered ? PRIMARY_HOT : PRIMARY)
                : (hovered ? HOT : BUTTON);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, w, h);
    }

    public static Button button(int x, int y, int w, int h, Component label, Button.OnPress press) {
        return styledButton(x, y, w, h, label, false, false, press);
    }

    public static Button primaryButton(int x, int y, int w, int h, Component label, Button.OnPress press) {
        return styledButton(x, y, w, h, label, true, false, press);
    }

    /** 选中态页签/当前地图按钮：保持禁用不可重复点击，同时视觉高亮为当前选中态而非灰置。 */
    public static Button tabButton(int x, int y, int w, int h, Component label, boolean selected,
                                   Button.OnPress press) {
        Button b = styledButton(x, y, w, h, label, selected, selected, press);
        if (selected) b.active = false;
        return b;
    }

    private static Button styledButton(int x, int y, int w, int h, Component label, boolean primary,
                                       boolean keepSelectedLook, Button.OnPress press) {
        class MenuButton extends Button {
            MenuButton() { super(x, y, w, h, label, press, DEFAULT_NARRATION); }

            @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
                boolean hot = active && isHoveredOrFocused();
                boolean visualActive = active || keepSelectedLook;
                drawButtonSurface(g, getX(), getY(), getWidth(), getHeight(), visualActive, hot, primary);
                var font = Minecraft.getInstance().font;
                String line = font.plainSubstrByWidth(getMessage().getString(), Math.max(1, getWidth() - 10));
                int color = keepSelectedLook ? GOLD : !active ? MUTED : hot ? GOLD : (primary ? 0xFFFAFAD2 : TEXT);
                g.text(font, line, getX() + (getWidth() - font.width(line)) / 2,
                        getY() + (getHeight() - 8) / 2, color);
            }
        }
        return new MenuButton();
    }
}
