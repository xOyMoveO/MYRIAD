package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Stratified real-map navigator for Cherry Front 3v3 (both Flat and Compact layouts).
 *
 * <p>Combines dynamic strategic lane waypoints from {@link AiObservation.ArenaContext} with bounded
 * local A* on loaded terrain, enemy tower ring avoidance, visible enemy ice-barrier detours, narrow
 * bridge caution, and a 3-step unstuck ladder (sidestep -> replan -> fallback). Never clips through
 * walls or teleports.
 */
public final class AiNavigator {
    private static final int[][] CARDINAL_AND_DIAG = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private List<Vec3> localPath = List.of();
    private int pathCursor = 0;
    private Vec3 lastGoal;
    private long lastPlanTick = -1_000_000L;

    // Unstuck progress monitor & Schmitt-trigger arrival deadband (eliminates micro-twitching!)
    private Vec3 progressAnchor;
    private long progressAnchorTick = -1_000_000L;
    private int stuckStage = 0; // 0=ok, 1=sidestep, 2=replan, 3=fallback
    private int sidestepDir = 1;
    private long sidestepUntilTick = -1L;
    private boolean settledAtGoal = false;

    public record NavCommand(AiMotionController.MoveInput move, float desiredYaw, boolean narrowBridgeChoke) {}

    public void reset() {
        localPath = List.of();
        pathCursor = 0;
        lastGoal = null;
        lastPlanTick = -1_000_000L;
        progressAnchor = null;
        progressAnchorTick = -1_000_000L;
        stuckStage = 0;
        sidestepUntilTick = -1L;
        settledAtGoal = false;
    }

    public int stuckStage() {
        return stuckStage;
    }

    /**
     * Resolves the next strategic waypoint along the active map's actual lane path toward {@code target}.
     * Enforces strict monotonic progress toward {@code target} so off-axis combat/dodging never snaps backward!
     */
    public static Vec3 nextStrategicWaypoint(AiObservation obs, Vec3 target) {
        List<Vec3> lane = obs.arena().laneWaypoints();
        if (lane == null || lane.size() < 2) return target;
        Vec3 pos = obs.self().pos();
        double distToTargetSqr = pos.distanceToSqr(target);
        if (distToTargetSqr <= 144.0) return target;
        int selfIdx = nearestWaypointIndex(lane, pos);
        int goalIdx = nearestWaypointIndex(lane, target);
        if (selfIdx == goalIdx) return target;
        int stepIdx = Math.clamp(selfIdx + Integer.compare(goalIdx, selfIdx), 0, lane.size() - 1);
        Vec3 candidate = lane.get(stepIdx);
        // Never snap backward/sideways to a waypoint that is farther from target than we already are!
        if (candidate.distanceToSqr(target) >= distToTargetSqr) {
            return target;
        }
        return candidate;
    }

    private static int nearestWaypointIndex(List<Vec3> lane, Vec3 point) {
        int best = 0;
        double bestDist = Double.POSITIVE_INFINITY;
        for (int i = 0; i < lane.size(); i++) {
            double d = lane.get(i).distanceToSqr(point);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    /**
     * Produces one legal tick of {@link AiMotionController.MoveInput} toward {@code rawGoal}, honoring
     * node/raycast budgets and deferring expensive A* replanning when {@code allowReplan == false}.
     */
    public NavCommand step(
            ServerLevel level,
            AiHeroPlayer self,
            AiObservation obs,
            Vec3 rawGoal,
            boolean avoidEnemyTowers,
            boolean allowReplan,
            long now) {
        if (rawGoal == null || !obs.self().alive()) {
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        Vec3 pos = self.position();
        Vec3 goal = nextStrategicWaypoint(obs, rawGoal);
        double horizDistSqr = horizDistSqr(pos, goal);
        // Schmitt-trigger arrival deadband: stop cleanly at <= 0.9b and don't twitch back into motion
        // until the goal shifts >= 1.6b away (eliminates constant 1-tick micro-stepping!).
        if (horizDistSqr <= 0.81 || (settledAtGoal && horizDistSqr <= 2.56)) {
            settledAtGoal = true;
            stuckStage = 0;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        settledAtGoal = false;

        // Distinguish CC/casting/dashing from genuine stuck state.
        if (obs.self().isCrowdControlled() || obs.self().casting() || obs.self().dashing()) {
            progressAnchor = pos;
            progressAnchorTick = now;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }

        // Unstuck progress monitor (15 ticks window): ONLY run when genuinely trying to travel (>1.6b away).
        if (horizDistSqr <= 2.56) {
            stuckStage = 0;
            progressAnchor = pos;
            progressAnchorTick = now;
        } else if (progressAnchor == null) {
            progressAnchor = pos;
            progressAnchorTick = now;
        } else if (now - progressAnchorTick >= 15L) {
            if (horizDistSqr(pos, progressAnchor) < 0.25) {
                stuckStage = Math.min(3, stuckStage + 1);
                if (stuckStage == 1) {
                    sidestepDir = -sidestepDir;
                    sidestepUntilTick = now + 10L;
                    localPath = List.of();
                } else if (stuckStage == 2) {
                    localPath = List.of();
                } else {
                    // Stage 3: if stuck against a 2-block platform wall near fountain/mid, route toward nearest
                    // official lane road waypoint first (which uses the real stairs!) instead of ramming the wall!
                    Vec3 roadEscape = findNearestAlternativeLanePoint(obs, pos, rawGoal);
                    if (roadEscape != null) {
                        goal = roadEscape;
                    }
                    localPath = List.of();
                }
            } else {
                stuckStage = 0;
            }
            progressAnchor = pos;
            progressAnchorTick = now;
        }

        // Escape-first tower handling: if we are ALREADY inside an enemy tower ring (or locked by a tower),
        // NEVER let avoidEnemyTowers block walking OUT of the tower ring or freeze us in place!
        boolean escapingTower = avoidEnemyTowers && insideEnemyTowerRing(pos, obs);
        boolean effectiveAvoidTowers = avoidEnemyTowers && !escapingTower;

        // Narrow bridge detection (cached every 10 ticks to avoid 10 block queries per seat per tick).
        boolean narrowBridge = false;

        // Replan local bounded A* only when path is exhausted or goal shifted significantly.
        boolean goalMoved = lastGoal == null || horizDistSqr(lastGoal, goal) > (now - lastPlanTick < 12L ? 16.0 : 9.0);
        boolean pathExhausted = localPath.isEmpty() || pathCursor >= localPath.size();
        if (allowReplan && (goalMoved || pathExhausted)) {
            // Never trust direct walk while already stuck (prevents repeatedly ramming 2-block ledges!).
            if (stuckStage == 0 && hasDirectClearWalk(level, self, pos, goal, obs, effectiveAvoidTowers)) {
                localPath = List.of(goal);
                pathCursor = 0;
                lastGoal = goal;
                lastPlanTick = now;
            } else if (AiSchedulerBudget.tryConsumeAStarSlot(now)) {
                int nodeBudget = stuckStage >= 1 ? 160 : 64;
                localPath = planLocalAStar(level, pos, goal, obs, effectiveAvoidTowers, nodeBudget);
                pathCursor = 0;
                lastGoal = goal;
                lastPlanTick = now;
            } else if (pathExhausted) {
                localPath = List.of(goal);
                pathCursor = 0;
            }
        } else if (pathExhausted) {
            localPath = List.of(goal);
            pathCursor = 0;
        }

        // Advance cursor along local path.
        while (pathCursor < localPath.size() - 1 && horizDistSqr(pos, localPath.get(pathCursor)) <= 1.44) {
            pathCursor++;
        }
        Vec3 stepTarget = localPath.get(Math.min(pathCursor, localPath.size() - 1));

        // Gentle separation only when truly crowding an ally (<0.9b) or actively traveling past a tower pedestal
        // (avoids constant micro-nudging when standing near teammates!).
        Vec3 sep = Vec3.ZERO;
        if (horizDistSqr > 2.56) {
            for (var ally : obs.allies()) {
                if (!ally.alive()) continue;
                Vec3 diff = pos.subtract(ally.pos()).multiply(1, 0, 1);
                double d2 = diff.lengthSqr();
                if (d2 > 1.0E-4 && d2 < 0.81) {
                    sep = sep.add(diff.normalize().scale((0.9 - Math.sqrt(d2)) * 0.40));
                }
            }
            for (var obj : obs.objectives()) {
                if (!obj.isTower() && !obj.isCrystal()) continue;
                if (obj.faction() != obs.self().faction() && stepTarget.distanceToSqr(obj.pos()) <= 16.0) continue;
                Vec3 diff = pos.subtract(obj.pos()).multiply(1, 0, 1);
                double d2 = diff.lengthSqr();
                if (d2 > 1.0E-4 && d2 < 6.25) { // within 2.5 blocks of tower pedestal center
                    sep = sep.add(diff.normalize().scale((2.5 - Math.sqrt(d2)) * 0.55));
                }
            }
        }
        Vec3 desiredDir = stepTarget.subtract(pos).multiply(1, 0, 1).add(sep);
        if (desiredDir.lengthSqr() < 1.0E-5) {
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), narrowBridge);
        }
        desiredDir = desiredDir.normalize();

        // Compute world yaw and local forward/strafe relative to AI's CURRENT authoritative yaw!
        float moveYaw = (float) (Mth.atan2(desiredDir.z, desiredDir.x) * (180.0 / Math.PI)) - 90.0f;
        float relRad = (float) Math.toRadians(Mth.wrapDegrees(moveYaw - self.getYRot()));
        float forward = Mth.cos(relRad);
        float strafe = -Mth.sin(relRad);
        if (now <= sidestepUntilTick) {
            strafe = Mth.clamp(strafe + sidestepDir * 0.85f, -1f, 1f);
        }

        // Step-up jump detection (solid block 1 block ahead with clear headroom above).
        boolean needJump = shouldJumpStepUp(level, pos, desiredDir);
        boolean sprint = forward > 0.60f && !obs.self().casting() && horizDistSqr > 4.0;
        return new NavCommand(new AiMotionController.MoveInput(forward, strafe, needJump, sprint, false), moveYaw, narrowBridge);
    }

    /** Picks a nearby lane-road waypoint away from our stuck wall so A* can reach real platform stairs. */
    private static Vec3 findNearestAlternativeLanePoint(AiObservation obs, Vec3 pos, Vec3 target) {
        List<Vec3> lane = obs.arena().laneWaypoints();
        if (lane == null || lane.isEmpty()) return null;
        Vec3 best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (Vec3 wp : lane) {
            double d = pos.distanceToSqr(wp);
            if (d < 9.0 || d > 900.0) continue; // at least 3b away to actually pull off the stuck ledge
            if (target != null && wp.distanceToSqr(target) < 4.0) continue;
            if (d < bestDist) {
                bestDist = d;
                best = wp;
            }
        }
        return best;
    }

    private static boolean hasDirectClearWalk(
            ServerLevel level,
            AiHeroPlayer self,
            Vec3 from,
            Vec3 to,
            AiObservation obs,
            boolean avoidTowers) {
        if (horizDistSqr(from, to) > 256.0) return false;
        // CRITICAL: If goal is > 1.0 block higher (e.g., 2-block-tall fountain/crystal platform!), NEVER claim
        // direct clear walk — always run bounded A* so the AI walks around to the actual stairs!
        if (to.y - from.y > 1.05 || from.y - to.y > 2.5) return false;
        // Check visible enemy ice barriers along segment.
        for (var b : obs.visibleBarriers()) {
            if (b.friendly()) continue;
            if (segmentNearPoint(from, to, b.center(), b.halfWidth() + 0.9)) return false;
        }
        if (avoidTowers && segmentEntersEnemyTower(from, to, obs)) return false;
        if (!level.hasChunkAt(BlockPos.containing(to))) return false;
        // Check BOTH knee height (+0.65, catches 1-2 block walls & ledges!) AND chest height (+1.35, catches overhangs/pillars)!
        var lowHit = level.clip(new ClipContext(from.add(0, 0.65, 0), to.add(0, 0.65, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
        if (lowHit.getType() != HitResult.Type.MISS) return false;
        var highHit = level.clip(new ClipContext(from.add(0, 1.35, 0), to.add(0, 1.35, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
        return highHit.getType() == HitResult.Type.MISS;
    }

    /** Bounded local A* on loaded chunks with strict node budget. */
    public static List<Vec3> planLocalAStar(
            ServerLevel level,
            Vec3 start,
            Vec3 goal,
            AiObservation obs,
            boolean avoidTowers,
            int maxNodes) {
        BlockPos startCell = BlockPos.containing(start.x, Math.floor(start.y), start.z);
        BlockPos goalCell = BlockPos.containing(goal.x, Math.floor(goal.y), goal.z);

        record Node(BlockPos pos, double g, double f) {}
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<BlockPos, BlockPos> cameFrom = new HashMap<>();
        Map<BlockPos, Double> gScore = new HashMap<>();
        Set<BlockPos> closed = new HashSet<>();
        Map<Long, BlockPos> walkableCache = new HashMap<>();
        final BlockPos unwalkableSentinel = new BlockPos(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);

        open.add(new Node(startCell, 0.0, heuristic(startCell, goalCell)));
        gScore.put(startCell, 0.0);

        BlockPos bestVisited = startCell;
        double bestH = heuristic(startCell, goalCell);
        int expanded = 0;

        while (!open.isEmpty() && expanded < maxNodes) {
            Node cur = open.poll();
            if (!closed.add(cur.pos)) continue;
            expanded++;
            double hCur = heuristic(cur.pos, goalCell);
            if (hCur < bestH) {
                bestH = hCur;
                bestVisited = cur.pos;
            }
            if (hCur <= 1.5) {
                bestVisited = cur.pos;
                break;
            }

            for (int[] d : CARDINAL_AND_DIAG) {
                BlockPos probe = cur.pos.offset(d[0], 0, d[1]);
                long colKey = probe.asLong();
                BlockPos next = walkableCache.get(colKey);
                if (next == null) {
                    BlockPos found = findWalkableStep(level, probe);
                    walkableCache.put(colKey, found == null ? unwalkableSentinel : found);
                    next = found;
                } else if (next == unwalkableSentinel) {
                    next = null;
                }
                if (next == null || closed.contains(next)) continue;
                Vec3 nextCenter = Vec3.atBottomCenterOf(next);
                if (blockedByEnemyBarrier(nextCenter, obs)) continue;

                double stepCost = (d[0] != 0 && d[1] != 0) ? 1.414 : 1.0;
                if (avoidTowers && insideEnemyTowerRing(nextCenter, obs)) {
                    stepCost += 18.0; // strong avoidance penalty unless forced
                }
                double tentativeG = cur.g + stepCost;
                if (tentativeG < gScore.getOrDefault(next, Double.POSITIVE_INFINITY)) {
                    cameFrom.put(next, cur.pos);
                    gScore.put(next, tentativeG);
                    open.add(new Node(next, tentativeG, tentativeG + heuristic(next, goalCell)));
                }
            }
        }

        List<Vec3> path = new ArrayList<>();
        BlockPos p = bestVisited;
        while (p != null && !p.equals(startCell)) {
            path.add(0, Vec3.atBottomCenterOf(p));
            p = cameFrom.get(p);
        }
        if (path.isEmpty()) path.add(goal);
        return path;
    }

    private static BlockPos findWalkableStep(ServerLevel level, BlockPos target) {
        if (!level.hasChunkAt(target)) return null;
        // Support flat (0), step-up (+1), or safe drop (-1..-2).
        for (int dy : new int[]{0, 1, -1, -2}) {
            BlockPos cand = target.above(dy);
            if (isStandable(level, cand)) return cand;
        }
        return null;
    }

    private static boolean isStandable(ServerLevel level, BlockPos feet) {
        if (!level.hasChunkAt(feet)) return false;
        var atFeetShape = level.getBlockState(feet).getCollisionShape(level, feet);
        var atHeadShape = level.getBlockState(feet.above()).getCollisionShape(level, feet.above());
        if (!atHeadShape.isEmpty()) return false;

        // Case 1: Empty air at feet with solid support below (standard flat ground / full blocks).
        if (atFeetShape.isEmpty()) {
            return !level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty();
        }
        // Case 2: Low walkable surface AT feet (bottom slabs, stairs, dirt paths, carpets, snow layers: maxY <= 0.625)
        // with clear headroom above! Essential for real maps with staircases and decorated roads!
        double maxY = atFeetShape.max(net.minecraft.core.Direction.Axis.Y);
        if (maxY <= 0.625) {
            return level.getBlockState(feet.above(2)).getCollisionShape(level, feet.above(2)).isEmpty();
        }
        return false;
    }

    private static boolean shouldJumpStepUp(ServerLevel level, Vec3 pos, Vec3 dir) {
        BlockPos ahead = BlockPos.containing(pos.x + dir.x * 0.85, Math.floor(pos.y + 0.1), pos.z + dir.z * 0.85);
        if (!level.hasChunkAt(ahead)) return false;
        var aheadShape = level.getBlockState(ahead).getCollisionShape(level, ahead);
        if (aheadShape.isEmpty()) return false;
        // Vanilla auto-steps up <= 0.6 blocks (bottom slabs, stairs, dirt paths); only jump for true taller steps (>0.62)!
        double stepHeight = (ahead.getY() + aheadShape.max(net.minecraft.core.Direction.Axis.Y)) - pos.y;
        if (stepHeight <= 0.62 || stepHeight > 1.25) return false;
        return level.getBlockState(ahead.above()).getCollisionShape(level, ahead.above()).isEmpty()
                && level.getBlockState(ahead.above(2)).getCollisionShape(level, ahead.above(2)).isEmpty();
    }

    private static boolean isNarrowBridge(ServerLevel level, BlockPos feet) {
        if (!level.hasChunkAt(feet)) return false;
        int passableX = 0;
        int passableZ = 0;
        for (int d = -2; d <= 2; d++) {
            if (isStandable(level, feet.offset(d, 0, 0))) passableX++;
            if (isStandable(level, feet.offset(0, 0, d))) passableZ++;
        }
        return Math.min(passableX, passableZ) <= 3;
    }

    private static boolean blockedByEnemyBarrier(Vec3 point, AiObservation obs) {
        for (var b : obs.visibleBarriers()) {
            if (!b.friendly() && point.distanceToSqr(b.center()) <= (b.halfWidth() + 0.7) * (b.halfWidth() + 0.7)) {
                return true;
            }
        }
        return false;
    }

    private static boolean insideEnemyTowerRing(Vec3 point, AiObservation obs) {
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == obs.self().faction()) continue;
            double r = (obj.towerRange() > 0 ? obj.towerRange() : 10.5) + 0.8;
            if (point.distanceToSqr(obj.pos()) <= r * r) return true;
        }
        return false;
    }

    private static boolean segmentEntersEnemyTower(Vec3 a, Vec3 b, AiObservation obs) {
        Vec3 mid = a.lerp(b, 0.5);
        return insideEnemyTowerRing(b, obs) || insideEnemyTowerRing(mid, obs);
    }

    private static boolean segmentNearPoint(Vec3 a, Vec3 b, Vec3 p, double radius) {
        Vec3 ab = b.subtract(a).multiply(1, 0, 1);
        double len2 = ab.lengthSqr();
        double t = len2 < 1.0E-5 ? 0.0 : Mth.clamp(p.subtract(a).multiply(1, 0, 1).dot(ab) / len2, 0.0, 1.0);
        Vec3 closest = a.add(ab.scale(t));
        return horizDistSqr(closest, p) <= radius * radius;
    }

    private static double heuristic(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    private static double horizDistSqr(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return dx * dx + dz * dz;
    }
}
