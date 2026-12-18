package com.myriad.character.skills.fenjue;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.DamageCalc;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;

import static com.myriad.character.skills.fenjue.FurnaceHeat.*;

/** Owner receipts never spawn a world burst. Nearby observers only get visible sparks. */
public final class FurnaceFeedback {
    private static final int BASIC_CONTACT = 350;
    private FurnaceFeedback() {}

    private record ExtraHit(ServerPlayer owner, LivingEntity primary) {}
    private static final ThreadLocal<ExtraHit> EXTRA = new ThreadLocal<>();

    /** Only the primary target already heard the vanilla melee hit. Keep nearby victims audible. */
    static void bonusHit(AbilityRuntime.Cast cast, LivingEntity primary, float damage) {
        secondary(cast, primary, () -> cast.damage(primary, damage, DamageCalc.Kind.PHYSICAL, false));
    }

    public static void secondary(AbilityRuntime.Cast cast, LivingEntity primary, Runnable apply) {
        var previous = EXTRA.get();
        EXTRA.set(new ExtraHit(cast.player, primary));
        try {
            apply.run();
        } finally {
            if (previous == null) EXTRA.remove();
            else EXTRA.set(previous);
        }
    }

    public static boolean duplicateHurt(LivingEntity target, net.minecraft.world.damagesource.DamageSource source) {
        var hit = EXTRA.get();
        return hit != null && hit.primary == target && hit.owner == source.getEntity();
    }

    public static boolean contact(AbilityVfxPayload cue) {
        return cue.personal() && cue.theme() == 2 && cue.variant() == 0
                && cue.kind() == AbilityVfxGeometry.BURST && cue.angle() == BASIC_CONTACT;
    }

    static void hit(ServerPlayer p, boolean molten) {
        if (p.connection == null) return;
        var at = p.position();
        Packets.sendToPlayer(p, new AbilityVfxPayload(p.getId(), -1, 2, 0, AbilityVfxGeometry.BURST,
                at, at, molten ? 2 : 1, BASIC_CONTACT, 3, p.level().getGameTime(), true));
    }

    static void tone(ServerPlayer p, SoundEvent sound, float volume, float pitch) {
        if (p.connection != null) p.connection.send(new ClientboundSoundPacket(Holder.direct(sound),
                SoundSource.PLAYERS, p.getX(), p.getEyeY(), p.getZ(), volume, pitch, p.level().getGameTime()));
    }

    public static void cool(ServerPlayer caster) {
        tone(caster, SoundEvents.FIRE_EXTINGUISH, .17f, .92f);
    }

    static void transition(ServerPlayer p, int before, int after, boolean vent) {
        if (vent) {
            tone(p, SoundEvents.LAVA_EXTINGUISH, .45f, 1.35f);
        } else if (before != after) {
            switch (after) {
                case STATE_OVERHEAT -> tone(p, SoundEvents.ANVIL_LAND, .28f, .68f);
                case STATE_LOCKED_RED -> tone(p, SoundEvents.AMETHYST_BLOCK_CHIME, .55f, 1.6f);
                case STATE_RED_BLADE -> {
                    if (before == STATE_LOCKED_RED) tone(p, SoundEvents.AMETHYST_BLOCK_CHIME, .35f, .75f);
                    else tone(p, SoundEvents.FIRECHARGE_USE, .32f, 1.42f);
                }
                default -> tone(p, SoundEvents.FIRE_EXTINGUISH, .25f, before == STATE_OVERHEAT ? .6f : 1.65f);
            }
        }
    }

    static void sparks(ServerPlayer owner, LivingEntity target, ParticleOptions type, int count, double spread) {
        var at = target.getBoundingBox().getCenter();
        for (var viewer : owner.level().players()) {
            // The owner has a blade overlay. Body-height clouds intersect the first-person camera.
            if (viewer == target && target == owner && type != net.minecraft.core.particles.ParticleTypes.HAPPY_VILLAGER) continue;
            if (viewer.distanceToSqr(target) > 32 * 32 || !VisionSystem.canSee(viewer, owner)) continue;
            if (viewer != owner && !viewer.hasLineOfSight(owner)) continue;
            if (viewer != target && (!viewer.hasLineOfSight(target) || !VisionSystem.canSee(viewer, target)
                    || !VisionSystem.canSeePosition(viewer, at))) continue;
            owner.level().sendParticles(viewer, type, false, false, at.x, at.y, at.z,
                    count, spread, .22, spread, .018);
        }
    }
}
