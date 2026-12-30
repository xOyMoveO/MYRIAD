package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiCasterTargeting.ally;
import static com.myriad.game.ai.tactics.AiCasterTargeting.impact;
import static com.myriad.game.ai.tactics.AiCasterTargeting.nearby;
import static com.myriad.game.ai.tactics.AiCasterTargeting.within;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.yunsheng.CloudEscortSkill;
import com.myriad.character.skills.yunsheng.ConvergingChorusSkill;
import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.character.skills.yunsheng.CovenantShelterSkill;
import com.myriad.character.skills.yunsheng.EchoBeaconSkill;
import com.myriad.character.skills.yunsheng.PaperCraneSkill;
import com.myriad.character.skills.yunsheng.SpiritTetherSkill;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.MagicBullet;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation.AllyHeroView;
import com.myriad.game.ai.tactics.AiCasterTargeting.Recipient;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;

/** Play around the second chime source. Q is aimed at a friend, an enemy or empty ground. */
final class AiYunshengPolicy extends AiHeroPolicy {
    @Override AiProgressionManager.HeroBuild build(boolean alternate) {
        return alternate
                ? profile(CharacterType.YUNSHENG, true, "ABB", "defense", "wisdom", "cooldown", "movement_speed")
                : profile(CharacterType.YUNSHENG, false, "BAA", "wisdom", "cooldown", "defense", "movement_speed");
    }

    @Override String unlockOrder(boolean alternate) { return alternate ? "QWE" : "QEW"; }
    @Override double basicRange(Context c) { return MagicBullet.MAX_RANGE - .25; }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        if (self.inOwnFountain()) return idle();
        boolean linked = PlayerDataProvider.get(c.player()).getDirectBuff(CovenantLink.BUFF_STATE)
                == CovenantLink.STATE_LINKED;
        boolean needLink = !linked && c.enemy() && c.distance() < 16 && self.manaRatio() > .48;
        var help = c.ready(0) || c.ready(2) || c.ready(3)
                ? ally(c, PaperCraneSkill.RANGE - .3, needLink) : null;
        boolean pressed = c.incoming() || c.enemy() && c.distance() < 6;
        if (c.ultimateB() && c.ready(3)) {
            Plan rescue = shelter(c, help, linked, pressed);
            if (rescue != null) return rescue;
        }
        // Account for the crane's travel. A pinned ally cannot break contact
        // while it flies. Use the released health and remaining shield, not a promised heal.
        boolean pinned = help != null && help.ally().immobilized() && help.ally().shield() < .10f * help.ally().maxHealth()
                && nearby(c, help.point(), 11) > 0 && c.difficulty() != AiDifficulty.EASY;
        if (help != null && c.ready(0) && (help.urgent() || help.ally().hpRatio() < (pinned ? .90f : .78f))) {
            return aim(0, help.point().add(0, 1, 0));
        }
        if (c.retreat()) {
            if (c.majorB() && c.ready(2) && pressed && !self.rooted()) {
                Vec3 back = self.pos().add(c.escape().scale(CloudEscortSkill.RANGE - 1));
                if (back.distanceToSqr(self.pos()) > 9 && c.safe(back)) return aim(2, back);
            }
            if (c.ready(1) && c.enemy() && c.distance() < 7) return shot(1, 0);
            if (!c.majorB() && c.ready(2) && pressed) return aim(2, self.pos().add(c.escape().scale(2))).protect(self.playerId());
            return self.hpRatio() < .72f && c.ready(0) ? aim(0, self.pos()) : idle();
        }

        if (c.ready(1) && c.enemy() && c.distance() < SpiritTetherSkill.RANGE - .2) {
            var cue = c.obs().cueFor(c.focus().id);
            boolean interrupt = c.difficulty() != AiDifficulty.EASY && cue != null
                    && (cue.casting() || cue.drawingBow() || cue.recalling());
            if (interrupt || pressed || help != null && help.urgent()) return shot(1, 0);
        }
        if (help != null && c.ready(0) && needLink && help.pressured()) {
            return aim(0, help.point().add(0, 1, 0));
        }
        if (c.ready(2)) {
            if (c.majorB()) {
                Plan dash = escort(c, help, linked);
                if (dash != null) return dash;
            } else if (help != null && help.pressured()) {
                Vec3 field = AiCasterTargeting.shelter(c, help, EchoBeaconSkill.RANGE,
                        EchoBeaconSkill.RADIUS, EchoBeaconSkill.SHIELD_INTERVAL);
                if (field != null) return aim(2, field).protect(help.ally().id());
            } else if (pressed || c.enemy() && c.distance() < SpiritTetherSkill.RANGE && self.hpRatio() < .80f) {
                // Put the next shield pulse on our route. At close range share the field
                // with the attacker for the entry slow, without giving up the shield.
                Vec3 point = self.pos().add(self.velocity().multiply(1, 0, 1).scale(4));
                if (c.enemy() && c.distance() <= EchoBeaconSkill.RADIUS * 1.6)
                    point = self.pos().lerp(impact(c, 3), .5);
                point = within(c, point, EchoBeaconSkill.RADIUS - .8);
                if (!c.clear(point)) point = self.pos();
                return aim(2, point).protect(self.playerId());
            }
        }
        if (c.enemy()) {
            if (c.ready(1) && c.distance() <= SpiritTetherSkill.RANGE - .2
                    && (c.difficulty() == AiDifficulty.EASY || !c.focus().freshControl(6))) return shot(1, 0);
            if (!c.ultimateB() && c.ready(3) && c.distance() <= ConvergingChorusSkill.RANGE + 1) {
                Vec3 center = impact(c, ConvergingChorusSkill.WINDUP_TICKS);
                boolean collapse = nearby(c, center, ConvergingChorusSkill.RADIUS) > 1;
                boolean rescue = help != null && help.pressured() && help.point().distanceToSqr(center) < 36;
                if (collapse || rescue || c.focus().crowdControlled && (linked || pressed)) {
                    if (rescue) {
                        center = center.lerp(help.point(), .55);
                        return aim(3, within(c, center, ConvergingChorusSkill.RANGE - .5)).protect(help.ally().id());
                    }
                    return aim(3, within(c, center, ConvergingChorusSkill.RANGE - .5));
                }
            }
            if (c.ready(0) && c.distance() <= PaperCraneSkill.RANGE - .2
                    && self.hpRatio() > .45f && self.manaRatio() > .24f) return shot(0, 0);
        }
        if (c.ready(0) && self.hpRatio() < .67f) return aim(0, self.pos());
        return c.target() ? basic(MagicBullet.speedBlocksPerActionTick() / HeroProjectileTuning.SPEED) : idle();
    }

    private static Plan escort(Context c, Recipient help, boolean linked) {
        if (help == null || !help.pressured() || c.obs().self().rooted()
                || help.ally().underEnemyTower() || help.ally().hpRatio() > .84f && !help.ally().crowdControlled()) {
            return null;
        }
        Vec3 from = c.obs().self().pos();
        double distance = from.distanceTo(help.point());
        if (distance < 2.8 || c.obs().self().hpRatio() < .4f) return null;
        double range = linked && help.ally() == onlyCandidate(c)
                ? CloudEscortSkill.COVENANT_RANGE : CloudEscortSkill.RANGE;
        Vec3 landing = within(c, help.point(), Math.min(distance - 2, range - .45));
        // Land on the near side, inside both shield rings and out of a multi-hero dive.
        return landing.distanceToSqr(help.point()) <= 9 && nearby(c, landing, 4) < 2 && c.safe(landing)
                ? aim(2, landing).protect(help.ally().id()) : null;
    }

    private static Plan shelter(Context c, Recipient help, boolean linked, boolean pressed) {
        var self = c.obs().self();
        var candidate = onlyCandidate(c);
        if (!CovenantLink.canRecastRescue(c.player())) {
            boolean close = help != null && help.point().distanceToSqr(self.pos())
                    < CovenantShelterSkill.ALLY_RANGE * CovenantShelterSkill.ALLY_RANGE;
            if (help != null && help.urgent() && (close || linked && help.ally() == candidate)) return cast(3);
            return pressed && self.hpRatio() < .37f ? cast(3) : null;
        }
        // R recast is involuntary for a linked ally. Never pull on an ambiguous HUD link,
        // into a live threat, or when the ally can already walk to this position safely.
        if (linked && candidate != null && c.difficulty() != AiDifficulty.EASY
                && candidate.hpRatio() < .27f && (candidate.crowdControlled() || candidate.underEnemyTower())
                && candidate.pos().distanceToSqr(self.pos()) > 25 && nearby(c, candidate.pos(), 6) > 0
                && nearby(c, self.pos(), 7) == 0 && !pressed && c.safe(self.pos())) {
            return cast(3);
        }
        if (!linked && c.retreat() && pressed && c.obs().allies().stream().noneMatch(a ->
                a.alive() && a.pos().distanceToSqr(self.pos()) < 400)) {
            Vec3 delta = c.escape().scale(CovenantShelterSkill.SELF_RETREAT_RANGE);
            if (delta.lengthSqr() > 1 && c.safe(self.pos().add(delta))) return aim(3, self.eyePos().add(delta));
        }
        return null;
    }

    /** Use the HUD link indicator and released ally positions, never a live linked entity. */
    private static AllyHeroView onlyCandidate(Context c) {
        AllyHeroView candidate = null;
        for (var ally : c.obs().allies()) {
            if (!ally.alive() || ally.pos().distanceToSqr(c.obs().self().pos()) > 400) continue;
            if (candidate != null) return null;
            candidate = ally;
        }
        return candidate;
    }
}
