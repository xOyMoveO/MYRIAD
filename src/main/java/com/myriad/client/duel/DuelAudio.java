package com.myriad.client.duel;

import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.audio.InterfaceAudio;
import com.myriad.game.duel.DuelView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/** Only a transition between two authoritative, visible snapshots may trigger a one-shot. */
public final class DuelAudio {
    private static DuelView previous;
    private static SoundInstance crowd, gong;
    private static Stands stands;

    private DuelAudio() {}

    public static Component volumeLabel() {
        return Component.translatable("myriad.duel.voice.volume", Option.DUEL_VOLUME.value());
    }
    public static Component cycleVolume() {
        int before = Option.DUEL_VOLUME.value();
        Option.DUEL_VOLUME.set(before >= 100 ? 0 : (before / 20 + 1) * 20);
        return volumeLabel();
    }
    public static Component caption() { return InterfaceAudio.duelCaption(); }

    private static SoundEvent event(String path) {
        return SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("myriad", "duel_" + path));
    }
    public static SoundEvent announcement(String key) {
        return announcement(key, com.myriad.client.audio.SettingsAudio.englishVoice());
    }
    public static SoundEvent announcement(String key, boolean english) {
        return event((english ? "en_" : "zh_") + key);
    }
    private static SoundInstance play(SoundInstance last, SoundEvent event, float gain) {
        var engine = Minecraft.getInstance().getSoundManager();
        if (last != null) engine.stop(last);
        if (gain <= 0 || engine.getSoundEvent(event.location()) == null) return null;
        var next = SimpleSoundInstance.forUI(event, 1, gain);
        engine.play(next);
        return next;
    }
    private static void line(String key) {
        InterfaceAudio.duel(key, true);
    }

    // Snapshots arrive every other tick. Handle both parities and never replay a missed digit.
    private static void count(DuelView old, DuelView next, boolean changed) {
        int boundary = Math.ceilDiv(next.ticks(), 20) * 20;
        if (next.ticks() > 0 && boundary - next.ticks() <= 1 && (changed || old.ticks() > boundary))
            InterfaceAudio.countdown(boundary, true);
    }

    public static void accept(DuelView next) {
        if ("LOBBY".equals(next.phase())) {
            if (previous != null) reset();
            return;
        }
        var old = previous;
        previous = next;
        if (old == null || old.spectating() != next.spectating()) return;
        boolean changed = !old.phase().equals(next.phase());
        if (next.phase().equals("PAUSE")) {
            if (changed) InterfaceAudio.duel("pause", false);
            return;
        }
        if (next.phase().equals("RESUME") || next.phase().equals("COUNTDOWN")) {
            count(old, next, changed);
            return;
        }
        if (old.phase().equals("RESUME")) {
            if (next.phase().equals("FIGHT")) InterfaceAudio.duel("resume", false);
            return;
        }
        switch (next.phase()) {
            case "PREPARE" -> {
                if (!changed) return;
                if (next.bout() == 1) line("intro");
                else if (next.replay()) InterfaceAudio.duel("rematch", false);
                else if (next.self().score() == 1 && next.rival().score() == 1) line("decider");
                else InterfaceAudio.duel("second", false);
            }
            case "FIGHT" -> {
                if ("COUNTDOWN".equals(old.phase())) {
                    line("fight");
                    crowd = play(crowd, event("cheer"), .27f);
                } else if ("FIGHT".equals(old.phase()) && old.bout() == next.bout()) {
                    if (old.elapsed() < 1700 && next.elapsed() >= 1700) line("last");
                    else if (old.elapsed() < 1200 && next.elapsed() >= 1200)
                        gong = play(gong, event("ring"), .53f);
                    else if (old.elapsed() < 1000 && next.elapsed() >= 1000) line("warning");
                }
            }
            case "BREAK" -> {
                if (!changed) return;
                String cue = switch (next.status()) {
                    case "draw" -> "replay";
                    case "final_draw" -> "draw";
                    case "win", "lose" -> next.spectating() ? "round_over" : next.status().equals("win") ? "won" : "lost";
                    case "final_win", "final_lose" -> next.spectating() ? "over" :
                            next.status().equals("final_win") ? "victory" : "defeat";
                    default -> null;
                };
                if (cue != null) {
                    line(cue);
                    if (!next.status().endsWith("draw")) crowd = play(crowd, event("cheer"), .36f);
                }
            }
            default -> { }
        }
    }
    public static void tick() {
        if (previous == null) return;
        var sounds = Minecraft.getInstance().getSoundManager();
        boolean active = !previous.phase().equals("PICK") && !previous.phase().equals("PAUSE");
        if (!active && stands != null) {
            sounds.stop(stands);
            stands = null;
        } else if (active && stands == null) {
            stands = new Stands();
            sounds.play(stands);
        }
    }
    public static void reset() {
        previous = null;
        InterfaceAudio.stopDuel();
        var engine = Minecraft.getInstance().getSoundManager();
        if (crowd != null) engine.stop(crowd);
        if (gong != null) engine.stop(gong);
        if (stands != null) engine.stop(stands);
        crowd = gong = stands = null;
    }
    private static final class Stands extends AbstractTickableSoundInstance {
        Stands() {
            super(event("stands"), SoundSource.AMBIENT, RandomSource.create());
            relative = true;
            attenuation = SoundInstance.Attenuation.NONE;
            looping = true;
            delay = 0;
            volume = .22f;
        }
        @Override public void tick() { if (stands != this) stop(); }
    }
}
