package com.myriad.game.ai.tactics;

import com.myriad.character.skills.qingluo.HeartPillArraySkill;
import com.myriad.character.skills.qingluo.VerdantDewSkill;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** Qingluo chooses a recipient before turning, even between fights or while peeling away. */
public record AiSupportPlan(UUID recipient, int slot, Vec3 aim, double urgency) {
    public static AiSupportPlan choose(AiObservation obs, AiDifficulty difficulty, boolean groundBuild,
            boolean canHeal, boolean canShield, boolean canRescue, UUID previous, Predicate<Vec3> clearSight) {
        return choose(obs, difficulty, groundBuild, groundBuild, canHeal, canShield, canRescue, previous, clearSight);
    }

    static AiSupportPlan choose(AiObservation obs, AiDifficulty difficulty, boolean groundShield, boolean grove,
            boolean canHeal, boolean canShield, boolean canRescue, UUID previous, Predicate<Vec3> clearSight) {
        if (!canHeal && !canShield && !canRescue) return null;
        var self = obs.self();
        if (self.inOwnFountain()) return null;
        AiSupportPlan best = evaluate(obs, difficulty, groundShield, grove, self.playerId(), self.pos(), Vec3.ZERO,
                self.hpRatio(), self.shield() / Math.max(1, self.maxHealth()), self.rooted(),
                canHeal, canShield, canRescue, previous);
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() >= .90f && !ally.immobilized()
                    || ally.pos().distanceToSqr(self.pos()) > HeartPillArraySkill.RANGE * HeartPillArraySkill.RANGE) continue;
            var candidate = evaluate(obs, difficulty, groundShield, grove, ally.id(), ally.pos(), ally.velocity(),
                    ally.hpRatio(), ally.shield() / Math.max(1, ally.maxHealth()),
                    ally.crowdControlled() || ally.underEnemyTower(), canHeal, canShield, canRescue, previous);
            if (candidate != null && (best == null || candidate.urgency > best.urgency)
                    && clearSight.test(ally.pos())) best = candidate;
        }
        return best;
    }

    private static AiSupportPlan evaluate(AiObservation obs, AiDifficulty difficulty, boolean groundShield, boolean grove,
            UUID id, Vec3 pos, Vec3 velocity, float life, float shield, boolean disabled,
            boolean canHeal, boolean canShield, boolean canRescue, UUID previous) {
        boolean self = id.equals(obs.self().playerId());
        double d = pos.distanceTo(obs.self().pos());
        boolean direct = d <= VerdantDewSkill.ALLY_RANGE;
        double projected = pos.add(velocity.multiply(1, 0, 1).scale(disabled ? 0 : 3)).distanceTo(obs.self().pos());
        direct &= projected <= VerdantDewSkill.ALLY_RANGE;
        boolean inRay = Math.max(d, projected) <= 12;
        canShield &= groundShield || inRay;
        canRescue &= grove || inRay;
        boolean attacker = false;
        for (var enemy : obs.visibleEnemies()) {
            if (enemy.lineOfSight() && enemy.pos().distanceToSqr(pos) < 121) {
                attacker = true;
                break;
            }
        }
        boolean pressured = disabled || attacker;
        boolean preempt = disabled && attacker && difficulty != AiDifficulty.EASY;
        float effective = life + shield;
        float emergency = switch (difficulty) {
            case EASY -> .29f;
            case NORMAL -> .40f;
            case HARD -> disabled ? .56f : .47f;
        };
        int slot;
        if (canRescue && pressured && effective < emergency) {
            slot = 3;
        } else if (canShield && pressured && shield < .10f && (preempt || effective < (disabled ? .88f : .74f))) {
            slot = 2;
        } else if (canHeal && direct && life < (preempt ? .90f : pressured ? .85f : .76f)) {
            slot = 0;
        } else {
            return null;
        }
        double urgency = 1 - Math.min(1, effective) + (pressured ? .18 : 0)
                + (disabled && difficulty != AiDifficulty.EASY ? .12 : 0)
                + (id.equals(previous) ? .08 : 0) + (slot == 3 ? .40 : 0);
        // Correct stale ally position with bounded, horizontal lead. Never aim at a live entity.
        // The narrow ally ray gets a quarter of easy's ten-tick average delay and
        // half of normal's six. Hard sees a newer report. Keep wider areas unchanged.
        boolean targeted = slot == 0 || !(slot == 2 ? groundShield : grove);
        double lead = switch (difficulty) {
            case EASY -> targeted ? 2.5 : 0;
            case NORMAL -> targeted ? 3 : 1.5;
            case HARD -> 2.2;
        };
        Vec3 offset = velocity.multiply(1, 0, 1).scale(lead);
        if (offset.lengthSqr() > .64) offset = offset.normalize().scale(.8);
        Vec3 aim = self ? pos : pos.add(offset);
        if (targeted) {
            // Looking down avoids an accidental friendly target when trying to self-cast.
            aim = self ? pos.add(0, -.1, 0) : aim.add(0, 1.05, 0);
        }
        return new AiSupportPlan(id, slot, aim, urgency);
    }
}
