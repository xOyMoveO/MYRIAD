package com.myriad.character.skills.jie;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.player.PlayerDataProvider;
import java.util.Comparator;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

final class MoonHook extends JieRework.Art {
    static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(45, 26, .55f);
    MoonHook(Definition def) { super(def); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE); }

    @Override public void release(Cast c) {
        var state = JieState.of(c.player);
        state.casting = true;
        var dir = c.forward(1);
        c.actionLater(5, () -> {
            state.casting = false;
            if (c.data.getBuff("g1_stun") > 0) return;
            var origin = c.player.position();
            AbilityVisuals.arc(c, origin, 4.5, 16);
            c.enemies(origin, 5).stream().filter(t -> {
                var delta = t.position().subtract(origin);
                double projection = delta.dot(dir);
                return projection >= 0 && delta.horizontalDistance() <= 4.5
                        && Math.abs(delta.x * dir.z - delta.z * dir.x) <= .45 + t.getBbWidth() / 2;
            }).min(Comparator.comparingDouble(t -> t.distanceToSqr(origin))).ifPresent(t -> catchTarget(c, t));
        });
    }

    private static void catchTarget(Cast c, LivingEntity t) {
        var delta = c.player.position().subtract(t.position()).multiply(1, 0, 1);
        double distance = delta.length();
        float damage = DAMAGE.value(c) * (distance >= 3.5 ? 1.2f : 1);
        // Unmanaged training targets may lose health without a hero combat receipt.
        float before = t.getHealth();
        boolean hit = c.damageRapid(t, damage, DamageCalc.Kind.PHYSICAL) || t.getHealth() < before;
        if (!hit || !t.isAlive() || distance <= 2.5) return;
        if (t instanceof ServerPlayer target) {
            var data = PlayerDataProvider.get(target);
            if (data.getBuff("g1_unstoppable") > 0 || data.getBuff("g1_control_immune") > 0) return;
        }
        if (!KnockbackBuffer.allow(t)) return;
        var room=SolitarySky.layer(c.player);
        var step = delta.normalize().scale(Math.min(1.5, distance - 2.5) / 4);
        c.repeat(4, 1, tick -> {
            if (SolitarySky.layer(c.player)!=room || !t.isAlive() || !c.enemy(t) || !SolitarySky.inside(t,t.position().add(step))) return;
            var next = t.position().add(step);
            if (t.level().noCollision(t, t.getBoundingBox().move(step)))
                t.teleportTo(next.x, next.y, next.z);
        });
    }
}
