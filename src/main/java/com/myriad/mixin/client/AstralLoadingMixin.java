package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.Opening;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LoadingOverlay.class)
abstract class AstralLoadingMixin {
    @Shadow private float currentProgress;
    @Shadow private long fadeOutStart;

    @Inject(method="extractRenderState",at=@At("TAIL"))
    private void myriad$progress(GuiGraphicsExtractor g,int mx,int my,float delta,CallbackInfo ci) {
        if (fadeOutStart<0 && Astral.title() && Option.UI_LOADING.on()) {
            g.nextStratum();
            Opening.loading(g,currentProgress);
        }
    }
}
