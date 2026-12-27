package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.ScreenDecorations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Replace only the border draw. Native padding, IME, click mapping and selection remain intact. */
@Mixin(EditBox.class)
abstract class AstralEditBoxMixin {
    @ModifyExpressionValue(method="extractWidgetRenderState", at=@At(value="INVOKE",
            target="Lnet/minecraft/client/gui/components/EditBox;isBordered()Z"))
    private boolean myriad$field(boolean bordered, GuiGraphicsExtractor g, int mx, int my, float delta) {
        if (!bordered || !ScreenDecorations.themedFields(Minecraft.getInstance().gui.screen())) return bordered;
        var field = (EditBox)(Object)this;
        int x=field.getX(), y=field.getY(), w=field.getWidth(), h=field.getHeight();
        g.fillGradient(x,y,x+w,y+h,0xf3071226,0xf019324c);
        g.outline(x,y,w,h,field.isFocused()?Astral.accent():field.isHovered()?Astral.GOLD:0xff96815f);
        return false;
    }
}
