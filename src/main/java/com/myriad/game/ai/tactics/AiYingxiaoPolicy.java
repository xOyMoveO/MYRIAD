package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.yingxiao.DeathMark;
import com.myriad.character.skills.yingxiao.NightAmbushSkill;
import com.myriad.character.skills.yingxiao.ShadowAssaultSkill;
import com.myriad.character.skills.yingxiao.ShadowClones;
import com.myriad.character.skills.yingxiao.ShadowDaggerSkill;
import com.myriad.character.skills.yingxiao.ShadowReturnSkill;
import com.myriad.character.skills.yingxiao.ShadowShieldSkill;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;

/** Set up crossfire before throwing daggers. Leave via an actual owned shadow, never a remembered target. */
final class AiYingxiaoPolicy extends AiHeroPolicy {
    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.YINGXIAO, b, b ? "BBB" : "AAA",
                "strength", b ? "cooldown" : "movement_speed", b ? "movement_speed" : "cooldown", "defense");
    }

    @Override String unlockOrder(boolean b) { return "QEW"; }

    @Override double clearRange(Context c) {
        return c.ready(0) && c.obs().self().manaRatio() > .4f && !ShadowClones.hasVanishStealth(c.player())
                ? ShadowDaggerSkill.RANGE - .5 : 0;
    }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        var data = PlayerDataProvider.get(c.player());
        boolean vanish = ShadowClones.hasVanishStealth(c.player());
        boolean pressured = c.incoming() || c.enemy() && c.distance() <= 5;
        boolean threatened = c.retreat() || pressured && self.hpRatio() < .37f;
        boolean returnE = c.majorB() && data.getBuff(c.build().majorId() + "_recast") > 0;
        boolean returnR = !c.ultimateB() && data.getBuff(c.build().ultimateId() + "_recast") > 0;
        boolean returning = returnE || returnR;
        boolean marked = data.getBuff(DeathMark.BUFF_TTL) > 0;


        if (c.ultimateB() && c.ready(3) && (self.isCrowdControlled() || threatened && pressured)) {
            Plan cleanse = shield(c);
            if (cleanse != null) return cleanse;
        }
        if (returning && !self.rooted()) {
            // Let the mark collect damage, then leave before the return window closes.
            boolean breakOff = !c.commit() && c.enemy() && !marked && self.hpRatio() < .62f;
            boolean reinforced = c.enemy() && !isolated(c, c.focus().lastKnownPos)
                    && !c.focus().crowdControlled && c.difficulty() != AiDifficulty.EASY;
            if (threatened || breakOff || reinforced) {
                if (returnE && c.ready(2) && safeReturn(c, false)) return cast(2);
                if (returnR && c.ready(3) && safeReturn(c, true)) return cast(3);
            }
        }
        if (c.retreat()) {
            if (vanish) return idle();
            if (c.ready(1) && (pressured || c.enemy() && c.distance() < 12)) return cast(1);
            if (pressured && c.ready(2) && !returnE && !self.rooted()) {
                Vec3 exit = self.pos().add(c.escape().scale(c.majorB() ? 6.4 : ShadowAssaultSkill.DASH_DISTANCE));
                if (c.safe(exit)) return aim(2, c.majorB() ? exit : exit.add(0, 1, 0));
            }
            return idle();
        }
        if (!c.target()) return idle();
        if (!c.enemy()) {
            if (vanish && c.farm().kind() != AiFarmTarget.Kind.STRUCTURE) return idle();
            if (c.farm().kind() != AiFarmTarget.Kind.STRUCTURE && c.farm().waveClear() && c.distance() <= clearRange(c)) {
                return shot(0, ShadowDaggerSkill.SPEED);
            }
            return basic(0);
        }

        Vec3 mark = c.focus().lastKnownPos;
        Vec3 facing = Vec3.directionFromRotation(0, c.focus().lastKnownYaw);
        Vec3 dir = mark.subtract(self.pos()).multiply(1, 0, 1).normalize();
        boolean behind = dir.dot(facing) > .5;
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        boolean finish = c.focus().lastKnownHp + c.focus().lastKnownShield < c.focus().lastKnownMaxHp * .31f;
        boolean alone = isolated(c, mark);
        boolean engage = c.commit() && !self.rooted() && (alone || c.focus().crowdControlled
                || !c.passiveB() && self.hpRatio() > .67 && c.alliedFollowUp(mark));
        boolean linked = data.getBuff(ShadowClones.BUFF_COUNT) > 0 && !ShadowClones.linkedClones(c.player()).isEmpty();

        // Do not spend a return window repeatedly turning into a fed opponent.
        // When the victim just committed into our partner, mark first and keep the
        // gap closer for the chase instead of spending stealth in melee.
        if (!c.commit() && returning && c.difficulty() == AiDifficulty.HARD && pressured
                && AiHardTrade.unsupported(c.obs(), c.focus(), c.now()) && !self.rooted()) {
            if (returnE && c.ready(2) && safeReturn(c, false)) return cast(2);
            if (returnR && c.ready(3) && safeReturn(c, true)) return cast(3);
        }
        if (c.focus().recentOpening(c.now()) && engage && !c.ultimateB() && !returning && !marked
                && c.ready(3) && c.ready(0) && c.distance() < 7.5 && c.alliedFollowUp(mark)
                && c.safe(mark.subtract(facing.scale(1.3)))) return shot(3, 0);
        if (c.ready(0) && c.distance() < ShadowDaggerSkill.RANGE && (marked || linked && !vanish || finish)) {
            return shot(0, ShadowDaggerSkill.SPEED);
        }
        if (c.distance() < basicRange(c) && (behind || vanish || marked) && VanillaMeleeAttack.canStrike(c.player())) {
            return basic(0);
        }
        if (engage && !c.ultimateB() && !returning && c.ready(3) && c.distance() < (c.focus().crowdControlled ? 7.8 : 6.5)
                && c.safe(mark.subtract(facing.scale(1.3)))) return shot(3, 0);
        if (engage && !vanish && !marked && !returning && c.ready(1) && c.distance() > 7.5
                && c.distance() < (easy ? 10 : 14) && self.manaRatio() > .45f) return cast(1);
        if (engage && c.ready(2) && c.distance() > 3.5 && !marked) {
            if (c.majorB() && !returning && c.distance() < ShadowReturnSkill.DASH_DISTANCE - .4 && c.safe(mark)) {
                return shot(2, 0);
            }
            if (!c.majorB() && c.distance() < ShadowAssaultSkill.DASH_DISTANCE && (c.distance() > 5.5 || behind)
                    && c.safe(self.pos().add(dir.scale(ShadowAssaultSkill.DASH_DISTANCE)))) return shot(2, 0);
        }
        if (vanish && !easy && c.distance() > 4 && data.getBuff(c.build().normal2Id()) > 18) return track(0);
        if (c.ultimateB() && c.ready(3) && linked && !vanish && c.distance() <= ShadowShieldSkill.SPIN_RADIUS) {
            var clone = ShadowClones.findForSwap(c.player());
            if (clone != null && clone.pos().distanceToSqr(mark) <= 11 && c.safe(clone.pos())) return cast(3);
        }
        if (c.ready(0) && c.distance() < ShadowDaggerSkill.RANGE - .3) return shot(0, ShadowDaggerSkill.SPEED);
        return basic(0);
    }

    private static boolean isolated(Context c, Vec3 mark) {
        for (var other : c.obs().visibleEnemies()) {
            if (!other.id().equals(c.focus().id) && other.pos().distanceToSqr(mark)
                    <= NightAmbushSkill.ISOLATION_RADIUS * NightAmbushSkill.ISOLATION_RADIUS) return false;
        }
        return true;
    }

    private static boolean safeReturn(Context c, boolean ultimate) {
        for (var clone : ShadowClones.active(c.player())) {
            if (clone.isUltimate() != ultimate || !c.safe(clone.pos())
                    || AiCasterTargeting.nearby(c, clone.pos(), 4) > 0) continue;
            if (clone.pos().subtract(c.obs().self().pos()).dot(c.escape()) > 1.5
                    || c.enemy() && clone.pos().distanceTo(c.focus().lastKnownPos) > c.distance() + 2) return true;
        }
        return false;
    }

    private static Plan shield(Context c) {
        var clone = ShadowClones.findForSwap(c.player());
        if (clone != null) return c.safe(clone.pos()) ? cast(3) : null;
        var self = c.obs().self();
        Vec3 away = c.escape();
        if (!c.safe(self.pos().add(away.scale(ShadowShieldSkill.RECOIL_DISTANCE)))) return null;
        return aim(3, self.eyePos().subtract(away.scale(5))).move(new MoveInput(-1, 0, false, false, false));
    }
}
