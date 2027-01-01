package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.client.audio.SettingsAudio;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Keep the original instance and event ID for stopping, attenuation and server packets. */
@Mixin(AbstractSoundInstance.class)
abstract class CharacterVoiceMixin {
    @Shadow public abstract Identifier getIdentifier();

    @com.llamalad7.mixinextras.injector.ModifyReturnValue(method = "getVolume", at = @At("RETURN"))
    private float myriad$localTimeVolume(float volume) {
        return volume * com.myriad.client.state.ShuoAmbience.actionGain((AbstractSoundInstance)(Object)this);
    }

    @ModifyExpressionValue(method = "getOrResolve", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/sounds/SoundManager;getSoundEvent(Lnet/minecraft/resources/Identifier;)Lnet/minecraft/client/sounds/WeighedSoundEvents;"))
    private WeighedSoundEvents myriad$localizedVoice(WeighedSoundEvents original, SoundManager manager) {
        Identifier id = getIdentifier();
        if (original == null || !"myriad".equals(id.getNamespace())) return original;
        String path = id.getPath();
        if (!(path.startsWith("voice_") || path.startsWith("opera_") || path.startsWith("jie_")
                || path.startsWith("qinuo_") || path.startsWith("rivet_callout_"))) return original;
        if (!SettingsAudio.englishVoice(this)) return original;
        // Only spoken lines have an alternate entry. Empty resource pack overrides fall back too.
        var english = manager.getSoundEvent(Identifier.fromNamespaceAndPath("myriad", "dialogue_en/" + path));
        return english != null && english.getWeight() > 0 ? english : original;
    }
}
