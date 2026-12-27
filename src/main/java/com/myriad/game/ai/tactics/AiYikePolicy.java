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
        if (c.enemy()) lastContact = c.now();
        boolean lost = !c.enemy() && c.now() - lastContact > (c.difficulty() == AiDifficulty.EASY ? 18 : 9);
        if (YikeState.beamCharging(player) || PrismaticBeam.active(player)) {
            if (c.retreat() || danger || lost) return c.ready(3) ? cast(3) : idle();
            return (c.enemy() ? track(0) : idle()).move(MoveInput.NONE);
        }
        // Stance blocks basic fire, even at a structure. Release it before resuming a push.
        if (deployed && (c.retreat() || lost || danger && !YikeStance.mobile(player)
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
            boolean protectedLine = !danger && !incoming && self.hpRatio() > .45 && c.distance() > 7;
            if (c.ready(3) && protectedLine && (finishing || grouped > 1 || pinned)) {
                if (!c.alternate() && c.distance() < DistantBombardment.RANGE) {
                    return aim(3, within(c, impact(c, 12), DistantBombardment.RANGE - .4));
                }
                if (c.alternate() && c.distance() < PrismaticBeam.RANGE - .5 && (pinned
                        || target.lastKnownVel.horizontalDistanceSqr() < .035)) {
                    return shot(3, 0).move(MoveInput.NONE);
                }
            }
            // Leave the prism between muzzle and victim, still close enough to apply the slow.
            if (c.ready(1) && c.distance() <= RefractionDenial.RANGE + 1
                    && (danger || self.manaRatio() > .28f) && !nearPrism(c)) return prism(c);
            var form = c.alternate() ? YikeStance.ShotForm.MOBILE : YikeStance.ShotForm.FIXED;
            if (!deployed && protectedLine && (!finishing || c.distance() > YikeStance.ShotForm.NORMAL.range)
                    && c.distance() < form.range - .5
                    && c.distance() >= (c.alternate() ? 7.5 : 9) && c.ready(2) && c.ready(0)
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
        float setup = FirstGroupSkills.node("yike", c.alternate() ? 5 : 4).manaCost(levels[2]);
        float shotCost = FirstGroupSkills.node("yike", 2).manaCost(levels[0]);
        return self.mana() >= setup + 2 * shotCost;
    }

    private static boolean nearPrism(Context c) {
        for (var prism : RefractionPrisms.active(c.player())) {
            if (prism.pos().distanceToSqr(c.focus().lastKnownPos) < 4) return true;
        }
        return false;
    }

    private Plan prism(Context c) {
        Vec3 at = impact(c, 3);
        Vec3 axis = at.subtract(c.obs().self().pos()).multiply(1, 0, 1);
        Vec3 prism = at.subtract(axis.normalize().scale(Math.min(1.65, axis.length() * .45)));
        return aim(1, within(c, prism, RefractionDenial.RANGE - .4));
    }
}
