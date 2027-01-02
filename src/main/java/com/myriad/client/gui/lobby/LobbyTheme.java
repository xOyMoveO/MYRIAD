package com.myriad.client.gui.lobby;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** 万象菜单共享视觉系统（96×96 云纹回纹玄石古青铜浮窗 + 顶冠/底缘/菱心雕饰 + 实时动效）。 */
public final class LobbyTheme {
    public static final int GOLD = 0xFFF3D492;
    public static final int JADE = 0xFF88D9BE;
    public static final int TEXT = 0xFFF2F0E6;
    public static final int MUTED = 0xFF9EB3B6;
    public static final int CRIMSON = 0xFFE87A84;
    public static final int DIVIDER = 0x72C4A068;
    public static final int DIVIDER_SHADOW = 0x96070D12;
    public static final int SCRIM = 0x74060C12;

    private static final Identifier DRAFT = id("textures/gui/draft/background.png");
    private static final Identifier HALL_PANEL = id("lobby/panel");
    private static final Identifier DRAFT_PANEL = id("draft/panel");
    private static final Identifier PANEL_CREST = id("match/panel_crest");
    private static final Identifier PANEL_FINIAL = id("match/panel_finial");
    private static final Identifier DIVIDER_ORNAMENT = id("match/divider_ornament");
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
    private static final Identifier TOGGLE_TRACK_ON = id("match/toggle_track_on");
    private static final Identifier TOGGLE_TRACK_OFF = id("match/toggle_track_off");
    private static final Identifier TOGGLE_TRACK_DISABLED = id("match/toggle_track_disabled");
    private static final Identifier TOGGLE_KNOB_ON = id("match/toggle_knob_on");
    private static final Identifier TOGGLE_KNOB_OFF = id("match/toggle_knob_off");
    private static final Identifier TOGGLE_KNOB_DISABLED = id("match/toggle_knob_disabled");
    private static final Identifier SLIDER_TRACK = id("match/slider_track");
    private static final Identifier SLIDER_THUMB = id("match/slider_thumb");
    private static final Identifier SLIDER_THUMB_HOT = id("match/slider_thumb_hover");

    private LobbyTheme() {}
    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("myriad", path); }

    /** 半透明压暗遮罩：用于悬浮菜单，保留背后真实 3D 世界视野而非全屏遮挡。 */
    public static void scrim(GuiGraphicsExtractor g, int width, int height) {
        g.fill(0, 0, width, height, SCRIM);
    }

    /** 遮罩淡入时，控件与点击区域始终对齐。 */
    public static void beginFloating(GuiGraphicsExtractor g, long openedAtMs, int width, int height) {
        g.fill(0, 0, width, height, MenuMotion.scrimColor(openedAtMs));
        g.pose().pushMatrix();
    }

    public static void endFloating(GuiGraphicsExtractor g) {
        g.pose().popMatrix();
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

    /** 绘制带云纹包角、内部旋转星盘暗纹、漂浮灵尘与顶冠/底缘鎏金雕饰的主浮窗面板。 */
    public static void panel(GuiGraphicsExtractor g, boolean draft, int x, int y, int w, int h) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, draft ? DRAFT_PANEL : HALL_PANEL, x, y, w, h);
        MenuMotion.drawPanelAtmosphere(g, x, y, w, h, draft);
        if (!draft && w >= 110 && h >= 56) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL_CREST, x + (w - 64) / 2, y - 4, 64, 10);
            g.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL_FINIAL, x + (w - 48) / 2, y + h - 3, 48, 6);
        }
        MenuMotion.drawPanelJewelPulse(g, x, y, w, h, draft);
    }

    public static void subpanel(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hover) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, hover ? SUBPANEL_HOVER : SUBPANEL, x, y, w, h);
    }

    /** 金玉菱心分隔饰条：宽度足够时中央嵌入 2:1 雕刻菱徽。 */
    public static void divider(GuiGraphicsExtractor g, int x, int y, int w) {
        if (w <= 0) return;
        g.fill(x, y, x + w, y + 1, DIVIDER);
        g.fill(x, y + 1, x + w, y + 2, DIVIDER_SHADOW);
        if (w >= 88) {
            g.blitSprite(RenderPipelines.GUI_TEXTURED, DIVIDER_ORNAMENT, x + (w - 64) / 2, y - 2, 64, 6);
        }
    }

    /** 绘制统一悬浮窗顶栏：左侧金玉菱标 + 标题 + 右侧带呼吸玉点徽章 + 菱心分隔饰条。 */
    public static void header(GuiGraphicsExtractor g, Font font, int x, int y, int w,
                              Component title, Component badge, int badgeColor) {
        // 左侧双层金玉竖标 + 顶部微光菱点
        g.fill(x + 10, y + 9, x + 12, y + 18, GOLD);
        g.fill(x + 10, y + 16, x + 12, y + 18, JADE);
        g.fill(x + 13, y + 12, x + 14, y + 14, 0xCCFFF2C0);
        int badgeW = badge == null || badge.getString().isEmpty() ? 0 : font.width(badge) + 20;
        int maxTitle = Math.max(16, w - 28 - badgeW);
        String line = font.plainSubstrByWidth(title.getString(), maxTitle);
        g.text(font, line, x + 17, y + 10, GOLD);
        if (badgeW > 0) {
            pill(g, font, x + w - 10, y + 8, badge, badgeColor);
        }
        divider(g, x + 10, y + 24, w - 20);
    }

    /** 状态徽章：内嵌呼吸微光菱钻 + 双层边框。 */
    public static void pill(GuiGraphicsExtractor g, Font font, int rightX, int y, Component text, int accent) {
        String s = text.getString();
        int pw = font.width(s) + 16;
        int px = rightX - pw;
        int ph = 12;
        int border = (0xCC << 24) | (accent & 0x00FFFFFF);
        g.fill(px, y, px + pw, y + ph, 0xDC0C161C);
        g.fill(px, y, px + pw, y + 1, border);
        g.fill(px, y + ph - 1, px + pw, y + ph, border);
        g.fill(px, y + 1, px + 1, y + ph - 1, border);
        g.fill(px + pw - 1, y + 1, px + pw, y + ph - 1, border);
        // 呼吸玉钻指示点
        float pulse = MenuMotion.breath(px * 0.05);
        int dotAlpha = Math.round(0x98 + pulse * 0x67);
        int dotCol = (dotAlpha << 24) | (accent & 0x00FFFFFF);
        g.fill(px + 5, y + 4, px + 6, y + 8, dotCol);
        g.fill(px + 4, y + 5, px + 7, y + 7, dotCol);
        g.fill(px + 5, y + 5, px + 6, y + 6, 0xFFF4FFF8);
        g.text(font, s, px + 10, y + 2, accent);
    }

    /** 静态兼容接口：直接绘制 26×13 组合滑动开关。 */
    public static void toggle(GuiGraphicsExtractor g, int x, int y, boolean on, boolean active) {
        Identifier sprite = !active ? TOGGLE_DISABLED : on ? TOGGLE_ON : TOGGLE_OFF;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, 26, 13);
    }

    /** 实时缓动滑动开关：翠玉菱晶滑块按 easeOutBack 丝滑划过青铜滑槽。 */
    public static void toggleAnimated(GuiGraphicsExtractor g, int x, int y, boolean on, boolean active, Object key) {
        Identifier track = !active ? TOGGLE_TRACK_DISABLED : on ? TOGGLE_TRACK_ON : TOGGLE_TRACK_OFF;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, track, x, y, 26, 13);
        float p = active ? MenuMotion.toggleProgress(key, on) : (on ? 1f : 0f);
        int kx = x + 1 + Math.round(p * 12f);
        Identifier knob = !active ? TOGGLE_KNOB_DISABLED : p >= 0.5f ? TOGGLE_KNOB_ON : TOGGLE_KNOB_OFF;
        g.blitSprite(RenderPipelines.GUI_TEXTURED, knob, kx, y, 12, 12);
    }

    /** Soft bottom fade + chevron hint when a scrollable reading pane has more content below. */
    public static void scrollCue(GuiGraphicsExtractor g, Font font, int left, int right, int bottom, int scroll, int max) {
        if (max <= 0 || scroll >= max || right - left < 24) return;
        g.fillGradient(left, bottom - 12, right, bottom, 0x00071322, 0xD8071322);
        g.text(font, "▾", right - 10, bottom - 9, GOLD, false);
    }

    public static void sliderTrack(GuiGraphicsExtractor g, int x, int y, int w, int h, double ratio) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, SLIDER_TRACK, x, y, w, h);
        int fillW = Math.clamp((int) Math.round((w - 4) * ratio), 0, Math.max(0, w - 4));
        if (fillW > 0 && h >= 4) {
            g.fill(x + 2, y + 2, x + 2 + fillW, y + h - 2, 0xFF348474);
            g.fill(x + 2, y + 2, x + 2 + fillW, y + 3, 0xFF9AE8CC);
            if (fillW >= 3) {
                g.fill(x + 1 + fillW, y + 2, x + 2 + fillW, y + h - 2, 0xCCFFF4C8);
            }
        }
    }

    public static void sliderThumb(GuiGraphicsExtractor g, int x, int y, boolean hover) {
        g.blitSprite(RenderPipelines.GUI_TEXTURED, hover ? SLIDER_THUMB_HOT : SLIDER_THUMB, x - 1, y - 1, 10, 17);
    }

    public static void scrollbar(GuiGraphicsExtractor g, int x, int y, int h, int scroll, int maximum, int viewportH) {
        if (maximum <= 0 || h <= 0) return;
        int thumb = Math.max(14, h * viewportH / (viewportH + maximum));
        int thumbY = y + (h - thumb) * scroll / maximum;
        g.fill(x, y, x + 3, y + h, 0xAA0C151B);
        g.fill(x + 1, y + 1, x + 2, y + h - 1, 0x554A6064);
        g.fill(x, thumbY, x + 3, thumbY + thumb, 0xFFC6A066);
        g.fill(x, thumbY, x + 2, thumbY + Math.min(2, thumb), GOLD);
        g.fill(x, thumbY + thumb - 1, x + 3, thumbY + thumb, 0xFF6B5030);
    }

    public static void drawButtonSurface(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                         boolean active, boolean hovered, boolean primary) {
        Identifier sprite = !active ? DISABLED
                : primary ? (hovered ? PRIMARY_HOT : PRIMARY)
                : (hovered ? HOT : BUTTON);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, w, h);
    }

    public static Button button(int x, int y, int w, int h, Component label, Button.OnPress press) {
        return styledButton(x, y, w, h, label, false, false, false, press);
    }

    public static Button primaryButton(int x, int y, int w, int h, Component label, Button.OnPress press) {
        return styledButton(x, y, w, h, label, true, false, false, press);
    }

    /** 选中态页签/当前地图按钮：保持禁用不可重复点击，同时视觉高亮为当前选中态而非灰置。 */
    public static Button tabButton(int x, int y, int w, int h, Component label, boolean selected,
                                   Button.OnPress press) {
        Button b = styledButton(x, y, w, h, label, selected, selected, true, press);
        if (selected) b.active = false;
        return b;
    }

    private static Button styledButton(int x, int y, int w, int h, Component label, boolean primary,
                                       boolean keepSelectedLook, boolean tab, Button.OnPress press) {
        class MenuButton extends Button {
            private float hoverLevel;
            private long lastFrameMs;
            private long clickFlashMs;

            MenuButton() {
                super(x, y, w, h, label, btn -> {
                    ((MenuButton) btn).clickFlashMs = MenuMotion.nowMs();
                    press.onPress(btn);
                }, DEFAULT_NARRATION);
            }

            @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
                boolean hot = active && isHoveredOrFocused();
                long now = MenuMotion.nowMs();
                float dt = lastFrameMs == 0L ? 0.016f : Math.clamp((now - lastFrameMs) / 1000f, 0.001f, 0.1f);
                lastFrameMs = now;
                if (com.myriad.client.gui.polish.PolishMotion.reduced()) {
                    hoverLevel = hot ? 1f : 0f;
                } else {
                    float target = hot ? 1f : 0f;
                    hoverLevel += (target - hoverLevel) * Math.min(1f, dt * 14f);
                }

                boolean visualActive = active || keepSelectedLook;
                var font = Minecraft.getInstance().font;
                Face face = tab ? Face.TAB : ButtonSkin.action(getMessage(),primary);
                ButtonSkin.draw(g,ButtonSkin.fitFace(face,getWidth(),getHeight(),font.width(getMessage())),
                        getX(),getY(),getWidth(),getHeight(),visualActive,hoverLevel,
                        keepSelectedLook,clickFlashMs!=0 && now-clickFlashMs<95,isFocused());

                String line = font.plainSubstrByWidth(getMessage().getString(), Math.max(1, getWidth() - 12));
                int color = keepSelectedLook ? GOLD : !active ? MUTED : hot ? GOLD : (primary ? 0xFFFAFAD2 : TEXT);
                g.text(font, line, getX() + (getWidth() - font.width(line)) / 2,
                        getY() + (getHeight() - 8) / 2, color);
            }
        }
        return new MenuButton();
    }
}
