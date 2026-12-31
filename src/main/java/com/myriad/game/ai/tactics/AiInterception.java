package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool.Role;
import com.myriad.game.ai.FlankTelemetry;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.macro.JointPlanner;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamMember;
import com.myriad.game.lane.LaneSystem;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** A short approach across the direction of pressure. Only released observations and surveyed
 * walkable cells enter the bid. A teammate already threatening the target supplies the other angle. */
final class AiInterception {
    record Route(UUID target, UUID anchor, Vec3 contact, Vec3 corner, Vec3 at, String brush,
                 String kind, long issued, long until, int delay, double benefit, double cost) {
        boolean hidden() { return brush != null; }
        boolean cover() { return "corner".equals(kind); }
    }

    record Offer(Route route, JointPlanner.Bid bid) {}

    static Offer propose(AiObservation obs, AiDifficulty tier, TeamMember me, AiObservation.SelfState self,
                         List<TeamMember> team, Map<UUID, Vec3> headings, Route prior,
                         UUID focus, int missing, long now) {
        if (tier == AiDifficulty.EASY || obs.enemyCues().isEmpty()) return null;
        boolean hard = tier == AiDifficulty.HARD;
        if (me.role() == Role.SUPPORT || me.level() < (hard ? 3 : 4) || me.hpRatio() < (hard ? .52 : .63)
                || me.immobilized() || self.inOwnFountain() || self.manaRatio() < .16
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, me.pos())) {
            FlankTelemetry.count(me.id(), "unready");
            return null;
        }
        var grid = AiArenaNavGrid.active();
        if (grid == null || !grid.contains(me.pos())) return null;
        if (prior != null) {
            var cue = obs.cueFor(prior.target);
            var ally = team.stream().filter(m -> m.id().equals(prior.anchor)).findFirst().orElse(null);
            double tether = prior.hidden() ? 38 : 22;
            if (cue != null && cue.alive() && cue.visibleToTeam() && now < prior.until
                    && ally != null && !ally.immobilized() && ally.hpRatio() >= .4
                    && ally.pos().distanceToSqr(cue.pos()) <= tether * tether
                    && cue.pos().distanceToSqr(prior.at) <= (prior.hidden() ? 39 * 39 : 17 * 17)
                    && safe(obs, prior.at) && !AiTerritorySafety.isInEnemyDefenseDanger(obs, cue.pos())) {
                return offer(obs, me, prior, true, now);
            }
            FlankTelemetry.count(me.id(), "changed_contact");
            return null;
        }
        boolean ranged = me.role().isRanged();
        double reach = ranged ? 10 : 4;
        Route best = crossing(obs, me, self, team, headings, hard, now);
        if (best != null) FlankTelemetry.count(me.id(), "crossing_window");
        String rejection = "no_pin";
        for (var target : obs.enemyCues()) {
            if (!target.alive() || !target.visibleToTeam()) continue;
            Vec3 pos = target.pos();
            double gap = me.pos().distanceTo(pos);
            if (gap > (hard ? 34 : 27) || gap <= reach + .75 || Math.abs(me.pos().y - pos.y) > 6
                    || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, pos)
                    || AiTerritorySafety.isInsideEnemyDefenseRange(obs, pos, 1)) {
                rejection = "range_or_tower";
                continue;
            }
            TeamMember pin = null;
            double distance = 23;
            for (var ally : team) {
                if (ally == me || ally.immobilized() || ally.hpRatio() < .46) continue;
                double d = ally.pos().distanceTo(pos);
                if (d >= distance || d < .8 || d > (ally.role().isRanged() ? 22 : 16)) continue;
                boolean closing = ally.velocity().dot(pos.subtract(ally.pos())) > .045 * d
                        || headings.getOrDefault(target.id(), Vec3.ZERO).dot(ally.pos().subtract(pos)) > .08 * d;
                if (AiArrival.ticks(obs, ally.pos(), ally.role(), pos) > (closing ? 48 : 34)) continue;
                pin = ally;
                distance = d;
            }
            if (pin == null) continue;
            int danger = AiTeamCoordinator.countNearbyActiveEnemies(obs, pos, 16);
            int support = 0;
            for (var member : team)
                if (member.hpRatio() > .46 && !member.immobilized() && member.pos().distanceToSqr(pos) <= 18 * 18)
                    support++;
            if (danger > support && danger > 1 || danger >= 2 && me.hpRatio() < .68
                    || AiTeamCoordinator.countNearbyActiveEnemies(obs, me.pos(), ranged ? 9 : 5) > 0) {
                rejection = "outnumbered";
                continue;
            }
            FlankTelemetry.count(me.id(), "window");
            Vec3 forward = flat(pos.subtract(pin.pos())).normalize();
            Vec3 side = new Vec3(-forward.z, 0, forward.x);
            Vec3 motion = headings.getOrDefault(target.id(), Vec3.ZERO);
            Vec3 home = flat(obs.arena().enemyFountain().subtract(pos)).normalize();
            // Retreat normally leads towards cover. Actual motion can move the crossing to either side.
            Vec3 exit = forward.scale(.65).add(home.scale(.35));
            if (motion.lengthSqr() > .003 && motion.dot(forward) > -.03)
                exit = exit.add(motion.normalize().scale(.8));
            exit = exit.normalize();
            double speed = Math.min(.32, motion.horizontalDistance());
            double open = (target.crowdControlled() ? 18 : 0) + (hard ? 85 : 66)
                    - Math.max(0, distance - 8) * 1.3;
            double payoff = 98 + (target.id().equals(focus) ? 25 : 0) + (me.role() == Role.ASSASSIN ? 48 : 0)
                    + (me.role() == Role.BRUISER ? 17 : 0) + (target.role().isDamageCarry() ? 28 : 0)
                    + (target.hpRatio() < .7 ? 26 : 0) + (target.crowdControlled() ? 12 : 0);
            double exposure = Math.max(0, missing) * 9 + 29 * Math.max(0, danger - 1) + (1 - me.hpRatio()) * 65;
            double direct = Math.max(0, gap - reach);
            rejection = "late_or_blocked";
            for (int sign : new int[]{-1, 1}) {
                Vec3 lateral = side.scale(sign);
                // Cross the pressure axis outside the target's body, then turn into its retreat corridor.
                Vec3 bend = pos.add(lateral.scale(ranged ? 10 : 6.2)).subtract(forward.scale(2.2));
                Vec3 finish = pos.add(lateral.scale(ranged ? 8 : 3.8)).add(exit.scale(ranged ? 3.5 : 2.6));
                finish = grid.snapToWalkableInComp(finish, me.pos());
                bend = grid.snapToWalkableInComp(bend, me.pos());
                if (finish == null || bend == null || finish.distanceToSqr(pos) > (reach + 3) * (reach + 3)
                        || flat(finish.subtract(pos)).dot(lateral) < 2.25 || !safe(obs, finish)) continue;
                // Compare the shorter firing angle too. A ranged crossfire does not
                // require walking all the way around a target's retreat route.
                if (safe(obs, bend) && clear(obs, me.pos(), bend) && !cutsThrough(me.pos(), bend, pos, 3)
                        && flat(bend.subtract(pos)).dot(lateral) >= 3 && flat(bend.subtract(pos)).normalize().dot(forward) > -.44
                        && flat(me.pos().subtract(pos)).normalize().dot(forward) < -.48) {
                    double near = walk(obs, me.pos(), bend);
                    double extra = Math.max(0, near - direct);
                    double risk = exposure + near * 1.7 + extra * 3
                            + 48 * Math.max(0, AiTeamCoordinator.countNearbyActiveEnemies(obs, bend, 9) - 1);
                    double gain = payoff + (ranged ? 30 : 5);
                    if (near >= 2 && near / .27 < open && extra <= (hard ? 13 : 9) && risk < gain) {
                        best = better(best, new Route(target.id(), pin.id(), pos, bend, bend, null,
                                "side", now, now + (long) open, 0, gain, risk));
                    }
                }
                Vec3 corner = flat(me.pos().subtract(pos)).dot(lateral) >= 4 ? finish : bend;
                if (!safe(obs, corner) || cutsThrough(me.pos(), corner, pos, 3.6)
                        || cutsThrough(corner, finish, pos, 2.5) || !clear(obs, me.pos(), corner)
                        || !clear(obs, corner, finish)) continue;
                double walk = walk(obs, me.pos(), corner) + walk(obs, corner, finish);
                if (walk > direct + (hard ? 11 : 7) || walk < 2 || walk / .27 > open) continue;
                if (speed > .12 && motion.dot(forward) > .09
                        && pos.add(motion.scale(Math.min(25, walk / .27))).distanceTo(finish) > reach + 4) continue;
                // Already attacking from a good angle? Keep that angle without buying a detour.
                double before = flat(me.pos().subtract(pos)).normalize().dot(forward);
                double after = flat(finish.subtract(pos)).normalize().dot(forward);
                if (after < -.27 || after - before < .20 && before > -.15) continue;
                double reward = payoff + 46 * after + 30 * Math.max(0, exit.dot(lateral));
                double risk = exposure + walk * 2.2 + Math.max(0, walk - direct) * 5;
                if (AiTeamCoordinator.countNearbyActiveEnemies(obs, finish, 8) > 1) risk += 85;
                if (reward <= risk) continue;
                var next = new Route(target.id(), pin.id(), pos, corner, finish, null, "cut", now,
                        now + (long) open + 12, 0, reward, risk);
                best = better(best, next);
            }
            // Meet a visible approach on the far side of a bend or ridge. A surveyed
            // obstruction can suggest a watch point. Only local sight can start a wait there.
            if (hard && speed > .065 && motion.dot(forward) < -.035) {
                for (int sign = -1; sign <= 1; sign += 2) {
                    Vec3 pass = pos.add(motion.scale(Math.min(36, gap / .4)));
                    Vec3 point = grid.snapToWalkableInComp(pass.add(side.scale(sign * (ranged ? 9 : 5))), me.pos());
                    if (point == null || !safe(obs, point) || !screened(grid, point, pos)
                            || !clear(obs, me.pos(), point) || cutsThrough(me.pos(), point, pos, 3.5)) continue;
                    Vec3 to = flat(point.subtract(pos));
                    double clock = to.dot(motion) / motion.lengthSqr();
                    double walk = walk(obs, me.pos(), point);
                    double arrive = walk / .27;
                    if (clock < arrive - 3 || clock > arrive + 36 || arrive > 55 || to.length() > 20
                            || point.distanceTo(pass) > (ranged ? 13 : 7)) continue;
                    double cost = exposure + walk * 2 + Math.max(0, clock - arrive);
                    if (cost >= payoff) continue;
                    best = better(best, new Route(target.id(), pin.id(), pos, point, point, null,
                            "corner", now, now + (long) arrive + 29, (int) Math.max(0, clock - arrive),
                            payoff + 20, cost));
                }
            }
        }
        if (best == null) {
            FlankTelemetry.count(me.id(), rejection);
            return null;
        }
        return offer(obs, me, best, false, now);
    }

    /** A likely crossing can precede first combat contact. Price a short emergence
     * from cover as well as a shot from inside the patch. Forecast only from two
     * consecutive reports, and require the other seat to be able to meet the pass. */
    private static Route crossing(AiObservation obs, TeamMember me, AiObservation.SelfState self,
                                  List<TeamMember> team, Map<UUID, Vec3> headings, boolean hard, long now) {
        if (obs.scouting().brushes().isEmpty()
                || AiTeamCoordinator.countNearbyActiveEnemies(obs, me.pos(), me.role().isRanged() ? 11 : 6) > 0)
            return null;
        Route best = null;
        double reach = me.role().isRanged() ? 13 : self.skillReady(0) ? 8 : 4;
        double radius = hard ? 28 : 22;
        for (var brush : obs.scouting().brushes()) {
            Vec3 centre = AiObservation.Scouting.ground(brush);
            if (me.pos().distanceToSqr(centre) > radius * radius) continue;
            for (var e : obs.enemyCues()) {
                if (!e.alive() || !e.visibleToTeam()) continue;
                Vec3 motion = headings.getOrDefault(e.id(), Vec3.ZERO);
                double speed = motion.horizontalDistance();
                if (speed < .075 || e.pos().distanceToSqr(centre) > 38 * 38) continue;
                Vec3 direction = motion.scale(1 / speed);
                Vec3 delta = flat(centre.subtract(e.pos()));
                double along = delta.dot(direction);
                if (along < 4) continue;
                double pass = along / Math.clamp(speed, .15, .32);
                if (pass < 8 || pass > (hard ? 118 : 90)) continue;
                Vec3 meet = e.pos().add(direction.scale(along));
                if (AiTerritorySafety.isInsideEnemyDefenseRange(obs, meet, 2)
                        || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, meet)) continue;
                Vec3 point = new Vec3(Math.clamp(meet.x, brush.min().getX() + .8, brush.max().getX() + .2),
                        centre.y, Math.clamp(meet.z, brush.min().getZ() + .8, brush.max().getZ() + .2));
                double emerge = Math.max(0, point.distanceTo(meet) - reach);
                if (emerge > (hard ? 8 : 5) || Math.abs(point.y - meet.y) > 5
                        || !safe(obs, point) || !clear(obs, me.pos(), point)
                        || cutsThrough(me.pos(), point, e.pos(), 5) || !clear(obs, point, meet)
                        || AiTeamCoordinator.countNearbyActiveEnemies(obs, point, 13) > 1) continue;
                double walk = walk(obs, me.pos(), point);
                double approach = walk / .27;
                double run = Math.max(0, AiRouteEstimate.distance(obs, point, meet, reach) - reach) / .27;
                if (approach + run > pass + 9 || run > 32 || pass - approach - run > (hard ? 44 : 30)) continue;
                for (var ally : team) {
                    if (ally == me || ally.hpRatio() < .5 || ally.immobilized()
                            || ally.pos().distanceToSqr(meet) > 22 * 22
                            || AiArrival.ticks(obs, ally.pos(), ally.role(), meet) > pass + 8) continue;
                    Vec3 hold = flat(ally.pos().subtract(meet)).normalize();
                    Vec3 ambush = flat(point.subtract(meet)).normalize();
                    double angle = hold.dot(ambush);
                    if (angle > .6 && emerge > 0) continue;
                    int wait = (int) Math.max(0, pass - approach - run);
                    double gain = 158 + 50 * (1 - angle) + (e.role().isDamageCarry() ? 30 : 0);
                    double cost = 2.3 * walk + run * 1.8 + wait * .8 + 70 * (1 - me.hpRatio());
                    if (cost >= gain) continue;
                    var r = new Route(e.id(), ally.id(), e.pos(), point, point, brush.id(), "hide", now,
                            now + (long) pass + 25, wait + (int) run, gain, cost);
                    best = better(best, r);
                }
            }
        }
        return best;
    }

    private static Offer offer(AiObservation obs, TeamMember me, Route r, boolean keep, long now) {
        boolean corner = !keep && !r.at.equals(r.corner);
        double walk = corner ? walk(obs, me.pos(), r.corner) + walk(obs, r.corner, r.at) : walk(obs, me.pos(), r.at);
        if (!Double.isFinite(walk)) return null;
        int eta = (int) Math.ceil(Math.max(0, walk - 1.5) / .27);
        int delay = Math.max(0, r.delay - (int) (now - r.issued));
        int back = (int) Math.min(500, Math.max(0, AiRouteEstimate.returnToLane(obs, r.at) - 15) / .27);
        // Charge the remaining journey on renewal. The approach already completed
        // cannot be recovered by changing orders. Retain the contact and escape risks.
        double cost = r.cost;
        if (keep) {
            double spent = Math.max(0, now - r.issued);
            cost -= Math.min(cost * .45, spent * .55);
        }
        var bid = new JointPlanner.Bid(JointPlanner.Job.INTERCEPT, "intercept", eta, 0, delay, back,
                (int) (r.until - now), r.benefit, cost, .88, keep);
        if (!bid.feasible()) {
            FlankTelemetry.count(me.id(), "late");
            return null;
        }
        // A sideways move that stays in the current wave's receipt radius costs
        // last-hit access, not the full shared XP. Leave a margin for moving minions.
        var wave = AiMacroPlanner.frontMinion(obs);
        double radius = LaneSystem.MINION_REWARD_RADIUS - 4;
        if (wave != null && wave.pos().distanceToSqr(me.pos()) <= radius * radius
                && wave.pos().distanceToSqr(r.corner) <= radius * radius
                && wave.pos().distanceToSqr(r.at) <= radius * radius && eta + delay < 75)
            bid = bid.withShare(0);
        FlankTelemetry.count(me.id(), keep ? "renewed" : "proposed_" + r.kind);
        return new Offer(r, bid);
    }

    private static double walk(AiObservation obs, Vec3 from, Vec3 at) {
        return from.equals(at) ? 0 : AiRouteEstimate.distance(obs, from, at, 1);
    }

    private static Vec3 flat(Vec3 v) { return v.multiply(1, 0, 1); }

    private static Route better(Route old, Route fresh) {
        return old == null || old.benefit - old.cost < fresh.benefit - fresh.cost ? fresh : old;
    }

    private static boolean cutsThrough(Vec3 a, Vec3 b, Vec3 target, double radius) {
        Vec3 vector = flat(b.subtract(a));
        double t = Math.clamp(target.subtract(a).dot(vector) / Math.max(.001, vector.lengthSqr()), 0, 1);
        return flat(a.add(vector.scale(t)).subtract(target)).lengthSqr() < radius * radius;
    }

    private static boolean screened(AiArenaNavGrid grid, Vec3 from, Vec3 to) {
        // Empty navigation cells can include ravines. Count only raised ground.
        for (int i = 1; i < 8; i++) {
            var ray = from.lerp(to, i / 8.0);
            if (grid.isFineTileWalkable(ray) && grid.snapToWalkable(ray).y >= ray.y + 1.6) return true;
        }
        return false;
    }

    private static boolean clear(AiObservation obs, Vec3 from, Vec3 to) {
        return !AiArenaNavGrid.segmentHitsHostileBarrier(from, to, obs, .6)
                && !AiRouteEstimate.disconnected(from, to)
                && !AiTerritorySafety.isInsideEnemyDefenseRange(obs, from.lerp(to, .5), 1);
    }

    private static boolean safe(AiObservation obs, Vec3 at) {
        var grid = AiArenaNavGrid.active();
        return grid != null && grid.contains(at) && grid.isFineTileWalkable(at)
                && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, at)
                && !AiTerritorySafety.isInsideEnemyDefenseRange(obs, at, 2)
                && !obs.nearDanger(at, 1);
    }

    private Route active, released;
    private long followUntil;
    private boolean turned, holding;
    private long retry, lastProgress, watchUntil;
    private double closest, watchGap;
    private float hp;
    private UUID owner;
    private Vec3 lastLook;

    boolean moving() { return active != null; }
    boolean holding() { return holding && active.hidden(); }
    boolean observing() { return holding && active.cover(); }
    Vec3 watch() { return active == null ? null : lastLook; }
    long retry() { return retry; }

    void reset() {
        if (active != null) FlankTelemetry.phase(owner, "reset", 0);
        active = null;
        holding = false;
        retry = 0;
        released = null;
    }

    private String veto(AiObservation obs, long now, Route r) {
        var self = obs.self();
        if (now >= r.until || holding && r.cover() && now >= watchUntil || active != null && !holding && now - lastProgress > 30) return "timeout";
        if (self.hpRatio() < .46 || self.isCrowdControlled() || self.manaRatio() < .1
                || active != null && self.effectiveHp() + self.maxHealth() * (r.hidden() ? .04 : .12) < hp
                || obs.nearDanger(self.pos(), 1) || obs.nearDanger(r.at, 1)) return "danger";
        if (AiTeamCoordinator.isOwnOuterPressured(obs, self.faction())
                || AiTeamCoordinator.findThreatenedBase(obs, self.faction()) != null) return "defend";
        var enemy = obs.cueFor(r.target);
        if (enemy == null || !enemy.alive() || !enemy.visibleToTeam()) return "lost";
        if (holding && enemy.pos().distanceTo(self.pos()) > watchGap + 2
                || r.hidden() && enemy.pos().distanceTo(r.at) > r.contact.distanceTo(r.at) + 2) return "turned_away";
        if (enemy.pos().distanceToSqr(r.at) > (r.hidden() ? 39 * 39 : 17 * 17)
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, enemy.pos())
                || AiTeamCoordinator.countNearbyActiveEnemies(obs, self.pos(), 6) > 1) return "escaped";
        Vec3 step = turned ? r.at : r.corner;
        if (!safe(obs, step) || !clear(obs, self.pos(), step)) return "blocked";
        if (r.hidden()) {
            if (AiBrushAmbush.compromised(obs, r.brush, r.at)
                    || holding && !r.brush.equals(self.currentBrushId())) return "revealed";
            // Meeting the intended opponent can itself reveal the brush. Return an
            // actual, personal firing window to combat before dropping the assignment.
            if (obs.scouting().exposed() && (!holding || !readyToStrike(obs, r, true, now))) return "revealed";
        }
        for (var ally : obs.allies()) {
            if (!ally.id().equals(r.anchor)) continue;
            double tether = r.hidden() ? 38 : 22;
            if (!ally.alive() || ally.immobilized() || ally.hpRatio() < .4
                    || ally.pos().distanceToSqr(enemy.pos()) > tether * tether
                    || r.hidden() && ally.pos().distanceToSqr(r.at) > 34 * 34) return "no_pin";
            return null;
        }
        return "no_pin";
    }

    private static boolean readyToStrike(AiObservation obs, Route r, boolean holding, long now) {
        var me = obs.self();
        for (var enemy : obs.visibleEnemies()) {
            if (!r.target.equals(enemy.id()) || !enemy.lineOfSight()) continue;
            double d = me.pos().distanceTo(enemy.pos());
            if (d < (me.role().isRanged() ? 7 : 3.2)) return true;
            if (r.hidden() && !holding) return false;
            double reach = me.role().isRanged() ? 14 : me.skillReady(0) || me.skillReady(1) ? 9 : 6.2;
            if (r.hidden() && holding && d > reach) {
                // Break cover in time to meet an opponent passing just outside cast range.
                // A body moving away or blocked by a wall does not authorize a blind pursuit.
                double travel = Math.max(0, AiRouteEstimate.distance(obs, me.pos(), enemy.pos(), reach) - reach);
                return travel <= 7 && (obs.scouting().exposed() || r.until - now <= 26 + travel / .27)
                        && enemy.velocity().dot(flat(enemy.pos().subtract(me.pos()))) <= .015 * d;
            }
            if (d > reach) return false;
            if ((r.hidden() || r.cover()) && holding) return true;
            for (var ally : obs.allies()) if (ally.id().equals(r.anchor)) {
                Vec3 pressure = flat(ally.pos().subtract(enemy.pos())).normalize();
                return pressure.dot(flat(me.pos().subtract(enemy.pos())).normalize()) <= .5;
            }
        }
        return false;
    }

    boolean interrupt(AiObservation obs, long now) {
        return active != null && (veto(obs, now, active) != null || readyToStrike(obs, active, holding, now)
                || !turned && obs.self().pos().distanceToSqr(active.corner) <= 3 * 3
                || active.hidden() && !holding && active.brush.equals(obs.self().currentBrushId()));
    }

    void stop(String reason, long now) {
        if (active == null) return;
        FlankTelemetry.phase(owner, reason, now);
        if ("release".equals(reason)) {
            released = active;
            followUntil = now + 24;
        }
        active = null;
        holding = false;
        retry = now + ("release".equals(reason) ? 70 : 38);
    }

    UUID handoff() { return released == null ? null : released.target; }

    void abandonContact() { released = null; }

    AiMacroPlanner.Plan execute(AiObservation obs, Route next, long now, boolean available) {
        if (released != null) {
            if (available && now < followUntil && obs.self().hpRatio() >= .46
                    && !obs.nearDanger(obs.self().pos(), 1)
                    && !AiTeamCoordinator.isOwnOuterPressured(obs, obs.self().faction())) {
                for (var enemy : obs.visibleEnemies()) {
                    if (!enemy.lineOfSight() || !released.target.equals(enemy.id())
                            || obs.self().pos().distanceToSqr(enemy.pos()) > 17 * 17
                            || AiTerritorySafety.isInEnemyDefenseDanger(obs, enemy.pos())) continue;
                    for (var ally : obs.allies()) if (ally.id().equals(released.anchor) && ally.alive()
                            && !ally.immobilized() && ally.hpRatio() >= .4
                            && ally.pos().distanceToSqr(enemy.pos()) <= 20 * 20)
                        return new AiMacroPlanner.Plan(AiMacroPlanner.Directive.SCREEN_ALLY, enemy.pos(), "intercept_contact");
                }
            }
            released = null;
        }
        if (available && active != null && next == null && veto(obs, now, active) == null
                && readyToStrike(obs, active, holding, now)) next = active;
        if (active != null && (next == null || active.issued != next.issued)) {
            var cause = veto(obs, now, active);
            stop(cause == null ? "reassigned" : cause, now);
        }
        if (next == null || now < retry) return null;
        var me = obs.self();
        if (active == null) {
            if (readyToStrike(obs, next, false, now)) {
                FlankTelemetry.count(me.playerId(), "already_in_position");
                retry = now + 24;
                return null;
            }
            owner = me.playerId();
            watchUntil = 0;
            watchGap = Double.POSITIVE_INFINITY;
            turned = next.at.equals(next.corner);
            hp = me.effectiveHp();
            closest = Double.POSITIVE_INFINITY;
            lastProgress = now;
            active = next;
            FlankTelemetry.begin(owner, next.kind, next.target, next.anchor, now);
        }
        String cause = veto(obs, now, active);
        if (cause != null) {
            stop(cause, now);
            return null;
        }
        Vec3 here = me.pos();
        lastLook = null;
        for (var enemy : obs.visibleEnemies())
            if (active.target.equals(enemy.id()) && enemy.lineOfSight()) lastLook = enemy.pos();
        if (!turned && here.distanceToSqr(active.corner) <= 3 * 3) {
            turned = true;
            closest = Double.POSITIVE_INFINITY;
        }
        Vec3 step = turned ? active.at : active.corner;
        // Correct a displaced exit once the corner has actually been passed.
        // Translate inside a short leash, never orbit a target or advance on a fog estimate.
        if (turned && !active.hidden() && !active.cover()) {
            var cue = obs.cueFor(active.target);
            Vec3 shift = flat(cue.pos().subtract(active.contact));
            if (shift.length() > 1.5) {
                Vec3 adjusted = active.at.add(shift.normalize().scale(Math.min(6, shift.length())));
                var grid = AiArenaNavGrid.active();
                var snap = grid.snapToWalkableInComp(adjusted, here);
                if (snap != null && safe(obs, snap) && clear(obs, here, snap)
                        && !cutsThrough(here, snap, cue.pos(), 2.5)) step = snap;
            }
        }
        double gap = step.distanceTo(here);
        if (gap + 1 < closest) {
            closest = gap;
            lastProgress = now;
        }
        if (active.hidden() && active.brush.equals(me.currentBrushId())) holding = true;
        if (active.cover() && gap < 2.2 && !holding && watchUntil == 0) {
            for (var enemy : obs.visibleEnemies()) if (enemy.id().equals(active.target)
                    && !enemy.lineOfSight() && enemy.pos().distanceToSqr(here) + 1 < active.contact.distanceToSqr(here)) {
                holding = true;
                watchUntil = now + 16;
            }
        }
        if (holding) {
            watchGap = Math.min(watchGap, obs.cueFor(active.target).pos().distanceTo(here));
            if (lastLook == null) lastLook = active.contact;
        } else if (gap > 6 || !turned) lastLook = null;
        if (holding || !active.hidden() && turned && gap <= 3)
            FlankTelemetry.phase(owner, "reach", now);
        if (readyToStrike(obs, active, holding, now)) {
            Vec3 aim = obs.cueFor(next.target).pos();
            if (!active.hidden() && !(active.cover() && holding)) {
                boolean angled = false;
                for (var ally : obs.allies()) if (ally.id().equals(next.anchor))
                    angled = flat(ally.pos().subtract(aim)).normalize().dot(flat(here.subtract(aim)).normalize()) <= .5;
                if (angled) FlankTelemetry.phase(owner, "reach", now);
                else {
                    stop("forced_front", now);
                    return null;
                }
            }
            stop("release", now);
            return new AiMacroPlanner.Plan(AiMacroPlanner.Directive.SCREEN_ALLY, aim, "intercept_contact");
        }
        if (turned && gap < 1.8 && !active.hidden() && !holding) {
            // If the opponent rotated with us, look for a short continuation along
            // the same side. Do not turn across its body or extend the deadline.
            var cue = obs.cueFor(active.target);
            Vec3 target = cue.pos();
            Vec3 outward = flat(here.subtract(target)).normalize();
            double reach = me.role().isRanged() ? 10 : 3.4;
            for (var ally : obs.allies()) if (ally.id().equals(active.anchor)) {
                Vec3 escape = flat(target.subtract(ally.pos())).normalize();
                Vec3 tangent = escape.subtract(outward.scale(outward.dot(escape)));
                Vec3 extend = target.add(outward.scale(Math.min(reach, target.distanceTo(here))))
                        .add(tangent.normalize().scale(3.5));
                if (tangent.lengthSqr() > .08 && here.distanceToSqr(extend) <= 7 * 7
                        && safe(obs, extend) && clear(obs, here, extend)
                        && !cutsThrough(here, extend, target, 2.5))
                    return new AiMacroPlanner.Plan(AiMacroPlanner.Directive.INTERCEPT, extend, "intercept_exit");
            }
            stop("angle_closed", now);
            return null;
        }
        return new AiMacroPlanner.Plan(AiMacroPlanner.Directive.INTERCEPT, step,
                holding ? active.cover() ? "intercept_corner" : "intercept_wait" : active.hidden() ? "intercept_brush" : "intercept_side");
    }
}
