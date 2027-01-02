package com.myriad.client.hud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

final class CombatHudSkin {
    static final String PATH = "textures/gui/combat_hud.png";
    static final String MEDALLION_PATH = "textures/gui/combat_hud_medallion.png";
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath("myriad", PATH);
    private static final Identifier MEDALLION_TEXTURE = Identifier.fromNamespaceAndPath("myriad", MEDALLION_PATH);
    private static final int TEXTURE_WIDTH = 768;
    private static final int TEXTURE_HEIGHT = 320;
    private static final int MEDALLION_SIZE = 128;
    static final Slice PANEL = new Slice(16, 16, 128, 64);
    static final Slice LOW_HEALTH = new Slice(160, 16, 128, 64);
    static final Slice TEAM_PANEL = new Slice(304, 16, 96, 48);
    static final Slice TEAM_LOW_HP = new Slice(416, 16, 96, 48);
    static final Slice TEAM_SPECTATE = new Slice(528, 16, 96, 48);
    static final Slice TEAM_DEAD = new Slice(640, 16, 96, 48);
    static final Slice PORTRAIT = new Slice(16, 96, 32, 32);
    static final Slice SKILL = new Slice(64, 96, 32, 32);
    static final Slice ULTIMATE = new Slice(112, 96, 32, 32);
    static final Slice READY = new Slice(160, 96, 32, 32);
    static final Slice LEVEL_PLATE = new Slice(208, 96, 68, 22);
    static final Slice HEALTH = new Slice(16, 160, 16, 16);
    static final Slice MANA = new Slice(16, 192, 16, 12);
    static final Slice XP = new Slice(16, 224, 16, 8);
    static final Slice ATTACK = new Slice(16, 248, 16, 8);
    static final Slice SHIELD = new Slice(64, 160, 16, 16);
    static final Slice LOCK = new Slice(16, 288, 16, 16);
    static final Slice NO_MANA = new Slice(48, 288, 16, 16);
    static final Slice CHARGE = new Slice(80, 288, 16, 16);
    static final Slice RECAST = new Slice(112, 288, 16, 16);
    static final Slice CONTROL = new Slice(144, 288, 16, 16);
    static final Slice GOLD = new Slice(176, 288, 16, 16);

    record Slice(int u, int v, int width, int height) {
        void draw(GuiGraphicsExtractor gui, int x, int y, int w, int h) {
            blit(gui, x, y, w, h, u, v, width, height);
        }

        /** 战斗主面板 9-slice（16 源像素角件 → 8 GUI 像素，保留古铜包角与铆钉不变形）。 */
        void frame(GuiGraphicsExtractor gui, int w, int h) {
            drawSlices(gui, 0, 0, w, h, 16, 16, 8, 8);
        }

        /** 队伍卡片 9-slice（8 源像素角件 → 4 GUI 像素）。 */
        void teamFrame(GuiGraphicsExtractor gui, int x, int y, int w, int h) {
            drawSlices(gui, x, y, w, h, 8, 8, 4, 4);
        }

        /** 头像框/技能框/大招框/就绪描边 9-slice，在 20/24/26/34 GUI px 下均保持一致边厚。 */
        void frame9(GuiGraphicsExtractor gui, int x, int y, int w, int h) {
            int dst = Math.min(4, Math.min(w / 2, h / 2));
            drawSlices(gui, x, y, w, h, dst * 2, dst * 2, dst, dst);
        }

        void track(GuiGraphicsExtractor gui, int x, int y, int w, int h) {
            drawSlices(gui, x, y, w, h, 4, 0, 2, 0);
        }

        private void drawSlices(GuiGraphicsExtractor gui, int x, int y, int w, int h,
                                int srcX, int srcY, int destX, int destY) {
            for (int row = 0; row < 3; row++) {
                int dstH = row == 1 ? h - destY * 2 : destY;
                if (dstH <= 0) continue;
                int partY = row == 0 ? 0 : row == 1 ? destY : h - destY;
                int sourceY = row == 0 ? 0 : row == 1 ? srcY : height - srcY;
                int sourceHeight = row == 1 ? height - srcY * 2 : srcY;
                if (destX > 0) {
                    blit(gui, x, y + partY, destX, dstH, u, v + sourceY, srcX, sourceHeight);
                }
                int midW = w - 2 * destX;
                if (midW > 0) {
                    blit(gui, x + destX, y + partY, midW, dstH,
                            u + srcX, v + sourceY, width - 2 * srcX, sourceHeight);
                }
                if (destX > 0) {
                    blit(gui, x + w - destX, y + partY, destX, dstH,
                            u + width - srcX, v + sourceY, srcX, sourceHeight);
                }
            }
        }

        void shield(GuiGraphicsExtractor gui, int x, int y, int w, int h) {
            for (int offset = 0; offset < w; offset += 8) {
                int pixels = Math.min(8, w - offset);
                blit(gui, x + offset, y, pixels, h, u, v, pixels * 2, height);
            }
        }
    }

    static void drawMedallion(GuiGraphicsExtractor gui, int x, int y, int size) {
        gui.blit(RenderPipelines.GUI_TEXTURED, MEDALLION_TEXTURE, x, y, 0, 0, size, size,
                MEDALLION_SIZE, MEDALLION_SIZE, MEDALLION_SIZE, MEDALLION_SIZE, 0xFFFFFFFF);
    }

    private static void blit(GuiGraphicsExtractor gui, int x, int y, int w, int h,
                             int u, int v, int srcW, int srcH) {
        gui.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y, u, v, w, h,
                srcW, srcH, TEXTURE_WIDTH, TEXTURE_HEIGHT, 0xFFFFFFFF);
    }

    private CombatHudSkin() {}
}
