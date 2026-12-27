package com.myriad.mixin.client;

import com.myriad.client.gui.astral.WorldBrowser;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.world.level.storage.LevelSummary;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keep native entry actions. Only our browser owns its loading, empty and error views. */
@Mixin(WorldSelectionList.class)
abstract class AstralWorldListMixin {
    @Inject(method = "loadLevels", at = @At("HEAD"), cancellable = true)
    private void myriad$load(CallbackInfoReturnable<CompletableFuture<List<LevelSummary>>> cir) {
        if (((WorldSelectionList)(Object)this).getScreen() instanceof WorldBrowser browser) {
            cir.setReturnValue(browser.scan());
        }
    }

    @Inject(method = "handleNewLevels", at = @At("HEAD"), cancellable = true)
    private void myriad$cards(List<LevelSummary> levels, CallbackInfo ci) {
        if (((WorldSelectionList)(Object)this).getScreen() instanceof WorldBrowser) ci.cancel();
    }
}
