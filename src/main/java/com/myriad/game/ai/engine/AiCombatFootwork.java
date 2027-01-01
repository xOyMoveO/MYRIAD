package com.myriad.game.ai.engine;

import com.myriad.character.skills.huzuo.TwinRules;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.ai.tactics.AiHardTrade;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Short-range movement intentions. The navigator still verifies the actual walkable route. */
final class AiCombatFootwork {
    private UUID opponent;
    private int side;
    private long changeSideAt;
    private long nextFeint;
    private Vec3 dodgeGoal;
    private long dodgeUntil;
    private long holdUntil;
    private UUID waitingFor;

    void reset() {
        opponent = waitingFor = null;
        dodgeGoal = null;
        nextFeint = 0;
    }

    Vec3 position(AiObservation obs, AiDifficulty diff, AiReactionBuffer.TrackedEnemy target,
            AiObservation.AllyHeroView protectedAlly, AiTeamCoordinator.TeamPlan plan, long now) {
        var self = obs.self();
        Vec3 from = self.pos();
        Vec3 enemy = target.lastKnownPos;
        double distance = from.distanceTo(enemy);
        if (!target.hasLineOfSight) return enemy;

        boolean hard = diff == AiDifficulty.HARD;
        boolean easy = diff == AiDifficulty.EASY;
        boolean melee = !self.role().isRanged();
        // Commit to a sidestep for part of the exchange. Different seats and exchanges have their
        // own rhythm. Never draw from aim/reaction RNG or change direction every evaluation.
        Vec3 forward = enemy.subtract(from).multiply(1, 0, 1).normalize();
        Vec3 across = new Vec3(-forward.z, 0, forward.x);
        if (!target.id.equals(opponent) || now >= changeSideAt) {
            int phase = self.playerId().hashCode() ^ target.id.hashCode() ^ Long.hashCode(now);
            boolean newOpponent = !target.id.equals(opponent);
            side = newOpponent ? ((phase & 1) == 0 ? 1 : -1) : -side;
            // Stay on this side of our own frontline instead of crossing it for a cosmetic weave.
            for (var ally : obs.allies()) {
                if (!ally.alive() || from.distanceToSqr(ally.pos()) > 16.0) continue;
                double offset = from.subtract(ally.pos()).dot(across);
                if (Math.abs(offset) > 0.4) side = offset > 0 ? 1 : -1;
            }
            opponent = target.id;
            changeSideAt = now + (hard ? 10 : 16) + Math.floorMod(phase, hard ? 10 : 15);
        }
        Vec3 lateral = across.scale(side);
        Vec3 goal;
        if (melee) {
            // A frontliner can block a dive without stopping halfway between a distant ally and
            // the threat. Get into melee reach on the ally's side of the attacker.
            if (self.role().isFrontline() && protectedAlly != null
                    && protectedAlly.pos().distanceToSqr(enemy) <= 64.0) {
                goal = keepDistance(protectedAlly.pos(), enemy, 1.65);
            } else {
                double lead = easy || target.crowdControlled ? 0.0
                        : Math.min(hard ? 6.0 : 4.5, Math.max(0, now - target.lastObservedTick) + 1.5);
                Vec3 intercept = lead > 0 ? enemy.add(target.lead(lead, .4 * lead, diff)) : enemy;
                // A spear tip or the edge of a crescent needs room. The escape and
                // body-block paths above still take precedence over trading at ideal reach.
                double spacing = switch (self.characterId()) {
                    case "cendu" -> 5.35;
                    case "jie" -> self.counterReach() > 10 ? 7.5 : 2.85;
                    case "huzuo" -> twinSpacing(obs, hard && obs.visibleEnemies().size() == 1);
                    case "keheng" -> 4.15;
                    case "lingyuan", "sulan", "rivet", "yinzhe" -> 2.55;
                    case "shuo", "yingxiao" -> 2.35;
                    default -> distance < 3.1 ? 1.65 : 1.05;
                };
                goal = keepDistance(from, intercept, spacing);
                // Approach ranged fire from one side, but close the last gap directly.
                if (!easy && !target.crowdControlled && distance > 6.5 && distance < 21.0
                        && target.role.isRanged()) {
                    goal = goal.add(lateral.scale(Math.min(3.0, (distance - 5.5) * 0.35)));
                }
            }
        } else {
            // It is possible to shoot one enemy and kite away from another.
            Vec3 threat = nearestThreat(obs, target, easy);
            // Yike loses her basic at ten blocks. Leave a small margin to account
            // for sideways movement and the delay before the next observation.
            boolean shortCannon = "yike".equals(self.characterId());
            double minimum = switch (self.characterId()) {
                case "yike" -> 7.5;
                case "qinuo" -> 9;
                default -> self.role() == AiHeroPool.Role.RANGED_DPS ? 10.5 : 8.5;
            };
            double ideal = shortCannon ? 9.1 : minimum + 2.5;
            double reach = AiDefense.tradeRange(self);
            double bow = hard ? AiHardTrade.bowRange(obs, target) : 0;
            if (bow > 0 && protectedAlly == null && !target.crowdControlled
                    && target.lastKnownHp > .38 * target.lastKnownMaxHp) {
                reach = bow;
                ideal = Math.min(18, bow - 1.8);
                minimum = ideal - 2.5;
            }
            if (!easy && threat.equals(enemy) && !target.crowdControlled && distance < ideal + 3) {
                // Give ground before a closing diver gets into dash range. Do not
                // back away from a retreating target or fire past a second pursuer.
                double closing = -target.lastKnownVel.dot(forward);
                if (closing > .09) {
                    minimum += Math.min(hard ? 2.4 : 1.35, closing * (hard ? 9 : 6));
                    ideal = Math.max(ideal, minimum + (shortCannon ? .4 : 1.3));
                }
            }
            // Don't strafe forever in the band outside a short weapon's reach.
            // Keep a deliberate retreat from a closing threat, even if it costs a shot.
            if (hard && target.recentOpening(now) && threat.equals(enemy) && !shortCannon
                    && self.hpRatio() >= .62 && distance > ideal && !obs.nearDanger(from, 2))
                ideal -= 1.2;
            if (from.distanceToSqr(threat) < minimum * minimum) {
                goal = keepDistance(from, threat, ideal);
                if (from.distanceToSqr(goal) < 0.25) goal = obs.arena().ownFountain();
            } else if (self.role() == AiHeroPool.Role.SUPPORT) {
                goal = supportPosition(obs, protectedAlly, enemy);
            } else if (distance > Math.min(reach, shortCannon ? 9.55 : ideal + 2.25)) {
                goal = keepDistance(from, enemy, Math.min(ideal, reach - .65));
            } else {
                goal = easy || target.crowdControlled ? from : from.add(lateral.scale(hard ? 2.8 : 2.0));
            }
        }

        // Keep trading while opening a firing angle. Do not displace an emergency
        // peel, a tower response, the final melee step or an existing kite backwards.
        if (!easy && protectedAlly == null && !obs.scouting().brushes().isEmpty()
                && self.hpRatio() > .52 && self.role() != AiHeroPool.Role.SUPPORT
                && distance > (melee ? 1.7 : 8) && distance < (melee ? 17 : 20)
                && (!melee || distance > 5 || !self.role().isFrontline() && hard && self.hpRatio() > .67)
                && !AiTeamCoordinator.isOwnOuterPressured(obs, self.faction())
                && plan.call() != AiTeamCoordinator.PlayCall.DEFEND_BASE
                && plan.call() != AiTeamCoordinator.PlayCall.INVADE_CAMP
                && goal.subtract(from).dot(forward) >= -.1) {
            goal = crossfire(obs, target, forward, across, goal, hard, melee);
        }
        if (melee && protectedAlly == null && distance > 4.5) {
            var cutoff = AiBrushRoutes.intercept(obs, diff, target, now);
            if (cutoff != null) goal = cutoff;
        }
        if (melee && distance <= 4.5) goal = openMeleeAngle(obs, enemy.add(0, 1.25, 0), goal);
        var cue = obs.cueFor(target.id);
        if (hard && now >= nextFeint && distance >= 5.0 && distance <= 20.0 && cue != null
                && cue.visibleToTeam() && cue.facingSelf() && (cue.drawingBow() || cue.casting())) {
            // React once to a visible windup, leaving room to be baited by a held/cancelled shot.
            nextFeint = now + 18L;
            if (goal.subtract(from).dot(lateral) < 1.5) goal = goal.add(lateral.scale(2.6));
        }
        AiArenaNavGrid grid = AiArenaNavGrid.active();
        return grid == null || grid.isFineTileWalkable(goal) ? goal : grid.snapToWalkable(goal);
    }

    private Vec3 crossfire(AiObservation obs, AiReactionBuffer.TrackedEnemy target, Vec3 forward,
                           Vec3 across, Vec3 regular, boolean hard, boolean melee) {
        Vec3 enemy = target.lastKnownPos;
        Vec3 here = obs.self().pos();
        for (var e : obs.enemyCues()) {
            if (!target.id.equals(e.id()) && e.visibleToTeam() && e.alive()
                    && e.pos().distanceToSqr(here) < 11 * 11) return regular;
        }
        AiObservation.AllyHeroView pin = null;
        double nearest = 15;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.immobilized() || ally.hpRatio() < .45) continue;
            double d = ally.pos().distanceTo(enemy);
            if (d >= nearest || d < 1 || d > (ally.role().isRanged() ? 14 : 8)) continue;
            if (d > Math.max(8, here.distanceTo(enemy))) continue;
            nearest = d;
            pin = ally;
        }
        if (pin == null) return regular;
        Vec3 bearing = enemy.subtract(pin.pos()).multiply(1, 0, 1).normalize();
        boolean close = melee && here.distanceTo(enemy) <= 5;
        if (forward.dot(bearing) < (close ? -.36 : .45)) return regular;
        // Widen the existing offset, instead of cutting across the holder's line of fire.
        double separation = bearing.dot(across);
        double sign = Math.abs(separation) < .08 ? side : Math.signum(separation);
        double gap = here.distanceTo(enemy);
        double lateral = Math.min(gap * .48, hard ? 4.6 : 3.4);
        double radius = melee ? Math.max(2, regular.distanceTo(enemy)) : Math.min(gap, regular.distanceTo(enemy));
        double advance = Math.max(.2, gap - Math.sqrt(Math.max(0, radius * radius - lateral * lateral)));
        if (melee) advance = Math.min(advance, gap * .60);
        if (close) {
            // Preserve current reach while getting between the opponent and its exit.
            // Never delay a swing or spend a movement ability to do this.
            double radiusNow = Math.min(2.7, gap);
            lateral = radiusNow * .72;
            advance = gap - Math.sqrt(radiusNow * radiusNow - lateral * lateral);
        }
        Vec3 step = here.add(forward.scale(advance)).add(across.scale(sign * lateral));
        var grid = AiArenaNavGrid.active();
        if (grid == null || !validStep(obs, step) || obs.nearDanger(step, 1)
                || AiArenaNavGrid.segmentHitsHostileBarrier(here, step, obs, .5)
                || !grid.isPointFineConnected(here, step)) return regular;
        return step;
    }

    /**
     * Assess the fight at the intended landing point. An ally standing behind us can be close
     * to this seat and still have no way to contribute to the trade after a forward dash.
     * A non-null result keeps ranged attacks available but reserves mobility for an exit.
     */
    Vec3 waitForOpening(AiObservation obs, AiDifficulty diff, AiReactionBuffer.TrackedEnemy target,
            AiObservation.ObjectiveView lane, boolean rescue, float loss, long now) {
        var self = obs.self();
        if (self.role().isRanged() || !target.hasLineOfSight) return null;
        Vec3 enemy = target.lastKnownPos;
        double distance = self.pos().distanceTo(enemy);
        double targetHealth = (target.lastKnownHp + target.lastKnownShield) / Math.max(1f, target.lastKnownMaxHp);
        boolean finisher = targetHealth <= .3 && distance <= 9 && self.hpRatio() >= .35;
        if (distance < 4.5 || distance > 24 || finisher || rescue) {
            waitingFor = null;
            return null;
        }
        int backup = 0;
        boolean joined = false;
        boolean secondMelee = false;
        for (var a : obs.allies()) {
            if (!a.alive() || a.crowdControlled() || a.hpRatio() < 0.32f) continue;
            double d2 = a.pos().distanceToSqr(enemy);
            if (d2 <= 36) joined = true;
            if (!a.role().isRanged() && a.hpRatio() >= .52f && d2 <= 12 * 12) secondMelee = true;
            double reach = a.role() == AiHeroPool.Role.RANGED_DPS ? 21 : a.role().isRanged() ? 15 : 9;
            if (d2 <= reach * reach) backup++;
        }
        int threats = 0;
        boolean ranged = false;
        int deficit = 0;
        for (var e : obs.visibleEnemies()) {
            if (!e.lineOfSight() || e.crowdControlled()) continue;
            double reach = e.role().isRanged() ? 17 : 9;
            if (e.pos().distanceToSqr(enemy) > reach * reach) continue;
            threats++;
            ranged |= e.role().isRanged();
            var cue = obs.cueFor(e.id());
            if (cue != null && cue.visibleToTeam()) deficit = Math.max(deficit, cue.level() - self.level());
        }
        boolean outnumbered = threats > backup + 1;
        boolean healthy = self.hpRatio() > .56 || self.shield() >= self.maxHealth() * .15;
        boolean ready = self.escapeReady() && !self.isCrowdControlled();
        boolean easy = diff == AiDifficulty.EASY;
        boolean behind = deficit >= (easy ? 3 : 2);
        // Two healthy melee heroes in launch range need not each wait for the other to go first.
        boolean pincer = secondMelee && ready && distance <= 11 && loss < .10f
                && (threats <= 2 || !behind && backup > 0);
        // Commit to an actual opening. Do not wait for a perfect trade against a lone opponent.
        if (healthy && (joined || pincer || target.crowdControlled && !outnumbered
                || ready && !outnumbered && !behind && distance <= 10.5)) {
            waitingFor = null;
            return null;
        }
        boolean exposed = ranged && (outnumbered || behind && (threats > 1 || !healthy)
                || !ready && (loss >= .12f || !healthy || backup == 0 && lane != null));
        boolean unsafe = exposed && (!easy || behind || !healthy)
                || behind && outnumbered || !healthy && threats >= 2 && !ready;
        if (unsafe) {
            waitingFor = target.id;
            holdUntil = now + (diff == AiDifficulty.HARD ? 10 : 16);
        } else if (!target.id.equals(waitingFor) || now >= holdUntil) {
            return null;
        }
        Vec3 forward = enemy.subtract(self.pos()).multiply(1, 0, 1).normalize();
        Vec3 wave = null;
        Vec3 tower = null;
        double best = Double.POSITIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (obj.faction() != self.faction() || obj.health() <= 0) continue;
            double d2 = obj.pos().distanceToSqr(self.pos());
            if (d2 > 196) continue;
            if (!obj.isMinion()) {
                if ((outnumbered || behind) && obj.pos().distanceToSqr(enemy) > 10.0 * 10.0) {
                    Vec3 toward = enemy.subtract(obj.pos()).multiply(1, 0, 1).normalize();
                    tower = obj.pos().add(toward.scale(behind ? -2 : 3));
                }
                continue;
            }
            Vec3 delta = obj.pos().subtract(self.pos());
            double ahead = delta.dot(forward);
            if (ahead < -4.5 || ahead > Math.min(9.5, distance - 4.0)) continue;
            double lateralSqr = Math.max(0.0, d2 - ahead * ahead);
            if (lateralSqr > 25) continue;
            double score = lateralSqr - ahead * 2 - obj.hpRatio() * 3;
            if (score < best) {
                best = score;
                wave = obj.pos().add(obj.pos().subtract(target.lastKnownPos).multiply(1, 0, 1).normalize().scale(1.7));
            }
        }
        if (lane != null && lane.hpRatio() <= .42 && lane.pos().distanceToSqr(self.pos()) <= 100
                && loss < .10f && (healthy || !outnumbered)) {
            Vec3 lastHit = keepDistance(obs.arena().ownFountain(), lane.pos(), 1.95);
            if (lastHit.distanceToSqr(enemy) >= (behind ? 121 : 64)) return lastHit;
        }
        if (tower != null) return tower;
        if (wave != null && (!behind || wave.distanceToSqr(enemy) >= 100)) return wave;
        // Stay on the safe side of a dying lane wave, within experience range. If pressured
        // at close quarters, preserve distance instead of repeating an unsupported engage.
        Vec3 homeward = obs.arena().ownFountain().subtract(self.pos()).multiply(1, 0, 1).normalize();
        if (lane != null && lane.pos().distanceToSqr(self.pos()) <= 17 * 17) {
            Vec3 position = lane.pos().add(homeward.scale(behind ? 7.0 : 3.0));
            if (position.distanceToSqr(enemy) >= (behind ? 144.0 : 81.0)) return position;
        }
        double spacing = behind ? 16.5 : healthy ? 11.5 : 14.5;
        return enemy.subtract(forward.scale(spacing));
    }

    /**
     * The enemy can be visible over a friendly minion while the strike itself hits the minion.
     * Walk around on our current side and let navigation reject a blocked or unsafe step.
     */
    static Vec3 openMeleeAngle(AiObservation obs, Vec3 aim, Vec3 fallback) {
        if (obs.self().role().isRanged() || !AiTerritorySafety.meleeScreened(obs, aim)) return fallback;
        Vec3 from = obs.self().pos();
        Vec3 d = aim.subtract(from).multiply(1, 0, 1).normalize();
        double side = (obs.self().playerId().hashCode() & 1) == 0 ? 1.8 : -1.8;
        Vec3 angle = new Vec3(-d.z * side, 0, d.x * side);
        Vec3 advance = from.add(d.scale(.65));
        if (validStep(obs, advance.add(angle))) return advance.add(angle);
        if (validStep(obs, advance.subtract(angle))) return advance.subtract(angle);
        return fallback;
    }

    private static Vec3 nearestThreat(AiObservation obs, AiReactionBuffer.TrackedEnemy focus, boolean easy) {
        Vec3 pos = obs.self().pos();
        Vec3 threat = focus.lastKnownPos;
        if (easy) return threat;
        double closest = Math.min(100.0, pos.distanceToSqr(threat));
        for (var enemy : obs.visibleEnemies()) {
            if (!enemy.lineOfSight() || enemy.crowdControlled()) continue;
            double d2 = enemy.pos().distanceToSqr(pos);
            if (d2 < closest) {
                closest = d2;
                threat = enemy.pos();
            }
        }
        return threat;
    }

    private Vec3 supportPosition(AiObservation obs, AiObservation.AllyHeroView ally, Vec3 enemy) {
        var self = obs.self();
        if (ally == null) {
            double best = Double.NEGATIVE_INFINITY;
            for (var a : obs.allies()) {
                if (!a.alive() || a.pos().distanceToSqr(self.pos()) > 676.0) continue;
                double score = (a.role().isFrontline() ? 3 : 0) + (a.crowdControlled() ? 5 : 0)
                        + (1 - a.hpRatio()) * 7 - a.pos().distanceTo(enemy) * 0.25;
                if (score > best) {
                    best = score;
                    ally = a;
                }
            }
        }
        if (ally == null) return keepDistance(self.pos(), enemy, 11.5);
        Vec3 anchor = ally.pos();
        Vec3 back = anchor.subtract(enemy).multiply(1, 0, 1).normalize();
        if (back.lengthSqr() < 0.01) back = obs.arena().ownFountain().subtract(anchor).multiply(1, 0, 1).normalize();
        Vec3 tangent = new Vec3(-back.z, 0, back.x);
        double separation = self.pos().subtract(anchor).dot(tangent);
        int flank = Math.abs(separation) > 0.5 ? (separation > 0 ? 1 : -1) : side;
        return anchor.add(back.scale(5.2)).add(tangent.scale(4.2 * flank));
    }

    /**
     * Select the soonest intersecting shot rather than the nearest projectile. Extrapolate only
     * from its delayed, observed speed. A shot that already passed or flies overhead is harmless.
     */
    Vec3 evade(AiObservation obs, AiDifficulty diff, Vec3 base, long now) {
        var self = obs.self();
        if (diff == AiDifficulty.EASY || self.stunned() || self.rooted() || self.dashing()) return base;
        Vec3 from = self.pos();
        boolean hard = diff == AiDifficulty.HARD;
        double earliest = hard ? 12.0 : 8.5;
        Vec3 sidestep = null;
        for (var h : obs.visibleHazards()) {
            double eta = h.threatEta(from, 1.8, hard ? .65 : .30, now);
            if (eta >= earliest && self.velocity().horizontalDistanceSqr() > .0025) {
                eta = h.threatEta(from, 1.8, hard ? .5 : .25, now, self.velocity());
            }
            if (eta >= earliest) continue;
            Vec3 dir = h.approxDirection().multiply(1, 0, 1).normalize();
            Vec3 tangent = dir.lengthSqr() > .01 ? new Vec3(-dir.z, 0, dir.x) : new Vec3(1, 0, 0);
            double miss = from.subtract(h.center()).dot(tangent);
            // For a head-on shot, continue in the current direction instead of reversing in place.
            double preferred = Math.abs(miss) > 0.12 ? miss : self.velocity().dot(tangent);
            int sign = Math.abs(preferred) > 0.01 ? (preferred > 0 ? 1 : -1)
                    : (self.playerId().hashCode() & 1) == 0 ? 1 : -1;
            sidestep = tangent.scale(sign * (hard ? 3.35 : 2.5));
            earliest = eta;
        }
        if (sidestep == null) {
            return dodgeGoal != null && now < dodgeUntil && validStep(obs, dodgeGoal) ? dodgeGoal : base;
        }
        Vec3 advance = base == null ? Vec3.ZERO : base.subtract(from).multiply(1, 0, 1).normalize();
        Vec3 candidate = from.add(sidestep).add(advance.scale(0.9));
        if (!clearDodge(obs, from, candidate, now)) {
            candidate = from.subtract(sidestep);
            if (!clearDodge(obs, from, candidate, now)) return base;
        } else if (hard && obs.visibleHazards().size() > 1) {
            // A second shot can punish the habitual side. Keep the same lane progress
            // and only reverse when the other side exposes us to fewer observed shots.
            int risk = crossings(obs, candidate, now);
            if (risk > 0) {
                Vec3 other = candidate.subtract(sidestep.scale(2));
                if (crossings(obs, other, now) < risk && clearDodge(obs, from, other, now)) candidate = other;
            }
        }
        dodgeGoal = candidate;
        dodgeUntil = now + (hard ? 4 : 3);
        return candidate;
    }

    private static int crossings(AiObservation obs, Vec3 goal, long now) {
        var pos = obs.self().pos();
        var walk = goal.subtract(pos).normalize().scale(.22);
        int threats = 0;
        for (var shot : obs.visibleHazards()) {
            if (shot.threatEta(pos, 1.8, .3, now, walk) <= 12) threats++;
        }
        return threats;
    }

    private static boolean clearDodge(AiObservation obs, Vec3 from, Vec3 to, long now) {
        if (!validStep(obs, to) || obs.unsafeDash(to)
                || AiArenaNavGrid.segmentHitsHostileBarrier(from, to, obs, .4)) return false;
        var grid = AiArenaNavGrid.active();
        return grid == null || grid.hasSweptClearLine(from, to, obs, true, null, now);
    }

    private static boolean validStep(AiObservation obs, Vec3 goal) {
        AiArenaNavGrid grid = AiArenaNavGrid.active();
        return (grid == null || grid.isFineTileWalkable(goal))
                && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, goal)
                && !AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, goal, 0.75);
    }

    static double twinSpacing(AiObservation obs, boolean closeForRelay) {
        var prompts = obs.ownerHints().twins();
        if (prompts != null && prompts.wei()) return TwinRules.BLADE_RANGE - .45;
        // The usual follow slot is two blocks behind Hu Zuo. Leave room for that
        // offset and the last step of the moving reserve before the next lunge.
        if (closeForRelay && prompts != null && prompts.markTicks() > 0
                && obs.self().hpRatio() > .5 && !obs.nearDanger(obs.self().pos(), 1))
            return TwinRules.WEI_Q_DASH_RANGE - 2 - .65;
        return TwinRules.DART_RANGE - .8;
    }

    static Vec3 keepDistance(Vec3 selfPos, Vec3 targetPos, double idealRange) {
        Vec3 delta = selfPos.subtract(targetPos).multiply(1, 0, 1);
        double dist = delta.length();
        if (dist < 1.0E-4) return selfPos;
        return targetPos.add(delta.scale(idealRange / dist));
    }
}
