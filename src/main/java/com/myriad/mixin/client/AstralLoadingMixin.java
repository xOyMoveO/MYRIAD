package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.Opening;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LoadingOverlay.class)
abstract class AstralLoadingMixin {
    @Inject(method = "registerTextures", at = @At("TAIL"))
    private static void myriad$preload(net.minecraft.client.renderer.texture.TextureManager manager, CallbackInfo ci) {
        Opening.registerTextures(manager);
    }

    @Shadow private long fadeOutStart;
    @Unique private Opening.Loading myriad$loading;
    @Unique private float myriad$actual = Float.NaN;
    @Unique private boolean myriad$revealing;

    // Observe the same sample as vanilla, before its interpolation and clamping.
    @ModifyExpressionValue(method="extractRenderState", at=@At(value="INVOKE",
            target="Lnet/minecraft/server/packs/resources/ReloadInstance;getActualProgress()F"))
    private float myriad$sample(float value) {
        myriad$actual = value;
        return value;
    }

    // In 26.3 the first fill follows the underlying screen's extraction during fade-out. Let it
    // take over without a flash of the vanilla background. Never cancel tick, onFinish or setOverlay.
    @ModifyArg(method="extractRenderState", at=@At(value="INVOKE", ordinal=0,
            target="Lnet/minecraft/client/gui/GuiGraphicsExtractor;fill(IIIII)V"), index=4)
    private int myriad$reveal(int color) {
        myriad$revealing = myriad$loading != null && fadeOutStart >= 0 && Astral.title() && Option.UI_LOADING.on();
        if (!myriad$revealing) return color;
        return myriad$loading.showingIntro() ? 0 : (color & 0xff000000) | (Astral.INK & 0xffffff);
    }

    @ModifyExpressionValue(method="extractRenderState", at=@At(value="INVOKE",
            target="Lnet/minecraft/util/ARGB;white(F)I"))
    private int myriad$brandTint(int color) {
        return myriad$revealing ? 0 : color;
    }

    @Inject(method="extractRenderState", at=@At("TAIL"))
    private void myriad$progress(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        if (myriad$revealing || !Astral.title() || !Option.UI_LOADING.on()) return;
        if (myriad$loading == null) {
            if (fadeOutStart >= 0) return;
            myriad$loading = new Opening.Loading();
        }
        myriad$loading.draw(g, myriad$actual, fadeOutStart >= 0);
    }
}
