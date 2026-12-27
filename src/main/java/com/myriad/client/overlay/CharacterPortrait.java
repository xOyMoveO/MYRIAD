package com.myriad.client.overlay;

import com.myriad.character.CharacterType;
import java.util.EnumMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Atlas sprite identifiers only. Missing sprites fall back until the next resource reload. */
public final class CharacterPortrait {
    private static final EnumMap<CharacterType, Identifier> sprites = new EnumMap<>(CharacterType.class);

    private CharacterPortrait() {}

    public static void invalidate() { sprites.clear(); }

    public static boolean draw(GuiGraphicsExtractor gui, CharacterType type, int x, int y, int size, float alpha) {
        if (type == null || size <= 0) return false;
        if (!sprites.containsKey(type)) {
            var sprite = Identifier.fromNamespaceAndPath("myriad", "portraits/" + type.getId());
            var texture = sprite.withPath("textures/gui/sprites/" + sprite.getPath() + ".png");
            sprites.put(type, Minecraft.getInstance().getResourceManager().getResource(texture).isPresent() ? sprite : null);
        }
        var sprite = sprites.get(type);
        if (sprite == null) return false;
        int color = (Math.round(Math.clamp(alpha, 0, 1)*255) << 24) | 0xFFFFFF;
        gui.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, size, size, color);
        return true;
    }
}
