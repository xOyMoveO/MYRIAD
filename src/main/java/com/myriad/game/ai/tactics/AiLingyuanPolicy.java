package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.skills.lingyuan.CloudBreakSkill;
import com.myriad.character.skills.lingyuan.EmbeddedSwords;
import com.myriad.character.skills.lingyuan.HeavenSwordSkill;
import com.myriad.character.skills.lingyuan.SwordResonanceSkill;
import com.myriad.character.skills.lingyuan.SwordVolleySkill;
import com.myriad.character.skills.lingyuan.ThousandSwordsSkill;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;

/** Sword rain duelist or array + Heaven Sword. W, the domain and the chop compete for the same blades. */
final class AiLingyuanPolicy extends AiHeroPolicy {
    private long lastE = -1000;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.LINGYUAN, b, b ? "BBB" : "AAA",
                "wisdom", b ? "defense" : "cooldown", b ? "cooldown" : "defense", "movement_speed");
    }

    @Override String unlockOrder(boolean b) { return b ? "EWQ" : "EQW"; }
    @Override String upgradeOrder(boolean b) { return b ? "EWQ" : "EQW"; }
    @Override void reset() { lastE = -1000; }
    @Override void accepted(Context c, Plan p) {
        if (p.slot() == 2) lastE = c.now();
    }

    @Override double clearRange(Context c) {
        return c.ready(2) && c.obs().self().manaRatio() > .40f ? (c.majorB() ? 13 : 15) : 0;
    }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        var data = PlayerDataProvider.get(c.player());
        boolean pressure = c.incoming() || c.enemy() && c.distance() <= 5;
        if (pressure && (c.retreat() || self.hpRatio() < .35) && c.ready(1) && data.getFlyingSwords() > 0
                && EmbeddedSwords.hasWithinRange(c.player(), self.pos(), EmbeddedSwords.RECALL_RANGE)) return cast(1);
        if (c.retreat()) {
            if (!self.rooted() && c.ready(0) && (pressure || c.enemy() && c.distance() < 9)) {
                Vec3 exit = self.pos().add(c.escape().scale(CloudBreakSkill.DASH_RANGE));
                if (c.safe(exit)) return aim(0, exit.add(0, 1, 0));
            }
            return idle();
        }
        if (!c.target()) return idle();
        long age = c.now() - lastE;
        if (!c.majorB() && age <= 6) return track(SwordVolleySkill.SPEED);
        boolean primed = c.passiveB() ? data.getBuff(SwordResonanceSkill.READY_BUFF) > 0 : data.getSwordQi() >= 2;
        if (primed && c.distance() <= basicRange(c) && VanillaMeleeAttack.canStrike(c.player())) return basic(0);
        if (!c.enemy()) {
            if (c.farm().waveClear() && c.farm().kind() != AiFarmTarget.Kind.STRUCTURE
                    && c.distance() <= clearRange(c)) return volley(c);
            return basic(0);
        }

        Vec3 mark = c.focus().lastKnownPos;
        boolean domain = !c.ultimateB() && data.getBuff(EmbeddedSwords.UA_CAP_KEY) > 0;
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean control = c.focus().crowdControlled;
        boolean teamFight = c.alliedFollowUp(mark);
        if (domain && data.getBuff(ThousandSwordsSkill.RECAST_BUFF) > 0 && c.ready(3)) {
            // Pull into the visible center while blades still intersect the target. Staying in the outer
            // rain otherwise yields more damage than converging immediately on an empty center.
            var memory = AbilityRuntime.context(c.player(), FirstGroupSkills.byId(c.build().ultimateId())).memory();
            if (memory.point != null && mark.distanceToSqr(memory.point) <= (easy ? 16 : 6.25)
                    && (control || teamFight || memory.until - c.now() <= (easy ? 35 : 60))) return cast(3);
        }
        int blades = 0, lines = 0;
        if (!domain && data.getFlyingSwords() > 0 && (c.ready(1) || c.ultimateB() && c.ready(3))) {
            Vec3 intercept = c.difficulty() == AiDifficulty.HARD && !control
                    ? mark.add(c.focus().lastKnownVel.scale(EmbeddedSwords.RECALL_ACTION_TICKS * .5)) : mark;
            for (var sword : EmbeddedSwords.active(c.player())) {
                if (self.pos().distanceToSqr(sword.pos()) > EmbeddedSwords.RECALL_RANGE * EmbeddedSwords.RECALL_RANGE) continue;
                blades++;
                if (crosses(self.pos(), sword.pos(), intercept)) lines++;
            }
        }
        boolean empowered = blades >= HeavenSwordSkill.ENHANCE_MIN_SWORDS;
        boolean opening = c.focus().recentOpening(c.now()) && self.hpRatio() > .52 && !c.incoming();
        boolean window = c.commit() || teamFight || control;
        if (!domain && c.ready(3) && window && c.distance() < 13.5) {
            if (!c.ultimateB()) return shot(3, 0);
            // The chop locks direction for 30 ticks. Prefer a slowed, rooted, or engaged enemy.
            if (empowered && (control || teamFight || opening || easy || age >= 15 && age <= 75
                    || c.focus().lastKnownVel.horizontalDistanceSqr() < .014)) return shot(3, 0);
        }
        if (c.ready(1) && blades > 0) {
            boolean holdArray = c.majorB() && age < 22 && self.hpRatio() > .55f && !c.incoming();
            if (opening && !holdArray && lines > 0 && (teamFight || c.focus().lastKnownHp < c.focus().lastKnownMaxHp * .35))
                return cast(1);
            if (!holdArray && (lines >= (easy ? 1 : 2) || pressure && (empowered || self.hpRatio() < .62f))) {
                return cast(1);
            }
        }
        if (c.ready(2) && c.distance() < (c.majorB() ? 13.5 : 15.6)) return volley(c);
        if (c.commit() && !self.rooted() && c.distance() > 3.6 && c.distance() <= CloudBreakSkill.DASH_RANGE && c.ready(0)
                && c.safe(self.pos().add(mark.subtract(self.pos()).multiply(1, 0, 1).normalize()
                        .scale(CloudBreakSkill.DASH_RANGE)))) return shot(0, 0);
        return basic(0);
    }

    private Plan volley(Context c) { return shot(2, c.majorB() ? 0 : SwordVolleySkill.SPEED); }

    private static boolean crosses(Vec3 from, Vec3 to, Vec3 mark) {
        Vec3 line = to.subtract(from).multiply(1, 0, 1);
        double t = mark.subtract(from).dot(line) / Math.max(.01, line.lengthSqr());
        return t > 0 && t <= 1 && mark.subtract(from.add(line.scale(t))).horizontalDistanceSqr() < 1.32;
    }
}
