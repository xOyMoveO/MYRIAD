package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.myriad.client.hud.TermHints;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;

/** Keep native deferred tooltips anchored while Alt is held. The physical cursor still reads terms. */
@Mixin(Screen.class)
abstract class TermScreenMixin {
    @WrapMethod(method = "extractRenderStateWithTooltipAndSubtitles")
    private void myriad$readTerms(GuiGraphicsExtractor g, int x, int y, float partial, Operation<Void> original) {
        var screen = (Screen) (Object) this;
        if (!TermHints.begin(screen, g, x, y)) {
            original.call(g, x, y, partial);
            return;
        }
        try {
            original.call(g, TermHints.anchorX(), TermHints.anchorY(), partial);
        } finally {
            TermHints.end(g);
        }
    }
}
