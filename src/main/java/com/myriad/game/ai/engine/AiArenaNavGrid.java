package com.myriad.game.ai.engine;

import com.myriad.game.Faction;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Runtime terrain-derived 2-block topological navigation grid for any active 3v3 arena
 * (including Cherry Front Flat / Compact with chasms, narrow bridges, elevated tower/crystal
 * pedestals, and side flanking jungle corridors — zero hardcoded coordinates).
 *
 * <p>Built lazily once per match from loaded chunks and queried via zero-allocation primitive A*
 * with enemy-tower avoidance, real-map bridge routing, string-pulling, and flank/retreat anchors.
 */
public final class AiArenaNavGrid {
    public static final int CELL_STEP = 2;
    private static final int MAX_SPAN_X = 340;
    private static final int MAX_SPAN_Z = 280;
    private static final int MAX_MACRO_NODES = 3200;
    private static final short UNWALKABLE = Short.MIN_VALUE;

    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final float[] STEP_COST = {2.0f, 2.0f, 2.0f, 2.0f, 2.828f, 2.828f, 2.828f, 2.828f};

    private static AiArenaNavGrid active;

    private final ResourceKey<Level> dimension;
    private final int minX;
    private final int minZ;
    private final int width;
    private final int height;
    private final int refY;
    private final short[] floorY;
    private final byte[] passMask;
    private final byte[] clearance;
    private final int[] gGen;
    private final int[] closedGen;
    private final float[] gScore;
    private final int[] cameFrom;
    private final int[] heapNodes;
    private final float[] heapF;
    private int searchGen = 1;
    private long builtAtTick;

    private AiArenaNavGrid(ResourceKey<Level> dimension, int minX, int minZ, int width, int height, int refY) {
        this.dimension = dimension;
        this.minX = minX;
        this.minZ = minZ;
        this.width = width;
        this.height = height;
        this.refY = refY;
        int n = width * height;
        this.floorY = new short[n];
        this.passMask = new byte[n];
        this.clearance = new byte[n];
        this.gGen = new int[n];
        this.closedGen = new int[n];
        this.gScore = new float[n];
        this.cameFrom = new int[n];
        this.heapNodes = new int[Math.max(256, n)];
        this.heapF = new float[Math.max(256, n)];
        Arrays.fill(this.floorY, UNWALKABLE);
    }

    public static void clear() {
        active = null;
    }

    public static AiArenaNavGrid active() {
        return active;
    }

    /** Returns the cached navgrid for this level/arena, building it once on first demand. */
    public static AiArenaNavGrid ensureReady(ServerLevel level, AiObservation obs, long now) {
        if (level == null || obs == null) return null;
        if (active != null && active.dimension.equals(level.dimension())
                && now - active.builtAtTick < 24_000L
                && active.contains(obs.arena().ownFountain())
                && active.contains(obs.arena().enemyFountain())) {
            return active;
        }
        AiArenaNavGrid grid = build(level, obs, now);
        active = grid;
        return grid;
    }

    private static AiArenaNavGrid build(ServerLevel level, AiObservation obs, long now) {
        double loX = Double.POSITIVE_INFINITY, hiX = Double.NEGATIVE_INFINITY;
        double loZ = Double.POSITIVE_INFINITY, hiZ = Double.NEGATIVE_INFINITY;
        double sumY = 0.0;
        int ySamples = 0;

        List<Vec3> anchors = new ArrayList<>();
        if (obs.arena().ownFountain() != null) anchors.add(obs.arena().ownFountain());
        if (obs.arena().enemyFountain() != null) anchors.add(obs.arena().enemyFountain());
        if (obs.arena().ownCrystal() != null) anchors.add(obs.arena().ownCrystal());
        if (obs.arena().enemyCrystal() != null) anchors.add(obs.arena().enemyCrystal());
        if (obs.arena().laneWaypoints() != null) anchors.addAll(obs.arena().laneWaypoints());
        for (var obj : obs.objectives()) {
            if (obj.isTower() || obj.isCrystal()) anchors.add(obj.pos());
        }
        for (var camp : obs.camps()) {
            anchors.add(camp.pos());
        }
        if (anchors.isEmpty()) anchors.add(obs.self().pos());

        for (Vec3 p : anchors) {
            if (p.x < loX) loX = p.x;
            if (p.x > hiX) hiX = p.x;
            if (p.z < loZ) loZ = p.z;
            if (p.z > hiZ) hiZ = p.z;
            sumY += p.y;
            ySamples++;
        }

        // Expand margin around known anchors to include flanking corridors, boss island, and wing camps.
        int minX = Mth.floor(loX - 24.0);
        int maxX = Mth.ceil(hiX + 24.0);
        int minZ = Mth.floor(loZ - 24.0);
        int maxZ = Mth.ceil(hiZ + 24.0);
        if (maxX - minX > MAX_SPAN_X) {
            int cx = (minX + maxX) / 2;
            minX = cx - MAX_SPAN_X / 2;
            maxX = cx + MAX_SPAN_X / 2;
        }
        if (maxZ - minZ > MAX_SPAN_Z) {
            int cz = (minZ + maxZ) / 2;
            minZ = cz - MAX_SPAN_Z / 2;
            maxZ = cz + MAX_SPAN_Z / 2;
        }
        int width = Math.max(4, ((maxX - minX) / CELL_STEP) + 2);
        int height = Math.max(4, ((maxZ - minZ) / CELL_STEP) + 2);
        int refY = ySamples == 0 ? Mth.floor(obs.self().pos().y) : (int) Math.round(sumY / ySamples);

        AiArenaNavGrid grid = new AiArenaNavGrid(level.dimension(), minX, minZ, width, height, refY);
        grid.scanTerrain(level);
        grid.builtAtTick = now;
        return grid;
    }

    private void scanTerrain(ServerLevel level) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        // Search offsets ordered closest to refY first so tree canopies above ground are ignored!
        int[] yOrder = {0, -1, 1, 2, -2, 3, -3, 4, -4, 5, -5, 6, 7, -6};

        for (int cz = 0; cz < height; cz++) {
            int wz = minZ + cz * CELL_STEP;
            for (int cx = 0; cx < width; cx++) {
                int wx = minX + cx * CELL_STEP;
                int idx = cz * width + cx;
                if (!level.hasChunkAt(cursor.set(wx, refY, wz))) continue;

                // Sample 2x2 cell corners and pick the standable floor closest to refY.
                short bestY = UNWALKABLE;
                int bestDelta = Integer.MAX_VALUE;
                for (int ox = 0; ox < CELL_STEP; ox++) {
                    for (int oz = 0; oz < CELL_STEP; oz++) {
                        short fy = findStandableY(level, cursor, wx + ox, wz + oz, refY, yOrder);
                        if (fy != UNWALKABLE) {
                            int delta = Math.abs(fy - refY);
                            if (delta < bestDelta) {
                                bestDelta = delta;
                                bestY = fy;
                            }
                        }
                    }
                }
                floorY[idx] = bestY;
            }
        }

        // Precompute continuous 1-block-checked edge walkability bitmask & local clearance!
        for (int cz = 0; cz < height; cz++) {
            for (int cx = 0; cx < width; cx++) {
                int idx = cz * width + cx;
                short cy = floorY[idx];
                if (cy == UNWALKABLE) continue;
                int mask = 0;
                int clearCount = 0;
                int wx = minX + cx * CELL_STEP;
                int wz = minZ + cz * CELL_STEP;

                for (int dir = 0; dir < 8; dir++) {
                    int nx = cx + DX[dir];
                    int nz = cz + DZ[dir];
                    if (nx < 0 || nx >= width || nz < 0 || nz >= height) continue;
                    short ny = floorY[nz * width + nx];
                    if (ny == UNWALKABLE) continue;
                    int dy = ny - cy;
                    // Across 2 blocks horizontally: max smooth climb is +2 (stairs/steps), max safe drop is -3.
                    if (dy > 2 || dy < -3) continue;

                    // Verify intermediate block between cells is actually traversable (prevents jumping 2-block walls!).
                    int midX = wx + DX[dir];
                    int midZ = wz + DZ[dir];
                    short midY = findStandableNear(level, cursor, midX, midZ, cy, ny);
                    if (midY == UNWALKABLE) continue;
                    if (midY - cy > 1 || ny - midY > 1) continue;
                    if (cy - midY > 2 || midY - ny > 2) continue;

                    // Diagonal moves also require both orthogonal neighbor cells to be standable (no corner-clipping!).
                    if (dir >= 4) {
                        short adj1 = floorY[cz * width + nx];
                        short adj2 = floorY[nz * width + cx];
                        if (adj1 == UNWALKABLE || adj2 == UNWALKABLE) continue;
                        if (Math.abs(adj1 - cy) > 2 || Math.abs(adj2 - cy) > 2) continue;
                    }
                    mask |= (1 << dir);
                    clearCount++;
                }
                passMask[idx] = (byte) mask;
                clearance[idx] = (byte) clearCount;
            }
        }
    }

    private static short findStandableY(
            ServerLevel level, BlockPos.MutableBlockPos pos, int wx, int wz, int refY, int[] yOrder) {
        // Reject columns blocked by map-boundary barrier blocks.
        for (int by = refY; by <= refY + 4; by++) {
            if (level.getBlockState(pos.set(wx, by, wz)).is(Blocks.BARRIER)) return UNWALKABLE;
        }
        for (int dy : yOrder) {
            int y = refY + dy;
            if (isStandableColumn(level, pos, wx, y, wz)) return (short) y;
        }
        return UNWALKABLE;
    }

    private static short findStandableNear(
            ServerLevel level, BlockPos.MutableBlockPos pos, int wx, int wz, int yA, int yB) {
        int lo = Math.min(yA, yB) - 1;
        int hi = Math.max(yA, yB) + 1;
        if (!level.hasChunkAt(pos.set(wx, lo, wz))) return UNWALKABLE;
        int target = (yA + yB) / 2;
        short best = UNWALKABLE;
        int bestD = Integer.MAX_VALUE;
        for (int y = lo; y <= hi; y++) {
            if (isStandableColumn(level, pos, wx, y, wz)) {
                int d = Math.abs(y - target);
                if (d < bestD) {
                    bestD = d;
                    best = (short) y;
                }
            }
        }
        return best;
    }

    private static boolean isStandableColumn(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int feetY, int z) {
        BlockState atFeet = level.getBlockState(pos.set(x, feetY, z));
        if (atFeet.is(Blocks.BARRIER) || !atFeet.getFluidState().isEmpty()) return false;
        BlockState atHead = level.getBlockState(pos.set(x, feetY + 1, z));
        if (!atHead.getCollisionShape(level, pos).isEmpty() || !atHead.getFluidState().isEmpty()) return false;

        var feetShape = atFeet.getCollisionShape(level, pos.set(x, feetY, z));
        if (feetShape.isEmpty()) {
            BlockState below = level.getBlockState(pos.set(x, feetY - 1, z));
            if (below.is(Blocks.BARRIER) || !below.getFluidState().isEmpty() || below.is(BlockTags.LEAVES)) {
                return false;
            }
            return !below.getCollisionShape(level, pos).isEmpty();
        }
        // Walkable bottom slabs, stairs, dirt paths, snow layers (maxY <= 0.625) with 2 blocks clear above!
        double maxY = feetShape.max(Direction.Axis.Y);
        if (maxY <= 0.625 && !atFeet.is(BlockTags.LEAVES)) {
            BlockState head2 = level.getBlockState(pos.set(x, feetY + 2, z));
            return head2.getCollisionShape(level, pos).isEmpty();
        }
        return false;
    }

    public boolean contains(Vec3 point) {
        if (point == null) return false;
        int cx = worldToCellX(point.x);
        int cz = worldToCellZ(point.z);
        return cx >= 0 && cx < width && cz >= 0 && cz < height;
    }

    public boolean isWalkableNear(Vec3 point) {
        return findNearestWalkableCell(point, 3) >= 0;
    }

    /**
     * Plans a macro walkable path across the entire 3v3 arena (bridges, chasms, jungle corridors,
     * pedestal stairs) with optional enemy tower avoidance and smooth waypoint decimation.
     */
    public List<Vec3> planMacroPath(
            Vec3 start,
            Vec3 goal,
            AiObservation obs,
            boolean avoidEnemyTowers) {
        if (start == null || goal == null) return List.of();
        int startIdx = findNearestWalkableCell(start, 4);
        int goalIdx = findNearestWalkableCell(goal, 5);
        if (startIdx < 0 || goalIdx < 0) return List.of(goal);
        if (startIdx == goalIdx) return List.of(goal);

        // Extract enemy tower positions & radii into primitive arrays for zero-allocation A* loop.
        double[] tX = null, tZ = null, tR2 = null;
        int tCount = 0;
        if (avoidEnemyTowers && obs != null) {
            Faction myFaction = obs.self().faction();
            for (var obj : obs.objectives()) {
                if (obj.isTower() && obj.faction() != myFaction) tCount++;
            }
            if (tCount > 0) {
                tX = new double[tCount];
                tZ = new double[tCount];
                tR2 = new double[tCount];
                int k = 0;
                for (var obj : obs.objectives()) {
                    if (obj.isTower() && obj.faction() != myFaction) {
                        double r = (obj.towerRange() > 0 ? obj.towerRange() : 10.5) + 1.2;
                        tX[k] = obj.pos().x;
                        tZ[k] = obj.pos().z;
                        tR2[k] = r * r;
                        k++;
                    }
                }
            }
        }

        int gen = ++searchGen;
        if (gen == Integer.MAX_VALUE - 1) {
            Arrays.fill(gGen, 0);
            Arrays.fill(closedGen, 0);
            searchGen = 1;
            gen = 1;
        }

        int gx = goalIdx % width;
        int gz = goalIdx / width;

        int heapSize = 0;
        gGen[startIdx] = gen;
        gScore[startIdx] = 0f;
        cameFrom[startIdx] = -1;
        float startH = octileDist(startIdx % width, startIdx / width, gx, gz);
        heapSize = heapPush(heapSize, startIdx, startH);

        int bestIdx = startIdx;
        float bestH = startH;
        int expanded = 0;

        while (heapSize > 0 && expanded < MAX_MACRO_NODES) {
            int cur = heapNodes[0];
            heapSize = heapPop(heapSize);
            if (closedGen[cur] == gen) continue;
            closedGen[cur] = gen;
            expanded++;

            int cx = cur % width;
            int cz = cur / width;
            float hCur = octileDist(cx, cz, gx, gz);
            if (hCur < bestH) {
                bestH = hCur;
                bestIdx = cur;
            }
            if (cur == goalIdx || hCur <= 1.2f) {
                bestIdx = cur;
                break;
            }

            int mask = passMask[cur] & 0xFF;
            float curG = gScore[cur];
            for (int dir = 0; dir < 8; dir++) {
                if ((mask & (1 << dir)) == 0) continue;
                int nx = cx + DX[dir];
                int nz = cz + DZ[dir];
                int next = nz * width + nx;
                if (closedGen[next] == gen) continue;

                float cost = STEP_COST[dir];
                // Slight preference for open road cells over tight wall-hugging cells.
                if (clearance[next] <= 3) cost += 0.45f;
                if (tCount > 0) {
                    double wx = minX + nx * CELL_STEP + 0.5;
                    double wz = minZ + nz * CELL_STEP + 0.5;
                    for (int t = 0; t < tCount; t++) {
                        double dx = wx - tX[t];
                        double dz = wz - tZ[t];
                        if (dx * dx + dz * dz <= tR2[t]) {
                            cost += 36.0f;
                            break;
                        }
                    }
                }
                float candG = curG + cost;
                if (gGen[next] != gen || candG < gScore[next]) {
                    gGen[next] = gen;
                    gScore[next] = candG;
                    cameFrom[next] = cur;
                    float f = candG + octileDist(nx, nz, gx, gz) * 1.25f;
                    if (heapSize < heapNodes.length) {
                        heapSize = heapPush(heapSize, next, f);
                    }
                }
            }
        }

        if (bestIdx == startIdx) return List.of(goal);

        // Reconstruct cell list and downsample into smooth strategic waypoints (~6-8b spacing or corners).
        List<Integer> rawCells = new ArrayList<>();
        int p = bestIdx;
        int safety = 0;
        while (p >= 0 && p != startIdx && safety++ < MAX_MACRO_NODES) {
            rawCells.add(p);
            p = cameFrom[p];
        }
        if (rawCells.isEmpty()) return List.of(goal);

        List<Vec3> waypoints = new ArrayList<>();
        int prevDirX = 0, prevDirZ = 0;
        int lastEmittedIdx = rawCells.size() - 1;
        for (int i = rawCells.size() - 1; i >= 0; i--) {
            int cell = rawCells.get(i);
            int nextCell = i > 0 ? rawCells.get(i - 1) : cell;
            int dx = (nextCell % width) - (cell % width);
            int dz = (nextCell / width) - (cell / width);
            boolean turn = i < rawCells.size() - 1 && (dx != prevDirX || dz != prevDirZ);
            boolean farFromLast = (lastEmittedIdx - i) >= 3;
            boolean isEnd = (i == 0);
            if (turn || farFromLast || isEnd) {
                waypoints.add(cellCenter(cell));
                lastEmittedIdx = i;
            }
            prevDirX = dx;
            prevDirZ = dz;
        }
        // Append exact goal point if close to the reached cell.
        if (bestIdx == goalIdx) {
            waypoints.set(waypoints.size() - 1, new Vec3(goal.x, cellCenter(goalIdx).y, goal.z));
        }
        return waypoints;
    }

    /**
     * Estimates actual walkable travel distance (in blocks) between two points using the real-map
     * navgrid, returning a large penalty if unreachable. Cached-friendly & fast.
     */
    public double estimateWalkDistance(Vec3 from, Vec3 to, AiObservation obs) {
        if (from == null || to == null) return 9999.0;
        List<Vec3> path = planMacroPath(from, to, obs, false);
        if (path.isEmpty()) return from.distanceTo(to) * 2.5;
        double sum = from.distanceTo(path.getFirst());
        for (int i = 1; i < path.size(); i++) {
            sum += path.get(i - 1).distanceTo(path.get(i));
        }
        return sum;
    }

    /**
     * Finds a real-map flanking waypoint perpendicular to the main axis toward {@code target},
     * using walkable side corridors and strictly avoiding enemy tower rings.
     */
    public Vec3 findFlankWaypoint(Vec3 selfPos, Vec3 targetPos, int sideSign, AiObservation obs) {
        if (selfPos == null || targetPos == null) return null;
        Vec3 toTarget = targetPos.subtract(selfPos).multiply(1, 0, 1);
        double dist = toTarget.length();
        if (dist < 10.0) return null;
        Vec3 forward = toTarget.scale(1.0 / dist);
        Vec3 perp = new Vec3(-forward.z, 0, forward.x).scale(sideSign >= 0 ? 1.0 : -1.0);

        // Probe side corridor candidates halfway-to-three-quarters toward target.
        double[] alongFracs = {0.55, 0.72, 0.40};
        double[] sideOffsets = {20.0, 26.0, 14.0};
        for (double frac : alongFracs) {
            for (double side : sideOffsets) {
                Vec3 probe = selfPos.add(forward.scale(dist * frac)).add(perp.scale(side));
                int cell = findNearestWalkableCell(probe, 4);
                if (cell < 0 || clearance[cell] < 3) continue;
                Vec3 pt = cellCenter(cell);
                if (obs != null && insideEnemyTower(pt, obs)) continue;
                return pt;
            }
        }
        return null;
    }

    /** Finds the nearest walkable open cell to {@code pos} within {@code radiusCells}. */
    public Vec3 snapToWalkable(Vec3 pos) {
        int cell = findNearestWalkableCell(pos, 5);
        return cell < 0 ? pos : cellCenter(cell);
    }

    private int findNearestWalkableCell(Vec3 pos, int maxRadiusCells) {
        int baseX = worldToCellX(pos.x);
        int baseZ = worldToCellZ(pos.z);
        int best = -1;
        double bestDist2 = Double.POSITIVE_INFINITY;
        for (int r = 0; r <= maxRadiusCells; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int cx = baseX + dx;
                    int cz = baseZ + dz;
                    if (cx < 0 || cx >= width || cz < 0 || cz >= height) continue;
                    int idx = cz * width + cx;
                    if (floorY[idx] == UNWALKABLE || passMask[idx] == 0) continue;
                    double wx = minX + cx * CELL_STEP + 0.5;
                    double wz = minZ + cz * CELL_STEP + 0.5;
                    double d2 = (wx - pos.x) * (wx - pos.x) + (wz - pos.z) * (wz - pos.z);
                    if (d2 < bestDist2) {
                        bestDist2 = d2;
                        best = idx;
                    }
                }
            }
            if (best >= 0) return best;
        }
        return -1;
    }

    private Vec3 cellCenter(int idx) {
        int cx = idx % width;
        int cz = idx / width;
        return new Vec3(minX + cx * CELL_STEP + 0.5, floorY[idx], minZ + cz * CELL_STEP + 0.5);
    }

    private int worldToCellX(double wx) {
        return Mth.floor((wx - minX) / CELL_STEP);
    }

    private int worldToCellZ(double wz) {
        return Mth.floor((wz - minZ) / CELL_STEP);
    }

    private static boolean insideEnemyTower(Vec3 pt, AiObservation obs) {
        Faction myFaction = obs.self().faction();
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == myFaction) continue;
            double r = (obj.towerRange() > 0 ? obj.towerRange() : 10.5) + 1.5;
            if (pt.distanceToSqr(obj.pos()) <= r * r) return true;
        }
        return false;
    }

    private static float octileDist(int x1, int z1, int x2, int z2) {
        int dx = Math.abs(x1 - x2);
        int dz = Math.abs(z1 - z2);
        return CELL_STEP * (Math.max(dx, dz) + 0.4142f * Math.min(dx, dz));
    }

    private int heapPush(int size, int node, float f) {
        int i = size++;
        while (i > 0) {
            int parent = (i - 1) >>> 1;
            if (heapF[parent] <= f) break;
            heapNodes[i] = heapNodes[parent];
            heapF[i] = heapF[parent];
            i = parent;
        }
        heapNodes[i] = node;
        heapF[i] = f;
        return size;
    }

    private int heapPop(int size) {
        int last = --size;
        if (last <= 0) return 0;
        int node = heapNodes[last];
        float f = heapF[last];
        int i = 0;
        int half = size >>> 1;
        while (i < half) {
            int child = (i << 1) + 1;
            int right = child + 1;
            if (right < size && heapF[right] < heapF[child]) child = right;
            if (f <= heapF[child]) break;
            heapNodes[i] = heapNodes[child];
            heapF[i] = heapF[child];
            i = child;
        }
        heapNodes[i] = node;
        heapF[i] = f;
        return size;
    }
}
