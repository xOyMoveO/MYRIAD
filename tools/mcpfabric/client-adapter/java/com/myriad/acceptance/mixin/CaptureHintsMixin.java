package com.myriad.acceptance.mixin;

import com.myriad.client.overlay.KeyHintOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep actual key bindings and the combat HUD intact during automated captures. */
@Mixin(KeyHintOverlay.class)
public abstract class CaptureHintsMixin {
    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void myriad$hideHelp(CallbackInfo ci) {
        if (Boolean.getBoolean("myriad.acceptance") && !Boolean.getBoolean("myriad.showHints")) ci.cancel();
    }
}
