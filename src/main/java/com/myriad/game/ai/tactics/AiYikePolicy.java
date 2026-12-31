package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiCasterTargeting.impact;
import static com.myriad.game.ai.tactics.AiCasterTargeting.within;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.yike.DistantBombardment;
import com.myriad.character.skills.yike.PrismaticBeam;
import com.myriad.character.skills.yike.RefractionDenial;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.character.skills.yike.YikeBasicAttack;
import com.myriad.character.skills.yike.YikeStance;
import com.myriad.character.skills.yike.YikeState;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.AiMotionController.MoveInput;
import net.minecraft.world.phys.Vec3;

/** Fixed artillery with barrier and bombardment, or a mobile marking battery with a channelled beam. */
final class AiYikePolicy extends AiHeroPolicy {
    private long lastContact;

    @Override AiProgressionManager.HeroBuild build(boolean alternate) {
        return profile(CharacterType.YIKE, alternate, alternate ? "ABB" : "BAA",
                "wisdom", "cooldown", "defense", "movement_speed");
    }

    @Override double basicRange(Context c) { return YikeBasicAttack.RANGE - .2; }
    @Override double clearRange(Context c) {
        return c.ready(0) && c.obs().self().manaRatio() > .45f ? YikeStance.shotRange(c.player()) - .4 : 0;
    }
    @Override void reset() { lastContact = 0; }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        var player = c.player();
        boolean deployed = YikeStance.active(player);
        boolean incoming = c.incoming();
        boolean danger = incoming && self.hpRatio() < .50;
        int grouped = 0;
        for (var enemy : c.obs().visibleEnemies()) {
            if (!enemy.lineOfSight()) continue;
            if (enemy.pos().distanceToSqr(self.pos()) < 25 && !enemy.crowdControlled()) danger = true;
            if (c.enemy() && enemy.pos().distanceToSqr(c.focus().lastKnownPos) < 12) grouped++;
        }
        boolean beam = YikeState.beamCharging(player) || PrismaticBeam.active(player);
        double reach = beam ? PrismaticBeam.RANGE : YikeStance.shotRange(player);
        if (c.enemy() && c.distance() <= reach) lastContact = c.now();
        boolean lost = (!c.enemy() || c.distance() > reach) && c.now() - lastContact > (c.difficulty() == AiDifficulty.EASY ? 18 : 9);
        if (beam) {
            if (c.retreat() || danger || lost) return c.ready(3) ? cast(3) : idle();
            return (c.enemy() ? track(0) : idle()).move(MoveInput.NONE);
        }
        // Stance blocks basic fire, even at a structure. Release it before resuming a push.
        if (deployed && (c.retreat() || lost || danger && (!YikeStance.mobile(player) || self.hpRatio() < .4)
                || c.farm() != null && c.farm().kind() == AiFarmTarget.Kind.STRUCTURE)) {
            return c.ready(2) ? cast(2) : idle();
        }
        if (c.retreat()) {
            return c.enemy() && c.distance() < 7 && c.ready(1) ? prism(c) : idle();
        }
        if (!c.target()) return idle();

        if (c.enemy()) {
            var target = c.focus();
            boolean finishing = target.lastKnownHp + target.lastKnownShield < target.lastKnownMaxHp * .33;
            boolean pinned = target.crowdControlled;
            boolean closing = !target.role.isRanged() && !pinned && c.distance() < 12
                    && target.lastKnownVel.dot(self.pos().subtract(target.lastKnownPos)) > .7;
            boolean protectedLine = !danger && !incoming && self.hpRatio() > .45 && c.distance() > 7
                    && (!closing || c.alliedFollowUp(target.lastKnownPos));
            // An observed release plus allied pressure can buy the prism/beam setup.
            // The cast still needs a stable shot and the mana for both steps.
            boolean opening = protectedLine && target.recentOpening(c.now())
                    && c.alliedFollowUp(target.lastKnownPos) && target.lastKnownVel.horizontalDistanceSqr() < .035;
            if (c.ultimateB() && !deployed && protectedLine && !finishing && (grouped > 1 || pinned || opening)
                    && c.distance() < RefractionDenial.RANGE && c.ready(1) && c.ready(3)
                    && self.mana() >= FirstGroupSkills.node("yike", 3).manaCost(self.skillLevels()[1])
                            + FirstGroupSkills.node("yike", 7).manaCost(self.skillLevels()[3])
                    && firingPrism(c) == null) return prism(c);
            if (!deployed && c.ready(3) && protectedLine && (finishing || grouped > 1 || pinned || opening)) {
                if (!c.ultimateB() && c.distance() < DistantBombardment.RANGE) {
                    return aim(3, within(c, impact(c, 12), DistantBombardment.RANGE - .4));
                }
                if (c.ultimateB() && c.distance() < PrismaticBeam.RANGE - .5 && (pinned
                        || target.lastKnownVel.horizontalDistanceSqr() < .035)) {
                    return shot(3, 0).move(MoveInput.NONE);
                }
            }
            var form = c.majorB() ? YikeStance.ShotForm.MOBILE : YikeStance.ShotForm.FIXED;
            // Do not spend the first firing window (or the last shell's mana) on another placement.
            boolean gap = !deployed || YikeStance.nextShotTicks(player) > 10;
            boolean setup = !deployed && protectedLine && c.distance() < form.range - .5 && c.ready(2) && c.ready(0);
            if (gap && c.ready(1) && (danger || reserveAfterPrism(c, setup))
                    && c.distance() <= (setup || deployed ? form.range - .5 : RefractionDenial.RANGE + 1)
                    && firingPrism(c) == null) return prism(c);
            if (setup && (!finishing || c.distance() > YikeStance.ShotForm.NORMAL.range)
                    && c.distance() >= (c.majorB() ? 7.5 : 8)
                    && canSustain(c)) {
                // Deploy facing the target, since the cannon itself can only slew 4.5 degrees/tick.
                return shot(2, form.speed / 20);
            }
        }
        double speed = YikeStance.shotSpeed(player) / 20;
        boolean inRange = c.distance() <= YikeStance.shotRange(player);
        if (deployed && (!inRange || YikeStance.nextShotTicks(player) > YikeStance.SHOT_REQUEST_BUFFER_TICKS
                || YikeStance.aim(player).dot(player.getLookAngle()) < .96)) return track(speed);
        if (inRange && c.ready(0) && (c.enemy() || deployed || clearRange(c) > 0
                && c.farm().kind() != AiFarmTarget.Kind.STRUCTURE)) return shot(0, speed);
        if (deployed) return track(speed);
        return basic(YikeBasicAttack.FLIGHT_SPEED / HeroProjectileTuning.SPEED);
    }

    private static boolean canSustain(Context c) {
        var self = c.obs().self();
        int[] levels = self.skillLevels();
        float setup = FirstGroupSkills.node("yike", c.majorB() ? 5 : 4).manaCost(levels[2]);
        float shotCost = FirstGroupSkills.node("yike", 2).manaCost(levels[0]);
        return self.mana() >= setup + 2 * shotCost;
    }

    private static boolean reserveAfterPrism(Context c, boolean setup) {
        int[] levels = c.obs().self().skillLevels();
        if (levels[0] == 0) return false;
        float cost = FirstGroupSkills.node("yike", 3).manaCost(levels[1])
                + FirstGroupSkills.node("yike", 2).manaCost(levels[0]) * (setup ? 2 : 1);
        if (setup) cost += FirstGroupSkills.node("yike", c.majorB() ? 5 : 4).manaCost(levels[2]);
        return c.obs().self().mana() >= cost;
    }

    // Use only the caster's own prisms and the target's released movement. Never ask
    // the projectile's server-side auto-targeter which unit it would select.
    private static Vec3 firingPrism(Context c) {
        if (!c.enemy()) return null;
        Vec3 eye = c.player().getEyePosition();
        Vec3 victim = impact(c, 5).add(0, 1, 0);
        Vec3 best = null;
        double bestCost = YikeStance.shotRange(c.player()) - .2;
        for (var prism : RefractionPrisms.active(c.player())) {
            Vec3 center = prism.center();
            Vec3 out = victim.subtract(center).multiply(1, 0, 1);
            double distance = eye.distanceTo(center);
            if (out.lengthSqr() < .36 || out.normalize().dot(prism.forward()) < RefractionPrisms.CONE_MIN_DOT
                    || center.subtract(eye).normalize().dot(victim.subtract(eye).normalize()) < .87
                    || prism.expiresAt() - com.myriad.game.duel.DuelClock.now(c.player()) < 6 + distance
                    || !AiPerceptionBuilder.clearRay(c.player().level(), c.player(), center)) continue;
            double cost = distance + out.length();
            if (cost < bestCost) {
                bestCost = cost;
                best = center;
            }
        }
        return best;
    }

    static Vec3 throughPrism(Context c, Vec3 direct) {
        Vec3 prism = firingPrism(c);
        return prism == null ? direct : prism;
    }

    private Plan prism(Context c) {
        Vec3 at = impact(c, 5);
        Vec3 axis = at.subtract(c.obs().self().pos()).multiply(1, 0, 1);
        Vec3 prism = at.subtract(axis.normalize().scale(Math.min(1.9, axis.length() * .45)));
        return aim(1, within(c, prism, RefractionDenial.RANGE - .4));
    }
}
