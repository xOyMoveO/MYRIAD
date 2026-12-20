package com.myriad.character.skills.chixiao;

import com.myriad.game.lane.VisionSystem;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * 赤霄音频参数与主动削盾提示音：
 * - 空挥风声参数供第一人称重刀挥击复用（低频沉重风声，区分于普通轻刃）；
 * - 主动削盾仅在实际击碎护盾（>0）时发出，区分“部分削盾”与“全破”，不与普通碰盾吸收混用。
 */
public final class ChixiaoAudio {
    public static final float SWING_VOLUME = 0.36f;
    public static final float SWING_PITCH = 0.72f;
    public static final float SHATTER_PARTIAL_VOLUME = 0.50f;
    public static final float SHATTER_PARTIAL_PITCH = 1.25f;
    public static final float SHATTER_FULL_VOLUME = 0.70f;
    public static final float SHATTER_FULL_PITCH = 0.85f;
    private static final double RANGE_SQ = 32.0 * 32.0;

    private ChixiaoAudio() {}

    public static void shieldShatter(ServerPlayer attacker, LivingEntity target, float shattered, boolean fullBreak) {
        if (target == null || shattered <= 0.001f || target.level().isClientSide()) return;
        Holder<SoundEvent> sound = fullBreak ? SoundEvents.SHIELD_BREAK : Holder.direct(SoundEvents.GRINDSTONE_USE);
        float volume = fullBreak ? SHATTER_FULL_VOLUME : SHATTER_PARTIAL_VOLUME;
        float pitch = fullBreak ? SHATTER_FULL_PITCH : SHATTER_PARTIAL_PITCH;
        long seed = target.getRandom().nextLong();
        double x = target.getX(), y = target.getEyeY(), z = target.getZ();

        if (attacker != null && attacker.connection != null) {
            attacker.connection.send(new ClientboundSoundPacket(sound, SoundSource.PLAYERS,
                    x, y, z, volume, pitch, seed));
        }
        for (var viewer : target.level().players()) {
            if (!(viewer instanceof ServerPlayer sp) || sp == attacker || sp.connection == null) continue;
            if (sp.distanceToSqr(target) > RANGE_SQ) continue;
            if (!VisionSystem.canSee(sp, target) || !sp.hasLineOfSight(target)) continue;
            float gain = sp.distanceToSqr(target) > 64.0 ? 0.55f : 0.85f;
            sp.connection.send(new ClientboundSoundPacket(sound, SoundSource.PLAYERS,
                    x, y, z, volume * gain, pitch, seed));
        }
    }
}
