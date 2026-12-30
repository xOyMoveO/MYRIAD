package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.cendu.BreakTide;
import com.myriad.character.skills.cendu.CenduTideCrests;
import com.myriad.character.skills.cendu.CloseCrossing;
import com.myriad.character.skills.cendu.MeasureTide;
import com.myriad.character.skills.cendu.SidestepThrust;
import com.myriad.character.skills.cendu.TideRange;
import com.myriad.character.skills.cendu.YieldShore;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.network.payload.TideInputPayload;
import com.myriad.network.payload.TideInputPayload.Edge;
import com.myriad.player.PlayerDataProvider;

/** Spear-tip trading with a retreat reserve, or a stationary dash intercept and countercharge. */
final class AiCenduPolicy extends AiHeroPolicy {
    private static final int PRESS = 1, RELEASE = 2, CANCEL = 3, INSTANT = 4;
    private int gesture;
    private boolean holding;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return b ? profile(CharacterType.CENDU, true, "BAB", "defense", "strength", "cooldown", "movement_speed")
                : profile(CharacterType.CENDU, false, "ABA", "strength", "cooldown", "speed", "movement_speed");
    }

    @Override String unlockOrder(boolean b) { return b ? "QWE" : "QEW"; }
    @Override String upgradeOrder(boolean b) { return b ? "QWE" : "EQW"; }
    @Override double basicRange(Context c) { return TideRange.REACH; }
    @Override void reset() { holding = false; }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        var data = PlayerDataProvider.get(c.player());
        if (holding) {
            if (MeasureTide.ID.equals(AbilityRuntime.preparingSkill(c.player()))) return measure(c);
            holding = false; // interrupted or automatically released
        }
        if (!c.retreat() && !c.majorB() && data.getBuff("g1_cendu_guard") > 0) {
            // A walk command cancels the guard, including one left over from approaching the enemy.
            return (c.enemy() ? track(0) : idle()).move(MoveInput.NONE);
        }
        // Ground motion belongs to the ability even when the controller's dash timer is clear.
        // A second W is a brake, not another retreat. Let the chosen four-block step finish.
        if (self.dashing() || self.casting() || AbilityRuntime.moving(c.player())) {
            return c.target() ? track(0) : idle();
        }
        if (c.retreat()) {
            if (self.rooted() || !(c.enemy() && c.distance() < 12 || c.incoming())) return idle();
            var away = c.escape();
            if (c.ready(1) && c.safe(self.pos().add(away.scale(YieldShore.RETREAT_RANGE)))) {
                return aim(1, self.eyePos().subtract(away.scale(5))).afterMove(MoveInput.NONE);
            }
            if (c.ready(0) && SidestepThrust.charges(c.player()) > 0
                    && c.safe(self.pos().add(away.scale(SidestepThrust.DASH_RANGE)))) {
                return aim(0, self.eyePos().add(away.scale(SidestepThrust.DASH_RANGE)));
            }
            return idle();
        }
        if (!c.enemy()) return c.farm() == null ? idle() : basic(0);

        double d = c.distance();
        var enemy = c.focus();
        var forward = enemy.lastKnownPos.subtract(self.pos()).multiply(1, 0, 1).normalize();
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        boolean finish = enemy.lastKnownHp + enemy.lastKnownShield <= .34 * enemy.lastKnownMaxHp;
        boolean full = CenduTideCrests.isFull(c.player());
        boolean tip = CenduTideCrests.hasTipWindow(c.player());
        boolean pursuit = data.getBuff("g1_cendu_pursuit") > 0;
        double closing = -enemy.lastKnownVel.dot(forward);
        if (!c.majorB() && c.ready(2) && d > (peel ? 3.3 : 4.5) && d <= 10 && !enemy.role.isRanged()
                && !enemy.crowdControlled && (closing > .14 || !easy && (peel && closing >= -.04 || c.incoming()))) {
            return shot(2, 0).move(MoveInput.NONE);
        }
        if (!c.ultimateB() && c.ready(3) && d <= (full ? CloseCrossing.EMPOWERED_REACH : CloseCrossing.REACH)
                && (full || finish || peel || d >= CloseCrossing.EDGE && (enemy.crowdControlled || c.commit()))) {
            return shot(3, 0); // pulls the victim onto the tip line, shortening the next E
        }
        if (!self.rooted() && c.ready(1) && d < (easy ? TideRange.NORMAL : 3.45)
                && (!finish || self.hpRatio() < .4) && !peel && !tip
                && c.safe(self.pos().subtract(forward.scale(YieldShore.RETREAT_RANGE)))) {
            return shot(1, 0).afterMove(MoveInput.NONE);
        }
        if (!self.rooted() && c.commit() && c.ultimateB() && d <= BreakTide.DASH_RANGE + BreakTide.THRUST_RANGE
                && d > 3.3 && (full || finish || enemy.crowdControlled || peel) && c.ready(3)
                && c.safe(self.pos().add(forward.scale(BreakTide.DASH_RANGE)))) return shot(3, 0);

        // A six-block dash from 10–12 puts the post-dash thrust in its perfect band.
        if (!self.rooted() && c.commit() && c.ready(0) && d >= (finish || peel ? 7.3 : 9.8)
                && d <= SidestepThrust.DASH_RANGE + SidestepThrust.STRIKE_RANGE - .4) {
            int charges = SidestepThrust.charges(c.player());
            if (charges > 0 && (charges > 1 || c.ready(1) || finish || peel || easy)
                    && c.safe(self.pos().add(forward.scale(SidestepThrust.DASH_RANGE)))) return shot(0, 0);
        }
        if (c.majorB() && c.ready(2) && d <= (tip ? MeasureTide.RANGE : MeasureTide.MAX_RANGE - .4)
                && (d >= TideRange.NORMAL || tip || full || finish || pursuit)
                && (self.manaRatio() > .2 || full || finish || pursuit)) return customShot(tip ? INSTANT : PRESS, 0);
        return basic(0);
    }

    private Plan measure(Context c) {
        if (!c.enemy() || c.retreat() || c.distance() > MeasureTide.MAX_RANGE + 1.0) return custom(CANCEL, null);
        var skill = AbilityRuntime.context(c.player(), FirstGroupSkills.node("cendu", 5));
        double charge = MeasureTide.chargeRatio(skill);
        // Release as soon as the target is in actual reach under pressure. Spend extra
        // action time on a stationary victim only while there is room to do so.
        boolean snap = c.incoming() || c.distance() < 4 || CenduTideCrests.hasTipWindow(c.player())
                || PlayerDataProvider.get(c.player()).getBuff("g1_cendu_pursuit") > 0;
        double preferred = snap ? 0 : c.difficulty() == AiDifficulty.EASY ? .35
                : c.focus().crowdControlled ? .48 : .13;
        if (charge >= preferred && c.distance() <= MeasureTide.currentRange(charge)
                || charge > .93) return customShot(RELEASE, 0);
        return track(0);
    }

    @Override int customSlot(int code) { return code == RELEASE || code == INSTANT ? 2 : CUSTOM; }

    @Override boolean custom(Context c, AiActionGateway actions, int code) {
        Edge edge = code == PRESS || code == INSTANT ? Edge.PRESS : code == RELEASE ? Edge.RELEASE : Edge.CANCEL;
        int before = AbilityRuntime.castToken(c.player());
        if (edge == Edge.PRESS) ++gesture;
        boolean accepted = actions.tideInput(c.player(), new TideInputPayload(gesture, edge)).accepted();
        holding = accepted && edge == Edge.PRESS && MeasureTide.ID.equals(AbilityRuntime.preparingSkill(c.player()));
        if (code == INSTANT) return accepted && AbilityRuntime.castToken(c.player()) != before;
        return edge == Edge.PRESS ? holding : accepted;
    }
}
