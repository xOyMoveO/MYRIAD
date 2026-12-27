package com.myriad.acceptance.mixin;

import com.google.gson.JsonObject;
import com.myriad.acceptance.MyriadInputBridge;
import com.myriad.client.hud.HudOverlay;
import com.myriad.network.NetworkSetup.HurtFeedbackPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Local decoded receipt and projected HUD only. Never look up a source, server or another player. */
@Mixin(value = HudOverlay.class, remap = false)
public abstract class HurtPresentationMixin {
    @Inject(method = "showHurtFeedback", at = @At("RETURN"))
    private static void myriad$observeHurt(HurtFeedbackPayload payload, CallbackInfo ci) {
        var detail = new JsonObject();
        detail.addProperty("healthDamage", payload.healthDamage());
        detail.addProperty("maxHealth", payload.maxHealth());
        detail.addProperty("playSound", payload.playSound());
        detail.addProperty("flags", payload.direction().flags(payload.playSound()));
        detail.addProperty("direction", payload.direction().octant().name());
        detail.addProperty("source", payload.direction().source().name());
        detail.addProperty("weight", payload.direction().weight().name());
        detail.add("arcs", MyriadInputBridge.hurtArcs());
        MyriadInputBridge.observePresentation("hurt_feedback", detail);
    }
}
