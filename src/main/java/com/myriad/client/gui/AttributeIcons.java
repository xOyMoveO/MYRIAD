package com.myriad.client.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import com.myriad.client.hud.SkillIcon;

/** 属性面板共用的 16×16 属性图标绘制工具。 */
public final class AttributeIcons {
    private AttributeIcons() {}

    public static void draw(GuiGraphicsExtractor gui, int x, int y, String iconId) {
        if (SkillIcon.hasResource("textures/gui/sprites/attributes/" + iconId + ".png")) {
            gui.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED,
                    Identifier.fromNamespaceAndPath("myriad", "attributes/" + iconId),
                    x, y, 16, 16);
        }
    }
}
