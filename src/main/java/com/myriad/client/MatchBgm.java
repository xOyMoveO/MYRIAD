package com.myriad.client;

import com.myriad.client.audio.InterfaceAudio;
import com.myriad.client.audio.SettingsAudio;
import com.myriad.client.audio.MusicSequence.Review;
import com.myriad.client.audio.MusicSequence;
import com.myriad.client.audio.PanelAudio;
import com.myriad.client.audio.PanelAudio.Scene;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.integration.RealmClientParticipation;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.LobbyHudPolicy;
import com.myriad.game.GameManager;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.payload.MatchScenePayload;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/** One client music deck, shared by title, lobby, draft, server-timed scenes and post-match review.
 * The lobby introduction leads into the existing shuffled playlist. One outgoing stream may fade.
 */
public final class MatchBgm {
    public enum Track {
        TITLE("title", true),
        TRIAL_WELCOME("intro_welcome", true),
        TRIAL_EXPLORE("intro_explore", true),
        TRIAL_BATTLE("intro_battle", true),
        TRIAL_END("intro_end", false),
        LOBBY("lobby", false),
        MATCH("match", false),
        DRAFT("draft", true),
        OPENING("opening", false),
        WON("victory", false),
        LOST("defeat", false),
        MVP("mvp", false),
        RESULTS("results", false),
        HERO_SELECT(ModSounds.BGM_HERO_SELECT, true, 0.78f, null, false),
        MATCH_START(ModSounds.BGM_MATCH_START, false, 0.85f, null, false),
        VICTORY(ModSounds.BGM_MATCH_VICTORY, false, 0.85f, null, false),
        DEFEAT(ModSounds.BGM_MATCH_DEFEAT, false, 0.85f, null, false),
        LOBBY_CLOUD_FLUTE(ModSounds.BGM_LOBBY_CLOUD_FLUTE, false, 0.72f, "bgm.myriad.lobby_cloud_flute", true),
        LOBBY_STARLIGHT_PULSE(ModSounds.BGM_LOBBY_STARLIGHT_PULSE, false, 0.72f, "bgm.myriad.lobby_starlight_pulse", true),
        LOBBY_MYRIAD_HORIZON(ModSounds.BGM_LOBBY_MYRIAD_HORIZON, false, 0.72f, "bgm.myriad.lobby_myriad_horizon", true);

        private final Supplier<SoundEvent> sound;
        private final boolean looping;
        private final float baseGain;
        private final String titleKey;
        private final boolean lobby;

        Track(Supplier<SoundEvent> sound, boolean looping, float baseGain, String titleKey, boolean lobby) {
            this.sound = sound;
            this.looping = looping;
            this.baseGain = baseGain;
            this.titleKey = titleKey;
            this.lobby = lobby;
        }

        Track(String name, boolean looping) {
            this(() -> SoundEvent.createVariableRangeEvent(Identifier.parse("myriad:bgm_astral_" + name)),
                    looping, .75f, name.equals("lobby") ? "bgm.myriad.astral_lobby" : null, name.equals("lobby"));
        }

        public boolean isLobby() {
            return lobby;
        }

        public String titleKey() {
            return titleKey;
        }

        public Component displayName() {
            return titleKey == null ? Component.empty() : Component.translatable(titleKey);
        }

        public SoundEvent soundEvent() {
            return sound.get();
        }
    }

    private static final List<Track> LOBBY_PLAYLIST = List.of(
            Track.LOBBY_CLOUD_FLUTE,
            Track.LOBBY_STARLIGHT_PULSE,
            Track.LOBBY_MYRIAD_HORIZON);
    private static final int FADE_IN_TICKS = 8;
    private static final int LOBBY_FADE_IN_TICKS = 20;
    private static final int CROSSFADE_OUT_TICKS = 16;
    private static final int STOP_FADE_TICKS = 12;
    private static final int LOBBY_GAP_TICKS = 40;
    private static final int START_GRACE_TICKS = 40;
    private static final int ACTIVE_CHECK_WARMUP_TICKS = 8;

    private static final List<BgmInstance> FADING = new ArrayList<>();
    private static final List<Track> LOBBY_QUEUE = new ArrayList<>();
    private static final RandomSource LOBBY_RANDOM = RandomSource.create();
    private static BgmInstance current;
    private static Track currentTrack, lastTrialCue;
    private static Track lastLobbyTrack;
    private static long currentTrackStartedAtMs;
    private static Object lastConnection;
    private static boolean matchStartPlayed;
    private static boolean pendingMatchStart;
    private static Track pendingOutcome;
    private static int matchStartGraceTicks;
    private static int lobbyGapTicks;
    private static boolean wasInLobby;

    private static final MusicSequence SEQUENCE = new MusicSequence();
    private static boolean lobbyIntro;
    private static Scene panelScene;

    private MatchBgm() {}

    public static void matched() { SEQUENCE.matched(MenuMotion.nowMs()); }

    public static boolean showMvp() { return SEQUENCE.open(Review.MVP); }

    public static boolean showResults() { return SEQUENCE.open(Review.RESULTS); }

    public static boolean dismissResults() {
        if (!SEQUENCE.close()) return false;
        if (currentTrack == Track.MVP || currentTrack == Track.RESULTS) fadeOutCurrent(5);
        return true;
    }

    public static void onScene(MatchScenePayload payload) {
        switch (payload.stage()) {
            case OPENING -> {
                SEQUENCE.begin();
                matchStartPlayed = payload.remainingTicks() < 90;
                pendingMatchStart = !matchStartPlayed;
            }
            case PREPARATION -> matchStartPlayed = true;
            case VICTORY -> finish(Track.VICTORY);
            case DEFEAT -> finish(Track.DEFEAT);
            case DRAW -> finish(null);
            case CLEAR -> {
                if (!SEQUENCE.finished()) fadeOutAndClear();
            }
            case LIVE -> matchStartPlayed = true;
        }
    }

    private static void finish(Track outcome) {
        if (!SEQUENCE.finish()) return;
        pendingMatchStart = false;
        matchStartGraceTicks = 0;
        pendingOutcome = outcome;
        InterfaceAudio.outcome(outcome);
        if (outcome == null) fadeOutCurrent(STOP_FADE_TICKS);
    }

    public static List<Track> lobbyTracks() {
        return LOBBY_PLAYLIST;
    }

    /** 当前正在万象大厅播放的曲目；静音、淡出或非大厅曲目时返回 null。 */
    public static Track activeLobbyTrack() {
        if (current == null || current.isStopped() || current.fadingOut
                || currentTrack == null || !currentTrack.isLobby()) {
            return null;
        }
        return currentTrack;
    }

    public static long activeTrackStartedAtMs() {
        return currentTrackStartedAtMs;
    }

    /** 轮播队列选曲（纯状态可单测）：每轮随机遍历全部大厅曲目，跨轮不连续重复同一首。 */
    public static Track nextLobbyTrack(List<Track> queue, Track previous, RandomSource random) {
        if (queue.isEmpty()) {
            queue.addAll(LOBBY_PLAYLIST);
            for (int i = queue.size() - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                Track tmp = queue.get(i);
                queue.set(i, queue.get(j));
                queue.set(j, tmp);
            }
            if (previous != null && queue.size() > 1 && queue.getFirst() == previous) {
                Track first = queue.removeFirst();
                queue.add(first);
            }
        }
        return queue.removeFirst();
    }

    public static void onMatchStarted() {
        SEQUENCE.begin();
        InterfaceAudio.start();
        pendingOutcome = null;
        pendingMatchStart = !matchStartPlayed;
        matchStartGraceTicks = START_GRACE_TICKS;
    }

    public static void onMatchResults(MatchResultsPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) return;
        Track outcome = resolveOutcome(payload, mc.player.getGameProfile().name(), mc.player.getName().getString());
        if (outcome != null) finish(outcome);
    }

    public static void fadeOutAndClear() {
        InterfaceAudio.reset();
        SEQUENCE.begin();
        pendingMatchStart = false;
        pendingOutcome = null;
        matchStartPlayed = false;
        matchStartGraceTicks = 0;
        fadeOutCurrent(STOP_FADE_TICKS);
    }

    public static void onModDisabled() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || !LobbyHudPolicy.isInLobby(mc.level)) {
            reset();
            return;
        }
        pendingMatchStart = false;
        pendingOutcome = null;
        matchStartPlayed = false;
        matchStartGraceTicks = 0;
        if (currentTrack != null && !currentTrack.isLobby()) {
            fadeOutCurrent(STOP_FADE_TICKS);
        }
    }

    public static void reset() {
        Minecraft mc = Minecraft.getInstance();
        InterfaceAudio.reset();
        SEQUENCE.begin();
        lobbyIntro = false;
        lastConnection = mc == null ? null : mc.getConnection();
        panelScene = null;
        stopStreams(mc);
        LOBBY_QUEUE.clear();
        lastLobbyTrack = null;
        pendingMatchStart = false;
        pendingOutcome = null;
        matchStartPlayed = false;
        matchStartGraceTicks = 0;
        lobbyGapTicks = 0;
        wasInLobby = false;
    }

    public static void tick(Minecraft mc) {
        if (mc == null) return;
        if (mc.getConnection() != lastConnection) reset();
        InterfaceAudio.tick(mc);
        pruneFinished(mc);
        boolean title = mc.level == null && mc.gui.screen() instanceof TitleScreen && Astral.title();
        var lesson=com.myriad.game.intro.Trial.view();
        if (Option.MATCH_BGM.on() && mc.options.getFinalSoundSourceVolume(SoundSource.RECORDS)>0
                && lesson!=null && com.myriad.game.intro.Trial.active(mc.getSingleplayerServer())) {
            if (mc.isPaused()) return;
            Track cue=mc.gui.screen() instanceof com.myriad.client.intro.Flyover ? Track.TRIAL_WELCOME : switch (lesson.step()) {
                case ULT,TOWER,CORE,PROTECT,BACKSTEP,KILL,DRILL -> Track.TRIAL_BATTLE;
                case DONE -> Track.TRIAL_END;
                default -> Track.TRIAL_EXPLORE;
            };
            if (mc.getSoundManager().getSoundEvent(cue.soundEvent().location())==null) {
                if (current!=null) fadeOutCurrent(6);
            } else if (cue==Track.TRIAL_END) {
                if (lastTrialCue!=cue) crossfadeTo(mc,cue,7);
            } else ensurePlaying(mc,cue,7);
            lastTrialCue=cue;
            return;
        }
        lastTrialCue=null;
        boolean world = mc.player != null && mc.level != null && RealmClientParticipation.showOptions();
        boolean inLobby = world && LobbyHudPolicy.isInLobby(mc.level);
        boolean modEnabled = world && ClientDataHolder.modEnabled();
        Scene panel = (modEnabled || inLobby) && mc.gui.screen() instanceof PanelAudio.Page page
                ? page.audioScene() : null;
        boolean muted = (!Option.MATCH_BGM.on() && !Option.LOBBY_BGM.on())
                || mc.options.getFinalSoundSourceVolume(SoundSource.RECORDS) <= 0;
        if (muted || !title && !modEnabled && !inLobby) {
            if (panel != null || panelScene != null) {
                panelScene = panel; // consume one-shots while muted, including silent entry
                stopStreams(mc);
            }
            if (muted && title) mc.getMusicManager().stopPlaying();
            if (pendingMatchStart) matchStartPlayed = true;
            pendingMatchStart = false;
            pendingOutcome = null;
            lobbyGapTicks = 0;
            SEQUENCE.poll();
            if (current != null) fadeOutCurrent(6);
            wasInLobby = inLobby;
            return;
        }
        if (title) {
            ensurePlaying(mc, Track.TITLE, CROSSFADE_OUT_TICKS);
            return;
        }
        if (mc.isPaused()) return;
        boolean themed = Astral.enabled();
        if (!themed && SEQUENCE.reviewing()) dismissResults();
        var pick = modEnabled ? ClientDataHolder.pickState() : null;
        boolean drafting = modEnabled && (LobbyClient.drafting()
                || (pick != null && pick.state() == 0 && pick.countdownTick() < 0));
        boolean preparing = modEnabled && (LobbyClient.preparationSeconds() >= 0
                || (pick != null && pick.countdownTick() >= 0));
        boolean training = modEnabled && ClientDataHolder.isTraining();
        boolean inMatch = modEnabled && ClientDataHolder.phase() == GameManager.Phase.PLAYING && !training;

        if (preparing) {
            matchStartGraceTicks = START_GRACE_TICKS;
        } else if (matchStartGraceTicks > 0) {
            matchStartGraceTicks--;
        }

        if (inLobby && !wasInLobby) {
            lobbyIntro = themed;
            lobbyGapTicks = 0;
        }
        wasInLobby = inLobby;

        // Server-timed scenes and the existing MVP voice/score sequence always own the deck.
        boolean reserved = preparing || pendingMatchStart || drafting || inMatch || matchStartGraceTicks > 0
                || pendingOutcome != null || SEQUENCE.reviewing();
        if (panelMusic(mc, reserved ? null : panel, inLobby && !reserved)) return;

        if (training) {
            fadeOutCurrent(STOP_FADE_TICKS);
        } else if (themed && SEQUENCE.reviewing()) {
            pendingOutcome = null;
            Review page = SEQUENCE.poll();
            if (page != null) crossfadeTo(mc, page == Review.MVP ? Track.MVP : Track.RESULTS, 7);
        } else if (pendingOutcome != null) {
            Track outcome = pendingOutcome;
            pendingOutcome = null;
            Track cue = !themed ? outcome : outcome == Track.VICTORY ? Track.WON : Track.LOST;
            crossfadeTo(mc, cue, 7);
        } else if (preparing || pendingMatchStart) {
            pendingMatchStart = false;
            lobbyGapTicks = 0;
            if (!matchStartPlayed) {
                matchStartPlayed = true;
                crossfadeTo(mc, themed ? Track.OPENING : Track.MATCH_START, CROSSFADE_OUT_TICKS);
            }
        } else if (drafting) {
            if (SEQUENCE.finished()) SEQUENCE.begin();
            matchStartPlayed = false;
            matchStartGraceTicks = lobbyGapTicks = 0;
            boolean matched = themed && SEQUENCE.matching(MenuMotion.nowMs());
            ensurePlaying(mc, matched ? Track.MATCH : themed ? Track.DRAFT : Track.HERO_SELECT, 8);
        } else if (inMatch || matchStartGraceTicks > 0) {
            if (!SEQUENCE.finished() && currentTrack != Track.MATCH_START && currentTrack != Track.OPENING)
                fadeOutCurrent(STOP_FADE_TICKS);
        } else if (inLobby) {
            matchStartPlayed = false;
            boolean fromMatch = currentTrack == Track.HERO_SELECT || currentTrack == Track.MATCH_START
                    || currentTrack == Track.DRAFT || currentTrack == Track.OPENING || currentTrack == Track.MATCH;
            if (fromMatch || current == null || !themed && currentTrack == Track.LOBBY) {
                if (lobbyGapTicks > 0) lobbyGapTicks--;
                else if (themed && lobbyIntro) {
                    lobbyIntro = false;
                    crossfadeTo(mc, Track.LOBBY, CROSSFADE_OUT_TICKS);
                } else playNextLobbyTrack(mc, CROSSFADE_OUT_TICKS);
            }
        } else {
            matchStartPlayed = false;
            lobbyGapTicks = 0;
            if (!SEQUENCE.finished() || currentTrack != null && currentTrack.isLobby()) fadeOutCurrent(STOP_FADE_TICKS);
        }

        if (current != null && !current.isStopped()) {
            mc.getMusicManager().stopPlaying();
        }
    }

    private static boolean panelMusic(Minecraft mc, Scene next, boolean resumeLobby) {
        Scene previous = panelScene;
        if (previous == next && (next == null || next == Scene.LOBBY)) return false;
        panelScene = next;
        int fade = MenuMotion.reducedMotion() ? 3 : FADE_IN_TICKS;
        if (next == null || next == Scene.LOBBY) {
            if (previous != null && previous != Scene.LOBBY && currentTrack == previous.track) {
                if (!resumeLobby) retireCurrent(mc, fade);
                else if (!currentTrack.isLobby()) playNextLobbyTrack(mc, fade);
            }
            return false; // the lobby keeps its existing introduction and shuffled playlist
        }
        if (next.start(previous, currentTrack)) {
            crossfadeTo(mc, next.track, fade);
            if (currentTrack != null && currentTrack != next.track) retireCurrent(mc, fade); // missing optional sound
        }
        if (current != null) mc.getMusicManager().stopPlaying();
        return true;
    }

    private static void stopStreams(Minecraft mc) {
        if (current != null) stopNow(mc, current);
        current = null;
        currentTrack = null;
        currentTrackStartedAtMs = 0L;
        for (BgmInstance stream : FADING) stopNow(mc, stream);
        FADING.clear();
    }

    static Track resolveOutcome(MatchResultsPayload payload, String profileName, String displayName) {
        if (payload == null) return null;
        String winner = payload.winner();
        if (winner == null || winner.isBlank()) return null;
        for (var entry : payload.entries()) {
            String name = entry.name();
            if ((profileName != null && !profileName.isBlank() && profileName.equals(name))
                    || (displayName != null && !displayName.isBlank() && displayName.equals(name))) {
                if (entry.faction() == null || entry.faction().isBlank()) return null;
                return winner.equals(entry.faction()) ? Track.VICTORY : Track.DEFEAT;
            }
        }
        return null;
    }

    private static void ensurePlaying(Minecraft mc, Track track, int fadeOutTicks) {
        if (currentTrack == track && current != null && !current.isStopped()
                && (current.ageTicks <= ACTIVE_CHECK_WARMUP_TICKS || mc.getSoundManager().isActive(current))) {
            mc.getMusicManager().stopPlaying();
            return;
        }
        crossfadeTo(mc, track, fadeOutTicks);
    }

    private static void playNextLobbyTrack(Minecraft mc, int fadeOutTicks) {
        Track next = nextLobbyTrack(LOBBY_QUEUE, lastLobbyTrack, LOBBY_RANDOM);
        crossfadeTo(mc, next, fadeOutTicks);
    }

    private static void retireCurrent(Minecraft mc, int fadeOutTicks) {
        // Rapid navigation must never accumulate several outgoing streams.
        for (BgmInstance fading : FADING) stopNow(mc, fading);
        FADING.clear();
        fadeOutCurrent(fadeOutTicks);
    }

    private static void crossfadeTo(Minecraft mc, Track track, int fadeOutTicks) {
        if (!volume(track).on()) {
            if (current != null) retireCurrent(mc, fadeOutTicks);
            if (track.isLobby()) lobbyGapTicks = LOBBY_GAP_TICKS;
            return;
        }
        var event = mc.getSoundManager().getSoundEvent(track.soundEvent().location());
        if (event == null || panelScene != null && event.getWeight() == 0) return;
        retireCurrent(mc, fadeOutTicks);
        BgmInstance next = new BgmInstance(track);
        current = next;
        currentTrack = track;
        currentTrackStartedAtMs = MenuMotion.nowMs();
        if (track.isLobby()) {
            lastLobbyTrack = track;
        }
        mc.getMusicManager().stopPlaying();
        mc.getSoundManager().play(next);
    }

    private static void fadeOutCurrent(int fadeTicks) {
        if (current != null) {
            current.beginFadeOut(fadeTicks);
            FADING.add(current);
            current = null;
            currentTrack = null;
            currentTrackStartedAtMs = 0L;
        }
    }

    private static void pruneFinished(Minecraft mc) {
        if (panelScene != null && current != null && current.stale(mc)) {
            // Resource/language reload can discard a stream before its first warm-up tick.
            stopStreams(mc);
        }
        if (current != null) {
            boolean done = current.isStopped()
                    || (current.ageTicks > ACTIVE_CHECK_WARMUP_TICKS && !mc.getSoundManager().isActive(current));
            if (done) {
                boolean naturalEnd = !current.fadingOut
                        && currentTrack != null
                        && (currentTrack.isLobby()
                                || currentTrack == Track.VICTORY
                                || currentTrack == Track.DEFEAT);
                current = null;
                currentTrack = null;
                currentTrackStartedAtMs = 0L;
                if (naturalEnd) {
                    lobbyGapTicks = LOBBY_GAP_TICKS;
                }
            }
        }
        Iterator<BgmInstance> it = FADING.iterator();
        while (it.hasNext()) {
            BgmInstance inst = it.next();
            if (inst.isStopped() || panelScene != null && inst.stale(mc)
                    || (inst.ageTicks > ACTIVE_CHECK_WARMUP_TICKS && !mc.getSoundManager().isActive(inst))) {
                it.remove();
            }
        }
    }

    private static void stopNow(Minecraft mc, BgmInstance inst) {
        inst.stopImmediately();
        if (mc != null && mc.getSoundManager() != null) {
            mc.getSoundManager().stop(inst);
        }
    }

    private static Option volume(Track track) {
        return track.isLobby() ? Option.LOBBY_BGM : Option.MATCH_BGM;
    }

    private static float targetGain(Track track) {
        float speech=com.myriad.game.intro.Trial.view()!=null && com.myriad.client.intro.TrialClient.speaking() ? .5f : 1f;
        if (InterfaceAudio.speaking()) speech *= .65f;
        return speech * track.baseGain * (Math.clamp(volume(track).value(), 0, 100) / 100.0f);
    }

    private static final class BgmInstance extends AbstractTickableSoundInstance {
        private final Track track;
        private final int fadeInTicks;
        private int ageTicks;
        private int fadeOutTotal;
        private int fadeOutElapsed;
        private float fadeFrom;
        private float mix;
        private boolean fadingOut;

        BgmInstance(Track track) {
            super(track.sound.get(), SoundSource.RECORDS, RandomSource.create());
            this.track = track;
            this.fadeInTicks = panelScene != null && panelScene != Scene.LOBBY
                    ? (MenuMotion.reducedMotion() ? 3 : FADE_IN_TICKS)
                    : (track.isLobby() ? LOBBY_FADE_IN_TICKS : FADE_IN_TICKS);
            this.looping = track.looping;
            this.delay = 0;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.relative = true;
            this.x = 0.0;
            this.y = 0.0;
            this.z = 0.0;
            this.pitch = 1.0f;
            this.mix = sceneGain();
            this.volume = Math.max(0.001f, mix * targetGain(track) / fadeInTicks);
        }

        private float sceneGain() {
            return panelScene != null && panelScene.track == track ? panelScene.gain : 1f;
        }

        private boolean stale(Minecraft mc) {
            return getSoundEvent() != null && getSoundEvent() != mc.getSoundManager().getSoundEvent(getIdentifier());
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        void beginFadeOut(int ticks) {
            if (!fadingOut) {
                fadeFrom = volume;
                fadingOut = true;
                fadeOutTotal = Math.max(1, ticks);
                fadeOutElapsed = 0;
            }
        }

        void stopImmediately() {
            this.stop();
        }

        @Override
        public void tick() {
            ageTicks++;
            if (SettingsAudio.playing() != null) {
                volume = 0;
                return;
            }
            // A playlist track can also be a panel ambience. Ease its level without restarting it.
            mix = Math.clamp(sceneGain(), mix - .125f, mix + .125f);
            float base = mix * targetGain(track);
            if (fadingOut) {
                fadeOutElapsed++;
                float remain = 1.0f - (float) fadeOutElapsed / fadeOutTotal;
                if (remain <= 0.0f) {
                    this.volume = 0.0f;
                    this.stop();
                    return;
                }
                this.volume = Math.min(fadeFrom, base) * remain;
                return;
            }
            if (base <= 0.0f) {
                this.volume = 0.0f;
                this.stop();
                return;
            }
            float fadeIn = Math.min(1.0f, (float) ageTicks / fadeInTicks);
            this.volume = Math.max(0.001f, base * fadeIn);
        }
    }
}
