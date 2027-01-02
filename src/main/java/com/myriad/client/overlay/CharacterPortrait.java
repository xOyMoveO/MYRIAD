package com.myriad.client.overlay;

import com.myriad.character.CharacterType;
import java.util.EnumMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Standalone portrait textures only. Missing files fall back until the next resource reload. */
public final class CharacterPortrait {
    private static final EnumMap<CharacterType, Identifier> textures = new EnumMap<>(CharacterType.class);

    private CharacterPortrait() {}

    public static void invalidate() { textures.clear(); }

    public static boolean draw(GuiGraphicsExtractor gui, CharacterType type, int x, int y, int size, float alpha) {
        if (type == null || size <= 0) return false;
        if (!textures.containsKey(type)) {
            var texture = Identifier.fromNamespaceAndPath("myriad", "textures/gui/portraits/" + type.getId() + ".png");
            textures.put(type, Minecraft.getInstance().getResourceManager().getResource(texture).isPresent() ? texture : null);
        }
        var texture = textures.get(type);
        if (texture == null) return false;
        int color = (Math.round(Math.clamp(alpha, 0, 1)*255) << 24) | 0xFFFFFF;
        gui.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0, 0, size, size, size, size, color);
        return true;
    }
}
