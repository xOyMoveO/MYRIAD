package com.myriad.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * 统一的头顶血条与 HUD 血条像素材质图集渲染器（{@code textures/gui/health_bars.png}, 512x256, 2:1 像素密度）。
 * 覆盖头顶血条、首领血条、个人战斗 HUD、队伍栏与顶部目标栏的金属框、色相偏移填充条、斜纹护盾及装饰徽章。
 */
public final class HealthBarSkin {
    public static final String PATH = "textures/gui/health_bars.png";
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("myriad", PATH);
    private static final int TEX_W = 512;
    private static final int TEX_H = 256;

    /** 3-slice 横向拉伸槽框（所有高度按 2:1 源像素精确匹配目标 GUI 像素）。 */
    public enum Frame {
        BOSS(8, 8, 96, 30, 12),
        HUD_HP(8, 46, 96, 26, 8),
        HUD_MANA(8, 80, 96, 24, 8),
        HERO(8, 112, 96, 22, 10),
        HERO_GOLD(8, 142, 96, 22, 10),
        HERO_STONE(8, 172, 96, 22, 10),
        TARGET(8, 202, 96, 20, 10),
        MONSTER(8, 230, 96, 18, 8),
        TEAM_HP(112, 8, 96, 14, 6),
        MINION(112, 30, 96, 16, 6),
        MINION_EXECUTE(112, 54, 96, 16, 6),
        SLIM_RES(112, 78, 96, 8, 4),
        MICRO(112, 94, 96, 6, 4);

        final int u, v, width, height, capSrc;

        Frame(int u, int v, int width, int height, int capSrc) {
            this.u = u;
            this.v = v;
            this.width = width;
            this.height = height;
            this.capSrc = capSrc;
        }
    }

    /** 无缝横向平铺的色相偏移像素填充条（每条 64x22 源像素 = 32x11 GUI 像素）。 */
    public enum Fill {
        SELF(352, 8),
        ALLY(352, 34),
        ENEMY(352, 60),
        HUD_LIFE(352, 86),
        LOW_HP(352, 112),
        MONSTER(352, 138),
        BOSS(352, 164),
        LAST_HIT(352, 190),
        TARGET_MID(352, 216),

        MANA(428, 8),
        HEAT(428, 34),
        OVERHEAT(428, 60),
        XP(428, 86),
        ATTACK(428, 112),
        ATTACK_READY(428, 138),
        DAMAGE_TRAIL(428, 164),
        DAMAGE_FLASH(428, 190),
        HEAL_PULSE(428, 216);

        final int u, v;

        Fill(int u, int v) {
            this.u = u;
            this.v = v;
        }
    }

    /** 45° 斜纹护盾平铺贴图（32x24 源像素，16 GUI px 周期无缝衔接）。 */
    public enum Shield {
        CYAN(224, 88),
        GOLD(264, 88);

        final int u, v;

        Shield(int u, int v) {
            this.u = u;
            this.v = v;
        }
    }

    private HealthBarSkin() {}

    public static boolean available() {
        var mc = Minecraft.getInstance();
        return mc != null && mc.getResourceManager().getResource(TEXTURE).isPresent();
    }

    public static int tint(boolean faded) {
        return faded ? 0x88FFFFFF : 0xFFFFFFFF;
    }

    public static int tintAlpha(int alpha) {
        return (Math.clamp(alpha, 0, 255) << 24) | 0x00FFFFFF;
    }

    /** 以横向 3-slice 绘制血条/资源条槽框，端帽锁定 2:1 不拉伸。 */
    public static void drawFrame(GuiGraphicsExtractor gui, Frame frame, int x, int y, int w, int h, boolean faded) {
        drawFrameAlpha(gui, frame, x, y, w, h, faded ? 0x88 : 0xFF);
    }

    public static void drawFrameAlpha(GuiGraphicsExtractor gui, Frame frame, int x, int y, int w, int h, int alpha) {
        if (w <= 0 || h <= 0 || alpha <= 0) return;
        int color = tintAlpha(alpha);
        int capDst = Math.min(frame.capSrc / 2, w / 2);
        int capSrc = capDst * 2;
        if (capDst > 0) {
            blit(gui, x, y, capDst, h, frame.u, frame.v, capSrc, frame.height, color);
        }
        int midW = w - capDst * 2;
        if (midW > 0) {
            blit(gui, x + capDst, y, midW, h,
                    frame.u + frame.capSrc, frame.v, frame.width - frame.capSrc * 2, frame.height, color);
        }
        if (capDst > 0) {
            blit(gui, x + w - capDst, y, capDst, h,
                    frame.u + frame.width - capSrc, frame.v, capSrc, frame.height, color);
        }
    }

    /** 横向 2:1 平铺 + 纵向 3-slice 绘制色相偏移像素填充条，任意宽度均不拉伸失真。 */
    public static void drawFill(GuiGraphicsExtractor gui, Fill fill, int x, int y, int w, int h, boolean faded) {
        drawFillTinted(gui, fill, x, y, w, h, tint(faded));
    }

    public static void drawFillAlpha(GuiGraphicsExtractor gui, Fill fill, int x, int y, int w, int h, int alpha) {
        drawFillTinted(gui, fill, x, y, w, h, tintAlpha(alpha));
    }

    public static void drawFillTinted(GuiGraphicsExtractor gui, Fill fill, int x, int y, int w, int h, int argbColor) {
        if (w <= 0 || h <= 0 || (argbColor >>> 24) == 0) return;
        for (int off = 0; off < w; off += 32) {
            int chunk = Math.min(32, w - off);
            int srcW = chunk * 2;
            int dx = x + off;
            if (h == 1) {
                blit(gui, dx, y, chunk, 1, fill.u, fill.v + 5, srcW, 2, argbColor);
            } else if (h == 2) {
                blit(gui, dx, y, chunk, 1, fill.u, fill.v + 1, srcW, 2, argbColor);
                blit(gui, dx, y + 1, chunk, 1, fill.u, fill.v + 12, srcW, 2, argbColor);
            } else if (h == 3) {
                blit(gui, dx, y, chunk, 1, fill.u, fill.v, srcW, 2, argbColor);
                blit(gui, dx, y + 1, chunk, 1, fill.u, fill.v + 8, srcW, 4, argbColor);
                blit(gui, dx, y + 2, chunk, 1, fill.u, fill.v + 20, srcW, 2, argbColor);
            } else {
                blit(gui, dx, y, chunk, 1, fill.u, fill.v, srcW, 2, argbColor);
                blit(gui, dx, y + 1, chunk, h - 2, fill.u, fill.v + 2, srcW, 18, argbColor);
                blit(gui, dx, y + h - 1, chunk, 1, fill.u, fill.v + 20, srcW, 2, argbColor);
            }
        }
    }

    /** 横向 2:1 无缝平铺 45° 护盾斜纹，同时保留顶高光与底暗槽且不压扁斜角。 */
    public static void drawShield(GuiGraphicsExtractor gui, Shield shield, int x, int y, int w, int h, boolean faded) {
        drawShieldAlpha(gui, shield, x, y, w, h, faded ? 0x88 : 0xFF);
    }

    public static void drawShieldAlpha(GuiGraphicsExtractor gui, Shield shield, int x, int y, int w, int h, int alpha) {
        if (w <= 0 || h <= 0 || alpha <= 0) return;
        int color = tintAlpha(alpha);
        for (int off = 0; off < w; off += 16) {
            int chunk = Math.min(16, w - off);
            int srcW = chunk * 2;
            int dx = x + off;
            if (h <= 3) {
                blit(gui, dx, y, chunk, h, shield.u, shield.v, srcW, Math.min(24, h * 2), color);
            } else {
                int midH = h - 2;
                int midSrcH = Math.min(20, midH * 2);
                blit(gui, dx, y, chunk, 1, shield.u, shield.v, srcW, 2, color);
                blit(gui, dx, y + 1, chunk, midH, shield.u, shield.v + 2, srcW, midSrcH, color);
                blit(gui, dx, y + h - 1, chunk, 1, shield.u, shield.v + 22, srcW, 2, color);
            }
        }
    }

    /** 英雄头顶八角古铜/鎏金等级铭牌（推荐 16x13 ~ 18x13 GUI px）。 */
    public static void drawLevelBadge(GuiGraphicsExtractor gui, int x, int y, int w, int h,
                                      boolean gold, boolean faded) {
        drawLevelBadgeAlpha(gui, x, y, w, h, gold, faded ? 0x88 : 0xFF);
    }

    public static void drawLevelBadgeAlpha(GuiGraphicsExtractor gui, int x, int y, int w, int h,
                                           boolean gold, int alpha) {
        blit(gui, x, y, w, h, gold ? 268 : 224, 8, 36, 26, tintAlpha(alpha));
    }

    /** 无敌/保护状态鎏金鸢盾徽章（推荐 10x10 ~ 11x11 GUI px）。 */
    public static void drawImmuneShield(GuiGraphicsExtractor gui, int x, int y, int size, boolean faded) {
        drawImmuneShieldAlpha(gui, x, y, size, faded ? 0x88 : 0xFF);
    }

    public static void drawImmuneShieldAlpha(GuiGraphicsExtractor gui, int x, int y, int size, int alpha) {
        blit(gui, x, y, size, size, 312, 8, 22, 22, tintAlpha(alpha));
    }

    /** 首领血条左右星枢紫晶棱饰（推荐 15x17 GUI px）。 */
    public static void drawBossCapLeft(GuiGraphicsExtractor gui, int x, int y, int w, int h, boolean faded) {
        drawBossCapLeftAlpha(gui, x, y, w, h, faded ? 0x88 : 0xFF);
    }

    public static void drawBossCapLeftAlpha(GuiGraphicsExtractor gui, int x, int y, int w, int h, int alpha) {
        blit(gui, x, y, w, h, 224, 44, 30, 34, tintAlpha(alpha));
    }

    public static void drawBossCapRight(GuiGraphicsExtractor gui, int x, int y, int w, int h, boolean faded) {
        drawBossCapRightAlpha(gui, x, y, w, h, faded ? 0x88 : 0xFF);
    }

    public static void drawBossCapRightAlpha(GuiGraphicsExtractor gui, int x, int y, int w, int h, int alpha) {
        blit(gui, x, y, w, h, 262, 44, 30, 34, tintAlpha(alpha));
    }

    /** 顶部目标血条左右青铜白玉端饰（推荐 8x10 GUI px）。 */
    public static void drawTargetCapLeft(GuiGraphicsExtractor gui, int x, int y, int w, int h) {
        blit(gui, x, y, w, h, 112, 112, 16, 20, 0xFFFFFFFF);
    }

    public static void drawTargetCapRight(GuiGraphicsExtractor gui, int x, int y, int w, int h) {
        blit(gui, x, y, w, h, 136, 112, 16, 20, 0xFFFFFFFF);
    }

    private static void blit(GuiGraphicsExtractor gui, int x, int y, int w, int h,
                             int u, int v, int srcW, int srcH, int color) {
        gui.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y, u, v, w, h,
                srcW, srcH, TEX_W, TEX_H, color);
    }
}
