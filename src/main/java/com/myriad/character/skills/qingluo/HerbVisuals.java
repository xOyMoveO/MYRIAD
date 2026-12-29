package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.game.lane.VisionSystem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.BEAM;
import static com.myriad.character.ability.AbilityVfxGeometry.BURST;
import static com.myriad.character.ability.AbilityVfxGeometry.CHARGE;
import static com.myriad.character.ability.AbilityVfxGeometry.SHIELD;

final class HerbVisuals {
    static final int RESTORATION = 201;

    private HerbVisuals() {}

    static void restoration(Cast cast, LivingEntity target, double radius) {
        AbilityVisuals.following(cast,BURST,target,radius,RESTORATION,10);
    }

    static void essence(Cast cast, int count) {
        AbilityVisuals.following(cast,CHARGE,cast.player,count,0,8);
    }

    static void beam(Cast cast, Vec3 from, Vec3 to, double width, int angle, int life) {
        AbilityVisuals.emit(cast, BEAM, from, to, width, angle, life, false);
    }

    static void targetBeam(Cast cast, LivingEntity target, Vec3 from, Vec3 to, double width, int angle, int life, int instance) {
        var packet = new AbilityVfxPayload(cast.player.getId(), -1, HerbVfxGeometry.THEME, cast.skill.index(),
                BEAM, from, to, (float) width, angle, life, cast.wallTime(), false, instance);
        // The owner and recipient already know the link. Third parties must see both endpoints,
        // including the remote bud for relay/rescue, even when training disables team fog.
        AbilityVisuals.broadcast(cast.player, packet, viewer -> viewer == cast.player || viewer == target
                || (VisionSystem.canSee(viewer, target) && viewer.hasLineOfSight(target)
                && VisionSystem.canSeePosition(viewer, from)
                && viewer.level().clip(new ClipContext(viewer.getEyePosition(), from, ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, viewer)).getType() == HitResult.Type.MISS));
    }

    static void burst(Cast cast, Vec3 at, double radius, int angle, int life) {
        AbilityVisuals.emit(cast, BURST, at, at.add(0, 0.25, 0), radius, angle, life, false);
    }

    static void followingRing(Cast cast, LivingEntity target, double radius, int angle, int life, int instance) {
        var packet = new AbilityVfxPayload(cast.player.getId(), target.getId(), HerbVfxGeometry.THEME, cast.skill.index(),
                SHIELD, target.position(), target.position().add(0, 1, 0), (float) radius, angle, life, cast.wallTime(), false, instance);
        AbilityVisuals.broadcast(cast.player, packet, viewer -> viewer == cast.player || viewer == target
                || (VisionSystem.canSee(viewer, target) && viewer.hasLineOfSight(target)));
    }

    static void dewClearSound(Cast cast) {
        cast.player.level().playSound(null, cast.player.getX(), cast.player.getY(), cast.player.getZ(),
                SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.PLAYERS, 0.45f, 1.5f);
    }

    static void heal(Cast cast, LivingEntity target, float amount, double radius) {
        float before = target.getHealth();
        cast.heal(target, amount);
        if (target.getHealth() > before) restoration(cast,target,radius);
    }
}
