package com.myriad.game.ai.tactics;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.game.GameManager;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer.TrackedEnemy;
import com.myriad.game.lane.VisionSystem;
import java.util.UUID;
import net.minecraft.world.effect.MobEffects;

/** A seat may occasionally fire just short of an observed opponent. Never changes projectile reach. */
final class AiPressureShot {
    private static final double MARGIN = 1.25;
    private static final int INTERVAL = 60;
    private long nextShot = Long.MIN_VALUE;

    boolean ready(AiObservation obs, TrackedEnemy target, AiMicroEngine.Decision micro,
            AiMacroPlanner.Directive directive, double reach, long now) {
        if (now < nextShot || target == null || !target.isCurrentlyVisible() || !target.hasLineOfSight
                || target.lastKnownHp <= 0 || micro == null || !target.id.equals(micro.focusEnemyId())
                || micro.protectConcealment() || micro.blindCastOpportunity() || micro.protectAllyId() != null
                || micro.stance() != AiMicroEngine.Stance.POKE && micro.stance() != AiMicroEngine.Stance.ENGAGE) {
            return false;
        }
        switch (directive) {
            case HOLD_MID_LANE, PUSH_TOWER, PUSH_CRYSTAL, DEFEND_BASE -> {}
            default -> { return false; }
        }
        var self = obs.self();
        double distance = self.pos().distanceTo(target.lastKnownPos);
        return reach > 0 && distance > reach && distance <= reach + MARGIN
                && self.alive() && self.hpRatio() >= .45f && !self.inOwnFountain() && self.currentBrushId() == null
                && !self.isCrowdControlled() && !self.casting() && !self.dashing()
                && !obs.nearDanger(self.pos(), 1) && !AiHeroCombatRouter.isThreatIncomingAtSelf(obs, now);
    }

    /** A live sight check may veto the delayed choice. Never use live coordinates to aim. */
    static boolean canRelease(ServerPlayer player, UUID targetId) {
        if (player.isInvisible() || player.hasEffect(MobEffects.INVISIBILITY)
                || VisionSystem.brushAt(player.position()) != null) return false;
        var target = AiMatchRuntime.resolveHero(player.level().getServer(), targetId);
        if (target == null || !VisionSystem.canLock(player, target)
                || !VisionSystem.tactical(player) && target.hasEffect(MobEffects.INVISIBILITY)) return false;
        var manager = GameManager.get();
        var ally = manager.factionOf(player);
        var enemy = manager.factionOf(target);
        return ally != null && enemy != null && ally != enemy;
    }

    void fired(ServerPlayer player, long now) {
        AiMatchTelemetry.recordPressureShot(player.getUUID());
        nextShot = now + INTERVAL;
    }

    void reset() {
        nextShot = Long.MIN_VALUE;
    }
}
