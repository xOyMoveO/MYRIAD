package com.myriad.client.firstperson.heavy;

import com.myriad.character.skills.rivet.RivetVfx;
import com.myriad.character.skills.rivet.StationArmor;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.registry.ModSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;

import java.util.EnumMap;

/**
 * 铆钉客户端音效控制器：
 * 1) 管理蓄压、卷扬、固守阵地、破城冲锋四个可及时停止的循环音；
 * 2) 驱动本人默认电子提示音，并在万象设置独立开启 RIVET_CALLOUTS 时叠加中文短报；
 * 3) 在打断、死亡、换角、离界或暂停清理时立即停止全部循环音。
 */
public final class RivetClientAudio {
    public enum LoopKind { Q_CHARGE, TOW_WINCH, PROTOCOL_ZONE, BREACH_RUN }

    private static final EnumMap<LoopKind, ActiveLoop> LOOPS = new EnumMap<>(LoopKind.class);
    private static int prevRecovery;
    private static boolean prevFortified;
    private static boolean prevCrush;
    private static boolean prevHold;
    private static boolean prevRhythm;
    private static long breachRunUntil = Long.MIN_VALUE;
    private static Object connection;

    private RivetClientAudio() {}

    public static void playInspect() {
        playPersonal("mech_inspect", 0.55f, 1.0f);
    }

    public static void playLocalSwing(int cut) {
        playPersonal(cut == 2 ? "swing_heavy" : "hammer_swing", cut == 2 ? 0.65f : 0.48f, cut == 1 ? 1.06f : 1.0f);
    }

    public static void playCancel() {
        playPersonal("mech_cancel", 0.50f, 1.0f);
    }

    public static void onVfx(Minecraft mc, AbilityVfxPayload p) {
        if (mc == null || mc.player == null || p == null || p.theme() != RivetVfx.THEME) return;
        if (p.owner() != mc.player.getId()) return;
        long now = mc.level != null ? mc.level.getGameTime() : 0L;
        if (p.kind() == com.myriad.character.ability.AbilityVfxGeometry.CANCEL) {
            breachRunUntil = Long.MIN_VALUE;
            stopLoop(LoopKind.Q_CHARGE);
            stopLoop(LoopKind.TOW_WINCH);
            stopLoop(LoopKind.BREACH_RUN);
            return;
        }
        if (p.kind() == com.myriad.character.ability.AbilityVfxGeometry.TRAIL && p.variant() == 7) {
            breachRunUntil = now + 6;
        }
        if (p.kind() == com.myriad.character.ability.AbilityVfxGeometry.BURST) {
            int stage = (int) p.angle();
            if (stage == RivetVfx.PERFECT_ANCHOR_HIT || stage == RivetVfx.PRECISION_RHYTHM_HIT) {
                playPersonal("tone_perfect", 0.58f, 1.0f);
            } else if (stage == RivetVfx.BARRICADE_SHATTER || stage == RivetVfx.CHARGE_HIT) {
                breachRunUntil = Long.MIN_VALUE;
                stopLoop(LoopKind.BREACH_RUN);
            }
        }
    }

    public static void tick(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null
                || mc.getConnection() != connection
                || !ClientDataHolder.modEnabled()
                || !"rivet".equals(ClientDataHolder.characterId())
                || !mc.player.isAlive()
                || mc.player.isSpectator()) {
            reset();
            connection = mc == null ? null : mc.getConnection();
            return;
        }
        long now = mc.level.getGameTime();
        boolean stunned = ClientDataHolder.buffTicks("g1_stun") > 0;
        boolean qCharging = !stunned && ClientDataHolder.buffTicks("g1_rivet_q_charge") > 0;
        boolean towing = !stunned && ClientDataHolder.syncedCounter("g1_rivet_towing") > 0;
        boolean holdActive = ClientDataHolder.buffTicks("g1_rivet_hold_ticks") > 0;
        boolean breachRunning = !stunned && now <= breachRunUntil;

        syncLoop(mc, LoopKind.Q_CHARGE, qCharging, ModSounds.rivet("charge_loop"), 0.42f);
        syncLoop(mc, LoopKind.TOW_WINCH, towing, ModSounds.rivet("winch_loop"), 0.46f);
        syncLoop(mc, LoopKind.PROTOCOL_ZONE, holdActive, ModSounds.rivet("protocol_loop"), 0.34f);
        syncLoop(mc, LoopKind.BREACH_RUN, breachRunning, ModSounds.rivet("charge_run_loop"), 0.50f);

        int recovery = ClientDataHolder.buffTicks("g1_rivet_anchor_recovery");
        if (prevRecovery > 0 && recovery == 0 && ClientDataHolder.syncedCounter("g1_rivet_anchor_active") > 0) {
            playPersonal("tone_anchor_ready", 0.52f, 1.0f);
            if (ClientPreferences.Option.RIVET_CALLOUTS.on()) playPersonal("callout_anchor_ready", 0.72f, 1.0f);
        }
        prevRecovery = recovery;

        boolean fortified = StationArmor.Display.decode(ClientDataHolder.syncedCounter(StationArmor.Display.KEY)).fortified();
        if (!prevFortified && fortified) {
            playPersonal("tone_fortified", 0.55f, 1.0f);
            if (ClientPreferences.Option.RIVET_CALLOUTS.on()) playPersonal("callout_fortified", 0.72f, 1.0f);
        }
        prevFortified = fortified;

        boolean crush = ClientDataHolder.buffTicks("g1_rivet_shield_crush") > 0;
        if (!prevCrush && crush) {
            playPersonal("strut_crush_ready", 0.58f, 1.0f);
            if (ClientPreferences.Option.RIVET_CALLOUTS.on()) playPersonal("callout_crush_ready", 0.72f, 1.0f);
        }
        prevCrush = crush;

        if (!prevHold && holdActive) {
            if (ClientPreferences.Option.RIVET_CALLOUTS.on()) playPersonal("callout_protocol", 0.72f, 1.0f);
        }
        prevHold = holdActive;

        boolean rhythm = ClientDataHolder.buffTicks("g1_rivet_rhythm") > 0;
        if (!prevRhythm && rhythm) {
            playPersonal("overload_prime", 0.54f, 1.0f);
        }
        prevRhythm = rhythm;
    }

    public static void reset() {
        for (LoopKind kind : LoopKind.values()) {
            stopLoop(kind);
        }
        prevRecovery = 0;
        prevFortified = false;
        prevCrush = false;
        prevHold = false;
        prevRhythm = false;
        breachRunUntil = Long.MIN_VALUE;
    }

    public static int activeLoopCount() {
        int count = 0;
        for (ActiveLoop loop : LOOPS.values()) {
            if (loop != null && !loop.isStopped()) count++;
        }
        return count;
    }

    private static void syncLoop(Minecraft mc, LoopKind kind, boolean want, SoundEvent sound, float volume) {
        ActiveLoop existing = LOOPS.get(kind);
        if (!want) {
            if (existing != null) stopLoop(kind);
            return;
        }
        if (existing == null || existing.isStopped()) {
            ActiveLoop loop = new ActiveLoop(sound, volume);
            LOOPS.put(kind, loop);
            mc.getSoundManager().play(loop);
        }
    }

    private static void stopLoop(LoopKind kind) {
        ActiveLoop existing = LOOPS.remove(kind);
        if (existing != null) {
            existing.endNow();
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getSoundManager() != null) {
                mc.getSoundManager().stop(existing);
            }
        }
    }

    private static void playPersonal(String cue, float volume, float pitch) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getSoundManager() == null) return;
        mc.getSoundManager().play(SimpleSoundInstance.forUI(ModSounds.rivet(cue), pitch, volume));
    }

    private static final class ActiveLoop extends AbstractTickableSoundInstance {
        ActiveLoop(SoundEvent event, float volume) {
            super(event, SoundSource.PLAYERS, RandomSource.create());
            this.looping = true;
            this.delay = 0;
            this.volume = volume;
            this.pitch = 1.0f;
            this.relative = true;
        }

        void endNow() {
            this.stop();
        }

        @Override
        public void tick() {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()
                    || !ClientDataHolder.modEnabled() || !"rivet".equals(ClientDataHolder.characterId())) {
                this.stop();
            }
        }
    }
}
