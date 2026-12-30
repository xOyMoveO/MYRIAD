package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.sulan.GaleThrustSkill;
import com.myriad.character.skills.sulan.ReturningWindBladeSkill;
import com.myriad.character.skills.sulan.SpiritWindMarkSkill;
import com.myriad.character.skills.sulan.ThousandWindDashSkill;
import com.myriad.character.skills.sulan.WindComboBladeSkill;
import com.myriad.character.skills.sulan.WindDomainSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.character.skills.sulan.WindWalkingBladeSkill;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Protect a moving field with wind wall, or chain through the eyes left by two projectiles. */
final class AiSulanPolicy extends AiHeroPolicy {
    private long markArrives;

    @Override AiProgressionManager.HeroBuild build(boolean b) {
        return profile(CharacterType.SULAN, b, b ? "BBA" : "AAB", "strength",
                b ? "cooldown" : "movement_speed", b ? "movement_speed" : "defense", b ? "defense" : "cooldown");
    }

    @Override String unlockOrder(boolean b) { return "WQE"; }
    @Override String upgradeOrder(boolean b) { return b ? "QEW" : "QWE"; }
    @Override void reset() { markArrives = 0; }
    @Override void accepted(Context c, Plan p) {
        if (p.slot() == 1) markArrives = c.now() + (long) Math.ceil(c.distance() * 20 / SpiritWindMarkSkill.BLOCKS_PER_SECOND) + 2;
    }

    @Override double clearRange(Context c) {
        if (c.obs().self().manaRatio() < .42f) return 0;
        if (c.majorB() && c.ready(2)) return ReturningWindBladeSkill.RANGE - .4;
        return c.ready(1) ? SpiritWindMarkSkill.RANGE - .4 : 0;
    }

    @Override Plan decide(Context c) {
        var self = c.obs().self();
        var data = PlayerDataProvider.get(c.player());
        boolean easy = c.difficulty() == AiDifficulty.EASY;
        if (!c.majorB() && c.ready(2)) {
            var wall = intercept(c);
            if (wall != null) return wall;
        }
        boolean chain = GaleThrustSkill.hasOpenWindow(c.player());
        if (c.retreat()) {
            if (!chain && !self.rooted() && c.ready(0) && (c.incoming() || c.enemy() && c.distance() < 10)) {
                Vec3 exit = self.pos().add(c.escape().scale(GaleThrustSkill.RANGE));
                if (c.safe(exit)) return aim(0, exit.add(0, 1, 0));
            }
            return idle();
        }
        if (!c.target()) return idle();
        boolean primed = data.getBuff(c.passiveB() ? WindComboBladeSkill.READY_BUFF : WindWalkingBladeSkill.READY_BUFF) > 0;
        if (primed && c.distance() <= basicRange(c) && VanillaMeleeAttack.canStrike(c.player())) return basic(0);
        if (!c.enemy()) {
            if (c.farm().kind() != AiFarmTarget.Kind.STRUCTURE && c.farm().waveClear() && c.distance() <= clearRange(c)) {
                return c.majorB() && c.ready(2) ? shot(2, ReturningWindBladeSkill.PROJECTILE_SPEED)
                        : shot(1, SpiritWindMarkSkill.PROJECTILE_SPEED);
            }
            return basic(0);
        }

        Vec3 mark = c.focus().lastKnownPos;
        var eyes = WindEyes.active(c.player());
        boolean field = c.ultimateB() && data.getBuff(c.build().ultimateId()) > 0;
        if (c.ultimateB() && c.ready(3)) {
            if (field && c.distance() <= WindDomainSkill.PULL_ENEMY_RADIUS && !eyes.isEmpty()) {
                int remaining = data.getBuff(c.build().ultimateId() + "_recast");
                if (remaining > 0 && (remaining < (easy ? 54 : 76) || c.distance() > 4 || self.hpRatio() < .45f)) {
                    return cast(3);
                }
            } else if (!field && c.distance() < 6.5 && (c.commit() || c.incoming() || c.distance() < 4)) {
                return cast(3);
            }
        }

        boolean engage = c.commit() && !self.rooted();
        if (engage && !c.ultimateB() && c.ready(3) && !eyes.isEmpty() && (!chain || eyes.size() >= 2)) {
            var first = route(c, mark, eyes);
            if (first != null) return aim(3, first);
        }
        // Recasts require another reachable eye and 20 mana. Any other active spell ends the chain.
        if (engage && c.ready(0) && c.distance() <= GaleThrustSkill.RANGE && !field
                && (!chain || self.mana() >= GaleThrustSkill.RECAST_MANA && GaleThrustSkill.windowTicks(c.player()) > 2)) {
            Vec3 end = self.pos().add(mark.subtract(self.pos()).multiply(1, 0, 1).normalize().scale(GaleThrustSkill.RANGE));
            if (!eyes.isEmpty()) {
                var eye = GaleThrustSkill.findReachableEyeOnAim(c.player(), self.pos(), end);
                if (eye != null && (c.distance() > 4 || eye.pos().distanceToSqr(mark) < 10) && c.safe(end)) {
                    return shot(0, 0);
                }
            }
            boolean chase = c.distance() > 5.5 && (easy || c.now() >= markArrives);
            if (!chain && chase && !c.ready(1) && c.safe(end)) return shot(0, 0);
        }
        if (c.ready(1) && c.distance() < SpiritWindMarkSkill.RANGE - .3) return shot(1, SpiritWindMarkSkill.PROJECTILE_SPEED);
        if (c.majorB() && c.ready(2) && c.distance() < ReturningWindBladeSkill.RANGE) {
            return shot(2, ReturningWindBladeSkill.PROJECTILE_SPEED);
        }
        return basic(0);
    }

    private static Plan intercept(Context c) {
        var self = c.obs().self();
        boolean hard = c.difficulty() == AiDifficulty.HARD;
        for (var hazard : c.obs().visibleHazards()) {
            boolean block = hazard.threatEta(self.pos(), 1.8, .6, c.now()) <= (hard ? 8 : 5);
            if (c.difficulty() != AiDifficulty.EASY && !block) {
                var dir = hazard.approxDirection().multiply(1, 0, 1).normalize();
                for (var ally : c.obs().allies()) {
                    if (!ally.alive() || ally.pos().distanceToSqr(self.pos()) > 64) continue;
                    double eta = hazard.threatEta(ally.pos(), 1.8, .4, c.now(), ally.velocity());
                    if (eta > (hard ? 8 : 5)) continue;
                    var offset = ally.pos().add(ally.velocity().multiply(1, 0, 1).scale(eta)).subtract(self.pos());
                    double behind = offset.dot(dir);
                    // The wall starts at our body and sweeps outward. A shot between
                    // the wall and an ally behind us cannot be caught retroactively.
                    if (behind < -1 || Math.abs(offset.x * dir.z - offset.z * dir.x) > 2.8
                            || hazard.speed() > .01 && eta * hazard.speed() < behind + .25) continue;
                    block = true;
                    break;
                }
            }
            if (block) return aim(2, self.eyePos().subtract(hazard.approxDirection().scale(3)));
        }
        if (c.enemy() && c.distance() > 4 && c.difficulty() != AiDifficulty.EASY) {
            var cue = c.obs().cueFor(c.focus().id);
            if (cue != null && cue.facingSelf() && (cue.drawingBow() || hard && cue.casting() && cue.role().isRanged())) {
                return shot(2, 0);
            }
        }
        return null;
    }

    /** The client locks the whole route. A safe first eye alone does not protect the final landing. */
    private static Vec3 route(Context c, Vec3 mark, List<WindEyes.Eye> eyes) {
        var self = c.obs().self();
        var refs = eyes.stream().map(WindEyes.Eye::ref).toList();
        WindEyes.EyeRef near = null;
        double best = ThousandWindDashSkill.IMPACT_RADIUS * ThousandWindDashSkill.IMPACT_RADIUS;
        for (var ref : refs) {
            double d = ref.pos().distanceToSqr(mark);
            if (d < best && ref.expiresAt() > c.now() + ThousandWindDashSkill.WINDUP_TICKS + 4) {
                near = ref;
                best = d;
            }
        }
        if (near == null) return null;
        var route = ThousandWindDashSkill.planRoute(self.pos(), self.eyePos(), near.pos().subtract(self.eyePos()),
                refs, c.now(), null, null);
        if (route.isEmpty() || route.getFirst().id() != near.id()) return null;
        for (var leg : route) if (!c.safe(leg.pos())) return null;
        if (route.getLast().pos().distanceToSqr(mark) > 64 && self.hpRatio() < .6f) return null;
        return near.pos();
    }
}
