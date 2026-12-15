package com.myriad.client;

import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.game.GameManager;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

/**
 * 客户端专属对局 BGM 控制器：
 * <ul>
 *   <li>选人阶段（队列 {@code DraftScreen} 与旧版 {@code PickScreen}）：循环播放英雄选择 BGM；</li>
 *   <li>全员锁角进入 10 秒泉水准备期并衔接正式开战：单次播放「开局等待 · 开战鸣鼓」，跨开战无缝延续；</li>
 *   <li>对局结算收到权威胜负结果：按本机玩家阵营播放「对战胜利 · 凯旋」或「对战失败 · 败阵」；</li>
 *   <li>重开、进入训练场、关闭模组或断线时平滑淡出/立即停止，播放期间压制原版随机音乐。</li>
 * </ul>
 */
public final class MatchBgm {
    public enum Track {
        HERO_SELECT(ModSounds.BGM_HERO_SELECT, true, 0.78f),
        MATCH_START(ModSounds.BGM_MATCH_START, false, 0.85f),
        VICTORY(ModSounds.BGM_MATCH_VICTORY, false, 0.85f),
        DEFEAT(ModSounds.BGM_MATCH_DEFEAT, false, 0.85f);

        private final Supplier<SoundEvent> sound;
        private final boolean looping;
        private final float baseGain;

        Track(Supplier<SoundEvent> sound, boolean looping, float baseGain) {
            this.sound = sound;
            this.looping = looping;
            this.baseGain = baseGain;
        }
    }

    private static final int FADE_IN_TICKS = 8;
    private static final int CROSSFADE_OUT_TICKS = 16;
    private static final int STOP_FADE_TICKS = 12;
    private static final int START_GRACE_TICKS = 40;
    private static final int ACTIVE_CHECK_WARMUP_TICKS = 8;

    private static final List<BgmInstance> FADING = new ArrayList<>();
    private static BgmInstance current;
    private static Track currentTrack;
    private static Object lastConnection;
    private static boolean matchStartPlayed;
    private static boolean pendingMatchStart;
    private static Track pendingOutcome;
    private static int matchStartGraceTicks;

    private MatchBgm() {}

    public static void onMatchStarted() {
        pendingOutcome = null;
        pendingMatchStart = true;
        matchStartGraceTicks = START_GRACE_TICKS;
    }

    public static void onMatchResults(MatchResultsPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) return;
        Track outcome = resolveOutcome(payload, mc.player.getGameProfile().name(), mc.player.getName().getString());
        pendingMatchStart = false;
        matchStartPlayed = false;
        matchStartGraceTicks = 0;
        if (outcome != null) {
            pendingOutcome = outcome;
        } else {
            fadeOutCurrent(STOP_FADE_TICKS);
        }
    }

    public static void fadeOutAndClear() {
        pendingMatchStart = false;
        pendingOutcome = null;
        matchStartPlayed = false;
        matchStartGraceTicks = 0;
        fadeOutCurrent(STOP_FADE_TICKS);
    }

    public static void reset() {
        Minecraft mc = Minecraft.getInstance();
        if (current != null) {
            stopNow(mc, current);
            current = null;
            currentTrack = null;
        }
        for (BgmInstance inst : FADING) {
            stopNow(mc, inst);
        }
        FADING.clear();
        pendingMatchStart = false;
        pendingOutcome = null;
        matchStartPlayed = false;
        matchStartGraceTicks = 0;
    }

    public static void tick(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null
                || mc.getConnection() != lastConnection
                || !ClientDataHolder.modEnabled()) {
            reset();
            lastConnection = mc == null ? null : mc.getConnection();
            return;
        }

        pruneFinished(mc);

        boolean muted = Option.MATCH_BGM.value() <= 0;
        if (muted) {
            pendingMatchStart = false;
            pendingOutcome = null;
            if (current != null) fadeOutCurrent(6);
            return;
        }

        var pick = ClientDataHolder.pickState();
        boolean drafting = LobbyClient.drafting()
                || (pick != null && pick.state() == 0 && pick.countdownTick() < 0);
        boolean preparing = LobbyClient.preparationSeconds() >= 0
                || (pick != null && pick.countdownTick() >= 0);
        boolean training = ClientDataHolder.isTraining();
        boolean inMatch = ClientDataHolder.phase() == GameManager.Phase.PLAYING && !training;

        if (preparing) {
            matchStartGraceTicks = START_GRACE_TICKS;
        } else if (matchStartGraceTicks > 0) {
            matchStartGraceTicks--;
        }

        if (drafting) {
            pendingOutcome = null;
            pendingMatchStart = false;
            matchStartPlayed = false;
            matchStartGraceTicks = 0;
            ensurePlaying(mc, Track.HERO_SELECT, CROSSFADE_OUT_TICKS);
        } else if (preparing || pendingMatchStart) {
            pendingOutcome = null;
            pendingMatchStart = false;
            if (!matchStartPlayed) {
                matchStartPlayed = true;
                crossfadeTo(mc, Track.MATCH_START, CROSSFADE_OUT_TICKS);
            }
        } else if (pendingOutcome != null) {
            Track outcome = pendingOutcome;
            pendingOutcome = null;
            if (!training) {
                crossfadeTo(mc, outcome, STOP_FADE_TICKS);
            }
        } else if (inMatch || matchStartGraceTicks > 0) {
            // 正式开战后让「开局等待 · 开战鸣鼓」自然播完，不再重复触发，同时停止残留的选人/结算曲。
            if (currentTrack != null && currentTrack != Track.MATCH_START) {
                fadeOutCurrent(STOP_FADE_TICKS);
            }
        } else {
            matchStartPlayed = false;
            if (training) {
                fadeOutCurrent(STOP_FADE_TICKS);
            } else if (currentTrack == Track.HERO_SELECT || currentTrack == Track.MATCH_START) {
                fadeOutCurrent(STOP_FADE_TICKS);
            }
        }

        if (current != null && !current.isStopped()) {
            mc.getMusicManager().stopPlaying();
        }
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
            return;
        }
        crossfadeTo(mc, track, fadeOutTicks);
    }

    private static void crossfadeTo(Minecraft mc, Track track, int fadeOutTicks) {
        fadeOutCurrent(fadeOutTicks);
        BgmInstance next = new BgmInstance(track);
        current = next;
        currentTrack = track;
        mc.getMusicManager().stopPlaying();
        mc.getSoundManager().play(next);
    }

    private static void fadeOutCurrent(int fadeTicks) {
        if (current != null) {
            current.beginFadeOut(fadeTicks);
            FADING.add(current);
            current = null;
            currentTrack = null;
        }
    }

    private static void pruneFinished(Minecraft mc) {
        if (current != null) {
            boolean done = current.isStopped()
                    || (current.ageTicks > ACTIVE_CHECK_WARMUP_TICKS && !mc.getSoundManager().isActive(current));
            if (done) {
                current = null;
                currentTrack = null;
            }
        }
        Iterator<BgmInstance> it = FADING.iterator();
        while (it.hasNext()) {
            BgmInstance inst = it.next();
            if (inst.isStopped()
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

    private static float targetGain(Track track) {
        return track.baseGain * (Math.clamp(Option.MATCH_BGM.value(), 0, 100) / 100.0f);
    }

    private static final class BgmInstance extends AbstractTickableSoundInstance {
        private final Track track;
        private int ageTicks;
        private int fadeOutTotal;
        private int fadeOutElapsed;
        private boolean fadingOut;

        BgmInstance(Track track) {
            super(track.sound.get(), SoundSource.RECORDS, RandomSource.create());
            this.track = track;
            this.looping = track.looping;
            this.delay = 0;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.relative = true;
            this.x = 0.0;
            this.y = 0.0;
            this.z = 0.0;
            this.pitch = 1.0f;
            this.volume = Math.max(0.001f, targetGain(track) / FADE_IN_TICKS);
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        void beginFadeOut(int ticks) {
            if (!fadingOut) {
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
            float base = targetGain(track);
            if (fadingOut) {
                fadeOutElapsed++;
                float remain = 1.0f - (float) fadeOutElapsed / fadeOutTotal;
                if (remain <= 0.0f) {
                    this.volume = 0.0f;
                    this.stop();
                    return;
                }
                this.volume = Math.max(0.001f, base * remain);
                return;
            }
            if (base <= 0.0f) {
                this.volume = 0.0f;
                this.stop();
                return;
            }
            float fadeIn = Math.min(1.0f, (float) ageTicks / FADE_IN_TICKS);
            this.volume = Math.max(0.001f, base * fadeIn);
        }
    }
}
