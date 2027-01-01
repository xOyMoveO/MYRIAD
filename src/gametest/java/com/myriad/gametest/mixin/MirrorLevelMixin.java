package com.myriad.gametest.mixin;

import com.myriad.player.LevelSystem;
import com.myriad.game.match.AiMirrorFixture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelSystem.class)
public abstract class MirrorLevelMixin {
    @Inject(method = "maxLevel(Lcom/myriad/player/PlayerData;)I", at = @At("HEAD"), cancellable = true)
    private static void myriadTest$cap(com.myriad.player.PlayerData data, CallbackInfoReturnable<Integer> cir) {
        if (AiMirrorFixture.fixed(data)) cir.setReturnValue(AiMirrorFixture.LEVEL);
    }
}
