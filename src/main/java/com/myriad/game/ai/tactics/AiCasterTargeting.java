package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation.AllyHeroView;
import com.myriad.game.ai.tactics.AiHeroPolicy.Context;
import net.minecraft.world.phys.Vec3;

/** Shared placement and protection decisions from the released frame. Rays use the executor. */
final class AiCasterTargeting {
    private AiCasterTargeting() {}

    static Vec3 impact(Context c, double ticks) {
        var target = c.focus();
        if (target.crowdControlled || c.difficulty() == AiDifficulty.EASY) return target.lastKnownPos;
        double age = Math.clamp(c.now() - target.lastObservedTick, 0, 7);
        double lead = c.difficulty() == AiDifficulty.HARD ? ticks + age * .8 : ticks * .65 + age * .4;
        return target.lastKnownPos.add(target.lead(lead, 3, c.difficulty()));
    }

    static Vec3 within(Context c, Vec3 point, double range) {
        Vec3 from = c.obs().self().pos();
        Vec3 delta = point.subtract(from);
        return delta.lengthSqr() > range * range ? from.add(delta.normalize().scale(range)) : point;
    }

    static int nearby(Context c, Vec3 center, double radius) {
        int count = 0;
        for (var enemy : c.obs().visibleEnemies()) {
            if (enemy.lineOfSight() && enemy.pos().distanceToSqr(center) <= radius * radius) count++;
        }
        return count;
    }

    record Recipient(AllyHeroView ally, Vec3 point, boolean pressured, boolean urgent) {}

    /** Prefer the current peel call, but don't shield a healthy carry over a dying frontliner. */
    static Recipient ally(Context c, double range, boolean allowHealthy) {
        var self = c.obs().self();
        double best = -1;
        Recipient pick = null;
        for (var ally : c.obs().allies()) {
            if (!ally.alive()) continue;
            double d2 = self.pos().distanceToSqr(ally.pos());
            if (d2 > range * range) continue;
            boolean peel = c.micro() != null && ally.id().equals(c.micro().protectAllyId());
            boolean disabled = ally.crowdControlled() || ally.underEnemyTower();
            boolean pressure = disabled || peel || nearby(c, ally.pos(), 9) > 0;
            if (!allowHealthy && !pressure && ally.hpRatio() > .80f) continue;
            double effective = ally.effectiveHp() / Math.max(1f, ally.maxHealth());
            double threshold = switch (c.difficulty()) {
                case EASY -> .30;
                case NORMAL -> .42;
                case HARD -> disabled ? .61 : .48;
            };
            boolean urgent = pressure && effective < threshold;
            double priority = (urgent ? 2 : 0) + (pressure ? .45 : 0) + (peel ? .3 : 0)
                    + (1 - Math.min(1, effective)) - d2 / 1500;
            if (priority <= best || !c.clear(ally.pos())) continue;
            Vec3 offset = ally.velocity().multiply(1, 0, 1).scale(c.difficulty() == AiDifficulty.EASY ? 0 : 2);
            Vec3 aim = ally.pos().add(offset.lengthSqr() > .64 ? offset.normalize().scale(.8) : offset);
            pick = new Recipient(ally, aim, pressure, urgent);
            best = priority;
        }
        return pick;
    }
}
