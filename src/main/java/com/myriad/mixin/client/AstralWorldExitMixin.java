package com.myriad.mixin.client;

import com.myriad.client.gui.astral.WorldCovers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class AstralWorldExitMixin {
    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V", at = @At("HEAD"))
    private void myriad$saveCover(Screen screen, boolean transferring, boolean close, CallbackInfo ci) {
        WorldCovers.onExit((Minecraft)(Object)this);
    }
}
