package com.myriad.client.audio;

import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.registry.ModSounds;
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
    private boolean hero;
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

    void say(AudioPolicy.Cue cue, String event) {
        stopVoice();
        hero = cue.hero();
        float gain = voiceGain();
        if (gain == 0) return;
        var sounds = Minecraft.getInstance().getSoundManager();
        var id = Identifier.fromNamespaceAndPath("myriad", "voice_" + event);
        // Legacy calls remain usable when an optional translated voice is unavailable.
        SoundEvent sound = sounds.getSoundEvent(id) != null ? SoundEvent.createVariableRangeEvent(id)
                : switch (cue) {
                    case FIRST, KILL -> ModSounds.KILL_SINGLE.get();
                    case DOUBLE -> ModSounds.KILL_DOUBLE.get();
                    case TRIPLE -> ModSounds.KILL_TRIPLE.get();
                    case QUADRA -> ModSounds.KILL_QUADRA.get();
                    case PENTA -> ModSounds.KILL_PENTA.get();
                    default -> null;
                };
        if (sound == null || sounds.getSoundEvent(sound.location()) == null) return;
        voice = SimpleSoundInstance.forUI(sound, 1, .9f * gain);
        sounds.play(voice);
    }

    private float voiceGain() {
        return AudioPolicy.gain((hero ? Option.HERO_VOLUME : Option.ANNOUNCER_VOLUME).value());
    }

    void tick() {
        if (voice != null && voiceGain() == 0) stopVoice();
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
