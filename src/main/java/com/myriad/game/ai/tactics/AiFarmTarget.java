package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.tactics.AiMacroPlanner.Directive;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.LaneSystem;
import com.myriad.registry.ModEntities;
import net.minecraft.world.phys.AABB;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** One selection per decision, shared by the look command and the attack that follows. */
public record AiFarmTarget(Kind kind, Vec3 aim, double distance, boolean waveClear, UUID targetId) {
    public enum Kind { STRUCTURE, MINION, CAMP, CRAB, ACTOR, EMPLACEMENT }

    /** Refresh a committed shot from this seat's delayed reports only. A site marker
     * without a visible occupant is insufficient, even if another monster took its place. */
    Vec3 releasedAim(AiObservation obs, Directive directive, String raidSite) {
        if (targetId == null || kind == Kind.CAMP && directive != Directive.CLEAR_WING_CAMP && obs.self().pos().y < 90.0) return null;
        if (kind == Kind.MINION) {
            for (var unit : obs.objectives()) {
                if (targetId.equals(unit.id()) && unit.isMinion() && unit.health() > 0) {
                    return unit.pos().add(0, obs.self().role().isRanged() ? .8 : 1.15, 0);
                }
            }
        } else if (kind == Kind.CAMP || kind == Kind.CRAB) {
            for (var camp : obs.camps()) {
                if ((raidSite == null || raidSite.equals(camp.spawnPointId()))
                        && targetId.equals(camp.entityId()) && camp.alive()) return campAim(camp);
            }
        }
        return null;
    }

    /** Sight tests receive actual aim points on observed bodies. No live units are queried here. */
    public static AiFarmTarget choose(AiObservation obs, CharacterType hero, AiDifficulty difficulty,
            Directive directive, double heroDistance, float enemyLife, boolean urgentFight,
            double basicRange, double clearRange, Predicate<Vec3> clearSight) {
        return choose(obs, hero, difficulty, directive, heroDistance, enemyLife, urgentFight,
                basicRange, clearRange, clearSight, null, false);
    }

    static AiFarmTarget choose(AiObservation obs, CharacterType hero, AiDifficulty difficulty,
            Directive directive, double heroDistance, float enemyLife, boolean urgentFight,
            double basicRange, double clearRange, Predicate<Vec3> clearSight, String raidSite, boolean securing) {
        boolean defend = directive == Directive.DEFEND_BASE;
        if (urgentFight || heroDistance < 4.5) return null;
        var self = obs.self();
        Vec3 from = self.pos();
        boolean ranged = self.role().isRanged();
        var tower = AiTerritorySafety.frontmostEnemyTower(obs);
        var target = tower;
        if (target == null) {
            for (var obj : obs.objectives()) {
                if (obj.isCrystal() && obj.faction() != self.faction()) {
                    target = obj;
                    break;
                }
            }
        }
        AiFarmTarget structure = null;
        // A vulnerable structure backed by an advancing wave takes priority over distant defenders.
        if (target != null && target.health() > 0) {
            boolean pushing = directive == Directive.PUSH_CRYSTAL || directive == Directive.PUSH_TOWER;
            boolean finish = target.isCrystal() && target.hpRatio() < .12f;
            if (self.playerId().equals(target.towerLockTarget()) && !finish) return null;
            if ((finish || heroDistance > (pushing ? 8.0 : 12.0))
                    && (finish || AiTerritorySafety.hasSiegeEscort(obs, target) || !AiTerritorySafety.isInsideEnemyDefenseRange(obs, from, 0))) {
                var shot = structureShot(self.eyePos(), ranged, target, basicRange, clearSight);
                if (shot != null) {
                    if (finish || !pushing || !target.isTower() || target.hpRatio() <= .12f) return shot;
                    if (!waveAtRisk(obs, target)) return shot;
                    structure = shot;
                }
            }
        }
        boolean dedicated = directive == Directive.CONTEST_CRAB || directive == Directive.CLEAR_WING_CAMP;
        if (from.y >= 90.0) {
            double sameFloorEnemy = Double.POSITIVE_INFINITY;
            for (var e : obs.visibleEnemies()) {
                if (Math.abs(e.pos().y - from.y) <= 5.0) {
                    sameFloorEnemy = Math.min(sameFloorEnemy, from.distanceTo(e.pos()));
                }
            }
            if (sameFloorEnemy > 7.5) {
                var skyCamp = chooseCamp(obs, basicRange, clearRange, Directive.CLEAR_WING_CAMP, clearSight, null);
                if (skyCamp != null) return skyCamp;
            }
        }
        if (dedicated && heroDistance > 7) {
            var camp = chooseCamp(obs, basicRange, clearRange, directive, clearSight, raidSite);
            if (camp != null && (camp.kind == Kind.CRAB || heroDistance > 12)) return camp;
            // A legal last hit should survive the handoff from SECURE even
            // when a healthy enemy comes into view. Do not step toward them.
            if (securing && camp != null && difficulty == AiDifficulty.HARD && raidSite != null
                    && camp.distance <= basicRange && enemyLife >= .5f && self.hpRatio() >= .6
                    && !obs.nearDanger(from, .8)) {
                for (var c : obs.camps()) if (c.alive() && raidSite.equals(c.spawnPointId())
                        && c.health() <= .32 * c.maxHealth()) return camp;
            }
        }
        // Do not trade a kill for a last hit. A low enemy behind a pillar never blocks farming.
        double reach = switch (hero) {
            case LUOXIA, HANZE, QINGLUO -> basicRange;
            case TIANXING -> self.skillReady(1) ? 18 : 8;
            case CHIXIAO, FENJUE -> self.skillReady(1) ? 10 : 6;
            default -> basicRange;
        };
        if (enemyLife < .32f && heroDistance <= reach) return null;

        // Take an uncontested shot without counting a costume as a hero or a gun as a
        // minion. Never pursue these contacts or retain a target lock after losing sight.
        if ((!obs.visibleActors().isEmpty() || !obs.visibleEmplacements().isEmpty())
                && heroDistance > Math.min(9, basicRange)) {
            AiFarmTarget exposed = null;
            for (var point : obs.visibleActors()) {
                exposed = closer(exposed, Kind.ACTOR, point, self.eyePos(), basicRange, heroDistance, clearSight);
            }
            // These two custom basic attacks have no device collision path.
            if (hero != CharacterType.HUZUO && hero != CharacterType.JIE) {
                for (var point : obs.visibleEmplacements()) {
                    exposed = closer(exposed, Kind.EMPLACEMENT, point, self.eyePos(), basicRange, heroDistance, clearSight);
                }
            }
            if (exposed != null) return exposed;
        }

        AiObservation.ObjectiveView best = null;
        double aimHeight = ranged ? .8 : 1.15;
        double bestScore = Double.POSITIVE_INFINITY;
        double search = Math.max(basicRange, clearRange);
        for (var m : obs.objectives()) {
            if (!m.isMinion() || m.faction() == self.faction() || m.health() <= 0) continue;
            if (structure != null && m.pos().distanceToSqr(target.pos()) > 12 * 12) continue;
            double d2 = from.distanceToSqr(m.pos());
            if (d2 > search * search) continue;
            boolean stripEscort = protectsAttackers(obs, m);
            if (!defend && !stripEscort && AiMacroPlanner.shouldYieldMinionLastHit(obs, m)) continue;
            boolean lastHit = m.lastHit() || m.hpRatio() < .22f;
            if (!defend && !stripEscort && heroDistance <= reach && (heroDistance < (ranged ? 9 : 6) || !lastHit && enemyLife < .65f)) continue;
            // Beginners hit what is close. Experienced players notice the executable backline.
            double score = switch (difficulty) {
                case EASY -> d2 + m.hpRatio() * 8;
                case NORMAL -> m.health() + d2 * .35;
                case HARD -> m.health() + d2 * .14 - (lastHit && "SIEGE".equals(m.kind()) ? 80 : 0);
            };
            if (d2 > basicRange * basicRange) score += 250;
            else if (m.lastHit() && difficulty != AiDifficulty.EASY) {
                // Prefer a secure cannon last hit to a lower-health but less
                // valuable target. The estimate includes weapon-specific executes.
                var kind = "SIEGE".equals(m.kind()) ? LaneSystem.Kind.SIEGE
                        : "MAGIC".equals(m.kind()) ? LaneSystem.Kind.MAGIC
                        : "RANGED".equals(m.kind()) ? LaneSystem.Kind.RANGED : LaneSystem.Kind.MELEE;
                score -= 180 + LaneSystem.minionBaseGold(kind, obs.arena().tempo()) * 3;
            }
            if (stripEscort) {
                // Strip protection granted by the siege wave before a distant skirmish.
                score -= 600 + ("SIEGE".equals(m.kind()) ? 250 : 0);
            }
            if (score < bestScore && clearSight.test(m.pos().add(0, aimHeight, 0))) {
                best = m;
                bestScore = score;
            }
        }
        if (best == null) {
            if (from.y >= 90.0 && heroDistance > 9.0) {
                var skyCamp = chooseCamp(obs, basicRange, clearRange, Directive.CLEAR_WING_CAMP, clearSight, null);
                if (skyCamp != null) return skyCamp;
            }
            return structure;
        }
        double d = from.distanceTo(best.pos());
        boolean waveClear = false;
        if (d <= clearRange && best.hpRatio() > .20f) {
            for (var other : obs.objectives()) {
                if (other != best && other.isMinion() && other.faction() == best.faction()
                        && other.pos().distanceToSqr(best.pos()) <= 16) {
                    waveClear = true;
                    break;
                }
            }
        }
        return new AiFarmTarget(Kind.MINION, best.pos().add(0, aimHeight, 0), d,
                d > basicRange || !best.lastHit() && (waveClear || defend && d <= clearRange), best.id());
    }

    private static AiFarmTarget closer(AiFarmTarget best, Kind kind, Vec3 point, Vec3 eye,
            double range, double heroDistance, Predicate<Vec3> clearSight) {
        double distance = eye.distanceTo(point);
        if (distance > range || distance >= heroDistance || best != null && distance >= best.distance()
                || !clearSight.test(point)) return best;
        return new AiFarmTarget(kind, point, distance, false, null);
    }

    /**
     * Raised towers and crystals can expose their upper body above an occluded pedestal.
     * Test the near face of the registered combat body, never the platform radius reserved
     * for minions. The input gateway still uses the actual look ray and server attack range.
     */
    public static AiFarmTarget structureShot(Vec3 eye, boolean ranged, AiObservation.ObjectiveView target,
            double reach, Predicate<Vec3> clearSight) {
        Vec3 base = target.pos();
        var type = target.isCrystal() ? ModEntities.BASE_CRYSTAL.get() : ModEntities.DEFENSE_TOWER.get();
        double half = type.getWidth() / 2.0;
        double height = type.getHeight();
        if (Math.abs(eye.x - base.x) > half + reach || Math.abs(eye.z - base.z) > half + reach) return null;
        var box = new AABB(base.x - half, base.y, base.z - half, base.x + half, base.y + height, base.z + half);
        if (box.distanceToSqr(eye) > reach * reach) return null;
        for (int i = 0; i < 3; i++) {
            Vec3 aim;
            if (ranged) {
                // Magic bullets test the central volume first. If the pedestal blocks this
                // line, raise the shot and retest. Do not change height after the ray test.
                aim = base.add(0, height * (i == 0 ? .50 : i == 1 ? .78 : .30), 0);
            } else {
                // An inside point leaves a small error margin when the lower face is just in reach.
                double y = Math.clamp(eye.y + (i == 0 ? .6 : i == 1 ? .0 : 1.5), base.y + .12, base.y + height - .12);
                aim = new Vec3(Math.clamp(eye.x, box.minX + .12, box.maxX - .12), y,
                        Math.clamp(eye.z, box.minZ + .12, box.maxZ - .12));
            }
            Vec3 contact = box.contains(eye) ? eye : box.clip(eye, aim).orElse(null);
            if (contact == null || contact.distanceToSqr(eye) > reach * reach || !clearSight.test(aim)) continue;
            return new AiFarmTarget(Kind.STRUCTURE, aim, contact.distanceTo(eye), false, target.id());
        }
        return null;
    }

    private static boolean waveAtRisk(AiObservation obs, AiObservation.ObjectiveView tower) {
        double support = 0;
        int pressure = 0;
        boolean tanking = false;
        for (var m : obs.objectives()) {
            if (!m.isMinion() || m.health() <= 0) continue;
            double d2 = m.pos().distanceToSqr(tower.pos());
            if (m.faction() == obs.self().faction()) {
                if (d2 > LaneSystem.TOWER_ESCORTED_RADIUS * LaneSystem.TOWER_ESCORTED_RADIUS) continue;
                support += m.hpRatio();
                if (m.id().equals(tower.towerLockTarget()) && m.hpRatio() > .4) tanking = true;
            } else if (d2 <= 12 * 12 && m.hpRatio() > .10) {
                pressure += "SIEGE".equals(m.kind()) ? 2 : 1;
            }
        }
        return pressure > 0 && pressure > support + (tanking ? 1 : 0);
    }

    private static boolean protectsAttackers(AiObservation obs, AiObservation.ObjectiveView minion) {
        double radius = LaneSystem.TOWER_ESCORTED_RADIUS;
        for (var obj : obs.objectives()) {
            if ((obj.isTower() || obj.isCrystal()) && obj.health() > 0 && obj.faction() == obs.self().faction()
                    && minion.pos().distanceToSqr(obj.pos()) <= radius * radius) return true;
        }
        return false;
    }

    // A .9-block aim point skims the scout and clears the hare and fox entirely.
    // Use the same released target point when selecting and refreshing a shot.
    private static Vec3 campAim(AiObservation.CampView camp) {
        var type = MonsterType.byId(camp.typeId());
        var model = type == null ? null : type.cherryModel();
        return camp.pos().add(0, model == null ? .9 : Math.min(.9, model.height() * .7), 0);
    }

    private static AiFarmTarget chooseCamp(AiObservation obs, double basicRange, double clearRange,
            Directive directive, Predicate<Vec3> clearSight, String raidSite) {
        AiObservation.CampView best = null;
        double bestD = Double.POSITIVE_INFINITY;
        double bestScore = Double.POSITIVE_INFINITY;
        for (var camp : obs.camps()) {
            if (!camp.alive() || (directive == Directive.CONTEST_CRAB) != camp.riftCrab()) continue;
            if (obs.self().pos().y >= 90.0 && Math.abs(camp.pos().y - obs.self().pos().y) > 4.5) continue;
            if (raidSite != null && !raidSite.equals(camp.spawnPointId())) continue;
            // A long-range cast from outside the leash only starts a return and heal.
            // Leave room for a strafe and reaction latency before the first shot.
            if (obs.self().pos().distanceToSqr(camp.marker()) > 17 * 17) continue;
            double d = obs.self().pos().distanceTo(camp.pos());
            double hitbox = camp.riftCrab() ? 1.85 : camp.maxHealth() >= 900f ? .6 : .15;
            // Strafing around a pair can swap which body is nearer every few ticks.
            // Finish the wounded one before drawing another monster's attention.
            double fraction = camp.health() / Math.max(1, camp.maxHealth());
            double score = d + (fraction >= 1 ? 3 : 0) + fraction * 5;
            if (d <= Math.max(basicRange + hitbox, clearRange) && score < bestScore && clearSight.test(campAim(camp))) {
                bestScore = score;
                bestD = d;
                best = camp;
            }
        }
        if (best == null) return null;
        return new AiFarmTarget(best.riftCrab() ? Kind.CRAB : Kind.CAMP, campAim(best), bestD,
                bestD <= clearRange && (best.health() > 100f || bestD > basicRange), best.entityId());
    }
}
