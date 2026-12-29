package com.myriad.mixin.client;

import com.myriad.client.render.AiHeroSkins;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractClientPlayer.class)
abstract class AiHeroSkinMixin {
    // The dispatcher selects an arm model before AvatarRenderer extracts the render state.
    @Inject(method = "getSkin", at = @At("HEAD"), cancellable = true)
    private void myriad$aiSkin(CallbackInfoReturnable<PlayerSkin> result) {
        if ((Object) this instanceof RemotePlayer actor) {
            PlayerSkin skin = AiHeroSkins.resolve(actor);
            if (skin != null) result.setReturnValue(skin);
        }
    }
}
