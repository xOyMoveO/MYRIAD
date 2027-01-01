package com.myriad.character.skills.jie;

import com.myriad.game.duel.DuelClock;
import com.myriad.network.payload.WeaponPosePayload.Move;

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
import java.util.List;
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

    public static int remaining(ServerPlayer p) {
        var s = JieState.find(p);
        return s == null ? 0 : Math.max(0, (int) Math.ceil(s.recovery));
    }

    public static int total(ServerPlayer p) {
        var s = JieState.find(p);
        if (s != null && s.recoveryTotal > 0) return s.recoveryTotal;
        return Math.max(1, (int) Math.ceil(20 / Math.max(.1, p.getAttributeValue(ModAttributes.ATTACK_SPEED))));
    }

    static void refresh(ServerPlayer p) {
        var s = JieState.find(p);
        if (s != null) s.recovery = 0;
        com.myriad.combat.VanillaMeleeAttack.resetAttackRecovery(p);
        com.myriad.network.payload.UiFeedbackPayload.restoreMeleeRecovery(p);
        PlayerDataProvider.syncToClient(p);
    }

    public static void swing(ServerPlayer p) {
        if (!p.getMainHandItem().is(ModItems.QUEYUE.get()) || !AbilityRuntime.valid(p)
                || JieState.busy(p)) return;
        var state = JieState.of(p);
        long now = DuelClock.now(p);
        if (state.recovery > 0) return;
        var c = AbilityRuntime.context(p, FirstGroupSkills.node("jie", 2));
        int step = now < state.comboUntil ? state.step + 1 : 1;
        boolean empowered = now < state.crescentUntil;
        // Air swings still reveal Jie. Only a valid melee cut or a fired wave spends the attack.
        com.myriad.combat.BasicAttackSystem.released(p);
        boolean wave = RiftBarrier.active(p);
        double reach = empowered ? 4.5 : 3.5;
        double angle = empowered ? 150 : step == 3 ? 130 : 100;
        Vec3 origin = p.position(), facing = c.forward(1);
        var candidates = wave ? List.<LivingEntity>of() : meleeTargets(p, origin, facing, reach, angle, empowered);
        if (!wave && candidates.isEmpty()) return;

        state.crescentUntil = 0;
        state.step = step % 3;
        state.comboUntil = now + 40;
        int interval = Math.max(1, (int) Math.ceil(20 / Math.max(.1, p.getAttributeValue(ModAttributes.ATTACK_SPEED))));
        state.recovery = interval;
        state.recoveryTotal = interval;
        p.resetAttackStrengthTicker();
        com.myriad.network.payload.UiFeedbackPayload.startMeleeRecovery(p);
        c.data.setBuff("jie_crescent", 0);
        c.data.setBuff("jie_third", state.step == 2 ? 40 : 0);
        if (wave) {
            RiftBarrier.launchWave(p, step, empowered);
            PlayerDataProvider.syncToClient(p);
            return;
        }
        candidates.sort(Comparator.<LivingEntity>comparingDouble(t ->
                -t.position().subtract(origin).multiply(1, 0, 1).normalize().dot(facing)).thenComparingDouble(t -> t.distanceToSqr(p)));
        p.swing(InteractionHand.MAIN_HAND, p.getMainHandItem().getAttackAnimation(), true);
        AbilityVisuals.arc(c, origin, reach, angle);
        if (empowered) {
            AbilityVisuals.emit(c, 5, origin.add(0, .95, 0), origin.add(facing.scale(reach)).add(0, .95, 0), .75, 0, 8, false);
        }
        JieAudio.pose(p,empowered ? Move.FINAL : step==1 ? Move.FIRST : step==2 ? Move.SECOND : Move.THIRD,12);
        JieAudio.play(p, empowered?"tear":step==2?"rise":"swing",empowered?.68f:step==3?.58f:.48f,step==3?.86f:1f);
        boolean impact=false;
        for (var t : candidates) {
            double distance = t.position().subtract(origin).horizontalDistance();
            float raw = (float)(c.totalPhysicalAttack * multiplier(step, empowered, distance));
            float health=t.getHealth(), shield=com.myriad.player.ModShieldSystem.value(t);
            com.myriad.combat.IncomingDamage.melee(p, t, () -> DamageCalc.dealPhysicalBladeHit(p, t, raw));
            if (!impact && (t.getHealth()<health || com.myriad.player.ModShieldSystem.value(t)<shield)) {
                impact=true;
                JieAudio.contact(p,empowered?85:distance<2?45:65);
                JieAudio.play(p,"hit",empowered?.66f:step==3?.56f:.48f,empowered?1.06f:step==3?.94f:1.02f);
                AbilityVisuals.burst(c,t.position().add(0,.88,0),empowered?1.45:step==3?1.0:.78);
            }
            if (!empowered) break;
        }
        PlayerDataProvider.syncToClient(p);
    }

    private static List<LivingEntity> meleeTargets(ServerPlayer p, Vec3 origin, Vec3 facing,
            double reach, double angle, boolean empowered) {
        double limit = Math.cos(Math.toRadians(angle / 2));
        var candidates = p.level().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(reach, 1, reach),
                t -> t != p && t.isAlive() && !t.isSpectator() && !JieState.hiddenFromLock(t) && SkillTargets.hostile(p, t)
                        && p.hasLineOfSight(t) && (VisionSystem.tactical(p) && empowered || VisionSystem.canLock(p, t)));
        candidates.removeIf(t -> {
            var delta = t.position().subtract(origin).multiply(1, 0, 1);
            return delta.lengthSqr() > reach * reach || delta.lengthSqr() > .001 && delta.normalize().dot(facing) < limit;
        });
        return candidates;
    }
}
