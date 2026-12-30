package com.myriad.game.ai.engine;

import com.myriad.game.Faction;
import com.myriad.game.lane.DefenseTowerEntity;
import com.myriad.game.lane.LaneSystem;
import net.minecraft.world.phys.Vec3;

/**
 * Single source of truth for arena territory safety, enemy defense structure rings (both Towers
 * AND Crystals), enemy front-tower line depth, and enemy fountain exclusion across all AI layers
 * (team macro, lane positioning, micro targeting/retreat, dash skills, and pathfinding).
 */
public final class AiTerritorySafety {
    private AiTerritorySafety() {}

    /**
     * A native melee ray stops at a friendly body in front of the target. Estimate its line
     * from the delayed ally/wave view only. The server still picks and validates the actual hit.
     */
    public static boolean meleeScreened(AiObservation obs, Vec3 aim) {
        return meleeScreened(obs, aim, 5.0);
    }

    /** The combat router can be granted a temporary longer interaction ray. */
    public static boolean meleeScreened(AiObservation obs, Vec3 aim, double range) {
        Vec3 eye = obs.self().eyePos();
        Vec3 delta = aim.subtract(eye);
        double length2 = delta.horizontalDistanceSqr();
        if (length2 < 0.2 || length2 > range * range) return false;
        for (var ally : obs.allies()) {
            if (ally.alive() && blocksRay(eye, delta, length2, ally.pos(), .30, 1.8)) return true;
        }
        for (var obj : obs.objectives()) {
            if (obj.faction() != obs.self().faction() || !obj.isMinion() || obj.health() <= 0) continue;
            boolean siege = "SIEGE".equals(obj.kind());
            if (blocksRay(eye, delta, length2, obj.pos(), siege ? .75 : .425, siege ? 2 : 1.55)) return true;
        }
        return false;
    }

    private static boolean blocksRay(Vec3 eye, Vec3 delta, double length2, Vec3 feet, double width, double height) {
        double dx = feet.x - eye.x;
        double dz = feet.z - eye.z;
        double t = (dx * delta.x + dz * delta.z) / length2;
        if (t <= .03 || t >= .95) return false;
        double y = eye.y + t * delta.y - feet.y;
        return y >= 0 && y <= height && Math.abs(dx - t * delta.x) <= width && Math.abs(dz - t * delta.z) <= width;
    }

    /** Base enemy fountain exclusion radius on full arenas (6.0b lethal aura + 5.5b safety buffer). */
    public static final double ENEMY_FOUNTAIN_BASE_RADIUS = 11.5;
    /** Default allowable depth behind the enemy's frontmost alive tower (e.g. circling beside it during siege). */
    public static final double BEHIND_FRONT_TOWER_MARGIN = 3.5;
    /** Stricter depth cap for offensive targeting, wing-camp invading, and flank waypoints. */
    public static final double BEHIND_FRONT_TOWER_STRICT_MARGIN = 2.0;

    /** Authoritative defense attack range (16.0b on real maps; honors custom smaller ranges in unit fixtures). */
    public static double effectiveDefenseRange(AiObservation.ObjectiveView obj) {
        if (obj == null) return DefenseTowerEntity.ATTACK_RANGE;
        return obj.towerRange() > 0.0 ? obj.towerRange() : DefenseTowerEntity.ATTACK_RANGE;
    }

    /** True if {@code obj} is an alive hostile defense structure (Tower OR Crystal — both fire at heroes!). */
    public static boolean isHostileDefense(AiObservation obs, AiObservation.ObjectiveView obj) {
        return obs != null && obj != null
                && obj.faction() != obs.self().faction()
                && (obj.isTower() || obj.isCrystal());
    }

    /**
     * Adaptive enemy fountain exclusion radius:
     * - Full arenas (crystal >= 15b from fountain): full 11.5b exclusion zone (never blocks front-side crystal siege).
     * - Compact test arenas: shrinks down to at least {@code FOUNTAIN_RADIUS + 1.5} (7.5b) so crystal sieging remains clean.
     */
    public static double enemyFountainExclusionRadius(AiObservation obs) {
        if (obs == null || obs.arena() == null || obs.arena().enemyFountain() == null) {
            return ENEMY_FOUNTAIN_BASE_RADIUS;
        }
        Vec3 ef = obs.arena().enemyFountain();
        Vec3 ec = obs.arena().enemyCrystal();
        if (ec == null) return ENEMY_FOUNTAIN_BASE_RADIUS;
        double crystalGap = horizDist(ec, ef);
        if (crystalGap < 1.0) {
            // Synthetic fixture where crystal & fountain are colocated: keep only strict lethal aura.
            return LaneSystem.FOUNTAIN_RADIUS + 0.5;
        }
        return Math.min(ENEMY_FOUNTAIN_BASE_RADIUS, Math.max(LaneSystem.FOUNTAIN_RADIUS + 1.5, crystalGap - 3.5));
    }

    /**
     * True when {@code pt} lies inside the hostile fountain exclusion zone OR behind the enemy crystal
     * toward their fountain (where walking/chasing offers zero objective value and leads straight to fountain death).
     */
    public static boolean isInEnemyFountainZone(AiObservation obs, Vec3 pt, double extraPad) {
        if (obs == null || pt == null || obs.arena() == null || obs.arena().enemyFountain() == null) {
            return false;
        }
        Vec3 ef = obs.arena().enemyFountain();
        double r = enemyFountainExclusionRadius(obs) + Math.max(0.0, extraPad);
        if (horizDistSqr(pt, ef) <= r * r) {
            return true;
        }
        Vec3 ec = obs.arena().enemyCrystal();
        Vec3 axis = laneAxisToEnemy(obs);
        if (ec != null && axis != null && horizDistSqr(ec, ef) >= 64.0) {
            // Never chase behind enemy crystal toward their fountain!
            double behindCrystal = pt.subtract(ec).multiply(1, 0, 1).dot(axis);
            if (behindCrystal > 2.5 - Math.max(0.0, extraPad * 0.5)) {
                return true;
            }
        }
        return false;
    }

    /** Returns the enemy's frontmost alive defense TOWER (lowest tier), or {@code null} if all enemy towers are down. */
    public static AiObservation.ObjectiveView frontmostEnemyTower(AiObservation obs) {
        if (obs == null) return null;
        Faction myFaction = obs.self().faction();
        AiObservation.ObjectiveView front = null;
        int bestTier = Integer.MAX_VALUE;
        for (var obj : obs.objectives()) {
            if (obj.faction() != myFaction && obj.isTower() && obj.tier() < bestTier) {
                bestTier = obj.tier();
                front = obj;
            }
        }
        return front;
    }

    /**
     * Signed distance (blocks) that {@code pt} lies BEHIND the enemy's frontmost alive tower along
     * the ownFountain -> enemyFountain push axis. Returns {@code -Infinity} when no enemy tower survives.
     */
    public static double depthBehindFrontEnemyTower(AiObservation obs, Vec3 pt) {
        if (obs == null || pt == null) return Double.NEGATIVE_INFINITY;
        AiObservation.ObjectiveView front = frontmostEnemyTower(obs);
        if (front == null) return Double.NEGATIVE_INFINITY;
        Vec3 axis = laneAxisToEnemy(obs);
        if (axis == null) return Double.NEGATIVE_INFINITY;
        return pt.subtract(front.pos()).multiply(1, 0, 1).dot(axis);
    }

    /** True when {@code pt} crosses behind the enemy's frontmost alive tower beyond {@code margin} blocks. */
    public static boolean isBehindFrontEnemyTower(AiObservation obs, Vec3 pt, double margin) {
        return depthBehindFrontEnemyTower(obs, pt) > margin;
    }

    /**
     * True when {@code pt} is in forbidden enemy deep territory:
     * either inside the enemy fountain/behind-crystal zone, OR behind the enemy's frontmost alive tower.
     */
    public static boolean isInForbiddenEnemyTerritory(AiObservation obs, Vec3 pt) {
        return isInEnemyFountainZone(obs, pt, 0.0)
                || isBehindFrontEnemyTower(obs, pt, BEHIND_FRONT_TOWER_MARGIN);
    }

    /** True if {@code pt} lies inside ANY hostile defense structure's (Tower or Crystal) attack ring. */
    public static boolean isInsideEnemyDefenseRange(AiObservation obs, Vec3 pt, double extraPad) {
        if (obs == null || pt == null) return false;
        for (var obj : obs.objectives()) {
            if (!isHostileDefense(obs, obj)) continue;
            double r = effectiveDefenseRange(obj) + extraPad;
            if (horizDistSqr(pt, obj.pos()) <= r * r) return true;
        }
        return false;
    }

    /** An escort may draw fire at 16 blocks while the building still takes only
     * one fifth of hero damage. Commit to the structure at the actual 12-block ring. */
    public static boolean hasSiegeEscort(AiObservation obs, AiObservation.ObjectiveView target) {
        double radius = LaneSystem.TOWER_ESCORTED_RADIUS;
        for (var m : obs.objectives()) {
            if (m.isMinion() && m.health() > 0 && m.faction() == obs.self().faction()
                    && m.pos().distanceToSqr(target.pos()) <= radius * radius) return true;
        }
        return false;
    }

    /** True if at least one alive allied lane minion is inside {@code defense}'s attack ring to soak shots. */
    public static boolean hasAlliedMinionUnderDefense(AiObservation obs, AiObservation.ObjectiveView defense) {
        if (obs == null || defense == null) return false;
        double r = effectiveDefenseRange(defense);
        double r2 = r * r;
        Faction myFaction = obs.self().faction();
        for (var m : obs.objectives()) {
            // Tower acquisition uses 3-D range. A minion on the bridge above the ring cannot tank it.
            if (m.isMinion() && m.faction() == myFaction && m.health() > 0f
                    && m.pos().distanceToSqr(defense.pos()) <= r2) {
                return true;
            }
        }
        return false;
    }

    /**
     * Navigation normally excludes the entire attack circle. Open that route only for a covered
     * push at the currently vulnerable building. A second overlapping circle must also be covered.
     */
    static boolean isEscortedSiegeGoal(AiObservation obs, Vec3 goal) {
        if (goal == null || isInForbiddenEnemyTerritory(obs, goal)) return false;
        var front = frontmostEnemyTower(obs);
        boolean pushing = false;
        for (var obj : obs.objectives()) {
            if (!isHostileDefense(obs, obj)) continue;
            double r = effectiveDefenseRange(obj) + 1.0;
            if (horizDistSqr(goal, obj.pos()) > r * r) continue;
            if (obs.self().playerId().equals(obj.towerLockTarget())
                    || !hasAlliedMinionUnderDefense(obs, obj)) return false;
            if (front == null ? obj.isCrystal() : obj == front) pushing = true;
        }
        return pushing;
    }

    /**
     * Returns the hostile Tower or Crystal currently threatening {@code pos} (either locked onto self,
     * OR containing {@code pos} with no allied minion tanking it).
     */
    public static AiObservation.ObjectiveView findDangerEnemyDefense(AiObservation obs, Vec3 pos) {
        if (obs == null || pos == null) return null;
        AiObservation.ObjectiveView fallback = null;
        for (var obj : obs.objectives()) {
            if (!isHostileDefense(obs, obj)) continue;
            double r = effectiveDefenseRange(obj);
            if (horizDistSqr(pos, obj.pos()) > r * r) continue;
            if (obs.self().playerId().equals(obj.towerLockTarget())) return obj;
            if (!hasAlliedMinionUnderDefense(obs, obj)) fallback = obj;
        }
        return fallback;
    }

    /** True if standing at {@code pos} is actively dangerous under an unescorted or self-locked Tower/Crystal. */
    public static boolean isInEnemyDefenseDanger(AiObservation obs, Vec3 pos) {
        return findDangerEnemyDefense(obs, pos) != null;
    }

    /** True if {@code pt} lies inside a hostile defense ring that has NO allied minion tanking it. */
    public static boolean isUnderUnescortedEnemyDefense(AiObservation obs, Vec3 pt, double extraPad) {
        if (obs == null || pt == null) return false;
        for (var obj : obs.objectives()) {
            if (!isHostileDefense(obs, obj)) continue;
            double r = effectiveDefenseRange(obj) + extraPad;
            if (horizDistSqr(pt, obj.pos()) <= r * r && !hasAlliedMinionUnderDefense(obs, obj)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Clamps any offensive / chase / kite / flank goal strictly back to safe territory:
     * 1) Never inside the enemy fountain or behind enemy crystal.
     * 2) Never behind the enemy's frontmost alive tower.
     * 3) Unless {@code allowDefenseRing} is true, never inside an unescorted enemy Tower/Crystal ring.
     */
    public static Vec3 clampGoalToSafeTerritory(AiObservation obs, Vec3 goal, boolean allowDefenseRing) {
        if (obs == null || goal == null || obs.arena() == null) return goal;
        Vec3 out = goal;
        Vec3 axis = laneAxisToEnemy(obs);

        // 1. Pull back in front of enemy frontmost alive tower if beyond its line.
        AiObservation.ObjectiveView frontTower = frontmostEnemyTower(obs);
        if (frontTower != null && axis != null) {
            double depth = out.subtract(frontTower.pos()).multiply(1, 0, 1).dot(axis);
            if (depth > BEHIND_FRONT_TOWER_STRICT_MARGIN) {
                double pull = depth - (BEHIND_FRONT_TOWER_STRICT_MARGIN - 1.5);
                out = out.subtract(axis.scale(pull));
            }
        }

        // 2. Pull back outside enemy fountain & in front of enemy crystal.
        Vec3 ef = obs.arena().enemyFountain();
        Vec3 ec = obs.arena().enemyCrystal();
        if (ec != null && ef != null && axis != null && horizDistSqr(ec, ef) >= 64.0) {
            double behindCrystal = out.subtract(ec).multiply(1, 0, 1).dot(axis);
            if (behindCrystal > 1.5) {
                out = out.subtract(axis.scale(behindCrystal + 1.5));
            }
        }
        if (ef != null) {
            double excl = enemyFountainExclusionRadius(obs) + 1.5;
            Vec3 away = out.subtract(ef).multiply(1, 0, 1);
            double d = away.length();
            if (d < excl) {
                Vec3 dir = d > 1.0E-4 ? away.scale(1.0 / d) : (axis != null ? axis.scale(-1.0) : new Vec3(-1, 0, 0));
                out = ef.add(dir.scale(excl));
            }
        }

        // 3. Unless explicitly allowed to dive, keep outside unescorted enemy Tower/Crystal rings on our side!
        if (!allowDefenseRing) out = outsideRings(obs, out, true);
        return out.y == goal.y ? out : new Vec3(out.x, goal.y, out.z);
    }

    static Vec3 standOutsideDefense(AiObservation obs, Vec3 goal) {
        return outsideRings(obs, goal, false);
    }

    private static Vec3 outsideRings(AiObservation obs, Vec3 goal, boolean allowEscort) {
        Vec3 out = goal;
        Vec3 ownFountain = obs.arena().ownFountain();
        for (var obj : obs.objectives()) {
            if (!isHostileDefense(obs, obj)) continue;
            double r = effectiveDefenseRange(obj) + 1.5;
            if (horizDistSqr(out, obj.pos()) <= r * r && !(allowEscort && hasAlliedMinionUnderDefense(obs, obj))) {
                Vec3 toHome = ownFountain.subtract(obj.pos()).multiply(1, 0, 1);
                Vec3 radial = out.subtract(obj.pos()).multiply(1, 0, 1);
                Vec3 safeDir = toHome.lengthSqr() > 1.0E-4 ? toHome.normalize() : Vec3.ZERO;
                if (radial.lengthSqr() > 1.0E-4 && radial.dot(safeDir) > 0.0) {
                    safeDir = safeDir.scale(0.65).add(radial.normalize().scale(0.35)).normalize();
                }
                if (safeDir.lengthSqr() > 1.0E-4) {
                    out = obj.pos().add(safeDir.scale(r + 1.0));
                }
            }
        }
        return out.y == goal.y ? out : new Vec3(out.x, goal.y, out.z);
    }

    /**
     * Monotonic navigation cost penalty for A* (Fine, Coarse, Local) that prevents routing through
     * enemy fountain zones, behind alive enemy towers (e.g. detouring behind enemy high-ground/crystal),
     * or through unescorted enemy defense rings.
     * Because behind-tower & fountain penalties strictly INCREASE with depth, an AI that accidentally
     * got knocked behind a tower is automatically guided OUT toward its own half rather than deeper!
     */
    public static float navigationPenalty(AiObservation obs, Vec3 pt, boolean avoidDefenseRings, boolean coarseScale) {
        if (pt == null) return 0f;
        return navigationPenalty(obs, pt.x, pt.z, avoidDefenseRings, coarseScale);
    }

    /** Zero-allocation scalar overload for A* inner loops over fine/coarse grids. */
    public static float navigationPenalty(
            AiObservation obs, double px, double pz, boolean avoidDefenseRings, boolean coarseScale) {
        if (obs == null || obs.arena() == null) return 0f;
        float pen = 0f;

        Vec3 of = obs.arena().ownFountain();
        Vec3 ef = obs.arena().enemyFountain();
        double axX = 0.0, axZ = 0.0;
        boolean hasAxis = false;
        if (of != null && ef != null) {
            double dx = ef.x - of.x;
            double dz = ef.z - of.z;
            double len2 = dx * dx + dz * dz;
            if (len2 >= 1.0) {
                double inv = 1.0 / Math.sqrt(len2);
                axX = dx * inv;
                axZ = dz * inv;
                hasAxis = true;
            }
        }

        // 1. Enemy fountain hard exclusion with radial outward gradient.
        if (ef != null) {
            double excl = enemyFountainExclusionRadius(obs);
            double dx = px - ef.x;
            double dz = pz - ef.z;
            double d2 = dx * dx + dz * dz;
            if (d2 <= excl * excl) {
                double d = Math.sqrt(d2);
                pen += (coarseScale ? 260.0f : 220.0f) + (float) ((excl - d) * 18.0);
            }
        }

        // 2. Behind enemy frontmost alive tower monotonic depth penalty (ALWAYS active — prevents behind-tower detours!).
        if (hasAxis) {
            AiObservation.ObjectiveView front = frontmostEnemyTower(obs);
            if (front != null) {
                double depth = (px - front.pos().x) * axX + (pz - front.pos().z) * axZ;
                if (depth > 2.0) {
                    pen += (coarseScale ? 36.0f : 24.0f) + (float) ((depth - 2.0) * (coarseScale ? 5.0 : 3.8));
                }
            }
            // 3. Behind enemy crystal toward fountain penalty (even when all towers are down!).
            Vec3 ec = obs.arena().enemyCrystal();
            if (ec != null && ef != null) {
                double cdx = ec.x - ef.x;
                double cdz = ec.z - ef.z;
                if (cdx * cdx + cdz * cdz >= 64.0) {
                    double behindCrystal = (px - ec.x) * axX + (pz - ec.z) * axZ;
                    if (behindCrystal > 2.0) {
                        pen += (coarseScale ? 120.0f : 90.0f) + (float) ((behindCrystal - 2.0) * 12.0);
                    }
                }
            }
        }

        // 4. Hostile defense rings (Tower + Crystal) when avoiding tower fire.
        if (avoidDefenseRings) {
            double pad = coarseScale ? 1.5 : 1.0;
            for (var obj : obs.objectives()) {
                if (!isHostileDefense(obs, obj)) continue;
                double r = effectiveDefenseRange(obj) + pad;
                double dx = px - obj.pos().x;
                double dz = pz - obj.pos().z;
                if (dx * dx + dz * dz <= r * r) {
                    pen += coarseScale ? 48.0f : 28.0f;
                    break;
                }
            }
        }
        return pen;
    }

    /** Unit XZ vector pointing from own fountain toward enemy fountain, or {@code null} if degenerate. */
    public static Vec3 laneAxisToEnemy(AiObservation obs) {
        if (obs == null || obs.arena() == null
                || obs.arena().ownFountain() == null || obs.arena().enemyFountain() == null) {
            return null;
        }
        Vec3 delta = obs.arena().enemyFountain().subtract(obs.arena().ownFountain()).multiply(1, 0, 1);
        double len2 = delta.lengthSqr();
        if (len2 < 1.0) return null;
        return delta.scale(1.0 / Math.sqrt(len2));
    }

    private static double horizDist(Vec3 a, Vec3 b) {
        return Math.sqrt(horizDistSqr(a, b));
    }

    private static double horizDistSqr(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return dx * dx + dz * dz;
    }
}
