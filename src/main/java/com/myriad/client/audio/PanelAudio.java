package com.myriad.client.audio;

import com.myriad.client.MatchBgm.Track;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.LinkedHashSet;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

/** Explicit page and control opt-in. No listener on vanilla widgets, input, chat or network events. */
public final class PanelAudio {
    /** Adjacent pages return the same scene. A null scene leaves the existing music policy in control. */
    public interface Page {
        Scene audioScene();
    }

    public enum Scene {
        // LOBBY delegates to the existing introduction and shuffled lobby playlist.
        LOBBY(Track.LOBBY, 1, false),
        ARCHIVE(Track.LOBBY_CLOUD_FLUTE, .66f, false),
        AI(Track.LOBBY_STARLIGHT_PULSE, .64f, false),
        MATCH(Track.MATCH, .78f, true),
        TRAINING(Track.LOBBY_MYRIAD_HORIZON, .28f, false),
        VICTORY(Track.WON, 1, true),
        DEFEAT(Track.LOST, 1, true),
        MVP(Track.MVP, .82f, true),
        HISTORY(Track.RESULTS, .38f, true);

        public final Track track;
        public final float gain;
        private final boolean once;

        Scene(Track track, float gain, boolean once) {
            this.track = track;
            this.gain = gain;
            this.once = once;
        }

        /** A consumed fanfare stays consumed across a resource reload or unmute. */
        public boolean start(Scene previous, Track playing) {
            return this != LOBBY && playing != track && (!once || this != previous);
        }
    }

    public enum Cue {
        // Source, pitch, gain, priority, minimum gap in milliseconds. Never enqueue suppressed cues.
        HOVER("ui_astral_hover", 1f, .26f, 0, 140),
        CLICK("cendu_wood", 1.18f, .46f, 1, 75),
        CONFIRM("ui_astral_confirm", 1f, .70f, 2, 145),
        BACK("sulan_cloth", 1f, .40f, 1, 110),
        TAB("sulan_porcelain_peel", 1.18f, .28f, 1, 95),
        POPUP("sulan_eye_form", 1.32f, .35f, 1, 130),
        HERO("sulan_return_throw", 1.15f, .40f, 1, 155),
        PARTY_INVITE("cendu_ring", .90f, .42f, 3, 350),
        AI_INVITE("cendu_crest3", 1.18f, .60f, 3, 350),
        MATCH("ui_astral_match", 1f, .48f, 4, 500),
        PURCHASE("sulan_porcelain_snap", .90f, .46f, 2, 140),
        SPECIALTY("cendu_perfect", 1.12f, .50f, 2, 180),
        HONOR("ui_astral_crystal", 1.16f, .50f, 2, 220),
        SAVE("sulan_return_catch", 1.05f, .34f, 2, 150),
        ERROR("sulan_reject", .80f, .65f, 3, 190);

        final SoundEvent event;
        private final float pitch;
        private final float gain;
        private final int priority;
        private final int gap;

        Cue(String id, float pitch, float gain, int priority, int gap) {
            this.event = SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath("myriad", id));
            this.pitch = pitch;
            this.gain = gain;
            this.priority = priority;
            this.gap = gap;
        }
    }

    private static final Channel OUTPUT = new Channel(
            sound -> Minecraft.getInstance().getSoundManager().play(sound),
            sound -> Minecraft.getInstance().getSoundManager().stop(sound));

    private PanelAudio() {}

    public static void play(Cue cue) { play(cue, null); }

    /** Pass a namespaced operation ID for a receipt or invitation, e.g. "ai:" + roundId. */
    public static void play(Cue cue, String eventId) {
        var client = Minecraft.getInstance();
        OUTPUT.play(cue, eventId, MenuMotion.nowMs(), gain(client, cue), client.gui.screen());
    }

    /** The owner is the current screen. When switching tabs in place, call stopPreview explicitly. */
    public static void preview(Cue cue) {
        var client = Minecraft.getInstance();
        OUTPUT.preview(cue, client.gui.screen(), gain(client, cue));
    }

    static void quiet() { OUTPUT.stopPlaying(); }

    public static void stopPreview() { OUTPUT.stopPreview(); }

    /** Skip a presentation without clearing unrelated cues or the event history. */
    public static void skip() { OUTPUT.skip(); }

    // The engine applies UI and master volume. Test their product only for mute, never multiply twice.
    static Option volume(Cue cue) {
        return switch (cue) {
            case MATCH, PARTY_INVITE, AI_INVITE -> Option.INVITE_VOLUME;
            default -> Option.UI_VOLUME;
        };
    }

    private static float gain(Minecraft client, Cue cue) {
        if (SettingsAudio.playing() != null) {
            if (volume(cue) == Option.UI_VOLUME) return 0;
            SettingsAudio.stop();
        }
        if (client.options.getFinalSoundSourceVolume(SoundSource.UI) <= 0 || !volume(cue).on()) return 0;
        var event = client.getSoundManager().getSoundEvent(cue.event.location());
        return event == null || event.getWeight() == 0 ? 0 : AudioPolicy.gain(volume(cue).value());
    }

    static void tick(Minecraft client) {
        SoundInstance playing = OUTPUT.playing;
        if (playing == null) return;
        var sounds = client.getSoundManager();
        OUTPUT.update(client.gui.screen(), volume(OUTPUT.playingCue).on()
                && client.options.getFinalSoundSourceVolume(SoundSource.UI) > 0
                && sounds.isActive(playing) && playing.getSoundEvent() == sounds.getSoundEvent(playing.getIdentifier()));
    }

    static void reset() { OUTPUT.reset(); }

    /** One replaceable effect, separate from combat, voices and the music deck. */
    static final class Channel {
        private static final int MAX_EVENTS = 256;
        private final LinkedHashSet<String> seen = new LinkedHashSet<>();
        private final Consumer<SoundInstance> start;
        private final Consumer<SoundInstance> stop;
        private SoundInstance playing;
        private Cue playingCue;
        private Object owner;
        private boolean preview;
        private boolean presentation;
        private int priority;
        private long nextHover = Long.MIN_VALUE;
        private long until = Long.MIN_VALUE;

        Channel(Consumer<SoundInstance> start, Consumer<SoundInstance> stop) {
            this.start = start;
            this.stop = stop;
        }

        void play(Cue cue, String id, long now, float gain, Object screen) {
            // Record even muted or displaced receipts so later snapshots cannot resurrect them.
            if (id != null && !id.isBlank()) {
                if (!seen.add(id)) return;
                if (seen.size() > MAX_EVENTS) seen.removeFirst();
            }
            if (gain <= 0 || now < until && cue.priority <= priority) return;
            if (preview && owner == screen && cue.priority < Cue.PARTY_INVITE.priority) return;
            if (cue == Cue.HOVER && now < nextHover) return;
            priority = cue.priority;
            until = now + cue.gap;
            nextHover = Math.max(nextHover, now + Cue.HOVER.gap);
            stopPlaying();
            presentation = cue == Cue.HONOR || cue == Cue.MATCH;
            if (presentation) owner = screen;
            start(cue, gain);
        }

        void preview(Cue cue, Object screen, float gain) {
            stopPlaying();
            if (screen == null || gain <= 0) return;
            preview = true;
            owner = screen;
            start(cue, gain);
        }

        void update(Object screen, boolean active) {
            if (!active || (preview || presentation) && owner != screen) stopPlaying();
        }

        void stopPreview() {
            if (preview) stopPlaying();
        }

        void skip() {
            if (presentation) stopPlaying();
        }

        private void start(Cue cue, float gain) {
            playingCue = cue;
            playing = SimpleSoundInstance.forUI(cue.event, cue.pitch, cue.gain * gain);
            start.accept(playing);
        }

        private void stopPlaying() {
            if (playing != null) stop.accept(playing);
            playing = null;
            owner = null;
            preview = presentation = false;
        }

        void reset() {
            stopPlaying();
            seen.clear();
            nextHover = until = Long.MIN_VALUE;
        }
    }
}
