package com.myriad.client.audio;

import com.myriad.client.ClientAssertions;
import com.myriad.client.audio.PanelAudio.Cue;
import com.myriad.client.audio.PanelAudio.Scene;
import java.util.ArrayList;
import java.util.HashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;

/** Resolve installed events, then exercise the real UI channel with a recording sink, without playing audio. */
public final class PanelAudioChecks {
    private PanelAudioChecks() {}

    public static void verify(ClientAssertions a) {
        var sounds = Minecraft.getInstance().getSoundManager();
        var assets = new HashSet<Identifier>();
        for (Scene scene : Scene.values()) {
            var id = scene.track.soundEvent().location();
            var event = sounds.getSoundEvent(id);
            a.assertTrue(event != null && event.getWeight() > 0 && assets.add(id), "Distinct panel music " + id);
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
            var event = sounds.getSoundEvent(id);
            a.assertTrue(event != null && event.getWeight() > 0 && assets.add(id), "Distinct interaction " + id);
            player.play(cue, null, 1000L * cue.ordinal(), .5f, null);
            var sound = started.getLast();
            sound.getOrResolve(sounds);
            a.assertTrue(sound.getIdentifier().equals(id) && sound.getSource() == SoundSource.UI
                    && sound.getVolume() > 0 && sound.getVolume() <= .5f && !sound.isLooping(),
                    "UI category, attenuated one-shot " + cue);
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
}
