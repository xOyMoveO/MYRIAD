package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.multiplayer.SafetyScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FittingMultiLineTextWidget.class)
abstract class AstralMessageMixin {
    @Inject(method="extractBackground", at=@At("HEAD"), cancellable=true)
    private void myriad$message(GuiGraphicsExtractor g, CallbackInfo ci) {
        var page = Minecraft.getInstance().gui.screen();
        if (!(page instanceof SafetyScreen || page instanceof DisconnectedScreen)
                || !Astral.enabled() || !Option.UI_LOADING.on()) return;
        var message = (FittingMultiLineTextWidget)(Object)this;
        Astral.panel(g,message.getX(),message.getY(),message.getWidth(),message.getHeight());
        if (message.isFocused()) g.outline(message.getX(),message.getY(),message.getWidth(),message.getHeight(),Astral.accent());
        ci.cancel();
    }
}
