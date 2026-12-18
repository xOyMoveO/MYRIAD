package com.myriad.acceptance.mixin;

import com.mojang.blaze3d.platform.Window;
import org.lwjgl.sdl.SDLVideo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Hide before creation, keeping the GPU surface available to the screenshot bridge. */
@Mixin(Window.class)
public abstract class BackgroundWindowMixin {
    @Shadow private boolean fullscreenRequested;

    @ModifyArg(method = "createWindow", index = 3, at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/device/GpuBackend;createWindow(Ljava/lang/String;IIJ)J"))
    private long myriad$backgroundFlags(long flags) {
        if (!Boolean.getBoolean("myriad.background")) return flags;
        fullscreenRequested = false;
        return (flags | SDLVideo.SDL_WINDOW_HIDDEN | SDLVideo.SDL_WINDOW_NOT_FOCUSABLE)
                & ~SDLVideo.SDL_WINDOW_ALWAYS_ON_TOP;
    }
}
