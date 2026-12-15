package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.SkillTargets;
import com.myriad.game.lane.LaneMinionEntity;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.function.Consumer;

final class SpearCombat {
    private static final double RADIUS = .4;

    private SpearCombat() {}

    record Contact(LivingEntity target, Vec3 point, double distance) {}

    static Vec3 aimFlat(Cast c) {
        return Vec3.directionFromRotation(0, c.player.getYRot());
    }

    static Vec3 reach(Cast c, Vec3 from, Vec3 to) {
        return c.player.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, c.player)).getLocation();
    }

    static Vec3 blocker(net.minecraft.server.level.ServerPlayer p, Vec3 from, Vec3 end, double radius) {
        var ice=com.myriad.character.skills.hanze.IceBarriers.firstEnemyContact(p,from,end,radius);
        var barricade=com.myriad.character.skills.rivet.RivetBarricades.firstEnemyContact(p,from,end,radius);
        return ice==null || barricade!=null && barricade.distanceToSqr(from)<ice.distanceToSqr(from) ? barricade : ice;
    }

    static Vec3 limit(Cast c, Vec3 from, Vec3 end, double radius, boolean wave) {
        end=reach(c,from,end);
        var obstacle=blocker(c.player,from,end,radius);
        if (obstacle!=null) end=obstacle;
        if (wave) {
            var wind=com.myriad.combat.effect.WindWallSystem.firstEnemyHit(c.player,from,end);
            if (wind!=null) end=wind;
        }
        return end;
    }

    static Vec3 thrust(Cast c, Vec3 aim, double range, AbilityDamageFormula outer,
            boolean pierceMinions, Consumer<Contact> direct, LivingEntity body) {
        Vec3 from = c.player.getEyePosition().add(0, -.12, 0);
        Vec3 end = limit(c, from, from.add(aim.normalize().scale(range)),RADIUS,false);
        if (body != null && c.hero(body) && c.enemy(body)
                && blocker(c.player,from,body.getBoundingBox().getCenter(),RADIUS)==null
                && body.getBoundingBox().inflate(.16).intersects(c.player.getBoundingBox())) {
            end = body.getBoundingBox().getCenter();
            direct.accept(new Contact(body, end, 0));
        } else {
            Vec3 limit = end;
            var hits = c.player.level().getEntitiesOfClass(LivingEntity.class, new AABB(from, end).inflate(RADIUS),
                    target -> SkillTargets.enemy(c.player, target)).stream()
                    .map(target -> contact(c, target, from, limit))
                    .filter(java.util.Objects::nonNull)
                    .sorted(Comparator.comparingDouble(Contact::distance)).toList();
            for (var hit : hits) {
                if (pierceMinions && hit.target() instanceof LaneMinionEntity) {
                    if (c.damage(hit.target(), outer.value(c) * .5f, outer.kind()))
                        CenduVfx.impact(c, hit.target(), hit.point(), false);
                    continue;
                }
                direct.accept(hit);
                end = hit.point();
                break;
            }
        }
        Vec3 barricadeHit = com.myriad.character.skills.rivet.RivetBarricades.onSkillLine(c, from, end, RADIUS);
        if (barricadeHit != null && barricadeHit.distanceToSqr(from) < end.distanceToSqr(from)) {
            end = barricadeHit;
        }
        com.myriad.character.ability.AbilityRuntime.attackTrace(c.player, from, end, RADIUS);
        CenduVfx.thrust(c, from, end);
        sound(c, SoundEvents.TRIDENT_THROW.value(), .48f, 1.34f);
        return end;
    }

    static Vec3 pierceSpear(Cast c, Vec3 aim, double range, Consumer<Contact> onHit) {
        Vec3 from = c.player.getEyePosition().add(0, -.12, 0);
        Vec3 dir = aim.lengthSqr() < 1e-8 ? aimFlat(c) : aim.normalize();
        Vec3 end = limit(c, from, from.add(dir.scale(range)), RADIUS, false);
        final Vec3 traceEnd = end;
        var hits = c.player.level().getEntitiesOfClass(LivingEntity.class, new AABB(from, end).inflate(RADIUS),
                target -> SkillTargets.enemy(c.player, target)).stream()
                .map(target -> contact(c, target, from, traceEnd))
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparingDouble(Contact::distance)).toList();
        for (var hit : hits) {
            onHit.accept(hit);
        }
        Vec3 barricadeHit = com.myriad.character.skills.rivet.RivetBarricades.onSkillLine(c, from, end, RADIUS);
        if (barricadeHit != null && barricadeHit.distanceToSqr(from) < end.distanceToSqr(from)) {
            end = barricadeHit;
        }
        com.myriad.character.ability.AbilityRuntime.attackTrace(c.player, from, end, RADIUS);
        CenduVfx.thrust(c, from, end);
        sound(c, SoundEvents.TRIDENT_THROW.value(), .48f, 1.34f);
        return end;
    }

    static Vec3 pierceLine(Cast c, Vec3 from, Vec3 aim, double range, double radius, Consumer<Contact> onHit) {
        Vec3 dir = aim.lengthSqr() < 1e-8 ? aimFlat(c) : aim.normalize();
        Vec3 end = limit(c, from, from.add(dir.scale(range)),radius,true);
        com.myriad.character.ability.AbilityRuntime.attackTrace(c.player, from, end, radius);
        var hits = c.player.level().getEntitiesOfClass(LivingEntity.class, new AABB(from, end).inflate(radius),
                target -> SkillTargets.enemy(c.player, target)).stream()
                .map(target -> contact(c, target, from, end, radius))
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparingDouble(Contact::distance)).toList();
        for (var hit : hits) {
            onHit.accept(hit);
        }
        return end;
    }

    private static Contact contact(Cast c, LivingEntity target, Vec3 from, Vec3 end) {
        return contact(c, target, from, end, RADIUS);
    }

    private static Contact contact(Cast c, LivingEntity target, Vec3 from, Vec3 end, double radius) {
        var box = target.getBoundingBox();
        Vec3 hit = TideRange.surface(c.player,box,from,end,radius);
        if (hit!=null && blocker(c.player,from,hit,radius)!=null) return null;
        return hit == null ? null : new Contact(target, hit, hit.distanceTo(from));
    }

    static boolean hit(Cast c, LivingEntity target, AbilityDamageFormula formula, boolean tip) {
        return hit(c, new Contact(target, target.getBoundingBox().getCenter(), 0), formula, tip);
    }

    static boolean hit(Cast c, Contact hit, AbilityDamageFormula formula, boolean tip) {
        return hit(c,hit,formula,tip ? TideRange.Zone.TIP : TideRange.Zone.SHAFT);
    }

    static boolean hit(Cast c, Contact hit, AbilityDamageFormula formula, TideRange.Zone zone) {
        return hit(c, hit, formula.value(c), formula.kind(), zone);
    }

    static boolean hit(Cast c, Contact hit, float amount, com.myriad.combat.DamageCalc.Kind kind, TideRange.Zone zone) {
        LivingEntity target=hit.target();
        float scaled = amount * KeepDistance.damageMultiplier(c.player, zone);
        if (!c.damage(target, scaled, kind)) return false;
        CenduVfx.contact(c,target,hit.point(),zone,false);

        return true;
    }

    static void sound(Cast c, SoundEvent event, float volume, float pitch) {
        sound(c, event, volume, pitch, c.skill.index() == 0);
    }

    static void sound(Cast c, SoundEvent event, float volume, float pitch, boolean personal) {
        var owner = c.player;
        var at = owner.getEyePosition();
        var sound = net.minecraft.core.Holder.direct(event);
        long seed = owner.getRandom().nextLong();
        if (owner.connection != null) {
            owner.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                    sound, SoundSource.PLAYERS, at.x, at.y, at.z, volume, pitch, seed));
        }
        if (personal) return;
        for (var viewer : owner.level().players()) {
            if (viewer == owner || viewer.distanceToSqr(owner) > 256 || owner.isInvisibleTo(viewer)
                    || !com.myriad.game.lane.VisionSystem.canSee(viewer, owner)) continue;
            float gain = viewer.distanceToSqr(owner) > 64 ? .38f : .65f;
            viewer.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                    sound, SoundSource.PLAYERS, at.x, at.y, at.z, volume * gain, pitch, seed));
        }
    }
}
