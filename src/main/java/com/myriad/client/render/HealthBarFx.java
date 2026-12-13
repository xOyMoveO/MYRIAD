package com.myriad.client.render;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * 统一的血条掉血、治疗与破盾动效绘制工具。
 * 遵循高明度对比分层：暖金白受击瞬闪 → 暖琥珀残影缓出 → 1px 清晰切割亮边。
 */
public final class HealthBarFx {
    private HealthBarFx() {}

    /**
     * 绘制掉血残影与瞬闪（应绘制在底层轨道之上、当前血量填充之前或紧贴当前血量右侧）。
     *
     * @param left     轨道内部左边缘 X
     * @param top      轨道内部上边缘 Y
     * @param height   轨道内部高度
     * @param hpEnd    当前生命值右边缘 X
     * @param trailEnd 残影右边缘 X（已钳制在轨道右界内）
     * @param flash    受击瞬闪强度（0~1）
     * @param faded    是否处于不可选中半透明态
     */
    public static void drawDamageTrail(GuiGraphicsExtractor gui, int left, int top, int height,
                                       int hpEnd, int trailEnd, float flash, boolean faded) {
        if (trailEnd <= hpEnd || height <= 0) {
            return;
        }
        float f = Math.clamp(flash, 0.0F, 1.0F);
        int alpha = faded ? 0x88 : 0xFF;
        int trailW = trailEnd - hpEnd;

        if (HealthBarSkin.available()) {
            HealthBarSkin.drawFillTinted(gui, HealthBarSkin.Fill.DAMAGE_TRAIL,
                    hpEnd, top, trailW, height, HealthBarSkin.tintAlpha(alpha));
            if (f > 0.05F) {
                int flashAlpha = Math.clamp(Math.round(alpha * f), 0, 255);
                HealthBarSkin.drawFillTinted(gui, HealthBarSkin.Fill.DAMAGE_FLASH,
                        hpEnd, top, trailW, height, HealthBarSkin.tintAlpha(flashAlpha));
            }
        } else {
            int baseRgb = lerpRgb(0xF0A066, 0xFFFDF2, f);
            int topRgb = lerpRgb(0xFFD9B2, 0xFFFFFF, f);
            gui.fill(hpEnd, top, trailEnd, top + height, (alpha << 24) | baseRgb);
            if (height >= 3) {
                gui.fill(hpEnd, top, trailEnd, top + 1, ((faded ? 0x66 : 0xCC) << 24) | topRgb);
                gui.fill(hpEnd, top + height - 1, trailEnd, top + height, faded ? 0x33000000 : 0x55220808);
            }
        }
        // 在当前血量与掉血残影交界处绘制 1px 高亮切割线，强化瞬时读数分离感。
        int seamAlpha = Math.clamp(Math.round((faded ? 130 : 235) * (0.65F + 0.35F * f)), 0, 255);
        int seamEnd = Math.min(trailEnd, hpEnd + 1);
        if (seamEnd > hpEnd) {
            gui.fill(hpEnd, top, seamEnd, top + height, (seamAlpha << 24) | 0xFFFDF5);
        }
        // 受击瞬间叠加极短的暖白冲刷，增强击中确认感。
        if (f > 0.15F) {
            int glowAlpha = Math.clamp(Math.round((faded ? 64 : 140) * f), 0, 180);
            int glowLeft = Math.max(left, hpEnd - Math.min(3, Math.max(1, (trailEnd - hpEnd) / 3)));
            gui.fill(glowLeft, top, hpEnd, top + height, (glowAlpha << 24) | 0xFFF4D6);
        }
    }

    /** 绘制治疗增量柔光脉冲。 */
    public static void drawHealPulse(GuiGraphicsExtractor gui, int left, int top, int height,
                                     int healStartX, int hpEnd, float healAlpha, boolean faded) {
        if (healAlpha <= 0.02F || height <= 0) {
            return;
        }
        int x0 = Math.max(left, healStartX);
        if (hpEnd <= x0) {
            return;
        }
        int a = Math.clamp(Math.round((faded ? 105 : 210) * healAlpha), 0, 225);
        if (HealthBarSkin.available()) {
            HealthBarSkin.drawFillTinted(gui, HealthBarSkin.Fill.HEAL_PULSE,
                    x0, top, hpEnd - x0, height, HealthBarSkin.tintAlpha(a));
        } else {
            gui.fill(x0, top, hpEnd, top + height, (a << 24) | 0x7AFF9A);
        }
        if (height >= 3) {
            int topA = Math.clamp(Math.round((faded ? 110 : 210) * healAlpha), 0, 220);
            gui.fill(x0, top, hpEnd, top + 1, (topA << 24) | 0xDCFFE4);
        }
    }

    /** 绘制破盾瞬间的青白消散带。 */
    public static void drawShieldBreak(GuiGraphicsExtractor gui, int top, int height,
                                       int hpEnd, int trackRight, float brokenPixels, float remaining) {
        if (remaining <= 0.02F || brokenPixels <= 0.0F || height <= 0) {
            return;
        }
        int len = Math.max(1, Math.round(brokenPixels * remaining));
        int x0 = Math.min(hpEnd, Math.max(hpEnd - len, trackRight - len));
        int x1 = Math.min(trackRight, x0 + len);
        if (x1 <= x0) {
            return;
        }
        int a = Math.clamp(Math.round(170 * remaining), 0, 200);
        gui.fill(x0, top, x1, top + height, (a << 24) | 0xB8F7FF);
    }

    private static int lerpRgb(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = Math.round(ar + (br - ar) * t);
        int g = Math.round(ag + (bg - ag) * t);
        int bl = Math.round(ab + (bb - ab) * t);
        return (r << 16) | (g << 8) | bl;
    }
}
