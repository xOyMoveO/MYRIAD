package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiCasterTargeting.impact;
import static com.myriad.game.ai.tactics.AiCasterTargeting.nearby;
import static com.myriad.game.ai.tactics.AiCasterTargeting.within;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.keheng.BeyondOneSecondSkill;
import com.myriad.character.skills.keheng.DelayedBoundarySkill;
import com.myriad.character.skills.keheng.DelayedNeedleSkill;
import com.myriad.character.skills.keheng.KehengTimeFields;
import com.myriad.character.skills.keheng.OffbeatStepSkill;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import net.minecraft.world.phys.Vec3;

/** A sword fighter. Slow the approach, then trade inside the field or counter a visible wind-up. */
final class AiKehengPolicy extends AiHeroPolicy {
    @Override AiProgressionManager.HeroBuild build(boolean alternate) {
        return alternate
                ? profile(CharacterType.KEHENG, true, "BBA", "defense", "wisdom", "cooldown", "movement_speed")
                : profile(CharacterType.KEHENG, false, "AAB", "wisdom", "defense", "cooldown", "movement_speed");
    }

    @Override String unlockOrder(boolean alternate) { return alternate ? "QWE" : "QEW"; }
    @Override double basicRange(Context c) { return BasicAttackSystem.MELEE_REACH - .2; }
    @Override double clearRange(Context c) {
        return c.ready(0) && c.obs().self().manaRatio() > .48f ? DelayedNeedleSkill.RANGE - .4 : 0;
    }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        if (self.dashing()) return idle();
        if (c.retreat()) return disengage(c);
        if (!c.enemy()) {
            if (c.farm() == null) return idle();
            if (c.farm().kind() != AiFarmTarget.Kind.STRUCTURE && c.distance() > basicRange(c)
                    && c.distance() <= clearRange(c)) return shot(0, DelayedNeedleSkill.BASE_SPEED);
            return basic(0);
        }

        var foe = c.focus();
        double range = c.distance();
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean incoming = c.incoming();
        boolean crowded = nearby(c, foe.lastKnownPos, 4.5) > 1;
        boolean finish = foe.lastKnownHp + foe.lastKnownShield < foe.lastKnownMaxHp * .32;
        var cue = c.obs().cueFor(foe.id);
        boolean counter = !easy && cue != null && (cue.casting() || cue.drawingBow());
        boolean inside = KehengTimeFields.isPositionSlowedByOwner(c.player(), foe.lastKnownPos, c.now());

        if (c.ready(3)) {
            if (!c.ultimateB() && range <= BeyondOneSecondSkill.RANGE + 1 && !finish
                    && (crowded || peel || counter && incoming)) {
                Vec3 center = impact(c, 8);
                if (peel || incoming) center = center.lerp(self.pos(), .24);
                return aim(3, within(c, center, BeyondOneSecondSkill.RANGE - .5));
            }
            // The corridor locks at the start of a sixteen-tick tell. Avoid firing across a runner.
            if (c.ultimateB() && range <= 13.5 && (foe.crowdControlled || counter || inside || finish)
                    && (foe.crowdControlled || counter || easy || slowCrossing(c))
                    && (finish || counter || crowded || inside && range > basicRange(c))) {
                return shot(3, 0).move(MoveInput.NONE);
            }
        }
        if (c.ready(2) && (self.manaRatio() > .25f || peel || incoming)) {
            if (c.majorB()) {
                // Recasting this ability destroys the travelling field, including its shield window.
                if (!KehengTimeFields.following(c.player()) && (range < 4.5
                        || incoming || range < 6.8 && c.commit() && c.ready(1))) return cast(2);
            } else if (!inside && range <= DelayedBoundarySkill.RANGE + .8 && (!finish || peel || counter)) {
                Vec3 center = impact(c, 6);
                if (peel && c.micro().protectAllyId() != null) {
                    for (var ally : c.obs().allies()) {
                        if (ally.alive() && ally.id().equals(c.micro().protectAllyId())
                                && ally.pos().distanceToSqr(center) <= 36) center = center.lerp(ally.pos(), .35);
                    }
                } else if (range > 3.5) center = center.lerp(self.pos(), .14);
                return aim(2, within(c, center, DelayedBoundarySkill.RANGE - .45));
            }
        }
        if (c.ready(0)) {
            boolean calibrated = inside || KehengTimeFields.insideOwnField(c.player(), c.now());
            double reach = calibrated ? DelayedNeedleSkill.CALIBRATED_RANGE : DelayedNeedleSkill.RANGE;
            if (range < reach && (range > basicRange(c) || inside || counter || finish || !c.commit())) {
                return shot(0, calibrated ? DelayedNeedleSkill.CALIBRATED_SPEED : DelayedNeedleSkill.BASE_SPEED);
            }
        }
        if (c.ready(1) && !self.rooted() && range >= 4 && range < 7 && c.commit()
                && (peel || finish || inside || foe.crowdControlled || KehengTimeFields.following(c.player()))
                && (easy || self.hpRatio() > .47f || peel && self.hpRatio() > .32f)) {
            Vec3 axis = foe.lastKnownPos.subtract(self.pos()).multiply(1, 0, 1).normalize();
            if (safeStep(c, axis)) return shot(1, 0).move(MoveInput.NONE);
        }
        return basic(0);
    }

    private static boolean slowCrossing(Context c) {
        Vec3 axis = c.focus().lastKnownPos.subtract(c.obs().self().pos()).multiply(1, 0, 1).normalize();
        Vec3 velocity = c.focus().lastKnownVel;
        double lateral = Math.abs(axis.x * velocity.z - axis.z * velocity.x);
        return lateral < (c.difficulty() == AiDifficulty.HARD ? .105 : .15);
    }

    private static Plan disengage(Context c) {
        var self = c.obs().self();
        if (!c.incoming() && (!c.enemy() || c.distance() > 9)) return idle();
        Vec3 away = c.escape();
        if (!self.rooted() && c.ready(1)) {
            // Home can be behind the pursuer. Step to the side instead of ending closer to them.
            if (c.enemy() && away.dot(c.focus().lastKnownPos.subtract(self.pos())) > 1) {
                Vec3 toEnemy = c.focus().lastKnownPos.subtract(self.pos()).multiply(1, 0, 1).normalize();
                Vec3 side = new Vec3(-toEnemy.z, 0, toEnemy.x);
                if (side.dot(away) < 0) side = side.scale(-1);
                away = safeStep(c, side) ? side : side.scale(-1);
            }
            if (safeStep(c, away)) return aim(1, self.eyePos().add(away.scale(5))).move(MoveInput.NONE);
        }
        if (c.ready(2) && c.distance() < 6) {
            if (!c.majorB()) return aim(2, self.pos().add(away));
            if (!KehengTimeFields.following(c.player())) return cast(2);
        }
        return c.ready(0) && c.enemy() ? shot(0, DelayedNeedleSkill.BASE_SPEED) : idle();
    }

    private static boolean safeStep(Context c, Vec3 desired) {
        if (desired.lengthSqr() < .5) return false;
        // W prioritizes last tick's movement over look. A chase input must not reverse an escape.
        Vec3 input = c.player().getLastClientMoveIntent().multiply(1, 0, 1);
        Vec3 actual = input.lengthSqr() > .001 ? input.normalize() : desired;
        Vec3 from = c.obs().self().pos();
        Vec3 landing = from.add(actual.scale(OffbeatStepSkill.DASH_RANGE));
        if (c.retreat() && c.enemy() && landing.distanceToSqr(c.focus().lastKnownPos)
                <= from.distanceToSqr(c.focus().lastKnownPos)) return false;
        return actual.dot(desired) > .8 && c.safe(landing);
    }
}
