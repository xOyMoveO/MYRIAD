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
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Stratified real-map navigator for Cherry Front 3v3 (Flat & Compact) and synthetic arenas.
 *
 * <p>Combines:
 * <ol>
 *   <li>Dynamic runtime terrain topology ({@link AiArenaNavGrid}) to route cleanly over chasms
 *       (e.g. West/East bridges to Rift Crab), up/down elevated crystal & tower pedestals,
 *       and through wing jungle / flanking corridors without hardcoded coordinates.</li>
 *   <li>Bounded 1-block local A* refinement with enemy tower-ring avoidance and visible enemy
 *       ice-barrier detours.</li>
 *   <li>3-step unstuck ladder with navgrid re-snap so AIs never stall on ledges or walls.</li>
 * </ol>
 */
public final class AiNavigator {
    private static final int[][] CARDINAL_AND_DIAG = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private List<Vec3> macroPath = List.of();
    private int macroCursor = 0;
    private Vec3 lastMacroGoal;
    private long lastMacroPlanTick = -1_000_000L;

    private List<Vec3> localPath = List.of();
    private int pathCursor = 0;
    private Vec3 lastGoal;
    private long lastPlanTick = -1_000_000L;

    private Vec3 progressAnchor;
    private long progressAnchorTick = -1_000_000L;
    private int stuckStage = 0; // 0=ok, 1=sidestep+replan, 2=pocket_escape, 3=macro_snap
    private int sidestepDir = 1;
    private long sidestepUntilTick = -1L;
    private Vec3 pocketEscapeTarget;
    private long pocketEscapeUntilTick = -1L;
    private boolean settledAtGoal = false;

    public record NavCommand(AiMotionController.MoveInput move, float desiredYaw, boolean narrowBridgeChoke) {}

    public void reset() {
        macroPath = List.of();
        macroCursor = 0;
        lastMacroGoal = null;
        lastMacroPlanTick = -1_000_000L;
        localPath = List.of();
        pathCursor = 0;
        lastGoal = null;
        lastPlanTick = -1_000_000L;
        progressAnchor = null;
        progressAnchorTick = -1_000_000L;
        stuckStage = 0;
        sidestepUntilTick = -1L;
        pocketEscapeTarget = null;
        pocketEscapeUntilTick = -1L;
        settledAtGoal = false;
    }

    public int stuckStage() {
        return stuckStage;
    }

    /**
     * Resolves the next strategic waypoint along the active map's actual lane path toward {@code target}.
     * Retained as a clean helper & fallback when the runtime navgrid is unavailable.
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
     * Produces one legal tick of {@link AiMotionController.MoveInput} toward {@code rawGoal},
     * using real-map macro topology + bounded local A* refinement.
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
        double rawDistSqr = horizDistSqr(pos, rawGoal);
        if (rawDistSqr <= 0.81 || (settledAtGoal && rawDistSqr <= 2.25)) {
            settledAtGoal = true;
            stuckStage = 0;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        settledAtGoal = false;

        if (obs.self().isCrowdControlled() || obs.self().casting() || obs.self().dashing()) {
            progressAnchor = pos;
            progressAnchorTick = now;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }

        // Unstuck progress monitor (12 ticks window) when actively traveling (>1.6b away).
        if (rawDistSqr <= 2.56) {
            stuckStage = 0;
            pocketEscapeTarget = null;
            progressAnchor = pos;
            progressAnchorTick = now;
        } else if (progressAnchor == null) {
            progressAnchor = pos;
            progressAnchorTick = now;
        } else if (now - progressAnchorTick >= 12L) {
            if (horizDistSqr(pos, progressAnchor) < 0.35) {
                stuckStage = Math.min(3, stuckStage + 1);
                sidestepDir = -sidestepDir;
                localPath = List.of();
                macroPath = List.of();
                if (stuckStage == 1) {
                    sidestepUntilTick = now + 7L;
                } else {
                    // Physically unplug from L-corner / pillar pockets by stepping toward the most open nearby tile!
                    AiArenaNavGrid grid = AiArenaNavGrid.active();
                    Vec3 escape = grid != null ? grid.findLocalOpenEscape(pos) : null;
                    if (escape != null) {
                        pocketEscapeTarget = escape;
                        pocketEscapeUntilTick = now + 14L;
                    } else {
                        sidestepUntilTick = now + 10L;
                    }
                }
            } else {
                stuckStage = 0;
                pocketEscapeTarget = null;
            }
            progressAnchor = pos;
            progressAnchorTick = now;
        }

        // Active corner-pocket escape takes brief priority to back out of wall/pillar snags cleanly!
        if (pocketEscapeTarget != null && now <= pocketEscapeUntilTick) {
            if (horizDistSqr(pos, pocketEscapeTarget) <= 0.64) {
                pocketEscapeTarget = null;
                pocketEscapeUntilTick = -1L;
            } else {
                Vec3 escDir = pocketEscapeTarget.subtract(pos).multiply(1, 0, 1);
                if (escDir.lengthSqr() > 1.0E-5) {
                    escDir = escDir.normalize();
                    float yaw = (float) (Mth.atan2(escDir.z, escDir.x) * (180.0 / Math.PI)) - 90.0f;
                    float rel = (float) Math.toRadians(Mth.wrapDegrees(yaw - self.getYRot()));
                    boolean needJump = shouldJumpStepUp(level, pos, escDir);
                    return new NavCommand(
                            new AiMotionController.MoveInput(Mth.cos(rel), -Mth.sin(rel), needJump, false, false),
                            yaw, false);
                }
            }
        }

        boolean escapingTower = avoidEnemyTowers && insideEnemyTowerRing(pos, obs);
        boolean effectiveAvoidTowers = avoidEnemyTowers && !escapingTower;

        // 1. Macro real-map routing via AiArenaNavGrid (railing openings, bridges, chasms, jungle corridors!).
        Vec3 goal = resolveMacroStepGoal(level, self, pos, rawGoal, obs, effectiveAvoidTowers, allowReplan, now);
        double horizDistSqr = horizDistSqr(pos, goal);

        // 2. Local bounded 1-block A* refinement to handle exact stairs, barriers, and pillars.
        boolean goalMoved = lastGoal == null || horizDistSqr(lastGoal, goal) > (now - lastPlanTick < 10L ? 12.0 : 6.25);
        boolean pathExhausted = localPath.isEmpty() || pathCursor >= localPath.size();
        if (allowReplan && (goalMoved || pathExhausted)) {
            if (stuckStage == 0 && hasDirectClearWalk(level, self, pos, goal, obs, effectiveAvoidTowers)) {
                localPath = List.of(goal);
                pathCursor = 0;
                lastGoal = goal;
                lastPlanTick = now;
            } else if (stuckStage >= 1 || AiSchedulerBudget.tryConsumeAStarSlot(now)) {
                int nodeBudget = stuckStage >= 1 ? 160 : 80;
                localPath = planLocalAStar(level, pos, goal, obs, effectiveAvoidTowers, nodeBudget);
                pathCursor = 0;
                lastGoal = goal;
                lastPlanTick = now;
            } else if (pathExhausted && hasDirectClearWalk(level, self, pos, goal, obs, effectiveAvoidTowers)) {
                localPath = List.of(goal);
                pathCursor = 0;
            }
        } else if (pathExhausted && hasDirectClearWalk(level, self, pos, goal, obs, effectiveAvoidTowers)) {
            localPath = List.of(goal);
            pathCursor = 0;
        }
        if (localPath.isEmpty()) {
            // Goal is directly inside/behind an impassable obstacle within local range: stop ramming the wall!
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }

        while (pathCursor < localPath.size() - 1 && horizDistSqr(pos, localPath.get(pathCursor)) <= 1.69) {
            pathCursor++;
        }
        Vec3 stepTarget = localPath.get(Math.min(pathCursor, localPath.size() - 1));

        // Gentle separation only when crowding an ally (<0.85b) or brushing past a non-target pedestal.
        Vec3 sep = Vec3.ZERO;
        if (rawDistSqr > 2.56) {
            for (var ally : obs.allies()) {
                if (!ally.alive()) continue;
                Vec3 diff = pos.subtract(ally.pos()).multiply(1, 0, 1);
                double d2 = diff.lengthSqr();
                if (d2 > 1.0E-4 && d2 < 0.72) {
                    sep = sep.add(diff.normalize().scale((0.85 - Math.sqrt(d2)) * 0.35));
                }
            }
            for (var obj : obs.objectives()) {
                if (!obj.isTower() && !obj.isCrystal()) continue;
                if (obj.faction() != obs.self().faction() && rawGoal.distanceToSqr(obj.pos()) <= 25.0) continue;
                Vec3 diff = pos.subtract(obj.pos()).multiply(1, 0, 1);
                double d2 = diff.lengthSqr();
                if (d2 > 1.0E-4 && d2 < 6.25) {
                    sep = sep.add(diff.normalize().scale((2.5 - Math.sqrt(d2)) * 0.55));
                }
            }
        }
        Vec3 desiredDir = stepTarget.subtract(pos).multiply(1, 0, 1).add(sep);
        if (desiredDir.lengthSqr() < 1.0E-5) {
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        desiredDir = desiredDir.normalize();

        float moveYaw = (float) (Mth.atan2(desiredDir.z, desiredDir.x) * (180.0 / Math.PI)) - 90.0f;
        float relRad = (float) Math.toRadians(Mth.wrapDegrees(moveYaw - self.getYRot()));
        float forward = Mth.cos(relRad);
        float strafe = -Mth.sin(relRad);
        if (now <= sidestepUntilTick) {
            strafe = Mth.clamp(strafe + sidestepDir * 0.85f, -1f, 1f);
        }

        boolean needJump = shouldJumpStepUp(level, pos, desiredDir);
        boolean sprint = forward > 0.52f && !obs.self().casting() && horizDistSqr > 3.2;
        return new NavCommand(new AiMotionController.MoveInput(forward, strafe, needJump, sprint, false), moveYaw, false);
    }

    private Vec3 resolveMacroStepGoal(
            ServerLevel level,
            AiHeroPlayer self,
            Vec3 pos,
            Vec3 rawGoal,
            AiObservation obs,
            boolean avoidEnemyTowers,
            boolean allowReplan,
            long now) {
        double dist2 = horizDistSqr(pos, rawGoal);
        // Trigger macro navgrid whenever > 10b away, height differs, stuck, OR a wall/post blocks
        // direct walk even at 2.5..10b distance (e.g. lantern posts, corner planters, road railings!).
        boolean blockedShort = dist2 > 6.25 && dist2 <= 100.0
                && !hasDirectClearWalk(level, self, pos, rawGoal, obs, avoidEnemyTowers);
        boolean needsMacro = dist2 > 100.0 || blockedShort || Math.abs(rawGoal.y - pos.y) > 1.2 || stuckStage >= 1;
        if (!needsMacro) {
            macroPath = List.of();
            return rawGoal;
        }
        AiArenaNavGrid grid = allowReplan ? AiArenaNavGrid.ensureReady(level, obs, now) : AiArenaNavGrid.active();
        if (grid == null) {
            return nextStrategicWaypoint(obs, rawGoal);
        }

        boolean macroGoalMoved = lastMacroGoal == null || horizDistSqr(lastMacroGoal, rawGoal) > 64.0;
        boolean macroExpired = macroPath.isEmpty() || macroCursor >= macroPath.size()
                || (now - lastMacroPlanTick >= 40L && dist2 > 225.0);
        if (allowReplan && (macroGoalMoved || macroExpired || stuckStage >= 1)) {
            if (stuckStage >= 1 || AiSchedulerBudget.tryConsumeAStarSlot(now)) {
                Vec3 startPt = stuckStage >= 2 ? grid.snapToWalkable(pos) : pos;
                macroPath = grid.planMacroPath(startPt, rawGoal, obs, avoidEnemyTowers);
                macroCursor = 0;
                lastMacroGoal = rawGoal;
                lastMacroPlanTick = now;
            }
        }
        if (macroPath.isEmpty()) {
            return grid.snapToWalkable(rawGoal);
        }
        while (macroCursor < macroPath.size() - 1 && horizDistSqr(pos, macroPath.get(macroCursor)) <= 9.0) {
            macroCursor++;
        }
        return macroPath.get(Math.min(macroCursor, macroPath.size() - 1));
    }

    private static Vec3 findNearestAlternativeLanePoint(AiObservation obs, Vec3 pos, Vec3 target) {
        List<Vec3> lane = obs.arena().laneWaypoints();
        if (lane == null || lane.isEmpty()) return null;
        Vec3 best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (Vec3 wp : lane) {
            double d = pos.distanceToSqr(wp);
            if (d < 9.0 || d > 900.0) continue;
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
        if (to.y - from.y > 1.05 || from.y - to.y > 2.5) return false;
        for (var b : obs.visibleBarriers()) {
            if (b.friendly()) continue;
            if (segmentNearPoint(from, to, b.center(), b.halfWidth() + 0.9)) return false;
        }
        if (avoidTowers && segmentEntersEnemyTower(from, to, obs)) return false;
        if (!level.hasChunkAt(BlockPos.containing(to))) return false;
        // Sample exact fractional surface height every 0.75b along segment (never skips 1-block lantern/slab posts!).
        Vec3 horiz = to.subtract(from).multiply(1, 0, 1);
        double len = horiz.length();
        int steps = Math.max(2, (int) Math.ceil(len / 0.75));
        double prevSurfY = from.y;
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        for (int s = 1; s <= steps; s++) {
            double frac = (double) s / steps;
            Vec3 sample = from.lerp(to, frac);
            double nextSurfY = findStandableSurfaceY(level, mpos, Mth.floor(sample.x), Mth.floor(prevSurfY), Mth.floor(sample.z));
            if (Double.isNaN(nextSurfY) || nextSurfY - prevSurfY > 1.1875 || prevSurfY - nextSurfY > 2.5) {
                return false;
            }
            prevSurfY = nextSurfY;
        }

        // Check center AND left/right player-shoulder rays (+-0.35b) at both waist & head heights!
        Vec3 perp = len > 1.0E-4 ? new Vec3(-horiz.z / len, 0, horiz.x / len).scale(0.35) : Vec3.ZERO;
        var lowHit = level.clip(new ClipContext(from.add(0, 0.65, 0), to.add(0, 0.65, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
        if (lowHit.getType() != HitResult.Type.MISS) return false;
        if (perp.lengthSqr() > 1.0E-5) {
            var leftHit = level.clip(new ClipContext(from.add(perp.x, 0.65, perp.z), to.add(perp.x, 0.65, perp.z),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
            if (leftHit.getType() != HitResult.Type.MISS) return false;
            var rightHit = level.clip(new ClipContext(from.add(-perp.x, 0.65, -perp.z), to.add(-perp.x, 0.65, -perp.z),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
            if (rightHit.getType() != HitResult.Type.MISS) return false;
            var leftHigh = level.clip(new ClipContext(from.add(perp.x, 1.35, perp.z), to.add(perp.x, 1.35, perp.z),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
            if (leftHigh.getType() != HitResult.Type.MISS) return false;
            var rightHigh = level.clip(new ClipContext(from.add(-perp.x, 1.35, -perp.z), to.add(-perp.x, 1.35, -perp.z),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
            if (rightHigh.getType() != HitResult.Type.MISS) return false;
        }
        var highHit = level.clip(new ClipContext(from.add(0, 1.35, 0), to.add(0, 1.35, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
        return highHit.getType() == HitResult.Type.MISS;
    }

    /** Bounded local A* on loaded chunks with exact fractional step-height & anti-corner-clipping rules. */
    public static List<Vec3> planLocalAStar(
            ServerLevel level,
            Vec3 start,
            Vec3 goal,
            AiObservation obs,
            boolean avoidTowers,
            int maxNodes) {
        BlockPos startCell = BlockPos.containing(start.x, Math.floor(start.y), start.z);
        BlockPos goalCell = BlockPos.containing(goal.x, Math.floor(goal.y), goal.z);
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        record Node(BlockPos pos, double surfY, double g, double f) {}
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<BlockPos, BlockPos> cameFrom = new HashMap<>();
        Map<BlockPos, Double> gScore = new HashMap<>();
        Set<BlockPos> closed = new HashSet<>();

        double startSurfY = findStandableSurfaceY(level, mpos, startCell.getX(), startCell.getY(), startCell.getZ());
        if (Double.isNaN(startSurfY)) startSurfY = start.y;

        open.add(new Node(startCell, startSurfY, 0.0, heuristic(startCell, goalCell)));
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
                // Prevent diagonal corner-clipping across wall posts / 1.5b slabs / railings!
                if (d[0] != 0 && d[1] != 0) {
                    double syA = findStandableSurfaceY(level, mpos, cur.pos.getX() + d[0], cur.pos.getY(), cur.pos.getZ());
                    double syB = findStandableSurfaceY(level, mpos, cur.pos.getX(), cur.pos.getY(), cur.pos.getZ() + d[1]);
                    if (Double.isNaN(syA) || Double.isNaN(syB)
                            || syA - cur.surfY > 1.1875 || cur.surfY - syA > 1.5
                            || syB - cur.surfY > 1.1875 || cur.surfY - syB > 1.5) {
                        continue;
                    }
                }
                int nx = cur.pos.getX() + d[0];
                int nz = cur.pos.getZ() + d[1];
                double nextSurfY = findStandableSurfaceY(level, mpos, nx, Mth.floor(cur.surfY), nz);
                if (Double.isNaN(nextSurfY) || nextSurfY - cur.surfY > 1.1875 || cur.surfY - nextSurfY > 2.5) {
                    continue;
                }
                BlockPos next = new BlockPos(nx, Mth.floor(nextSurfY), nz);
                if (closed.contains(next)) continue;
                Vec3 nextCenter = new Vec3(nx + 0.5, nextSurfY, nz + 0.5);
                if (blockedByEnemyBarrier(nextCenter, obs)) continue;

                double stepCost = (d[0] != 0 && d[1] != 0) ? 1.414 : 1.0;
                if (avoidTowers && insideEnemyTowerRing(nextCenter, obs)) {
                    stepCost += 18.0;
                }
                double tentativeG = cur.g + stepCost;
                if (tentativeG < gScore.getOrDefault(next, Double.POSITIVE_INFINITY)) {
                    cameFrom.put(next, cur.pos);
                    gScore.put(next, tentativeG);
                    open.add(new Node(next, nextSurfY, tentativeG, tentativeG + heuristic(next, goalCell)));
                }
            }
        }

        List<Vec3> path = new ArrayList<>();
        BlockPos p = bestVisited;
        while (p != null && !p.equals(startCell)) {
            path.add(0, Vec3.atBottomCenterOf(p));
            p = cameFrom.get(p);
        }
        // CRITICAL: If local A* made zero progress (bestVisited == startCell), do NOT ram raw goal through a wall!
        return path;
    }

    private static double findStandableSurfaceY(ServerLevel level, BlockPos.MutableBlockPos mpos, int x, int baseY, int z) {
        if (!level.hasChunkAt(mpos.set(x, baseY, z))) return Double.NaN;
        for (int dy : new int[]{0, 1, -1, -2}) {
            short surf16 = AiArenaNavGrid.standableSurface16(level, mpos, x, baseY + dy, z);
            if (surf16 != Short.MIN_VALUE) {
                return surf16 / 16.0;
            }
        }
        return Double.NaN;
    }

    private static boolean shouldJumpStepUp(ServerLevel level, Vec3 pos, Vec3 dir) {
        BlockPos ahead = BlockPos.containing(pos.x + dir.x * 0.85, Math.floor(pos.y + 0.1), pos.z + dir.z * 0.85);
        if (!level.hasChunkAt(ahead)) return false;
        BlockState aheadState = level.getBlockState(ahead);
        if (AiArenaNavGrid.isTallBarrierBlock(aheadState)) return false;
        var aheadShape = aheadState.getCollisionShape(level, ahead);
        if (aheadShape.isEmpty()) return false;
        double stepHeight = (ahead.getY() + aheadShape.max(Direction.Axis.Y)) - pos.y;
        if (stepHeight <= 0.62 || stepHeight > 1.20) return false;
        // Never jump onto a 1.5b slab-topped or lantern-topped post!
        BlockPos aboveAhead = ahead.above();
        if (!level.getBlockState(aboveAhead).getCollisionShape(level, aboveAhead).isEmpty()) return false;
        return level.getBlockState(ahead.above(2)).getCollisionShape(level, ahead.above(2)).isEmpty();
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
