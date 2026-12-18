package com.myriad.acceptance.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep MouseHandler's logical game/GUI transitions, but never warp the desktop pointer. */
@Mixin(InputConstants.class)
public abstract class FreeCursorMixin {
    @Inject(method = {"grabMouse", "releaseMouse"}, at = @At("HEAD"), cancellable = true, require = 2)
    private static void myriad$keepDesktopCursor(CallbackInfo ci) {
        if (Boolean.getBoolean("myriad.freeCursor")) ci.cancel();
    }
}
