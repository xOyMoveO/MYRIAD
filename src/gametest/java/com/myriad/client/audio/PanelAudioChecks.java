package com.myriad.client.audio;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.client.ClientAssertions;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.SettingsCatalog;
import com.myriad.client.audio.PanelAudio.Cue;
import com.myriad.client.audio.PanelAudio.Scene;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;

/** The first CLIENT_STARTED callback can precede SoundManager.apply. Never play through a test machine's speakers. */
public final class PanelAudioChecks {
    private PanelAudioChecks() {}

    public static void verify(ClientAssertions a) {
        var resources = Minecraft.getInstance().getResourceManager();
        JsonObject definitions;
        try (var reader = resources.getResourceOrThrow(Identifier.parse("myriad:sounds.json")).openAsReader()) {
            definitions = JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException ex) {
            throw new AssertionError("Reading interface audio definitions", ex);
        }
        a.assertTrue(SettingsAudio.CHANNELS.size() == 11 && new HashSet<>(SettingsAudio.CHANNELS).size() == 11
                && SettingsAudio.CHANNELS.contains(Option.DUEL_VOLUME),
                "Eleven independent MYRIAD mix controls");
        for (var key : SettingsAudio.CHANNELS) {
            var id = SettingsAudio.event(key, "tianxing").location();
            a.assertTrue(SettingsCatalog.get(key.name()).group() == SettingsCatalog.Group.SOUND
                    && key.min == 0 && key.max == 100, "Audition has an adjustable slider " + key);
            a.assertTrue(!"myriad".equals(id.getNamespace()) || definitions.has(id.getPath()),
                    "Audition uses an existing event " + id);
        }
        for (var cue : java.util.List.of("intro", "fight", "warning", "last", "won", "lost",
                "decider", "replay", "victory", "defeat", "draw", "round_over", "over")) {
            for (var language : java.util.List.of("zh", "en")) {
                var event = Identifier.parse("myriad:duel_" + language + "_" + cue);
                checkFiles(a, definitions, event, false);
                a.assertTrue(definitions.getAsJsonObject(event.getPath()).get("subtitle").getAsString()
                        .equals("myriad.duel.voice." + cue), "Duel caption follows the original event " + event);
            }
        }
        for (var cue : java.util.List.of("cheer", "ring", "stands"))
            checkFiles(a, definitions, Identifier.parse("myriad:duel_" + cue), false);
        a.assertTrue(SettingsAudio.source(Option.LOBBY_BGM) == SoundSource.RECORDS
                && SettingsAudio.source(Option.MATCH_BGM) == SoundSource.RECORDS
                && SettingsAudio.source(Option.SELF_VOLUME) == SoundSource.PLAYERS
                && SettingsAudio.source(Option.HERO_VOLUME) == SoundSource.UI, "Auditions keep game category mute");
        a.assertTrue(SettingsAudio.skillChannel(true, 0, 0) == Option.SELF_VOLUME
                && SettingsAudio.skillChannel(false, 1, 1) == Option.ALLY_VOLUME
                && SettingsAudio.skillChannel(false, 1, 2) == Option.ENEMY_VOLUME
                && SettingsAudio.skillChannel(false, 0, 2) == null
                && SettingsAudio.skillChannel(false, 1, 0) == null, "Unknown skill senders keep the server mix");
        a.assertTrue(PanelAudio.volume(Cue.MATCH) == Option.INVITE_VOLUME
                && PanelAudio.volume(Cue.PARTY_INVITE) == Option.INVITE_VOLUME
                && PanelAudio.volume(Cue.AI_INVITE) == Option.INVITE_VOLUME
                && PanelAudio.volume(Cue.CLICK) == Option.UI_VOLUME, "Invitations and clicks use separate gains");
        var assets = new HashSet<Identifier>();
        for (Scene scene : Scene.values()) {
            var id = scene.track.soundEvent().location();
            a.assertTrue(assets.add(id), "Distinct panel music " + id);
            checkFiles(a, definitions, id, true);
            a.assertTrue(!scene.start(scene, scene.track), "No restart on adjacent pages " + scene);
            a.assertTrue(scene.start(null, null) == (scene != Scene.LOBBY), "Respect lobby playlist " + scene);
            boolean continuous = scene == Scene.ARCHIVE || scene == Scene.AI || scene == Scene.TRAINING;
            a.assertTrue(scene.start(scene, null) == continuous, "Only resume ambience after unmute/reload " + scene);
        }
        a.assertTrue(assets.size() == 9, "Nine music scenes");

        var started = new ArrayList<SoundInstance>();
        var stopped = new ArrayList<SoundInstance>();
        var player = new PanelAudio.Channel(started::add, stopped::add);
        for (Cue cue : Cue.values()) {
            var id = cue.event.location();
            a.assertTrue(assets.add(id), "Distinct interaction " + id);
            checkFiles(a, definitions, id, false);
            player.play(cue, null, 1000L * cue.ordinal(), .5f, null);
            var sound = started.getLast();
            a.assertTrue(sound.getIdentifier().equals(id) && sound.getSource() == SoundSource.UI && !sound.isLooping(),
                    "UI category and one-shot " + cue);
        }
        player.reset();
        a.assertTrue(started.size() == 15 && stopped.equals(started), "All fifteen effects released in order");
        started.clear();
        stopped.clear();

        for (int ms = 0; ms < 280; ms++) player.play(Cue.HOVER, null, ms, 1, null);
        a.assertTrue(started.size() == 2 && stopped.size() == 1, "A mouse sweep never accumulates hover sounds");
        player.play(Cue.CLICK, null, 280, 1, null);
        player.play(Cue.CONFIRM, "confirm:1", 281, 1, null);
        player.play(Cue.ERROR, "reject:2", 281, 1, null);
        player.play(Cue.CONFIRM, "confirm:3", 282, 1, null);
        a.assertTrue(started.size() == 5 && stopped.size() == 4
                && stopped.getLast().getIdentifier().equals(Cue.CONFIRM.event.location())
                && started.getLast().getIdentifier().equals(Cue.ERROR.event.location()),
                "Rejection cuts confirmation, including same-frame input");
        player.play(Cue.AI_INVITE, "ai:35", 500, 1, null);
        player.play(Cue.AI_INVITE, "ai:35", 1000, 1, null);
        player.play(Cue.PARTY_INVITE, "party:35", 1100, 0, null);
        player.play(Cue.PARTY_INVITE, "party:35", 2000, 1, null);
        player.play(Cue.CONFIRM, "confirm:3", 2050, 1, null);
        a.assertTrue(started.size() == 6, "Repeated, muted and preempted events stay consumed");
        player.update(null, false);
        a.assertTrue(started.equals(stopped), "Mute or reload releases the only active slot");

        Object owner = new Object();
        player.preview(Cue.TAB, owner, 1);
        player.preview(Cue.BACK, owner, 1);
        player.play(Cue.HOVER, null, 2400, 1, owner);
        player.update(owner, true);
        a.assertTrue(started.size() == 8 && stopped.size() == 7, "Preview replaces the preceding sample and blocks hover");
        player.update(new Object(), true);
        a.assertTrue(started.equals(stopped), "Leaving a preview page stops its sample");
        player.preview(Cue.HERO, owner, 1);
        player.preview(Cue.MATCH, owner, 0);
        a.assertTrue(started.size() == 9 && started.equals(stopped), "Muted preview stops the old sample");
        player.reset();
        player.play(Cue.AI_INVITE, "ai:35", 0, 1, null);
        a.assertTrue(started.size() == 10, "A new connection has an independent event history");
        player.play(Cue.HONOR, "honor:1", 900, 1, owner);
        player.skip();
        player.play(Cue.HONOR, "honor:1", 1600, 1, owner);
        a.assertTrue(started.size() == 11 && stopped.equals(started), "Skipped presentations stay skipped");
        player.reset();
    }

    private static void checkFiles(ClientAssertions a, JsonObject definitions, Identifier id, boolean streamed) {
        var entries = definitions.getAsJsonObject(id.getPath()).getAsJsonArray("sounds");
        a.assertTrue(entries.size() > 0, "Non-empty panel event " + id);
        for (var entry : entries) {
            var object = entry.isJsonObject() ? entry.getAsJsonObject() : null;
            var ref = Identifier.parse(object == null ? entry.getAsString() : object.get("name").getAsString());
            var path = Identifier.fromNamespaceAndPath(ref.getNamespace(), "sounds/" + ref.getPath() + ".ogg");
            a.assertTrue(Minecraft.getInstance().getResourceManager().getResource(path).isPresent(), "Panel OGG " + path);
            a.assertTrue(streamed == (object != null && object.has("stream") && object.get("stream").getAsBoolean()),
                    "Panel streaming mode " + id);
        }
    }

    /** Invoke after the client's resource reload has completed, including sound event resolution. */
    public static void verifyLoaded(ClientAssertions a) {
        var sounds = Minecraft.getInstance().getSoundManager();
        for (Scene scene : Scene.values()) {
            var id = scene.track.soundEvent().location();
            var event = sounds.getSoundEvent(id);
            a.assertTrue(event != null && event.getWeight() > 0, "Loaded panel music " + id);
        }
        var player = new PanelAudio.Channel(sound -> {
            var event = sound.getOrResolve(sounds);
            a.assertTrue(event != null && event.getWeight() > 0, "Loaded interaction " + sound.getIdentifier());
            a.assertTrue(sound.getVolume() > 0 && sound.getVolume() <= .5f, "Gain for " + sound.getIdentifier());
        }, ignored -> {});
        for (Cue cue : Cue.values()) player.play(cue, null, 1000L * cue.ordinal(), .5f, null);
        player.reset();
    }
}
