package com.myriad.game.ai.engine;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation.CampView;
import com.myriad.game.arena.CherryRiftAttackTiming;
import com.myriad.game.arena.MonsterType;
import net.minecraft.world.phys.Vec3;

/** Adjust the walk goal only. The combat router still has to aim and land every attack. */
final class AiCampFootwork {
    private AiCampFootwork() {}

    static Vec3 steer(ServerPlayer player, AiObservation obs, Vec3 goal, AiNavigator navigator,
                      AiDifficulty tier, long now) {
        var self = obs.self();
        if (goal == null || self.isCrowdControlled() || self.dashing() || self.casting()) return goal;
        Vec3 here = self.pos();
        CampView target = null;
        double closest = 12 * 12;
        for (var camp : obs.camps()) {
            if (!camp.alive() || camp.entityId() == null || camp.pos().distanceToSqr(goal) > 10 * 10) continue;
            double distance = here.distanceToSqr(camp.pos());
            if (distance < closest) { closest = distance; target = camp; }
        }
        if (target == null || !AiPerceptionBuilder.clearRay(player.level(), player, target.pos().add(0, .55, 0)))
            return goal;
        Vec3 step = spacing(obs, target, tier);
        if (step == null || obs.nearDanger(step, .8) || obs.unsafeDash(step)) return goal;
        return navigator.canEvade(player, obs, here, step, now) ? step : goal;
    }

    static Vec3 spacing(AiObservation obs, CampView camp, AiDifficulty tier) {
        var type = MonsterType.byId(camp.typeId());
        if (type == null || type.cherryModel() == null || !camp.alive() || camp.entityId() == null) return null;
        var self = obs.self();
        Vec3 here = self.pos();
        Vec3 away = here.subtract(camp.pos()).multiply(1, 0, 1);
        double gap = away.length();
        boolean ranged = self.role().isRanged();
        double reach = type.getAttackRange() + (camp.riftCrab() ? .8 : .3);
        var clip = CherryRiftAttackTiming.forType(type);
        boolean windup = camp.attackProgress() >= 0 && camp.attackProgress() * clip.duration() < clip.hit();
        // A delayed warning may arrive after contact. Keep room before the next swing as well.
        double spacing = ranged ? switch (tier) { case EASY -> 4.5; case NORMAL -> 6; case HARD -> 7; }
                : camp.riftCrab() ? 3.9 : 2.55;
        if (windup) spacing = Math.max(spacing, reach + 1.1);
        if (gap > spacing + .8) return null;
        if (!windup && gap > spacing - .35 && !ranged) return null;
        if (gap < .01) away = obs.arena().ownFountain().subtract(here).multiply(1, 0, 1);
        away = away.normalize();
        double side = (self.playerId().getLeastSignificantBits() & 1) == 0 ? 1 : -1;
        Vec3 tangent = new Vec3(-away.z, 0, away.x).scale(side);
        // The public marker stays fixed even as the monster follows. Turn along
        // its edge well before the 20-block leash. Do not drag a teammate's target away.
        boolean shared = false;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.pos().distanceToSqr(camp.pos()) < 5 * 5) { shared = true; break; }
        }
        if (shared && !windup && !ranged) return null;
        double back = Math.clamp(spacing - gap, 0, windup ? 2.2 : 1.7);
        Vec3 next = here.add(away.scale(back)).add(tangent.scale(windup ? .7 : 1.25));
        if (next.distanceToSqr(camp.marker()) > (shared ? 8 * 8 : 10 * 10)
                || shared && next.distanceToSqr(camp.marker()) > here.distanceToSqr(camp.marker()) + 1) {
            Vec3 inward = camp.marker().subtract(here).multiply(1, 0, 1).normalize();
            next = here.add(inward.scale(1.2)).add(tangent.scale(1.6));
        }
        return next.distanceToSqr(camp.marker()) > 13 * 13 ? null : next;
    }
}
