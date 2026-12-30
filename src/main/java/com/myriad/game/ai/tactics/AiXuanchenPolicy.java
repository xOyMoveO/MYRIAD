package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiCasterTargeting.ally;
import static com.myriad.game.ai.tactics.AiCasterTargeting.impact;
import static com.myriad.game.ai.tactics.AiCasterTargeting.nearby;
import static com.myriad.game.ai.tactics.AiCasterTargeting.within;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.xuanchen.HeavenCoverArraySkill;
import com.myriad.character.skills.xuanchen.InkBoltVolleySkill;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.character.skills.xuanchen.InkProtectionArraySkill;
import com.myriad.character.skills.xuanchen.PairedPortalSkill;
import com.myriad.character.skills.xuanchen.SealedBoundarySkill;
import com.myriad.character.skills.xuanchen.SpiritBindSkill;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.MagicBullet;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import net.minecraft.world.phys.Vec3;

/** Launch through the near portal, or use both ends as defensive fields and an escape route. */
final class AiXuanchenPolicy extends AiHeroPolicy {
    private static final MoveInput CROUCH = new MoveInput(0, 0, false, false, true);
    private enum Line { DIRECT, CONNECTED, OFF_AXIS }
    private long volleyUntil;
    private long portalHold;
    private long lastShift = -100;

    @Override AiProgressionManager.HeroBuild build(boolean alternate) {
        return alternate
                ? profile(CharacterType.XUANCHEN, true, "ABA", "defense", "wisdom", "cooldown", "movement_speed")
                : profile(CharacterType.XUANCHEN, false, "BAB", "wisdom", "cooldown", "defense", "movement_speed");
    }

    @Override String upgradeOrder(boolean alternate) { return alternate ? "EQW" : "QEW"; }
    @Override double basicRange(Context c) { return MagicBullet.MAX_RANGE - .25; }
    @Override void reset() { volleyUntil = portalHold = 0; lastShift = -100; }

    @Override void accepted(Context c, Plan p) {
        if (p.slot() == 1 && !c.retreat()) portalHold = c.now() + 15;
        if (!c.majorB() && p.slot() == 2) {
            volleyUntil = c.now() + InkBoltVolleySkill.WINDUP_TICKS
                    + (InkBoltVolleySkill.SHOTS - 1) * InkBoltVolleySkill.SHOT_GAP_TICKS;
        }
    }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        if (c.retreat()) return withdraw(c);
        boolean portal = InkPortals.hasActivePortal(c.player());
        Line line = portal && c.enemy() ? line(c) : Line.DIRECT;
        // Each bolt samples the reticle anew. Don't turn away to place an array mid-volley.
        if (c.now() <= volleyUntil && c.enemy()) {
            return throughDoor(c, track(InkBoltVolleySkill.SPEED), line == Line.CONNECTED);
        }

        boolean danger = c.incoming() || c.enemy() && c.distance() < 5;
        if (c.majorB() && c.ready(2)) {
            var help = ally(c, InkProtectionArraySkill.RANGE, false);
            if (help != null && help.pressured() && (help.urgent() || help.ally().hpRatio() < .78f
                    || help.ally().crowdControlled())) {
                // The far portal mirrors this field, so the primary goes to the injured teammate.
                Vec3 field = AiCasterTargeting.shelter(c, help, InkProtectionArraySkill.RANGE,
                        InkProtectionArraySkill.RADIUS, InkProtectionArraySkill.WARNING_TICKS);
                if (field != null) return aim(2, field).protect(help.ally().id());
            }
            if (danger && self.hpRatio() < .65f) return aim(2, self.pos()).protect(self.playerId());
        }
        if (!c.target()) return idle();
        if (c.enemy()) {
            var target = c.focus();
            boolean grouped = nearby(c, target.lastKnownPos, 4.5) >= 2;
            boolean peel = c.micro() != null && c.micro().protectAllyId() != null;
            boolean burst = target.lastKnownHp + target.lastKnownShield < target.lastKnownMaxHp * .38f;
            boolean urgent = danger || (peel || burst || target.crowdControlled) && c.distance() <= SpiritBindSkill.RANGE;

            if (!portal && !urgent && c.ready(1) && (c.ready(0) || !c.majorB() && c.ready(2))
                    && c.distance() >= 6.5 && c.distance() <= 21 && canFollowUp(c)) {
                // Keep a forward cone beyond the exit. Dropping it on the target overshoots a kiter.
                double range = PairedPortalSkill.range(self.skillLevels()[1]) - .6;
                double gap = c.difficulty() == AiDifficulty.EASY ? 5 : 3.3;
                Vec3 exit = within(c, impact(c, 3), Math.min(range, c.distance() - gap));
                if (c.safe(exit)) return aim(1, exit).move(MoveInput.NONE);
            }

            boolean extended = line == Line.CONNECTED;
            if (line != Line.OFF_AXIS && c.ready(0) && (!target.freshControl(5) || c.distance() > 7 || danger)
                    && (c.distance() <= SpiritBindSkill.RANGE || extended)) {
                return throughDoor(c, shot(0, SpiritBindSkill.SPEED), extended);
            }
            if (c.ready(3)) {
                if (c.ultimateB() && (grouped || target.crowdControlled || peel || burst)
                        && c.distance() <= SealedBoundarySkill.RANGE + 1) {
                    return aim(3, within(c, impact(c, 8), SealedBoundarySkill.RANGE - .4));
                }
                if (!c.ultimateB() && (grouped || peel || self.hpRatio() < .65f)
                        && (c.distance() < HeavenCoverArraySkill.RADIUS || portalPressure(c))) {
                    return cast(3);
                }
            }
            if (!c.majorB() && line != Line.OFF_AXIS && c.ready(2)
                    && (c.distance() <= InkBoltVolleySkill.RANGE || extended)) {
                return throughDoor(c, shot(2, InkBoltVolleySkill.SPEED), extended);
            }
        }
        // Stay at the entrance through the input recovery between W, Q and E. An ordinary
        // basic doesn't refract, so it is also safe when an approaching flank bypasses the exit.
        Plan staff = basic(MagicBullet.speedBlocksPerActionTick() / HeroProjectileTuning.SPEED);
        return throughDoor(c, staff, line == Line.CONNECTED && c.now() < portalHold);
    }

    private static boolean canFollowUp(Context c) {
        int slot = c.ready(0) ? 0 : 2;
        int[] levels = c.obs().self().skillLevels();
        float portal = FirstGroupSkills.node("xuanchen", 3).manaCost(levels[1]);
        float spell = FirstGroupSkills.node("xuanchen", slot == 0 ? 2 : 4).manaCost(levels[slot]);
        return c.obs().self().mana() >= portal + spell;
    }

    private static Line line(Context c) {
        Vec3 self = c.obs().self().pos();
        Vec3 victim = c.focus().lastKnownPos;
        for (Vec3 entry : InkPortals.activeEndpoints(c.player())) {
            if (entry.distanceToSqr(self) > InkPortals.REFRACT_ENTRY_RADIUS * InkPortals.REFRACT_ENTRY_RADIUS) continue;
            Vec3 exit = InkPortals.fartherPortal(c.player(), entry);
            Vec3 line = victim.subtract(exit);
            return line.length() <= InkPortals.REFRACT_SNAP_RANGE
                    && line.normalize().dot(victim.subtract(self).normalize()) > .87
                    ? Line.CONNECTED : Line.OFF_AXIS;
        }
        return Line.DIRECT;
    }

    private static Plan throughDoor(Context c, Plan plan, boolean connected) {
        return connected && !c.incoming() && c.distance() > 5 ? plan.move(MoveInput.NONE) : plan;
    }

    private static boolean portalPressure(Context c) {
        double radius = HeavenCoverArraySkill.PORTAL_RESONANCE_RADIUS;
        for (Vec3 end : InkPortals.activeEndpoints(c.player())) {
            if (c.focus().lastKnownPos.distanceToSqr(end) <= radius * radius) return true;
        }
        return false;
    }

    private Plan withdraw(Context c) {
        var self = c.obs().self();
        Vec3 escape = c.escape();
        if (!self.rooted() && escape.lengthSqr() > .5 && c.difficulty() != AiDifficulty.EASY) {
            if (InkPortals.hasActivePortal(c.player())) {
                for (Vec3 entry : InkPortals.activeEndpoints(c.player())) {
                    if (entry.distanceToSqr(self.pos()) > 2) continue;
                    Vec3 end = InkPortals.fartherPortal(c.player(), entry);
                    if (end.subtract(self.pos()).dot(escape) < 4 || nearby(c, end, 5) > 0 || !c.safe(end)) continue;
                    // Shift is the ordinary travel input. Don't keep crouching through its reuse lock.
                    if (c.now() - lastShift >= InkPortals.PORTAL_REUSE_TICKS) lastShift = c.now();
                    if (c.now() - lastShift < 4) return idle().move(CROUCH);
                }
            } else if (c.ready(1) && (c.enemy() && c.distance() < 9 || c.incoming())) {
                Vec3 end = self.pos().add(escape.scale(9));
                if (nearby(c, end, 5) == 0 && c.safe(end)) return aim(1, end).move(MoveInput.NONE);
            }
        }
        if (c.majorB() && c.ready(2) && (c.incoming() || c.enemy() && c.distance() < 7)) {
            return aim(2, self.pos().add(escape.scale(1.5))).protect(self.playerId());
        }
        return c.enemy() && c.distance() <= 8 && c.ready(0) && line(c) != Line.OFF_AXIS
                ? shot(0, SpiritBindSkill.SPEED) : idle();
    }
}
