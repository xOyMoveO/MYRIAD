package com.myriad.acceptance.mixin;

import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suppress the offline local-server chat-signing toast during acceptance sessions. */
@Mixin(ToastManager.class)
public abstract class UnsecureServerToastMixin {
    @Inject(method = "addToast", at = @At("HEAD"), cancellable = true)
    private void myriad$skipUnsecureServerWarning(Toast toast, CallbackInfo ci) {
        if (Boolean.getBoolean("myriad.acceptance")
                && toast instanceof SystemToast systemToast
                && systemToast.getToken() == SystemToast.SystemToastId.UNSECURE_SERVER_WARNING) {
            ci.cancel();
        }
    }
}
