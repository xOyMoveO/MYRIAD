package com.myriad.client.audio;

import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

import java.util.Locale;

/** Personal, non-positional events. No custom registry or extra wire protocol is required. */
final class AudioOutput {
    enum Effect {
        HEARTBEAT(.28f), HOVER(.26f), CONFIRM(.72f), OPEN(.56f), CRYSTAL(.48f), MATCH(.48f), ENDING(.62f);

        final float gain;
        final SoundEvent event;

        Effect(float gain) {
            this.gain = gain;
            event = SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(
                    "myriad", "ui_astral_" + name().toLowerCase(Locale.ROOT)));
        }
    }

    private SoundInstance voice;
    private Option channel;
    private String language;
    private final SoundInstance[] effects = new SoundInstance[Effect.values().length];

    void effect(Effect effect) {
        var sounds = Minecraft.getInstance().getSoundManager();
        float gain = AudioPolicy.gain((effect == Effect.MATCH ? Option.INVITE_VOLUME : Option.UI_VOLUME).value()) * effect.gain;
        if (gain == 0 || sounds.getSoundEvent(effect.event.location()) == null) return;
        int channel = effect.ordinal();
        if (effects[channel] != null) sounds.stop(effects[channel]);
        effects[channel] = SimpleSoundInstance.forUI(effect.event, 1, gain);
        sounds.play(effects[channel]);
    }

    void say(AudioPolicy.Cue cue, SoundEvent sound) {
        stopVoice();
        channel = cue.hero() ? Option.HERO_VOLUME : cue.duel() ? Option.DUEL_VOLUME : Option.ANNOUNCER_VOLUME;
        float gain = AudioPolicy.gain(channel.value());
        if (gain == 0) return;
        var client = Minecraft.getInstance();
        var sounds = client.getSoundManager();
        if (sounds.getSoundEvent(sound.location()) == null) return;
        SettingsAudio.stop();
        language = client.getLanguageManager().getSelected();
        voice = SimpleSoundInstance.forUI(sound, 1, (cue.hero() ? .9f : .68f) * gain);
        sounds.play(voice);
    }

    boolean speaking() { return voice != null; }

    void tick() {
        if (voice != null && (!channel.on() || !language.equals(Minecraft.getInstance().getLanguageManager().getSelected())))
            stopVoice();
        if (!Option.INVITE_VOLUME.on()) stop(Effect.MATCH);
        if (!Option.UI_VOLUME.on()) for (var effect : Effect.values()) if (effect != Effect.MATCH) stop(effect);
    }

    void stop(Effect effect) {
        int index = effect.ordinal();
        if (effects[index] != null) {
            Minecraft.getInstance().getSoundManager().stop(effects[index]);
            effects[index] = null;
        }
    }

    void stopEffects() {
        for (int i = 0; i < effects.length; i++) {
            if (effects[i] != null) {
                Minecraft.getInstance().getSoundManager().stop(effects[i]);
                effects[i] = null;
            }
        }
    }

    void stopVoice() {
        if (voice != null) {
            Minecraft.getInstance().getSoundManager().stop(voice);
            voice = null;
        }
    }
}
