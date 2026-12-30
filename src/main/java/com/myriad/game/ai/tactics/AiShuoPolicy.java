package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.shuo.CanYueSkill;
import com.myriad.character.skills.shuo.DuanLiuSkill;
import com.myriad.character.skills.shuo.NaDaoSkill;
import com.myriad.character.skills.shuo.QiaoFanSkill;
import com.myriad.character.skills.shuo.ShuoBladeMarks;
import com.myriad.character.skills.shuo.ShuoCombat;
import com.myriad.character.skills.shuo.WuShengSkill;
import com.myriad.character.skills.shuo.YiShanSkill;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.network.payload.CrescentInputPayload.Edge;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;

/** Preserve a sheathed opener. The live stance, counter and crescent windows decide the next cut. */
final class AiShuoPolicy extends AiHeroPolicy {
    private static final int PRESS = 1, CHASE = 2, TAP = 3, HOLD = 4, SHEATHE = 5;
    private static final String MOON = "shuo_canyue_recast", COUNTER = "shuo_qiaofan_recast";
    private static final MoveInput BACK = new MoveInput(-1, 0, false, false, false);
    private int gesture;
    private long edgeAt = -1, guardingUntil;
    private boolean chase;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return b ? profile(CharacterType.SHUO, true, "BBA", "strength", "cooldown", "defense", "movement_speed")
                : profile(CharacterType.SHUO, false, "AAB", "strength", "speed", "cooldown", "movement_speed");
    }

    @Override String unlockOrder(boolean b) { return b ? "EWQ" : "EQW"; }
    @Override String upgradeOrder(boolean b) { return b ? "EWQ" : "EQW"; }
    @Override double basicRange(Context c) { return BasicAttackSystem.MELEE_REACH; }
    @Override double clearRange(Context c) {
        if (!c.majorB() || !c.ready(2) || c.obs().self().manaRatio() <= .58) return 0;
        return ShuoCombat.drawn(c.player()) ? DuanLiuSkill.DRAWN_RANGE : DuanLiuSkill.SHEATHED_RANGE;
    }
    @Override void reset() { edgeAt = -1; guardingUntil = 0; }

    @Override Plan decide(Context c) {
        var p = c.player();
        var self = c.obs().self();
        var data = PlayerDataProvider.get(p);
        boolean drawn = ShuoCombat.drawn(p);
        boolean moon = data.getBuff(MOON) > 0;
        boolean counter = data.getBuff(COUNTER) > 0;
        boolean marked = data.getBuff(ShuoBladeMarks.HUD_COUNT_KEY) > 0;
        if (edgeAt >= 0) {
            // A hold must be measured from this actual press. Losing sight or the
            // freedom to advance before release turns it into a stationary cut.
            if (chase && (!c.enemy() || c.retreat() || !c.commit() || c.distance() <= CanYueSkill.FIRST_RANGE)) {
                return custom(TAP, null);
            }
            if (c.now() < edgeAt) return track(0);
            return custom(chase && safeChase(c) ? HOLD : TAP, null);
        }
        if (ShuoCombat.blocked(p) || self.casting()) return track(0);
        if (c.retreat()) {
            if (!self.rooted() && c.ready(0) && (c.enemy() && c.distance() < 11 || c.incoming())) {
                var away = c.escape();
                if (c.safe(self.pos().add(away.scale(NaDaoSkill.RETREAT_RANGE)))) {
                    return aim(0, self.eyePos().subtract(away.scale(4))).afterMove(BACK);
                }
            }
            if (!drawn && c.enemy() && c.ready(1) && c.incoming() && !counter) return shot(1, 0);
            return drawn && !moon ? custom(SHEATHE, null) : idle();
        }
        if (!c.enemy()) {
            if (moon || counter) return idle();
            if (c.farm() != null) {
                if (c.majorB() && c.farm().waveClear() && c.ready(2) && self.manaRatio() > .58
                        && c.distance() <= (drawn ? DuanLiuSkill.DRAWN_RANGE : DuanLiuSkill.SHEATHED_RANGE)) {
                    return shot(2, 0);
                }
                if (c.distance() < 4.5) return basic(0);
            }
            return drawn ? custom(SHEATHE, null) : idle();
        }

        var enemy = c.focus();
        double d = c.distance();
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean finish = enemy.lastKnownHp + enemy.lastKnownShield < enemy.lastKnownMaxHp * .4;
        boolean follow = ShuoCombat.inFollowupWindow(p);
        boolean empowered = ShuoCombat.hasEmpoweredDraw(p);
        boolean peel = c.micro() != null && c.micro().stance() == Stance.PEEL_ALLY;
        var cue = c.obs().cueFor(enemy.id);
        boolean exposed = enemy.crowdControlled || cue != null && (cue.casting() || cue.recalling());

        if (moon) {
            if (c.ready(3)) {
                double reach = data.getBuff("g1_shuo_moon_2") > 0 ? CanYueSkill.LAST_RANGE : CanYueSkill.FIRST_RANGE;
                if (d <= reach) return customShot(PRESS, 0);
                if (!easy && c.commit() && d <= reach + chaseRange(c) - .6 && safeChase(c)) {
                    return customShot(CHASE, 0);
                }
            }
            return track(0); // no ordinary attack between the three cuts
        }
        if (counter && d <= QiaoFanSkill.COUNTER_RANGE) {
            return c.ready(1) && safeForward(c, 1.5) ? shot(1, 0) : track(0);
        }
        if (!counter && c.now() < guardingUntil) return track(0);
        if (!drawn && !follow && !counter && !easy && c.ready(1) && !enemy.crowdControlled
                && (c.incoming() || d <= 4.4 && cue != null && cue.facingSelf()
                    && (cue.casting() || c.passiveB() && !enemy.role.isRanged() && d < 3.6
                            && enemy.lastKnownVel.dot(self.pos().subtract(enemy.lastKnownPos)) > .12))) return shot(1, 0);

        if (c.ultimateB() && d <= (drawn ? CanYueSkill.DRAWN_RANGE : CanYueSkill.FIRST_RANGE)
                && c.ready(3) && (finish || empowered || follow || peel || c.commit())) return customShot(PRESS, 0);
        if (!c.ultimateB() && c.ready(3) && c.commit() && !self.rooted()) {
            if (!drawn && d >= 5.5 && d <= WuShengSkill.MARK_DASH_RANGE
                    && (finish || empowered && exposed) && safeForward(c, WuShengSkill.MARK_DASH_RANGE)) {
                return shot(3, 0);
            }
            if (drawn && d >= WuShengSkill.DRAWN_DASH_RANGE && d <= 10.5
                    && safeForward(c, WuShengSkill.DRAWN_DASH_RANGE)) return shot(3, 0);
        }
        if (c.majorB() && c.ready(2) && d <= (drawn ? DuanLiuSkill.DRAWN_RANGE : DuanLiuSkill.SHEATHED_RANGE)) {
            return shot(2, 0); // a counter leaves her sheathed and removes the windup
        }
        if (!c.majorB() && c.ready(2) && c.commit() && !self.rooted()) {
            double dash = drawn ? YiShanSkill.DRAWN_RANGE
                    : empowered ? YiShanSkill.EMPOWERED_SHEATHED_RANGE : YiShanSkill.SHEATHED_RANGE;
            if (d > (drawn ? 3.6 : 4.5) && d <= dash + .4 && safeForward(c, dash)) return shot(2, 0);
        }
        if (drawn && d <= QiaoFanSkill.DRAWN_RANGE && c.ready(1) && !counter) return shot(1, 0);
        if (drawn && !self.rooted() && c.ready(0) && d <= NaDaoSkill.CUT_RANGE
                && (marked || peel || finish || self.hpRatio() < .52 || exposed)
                && safeForward(c, -NaDaoSkill.RETREAT_RANGE)) return shot(0, 0).afterMove(BACK);
        if (drawn && (marked && finish && d > 3.5 || d > 7.5)) return custom(SHEATHE, null);
        if (!drawn && !easy && !finish && !c.incoming() && !empowered && c.ultimateB()
                && ShuoCombat.gauge(p) >= 92 && c.ready(3)) return track(0);
        return basic(0);
    }

    private static double chaseRange(Context c) {
        return PlayerDataProvider.get(c.player()).getBuff("g1_shuo_moon_gold") > 0
                ? CanYueSkill.EMPOWERED_CHASE_RANGE : CanYueSkill.CHASE_RANGE;
    }

    private static boolean safeChase(Context c) {
        return !c.obs().self().rooted() && safeForward(c, chaseRange(c));
    }

    private static boolean safeForward(Context c, double distance) {
        Vec3 pos = c.obs().self().pos();
        Vec3 direction = c.focus().lastKnownPos.subtract(pos).multiply(1, 0, 1).normalize();
        return c.safe(pos.add(direction.scale(distance)));
    }

    @Override void accepted(Context c, Plan plan) {
        if (plan.slot() == 1 && !ShuoCombat.drawn(c.player()) && !ShuoCombat.inFollowupWindow(c.player())) {
            guardingUntil = c.now() + ShuoCombat.GUARD_TICKS;
        }
    }

    @Override int customSlot(int code) { return code == PRESS || code == CHASE ? 3 : CUSTOM; }

    @Override boolean custom(Context c, AiActionGateway actions, int code) {
        var p = c.player();
        if (code == SHEATHE) return actions.sheathe(p).accepted();
        if (code == HOLD || code == TAP) {
            edgeAt = -1;
            return actions.crescentGesture(p, gesture, code == HOLD ? Edge.HOLD : Edge.TAP).accepted();
        }
        int token = AbilityRuntime.castToken(p);
        var data = PlayerDataProvider.get(p);
        boolean recast = data.getBuff(MOON) > 0;
        if (!actions.crescentGesture(p, ++gesture, Edge.PRESS).accepted()) return false;
        // A free second or third cut consumes the recast window without issuing a new cast token.
        if (token == AbilityRuntime.castToken(p) && !(recast && data.getBuff(MOON) == 0)) return false;
        chase = code == CHASE;
        edgeAt = c.now() + (chase ? 3 : 1);
        return true;
    }
}
