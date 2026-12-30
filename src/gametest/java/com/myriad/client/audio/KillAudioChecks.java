package com.myriad.client.audio;

import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.KillFeed;
import com.myriad.network.payload.KillAnnouncementPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

/** Exercise the feed, voice policy and actual sound manager with a deterministic event clock. */
public final class KillAudioChecks {
    private KillAudioChecks() {}

    public static void run(Minecraft client) {
        var round = UUID.randomUUID();
        var viewer = UUID.randomUUID();
        var feed = new KillFeed();
        var policy = new AudioPolicy();
        var output = new AudioOutput();
        var manager = client.getSoundManager();
        var played = new ArrayList<String>();
        int gain = Option.ANNOUNCER_VOLUME.value();
        SoundEventListener listener = (sound, event, distance) -> {
            String path = sound.getIdentifier().getPath();
            if (path.equals("voice_kill") || path.equals("voice_double")) played.add(path);
        };
        feed.begin(round, 1);
        manager.addListener(listener);
        try {
            Option.ANNOUNCER_VOLUME.set(10);
            long[] arrivals = {0, 900, 1150, 1770};
            long[] dispatch = {100, 1000, 1750, 1870};
            for (int i = 0; i < arrivals.length; i++) {
                var kill = new KillAnnouncementPayload(round, i + 2, 0, i < 2 ? UUID.randomUUID() : viewer,
                        "A", 1, UUID.randomUUID(), "B", i == 3 ? 2 : 1);
                feed.receive(kill, viewer, arrivals[i], 0, true, ignored -> {});
                feed.receive(kill, viewer, arrivals[i], 0, true, ignored -> {});
                long now = dispatch[i];
                var entry = feed.poll(now, true);
                if (entry == null || entry.kill() != kill) throw new AssertionError("Lost kill in feed " + i);
                var cue = AudioPolicy.kill(kill.multiKill(), false, false, false, true);
                var name = cue.name().toLowerCase(java.util.Locale.ROOT);
                if (!policy.offer(cue, name, now, now)) throw new AssertionError("Lost kill on voice channel " + i);
                output.say(cue, SoundEvent.createVariableRangeEvent(Identifier.parse("myriad:voice_" + name)));
            }
            if (!played.equals(List.of("voice_kill", "voice_kill", "voice_kill", "voice_double")))
                throw new AssertionError("Unexpected sounds " + played);
            if (!policy.offer(AudioPolicy.Cue.TOWER, "tower", 2000, 2000)
                    || policy.offer(AudioPolicy.Cue.KILL, "kill", 2100, 2100))
                throw new AssertionError("Tower warning must retain priority");
            System.out.println("[kill-audio] PASS " + played);
        } finally {
            output.stopVoice();
            manager.removeListener(listener);
            Option.ANNOUNCER_VOLUME.set(gain);
        }
    }
}
