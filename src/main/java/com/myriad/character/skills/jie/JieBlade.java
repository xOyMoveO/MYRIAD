package com.myriad.character.skills.jie;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.SkillTargets;
import com.myriad.game.lane.VisionSystem;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import com.myriad.registry.ModItems;
import java.util.Comparator;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

public final class JieBlade {
    private JieBlade() {}

    public static double multiplier(int step, boolean empowered, double distance) {
        if (distance > (empowered ? 4.5 : 3.5)) return 0;
        double edge = distance < 2 ? .60 : step == 3 ? 1.15 : 1;
        return edge * (empowered ? 1.30 : 1);
    }

    public static void swing(ServerPlayer p) {
        if (!p.getMainHandItem().is(ModItems.QUEYUE.get()) || !AbilityRuntime.valid(p)
                || JieState.busy(p)) return;
        var state = JieState.of(p);
        long now = p.level().getGameTime();
        if (state.recovery > 0) return;
        var c = AbilityRuntime.context(p, FirstGroupSkills.node("jie", 2));
        int step = now < state.comboUntil ? state.step + 1 : 1;
        boolean empowered = now < state.crescentUntil;
        state.crescentUntil = 0;
        state.step = step % 3;
        state.comboUntil = now + 40;
        state.recovery = Math.ceil(20 / Math.max(.1, p.getAttributeValue(ModAttributes.ATTACK_SPEED)));
        c.data.setBuff("jie_crescent", 0);
        c.data.setBuff("jie_third", state.step == 2 ? 40 : 0);
        double reach = empowered ? 4.5 : 3.5;
        double angle = empowered ? 150 : step == 3 ? 130 : 100;
        Vec3 origin = p.position(), facing = c.forward(1);
        double limit = Math.cos(Math.toRadians(angle / 2));
        var candidates = p.level().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(reach, 1, reach),
                t -> t != p && t.isAlive() && !t.isSpectator() && !JieState.hiddenFromLock(t) && SkillTargets.hostile(p, t)
                        && p.hasLineOfSight(t) && VisionSystem.canSee(p, t) && !t.isInvisibleTo(p));
        candidates.removeIf(t -> {
            var delta = t.position().subtract(origin).multiply(1, 0, 1);
            return delta.lengthSqr() > reach * reach || delta.lengthSqr() > .001 && delta.normalize().dot(facing) < limit;
        });
        candidates.sort(Comparator.<LivingEntity>comparingDouble(t ->
                -t.position().subtract(origin).multiply(1, 0, 1).normalize().dot(facing)).thenComparingDouble(t -> t.distanceToSqr(p)));
        p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), true);
        AbilityVisuals.arc(c, origin, reach, angle);
        for (var t : candidates) {
            double distance = t.position().subtract(origin).horizontalDistance();
            float raw = (float)(c.totalPhysicalAttack * multiplier(step, empowered, distance));
            DamageCalc.dealPhysicalBladeHit(p, t, raw);
            if (!empowered) break;
        }
        PlayerDataProvider.syncToClient(p);
    }
}
