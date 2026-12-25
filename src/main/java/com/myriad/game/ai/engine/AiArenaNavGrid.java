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
 * Runtime terrain-derived wall-tight topological navigation grid for any active 3v3 arena
 * (Cherry Front Flat / Compact and synthetic arenas, zero hardcoded coordinates).
 *
 * <p>Pre-scans a 1-block walkable table once per match (strictly rejecting 1.5-block-tall walls,
 * fences, fence gates, fluids, barriers, and tree leaves), anchors each 2x2 coarse cell on its
 * most open 1-block tile, and verifies every coarse graph edge with an exact 1-block 4-connected
 * reachability test so routes NEVER try to climb over 1-block-thick railings or snag wall posts.
 */
public final class AiArenaNavGrid {
    public static final int CELL_STEP = 2;
    private static final int MAX_SPAN_X = 340;
    private static final int MAX_SPAN_Z = 280;
    private static final int MAX_MACRO_NODES = 3200;
    private static final short UNWALKABLE = Short.MIN_VALUE;
    /** Max climb in 1/16 blocks: 19/16 = 1.1875b (strictly below MC 1.252b jump apex; blocks 1.5b slab/lantern posts!). */
    private static final int MAX_STEP_UP_16 = 19;
    /** Max safe drop in 1/16 blocks: 40/16 = 2.5b. */
    private static final int MAX_STEP_DOWN_16 = 40;

    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final float[] STEP_COST = {2.0f, 2.0f, 2.0f, 2.0f, 2.828f, 2.828f, 2.828f, 2.828f};

    private static AiArenaNavGrid active;

    private final ResourceKey<Level> dimension;
    private final int minX;
    private final int minZ;
    private final int width;
    private final int height;
    private final int fineW;
    private final int fineH;
    private final int refY;
    private final short[] fineSurface16;
    private final short[] floorSurface16;
    private final byte[] anchorOff; // bit 1 = ox (0..1), bit 0 = oz (0..1)
    private final byte[] passMask;
    private final byte[] clearance;
    private final int[] gGen;
    private final int[] closedGen;
    private final float[] gScore;
    private final int[] cameFrom;
    private final int[] heapNodes;
    private final float[] heapF;
    private final int[] localBfsQueue = new int[64];
    private final int[] localBfsVis = new int[64];
    private int localBfsStamp = 0;
    private int searchGen = 1;
    private long builtAtTick;

    private AiArenaNavGrid(ResourceKey<Level> dimension, int minX, int minZ, int width, int height, int refY) {
        this.dimension = dimension;
        this.minX = minX;
        this.minZ = minZ;
        this.width = width;
        this.height = height;
        this.fineW = width * CELL_STEP;
        this.fineH = height * CELL_STEP;
        this.refY = refY;
        int n = width * height;
        this.fineSurface16 = new short[fineW * fineH];
        this.floorSurface16 = new short[n];
        this.anchorOff = new byte[n];
        this.passMask = new byte[n];
        this.clearance = new byte[n];
        this.gGen = new int[n];
        this.closedGen = new int[n];
        this.gScore = new float[n];
        this.cameFrom = new int[n];
        this.heapNodes = new int[Math.max(256, n)];
        this.heapF = new float[Math.max(256, n)];
        Arrays.fill(this.fineSurface16, UNWALKABLE);
        Arrays.fill(this.floorSurface16, UNWALKABLE);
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
        int[] yOrder = {0, -1, 1, 2, -2, 3, -3, 4, -4, 5, -5, 6, 7, -6};

        // 1. Scan exact 1-block fractional walkable surface height table ONCE (1/16-block precision!).
        // Eliminates 1.5b slab-topped pillars, 1.44b lantern posts, wall-embedded corner posts, and 2x2 wall-skipping!
        for (int fz = 0; fz < fineH; fz++) {
            int wz = minZ + fz;
            for (int fx = 0; fx < fineW; fx++) {
                int wx = minX + fx;
                if (!level.hasChunkAt(cursor.set(wx, refY, wz))) continue;
                fineSurface16[fz * fineW + fx] = findStandableSurface16(level, cursor, wx, wz, refY, yOrder);
            }
        }

        // 2. Anchor each 2x2 coarse cell on its most open walkable 1-block corner!
        int ref16 = refY * 16;
        for (int cz = 0; cz < height; cz++) {
            for (int cx = 0; cx < width; cx++) {
                int idx = cz * width + cx;
                int bestScore = Integer.MIN_VALUE;
                short bestSurf = UNWALKABLE;
                int bestOff = 0;
                int bestClear = 0;

                for (int ox = 0; ox < CELL_STEP; ox++) {
                    for (int oz = 0; oz < CELL_STEP; oz++) {
                        int fx = cx * CELL_STEP + ox;
                        int fz = cz * CELL_STEP + oz;
                        short fs = fineSurface16[fz * fineW + fx];
                        if (fs == UNWALKABLE) continue;
                        int openNeighbors = 0;
                        for (int ddx = -1; ddx <= 1; ddx++) {
                            for (int ddz = -1; ddz <= 1; ddz++) {
                                if (ddx == 0 && ddz == 0) continue;
                                int nfx = fx + ddx;
                                int nfz = fz + ddz;
                                if (nfx < 0 || nfx >= fineW || nfz < 0 || nfz >= fineH) continue;
                                short nfs = fineSurface16[nfz * fineW + nfx];
                                if (nfs != UNWALKABLE && nfs - fs <= MAX_STEP_UP_16 && fs - nfs <= MAX_STEP_DOWN_16) {
                                    openNeighbors++;
                                }
                            }
                        }
                        int score = openNeighbors * 16 - Math.abs(fs - ref16) / 16;
                        if (score > bestScore) {
                            bestScore = score;
                            bestSurf = fs;
                            bestOff = (ox << 1) | oz;
                            bestClear = openNeighbors;
                        }
                    }
                }
                floorSurface16[idx] = bestSurf;
                anchorOff[idx] = (byte) bestOff;
                clearance[idx] = (byte) bestClear;
            }
        }

        // 3. Verify EVERY coarse edge via exact 1-block 4-connected BFS with fractional height limits!
        for (int cz = 0; cz < height; cz++) {
            for (int cx = 0; cx < width; cx++) {
                int idx = cz * width + cx;
                if (floorSurface16[idx] == UNWALKABLE) continue;
                int ax = cx * CELL_STEP + ((anchorOff[idx] >> 1) & 1);
                int az = cz * CELL_STEP + (anchorOff[idx] & 1);
                int mask = 0;

                for (int dir = 0; dir < 8; dir++) {
                    int nx = cx + DX[dir];
                    int nz = cz + DZ[dir];
                    if (nx < 0 || nx >= width || nz < 0 || nz >= height) continue;
                    int nidx = nz * width + nx;
                    if (floorSurface16[nidx] == UNWALKABLE) continue;
                    if (dir >= 4) {
                        if (floorSurface16[cz * width + nx] == UNWALKABLE || floorSurface16[nz * width + cx] == UNWALKABLE) continue;
                    }
                    int bx = nx * CELL_STEP + ((anchorOff[nidx] >> 1) & 1);
                    int bz = nz * CELL_STEP + (anchorOff[nidx] & 1);
                    if (isFineConnected(ax, az, bx, bz)) {
                        mask |= (1 << dir);
                    }
                }
                passMask[idx] = (byte) mask;
            }
        }
    }

    /** Exact 1-block 4-connected reachability test between two fine tiles using fractional surface heights. */
    private boolean isFineConnected(int ax, int az, int bx, int bz) {
        if (ax < 0 || ax >= fineW || az < 0 || az >= fineH || bx < 0 || bx >= fineW || bz < 0 || bz >= fineH) {
            return false;
        }
        if (fineSurface16[az * fineW + ax] == UNWALKABLE || fineSurface16[bz * fineW + bx] == UNWALKABLE) {
            return false;
        }
        if (ax == bx && az == bz) return true;
        int loX = Math.max(0, Math.min(ax, bx) - 1);
        int hiX = Math.min(fineW - 1, Math.max(ax, bx) + 1);
        int loZ = Math.max(0, Math.min(az, bz) - 1);
        int hiZ = Math.min(fineH - 1, Math.max(az, bz) + 1);
        int boxW = hiX - loX + 1;
        int boxH = hiZ - loZ + 1;
        if (boxW * boxH > localBfsVis.length) return false;

        int stamp = ++localBfsStamp;
        if (stamp == Integer.MAX_VALUE - 1) {
            Arrays.fill(localBfsVis, 0);
            localBfsStamp = 1;
            stamp = 1;
        }
        int head = 0, tail = 0;
        int startLocal = (az - loZ) * boxW + (ax - loX);
        int goalLocal = (bz - loZ) * boxW + (bx - loX);
        localBfsVis[startLocal] = stamp;
        localBfsQueue[tail++] = startLocal;

        while (head < tail) {
            int cur = localBfsQueue[head++];
            int lx = cur % boxW;
            int lz = cur / boxW;
            int gx = loX + lx;
            int gz = loZ + lz;
            short cs = fineSurface16[gz * fineW + gx];

            for (int d = 0; d < 4; d++) {
                int nlx = lx + DX[d];
                int nlz = lz + DZ[d];
                if (nlx < 0 || nlx >= boxW || nlz < 0 || nlz >= boxH) continue;
                int nLocal = nlz * boxW + nlx;
                if (localBfsVis[nLocal] == stamp) continue;
                short ns = fineSurface16[(loZ + nlz) * fineW + (loX + nlx)];
                if (ns == UNWALKABLE || ns - cs > MAX_STEP_UP_16 || cs - ns > MAX_STEP_DOWN_16) continue;
                if (nLocal == goalLocal) return true;
                localBfsVis[nLocal] = stamp;
                localBfsQueue[tail++] = nLocal;
            }
        }
        return false;
    }

    private static short findStandableSurface16(
            ServerLevel level, BlockPos.MutableBlockPos pos, int wx, int wz, int refY, int[] yOrder) {
        for (int by = refY; by <= refY + 4; by++) {
            if (level.getBlockState(pos.set(wx, by, wz)).is(Blocks.BARRIER)) return UNWALKABLE;
        }
        for (int dy : yOrder) {
            int y = refY + dy;
            short surf16 = standableSurface16(level, pos, wx, y, wz);
            if (surf16 != UNWALKABLE) return surf16;
        }
        return UNWALKABLE;
    }

    /**
     * Exact Minecraft player standability test returning surface Y in 1/16ths of a block (or UNWALKABLE):
     * - Strictly rejects 1.5b walls/fences/fence-gates, fluids, barriers, leaves, and narrow decorative
     *   fixtures (lanterns, chains, flower pots, candles) with horizontal span < 0.55.
     * - Rejects stepping on top of decorative pillars embedded inside a railing (>=2 cardinal walls at y-1).
     * - Preserves exact slab/stair surface height so +1.5b (full block + slab) cannot pass as +1.0!
     */
    static short standableSurface16(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int feetY, int z) {
        BlockState atFeet = level.getBlockState(pos.set(x, feetY, z));
        if (atFeet.is(Blocks.BARRIER) || !atFeet.getFluidState().isEmpty()
                || isTallBarrierBlock(atFeet) || atFeet.is(BlockTags.LEAVES)) {
            return UNWALKABLE;
        }
        BlockState atHead = level.getBlockState(pos.set(x, feetY + 1, z));
        if (!atHead.getCollisionShape(level, pos).isEmpty() || !atHead.getFluidState().isEmpty()) {
            return UNWALKABLE;
        }

        var feetShape = atFeet.getCollisionShape(level, pos.set(x, feetY, z));
        if (feetShape.isEmpty()) {
            BlockState below = level.getBlockState(pos.set(x, feetY - 1, z));
            if (below.is(Blocks.BARRIER) || !below.getFluidState().isEmpty()
                    || below.is(BlockTags.LEAVES) || isTallBarrierBlock(below)) {
                return UNWALKABLE;
            }
            var belowShape = below.getCollisionShape(level, pos);
            if (belowShape.isEmpty()) return UNWALKABLE;
            double belowMaxY = belowShape.max(Direction.Axis.Y);
            if (belowMaxY < 0.875 || belowMaxY > 1.01) return UNWALKABLE;
            double spanX = belowShape.max(Direction.Axis.X) - belowShape.min(Direction.Axis.X);
            double spanZ = belowShape.max(Direction.Axis.Z) - belowShape.min(Direction.Axis.Z);
            if (spanX < 0.55 || spanZ < 0.55) return UNWALKABLE;
            if (isWallEmbeddedPost(level, pos, x, feetY - 1, z)) return UNWALKABLE;
            return (short) (feetY * 16);
        }
        double maxY = feetShape.max(Direction.Axis.Y);
        if (maxY <= 0.625) {
            double spanX = feetShape.max(Direction.Axis.X) - feetShape.min(Direction.Axis.X);
            double spanZ = feetShape.max(Direction.Axis.Z) - feetShape.min(Direction.Axis.Z);
            if (spanX < 0.55 || spanZ < 0.55) return UNWALKABLE;
            BlockState head2 = level.getBlockState(pos.set(x, feetY + 2, z));
            if (!head2.getCollisionShape(level, pos).isEmpty()) return UNWALKABLE;
            if (isWallEmbeddedPost(level, pos, x, feetY - 1, z)) return UNWALKABLE;
            return (short) (feetY * 16 + Math.round(maxY * 16.0));
        }
        return UNWALKABLE;
    }

    /** True if block at (x, y, z) is a decorative post wedged between >= 2 cardinal walls/fences (e.g. L-corner post). */
    static boolean isWallEmbeddedPost(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z) {
        int wallNeighbors = 0;
        if (isTallBarrierBlock(level.getBlockState(pos.set(x + 1, y, z)))) wallNeighbors++;
        if (isTallBarrierBlock(level.getBlockState(pos.set(x - 1, y, z)))) wallNeighbors++;
        if (isTallBarrierBlock(level.getBlockState(pos.set(x, y, z + 1)))) wallNeighbors++;
        if (isTallBarrierBlock(level.getBlockState(pos.set(x, y, z - 1)))) wallNeighbors++;
        return wallNeighbors >= 2;
    }

    static boolean isTallBarrierBlock(BlockState state) {
        return state.is(BlockTags.WALLS) || state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES);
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
     * Plans a wall-tight macro walkable path across the entire 3v3 arena (railing openings, bridges,
     * chasms, jungle corridors, pedestal stairs) with optional enemy tower avoidance.
     */
    public List<Vec3> planMacroPath(
            Vec3 start,
            Vec3 goal,
            AiObservation obs,
            boolean avoidEnemyTowers) {
        if (start == null || goal == null) return List.of();
        // CRITICAL: Anchor start strictly on the SAME side of any 1-block railing/wall via fine BFS!
        int startIdx = findReachableWalkableCell(start, 3);
        if (startIdx < 0) startIdx = findNearestWalkableCell(start, 4);
        int goalIdx = findReachableWalkableCell(goal, 3);
        if (goalIdx < 0) goalIdx = findNearestWalkableCell(goal, 5);
        if (startIdx < 0 || goalIdx < 0) return List.of();
        if (startIdx == goalIdx) {
            return isPointFineConnected(start, goal) ? List.of(goal) : List.of(cellCenter(goalIdx));
        }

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
                // Keep AIs centered through railing openings & away from wall posts!
                int clr = clearance[next] & 0xFF;
                if (clr <= 5) cost += 1.6f;
                else if (clr <= 7) cost += 0.65f;
                if (tCount > 0) {
                    int off = anchorOff[next] & 0xFF;
                    double wx = minX + nx * CELL_STEP + ((off >> 1) & 1) + 0.5;
                    double wz = minZ + nz * CELL_STEP + (off & 1) + 0.5;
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

        if (bestIdx == startIdx) {
            return isPointFineConnected(start, goal) ? List.of(goal) : List.of(cellCenter(startIdx));
        }

        List<Integer> rawCells = new ArrayList<>();
        int p = bestIdx;
        int safety = 0;
        while (p >= 0 && p != startIdx && safety++ < MAX_MACRO_NODES) {
            rawCells.add(p);
            p = cameFrom[p];
        }
        if (rawCells.isEmpty()) return List.of(cellCenter(bestIdx));

        List<Vec3> waypoints = new ArrayList<>();
        int prevDirX = 0, prevDirZ = 0;
        int lastEmittedIdx = rawCells.size() - 1;
        for (int i = rawCells.size() - 1; i >= 0; i--) {
            int cell = rawCells.get(i);
            int nextCell = i > 0 ? rawCells.get(i - 1) : cell;
            int dx = (nextCell % width) - (cell % width);
            int dz = (nextCell / width) - (cell / width);
            boolean turn = i < rawCells.size() - 1 && (dx != prevDirX || dz != prevDirZ);
            boolean tightChoke = (clearance[cell] & 0xFF) <= 6;
            boolean farFromLast = (lastEmittedIdx - i) >= 3;
            boolean isEnd = (i == 0);
            if (turn || tightChoke || farFromLast || isEnd) {
                waypoints.add(cellCenter(cell));
                lastEmittedIdx = i;
            }
            prevDirX = dx;
            prevDirZ = dz;
        }
        if (bestIdx == goalIdx && isPointFineConnected(cellCenter(goalIdx), goal)) {
            waypoints.set(waypoints.size() - 1, new Vec3(goal.x, cellCenter(goalIdx).y, goal.z));
        }
        return waypoints;
    }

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

    public Vec3 findFlankWaypoint(Vec3 selfPos, Vec3 targetPos, int sideSign, AiObservation obs) {
        if (selfPos == null || targetPos == null) return null;
        Vec3 toTarget = targetPos.subtract(selfPos).multiply(1, 0, 1);
        double dist = toTarget.length();
        if (dist < 10.0) return null;
        Vec3 forward = toTarget.scale(1.0 / dist);
        Vec3 perp = new Vec3(-forward.z, 0, forward.x).scale(sideSign >= 0 ? 1.0 : -1.0);

        // Keep flanks tight alongside the lane (8..13b) instead of wandering 26b deep into jungle woods!
        double[] alongFracs = {0.55, 0.72, 0.42};
        double[] sideOffsets = {10.0, 13.0, 7.5};
        for (double frac : alongFracs) {
            for (double side : sideOffsets) {
                Vec3 probe = selfPos.add(forward.scale(dist * frac)).add(perp.scale(side));
                int cell = findNearestWalkableCell(probe, 3);
                if (cell < 0 || (clearance[cell] & 0xFF) < 6) continue;
                Vec3 pt = cellCenter(cell);
                if (obs != null && insideEnemyTower(pt, obs)) continue;
                return pt;
            }
        }
        return null;
    }

    public Vec3 snapToWalkable(Vec3 pos) {
        int cell = findReachableWalkableCell(pos, 3);
        if (cell < 0) cell = findNearestWalkableCell(pos, 5);
        return cell < 0 ? pos : cellCenter(cell);
    }

    /** True if {@code point}'s 1-block tile is walkable and 4-connected to {@code anchor} within a small patch. */
    public boolean isPointFineConnected(Vec3 anchor, Vec3 point) {
        if (anchor == null || point == null) return false;
        int ax = Mth.floor(anchor.x) - minX;
        int az = Mth.floor(anchor.z) - minZ;
        int bx = Mth.floor(point.x) - minX;
        int bz = Mth.floor(point.z) - minZ;
        if (Math.abs(ax - bx) > 4 || Math.abs(az - bz) > 4) return false;
        return isFineConnected(ax, az, bx, bz);
    }

    /** True if the exact 1-block tile at {@code point} is standable ground on the navgrid. */
    public boolean isFineTileWalkable(Vec3 point) {
        if (point == null) return false;
        int fx = Mth.floor(point.x) - minX;
        int fz = Mth.floor(point.z) - minZ;
        if (fx < 0 || fx >= fineW || fz < 0 || fz >= fineH) return false;
        return fineSurface16[fz * fineW + fx] != UNWALKABLE;
    }

    /** Finds the most open fine walkable tile within 2..3 blocks of {@code pos} reachable via 1-block BFS (pocket escape!). */
    public Vec3 findLocalOpenEscape(Vec3 pos) {
        if (pos == null) return null;
        int sx = Mth.floor(pos.x) - minX;
        int sz = Mth.floor(pos.z) - minZ;
        if (sx < 0 || sx >= fineW || sz < 0 || sz >= fineH) return null;
        // If standing slightly clipped against a post, find closest walkable fine tile first.
        if (fineSurface16[sz * fineW + sx] == UNWALKABLE) {
            int foundX = -1, foundZ = -1;
            for (int r = 1; r <= 2 && foundX < 0; r++) {
                for (int dx = -r; dx <= r && foundX < 0; dx++) {
                    for (int dz = -r; dz <= r; dz++) {
                        int nx = sx + dx, nz = sz + dz;
                        if (nx >= 0 && nx < fineW && nz >= 0 && nz < fineH
                                && fineSurface16[nz * fineW + nx] != UNWALKABLE) {
                            foundX = nx; foundZ = nz; break;
                        }
                    }
                }
            }
            if (foundX < 0) return null;
            sx = foundX; sz = foundZ;
        }
        int bestX = -1, bestZ = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                int dist2 = dx * dx + dz * dz;
                if (dist2 < 2 || dist2 > 10) continue;
                int nx = sx + dx, nz = sz + dz;
                if (nx < 0 || nx >= fineW || nz < 0 || nz >= fineH) continue;
                short ns = fineSurface16[nz * fineW + nx];
                if (ns == UNWALKABLE) continue;
                if (!isFineConnected(sx, sz, nx, nz)) continue;
                int open = 0;
                for (int ox = -1; ox <= 1; ox++) {
                    for (int oz = -1; oz <= 1; oz++) {
                        if (ox == 0 && oz == 0) continue;
                        int tx = nx + ox, tz = nz + oz;
                        if (tx >= 0 && tx < fineW && tz >= 0 && tz < fineH) {
                            short ts = fineSurface16[tz * fineW + tx];
                            if (ts != UNWALKABLE && Math.abs(ts - ns) <= MAX_STEP_UP_16) open++;
                        }
                    }
                }
                int score = open * 16 + dist2 * 2;
                if (score > bestScore) {
                    bestScore = score;
                    bestX = nx;
                    bestZ = nz;
                }
            }
        }
        if (bestX < 0) return null;
        return new Vec3(minX + bestX + 0.5, fineSurface16[bestZ * fineW + bestX] / 16.0, minZ + bestZ + 0.5);
    }

    /** Finds the closest coarse cell whose anchor is fine-BFS-connected to {@code pos} (never crosses a 1-block wall!). */
    private int findReachableWalkableCell(Vec3 pos, int maxRadiusCells) {
        int px = Mth.floor(pos.x) - minX;
        int pz = Mth.floor(pos.z) - minZ;
        if (px < 0 || px >= fineW || pz < 0 || pz >= fineH) return -1;
        if (fineSurface16[pz * fineW + px] == UNWALKABLE) return -1;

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
                    if (floorSurface16[idx] == UNWALKABLE || passMask[idx] == 0) continue;
                    int off = anchorOff[idx] & 0xFF;
                    int ax = cx * CELL_STEP + ((off >> 1) & 1);
                    int az = cz * CELL_STEP + (off & 1);
                    if (!isFineConnected(px, pz, ax, az)) continue;
                    Vec3 c = cellCenter(idx);
                    double d2 = (c.x - pos.x) * (c.x - pos.x) + (c.z - pos.z) * (c.z - pos.z);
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
                    if (floorSurface16[idx] == UNWALKABLE || passMask[idx] == 0) continue;
                    Vec3 c = cellCenter(idx);
                    double d2 = (c.x - pos.x) * (c.x - pos.x) + (c.z - pos.z) * (c.z - pos.z);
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
        int off = anchorOff[idx] & 0xFF;
        int ox = (off >> 1) & 1;
        int oz = off & 1;
        return new Vec3(minX + cx * CELL_STEP + ox + 0.5, floorSurface16[idx] / 16.0, minZ + cz * CELL_STEP + oz + 0.5);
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
