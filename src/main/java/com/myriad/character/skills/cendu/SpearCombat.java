package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.SkillTargets;
import com.myriad.game.LaneSystem;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.function.BiConsumer;

final class SpearCombat {
    private static final double RADIUS = .4;

    private SpearCombat() {}

    private record Contact(LivingEntity target, Vec3 point, double distance) {}

    static Vec3 aimFlat(Cast c) {
        return Vec3.directionFromRotation(0, c.player.getYRot());
    }

    static Vec3 reach(Cast c, Vec3 from, Vec3 to) {
        return c.player.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, c.player)).getLocation();
    }

    static void thrust(Cast c, Vec3 aim, double range, AbilityDamageFormula outer,
            boolean pierceMinions, BiConsumer<LivingEntity, Double> direct, LivingEntity body) {
        Vec3 from = c.player.getEyePosition().add(0, -.12, 0);
        Vec3 end = reach(c, from, from.add(aim.scale(range)));
        if (body != null && c.hero(body) && c.enemy(body)
                && body.getBoundingBox().inflate(.16).intersects(c.player.getBoundingBox())) {
            direct.accept(body, 0.0);
            end = body.getBoundingBox().getCenter();
        } else {
            Vec3 limit = end;
            var hits = c.player.level().getEntitiesOfClass(LivingEntity.class, new AABB(from, end).inflate(RADIUS),
                    target -> SkillTargets.enemy(c.player, target)).stream()
                    .map(target -> contact(c, target, from, limit))
                    .filter(java.util.Objects::nonNull)
                    .sorted(Comparator.comparingDouble(Contact::distance)).toList();
            for (var hit : hits) {
                if (pierceMinions && LaneSystem.isManaged(hit.target())) {
                    c.damage(hit.target(), outer.value(c) * .5f, outer.kind());
                    continue;
                }
                direct.accept(hit.target(), hit.distance());
                end = hit.point();
                break;
            }
        }
        AbilityVisuals.beam(c, from, end, .12);
        sound(c, SoundEvents.TRIDENT_THROW.value(), .48f, 1.34f);
    }

    private static Contact contact(Cast c, LivingEntity target, Vec3 from, Vec3 end) {
        var box = target.getBoundingBox();
        Vec3 hit = box.inflate(RADIUS).contains(from) && c.player.hasLineOfSight(target) ? from
                : AbilityTargeting.unobstructedHit(c.player, box, from, end, RADIUS).orElse(null);
        return hit == null ? null : new Contact(target, hit, hit.distanceTo(from));
    }

    static boolean hit(Cast c, LivingEntity target, AbilityDamageFormula formula, boolean tip) {
        if (!c.damage(target, formula.value(c), formula.kind())) return false;
        var center = target.getBoundingBox().getCenter();
        AbilityVisuals.burst(c, center.add(0, -.6, 0), tip ? .38 : .24);
        sound(c, tip ? SoundEvents.TRIDENT_HIT : SoundEvents.PLAYER_ATTACK_WEAK, .43f, tip ? 1.52f : .95f);
        return true;
    }

    static void sound(Cast c, SoundEvent event, float volume, float pitch) {
        c.player.level().playSound(null, c.player.blockPosition(), event, SoundSource.PLAYERS, volume, pitch);
    }
}
