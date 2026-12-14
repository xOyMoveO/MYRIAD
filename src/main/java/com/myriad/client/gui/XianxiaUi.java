package com.myriad.client.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** 共用的东方玄幻界面底板与装饰，供角色信息与设施编辑界面复用。 */
public final class XianxiaUi {
    private static final Identifier PANEL_JADE = Identifier.fromNamespaceAndPath("myriad", "ui/panel_jade");
    private static final Identifier HEADER_ORNAMENT = Identifier.fromNamespaceAndPath("myriad", "ui/header_ornament");

    private XianxiaUi() {
    }

    public static void drawPanel(GuiGraphicsExtractor gui, int x, int y, int width, int height) {
        gui.fill(x - 2, y - 2, x + width + 2, y + height + 2, 0xE005090D);
        gui.fill(x - 1, y - 1, x + width + 1, y + height + 1, 0xC07F9A8B);
        gui.blitSprite(RenderPipelines.GUI_TEXTURED, PANEL_JADE, x, y, width, height);
        // 略微压暗底纹，保证小字号数值仍易于阅读。
        gui.fill(x, y, x + width, y + height, 0x74070D12);
        gui.fill(x + 2, y + 2, x + width - 2, y + 3, 0xA8A8D2B4);
        gui.fill(x + 2, y + height - 3, x + width - 2, y + height - 2, 0x8A325043);
        if (width >= 96 && height >= 30) {
            int ornamentWidth = Math.min(224, width - 24);
            gui.blitSprite(RenderPipelines.GUI_TEXTURED, HEADER_ORNAMENT,
                    x + (width - ornamentWidth) / 2, y + 2, ornamentWidth, 18);
        }
    }

    public static void drawSubPanel(GuiGraphicsExtractor gui, int x, int y, int width, int height) {
        gui.fill(x - 1, y - 1, x + width + 1, y + height + 1, 0xBB4A695E);
        gui.fill(x, y, x + width, y + height, 0xB20A1118);
        gui.fill(x + 1, y + 1, x + width - 1, y + 2, 0x7FA0BDA9);
    }
}
