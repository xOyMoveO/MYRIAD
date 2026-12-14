package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.myriad.client.state.ShuoAmbience;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SoundEngine.class)
public abstract class ShuoAmbienceMixin {
    @ModifyReturnValue(method="calculateVolume(FLnet/minecraft/sounds/SoundSource;)F",at=@At("RETURN"))
    private float myriad$ambient(float result,float raw,SoundSource category) {
        return result*ShuoAmbience.gain(category);
    }
}
