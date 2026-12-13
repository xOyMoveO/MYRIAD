package com.myriad.client.gui.lobby;

import com.myriad.client.LobbyClient;
import java.util.WeakHashMap;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * 万象菜单实时动效与东方星盘/流光装饰渲染器。
 * 全部基于真实单调时钟（System.nanoTime），不受顿帧或暂停影响，且严格响应 {@link LobbyClient#reducedMotion()} 减动效开关。
 */
public final class MenuMotion {
    private static final float OPEN_MS = 210f;
    private static final float TOGGLE_MS = 145f;
    private static final float CLICK_FLASH_MS = 145f;
    private static final long SHEEN_PERIOD_MS = 3400L;
    private static final float SHEEN_SPAN_MS = 720f;

    private static final class ToggleAnim {
        boolean target;
        float from;
        long changedAtMs;

        ToggleAnim(boolean initial) {
            this.target = initial;
            this.from = initial ? 1f : 0f;
            this.changedAtMs = 0L;
        }
    }

    private static final WeakHashMap<Object, ToggleAnim> TOGGLES = new WeakHashMap<>();

    private MenuMotion() {}

    public static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    public static boolean reducedMotion() {
        return LobbyClient.reducedMotion();
    }

    public static float easeOutCubic(float t) {
        float c = Math.clamp(t, 0f, 1f);
        float inv = 1f - c;
        return 1f - inv * inv * inv;
    }

    public static float easeOutBack(float t) {
        float c = Math.clamp(t, 0f, 1f);
        if (c <= 0f) return 0f;
        if (c >= 1f) return 1f;
        float c1 = 1.35f;
        float c3 = c1 + 1f;
        float u = c - 1f;
        return 1f + c3 * u * u * u + c1 * u * u;
    }

    public static float openProgress(long openedAtMs) {
        if (openedAtMs <= 0L || reducedMotion()) return 1f;
        return easeOutCubic((nowMs() - openedAtMs) / OPEN_MS);
    }

    public static float openOffsetY(long openedAtMs) {
        return (1f - openProgress(openedAtMs)) * 6.5f;
    }

    public static int scrimColor(long openedAtMs) {
        int a = Math.clamp(Math.round(0x74 * openProgress(openedAtMs)), 0, 0x74);
        return (a << 24) | 0x00060C12;
    }

    /** 呼吸脉冲系数 [0, 1]（0.45 Hz，柔和无频闪）。 */
    public static float breath(double phaseOffset) {
        if (reducedMotion()) return 0.55f;
        double sec = nowMs() / 1000.0;
        return (float) (0.5 + 0.5 * Math.sin(sec * 2.8 + phaseOffset));
    }

    /** 平滑追踪开关滑块进度 [0, 1]（带轻微回弹过冲，松弛后严格落在 0 或 1）。 */
    public static float toggleProgress(Object key, boolean on) {
        if (key == null || reducedMotion()) return on ? 1f : 0f;
        long now = nowMs();
        ToggleAnim anim = TOGGLES.get(key);
        if (anim == null) {
            TOGGLES.put(key, new ToggleAnim(on));
            return on ? 1f : 0f;
        }
        if (anim.target != on) {
            anim.from = sampleToggle(anim, now);
            anim.target = on;
            anim.changedAtMs = now;
        }
        return sampleToggle(anim, now);
    }

    private static float sampleToggle(ToggleAnim anim, long now) {
        if (anim.changedAtMs == 0L) return anim.target ? 1f : 0f;
        float t = (now - anim.changedAtMs) / TOGGLE_MS;
        if (t >= 1f) return anim.target ? 1f : 0f;
        float e = easeOutBack(t);
        float goal = anim.target ? 1f : 0f;
        return Math.clamp(anim.from + (goal - anim.from) * e, -0.06f, 1.06f);
    }

    /** 在玄石面板内绘制低透明旋转星盘暗纹与漂浮灵尘，不遮挡文字清晰度。 */
    public static void drawPanelAtmosphere(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean draft) {
        if (w < 96 || h < 56) return;
        int ix = x + 7, iy = y + 7, ir = x + w - 7, ib = y + h - 7;
        if (ir <= ix + 8 || ib <= iy + 8) return;

        g.enableScissor(ix, iy, ir, ib);
        drawAstrolabe(g, x, y, w, h, draft);
        drawAmbientMotes(g, ix, iy, ir - ix, ib - iy, draft);
        g.disableScissor();
    }

    private static void drawAstrolabe(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean draft) {
        double sec = reducedMotion() ? 0.0 : nowMs() / 1000.0;
        double cx = x + w * 0.68;
        double cy = y + h * 0.54;
        double outerR = Math.min(w, h) * 0.43;
        double midR = outerR * 0.72;
        double innerR = outerR * 0.40;

        int ringGold = draft ? 0x26F8D880 : 0x1EF3D492;
        int ringJade = draft ? 0x1DF3D492 : 0x1D88D9BE;
        int tickCol = draft ? 0x34F8D880 : 0x28F3D492;

        // 外环缓慢顺时针星轨
        int outerDots = 44;
        double aOuter = sec * 0.075;
        for (int i = 0; i < outerDots; i++) {
            double a = aOuter + i * (Math.PI * 2.0 / outerDots);
            int px = (int) Math.round(cx + Math.cos(a) * outerR);
            int py = (int) Math.round(cy + Math.sin(a) * outerR);
            int sz = (i % 11 == 0) ? 2 : 1;
            g.fill(px, py, px + sz, py + sz, (i % 11 == 0) ? tickCol : ringGold);
        }

        // 中环缓慢逆时针玉轨 + 8 向刻度
        int midDots = 32;
        double aMid = -sec * 0.115;
        for (int i = 0; i < midDots; i++) {
            double a = aMid + i * (Math.PI * 2.0 / midDots);
            int px = (int) Math.round(cx + Math.cos(a) * midR);
            int py = (int) Math.round(cy + Math.sin(a) * midR);
            g.fill(px, py, px + 1, py + 1, ringJade);
            if (i % 4 == 0) {
                int tx = (int) Math.round(cx + Math.cos(a) * (midR + 4.5));
                int ty = (int) Math.round(cy + Math.sin(a) * (midR + 4.5));
                g.fill(tx, ty, tx + 2, ty + 2, tickCol);
            }
        }

        // 内环四象菱心星纹
        int innerDots = 20;
        double aInner = sec * 0.16;
        for (int i = 0; i < innerDots; i++) {
            double a = aInner + i * (Math.PI * 2.0 / innerDots);
            int px = (int) Math.round(cx + Math.cos(a) * innerR);
            int py = (int) Math.round(cy + Math.sin(a) * innerR);
            g.fill(px, py, px + 1, py + 1, ringGold);
        }

        // 柔和顶部玉辉反光带
        g.fill(x + 12, y + 8, x + w - 12, y + 10, draft ? 0x16F8D880 : 0x1488D9BE);
    }

    private static void drawAmbientMotes(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean draft) {
        double sec = reducedMotion() ? 0.0 : nowMs() / 1000.0;
        int count = Math.min(10, Math.max(5, w / 42));
        for (int i = 0; i < count; i++) {
            double seed = i * 1.6180339;
            double nx = ((seed * 3.17) % 1.0 + 0.04 * Math.sin(sec * (0.45 + (i % 3) * 0.12) + seed * 6.0));
            double ny = 1.0 - (((seed * 2.31) + sec * (0.032 + (i % 4) * 0.008)) % 1.0);
            int mx = x + 4 + (int) Math.round(Math.clamp(nx, 0.0, 1.0) * Math.max(1, w - 8));
            int my = y + 3 + (int) Math.round(ny * Math.max(1, h - 6));
            double fade = Math.sin(ny * Math.PI);
            double twinkle = 0.55 + 0.45 * Math.sin(sec * 2.1 + i * 1.9);
            int alpha = reducedMotion() ? 0x24 : Math.clamp((int) Math.round(0x52 * fade * twinkle), 0, 0x56);
            if (alpha < 10) continue;
            int rgb = (i % 3 == 0 || draft) ? 0x00F3D492 : 0x0088D9BE;
            int sz = (i % 4 == 0) ? 2 : 1;
            g.fill(mx, my, mx + sz, my + sz, (alpha << 24) | rgb);
        }
    }

    /** 四角宝珠与顶冠中心玉钻呼吸高光（极克制微闪）。 */
    public static void drawPanelJewelPulse(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean draft) {
        if (w < 64 || h < 48) return;
        float pulse = breath(0.6);
        int a = Math.round(0x28 + pulse * 0x54);
        int col = (a << 24) | (draft ? 0x00FFF6CC : 0x00D8FFF0);
        // 4 corner cabochon glint pixels (matches 96x96 corner gem centers at logical ~5.5px inset)
        g.fill(x + 5, y + 5, x + 6, y + 6, col);
        g.fill(x + w - 6, y + 5, x + w - 5, y + 6, col);
        g.fill(x + 5, y + h - 6, x + 6, y + h - 5, col);
        g.fill(x + w - 6, y + h - 6, x + w - 5, y + h - 5, col);
        // Top crest central diamond glint
        if (w >= 110) {
            int cx = x + w / 2;
            g.fill(cx - 1, y, cx + 1, y + 1, col);
        }
    }

    /** 按钮动态修饰：悬停平滑光晕、主按钮周期鎏金斜扫流光、点击确认金闪。 */
    public static void drawButtonFx(GuiGraphicsExtractor g, int x, int y, int w, int h,
                                    boolean active, boolean primary, float hoverLevel, long clickAtMs) {
        if (w < 8 || h < 8) return;

        // 1. 主按钮周期斜向鎏金流光扫掠
        if (active && primary && !reducedMotion()) {
            long phase = (nowMs() + (long) (x * 13 + y * 7)) % SHEEN_PERIOD_MS;
            if (phase < (long) SHEEN_SPAN_MS) {
                float p = easeOutCubic(phase / SHEEN_SPAN_MS);
                int ix = x + 3, iy = y + 3, ir = x + w - 3, ib = y + h - 3;
                if (ir > ix && ib > iy) {
                    g.enableScissor(ix, iy, ir, ib);
                    int bandX = ix - 16 + Math.round(p * (w + 32));
                    int strips = Math.max(1, h - 6);
                    for (int row = 0; row < strips; row++) {
                        int sx = bandX - (row / 2);
                        g.fill(sx, iy + row, sx + 9, iy + row + 1, 0x1AFDF4C8);
                        g.fill(sx + 2, iy + row, sx + 6, iy + row + 1, 0x26FFFBE0);
                    }
                    g.disableScissor();
                }
            }
        }

        // 2. 悬停渐亮玉金边晕
        if (active && hoverLevel > 0.02f) {
            int topA = Math.round(hoverLevel * (primary ? 0x90 : 0x74));
            int sideA = Math.round(hoverLevel * 0x52);
            int topCol = (topA << 24) | (primary ? 0x00FFF4C0 : 0x00F3D492);
            int sideCol = (sideA << 24) | 0x0088D9BE;
            g.fill(x + 4, y + 2, x + w - 4, y + 3, topCol);
            g.fill(x + 4, y + h - 3, x + w - 4, y + h - 2, sideCol);
            // 左右菱铆微微点亮
            if (w >= 34) {
                int cy = y + h / 2;
                int pipA = Math.round(hoverLevel * 0xAA);
                int pipCol = (pipA << 24) | 0x00FFF4C8;
                g.fill(x + 4, cy, x + 5, cy + 1, pipCol);
                g.fill(x + w - 5, cy, x + w - 4, cy + 1, pipCol);
            }
        }

        // 3. 点击确认瞬间鎏金微闪 (145ms)
        if (clickAtMs > 0L && !reducedMotion()) {
            float t = (nowMs() - clickAtMs) / CLICK_FLASH_MS;
            if (t >= 0f && t < 1f) {
                float inv = 1f - t;
                int fa = Math.round(inv * inv * 0x96);
                int fc = (fa << 24) | 0x00FFF6CC;
                g.fill(x + 3, y + 3, x + w - 3, y + 4, fc);
                g.fill(x + 3, y + h - 4, x + w - 3, y + h - 3, fc);
                g.fill(x + 3, y + 4, x + 4, y + h - 4, fc);
                g.fill(x + w - 4, y + 4, x + w - 3, y + h - 4, fc);
            }
        }
    }

    /** 列表行悬停时的左起微光渐隐条。 */
    public static void drawRowHoverGlow(GuiGraphicsExtractor g, int x, int y, int w, int h, int accentArgb) {
        if (w < 16 || h < 6) return;
        int rgb = accentArgb & 0x00FFFFFF;
        int span = Math.min(w - 8, 96);
        int bands = 4;
        int seg = Math.max(1, span / bands);
        for (int i = 0; i < bands; i++) {
            int alpha = (bands - i) * 10;
            g.fill(x + 5 + i * seg, y + 2, Math.min(x + w - 3, x + 5 + (i + 1) * seg), y + h - 2, (alpha << 24) | rgb);
        }
    }
}
