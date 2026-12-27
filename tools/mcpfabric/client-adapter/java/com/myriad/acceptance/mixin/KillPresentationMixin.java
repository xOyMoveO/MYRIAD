package com.myriad.acceptance.mixin;

import com.google.gson.JsonObject;
import com.myriad.acceptance.MyriadInputBridge;
import com.myriad.client.overlay.KillAnnouncementOverlay;
import com.myriad.network.payload.KillAnnouncementPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = KillAnnouncementOverlay.class, remap = false)
public abstract class KillPresentationMixin {
    @Inject(method = "onKill", at = @At("RETURN"))
    private static void myriad$accepted(KillAnnouncementPayload kill, CallbackInfo ci) {
        var detail = new JsonObject();
        detail.addProperty("round", kill.round().toString());
        detail.addProperty("killSequence", kill.sequence());
        detail.addProperty("firstBlood", kill.firstBlood());
        detail.addProperty("flags", kill.flags());
        detail.addProperty("multiKill", kill.multiKill());
        detail.addProperty("killerName", kill.killerName());
        detail.addProperty("victimName", kill.victimName());
        MyriadInputBridge.observePresentation("kill_accepted", detail);
    }

    @Inject(method = "interrupt", at = @At("RETURN"))
    private static void myriad$interrupted(CallbackInfo ci) {
        MyriadInputBridge.observePresentation("kill_interrupted", new JsonObject());
    }
}
