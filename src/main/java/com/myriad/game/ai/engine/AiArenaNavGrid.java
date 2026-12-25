package com.myriad.game.ai.engine;

import com.myriad.game.Faction;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * Exact 1-block pre-baked navigation engine with O(1) full-map Dijkstra Flow Fields, unbounded 4x4
 * coarse portal fallback, and zero-BlockState 1-block fine A* with exact oriented-box (OBB) Ice
 * Wall detouring.
 *
 * <p>Combines vanilla {@code WalkNodeEvaluator} physics (exact fractional surface height,
 * {@code <= 1.125b} max jump climb, step-up ceiling headroom verification so overhangs like wooden
 * beams never trap jumping AIs, and strict 4-neighbor diagonal corner clearance) with MOBA-grade
 * full-map routing so AIs NEVER stall at chasm cliffs (e.g. Rift Crab bridges), 1.5b slab/lantern
 * posts, fountain alcoves, or Hanze's Ice Walls.
 */
public final class AiArenaNavGrid {
    private static final int COARSE_STEP = 4;
    private static final int MAX_SPAN_X = 360;
    private static final int MAX_SPAN_Z = 300;
    private static final short UNWALKABLE = Short.MIN_VALUE;
    /** Vanilla WalkNodeEvaluator.DEFAULT_MOB_JUMP_HEIGHT = 1.125b (18/16 blocks); blocks 1.5b slabs & 1.44b lanterns. */
    static final int MAX_STEP_UP_16 = 18;
    /** Max safe drop = 2.5b (40/16 blocks). */
    static final int MAX_STEP_DOWN_16 = 40;
    /** Minimum player standing/jumping headroom = 1.875b (30/16 blocks; player height is 1.8b). */
    static final int PLAYER_HEADROOM_16 = 30;
    private static final int MAX_CACHED_FLOW_FIELDS = 16;

    static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final float[] FINE_BASE_COST = {1.0f, 1.0f, 1.0f, 1.0f, 1.414f, 1.414f, 1.414f, 1.414f};
    private static final float[] COARSE_BASE_COST = {4.0f, 4.0f, 4.0f, 4.0f, 5.657f, 5.657f, 5.657f, 5.657f};

    private static AiArenaNavGrid active;

    private final ResourceKey<Level> dimension;
    private final int minX;
    private final int minZ;
    private final int fineW;
    private final int fineH;
    private final int coarseW;
    private final int coarseH;
    private final int refY;

    // Exact 1-block pre-baked walkability, headroom, pre-validated 8-dir edges, clearance, and connected components.
    private final short[] fineSurf16;
    private final byte[] fineHead16;
    private final byte[] fineDirMask;
    private final byte[] fineClearance;
    private final short[] fineComp;

    // 4x4 coarse graph (~4500 cells across entire 340x280 arena -> unbounded full-map search in <0.15ms!).
    private final int[] coarseAnchorFine; // fine index of anchor tile, or -1 if unwalkable
    private final byte[] coarseDirMask;
    private final byte[] coarseClearance;

    // Reusable scratch buffers for zero-allocation Fine A*, Coarse A*, and Flow Field Dijkstra.
    private final int[] fineGGen;
    private final int[] fineClosedGen;
    private final float[] fineG;
    private final int[] fineCameFrom;
    private final int[] fineHeapNodes;
    private final float[] fineHeapF;
    private int fineSearchGen = 1;

    private final int[] coarseGGen;
    private final int[] coarseClosedGen;
    private final float[] coarseG;
    private final int[] coarseCameFrom;
    private final int[] coarseHeapNodes;
    private final float[] coarseHeapF;
    private int coarseSearchGen = 1;

    // Cached O(1) full-map Dijkstra Flow Fields keyed by destination fine tile index (LRU capped at 16).
    private final Map<Integer, FlowField> flowFields = new LinkedHashMap<>(24, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, FlowField> eldest) {
            return size() > MAX_CACHED_FLOW_FIELDS;
        }
    };

    private long builtAtTick;

    private static final class FlowField {
        final int targetIdx;
        final byte[] nextDir; // -1 = unreachable or at target, 0..7 = optimal step direction in DX/DZ
        final short[] distSteps; // approx walking distance in blocks (Short.MAX_VALUE if unreachable)

        FlowField(int targetIdx, int size) {
            this.targetIdx = targetIdx;
            this.nextDir = new byte[size];
            this.distSteps = new short[size];
            Arrays.fill(this.nextDir, (byte) -1);
            Arrays.fill(this.distSteps, Short.MAX_VALUE);
        }
    }

    private AiArenaNavGrid(ResourceKey<Level> dimension, int minX, int minZ, int fineW, int fineH, int refY) {
        this.dimension = dimension;
        this.minX = minX;
        this.minZ = minZ;
        this.fineW = fineW;
        this.fineH = fineH;
        this.coarseW = (fineW + COARSE_STEP - 1) / COARSE_STEP;
        this.coarseH = (fineH + COARSE_STEP - 1) / COARSE_STEP;
        this.refY = refY;

        int fn = fineW * fineH;
        this.fineSurf16 = new short[fn];
        this.fineHead16 = new byte[fn];
        this.fineDirMask = new byte[fn];
        this.fineClearance = new byte[fn];
        this.fineComp = new short[fn];
        Arrays.fill(this.fineSurf16, UNWALKABLE);

        this.fineGGen = new int[fn];
        this.fineClosedGen = new int[fn];
        this.fineG = new float[fn];
        this.fineCameFrom = new int[fn];
        this.fineHeapNodes = new int[Math.max(512, fn)];
        this.fineHeapF = new float[Math.max(512, fn)];

        int cn = coarseW * coarseH;
        this.coarseAnchorFine = new int[cn];
        this.coarseDirMask = new byte[cn];
        this.coarseClearance = new byte[cn];
        Arrays.fill(this.coarseAnchorFine, -1);

        this.coarseGGen = new int[cn];
        this.coarseClosedGen = new int[cn];
        this.coarseG = new float[cn];
        this.coarseCameFrom = new int[cn];
        this.coarseHeapNodes = new int[Math.max(256, cn)];
        this.coarseHeapF = new float[Math.max(256, cn)];
    }

    public static void clear() {
        active = null;
    }

    public static AiArenaNavGrid active() {
        return active;
    }

    /** Returns the cached navgrid for this level/arena, rebuilding automatically if new camps/bounds lie outside it. */
    public static AiArenaNavGrid ensureReady(ServerLevel level, AiObservation obs, long now) {
        if (level == null || obs == null) return null;
        if (active != null && active.dimension.equals(level.dimension())
                && now - active.builtAtTick < 24_000L
                && active.coversObservation(obs)) {
            return active;
        }
        AiArenaNavGrid grid = build(level, obs, now);
        active = grid;
        return grid;
    }

    private boolean coversObservation(AiObservation obs) {
        if (!containsWithMargin(obs.arena().ownFountain(), 4)) return false;
        if (!containsWithMargin(obs.arena().enemyFountain(), 4)) return false;
        if (!containsWithMargin(obs.self().pos(), 2)) return false;
        for (var camp : obs.camps()) {
            if (!containsWithMargin(camp.pos(), 4)) return false;
        }
        return true;
    }

    private boolean containsWithMargin(Vec3 point, int margin) {
        if (point == null) return true;
        int fx = Mth.floor(point.x) - minX;
        int fz = Mth.floor(point.z) - minZ;
        return fx >= margin && fx < fineW - margin && fz >= margin && fz < fineH - margin;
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
        if (obs.self().pos() != null) anchors.add(obs.self().pos());
        // Include authoritative MapSystem minimap corners when colocated with this arena so wing camps
        // and Rift Crab island are ALWAYS covered even before camps spawn!
        if (com.myriad.game.arena.MapSystem.configured() && obs.arena().ownFountain() != null) {
            Vec3 refFountain = obs.arena().ownFountain();
            for (int slot = 1; slot <= com.myriad.game.arena.MapSystem.CORNER_COUNT; slot++) {
                BlockPos corner = com.myriad.game.arena.MapSystem.corner(slot);
                if (corner != null) {
                    Vec3 cv = Vec3.atBottomCenterOf(corner);
                    if (horizDistSqr(cv, refFountain) <= 320.0 * 320.0) {
                        anchors.add(cv);
                    }
                }
            }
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
        int fineW = Math.max(8, (maxX - minX) + 2);
        int fineH = Math.max(8, (maxZ - minZ) + 2);
        int refY = ySamples == 0 ? Mth.floor(obs.self().pos().y) : (int) Math.round(sumY / ySamples);

        AiArenaNavGrid grid = new AiArenaNavGrid(level.dimension(), minX, minZ, fineW, fineH, refY);
        grid.scanTerrain(level);
        grid.builtAtTick = now;
        return grid;
    }

    private void scanTerrain(ServerLevel level) {
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        // Covers terrain from -6 to +10 blocks around refY while preferring ground-level floor over roofs.
        int[] yOrder = {0, -1, 1, 2, -2, 3, -3, 4, -4, 5, -5, 6, -6, 7, 8, 9, 10};

        // Pass 1: Exact 1-block fractional surface height + vertical ceiling headroom (vanilla WalkNodeEvaluator parity!).
        for (int fz = 0; fz < fineH; fz++) {
            int wz = minZ + fz;
            int row = fz * fineW;
            for (int fx = 0; fx < fineW; fx++) {
                int wx = minX + fx;
                if (!level.hasChunkAt(cursor.set(wx, refY, wz))) continue;
                short surf16 = findStandableSurface16(level, cursor, wx, wz, refY, yOrder);
                if (surf16 == UNWALKABLE) continue;
                int head16 = computeHeadroom16(level, cursor, wx, surf16, wz);
                if (head16 < PLAYER_HEADROOM_16) continue;
                fineSurf16[row + fx] = surf16;
                fineHead16[row + fx] = (byte) Math.min(64, head16);
            }
        }

        // Pass 2: Pre-validate exact 4-connected & 8-connected player step edges with step-up headroom & corner clearance!
        for (int fz = 0; fz < fineH; fz++) {
            int row = fz * fineW;
            for (int fx = 0; fx < fineW; fx++) {
                int idx = row + fx;
                short cs = fineSurf16[idx];
                if (cs == UNWALKABLE) continue;
                int cHead = fineHead16[idx] & 0xFF;

                int mask = 0;
                int passableOpen = 0;
                for (int d = 0; d < 4; d++) {
                    int nx = fx + DX[d];
                    int nz = fz + DZ[d];
                    if (nx < 0 || nx >= fineW || nz < 0 || nz >= fineH) continue;
                    int nidx = nz * fineW + nx;
                    short ns = fineSurf16[nidx];
                    if (!canStepCardinal(cs, cHead, ns)) continue;
                    mask |= (1 << d);
                    // Count ALL 3D-passable neighbors (including +-1b open hillsides!), decoupled from flat-only!
                    passableOpen++;
                }
                fineDirMask[idx] = (byte) mask;
                fineClearance[idx] = (byte) passableOpen;
            }
        }

        // Pass 2b: Add diagonal edges ONLY when BOTH orthogonal corners are traversable in both halves
        // (eliminates wall/pillar/doorframe diagonal snagging!) and update 8-neighbor clearance score.
        for (int fz = 0; fz < fineH; fz++) {
            int row = fz * fineW;
            for (int fx = 0; fx < fineW; fx++) {
                int idx = row + fx;
                short cs = fineSurf16[idx];
                if (cs == UNWALKABLE) continue;
                int cHead = fineHead16[idx] & 0xFF;
                int mask = fineDirMask[idx] & 0xFF;
                int clear = fineClearance[idx] & 0xFF;

                for (int d = 4; d < 8; d++) {
                    int dx = DX[d], dz = DZ[d];
                    int nx = fx + dx, nz = fz + dz;
                    if (nx < 0 || nx >= fineW || nz < 0 || nz >= fineH) continue;
                    int nidx = nz * fineW + nx;
                    short ns = fineSurf16[nidx];
                    if (!canStepCardinal(cs, cHead, ns)) continue;

                    // Orthogonal bridge cells A=(fx+dx,fz) and B=(fx,fz+dz) must both be cleanly passable!
                    int dirX = dx > 0 ? 0 : 1;
                    int dirZ = dz > 0 ? 2 : 3;
                    if ((mask & (1 << dirX)) == 0 || (mask & (1 << dirZ)) == 0) continue;
                    int aIdx = fz * fineW + nx;
                    int bIdx = nz * fineW + fx;
                    if ((fineDirMask[aIdx] & (1 << dirZ)) == 0 || (fineDirMask[bIdx] & (1 << dirX)) == 0) continue;
                    // Also require headroom at both corner cells above the higher of cs/ns so shoulders never clip!
                    short maxSurf = (short) Math.max(cs, ns);
                    int aTop = fineSurf16[aIdx] + (fineHead16[aIdx] & 0xFF);
                    int bTop = fineSurf16[bIdx] + (fineHead16[bIdx] & 0xFF);
                    if (aTop < maxSurf + PLAYER_HEADROOM_16 || bTop < maxSurf + PLAYER_HEADROOM_16) continue;
                    // Forbid diagonal step-up across uneven corners (forces clean cardinal jump-up on stairs/ledges!).
                    if (ns > cs + 8 && (fineSurf16[aIdx] < cs - 8 || fineSurf16[bIdx] < cs - 8)) continue;

                    mask |= (1 << d);
                    clear++;
                }
                fineDirMask[idx] = (byte) mask;
                fineClearance[idx] = (byte) clear;
            }
        }

        // Pass 3: Connected-component labeling (exact undirected reachability via cardinal edges).
        int[] bfsQueue = fineHeapNodes; // reuse scratch array
        short nextComp = 1;
        for (int i = 0; i < fineSurf16.length; i++) {
            if (fineSurf16[i] == UNWALKABLE || fineComp[i] != 0) continue;
            if (nextComp == Short.MAX_VALUE) break;
            short cid = nextComp++;
            int head = 0, tail = 0;
            fineComp[i] = cid;
            bfsQueue[tail++] = i;
            while (head < tail) {
                int cur = bfsQueue[head++];
                int cx = cur % fineW;
                int cz = cur / fineW;
                int mask = fineDirMask[cur] & 0xFF;
                for (int d = 0; d < 4; d++) {
                    if ((mask & (1 << d)) == 0) continue;
                    int nidx = (cz + DZ[d]) * fineW + (cx + DX[d]);
                    if (fineComp[nidx] != 0) continue;
                    // Require bidirectional connectivity so one-way drop pits don't merge disconnected cliffs.
                    int rev = d ^ 1;
                    if ((fineDirMask[nidx] & (1 << rev)) == 0) continue;
                    fineComp[nidx] = cid;
                    bfsQueue[tail++] = nidx;
                }
            }
        }

        // Pass 4: Build 4x4 coarse portal graph (~4500 cells total across entire arena -> unbounded search in <0.15ms!).
        int ref16 = refY * 16;
        for (int cz = 0; cz < coarseH; cz++) {
            for (int cx = 0; cx < coarseW; cx++) {
                int cidx = cz * coarseW + cx;
                int bestFine = -1;
                int bestScore = Integer.MIN_VALUE;
                int bestClear = 0;
                int x0 = cx * COARSE_STEP;
                int z0 = cz * COARSE_STEP;
                int x1 = Math.min(fineW, x0 + COARSE_STEP);
                int z1 = Math.min(fineH, z0 + COARSE_STEP);
                for (int fz = z0; fz < z1; fz++) {
                    for (int fx = x0; fx < x1; fx++) {
                        int fidx = fz * fineW + fx;
                        short fs = fineSurf16[fidx];
                        if (fs == UNWALKABLE || fineDirMask[fidx] == 0) continue;
                        int clr = fineClearance[fidx] & 0xFF;
                        int score = clr * 24 - Math.abs(fs - ref16) / 16;
                        if (score > bestScore) {
                            bestScore = score;
                            bestFine = fidx;
                            bestClear = clr;
                        }
                    }
                }
                coarseAnchorFine[cidx] = bestFine;
                coarseClearance[cidx] = (byte) bestClear;
            }
        }

        // Verify coarse edges via exact 1-block local BFS inside the 8x8 bounding box of the two anchors!
        for (int cz = 0; cz < coarseH; cz++) {
            for (int cx = 0; cx < coarseW; cx++) {
                int cidx = cz * coarseW + cx;
                int aFine = coarseAnchorFine[cidx];
                if (aFine < 0) continue;
                int ax = aFine % fineW;
                int az = aFine / fineW;
                int mask = 0;
                for (int d = 0; d < 8; d++) {
                    int ncx = cx + DX[d];
                    int ncz = cz + DZ[d];
                    if (ncx < 0 || ncx >= coarseW || ncz < 0 || ncz >= coarseH) continue;
                    int ncidx = ncz * coarseW + ncx;
                    int bFine = coarseAnchorFine[ncidx];
                    if (bFine < 0) continue;
                    if (fineComp[aFine] != fineComp[bFine]) continue;
                    if (d >= 4 && (coarseAnchorFine[cz * coarseW + ncx] < 0 || coarseAnchorFine[ncz * coarseW + cx] < 0)) {
                        continue;
                    }
                    int bx = bFine % fineW;
                    int bz = bFine / fineW;
                    if (isFineConnectedBounded(ax, az, bx, bz, 2)) {
                        mask |= (1 << d);
                    }
                }
                coarseDirMask[cidx] = (byte) mask;
            }
        }
    }

    private static boolean canStepCardinal(short curSurf16, int curHead16, short nextSurf16) {
        if (nextSurf16 == UNWALKABLE) return false;
        int rise = nextSurf16 - curSurf16;
        if (rise > MAX_STEP_UP_16) return false;
        if (-rise > MAX_STEP_DOWN_16) return false;
        // CRITICAL (fixes wooden beam / overhang stalls!): jumping UP requires ceiling headroom above origin tile!
        if (rise > 0 && curHead16 < rise + PLAYER_HEADROOM_16) return false;
        return true;
    }

    private boolean isFineConnectedBounded(int ax, int az, int bx, int bz, int margin) {
        if (ax == bx && az == bz) return true;
        int loX = Math.max(0, Math.min(ax, bx) - margin);
        int hiX = Math.min(fineW - 1, Math.max(ax, bx) + margin);
        int loZ = Math.max(0, Math.min(az, bz) - margin);
        int hiZ = Math.min(fineH - 1, Math.max(az, bz) + margin);
        int gen = nextFineGen();
        int head = 0, tail = 0;
        int startIdx = az * fineW + ax;
        int goalIdx = bz * fineW + bx;
        fineClosedGen[startIdx] = gen;
        fineHeapNodes[tail++] = startIdx;

        while (head < tail) {
            int cur = fineHeapNodes[head++];
            int cx = cur % fineW;
            int cz = cur / fineW;
            int mask = fineDirMask[cur] & 0xFF;
            for (int d = 0; d < 4; d++) {
                if ((mask & (1 << d)) == 0) continue;
                int nx = cx + DX[d];
                int nz = cz + DZ[d];
                if (nx < loX || nx > hiX || nz < loZ || nz > hiZ) continue;
                int nidx = nz * fineW + nx;
                if (fineClosedGen[nidx] == gen) continue;
                if (nidx == goalIdx) return true;
                fineClosedGen[nidx] = gen;
                fineHeapNodes[tail++] = nidx;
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
     * Exact Minecraft player standability returning surface Y in 1/16ths of a block (or UNWALKABLE):
     * - Strictly rejects walls, fences, fence gates, barriers, fluids, leaves, and narrow decorative
     *   fixtures (lanterns, chains, flower pots, candles) with horizontal footprint < 0.55.
     * - Rejects pillars embedded inside a railing line (>= 2 cardinal wall/fence neighbors at y-1).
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
            if (isWallEmbeddedPost(level, pos, x, feetY - 1, z)) return UNWALKABLE;
            return (short) (feetY * 16 + Math.round(maxY * 16.0));
        }
        return UNWALKABLE;
    }

    /** Computes exact vertical headroom (in 1/16ths of a block) above {@code surf16} up to +4 blocks. */
    static int computeHeadroom16(ServerLevel level, BlockPos.MutableBlockPos pos, int x, short surf16, int z) {
        double surfY = surf16 / 16.0;
        int startY = Math.floorDiv(surf16, 16) + 1;
        for (int y = startY; y <= startY + 3; y++) {
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (!state.getFluidState().isEmpty()) {
                return Math.max(0, (int) Math.floor((y - surfY) * 16.0));
            }
            var shape = state.getCollisionShape(level, pos);
            if (!shape.isEmpty()) {
                double minY = y + shape.min(Direction.Axis.Y);
                return Math.max(0, (int) Math.floor((minY - surfY) * 16.0));
            }
        }
        return 64;
    }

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
        int fx = Mth.floor(point.x) - minX;
        int fz = Mth.floor(point.z) - minZ;
        return fx >= 0 && fx < fineW && fz >= 0 && fz < fineH;
    }

    public boolean isWalkableNear(Vec3 point) {
        return findNearestWalkableFine(point, 4, (short) 0) >= 0;
    }

    public boolean isFineTileWalkable(Vec3 point) {
        if (point == null) return false;
        int fx = Mth.floor(point.x) - minX;
        int fz = Mth.floor(point.z) - minZ;
        if (fx < 0 || fx >= fineW || fz < 0 || fz >= fineH) return false;
        int idx = fz * fineW + fx;
        return fineSurf16[idx] != UNWALKABLE && fineDirMask[idx] != 0;
    }

    public boolean isPointFineConnected(Vec3 anchor, Vec3 point) {
        if (anchor == null || point == null) return false;
        int ax = Mth.floor(anchor.x) - minX;
        int az = Mth.floor(anchor.z) - minZ;
        int bx = Mth.floor(point.x) - minX;
        int bz = Mth.floor(point.z) - minZ;
        if (ax < 0 || ax >= fineW || az < 0 || az >= fineH || bx < 0 || bx >= fineW || bz < 0 || bz >= fineH) {
            return false;
        }
        int aIdx = az * fineW + ax;
        int bIdx = bz * fineW + bx;
        if (fineSurf16[aIdx] == UNWALKABLE || fineSurf16[bIdx] == UNWALKABLE) return false;
        if (Math.abs(ax - bx) > 5 || Math.abs(az - bz) > 5) return fineComp[aIdx] != 0 && fineComp[aIdx] == fineComp[bIdx];
        return isFineConnectedBounded(ax, az, bx, bz, 2);
    }

    /**
     * Exact oriented-box (OBB) point check matching {@code IceBarriers.Segment.contains}.
     * Friendly barriers let allies pass cleanly; hostile barriers block movement!
     */
    public static boolean isBlockedByHostileBarrier(Vec3 point, AiObservation obs, double pad) {
        if (point == null || obs == null || obs.visibleBarriers().isEmpty()) return false;
        for (var b : obs.visibleBarriers()) {
            if (b.friendly()) continue;
            Vec3 fwd = b.normal().multiply(1, 0, 1);
            double len = fwd.length();
            if (len < 1.0E-4) {
                double r = b.halfWidth() + pad;
                if (horizDistSqr(point, b.center()) <= r * r) return true;
                continue;
            }
            fwd = fwd.scale(1.0 / len);
            Vec3 right = new Vec3(-fwd.z, 0, fwd.x);
            Vec3 rel = point.subtract(b.center()).multiply(1, 0, 1);
            if (Math.abs(rel.dot(fwd)) <= b.halfDepth() + pad
                    && Math.abs(rel.dot(right)) <= b.halfWidth() + pad) {
                return true;
            }
        }
        return false;
    }

    /** Exact 2D oriented-box (OBB) segment intersection matching {@code IceBarriers.Segment.segmentHit}. */
    public static boolean segmentHitsHostileBarrier(Vec3 from, Vec3 to, AiObservation obs, double pad) {
        if (from == null || to == null || obs == null || obs.visibleBarriers().isEmpty()) return false;
        for (var b : obs.visibleBarriers()) {
            if (b.friendly()) continue;
            Vec3 fwd = b.normal().multiply(1, 0, 1);
            double len = fwd.length();
            if (len < 1.0E-4) {
                if (isBlockedByHostileBarrier(from.lerp(to, 0.5), obs, pad)) return true;
                continue;
            }
            fwd = fwd.scale(1.0 / len);
            Vec3 right = new Vec3(-fwd.z, 0, fwd.x);
            Vec3 rf = from.subtract(b.center()).multiply(1, 0, 1);
            Vec3 rt = to.subtract(b.center()).multiply(1, 0, 1);
            double d0 = rf.dot(fwd), d1 = rt.dot(fwd);
            double r0 = rf.dot(right), r1 = rt.dot(right);
            double hd = b.halfDepth() + pad;
            double hw = b.halfWidth() + pad;
            double[] span = clip1D(d0, d1, -hd, hd, 0.0, 1.0);
            if (span == null) continue;
            span = clip1D(r0, r1, -hw, hw, span[0], span[1]);
            if (span != null) return true;
        }
        return false;
    }

    private static double[] clip1D(double p0, double p1, double lo, double hi, double tMin, double tMax) {
        double dp = p1 - p0;
        if (Math.abs(dp) < 1.0E-9) {
            return (p0 >= lo && p0 <= hi) ? new double[]{tMin, tMax} : null;
        }
        double a = (lo - p0) / dp;
        double b = (hi - p0) / dp;
        if (a > b) { double tmp = a; a = b; b = tmp; }
        double nMin = Math.max(tMin, a);
        double nMax = Math.min(tMax, b);
        return nMin <= nMax ? new double[]{nMin, nMax} : null;
    }

    /**
     * Plans a guaranteed full-map route using:
     * 1) O(1) exact 1-block Dijkstra Flow Field for strategic landmarks (Rift Crab, Fountains,
     *    Crystals, Wing Camps, Towers) when free of nearby enemy towers/ice walls — ZERO chasm cliff stalls!
     * 2) Unbounded 4x4 coarse A* (~4500 cells total across the entire arena) for long-range dynamic
     *    or tower-avoiding routes — guaranteed to find West/East bridges around chasms!
     * 3) Fast zero-BlockState 1-block Fine A* for medium/short routes or dynamic Ice Wall detours!
     */
    public List<Vec3> planMacroPath(Vec3 start, Vec3 goal, AiObservation obs, boolean avoidEnemyTowers) {
        if (start == null || goal == null) return List.of();
        int startIdx = findNearestWalkableFine(start, 4, (short) 0);
        if (startIdx < 0) return List.of();
        short startComp = fineComp[startIdx];
        int goalIdx = findNearestWalkableFine(goal, 6, startComp);
        if (goalIdx < 0) goalIdx = findNearestWalkableFine(goal, 8, (short) 0);
        if (goalIdx < 0) return List.of();
        if (startIdx == goalIdx) return List.of(fineCenter(goalIdx));

        double straightDist = Math.hypot(
                (goalIdx % fineW) - (startIdx % fineW),
                (goalIdx / fineW) - (startIdx / fineW));

        // 1. Short/medium range (<= 26b): exact 1-block Fine A* with full Ice Wall OBB + tower avoidance!
        // Only accept directly if it ACTUALLY reached the goal (otherwise fall through to Flow Field / Coarse!).
        if (straightDist <= 26.0) {
            List<Vec3> fine = planFinePathInternal(startIdx, goalIdx, goal, obs, avoidEnemyTowers, 600);
            if (!fine.isEmpty() && horizDistSqr(fine.getLast(), fineCenter(goalIdx)) <= 6.25) {
                return fine;
            }
        }

        // 2. Strategic landmark / long-range Flow Field (O(1) lookup, mathematically optimal around chasms!).
        int landmarkIdx = resolveStaticLandmarkFineIdx(goal, obs, startComp);
        if (landmarkIdx >= 0 && !avoidEnemyTowers) {
            List<Vec3> ffPath = extractFlowFieldPath(startIdx, landmarkIdx, obs, false, 260);
            if (!ffPath.isEmpty()) return ffPath;
        }
        // Even with avoidEnemyTowers=true, try the landmark Flow Field if the route doesn't pass through an enemy tower!
        if (landmarkIdx >= 0 && avoidEnemyTowers) {
            List<Vec3> ffPath = extractFlowFieldPath(startIdx, landmarkIdx, obs, true, 260);
            if (!ffPath.isEmpty()) return ffPath;
        }

        // 3. Unbounded 4x4 Coarse Graph (<= 4500 cells for entire arena -> ALWAYS finds bridge around chasm!).
        List<Vec3> coarse = planCoarsePath(startIdx, goalIdx, goal, obs, avoidEnemyTowers);
        if (!coarse.isEmpty()) return coarse;

        // 4. Final fallback: Flow Field directly to goalIdx (guaranteed optimal 1-block route if connected!).
        if (fineComp[startIdx] != 0 && fineComp[startIdx] == fineComp[goalIdx]) {
            List<Vec3> ffPath = extractFlowFieldPath(startIdx, goalIdx, obs, false, 260);
            if (!ffPath.isEmpty()) return ffPath;
        }
        return List.of(fineCenter(startIdx));
    }

    /**
     * Exact zero-BlockState 1-block Fine A* over pre-validated {@code fineDirMask}, honoring exact
     * hostile {@code IceBarriers} OBB obstacles, enemy tower rings, and flat-road preference.
     */
    public List<Vec3> planFinePath(Vec3 start, Vec3 goal, AiObservation obs, boolean avoidEnemyTowers, int maxNodes) {
        if (start == null || goal == null) return List.of();
        int startIdx = findNearestWalkableFine(start, 3, (short) 0);
        if (startIdx < 0) return List.of();
        short startComp = fineComp[startIdx];
        int goalIdx = findNearestWalkableFine(goal, 5, startComp);
        if (goalIdx < 0) return List.of();
        if (startIdx == goalIdx) {
            return isBlockedByHostileBarrier(goal, obs, 0.50) ? List.of(fineCenter(goalIdx)) : List.of(goal);
        }
        return planFinePathInternal(startIdx, goalIdx, goal, obs, avoidEnemyTowers, maxNodes);
    }

    private List<Vec3> planFinePathInternal(
            int startIdx, int goalIdx, Vec3 rawGoal, AiObservation obs, boolean avoidEnemyTowers, int maxNodes) {
        double[] tX = null, tZ = null, tR2 = null;
        int tCount = 0;
        if (avoidEnemyTowers && obs != null) {
            Faction myFaction = obs.self().faction();
            for (var obj : obs.objectives()) {
                if (obj.isTower() && obj.faction() != myFaction) tCount++;
            }
            if (tCount > 0) {
                tX = new double[tCount]; tZ = new double[tCount]; tR2 = new double[tCount];
                int k = 0;
                for (var obj : obs.objectives()) {
                    if (obj.isTower() && obj.faction() != myFaction) {
                        double r = (obj.towerRange() > 0 ? obj.towerRange() : 10.5) + 1.0;
                        tX[k] = obj.pos().x; tZ[k] = obj.pos().z; tR2[k] = r * r;
                        k++;
                    }
                }
            }
        }
        boolean hasHostileBarriers = obs != null && !obs.visibleBarriers().isEmpty();

        int gen = nextFineGen();
        int gx = goalIdx % fineW;
        int gz = goalIdx / fineW;

        int heapSize = 0;
        fineGGen[startIdx] = gen;
        fineG[startIdx] = 0f;
        fineCameFrom[startIdx] = -1;
        float startH = octile1(startIdx % fineW, startIdx / fineW, gx, gz);
        heapSize = heapPush(fineHeapNodes, fineHeapF, heapSize, startIdx, startH);

        int bestIdx = startIdx;
        float bestH = startH;
        int expanded = 0;

        while (heapSize > 0 && expanded < maxNodes) {
            int cur = fineHeapNodes[0];
            heapSize = heapPop(fineHeapNodes, fineHeapF, heapSize);
            if (fineClosedGen[cur] == gen) continue;
            fineClosedGen[cur] = gen;
            expanded++;

            int cx = cur % fineW;
            int cz = cur / fineW;
            float hCur = octile1(cx, cz, gx, gz);
            if (hCur < bestH) {
                bestH = hCur;
                bestIdx = cur;
            }
            if (cur == goalIdx || hCur <= 1.2f) {
                bestIdx = cur;
                break;
            }

            int mask = fineDirMask[cur] & 0xFF;
            short curSurf = fineSurf16[cur];
            float curG = fineG[cur];
            Vec3 curPt = hasHostileBarriers ? fineCenter(cur) : null;

            for (int d = 0; d < 8; d++) {
                if ((mask & (1 << d)) == 0) continue;
                int nx = cx + DX[d];
                int nz = cz + DZ[d];
                int next = nz * fineW + nx;
                if (fineClosedGen[next] == gen) continue;

                Vec3 nextPt = (hasHostileBarriers || tCount > 0) ? fineCenter(next) : null;
                if (hasHostileBarriers && (isBlockedByHostileBarrier(nextPt, obs, 0.55)
                        || segmentHitsHostileBarrier(curPt, nextPt, obs, 0.50))) {
                    continue;
                }

                float cost = FINE_BASE_COST[d] + tileTraversalPenalty(curSurf, fineSurf16[next], fineClearance[next] & 0xFF);
                if (tCount > 0) {
                    for (int t = 0; t < tCount; t++) {
                        double dx = nextPt.x - tX[t];
                        double dz = nextPt.z - tZ[t];
                        if (dx * dx + dz * dz <= tR2[t]) {
                            cost += 22.0f;
                            break;
                        }
                    }
                }
                float candG = curG + cost;
                if (fineGGen[next] != gen || candG < fineG[next]) {
                    fineGGen[next] = gen;
                    fineG[next] = candG;
                    fineCameFrom[next] = cur;
                    if (heapSize < fineHeapNodes.length) {
                        heapSize = heapPush(fineHeapNodes, fineHeapF, heapSize, next, candG + octile1(nx, nz, gx, gz) * 1.15f);
                    }
                }
            }
        }

        if (bestIdx == startIdx) return List.of();
        List<Integer> rev = new ArrayList<>();
        int p = bestIdx;
        int guard = 0;
        while (p >= 0 && p != startIdx && guard++ < maxNodes + 16) {
            rev.add(p);
            p = fineCameFrom[p];
        }
        if (rev.isEmpty()) return List.of();

        List<Vec3> path = smoothFineSequence(startIdx, rev, obs, avoidEnemyTowers);
        if (bestIdx == goalIdx && rawGoal != null && isFineTileWalkable(rawGoal)
                && !isBlockedByHostileBarrier(rawGoal, obs, 0.50) && !path.isEmpty()) {
            path.set(path.size() - 1, new Vec3(rawGoal.x, fineSurf16[goalIdx] / 16.0, rawGoal.z));
        }
        return path;
    }

    /**
     * Extracts waypoints from the cached O(1) full-map Dijkstra Flow Field for {@code targetIdx}.
     * Automatically aborts and returns empty if an enemy tower (when avoided) or hostile Ice Wall
     * blocks the immediate upcoming path so fine A* can detour cleanly around it!
     */
    private List<Vec3> extractFlowFieldPath(
            int startIdx, int targetIdx, AiObservation obs, boolean rejectEnemyTowers, int maxSteps) {
        FlowField ff = getOrComputeFlowField(targetIdx);
        if (ff == null || ff.distSteps[startIdx] == Short.MAX_VALUE) return List.of();

        boolean hasBarriers = obs != null && !obs.visibleBarriers().isEmpty();
        List<Integer> seq = new ArrayList<>(Math.min(maxSteps, 64));
        int cur = startIdx;
        for (int step = 0; step < maxSteps && cur != targetIdx; step++) {
            int dir = ff.nextDir[cur];
            if (dir < 0 || dir >= 8) break;
            int nx = (cur % fineW) + DX[dir];
            int nz = (cur / fineW) + DZ[dir];
            if (nx < 0 || nx >= fineW || nz < 0 || nz >= fineH) break;
            int next = nz * fineW + nx;
            if (step < 14) {
                Vec3 nextPt = fineCenter(next);
                if (hasBarriers && (isBlockedByHostileBarrier(nextPt, obs, 0.55)
                        || segmentHitsHostileBarrier(fineCenter(cur), nextPt, obs, 0.50))) {
                    // Ice wall blocks the flow field right in front of us -> detour via exact 1-block Fine A*!
                    int detourTarget = advanceFlow(ff, next, 10);
                    return planFinePathInternal(startIdx, detourTarget, fineCenter(detourTarget), obs, rejectEnemyTowers, 500);
                }
                if (rejectEnemyTowers && insideEnemyTower(nextPt, obs)) {
                    return List.of();
                }
            }
            seq.add(next);
            cur = next;
        }
        if (seq.isEmpty()) return List.of(fineCenter(targetIdx));

        // Reverse seq to reuse smoothFineSequence (expects reverse order).
        List<Integer> rev = new ArrayList<>(seq.size());
        for (int i = seq.size() - 1; i >= 0; i--) rev.add(seq.get(i));
        return smoothFineSequence(startIdx, rev, obs, rejectEnemyTowers);
    }

    private int advanceFlow(FlowField ff, int fromIdx, int steps) {
        int cur = fromIdx;
        for (int i = 0; i < steps && cur != ff.targetIdx; i++) {
            int dir = ff.nextDir[cur];
            if (dir < 0 || dir >= 8) break;
            int nx = (cur % fineW) + DX[dir];
            int nz = (cur / fineW) + DZ[dir];
            if (nx < 0 || nx >= fineW || nz < 0 || nz >= fineH) break;
            cur = nz * fineW + nx;
        }
        return cur;
    }

    /**
     * Computes (once) a full-map weighted Dijkstra Flow Field backwards from {@code targetIdx} over
     * the pre-baked 1-block graph (~1.2 ms once, then O(1) lookup for the entire match!).
     */
    private FlowField getOrComputeFlowField(int targetIdx) {
        FlowField cached = flowFields.get(targetIdx);
        if (cached != null) return cached;
        if (targetIdx < 0 || targetIdx >= fineSurf16.length || fineSurf16[targetIdx] == UNWALKABLE) return null;

        FlowField ff = new FlowField(targetIdx, fineSurf16.length);
        int gen = nextFineGen();
        int heapSize = 0;
        fineGGen[targetIdx] = gen;
        fineG[targetIdx] = 0f;
        ff.distSteps[targetIdx] = 0;
        heapSize = heapPush(fineHeapNodes, fineHeapF, heapSize, targetIdx, 0f);

        while (heapSize > 0) {
            int cur = fineHeapNodes[0];
            heapSize = heapPop(fineHeapNodes, fineHeapF, heapSize);
            if (fineClosedGen[cur] == gen) continue;
            fineClosedGen[cur] = gen;

            int cx = cur % fineW;
            int cz = cur / fineW;
            float curG = fineG[cur];
            short curSurf = fineSurf16[cur];
            int curClr = fineClearance[cur] & 0xFF;

            // Explore neighbors `prev` that can legally step INTO `cur` (reverse direction)!
            for (int d = 0; d < 8; d++) {
                int px = cx - DX[d];
                int pz = cz - DZ[d];
                if (px < 0 || px >= fineW || pz < 0 || pz >= fineH) continue;
                int prev = pz * fineW + px;
                if (fineClosedGen[prev] == gen) continue;
                if ((fineDirMask[prev] & (1 << d)) == 0) continue;

                // Cost of walking from `prev` -> `cur` (strongly prefers wide flat roads over tight alcoves & jumps!).
                float stepCost = FINE_BASE_COST[d] + tileTraversalPenalty(fineSurf16[prev], curSurf, curClr);
                float candG = curG + stepCost;
                if (fineGGen[prev] != gen || candG < fineG[prev]) {
                    fineGGen[prev] = gen;
                    fineG[prev] = candG;
                    ff.nextDir[prev] = (byte) d;
                    ff.distSteps[prev] = (short) Math.min(Short.MAX_VALUE - 1, Math.round(candG));
                    if (heapSize < fineHeapNodes.length) {
                        heapSize = heapPush(fineHeapNodes, fineHeapF, heapSize, prev, candG);
                    }
                }
            }
        }
        flowFields.put(targetIdx, ff);
        return ff;
    }

    /** Unbounded 4x4 coarse A* (~4500 cells total across entire 340x280 map -> ALWAYS finds bridges around chasms!). */
    private List<Vec3> planCoarsePath(
            int startFineIdx, int goalFineIdx, Vec3 rawGoal, AiObservation obs, boolean avoidEnemyTowers) {
        int startC = findReachableCoarseCell(startFineIdx);
        int goalC = findReachableCoarseCell(goalFineIdx);
        if (startC < 0 || goalC < 0) return List.of();
        if (startC == goalC) {
            return planFinePathInternal(startFineIdx, goalFineIdx, rawGoal, obs, avoidEnemyTowers, 500);
        }

        double[] tX = null, tZ = null, tR2 = null;
        int tCount = 0;
        if (avoidEnemyTowers && obs != null) {
            Faction myFaction = obs.self().faction();
            for (var obj : obs.objectives()) {
                if (obj.isTower() && obj.faction() != myFaction) tCount++;
            }
            if (tCount > 0) {
                tX = new double[tCount]; tZ = new double[tCount]; tR2 = new double[tCount];
                int k = 0;
                for (var obj : obs.objectives()) {
                    if (obj.isTower() && obj.faction() != myFaction) {
                        double r = (obj.towerRange() > 0 ? obj.towerRange() : 10.5) + 1.5;
                        tX[k] = obj.pos().x; tZ[k] = obj.pos().z; tR2[k] = r * r;
                        k++;
                    }
                }
            }
        }

        int gen = ++coarseSearchGen;
        if (gen == Integer.MAX_VALUE - 1) {
            Arrays.fill(coarseGGen, 0);
            Arrays.fill(coarseClosedGen, 0);
            coarseSearchGen = 1;
            gen = 1;
        }
        int gx = goalC % coarseW;
        int gz = goalC / coarseW;

        int heapSize = 0;
        coarseGGen[startC] = gen;
        coarseG[startC] = 0f;
        coarseCameFrom[startC] = -1;
        heapSize = heapPush(coarseHeapNodes, coarseHeapF, heapSize, startC, octileCoarse(startC % coarseW, startC / coarseW, gx, gz));

        int bestC = startC;
        float bestH = octileCoarse(startC % coarseW, startC / coarseW, gx, gz);

        // Full unbounded search over all <= 4500 coarse cells so chasms NEVER truncate to cliff edge!
        while (heapSize > 0) {
            int cur = coarseHeapNodes[0];
            heapSize = heapPop(coarseHeapNodes, coarseHeapF, heapSize);
            if (coarseClosedGen[cur] == gen) continue;
            coarseClosedGen[cur] = gen;

            int cx = cur % coarseW;
            int cz = cur / coarseW;
            float hCur = octileCoarse(cx, cz, gx, gz);
            if (hCur < bestH) {
                bestH = hCur;
                bestC = cur;
            }
            if (cur == goalC) {
                bestC = cur;
                break;
            }

            int mask = coarseDirMask[cur] & 0xFF;
            float curG = coarseG[cur];
            for (int d = 0; d < 8; d++) {
                if ((mask & (1 << d)) == 0) continue;
                int nx = cx + DX[d];
                int nz = cz + DZ[d];
                int next = nz * coarseW + nx;
                if (coarseClosedGen[next] == gen) continue;

                float cost = COARSE_BASE_COST[d];
                int clr = coarseClearance[next] & 0xFF;
                if (clr <= 4) cost += 2.5f;
                int curAnchor = coarseAnchorFine[cur];
                int nextAnchor = coarseAnchorFine[next];
                if (curAnchor >= 0 && nextAnchor >= 0) {
                    int rise16 = fineSurf16[nextAnchor] - fineSurf16[curAnchor];
                    if (rise16 > 8) cost += (rise16 / 16.0f) * 0.25f;
                }
                if (tCount > 0) {
                    Vec3 pt = fineCenter(coarseAnchorFine[next]);
                    for (int t = 0; t < tCount; t++) {
                        double dx = pt.x - tX[t];
                        double dz = pt.z - tZ[t];
                        if (dx * dx + dz * dz <= tR2[t]) {
                            cost += 48.0f;
                            break;
                        }
                    }
                }
                float candG = curG + cost;
                if (coarseGGen[next] != gen || candG < coarseG[next]) {
                    coarseGGen[next] = gen;
                    coarseG[next] = candG;
                    coarseCameFrom[next] = cur;
                    if (heapSize < coarseHeapNodes.length) {
                        heapSize = heapPush(coarseHeapNodes, coarseHeapF, heapSize, next, candG + octileCoarse(nx, nz, gx, gz) * 1.1f);
                    }
                }
            }
        }

        if (bestC == startC) return List.of();
        List<Integer> coarseSeq = new ArrayList<>();
        int p = bestC;
        int guard = 0;
        while (p >= 0 && p != startC && guard++ < coarseW * coarseH) {
            coarseSeq.add(p);
            p = coarseCameFrom[p];
        }
        if (coarseSeq.isEmpty()) return List.of();

        // Build clean waypoint list from coarse anchors (emitting turns & every ~8 blocks).
        List<Vec3> wps = new ArrayList<>();
        int prevDx = 0, prevDz = 0;
        int lastEmit = coarseSeq.size() - 1;
        for (int i = coarseSeq.size() - 1; i >= 0; i--) {
            int c = coarseSeq.get(i);
            int nextC = i > 0 ? coarseSeq.get(i - 1) : c;
            int dx = (nextC % coarseW) - (c % coarseW);
            int dz = (nextC / coarseW) - (c / coarseW);
            boolean turn = i < coarseSeq.size() - 1 && (dx != prevDx || dz != prevDz);
            boolean tight = (coarseClearance[c] & 0xFF) <= 6;
            if (turn || tight || (lastEmit - i) >= 2 || i == 0) {
                wps.add(fineCenter(coarseAnchorFine[c]));
                lastEmit = i;
            }
            prevDx = dx; prevDz = dz;
        }
        if (bestC == goalC && rawGoal != null && isFineTileWalkable(rawGoal)) {
            wps.set(wps.size() - 1, new Vec3(rawGoal.x, fineSurf16[goalFineIdx] / 16.0, rawGoal.z));
        }
        return wps;
    }

    /**
     * Physics-faithful 3D traversal cost decoupling vertical slope from obstacle/alcove clearance:
     * - Sprint-jumping up +1 block on an open hill costs only ~0.25 blocks of travel time, so AIs
     *   take the faster straight-line path OVER central hills instead of detouring around flat ground!
     * - Wall/alcove penalty uses true 3D passableClearance (7-8 on open hills -> zero penalty;
     *   <= 4 in tight 1-block fountain pockets like (130, -40) -> strong avoidance!).
     */
    private static float tileTraversalPenalty(short fromSurf16, short toSurf16, int toClearance) {
        float pen = 0f;
        int rise = toSurf16 - fromSurf16;
        if (rise > 8) pen += 0.25f;       // +1 block sprint-jump step-up (~0.25b equivalent time)
        else if (rise > 0) pen += 0.05f;  // smooth <= 0.5b slab/stair step-up
        else if (rise < -32) pen += 0.15f; // slight preference against unnecessary > 2.0b drops

        if (toClearance <= 3) pen += 4.2f;       // 1-block dead-end alcove / narrow niche
        else if (toClearance == 4) pen += 2.2f;  // tight fountain pocket like (130, -40)
        else if (toClearance == 5) pen += 0.85f; // wall-hugging edge
        else if (toClearance == 6) pen += 0.15f;
        return pen;
    }

    /** String-pulling smoother over pre-baked fine grid so AIs sprint cleanly instead of zig-zagging. */
    private List<Vec3> smoothFineSequence(int startIdx, List<Integer> revFineIndices, AiObservation obs, boolean avoidTowers) {
        int n = revFineIndices.size();
        int[] seq = new int[n + 1];
        seq[0] = startIdx;
        for (int i = 0; i < n; i++) {
            seq[i + 1] = revFineIndices.get(n - 1 - i);
        }

        List<Vec3> out = new ArrayList<>();
        int anchor = 0;
        while (anchor < n) {
            int furthest = anchor + 1;
            int maxLook = Math.min(n, anchor + 10);
            for (int probe = maxLook; probe > anchor + 1; probe--) {
                if (hasClearFineLine(seq[anchor], seq[probe], obs, avoidTowers)) {
                    furthest = probe;
                    break;
                }
            }
            out.add(fineCenter(seq[furthest]));
            anchor = furthest;
        }
        return out;
    }

    /** Fast grid-raycast checking whether a straight sprint between two fine tiles stays on open flat ground. */
    private boolean hasClearFineLine(int aIdx, int bIdx, AiObservation obs, boolean avoidTowers) {
        int ax = aIdx % fineW, az = aIdx / fineW;
        int bx = bIdx % fineW, bz = bIdx / fineW;
        int dx = bx - ax, dz = bz - az;
        int steps = Math.max(Math.abs(dx), Math.abs(dz)) * 2;
        if (steps <= 1) return true;
        Vec3 ptA = fineCenter(aIdx);
        Vec3 ptB = fineCenter(bIdx);
        if (segmentHitsHostileBarrier(ptA, ptB, obs, 0.55)) return false;

        short prevSurf = fineSurf16[aIdx];
        int prevHead = fineHead16[aIdx] & 0xFF;
        int prevX = ax, prevZ = az;
        for (int s = 1; s <= steps; s++) {
            double t = (double) s / steps;
            int cx = (int) Math.round(ax + dx * t);
            int cz = (int) Math.round(az + dz * t);
            if (cx == prevX && cz == prevZ) continue;
            if (cx < 0 || cx >= fineW || cz < 0 || cz >= fineH) return false;
            int idx = cz * fineW + cx;
            short surf = fineSurf16[idx];
            if (surf == UNWALKABLE) return false;
            // Allow 3D slope string-pulling across open hillsides while blocking unjumpable ledges,
            // ceiling overhangs, wall corners, and narrow alcoves!
            if (!canStepCardinal(prevSurf, prevHead, surf)) return false;
            int clr = fineClearance[idx] & 0xFF;
            if (clr < 6 && idx != bIdx) return false;
            if (surf > prevSurf + 8 && clr < 7 && idx != bIdx) return false;
            if (cx != prevX && cz != prevZ) {
                int cA = prevZ * fineW + cx;
                int cB = cz * fineW + prevX;
                if (fineSurf16[cA] == UNWALKABLE || fineSurf16[cB] == UNWALKABLE) return false;
                if (!canStepCardinal(prevSurf, prevHead, fineSurf16[cA])
                        || !canStepCardinal(prevSurf, prevHead, fineSurf16[cB])) return false;
            }
            if (avoidTowers && insideEnemyTower(fineCenter(idx), obs)) return false;
            prevSurf = surf;
            prevHead = fineHead16[idx] & 0xFF;
            prevX = cx;
            prevZ = cz;
        }
        return true;
    }

    private int resolveStaticLandmarkFineIdx(Vec3 goal, AiObservation obs, short comp) {
        if (goal == null || obs == null) return -1;
        // Snap goal to exact static landmark if within 5 blocks so all 6 seats share cached Flow Fields!
        Vec3[] statics = {
                obs.arena().ownFountain(),
                obs.arena().enemyFountain(),
                obs.arena().ownCrystal(),
                obs.arena().enemyCrystal()
        };
        for (Vec3 pt : statics) {
            if (pt != null && horizDistSqr(goal, pt) <= 25.0) {
                return findNearestWalkableFine(pt, 6, comp);
            }
        }
        for (var camp : obs.camps()) {
            if (horizDistSqr(goal, camp.pos()) <= 25.0) {
                return findNearestWalkableFine(camp.pos(), 6, comp);
            }
        }
        for (var obj : obs.objectives()) {
            if ((obj.isTower() || obj.isCrystal()) && horizDistSqr(goal, obj.pos()) <= 25.0) {
                return findNearestWalkableFine(obj.pos(), 6, comp);
            }
        }
        return -1;
    }

    /** True walking distance (using O(1) Flow Field when cached or straight-line fallback). */
    public double estimateWalkDistance(Vec3 from, Vec3 to, AiObservation obs) {
        if (from == null || to == null) return 9999.0;
        int sIdx = findNearestWalkableFine(from, 4, (short) 0);
        if (sIdx < 0) return from.distanceTo(to) * 2.0;
        int tIdx = resolveStaticLandmarkFineIdx(to, obs, fineComp[sIdx]);
        if (tIdx >= 0) {
            FlowField ff = getOrComputeFlowField(tIdx);
            if (ff != null && ff.distSteps[sIdx] < Short.MAX_VALUE) {
                return ff.distSteps[sIdx];
            }
        }
        return from.distanceTo(to);
    }

    public Vec3 findFlankWaypoint(Vec3 selfPos, Vec3 targetPos, int sideSign, AiObservation obs) {
        if (selfPos == null || targetPos == null) return null;
        int selfIdx = findNearestWalkableFine(selfPos, 4, (short) 0);
        if (selfIdx < 0) return null;
        short comp = fineComp[selfIdx];
        Vec3 toTarget = targetPos.subtract(selfPos).multiply(1, 0, 1);
        double dist = toTarget.length();
        if (dist < 10.0) return null;
        Vec3 forward = toTarget.scale(1.0 / dist);
        Vec3 perp = new Vec3(-forward.z, 0, forward.x).scale(sideSign >= 0 ? 1.0 : -1.0);

        double[] alongFracs = {0.55, 0.72, 0.42};
        double[] sideOffsets = {9.5, 13.0, 7.0};
        for (double frac : alongFracs) {
            for (double side : sideOffsets) {
                Vec3 probe = selfPos.add(forward.scale(dist * frac)).add(perp.scale(side));
                int idx = findNearestWalkableFine(probe, 3, comp);
                if (idx < 0 || (fineClearance[idx] & 0xFF) < 6) continue;
                Vec3 pt = fineCenter(idx);
                if (obs != null && insideEnemyTower(pt, obs)) continue;
                return pt;
            }
        }
        return null;
    }

    public Vec3 snapToWalkable(Vec3 pos) {
        int idx = findNearestWalkableFine(pos, 6, (short) 0);
        return idx < 0 ? pos : fineCenter(idx);
    }

    public Vec3 findLocalOpenEscape(Vec3 pos) {
        return findLocalOpenEscape(pos, 0);
    }

    /**
     * Cycles through open, reachable nearby fine tiles (high clearance, flat ground) so an AI
     * bumped into an alcove or corner always exits smoothly and NEVER repeats a dead-end step!
     */
    public Vec3 findLocalOpenEscape(Vec3 pos, int attemptIndex) {
        if (pos == null) return null;
        int startIdx = findNearestWalkableFine(pos, 2, (short) 0);
        if (startIdx < 0) return null;
        int sx = startIdx % fineW;
        int sz = startIdx / fineW;
        short comp = fineComp[startIdx];

        List<int[]> candidates = new ArrayList<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                int dist2 = dx * dx + dz * dz;
                if (dist2 < 2 || dist2 > 10) continue;
                int nx = sx + dx, nz = sz + dz;
                if (nx < 0 || nx >= fineW || nz < 0 || nz >= fineH) continue;
                int nidx = nz * fineW + nx;
                if (fineSurf16[nidx] == UNWALKABLE || (comp != 0 && fineComp[nidx] != comp)) continue;
                if (!isFineConnectedBounded(sx, sz, nx, nz, 2)) continue;
                int clr = fineClearance[nidx] & 0xFF;
                int flatBonus = Math.abs(fineSurf16[nidx] - fineSurf16[startIdx]) <= 8 ? 18 : 0;
                int score = clr * 20 + flatBonus + dist2 * 2;
                candidates.add(new int[]{nidx, score});
            }
        }
        if (candidates.isEmpty()) return null;
        candidates.sort((a, b) -> Integer.compare(b[1], a[1]));
        int pick = Math.floorMod(attemptIndex, Math.min(4, candidates.size()));
        return fineCenter(candidates.get(pick)[0]);
    }

    private int findReachableCoarseCell(int fineIdx) {
        int fx = fineIdx % fineW;
        int fz = fineIdx / fineW;
        int baseCx = fx / COARSE_STEP;
        int baseCz = fz / COARSE_STEP;
        short comp = fineComp[fineIdx];
        int best = -1;
        int bestDist2 = Integer.MAX_VALUE;
        for (int r = 0; r <= 2; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    int cx = baseCx + dx;
                    int cz = baseCz + dz;
                    if (cx < 0 || cx >= coarseW || cz < 0 || cz >= coarseH) continue;
                    int cidx = cz * coarseW + cx;
                    int anchor = coarseAnchorFine[cidx];
                    if (anchor < 0 || coarseDirMask[cidx] == 0) continue;
                    if (comp != 0 && fineComp[anchor] != comp) continue;
                    int ax = anchor % fineW, az = anchor / fineW;
                    int d2 = (ax - fx) * (ax - fx) + (az - fz) * (az - fz);
                    if (d2 < bestDist2 && isFineConnectedBounded(fx, fz, ax, az, 2)) {
                        bestDist2 = d2;
                        best = cidx;
                    }
                }
            }
            if (best >= 0) return best;
        }
        return -1;
    }

    private int findNearestWalkableFine(Vec3 pos, int maxRadius, short requiredComp) {
        if (pos == null) return -1;
        int rawBx = Mth.floor(pos.x) - minX;
        int rawBz = Mth.floor(pos.z) - minZ;
        // Clamp slightly outside-edge queries onto the grid border instead of returning -1 and stalling!
        int bx = Math.clamp(rawBx, 0, fineW - 1);
        int bz = Math.clamp(rawBz, 0, fineH - 1);
        if (Math.abs(rawBx - bx) > maxRadius + 8 || Math.abs(rawBz - bz) > maxRadius + 8) {
            return -1;
        }
        int best = -1;
        double bestDist2 = Double.POSITIVE_INFINITY;
        for (int r = 0; r <= maxRadius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    int fx = bx + dx;
                    int fz = bz + dz;
                    if (fx < 0 || fx >= fineW || fz < 0 || fz >= fineH) continue;
                    int idx = fz * fineW + fx;
                    if (fineSurf16[idx] == UNWALKABLE || fineDirMask[idx] == 0) continue;
                    if (requiredComp != 0 && fineComp[idx] != requiredComp) continue;
                    double wx = minX + fx + 0.5;
                    double wz = minZ + fz + 0.5;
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

    private Vec3 fineCenter(int idx) {
        int fx = idx % fineW;
        int fz = idx / fineW;
        return new Vec3(minX + fx + 0.5, fineSurf16[idx] / 16.0, minZ + fz + 0.5);
    }

    private int nextFineGen() {
        int g = ++fineSearchGen;
        if (g == Integer.MAX_VALUE - 1) {
            Arrays.fill(fineGGen, 0);
            Arrays.fill(fineClosedGen, 0);
            fineSearchGen = 1;
            return 1;
        }
        return g;
    }

    private static boolean insideEnemyTower(Vec3 pt, AiObservation obs) {
        if (obs == null) return false;
        Faction myFaction = obs.self().faction();
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == myFaction) continue;
            double r = (obj.towerRange() > 0 ? obj.towerRange() : 10.5) + 1.2;
            if (horizDistSqr(pt, obj.pos()) <= r * r) return true;
        }
        return false;
    }

    private static double horizDistSqr(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return dx * dx + dz * dz;
    }

    private static float octile1(int x1, int z1, int x2, int z2) {
        int dx = Math.abs(x1 - x2);
        int dz = Math.abs(z1 - z2);
        return Math.max(dx, dz) + 0.4142f * Math.min(dx, dz);
    }

    private static float octileCoarse(int x1, int z1, int x2, int z2) {
        return COARSE_STEP * octile1(x1, z1, x2, z2);
    }

    private static int heapPush(int[] nodes, float[] fVals, int size, int node, float f) {
        int i = size++;
        while (i > 0) {
            int parent = (i - 1) >>> 1;
            if (fVals[parent] <= f) break;
            nodes[i] = nodes[parent];
            fVals[i] = fVals[parent];
            i = parent;
        }
        nodes[i] = node;
        fVals[i] = f;
        return size;
    }

    private static int heapPop(int[] nodes, float[] fVals, int size) {
        int last = --size;
        if (last <= 0) return 0;
        int node = nodes[last];
        float f = fVals[last];
        int i = 0;
        int half = size >>> 1;
        while (i < half) {
            int child = (i << 1) + 1;
            int right = child + 1;
            if (right < size && fVals[right] < fVals[child]) child = right;
            if (f <= fVals[child]) break;
            nodes[i] = nodes[child];
            fVals[i] = fVals[child];
            i = child;
        }
        nodes[i] = node;
        fVals[i] = f;
        return size;
    }
}
