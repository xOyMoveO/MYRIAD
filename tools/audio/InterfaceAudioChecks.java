package com.myriad.client.audio;

import static com.myriad.client.audio.AudioPolicy.Cue.*;
import static com.myriad.client.audio.MusicSequence.Review.RESULTS;

/** Run through prepare_interface.py --check. No client, native audio device or game instance required. */
public final class InterfaceAudioChecks {
    public static void main(String[] args) {
        AudioPolicy player = new AudioPolicy();
        verify("402-HOVER", player.hover(0) && !player.hover(99) && player.hover(115));
        verify("402-CLICK", player.click(115) && !player.click(180) && !player.hover(231) && player.click(232));
        verify("402-MUTE", AudioPolicy.gain(-1) == 0 && AudioPolicy.gain(0) == 0 &&
                AudioPolicy.gain(75) == .75f && AudioPolicy.gain(200) == 1);
        verify("402-SELECTION", player.offer(SELECT, "a", 0, 0) && !player.offer(SELECT, "b", 220, 220)
                && player.offer(LOCK, "a_lock", 224, 224) && !player.offer(SELECT, "b", 700, 700));
        verify("402-SKIP", player.active(800) == LOCK);
        player.clearVoice();
        verify("402-SKIP-CLEAR", player.active(801) == null);
        verify("402-URGENT", player.offer(TRIPLE, "triple", 810, 810)
                && player.offer(CRYSTAL, "crystal", 900, 900) && !player.offer(CRYSTAL, "crystal", 920, 920)
                && !player.offer(PENTA, "penta", 940, 940) && player.active(3499) == CRYSTAL
                && player.active(3500) == null && !player.offer(CRYSTAL, "crystal", 3600, 3600));
        verify("402-EXPIRE", !player.offer(DOUBLE, "double", 1000, 4800));
        verify("408-KILL-CHANNEL", FIRST.killNotice() && KILL.killNotice() && DOUBLE.killNotice()
                && TRIPLE.killNotice() && QUADRA.killNotice() && PENTA.killNotice()
                && !TOWER.killNotice() && !CRYSTAL.killNotice() && !FALL.killNotice()
                && !VICTORY.killNotice() && !MVP.killNotice() && !START.killNotice());
        verify("402-FIRST", AudioPolicy.kill(1, true, false, false, true) == FIRST
                && AudioPolicy.kill(1, false, false, false, true) == KILL
                && AudioPolicy.kill(1, false, false, false, false) == LOSS
                && AudioPolicy.kill(1, false, true, false, false) == SHUTDOWN
                && AudioPolicy.kill(5, false, false, false, true) == PENTA
                && AudioPolicy.kill(3, false, true, true, true) == WIPE
                && AudioPolicy.kill(3, false, true, true, false) == WIPED);
        verify("COUNTDOWN", "three".equals(AudioPolicy.count(60)) && "two".equals(AudioPolicy.count(40))
                && "one".equals(AudioPolicy.count(20)) && AudioPolicy.count(0) == null && AudioPolicy.count(59) == null);
        verify("RESULT-PRIORITY", player.offer(WIPE, "wipe", 4800, 4800)
                && player.offer(DEFEAT, "defeat", 4801, 4801) && !player.offer(FALL, "fall", 4802, 4802));
        player.reset();
        String caption = AudioPolicy.caption("界🌙".repeat(110));
        verify("402-CAPTION", caption.codePointCount(0, caption.length()) == 144
                && !Character.isHighSurrogate(caption.charAt(caption.length() - 2))
                && caption.endsWith("…") && "开战".equals(AudioPolicy.caption("开战")));
        player.offer(MVP, "hero", 5100, 5100);
        player.reset();
        verify("402-DISCONNECT", player.active(5101) == null && player.hover(0));
        MusicSequence music = new MusicSequence();
        music.matched(30);
        verify("402-MATCH", music.matching(2649) && !music.matching(2650));
        verify("402-RESULT-ONCE", music.finish() && !music.finish());
        verify("402-MVP-SKIP", music.open(MusicSequence.Review.MVP) && music.open(RESULTS) && music.poll() == RESULTS
                && music.poll() == null && !music.open(RESULTS) && music.close() && !music.close());
        music.begin();
        verify("402-EARLY-RESULT", music.open(RESULTS) && !music.finish() && music.poll() == RESULTS);
        music.begin();
        music.open(MusicSequence.Review.MVP);
        music.poll(); // Discard the cue while muted, then unmute.
        verify("402-UNMUTE", music.poll() == null && !music.open(MusicSequence.Review.MVP));
        music.begin();
        verify("402-REJOIN", !music.reviewing() && !music.finished() && !music.matching(50));
    }

    private static void verify(String name, boolean result) {
        if (!result) throw new AssertionError(name);
        System.out.println(name + " OK");
    }
}
