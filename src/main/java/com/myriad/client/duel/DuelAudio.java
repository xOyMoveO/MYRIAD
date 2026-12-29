package com.myriad.client.duel;

import com.myriad.client.state.ClientPreferences.Option;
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
    private static SoundInstance voice, crowd, gong;
    private static Stands stands;
    private static Component subtitle;
    private static int remaining;

    private DuelAudio() {}

    public static Component volumeLabel() {
        return Component.translatable("myriad.duel.voice.volume", Option.DUEL_VOLUME.value());
    }
    public static Component cycleVolume() {
        int before = Option.DUEL_VOLUME.value();
        Option.DUEL_VOLUME.set(before >= 100 ? 0 : (before / 20 + 1) * 20);
        return volumeLabel();
    }
    public static Component caption() { return subtitle; }

    private static SoundEvent event(String path) {
        return SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("myriad", "duel_" + path));
    }
    public static SoundEvent announcement(String key) {
        boolean english = Minecraft.getInstance().getLanguageManager().getSelected().startsWith("en_");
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
        subtitle = Component.translatable("myriad.duel.voice." + key);
        remaining = 53;
        voice = play(voice, announcement(key), .009f * Option.DUEL_VOLUME.value());
    }

    public static void accept(DuelView next) {
        if ("LOBBY".equals(next.phase())) {
            if (previous != null) reset();
            return;
        }
        var old = previous;
        previous = next;
        if (old == null || old.spectating() != next.spectating() || "PAUSE".equals(old.phase())
                || "RESUME".equals(old.phase())) return;
        boolean changed = !old.phase().equals(next.phase());
        switch (next.phase()) {
            case "PREPARE" -> {
                if (!changed) return;
                if (next.bout() == 1) line("intro");
                else if (!next.replay() && next.self().score() == 1 && next.rival().score() == 1) line("decider");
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
        if (remaining > 0 && --remaining == 0) subtitle = null;
        var sounds = Minecraft.getInstance().getSoundManager();
        if (!Option.DUEL_VOLUME.on() && voice != null) {
            sounds.stop(voice);
            voice = null;
        }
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
        subtitle = null;
        remaining = 0;
        var engine = Minecraft.getInstance().getSoundManager();
        if (voice != null) engine.stop(voice);
        if (crowd != null) engine.stop(crowd);
        if (gong != null) engine.stop(gong);
        if (stands != null) engine.stop(stands);
        voice = crowd = gong = stands = null;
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
