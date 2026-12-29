package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Source and result cues share visibility rules. Only the actual flight/tether determines hits. */
final class SpiritCues {
    static final int MAIN = 0, MIRROR = 21, RETURN = 22, ECHO = 23;
    static final int SILENCE = 24, SLOW = 25, ROOT = 26, LOCK = 27, BELL = 28;

    static final int SUBFIELD = 31, CLEANSE = 32, OVERLAP = 33, LAND = 34, EXTENDED = 35, REFRESH = 36, ENTRY = 37;

    private SpiritCues() {}

    static boolean clear(ServerPlayer viewer, Vec3 at) {
        return viewer.level().clip(new ClipContext(viewer.getEyePosition(), at, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, viewer)).getType() == HitResult.Type.MISS;
    }

    static void start(Cast c, Vec3 at, Vec3 target, int source, LivingEntity anchor) {
        boolean main = source == MAIN;
        Vec3 dir = target.subtract(at).normalize();
        var cue = new AbilityVfxPayload(c.player.getId(), -1, 9, c.skill.index(), AbilityVfxGeometry.ARC,
                at, at.add(dir), main ? .44f : .27f, source, 6, c.wallTime(), false);
        AbilityVisuals.broadcast(c.player, cue, viewer -> clear(viewer, at)
                && (anchor == null || VisionSystem.canSee(viewer, anchor)));
        if (main || at.distanceToSqr(c.player.getEyePosition()) > 4) {
            tone(c, at, anchor, source == ECHO ? SoundEvents.AMETHYST_BLOCK_STEP : SoundEvents.AMETHYST_BLOCK_HIT,
                    main ? .66f : .42f, main ? 1.05f : 1.55f);
        }
    }

    static void tone(Cast c, Vec3 at, LivingEntity anchor, SoundEvent sound, float volume, float pitch) {
        for (ServerPlayer viewer : c.player.level().players()) {
            if (viewer.connection == null || viewer.distanceToSqr(at) > 256
                    || !VisionSystem.canSee(viewer, c.player) || !clear(viewer, at)
                    || anchor != null && !VisionSystem.canSee(viewer, anchor)) continue;
            viewer.connection.send(new ClientboundSoundPacket(Holder.direct(sound), SoundSource.PLAYERS,
                    at.x, at.y, at.z, volume, pitch, viewer.getRandom().nextLong()));
        }
    }
}
