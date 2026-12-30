package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.myriad.client.hud.TermHints;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(GuiGraphicsExtractor.class)
abstract class TermLineMixin {
    @WrapMethod(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V")
    private void myriad$terms(Font font, FormattedCharSequence line, int x, int y, int color, boolean shadow,
                               Operation<Void> original) {
        var g = (GuiGraphicsExtractor) (Object) this;
        original.call(font, TermHints.mark(g, font, line, x, y, color), x, y, color, shadow);
    }
}
