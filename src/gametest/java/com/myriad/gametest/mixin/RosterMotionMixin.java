package com.myriad.gametest.mixin;

import com.myriad.client.RosterMotionCapture;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read the completed model after the weapon poses, including the vanilla walking cycle. */
@Mixin(PlayerModel.class)
abstract class RosterMotionMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("RETURN"))
    private void myriadTest$measure(AvatarRenderState state, CallbackInfo ci) {
        if (RosterMotionCapture.ENABLED) RosterMotionCapture.measure(state, (PlayerModel)(Object)this);
    }
}
