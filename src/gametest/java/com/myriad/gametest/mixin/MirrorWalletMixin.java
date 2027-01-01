package com.myriad.gametest.mixin;

import com.myriad.player.PlayerData;
import com.myriad.game.match.AiMirrorFixture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerData.class)
public abstract class MirrorWalletMixin {
    @Inject(method = "getGold", at = @At("HEAD"), cancellable = true)
    private void myriadTest$bank(CallbackInfoReturnable<Integer> cir) {
        if (AiMirrorFixture.fixed((PlayerData)(Object)this)) cir.setReturnValue(0);
    }
}
