package com.myriad.client;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/** Resource resolution on the real client, independent of match triggers and subjective listening. */
final class CharacterVoiceChecks {
    private static final String PREFIX = "dialogue_en/";

    static void run(Minecraft client) {
        var manager = client.getSoundManager();
        var languages = client.getLanguageManager();
        var previous = languages.getSelected();
        var localized = manager.getAvailableSounds().stream()
                .filter(id -> id.getNamespace().equals("myriad") && id.getPath().startsWith(PREFIX)).toList();
        if (localized.size() != 86) throw new AssertionError("Voice pairs: " + localized.size());
        try {
            for (var language : List.of("zh_cn", "en_us", "en_gb", "zh_cn")) {
                languages.setSelected(language);
                for (var alternate : localized) {
                    var base = id(alternate.getPath().substring(PREFIX.length()));
                    var expected = language.startsWith("en_") ? alternate : base;
                    var instance = sound(base);
                    if (instance.getOrResolve(manager) != manager.getSoundEvent(expected)
                            || !instance.getIdentifier().equals(base) || instance.getSound() == null
                            || instance.getSound().getLocation().getPath().startsWith(PREFIX) != language.startsWith("en_")
                            || manager.getSoundEvent(expected).getWeight() == 0) {
                        throw new AssertionError(language + " " + base);
                    }
                }
                for (String effect : List.of("qinuo_chirp", "opera_bell", "jie_hit", "announcement_kill_single")) {
                    if (sound(id(effect)).getOrResolve(manager) != manager.getSoundEvent(id(effect)))
                        throw new AssertionError(effect);
                }
                System.out.println("[voice-check] " + language + " resolved=" + localized.size());
            }
            for (String language : List.of("zh_cn", "en_us")) {
                languages.setSelected(language);
                var sample = sound(id("voice_qingluo_lock"));
                var received = new AtomicInteger();
                SoundEventListener listener = (instance, event, distance) -> {
                    if (instance == sample) received.incrementAndGet();
                };
                manager.addListener(listener);
                try {
                    var result = manager.play(sample);
                    System.out.println("[voice-check] " + language + " " + result + " callbacks=" + received
                            + " file=" + sample.getSound().getLocation());
                    if (result == SoundEngine.PlayResult.NOT_STARTED || received.get() != 1)
                        throw new AssertionError("Sound engine did not accept " + language);
                } finally {
                    manager.stop(sample);
                    manager.removeListener(listener);
                }
            }
        } finally {
            languages.setSelected(previous);
        }
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("myriad", path);
    }

    private static SimpleSoundInstance sound(Identifier id) {
        return SimpleSoundInstance.forUI(SoundEvent.createVariableRangeEvent(id), 1, .1f);
    }
}
