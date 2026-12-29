package com.myriad.client.audio;

import static com.myriad.client.state.ClientPreferences.Option.*;

import com.myriad.client.MatchBgm;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.SettingsDraft;
import com.myriad.registry.ModSounds;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/** One short non-spatial audition. The engine still owns attenuation for the original vanilla bus and master. */
public final class SettingsAudio {
    public static final List<Option> CHANNELS = List.of(UI_VOLUME, LOBBY_BGM, MATCH_BGM, HERO_VOLUME,
            ANNOUNCER_VOLUME, DUEL_VOLUME, SELF_VOLUME, ALLY_VOLUME, ENEMY_VOLUME, SIGNAL_VOLUME, INVITE_VOLUME);
    private static Sample sample;
    private static long started;
    private static Object original;
    private static String language;

    private SettingsAudio() {}

    public static boolean englishVoice() { return english(VOICE_LANGUAGE.value()); }

    /** Only an audition sees unsaved changes. Other sounds always use the applied preference. */
    public static boolean englishVoice(Object instance) {
        return instance instanceof Sample preview ? preview.english : englishVoice();
    }

    private static boolean english(int choice) {
        return switch (choice) {
            case 1 -> false;
            case 2 -> true;
            default -> Minecraft.getInstance().getLanguageManager().getSelected().startsWith("en_");
        };
    }

    public static SoundSource source(Option channel) {
        return switch (channel) {
            case LOBBY_BGM, MATCH_BGM -> SoundSource.RECORDS;
            case SELF_VOLUME, ALLY_VOLUME, ENEMY_VOLUME -> SoundSource.PLAYERS;
            default -> SoundSource.UI;
        };
    }

    /** Entity-bound skill packets only. Never infer the sender of a positional sound. */
    public static Option skillChannel(boolean self, int ownFaction, int sourceFaction) {
        if (self) return SELF_VOLUME;
        if (ownFaction < 1 || ownFaction > 2 || sourceFaction < 1 || sourceFaction > 2) return null;
        return ownFaction == sourceFaction ? ALLY_VOLUME : ENEMY_VOLUME;
    }

    static SoundEvent event(Option channel, String hero) {
        return switch (channel) {
            case LOBBY_BGM -> MatchBgm.Track.LOBBY_CLOUD_FLUTE.soundEvent();
            case MATCH_BGM -> MatchBgm.Track.OPENING.soundEvent();
            case UI_VOLUME -> PanelAudio.Cue.CONFIRM.event;
            case HERO_VOLUME -> SoundEvent.createVariableRangeEvent(Identifier.parse("myriad:voice_" + hero + "_select"));
            case ANNOUNCER_VOLUME -> SoundEvent.createVariableRangeEvent(Identifier.parse("myriad:voice_double"));
            case DUEL_VOLUME -> com.myriad.client.duel.DuelAudio.announcement("intro");
            case SELF_VOLUME -> ModSounds.cendu("jab2");
            case ALLY_VOLUME -> ModSounds.sulan("return_throw");
            case ENEMY_VOLUME -> ModSounds.shuo("sheathe");
            case SIGNAL_VOLUME -> SoundEvents.NOTE_BLOCK_BELL.value();
            case INVITE_VOLUME -> PanelAudio.Cue.MATCH.event;
            default -> throw new IllegalArgumentException("Not an audio channel");
        };
    }

    public static boolean audible(Option channel, SettingsDraft draft) {
        return draft.on(channel) && (channel != SIGNAL_VOLUME || draft.on(SIGNAL_SOUND) && draft.on(TEAM_SIGNALS))
                && Minecraft.getInstance().options.getFinalSoundSourceVolume(source(channel)) > 0;
    }

    public static boolean play(Option channel, SettingsDraft draft, String hero) {
        stop();
        PanelAudio.quiet();
        if (!audible(channel, draft) || InterfaceAudio.speaking()) return false;
        var client = Minecraft.getInstance();
        var sounds = client.getSoundManager();
        boolean english = english(draft.value(VOICE_LANGUAGE));
        var event = channel == DUEL_VOLUME ? com.myriad.client.duel.DuelAudio.announcement("intro", english)
                : event(channel, hero);
        var asset = sounds.getSoundEvent(event.location());
        if (asset == null || asset.getWeight() == 0) return false;
        original = asset;
        language = client.getLanguageManager().getSelected();
        started = MenuMotion.nowMs();
        sample = new Sample(event, channel, draft.value(channel), english);
        sounds.play(sample);
        return true;
    }

    public static Option playing() { return sample == null ? null : sample.channel; }

    public static void tick(SettingsDraft draft) {
        if (sample == null) return;
        var client = Minecraft.getInstance();
        var sounds = client.getSoundManager();
        long elapsed = MenuMotion.nowMs() - started;
        if (elapsed > 5500 || sample.english != english(draft.value(VOICE_LANGUAGE)) || !audible(sample.channel, draft)
                || !language.equals(client.getLanguageManager().getSelected())
                || sounds.getSoundEvent(sample.getIdentifier()) != original
                || elapsed > 300 && !sounds.isActive(sample)) stop();
        else sample.adjust(draft.value(sample.channel));
    }

    public static void stop() {
        if (sample != null) Minecraft.getInstance().getSoundManager().stop(sample);
        sample = null;
        original = null;
    }

    private static final class Sample extends AbstractTickableSoundInstance {
        private final Option channel;
        private final boolean english;
        Sample(SoundEvent event, Option channel, int level, boolean english) {
            super(event, SettingsAudio.source(channel), RandomSource.create());
            this.channel = channel;
            this.english = english;
            relative = true;
            attenuation = SoundInstance.Attenuation.NONE;
            adjust(level);
        }
        void adjust(int level) {
            volume = AudioPolicy.gain(level) * switch (channel) {
                case HERO_VOLUME -> .9f;
                case ANNOUNCER_VOLUME, DUEL_VOLUME -> .68f;
                case UI_VOLUME, LOBBY_BGM, MATCH_BGM -> .7f;
                default -> .45f;
            };
        }
        @Override public void tick() { if (sample != this) stop(); }
    }
}
