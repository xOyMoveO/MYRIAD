package com.myriad.mixin.client;

import com.myriad.client.state.JieHearing;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundManager.class)
abstract class JieSoundMixin {
    @Inject(method="play", at=@At("HEAD"))
    private void myriad$hear(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        JieHearing.heard(sound);
    }
}
