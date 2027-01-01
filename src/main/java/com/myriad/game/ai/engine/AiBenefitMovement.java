package com.myriad.game.ai.engine;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.skills.qingluo.HeartPillArraySkill;
import com.myriad.character.skills.qingluo.SpiritBuds;
import com.myriad.character.skills.xuanchen.InkPortals;
import com.myriad.character.skills.yunsheng.ConvergingChorusSkill;
import com.myriad.character.skills.yunsheng.EchoBeaconSkill;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMotionController.MoveInput;
import com.myriad.game.ai.engine.AiAllyEffects.Kind;
import com.myriad.game.ai.engine.AiAllyEffects.View;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import net.minecraft.world.phys.Vec3;

/** A local amendment to the chosen route. Never change combat targets, cast a
 * teammate's ability, or assume a field will still exist on arrival. */
final class AiBenefitMovement {
    private static final MoveInput CROUCH = new MoveInput(0, 0, false, false, true);
    private record Choice(View effect, Vec3 point, double score) {}
    private View active, visited;
    private long started, enteredAt, resumeRouteUntil, tryAgainAt;
    private Vec3 expectedExit;
    private int usedGate, usedPartner;
    private boolean enter;

    void reset() {
        active = visited = null;
        expectedExit = null;
        started = resumeRouteUntil = tryAgainAt = 0;
        usedGate = usedPartner = 0;
        enter = false;
    }

    Vec3 steer(ServerPlayer player, AiObservation obs, AiMicroEngine.Decision action, Vec3 goal,
               AiNavigator navigator, AiDifficulty tier, boolean urgent, long now) {
        enter = false;
        var self = obs.self();
        Vec3 here = self.pos();
        if (expectedExit != null && here.distanceToSqr(expectedExit) < 4) {
            tryAgainAt = now + InkPortals.PORTAL_REUSE_TICKS;
            expectedExit = null;
        }
        if (goal == null || obs.benefits().isEmpty() || self.stunned() || self.rooted()
                || self.dashing() || self.casting() || self.inOwnFountain() || action.allowTowerDive()
                || action.stance() == Stance.PEEL_ALLY || obs.nearDanger(here, .65)
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, here)) {
            active = null;
            return goal;
        }
        for (var shot : obs.visibleHazards()) {
            if (shot.threatEta(here, player.getBbHeight(), .45, now) <= 7) return goal;
        }

        boolean retreat = action.stance() == Stance.RETREAT;
        if (urgent && !retreat && here.distanceToSqr(goal) < 16 * 16) return goal;
        if (action.focusEnemyId() != null && !retreat) {
            for (var enemy : obs.visibleEnemies()) {
                if (enemy.id().equals(action.focusEnemyId()) && (enemy.hpRatio() <= .30f
                        || enemy.crowdControlled() || enemy.pos().distanceToSqr(here) < 5 * 5)) return goal;
            }
        }
        boolean hard = tier == AiDifficulty.HARD;
        if (active != null && now - started >= (isBud(active) ? 60 : hard ? 54 : 40)) {
            // Avoid camping for a second cast or repeatedly re-entering an expiring circle.
            visited = active;
            active = null;
            resumeRouteUntil = now + 60;
        }
        Choice best = null;
        for (View v : obs.benefits()) {
            if (v.until() <= now + 1 || tier == AiDifficulty.EASY && !isBud(v)) continue;
            Choice next;
            if (v.kind() == Kind.GATE) {
                if (!retreat && action.focusEnemyId() != null) continue;
                next = gate(player, obs, goal, v, hard, retreat, now);
            } else {
                if (urgent || now < resumeRouteUntil && same(visited, v)) continue;
                if (!isBud(v) && (action.stance() == Stance.ENGAGE || action.stance() == Stance.PURSUE_LAST_KNOWN))
                    continue;
                next = switch (v.kind()) {
                    case BUD, RIPE_BUD -> bud(player, obs, goal, v, tier, retreat, now);
                    case WIND_WALL, ICE, BARRICADE -> cover(obs, goal, v, hard, retreat, now);
                    case THREAD -> keepThread(obs, goal, v, retreat, now);
                    default -> field(obs, goal, v, hard, retreat, now);
                };
            }
            if (next == null || best != null && next.score <= best.score) continue;
            if (!safe(obs, next.point, now) || obs.unsafeDash(next.point)
                    || here.distanceToSqr(next.point) > .64 && !navigator.canEvade(player, obs, here, next.point, now)) continue;
            best = next;
        }
        if (best == null) {
            if (active != null && enteredAt != 0 && active.kind() != Kind.GATE) {
                visited = active;
                resumeRouteUntil = now + 30;
            }
            active = null;
            return goal;
        }
        if (!same(active, best.effect)) {
            started = now;
            enteredAt = 0;
        }
        active = best.effect;
        if (here.distanceToSqr(active.center()) <= active.radius() * active.radius()) {
            if (enteredAt == 0) enteredAt = now;
            enter = active.kind() == Kind.GATE;
        }
        return best.point;
    }

    /** Sneak for one input tick. The caster independently checks LOS, landing,
     * root, invisibility and reuse. A missed crossing only gets a short backoff. */
    MoveInput input(MoveInput normal, AiObservation obs, long now) {
        if (!enter) return normal;
        usedGate = active.instance();
        usedPartner = 0;
        for (View v : obs.benefits()) {
            if (v.kind() == Kind.GATE && v.center().equals(active.other())) usedPartner = v.instance();
        }
        expectedExit = active.other();
        tryAgainAt = now + 12;
        return CROUCH;
    }

    private Choice gate(ServerPlayer player, AiObservation obs, Vec3 goal, View gate,
                        boolean hard, boolean retreat, long now) {
        if (player.isInvisible() || now < tryAgainAt && (gate.instance() == usedGate || gate.instance() == usedPartner))
            return null;
        Vec3 here = obs.self().pos(), entry = gate.center(), exit = gate.other();
        double walk = here.distanceTo(entry);
        if (walk > (hard ? 7 : 4.5) || gate.until() - now < walk * 4 + 2) return null;
        double saved = here.distanceTo(goal) - exit.distanceTo(goal) - walk;
        if (saved < (hard ? 3.5 : 6) || !safe(obs, exit, now)) return null;
        if (retreat && walk > gate.radius() && goal.distanceTo(entry) > goal.distanceTo(here) + .25) return null;
        for (var enemy : obs.visibleEnemies()) {
            if (enemy.pos().distanceToSqr(exit) < (retreat ? 100 : 64)
                    || retreat && enemy.pos().distanceToSqr(exit) < 20 * 20 && enemy.pos().distanceTo(exit) < enemy.pos().distanceTo(here)
                    || enemy.pos().distanceToSqr(entry) < 16 && walk > gate.radius()) return null;
        }
        if (!AbilityTargeting.canStand(player, exit)) return null;
        return new Choice(gate, entry, 25 + saved);
    }

    private static boolean isBud(View v) {
        return v.kind() == Kind.BUD || v.kind() == Kind.RIPE_BUD;
    }

    /** A pickup is consumed once. Allow a short reversal even if this costs forward progress. */
    private Choice bud(ServerPlayer player, AiObservation obs, Vec3 goal,
                       View v, AiDifficulty tier, boolean retreat, long now) {
        var here = obs.self().pos();
        var center = v.center();
        double hp = obs.self().hpRatio();
        boolean ripe = v.kind() == Kind.RIPE_BUD;
        boolean following = same(active, v);
        boolean cleanse = ripe && AbilityRuntime.isSlowed(player);
        float missing = obs.self().maxHealth() - obs.self().health();
        if (!cleanse && missing <= 0) return null;
        // Approximate the visible caster's base heal without reading private equipment or passive state.
        int level = v.source().equals(obs.self().playerId()) ? obs.self().level() : 1;
        for (var ally : obs.allies()) {
            if (ally.id().equals(v.source())) level = ally.level();
        }
        double heal = (SpiritBuds.BLOOM_HEAL_BASE + SpiritBuds.BLOOM_HEAL_PER_LEVEL * (level - 1))
                * (ripe ? 1 : SpiritBuds.UNRIPE_HEAL_RATIO);
        double effective = Math.min(missing, heal);
        if (!cleanse && effective < heal * .65) return null;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.hpRatio() + .08 < hp && ally.pos().distanceToSqr(center) < 49
                    && !ally.immobilized() && ally.maxHealth() - ally.health() >= effective
                    && now + Math.ceil(ally.pos().distanceTo(center) * 4.5) < v.until()
                    && !obs.nearDanger(center, .7)) {
                if (tier != AiDifficulty.EASY)
                    com.myriad.game.ai.tactics.AiIntent.yieldPickup(obs, ally.id(), now);
                return null;
            }
        }
        if (!ripe && !atRisk(obs, v)) return null;
        double reach = switch (tier) {
            case EASY -> 8;
            case NORMAL -> 11;
            case HARD -> 13;
        };
        double distance = here.distanceTo(center);
        // Sprint jumps carry the player past the initial limit before the turn takes effect.
        if (distance > reach + (following ? 2 : 0) || Math.abs(center.y - here.y) >= v.radius()) return null;
        double walk = Math.max(0, distance - v.radius());
        if (Math.max(v.start(), now + (long) Math.ceil(walk * 4.5)) >= v.until()) return null;
        Vec3 point = distance <= v.radius() - .15 ? here : center;
        double progress = here.distanceTo(goal) - point.distanceTo(goal);
        double extra = here.distanceTo(point) - progress;
        if (retreat && (progress < .5 || extra > 2) || underPressure(obs) && walk > 5
                || crowded(obs, point) || unsafeTrade(obs, point, retreat)) return null;
        if (!ripe && (walk > 4 || extra > 6)) return null;
        double value = (ripe ? 12 : 4) + 8 * (1 - hp) + 3 * effective / heal
                + (following ? 2 : 0) + (cleanse ? 2 : 0);
        double score = value - .36 * extra;
        return score > 0 ? new Choice(v, point, score) : null;
    }

    // Only turn toward a fresh bud if an approaching enemy may take the ground
    // before it matures. Normal threat, path, and retreat checks still apply.
    private static boolean atRisk(AiObservation obs, View bud) {
        if (bud.protectedBud()) return false;
        for (var enemy : obs.visibleEnemies()) {
            if (!enemy.lineOfSight()) continue;
            Vec3 delta = bud.center().subtract(enemy.pos()).multiply(1, 0, 1);
            double closing = enemy.velocity().dot(delta.normalize());
            if (closing > .07 && delta.length() < Math.min(12, 3 + closing * bud.growthTicks())) return true;
        }
        return false;
    }

    private Choice field(AiObservation obs, Vec3 goal, View v,
                         boolean hard, boolean retreat, long now) {
        var self = obs.self();
        Vec3 here = self.pos();
        double hp = self.hpRatio(), shield = self.shield() / Math.max(1, self.maxHealth());
        boolean healing = v.kind() == Kind.GROVE || v.kind() == Kind.CHORUS || v.kind() == Kind.ECHO;
        boolean speed = v.kind() == Kind.WIND || v.linked() && hp >= .70;
        boolean pressure = underPressure(obs);
        if (healing && hp > (hard ? .84 : .75) || speed && goal.distanceToSqr(here) < 9) return null;
        if (!healing && !speed && (!pressure && hp > .67 || shield > .18 && !pressure)) return null;
        Vec3 center = v.center();
        double height = center.y - here.y;
        if (Math.abs(height) >= v.radius()) return null;
        double radius = Math.sqrt(v.radius() * v.radius() - height * height);
        double distance = center.subtract(here).horizontalDistance();
        double gap = Math.max(0, distance - radius);
        if (gap > (hard ? 5.5 : 3.3)) return null;
        boolean inside = distance <= radius - .25;
        if (speed && inside) return null;
        long arrival = now + (long) Math.ceil(gap * 4.5);
        int period = speed ? 1 : switch (v.kind()) {
            case PILL -> HeartPillArraySkill.REFRESH_INTERVAL;
            case BEACON -> EchoBeaconSkill.SHIELD_INTERVAL;
            case CHORUS, ECHO -> ConvergingChorusSkill.PULSE_TICKS;
            case GROVE -> 20;
            default -> 1;
        };
        long pulse = Math.max(arrival, v.start());
        if (period > 1) pulse += Math.floorMod(v.start() - pulse, period);
        if (pulse > v.until() || pulse - arrival > (hard ? 21 : 17) && !inside) return null;

        // Aim for the near edge with room for the navigator's stopping margin.
        // During transit clip a corner of the field instead of walking to its center.
        Vec3 point = here;
        if (!inside) {
            Vec3 reference = here;
            if (speed || retreat) {
                Vec3 route = goal.subtract(here).multiply(1, 0, 1).normalize();
                double along = center.subtract(here).dot(route);
                if (along < 1) return null;
                reference = here.add(route.scale(Math.min(along, 7)));
            }
            Vec3 edge = reference.subtract(center).multiply(1, 0, 1);
            point = new Vec3(center.x, here.y, center.z).add(edge.normalize().scale(
                    Math.min(edge.length(), Math.max(0, radius - 1.35))));
        } else if (retreat || goal.distanceToSqr(center) <= (radius - .4) * (radius - .4)
                || !healing && !pressure && (shield > 0 && period > 1 || period == 1 && same(active, v)
                    && enteredAt != 0 && now >= Math.max(enteredAt, v.start()) + 5)) {
            return null;
        }
        double walk = here.distanceTo(point);
        double progress = here.distanceTo(goal) - point.distanceTo(goal);
        double extra = walk - progress;
        if (retreat && (progress < .5 || extra > (hard ? 2.4 : 1.5))
                || speed && (progress < 1 || extra > 1.7)) return null;
        if (walk > (hard ? 8 : 5.5) || extra > (hard ? 13 : 8.5)) return null;
        if (inside && pressure && (period == 1 || shield > .08 || pulse - now > 5)) return null;
        if (crowded(obs, point) || unsafeTrade(obs, point, retreat)) return null;
        double value = speed ? 6 : healing ? 8 + 12 * (1 - hp) : pressure ? 11 : 7;
        if (v.kind() == Kind.INK && v.start() >= arrival) value += 4;
        if (same(active, v)) value += 2;
        double score = value - .55 * extra - .08 * (pulse - arrival);
        return score <= 0 ? null : new Choice(v, point, score);
    }

    // The thread breaks on loss of sight or beyond 15 blocks. Wait at the
    // edge for an imminent heal, never follow the caster or stop an escape.
    private Choice keepThread(AiObservation obs, Vec3 goal, View v, boolean retreat, long now) {
        Vec3 here = obs.self().pos();
        if (retreat || obs.self().hpRatio() >= .78 || underPressure(obs)
                || goal.distanceTo(v.center()) <= v.radius() || here.distanceTo(v.center()) < v.radius() - 2
                || here.distanceTo(v.center()) > v.radius() || same(active, v) && now - started > 14
                || Math.floorMod(v.start() - now, 20) > 14) return null;
        return new Choice(v, here, 8);
    }

    private static boolean underPressure(AiObservation obs) {
        if (!obs.visibleHazards().isEmpty()) return true;
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(obs.self().pos()) <= 18 * 18 && (e.lineOfSight()
                    || e.pos().distanceToSqr(obs.self().pos()) <= 7 * 7)) return true;
        }
        return false;
    }

    private static boolean crowded(AiObservation obs, Vec3 point) {
        int close = 0;
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            double d = ally.pos().distanceToSqr(point);
            if (d < 1 || d < 9 && ++close >= 2 && underPressure(obs)) return true;
        }
        return false;
    }

    private static boolean unsafeTrade(AiObservation obs, Vec3 point, boolean retreat) {
        Vec3 here = obs.self().pos();
        int near = 0;
        for (var enemy : obs.visibleEnemies()) {
            double next = enemy.pos().distanceTo(point);
            if (next < 5 || next < 11 && ++near > 1 || next < enemy.pos().distanceTo(here) - (retreat ? .25 : 1.5)
                    && next < 15) return true;
        }
        return false;
    }

    private static Choice cover(AiObservation obs, Vec3 goal, View v, boolean hard, boolean retreat, long now) {
        // Ice stops enemy movement, not shots. A wind wall or steel barrier
        // can screen projectiles, but does not protect against every attack.
        Vec3 here = obs.self().pos(), normal = v.other();
        if (normal.lengthSqr() < .5 || Math.abs(here.y - v.center().y) > 1.8) return null;
        for (var enemy : obs.visibleEnemies()) {
            if (!enemy.lineOfSight() || enemy.role().isRanged() == (v.kind() == Kind.ICE)
                    || enemy.pos().distanceToSqr(here) > 18 * 18) continue;
            Vec3 toward = enemy.pos().subtract(v.center()).multiply(1, 0, 1);
            double face = normal.dot(toward);
            if (Math.abs(face) < 1 || Math.abs(face) < .55 * toward.length()) continue;
            Vec3 behind = v.center().subtract(normal.scale(Math.copySign(1.6, face)));
            Vec3 side = new Vec3(normal.z, 0, -normal.x);
            Vec3 point = new Vec3(behind.x, here.y, behind.z).add(side.scale(Math.clamp(
                    here.subtract(behind).dot(side), -.5 * v.radius(), .5 * v.radius())));
            double walk = here.distanceTo(point);
            if (walk > (hard ? 5 : 3) || now + walk * 4 >= v.until() || crowded(obs, point)
                    || enemy.pos().distanceToSqr(point) < 16) continue;
            if (retreat && point.distanceTo(goal) >= here.distanceTo(goal) - .5) continue;
            if (!retreat && (!obs.self().role().isRanged() || walk < .8)) continue;
            return new Choice(v, point, 10 - walk);
        }
        return null;
    }

    private static boolean safe(AiObservation obs, Vec3 point, long now) {
        if (point != null && !AiDuelTactics.permitsTravel(obs, point)) return false;
        if (AiTerritorySafety.isInsideEnemyDefenseRange(obs, point, .7)
                || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, point)
                || AiArenaNavGrid.isBlockedByHostileBarrier(point, obs, .4) || obs.nearDanger(point, .65)) return false;
        for (var shot : obs.visibleHazards()) if (shot.threatEta(point, 1.8, .45, now) <= 8) return false;
        return true;
    }

    private static boolean same(View previous, View v) {
        return previous != null && previous.kind() == v.kind() && previous.source().equals(v.source())
                && previous.instance() == v.instance() && previous.center().distanceToSqr(v.center()) < 4;
    }
}
