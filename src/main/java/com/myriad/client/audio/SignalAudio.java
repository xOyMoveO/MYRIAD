package com.myriad.client.audio;

import com.myriad.client.TeamSignalClient.MapSignal;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.network.payload.TeamSignalsPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Util;

/** One local cue per new serial. Snapshots, replies, muted events and old reconnects cannot replay it. */
public final class SignalAudio {
    private static MapSignal pending;
    private static SoundInstance playing;
    private static java.util.UUID speaker;
    private static long last, expires, alarmUntil;
    private static int rank;
    private static String caption;
    private SignalAudio() {}

    public static int priority(int kind) {
        if (kind == TeamSignalKind.DANGER.ordinal() || kind == TeamSignalKind.RETREAT.ordinal()) return 3;
        return kind == TeamSignalKind.HELP.ordinal() || kind == SignalChoice.DEFEND ? 2 : 1;
    }

    public static void offer(MapSignal signal) {
        if (signal.remaining() != TeamSignalsPayload.LIFE) return;
        if (pending == null || priority(signal.kind()) >= priority(pending.kind())) pending = signal;
    }

    public static void alarm() {
        stop();
        alarmUntil = Util.getMillis() + 1600;
    }

    private static void stop() {
        if (playing != null) Minecraft.getInstance().getSoundManager().stop(playing);
        playing = null;
        speaker = null;
        caption = null;
        pending = null;
        rank = 0;
    }

    public static void reset() {
        stop();
        last = alarmUntil = expires = 0;
    }

    public static void tick(Minecraft mc) {
        long now = Util.getMillis();
        var next = pending;
        pending = null;
        if (mc.level == null || !Option.TEAM_SIGNALS.on()) { stop(); return; }
        if (speaker != null && com.myriad.client.state.SignalFilter.muted(speaker)) stop();
        if (playing != null && (!Option.SIGNAL_SOUND.on() || !Option.SIGNAL_VOLUME.on())) {
            mc.getSoundManager().stop(playing);
            playing = null;
        }
        if (now >= expires && caption != null) stop();
        if (next == null || now < alarmUntil || now - last < 400 || rank > priority(next.kind())) return;
        stop();
        speaker = next.sender();
        rank = priority(next.kind());
        last = now;
        expires = now + 1300;
        var choice = SignalChoice.get(next.kind());
        caption = choice.key();
        if (!Option.SIGNAL_SOUND.on() || Option.SIGNAL_VOLUME.value() <= 0) return;
        var sounds = mc.getSoundManager();
        var effect = rank == 3 ? SoundEvents.NOTE_BLOCK_BELL.value() : SoundEvents.NOTE_BLOCK_PLING.value();
        float pitch = choice.pitch();
        if (Option.SIGNAL_VOICE.on() && TeamSignalKind.valid(next.kind())) {
            var who = MatchTabOverlay.players().stream().filter(e -> e.id().equals(next.sender())).findFirst();
            String role = who.map(e -> e.character()).orElse("");
            String action = choice.key().substring("signal.myriad.".length());
            var id = Identifier.tryParse("myriad:voice_signal_" + role + "_" + action);
            if (id == null || role.isEmpty() || sounds.getSoundEvent(id) == null)
                id = Identifier.parse("myriad:voice_signal_" + action);
            if (sounds.getSoundEvent(id) != null) {
                effect = SoundEvent.createVariableRangeEvent(id);
                pitch = 1;
            }
        }
        playing = SimpleSoundInstance.forUI(effect, pitch, .45f * AudioPolicy.gain(Option.SIGNAL_VOLUME.value()));
        sounds.play(playing);
    }

    public static void render(GuiGraphicsExtractor gui) {
        if (caption == null || !Option.SIGNAL_CAPTIONS.on() || Util.getMillis() >= expires) return;
        var font = Minecraft.getInstance().font;
        var text = font.plainSubstrByWidth(net.minecraft.network.chat.Component.translatable(caption).getString(),
                Math.min(180, gui.guiWidth() - 16));
        int center = gui.guiWidth()/2, width = font.width(text)/2 + 6;
        int y = gui.guiHeight()/4;
        gui.fill(center-width, y-2, center+width, y+11, 0xE2081520);
        gui.centeredText(font, text, center, y, rank == 3 ? 0xFFFF9F80 : 0xFFB1F0EC);
    }
}
