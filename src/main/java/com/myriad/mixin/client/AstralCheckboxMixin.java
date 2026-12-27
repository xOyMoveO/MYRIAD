package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keep the original click, narration and multi-line warning label. */
@Mixin(Checkbox.class)
abstract class AstralCheckboxMixin {
    @WrapWithCondition(method="extractContents", at=@At(value="INVOKE",
            target="Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIIII)V"))
    private boolean myriad$check(GuiGraphicsExtractor g, RenderPipeline pipeline, Identifier sprite,
                                 int x, int y, int w, int h, int color) {
        if (!(Minecraft.getInstance().gui.screen() instanceof SafetyScreen)
                || !Astral.enabled() || !Option.UI_LOADING.on()) return true;
        var box = (Checkbox)(Object)this;
        AstralButton.toolFrame(g,x,y,w,h,box.active,box.isHovered(),false,box.isFocused());
        if (box.selected()) Astral.icon(g,"check",x+1,y+1,w-2);
        return false;
    }
}
