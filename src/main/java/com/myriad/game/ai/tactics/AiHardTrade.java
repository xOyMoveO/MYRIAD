package com.myriad.game.ai.tactics;

import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.luoxia.LuoxiaRework;
import com.myriad.game.ai.AiHeroPool.Role;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer.TrackedEnemy;
import com.myriad.game.ai.engine.AiTerritorySafety;
import net.minecraft.world.phys.Vec3;

/** Price the next exchange at the opponent, not at our feet. All inputs are
 * delayed observations. Declining a dive still permits farming and ranged attacks. */
public final class AiHardTrade {
    private AiHardTrade() {}

    /** Limited to direct shots. A long draw can hold a firing position without
     * extending the tower, farming, fog or pursuit leash for any other attack. */
    public static double bowRange(AiObservation obs, TrackedEnemy target) {
        if (!"luoxia".equals(obs.self().characterId()) || !target.hasLineOfSight
                || !target.isCurrentlyVisible()) return 0;
        var cue = obs.cueFor(target.id);
        if (cue == null || cue.publicLead() < 0 || !cue.visibleToTeam()) return 0;
        return obs.ownerHints().fullDraw() ? LuoxiaRework.STEADY_RANGE - 1.5 : LuoxiaBow.NORMAL_RANGE - .6;
    }

    static boolean follow(AiObservation obs, TrackedEnemy target, long now) {
        var cue = obs.cueFor(target.id);
        if (cue == null || cue.publicLead() < 0 || !target.hasLineOfSight || !target.isCurrentlyVisible()
                || obs.self().hpRatio() < .43 || obs.nearDanger(obs.self().pos(), .5)
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, target.lastKnownPos)) return false;
        if (target.crowdControlled || target.recentOpening(now)) return true;
        if (cue.hpRatio() > .65 && cue.role() != Role.SUPPORT) return false;
        for (var ally : obs.allies()) {
            var intent = AiIntent.read(obs, ally, now);
            if (intent != null && target.id.equals(intent.target()) && ally.hpRatio() >= .4
                    && (intent.kind() == AiIntent.Kind.OPEN || intent.kind() == AiIntent.Kind.FOLLOW
                        || intent.kind() == AiIntent.Kind.FOCUS)
                    && AiArrival.ticks(obs, ally.pos(), ally.role(), cue.pos()) <= 12) return true;
        }
        return false;
    }

    private static int support(AiObservation obs, TrackedEnemy target, long now) {
        int count = 0;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.immobilized() || ally.hpRatio() < .42) continue;
            double radius = ally.role().isRanged() ? 16 : 9;
            if (ally.pos().distanceToSqr(target.lastKnownPos) > radius * radius) continue;
            var plan = AiIntent.read(obs, ally, now);
            if (plan != null && (plan.kind() == AiIntent.Kind.LEAVE || plan.kind() == AiIntent.Kind.YIELD
                    || plan.kind() == AiIntent.Kind.COVER && !target.id.equals(plan.target()))) continue;
            if (AiArrival.ticks(obs, ally.pos(), ally.role(), target.lastKnownPos) <= 18) count++;
        }
        return count;
    }

    public static boolean unsupported(AiObservation obs, TrackedEnemy target, long now) {
        if (target == null || !target.hasLineOfSight || !target.isCurrentlyVisible()) return false;
        var cue = obs.cueFor(target.id);
        if (cue == null || !cue.dangerousFor(obs.self().level())) return false;
        double hp = cue.effectiveHp() / Math.max(1, cue.maxHealth());
        if (hp <= .28 || (target.crowdControlled || target.recentOpening(now))
                && hp < .6 && obs.self().hpRatio() > .58) return false;
        int ready = support(obs, target, now);
        if (ready == 0) return true;
        if (ready >= 2 || hp < .55 || target.crowdControlled) return false;
        return AiTeamCoordinator.countNearbyActiveEnemies(obs, target.lastKnownPos, 13) > 1;
    }

    /** Stay in range of experience and a friendly line of retreat. Ranged heroes
     * can trade from the edge. A melee seat keeps its mobility until help arrives. */
    public static Vec3 hold(AiObservation obs, TrackedEnemy target, long now) {
        if (!unsupported(obs, target, now)) return null;
        var self = obs.self();
        Vec3 here = self.pos(), enemy = target.lastKnownPos;
        double gap = here.distanceTo(enemy);
        if (gap > 24) return null;
        Vec3 home = obs.arena().ownFountain();
        double range = self.role().isRanged() ? ("yike".equals(self.characterId()) ? 9.4 : 13.5)
                : target.role.isRanged() ? 17 : 12;
        double bow = bowRange(obs, target);
        if (bow > 0) range = Math.min(19, bow - 1);
        if (self.hpRatio() < .68) range += 2;
        Vec3 away = here.subtract(enemy).multiply(1, 0, 1).normalize();
        Vec3 back = home.subtract(here).multiply(1, 0, 1).normalize();
        if (gap < range) {
            Vec3 exit = away.add(back.scale(away.dot(back) < -.3 ? .25 : .7)).normalize();
            return here.add(exit.scale(Math.clamp(range - gap, 2, 8)));
        }
        return enemy.add(away.scale(range));
    }

    public static boolean breakOff(AiObservation obs, TrackedEnemy target, double distance,
                                   float loss, boolean leaving, long now) {
        if (distance > (leaving ? 19 : 16) || !unsupported(obs, target, now)) return false;
        var self = obs.self();
        if (self.hpRatio() > .47 && distance > 5) {
            for (var tower : obs.objectives())
                if ((tower.isTower() || tower.isCrystal()) && tower.faction() == self.faction()
                        && tower.health() > 0 && tower.pos().distanceToSqr(self.pos()) < 10 * 10) return false;
        }
        double vitality = self.effectiveHp() / Math.max(1, self.maxHealth());
        double cost = .48 + (self.escapeReady() && !self.silenced() ? 0 : .09)
                + (leaving ? .11 : 0) + Math.min(.28, loss * 1.65);
        return vitality < cost || distance < 5 && !target.crowdControlled && loss > .13;
    }

    public static double preference(AiObservation obs, TrackedEnemy target, long now, boolean actionable) {
        var cue = obs.cueFor(target.id);
        if (cue == null || cue.publicLead() < 0 || !target.hasLineOfSight || !target.isCurrentlyVisible()
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, target.lastKnownPos)) return 0;
        boolean leader = cue.dangerousFor(obs.self().level());
        if (leader && unsupported(obs, target, now)) return actionable && obs.self().role().isRanged() ? 0 : -6;
        if (!actionable) return 0;
        double score = target.recentOpening(now) ? 3 : 0;
        if (bowRange(obs, target) > 0 && follow(obs, target, now)) score += 4;
        if (leader) score += 4;
        if (cue.effectiveHp() < cue.maxHealth() * .24) score += 4;
        return score;
    }
}
