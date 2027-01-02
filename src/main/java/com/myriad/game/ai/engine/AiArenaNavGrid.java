package com.myriad.game.ai.engine;

import com.myriad.game.Faction;
import com.myriad.game.arena.CloudforgeLayout;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneSystem;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.AABB;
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
    // A player needs several ticks to land before climbing the next full block.
    // A short flat bypass beats repeated jumps, but a wide hill still merits crossing.
    private static final float JUMP_COST = 1.4f;
    private static final int MAX_SPAN_X = 360;
    private static final int MAX_SPAN_Z = 300;
    private static final short UNWALKABLE = Short.MIN_VALUE;
    /** Vanilla WalkNodeEvaluator.DEFAULT_MOB_JUMP_HEIGHT = 1.125b (18/16 blocks); blocks 1.5b slabs & 1.44b lanterns. */
    static final int MAX_STEP_UP_16 = 18;
    /** Max safe drop = 2.5b (40/16 blocks). */
    static final int MAX_STEP_DOWN_16 = 40;
    /** Minimum player standing/jumping headroom = 1.875b (30/16 blocks; player height is 1.8b). */
    static final int PLAYER_HEADROOM_16 = 30;
    /** Exact player AABB half-width (0.30) + small clearance margin for C-space verification. */
    static final double PLAYER_HALF_WIDTH = 0.302;
    /** Swept corridor half-width (0.33b) guaranteeing 0.60b-wide bodies never graze solid corners. */
    static final double SWEPT_CORRIDOR_HALF_WIDTH = 0.33;
    private static final int MAX_CACHED_FLOW_FIELDS = 16;
    private static final int MAX_PENDING_FIELDS = 8;

    static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};
    private static final float[] FINE_BASE_COST = {1.0f, 1.0f, 1.0f, 1.0f, 1.414f, 1.414f, 1.414f, 1.414f};
    private static final float[] COARSE_BASE_COST = {4.0f, 4.0f, 4.0f, 4.0f, 5.657f, 5.657f, 5.657f, 5.657f};

    private static final long PREPARE_BUDGET_NS = 3_000_000L;
    private static final long PLAY_BUDGET_NS = 350_000L;
    private static final int[] Y_ORDER = {0, -1, 1, 2, -2, 3, -3, 4, -4, 5, -5, 6, -6, 7, 8, 9, 10};

    // Only the server thread advances a bake. The old graph remains usable throughout a refresh.
    private static AiArenaNavGrid active;
    private static AiArenaNavGrid pending;
    private static ThreadPoolExecutor flowWorker;
    private static long lastSlice = Long.MIN_VALUE;
    private static ResourceKey<Level> warmingDimension;
    private static int builds;
    private static int playSlices;

    private enum Pass { SURFACE, CARDINAL, DIAGONAL, COMPONENTS, ANCHORS, PORTALS, DONE }
    private Pass pass = Pass.SURFACE;
    private int offset;
    private int queueHead;
    private int queueTail;
    private short component;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final BitSet missingChunks = new BitSet();
    private final BitSet deferredEdges = new BitSet();
    private BitSet scanChunks;
    private final int chunksWide;
    private long lastProbe;
    private long lastMissingTick = Long.MIN_VALUE;
    private boolean occupiedChunkReady;
    private boolean gatesChanged;
    private boolean cloudforge;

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

    // Reusable A* scratch buffers belong exclusively to the server thread.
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

    // Only the server owns the futures and LRU. A ready field is always scoped to this graph.
    private FlowSearch flowSearch;
    private final Map<Integer, FutureTask<FlowField>> flowJobs = new LinkedHashMap<>();
    // Subset of flowJobs. Reserve each target's place before rate limiting so a later
    // seat needn't win the race to submit again on the next tick.
    private final ArrayDeque<FutureTask<FlowField>> waitingFields = new ArrayDeque<>(MAX_PENDING_FIELDS);
    private long nextFieldTick = Long.MIN_VALUE;
    private final Map<Integer, FlowField> flowFields = new LinkedHashMap<>(24, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, FlowField> eldest) {
            return size() > MAX_CACHED_FLOW_FIELDS;
        }
    };

    private long builtAtTick;
    private static final int LANE_RETURN = -2;
    private int nextSite;
    private long warmAfter;
    private boolean laneQueued;
    private List<MonsterManager.SpawnPointInfo> sites;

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
        this.chunksWide = ((minX + fineW - 1) >> 4) - (minX >> 4) + 1;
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
        if (warmingDimension != null && Boolean.getBoolean("myriad.combatTests")) {
            System.out.println("[ai-grid] builds=" + builds + " playSlices=" + playSlices);
        }
        if (active != null) active.retireFields();
        if (flowWorker != null) {
            flowWorker.shutdownNow();
            flowWorker = null;
        }
        builds = playSlices = 0;
        active = null;
        pending = null;
        lastSlice = Long.MIN_VALUE;
        warmingDimension = null;
    }

    public static AiArenaNavGrid active() {
        return active;
    }

    /** Opening a pass only adds edges. Keep the old routes until a budgeted replacement is published.
     * Closing or restoring can remove edges, so a path across a former opening must not survive it. */
    public static void cloudforgeChanged(ServerLevel level, boolean restoring) {
        if (pending != null && pending.cloudforge && pending.dimension.equals(level.dimension())) pending = null;
        if (active == null || !active.cloudforge || !active.dimension.equals(level.dimension())) return;
        if (restoring) clear();
        else active.gatesChanged = true;
    }

    /** Sky City stairs occupy ground X/Z footprints after ARRIVAL. Refresh the active ground graph
     * without clearing it so ground AIs immediately route around stair steps instead of climbing them. */
    public static void skyTerrainChanged(ServerLevel level) {
        if (level == null) return;
        if (pending != null && pending.dimension.equals(level.dimension())) pending = null;
        if (active != null && active.dimension.equals(level.dimension())) active.gatesChanged = true;
    }

    /** Spend a bounded one-shot slice at PLAYING start so AIs leave fountain immediately on tick 1. */
    public static void finishWarmup(ServerLevel level, long now) {
        if (level == null) return;
        if (active != null && active.dimension.equals(level.dimension()) && !active.gatesChanged) return;
        if (!level.dimension().equals(warmingDimension)) {
            clear();
            warmingDimension = level.dimension();
            worker().prestartCoreThread();
        }
        lastSlice = Long.MIN_VALUE;
        advance(level, null, now, 25_000_000L);
    }

    /** Called during spawn preparation. No world access leaves the server thread. */
    public static void prewarm(ServerLevel level, long now) {
        if (level == null) return;
        if (!level.dimension().equals(warmingDimension)) {
            clear();
            warmingDimension = level.dimension();
            worker().prestartCoreThread();
        }
        advance(level, null, now, PREPARE_BUDGET_NS);
    }

    /** Synchronous entry point for stand-alone geometry queries, sharing every pass with live play. */
    public static AiArenaNavGrid ensureReady(ServerLevel level, AiObservation obs, long now) {
        if (level == null || obs == null) return null;
        if (active != null && active.dimension.equals(level.dimension())
                && !active.gatesChanged && now - active.builtAtTick < 24_000L && active.coversObservation(obs)) return active;
        var grid = allocate(level, obs);
        if (grid == null) return null;
        while (grid.pass != Pass.DONE) grid.batch(level);
        publish(grid, now);
        return grid;
    }

    /** One shared slice across all seats. An incomplete graph is never used for movement. */
    static AiArenaNavGrid forNavigation(ServerLevel level, AiObservation obs, long now, boolean allowReplan) {
        if (level.dimension().equals(warmingDimension)) {
            if (allowReplan || active == null) advance(level, obs, now, active == null ? PREPARE_BUDGET_NS : PLAY_BUDGET_NS);
        } else if (allowReplan) {
            return ensureReady(level, obs, now);
        }
        if (active == null || !active.dimension.equals(level.dimension())) return null;
        return active.hasSeatTerrain(level, obs.self().pos(), now) ? active : null;
    }

    private boolean hasSeatTerrain(ServerLevel level, Vec3 pos, long now) {
        if (contains(pos)) {
            int x = Mth.floor(pos.x), z = Mth.floor(pos.z);
            if (!missingChunks.get(chunkIndex(x, z))) return true;
            // Another seat may have spent the global probe on a different edge. Check
            // only the chunk already occupied by this seat, never a neighboring chunk.
            if (pending == null && !occupiedChunkReady && level.getChunkSource().getChunkNow(x >> 4, z >> 4) != null) {
                occupiedChunkReady = true;
            }
        }
        lastMissingTick = now;
        return false;
    }

    /** A settled seat may spend the usual shared play slice on an unfinished bake.
     * Never invoke the synchronous geometry query from the idle path. */
    static void advanceWhileHolding(ServerLevel level, AiObservation obs, long now) {
        if (warmingDimension != null && warmingDimension.equals(level.dimension())
                && (pending != null || active != null && !active.missingChunks.isEmpty())) {
            if (active != null) active.hasSeatTerrain(level, obs.self().pos(), now);
            advance(level, obs, now, PLAY_BUDGET_NS);
        }
    }

    private static void advance(ServerLevel level, AiObservation obs, long now, long budget) {
        if (lastSlice == now) return;
        long start = System.nanoTime();
        if (active != null) {
            active.collectFlowFields(now);
            if (pending == null && obs != null && !obs.scouting().brushes().isEmpty())
                active.warmObjectives(obs.arena().laneWaypoints(), now);
            // Keep the full slice for spawn, the initial bake and any seat lacking terrain,
            // even if that seat comes last and another player advances the next shared slice.
            if (obs != null && active.lastMissingTick < now - 1L) {
                budget -= 100_000L * AiSchedulerBudget.pressureLevel();
            }
        }
        if (pending == null) {
            if (active != null && now - active.builtAtTick < 24_000L
                    && (obs == null || active.coversObservation(obs))) {
                if (!active.newTerrain(level, obs, now)) return;
                pending = active.extend();
            } else {
                pending = allocate(level, obs);
                if (pending == null) return;
            }
        }
        lastSlice = now;
        if (obs != null) playSlices++;
        for (int i = 0; i < 128 && System.nanoTime() - start < budget; i++) {
            pending.batch(level);
            if (pending.pass == Pass.DONE) {
                publish(pending, now);
                break;
            }
        }
    }

    private static void publish(AiArenaNavGrid grid, long now) {
        builds++;
        grid.builtAtTick = now;
        grid.lastProbe = now;
        grid.scanChunks = null;
        if (active != null) active.retireFields();
        // Subsequent terrain extensions bake into new arrays. These are read-only from now on.
        grid.flowSearch = new FlowSearch(grid.fineW, grid.fineSurf16, grid.fineDirMask, grid.fineClearance);
        active = grid;
        pending = null;
    }

    private int chunkIndex(int x, int z) {
        return ((z >> 4) - (minZ >> 4)) * chunksWide + (x >> 4) - (minX >> 4);
    }

    /** A ticket can precede a FULL chunk. Ignore transient view-distance changes in the
     * 24-block margin unless a player is actually approaching the corresponding edge. */
    private boolean newTerrain(ServerLevel level, AiObservation obs, long now) {
        if (occupiedChunkReady || gatesChanged) return true;
        if (missingChunks.isEmpty() || now - lastProbe < 20L) return false;
        lastProbe = now;
        for (int i = missingChunks.nextSetBit(0); i >= 0; i = missingChunks.nextSetBit(i + 1)) {
            int cx = (minX >> 4) + i % chunksWide;
            int cz = (minZ >> 4) + i / chunksWide;
            int x = cx << 4, z = cz << 4;
            if (obs != null && (x + 15 < minX + 24 || x >= minX + fineW - 24
                    || z + 15 < minZ + 24 || z >= minZ + fineH - 24)
                    && (Math.abs(obs.self().pos().x - x - 8) > 24 || Math.abs(obs.self().pos().z - z - 8) > 24)) continue;
            if (level.getChunkSource().getChunkNow(cx, cz) != null) return true;
        }
        return false;
    }

    /** Extend the known static terrain monotonically. A distant chunk that falls out of view
     * during a refresh must not appear new again each time a player walks back toward it. */
    private AiArenaNavGrid extend() {
        var next = new AiArenaNavGrid(dimension, minX, minZ, fineW, fineH, refY);
        next.cloudforge = cloudforge;
        next.scanChunks = missingChunks;
        next.deferredEdges.or(deferredEdges);
        if (gatesChanged) {
            // A previously closed gate was not a walking surface, even if the roof was flat.
            for (var gate : CloudforgeLayout.GATES) {
                for (var p : BlockPos.betweenClosed(gate.offset(-2, 0, -1), gate.offset(2, 0, 1))) {
                    int index = fineIndexAt(Vec3.atBottomCenterOf(p));
                    if (index >= 0 && fineSurf16[index] == UNWALKABLE) next.deferredEdges.set(index);
                }
            }
        }
        System.arraycopy(fineSurf16, 0, next.fineSurf16, 0, fineSurf16.length);
        System.arraycopy(fineHead16, 0, next.fineHead16, 0, fineHead16.length);
        return next;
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

    private static AiArenaNavGrid allocate(ServerLevel level, AiObservation obs) {
        double loX = Double.POSITIVE_INFINITY, hiX = Double.NEGATIVE_INFINITY;
        double loZ = Double.POSITIVE_INFINITY, hiZ = Double.NEGATIVE_INFINITY;
        double sumY = 0.0;
        int ySamples = 0;

        List<Vec3> anchors = new ArrayList<>();
        // Seats and combatants do not exist yet at the start of a draft. The layout and the
        // configured camp sites are already fixed. Never inspect hidden live occupants here.
        if (com.myriad.game.duel.Duels.active()) {
            var center = com.myriad.game.duel.DuelArena.center();
            int edge = com.myriad.game.duel.DuelArena.RADIUS + 2;
            return new AiArenaNavGrid(level.dimension(), Mth.floor(center.x) - edge,
                    Mth.floor(center.z) - edge, 2 * edge + 1, 2 * edge + 1, Mth.floor(center.y));
        }
        if (obs == null) {
            for (Faction side : List.of(Faction.GUARDIAN, Faction.DESTRUCTION)) {
                BlockPos base = LaneSystem.respawnPoint(side);
                if (base == null) return null;
                anchors.add(Vec3.atBottomCenterOf(base));
                BlockPos crystal = LaneSystem.crystalPoint(side);
                if (crystal != null) anchors.add(Vec3.atBottomCenterOf(crystal));
                for (int tier = 1; tier <= 3; tier++) {
                    BlockPos tower = LaneSystem.towerPoint(side, LaneSystem.Lane.MID, tier);
                    if (tower != null) anchors.add(Vec3.atBottomCenterOf(tower));
                }
            }
            for (var p : LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.GUARDIAN)) {
                anchors.add(Vec3.atBottomCenterOf(p));
            }
            for (var p : MonsterManager.spawnPointInfos()) anchors.add(Vec3.atBottomCenterOf(p.pos()));
        } else {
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
        }
        if (anchors.isEmpty()) return null;
        if (MapSystem.configured()) {
            Vec3 reference = anchors.getFirst();
            for (int slot = 1; slot <= MapSystem.CORNER_COUNT; slot++) {
                BlockPos corner = MapSystem.corner(slot);
                if (corner == null) continue;
                Vec3 point = Vec3.atBottomCenterOf(corner);
                if (horizDistSqr(point, reference) <= 320.0 * 320.0) anchors.add(point);
            }
        }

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
        int refY = (int) Math.round(sumY / ySamples);
        var grid = new AiArenaNavGrid(level.dimension(), minX, minZ, fineW, fineH, refY);
        grid.cloudforge = MatchArena.cloudforge() && MatchArena.isArenaLevel(level);
        return grid;
    }

    /** Keep each indivisible batch small, especially collision sweeps and portal searches. */
    private void batch(ServerLevel level) {
        int limit = fineSurf16.length;
        int batchSize = switch (pass) {
            case SURFACE -> 32;
            case CARDINAL, DIAGONAL, ANCHORS -> 96;
            case PORTALS -> 4;
            case COMPONENTS, DONE -> 0;
        };
        if (pass == Pass.ANCHORS || pass == Pass.PORTALS) limit = coarseAnchorFine.length;
        int end = Math.min(limit, offset + batchSize);
        switch (pass) {
            case SURFACE -> scanSurface(level, end);
            case CARDINAL -> linkCardinal(level, end);
            case DIAGONAL -> linkDiagonal(level, end);
            case COMPONENTS -> {
                if (!labelComponents(256)) return;
                end = limit;
            }
            case ANCHORS -> chooseAnchors(end);
            case PORTALS -> connectPortals(end);
            case DONE -> { return; }
        }
        if (end == limit) {
            offset = 0;
            pass = Pass.values()[pass.ordinal() + 1];
        } else {
            offset = end;
        }
    }

    private void scanSurface(ServerLevel level, int end) {
        // Tag membership is stable during a single synchronous scan, not across data reloads.
        var barriers = new java.util.IdentityHashMap<BlockState, Boolean>();
        for (int idx = offset; idx < end; idx++) {
            int wx = minX + idx % fineW;
            int wz = minZ + idx / fineW;
            int chunk = chunkIndex(wx, wz);
            boolean deferred = deferredEdges.get(idx);
            if (scanChunks != null && !scanChunks.get(chunk) && !deferred) continue;
            var column = level.getChunkSource().getChunkNow(wx >> 4, wz >> 4);
            if (column == null) {
                missingChunks.set(chunk);
                continue;
            }
            if (deferred) deferredEdges.clear(idx);
            short surf16;
            if (cloudforge) {
                double floor = CloudforgeLayout.floorY(wx, wz);
                if (!Double.isFinite(floor)) continue;
                surf16 = standableSurface16(level, column, barriers, cursor, wx, Mth.floor(floor), wz);
                if (surf16 != floor * 16) continue;
            } else {
                surf16 = findStandableSurface16(level, column, barriers, cursor, wx, wz, refY, Y_ORDER);
            }
            if (surf16 == UNWALKABLE) continue;
            int head16 = computeHeadroom16(level, column, cursor, wx, surf16, wz);
            if (head16 < PLAYER_HEADROOM_16) continue;
            if (head16 < 44 || (surf16 & 15) != 0) {
                if (!loaded(level, wx - 1, wz - 1, wx + 1, wz + 1)) {
                    // The surface's own chunk is present. Its slab or low ceiling
                    // still needs a collision check once the neighbor arrives.
                    deferredEdges.set(idx);
                    continue;
                }
                if (!level.noBlockCollision(null, playerBoxAt(wx + 0.5, surf16 / 16.0, wz + 0.5, PLAYER_HALF_WIDTH, 1.80), true)) continue;
            }
            fineSurf16[idx] = surf16;
            fineHead16[idx] = (byte) Math.min(64, head16);
        }
    }

    private void linkCardinal(ServerLevel level, int end) {
        for (int idx = offset; idx < end; idx++) {
            int fx = idx % fineW, fz = idx / fineW;
            int wx = minX + fx, wz = minZ + fz;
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
                int nHead = fineHead16[nidx] & 0xFF;
                if (!canStepCardinal(cs, cHead, ns, nHead)) continue;
                if ((cs != ns || cHead < 44 || nHead < 44)
                        && !isStepPhysicsClear(level, wx, cs, wz, minX + nx, ns, minZ + nz)) {
                    continue;
                }
                mask |= (1 << d);
                // Count ALL 3D-passable neighbors (including +-1b open hillsides!), decoupled from flat-only!
                passableOpen++;
            }
            fineDirMask[idx] = (byte) mask;
            fineClearance[idx] = (byte) passableOpen;
        }
    }

    private void linkDiagonal(ServerLevel level, int end) {
        for (int idx = offset; idx < end; idx++) {
            int fx = idx % fineW, fz = idx / fineW;
            int wx = minX + fx, wz = minZ + fz;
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
                int nHead = fineHead16[nidx] & 0xFF;
                if (!canStepCardinal(cs, cHead, ns, nHead)) continue;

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
                // Forbid diagonal grazing past a raised step corner (>0.56b higher) or uneven step-up corner!
                if (fineSurf16[aIdx] > maxSurf + 9 || fineSurf16[bIdx] > maxSurf + 9) continue;
                if (ns > cs + 8 && (fineSurf16[aIdx] < cs - 8 || fineSurf16[bIdx] < cs - 8)) continue;
                if ((cs != ns || fineSurf16[aIdx] != cs || fineSurf16[bIdx] != cs
                        || cHead < 44 || nHead < 44 || (fineClearance[idx] & 0xFF) < 4)
                        && !isStepPhysicsClear(level, wx, cs, wz, minX + nx, ns, minZ + nz)) {
                    continue;
                }

                mask |= (1 << d);
                clear++;
            }
            fineDirMask[idx] = (byte) mask;
            fineClearance[idx] = (byte) clear;
        }
    }

    /** A single room can span the entire arena. Resume even in the middle of its flood fill. */
    private boolean labelComponents(int work) {
        while (work-- > 0) {
            if (queueHead == queueTail) {
                if (offset == fineSurf16.length || component == Short.MAX_VALUE - 1) return true;
                int next = offset++;
                if (fineSurf16[next] == UNWALKABLE || fineComp[next] != 0) continue;
                fineComp[next] = ++component;
                queueHead = 0;
                queueTail = 1;
                fineHeapNodes[0] = next;
                continue;
            }
            int cur = fineHeapNodes[queueHead++];
            int mask = fineDirMask[cur] & 0xFF;
            for (int d = 0; d < 4; d++) {
                if ((mask & (1 << d)) == 0) continue;
                int next = cur + DZ[d] * fineW + DX[d];
                if (fineComp[next] != 0 || (fineDirMask[next] & (1 << (d ^ 1))) == 0) continue;
                fineComp[next] = component;
                fineHeapNodes[queueTail++] = next;
            }
        }
        return false;
    }

    private void chooseAnchors(int end) {
        int ref16 = refY * 16;
        for (int cidx = offset; cidx < end; cidx++) {
            int cx = cidx % coarseW, cz = cidx / coarseW;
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

    private void connectPortals(int end) {
        for (int cidx = offset; cidx < end; cidx++) {
            int cx = cidx % coarseW, cz = cidx / coarseW;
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

    static boolean loaded(ServerLevel level, int x0, int z0, int x1, int z1) {
        for (int z = z0 >> 4; z <= z1 >> 4; z++) {
            for (int x = x0 >> 4; x <= x1 >> 4; x++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    /** Exact Minecraft player bounding box (0.60w x 1.80h) with configurable half-width. */
    public static AABB playerBoxAt(double cx, double feetY, double cz, double halfWidth, double height) {
        return new AABB(cx - halfWidth, feetY + 0.02, cz - halfWidth,
                cx + halfWidth, feetY + height, cz + halfWidth);
    }

    /**
     * Authoritative Minecraft block-collision sweep between two adjacent tiles at {@code max(cs, ns)}.
     * Uses {@code level.noBlockCollision} (ignoring entities) so pillars, lanterns, bamboo, walls,
     * stairs, slabs, and overhanging logs/leaves match real player physics 1:1.
     */
    private static boolean isStepPhysicsClear(
            ServerLevel level, int wx, short cs, int wz, int nwx, short ns, int nwz) {
        if (!loaded(level, Math.min(wx, nwx) - 1, Math.min(wz, nwz) - 1,
                Math.max(wx, nwx) + 1, Math.max(wz, nwz) + 1)) return false;
        double topSurf = Math.max(cs, ns) / 16.0;
        double midX = (wx + nwx) * 0.5 + 0.5;
        double midZ = (wz + nwz) * 0.5 + 0.5;
        if (!level.noBlockCollision(null, playerBoxAt(midX, topSurf, midZ, PLAYER_HALF_WIDTH, 1.80), true)) {
            return false;
        }
        if (ns > cs + 9
                && !level.noBlockCollision(null, playerBoxAt(wx + 0.5, topSurf, wz + 0.5, PLAYER_HALF_WIDTH, 1.80), true)) {
            return false;
        }
        return level.noBlockCollision(null, playerBoxAt(nwx + 0.5, topSurf, nwz + 0.5, PLAYER_HALF_WIDTH, 1.80), true);
    }

    /** Authoritative 3-point Minecraft block-collision sweep along a short straight escape segment. */
    public static boolean isPhysicsSweepClear(ServerLevel level, Vec3 from, Vec3 to) {
        if (level == null || from == null || to == null) return false;
        double topY = Math.max(from.y, to.y);
        for (int i = 1; i <= 3; i++) {
            double t = i / 3.0;
            double sx = Mth.lerp(t, from.x, to.x);
            double sz = Mth.lerp(t, from.z, to.z);
            if (!level.noBlockCollision(null, playerBoxAt(sx, topY, sz, PLAYER_HALF_WIDTH, 1.80), true)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Exact bidirectional 3D headroom step test (vanilla Minecraft AABB physics!):
     * When stepping horizontally between {@code cur} and {@code next}, the player's vertical AABB
     * temporarily spans {@code [max(curSurf, nextSurf), max(curSurf, nextSurf) + 1.80]} across BOTH
     * columns. Checking ONLY upward steps ({@code rise > 0}) misses stepping DOWN from a raised tile
     * into a lower tile that has a low tree branch / log / leaf overhang at {@code curSurf + 1.0}
     * (e.g. (65, 22) y=83 -> (65, 21) y=82 with oak_log at y=84!).
     */
    private static boolean canStepCardinal(short curSurf16, int curHead16, short nextSurf16, int nextHead16) {
        if (nextSurf16 == UNWALKABLE) return false;
        int rise = nextSurf16 - curSurf16;
        if (rise > MAX_STEP_UP_16) return false;
        if (-rise > MAX_STEP_DOWN_16) return false;
        int maxSurf = Math.max(curSurf16, nextSurf16);
        if (curSurf16 + curHead16 < maxSurf + PLAYER_HEADROOM_16) return false;
        if (nextSurf16 + nextHead16 < maxSurf + PLAYER_HEADROOM_16) return false;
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
            ServerLevel level, BlockGetter column, Map<BlockState, Boolean> barriers,
            BlockPos.MutableBlockPos pos, int wx, int wz, int refY, int[] yOrder) {
        for (int by = refY; by <= refY + 4; by++) {
            if (column.getBlockState(pos.set(wx, by, wz)).is(Blocks.BARRIER)) return UNWALKABLE;
        }
        for (int dy : yOrder) {
            int y = refY + dy;
            short surf16 = standableSurface16(level, column, barriers, pos, wx, y, wz);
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
        return standableSurface16(level, level, null, pos, x, feetY, z);
    }

    private static boolean isSkyRealmBlock(ServerLevel level, BlockPos pos) {
        return pos.getY() <= 93
                && (com.myriad.game.realm.SkyCity.active(level) != null
                    || com.myriad.game.realm.SkyGarden.activeFerry(level) != null
                    || com.myriad.game.GameManager.skyBattle() != null)
                && com.myriad.game.realm.RealmTerrain.supports(level, pos);
    }

    private static short standableSurface16(ServerLevel level, BlockGetter column, Map<BlockState, Boolean> barriers,
                                            BlockPos.MutableBlockPos pos, int x, int feetY, int z) {
        BlockState atFeet = column.getBlockState(pos.set(x, feetY, z));
        if (atFeet.is(Blocks.BARRIER) || !atFeet.getFluidState().isEmpty()
                || tall(atFeet, barriers) || atFeet.is(BlockTags.LEAVES)
                || isSkyRealmBlock(level, pos)) {
            return UNWALKABLE;
        }
        BlockState atHead = column.getBlockState(pos.set(x, feetY + 1, z));
        if (!atHead.getCollisionShape(level, pos).isEmpty() || !atHead.getFluidState().isEmpty()) {
            return UNWALKABLE;
        }

        var feetShape = atFeet.getCollisionShape(level, pos.set(x, feetY, z));
        if (feetShape.isEmpty()) {
            BlockState below = column.getBlockState(pos.set(x, feetY - 1, z));
            if (below.is(Blocks.BARRIER) || !below.getFluidState().isEmpty()
                    || below.is(BlockTags.LEAVES) || tall(below, barriers)
                    || isSkyRealmBlock(level, pos)) {
                return UNWALKABLE;
            }
            var belowShape = below.getCollisionShape(level, pos);
            if (belowShape.isEmpty()) return UNWALKABLE;
            double belowMaxY = belowShape.max(Direction.Axis.Y);
            if (belowMaxY < 0.875 || belowMaxY > 1.01) return UNWALKABLE;
            double spanX = belowShape.max(Direction.Axis.X) - belowShape.min(Direction.Axis.X);
            double spanZ = belowShape.max(Direction.Axis.Z) - belowShape.min(Direction.Axis.Z);
            if (spanX < 0.55 || spanZ < 0.55) return UNWALKABLE;
            if (isWallEmbeddedPost(level, barriers, pos, x, feetY - 1, z)) return UNWALKABLE;
            return (short) (feetY * 16);
        }
        double maxY = feetShape.max(Direction.Axis.Y);
        if (maxY <= 0.625) {
            double spanX = feetShape.max(Direction.Axis.X) - feetShape.min(Direction.Axis.X);
            double spanZ = feetShape.max(Direction.Axis.Z) - feetShape.min(Direction.Axis.Z);
            if (spanX < 0.55 || spanZ < 0.55) return UNWALKABLE;
            if (isWallEmbeddedPost(level, barriers, pos, x, feetY - 1, z)) return UNWALKABLE;
            return (short) (feetY * 16 + Math.round(maxY * 16.0));
        }
        return UNWALKABLE;
    }

    /** Computes exact vertical headroom (in 1/16ths of a block) above {@code surf16} up to +4 blocks. */
    static int computeHeadroom16(ServerLevel level, BlockPos.MutableBlockPos pos, int x, short surf16, int z) {
        return computeHeadroom16(level, level, pos, x, surf16, z);
    }

    private static int computeHeadroom16(ServerLevel level, BlockGetter column, BlockPos.MutableBlockPos pos,
                                         int x, short surf16, int z) {
        double surfY = surf16 / 16.0;
        int startY = Math.floorDiv(surf16, 16) + 1;
        for (int y = startY; y <= startY + 3; y++) {
            BlockState state = column.getBlockState(pos.set(x, y, z));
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

    private static boolean tall(BlockState state, Map<BlockState, Boolean> barriers) {
        return barriers == null ? isTallBarrierBlock(state)
                : barriers.computeIfAbsent(state, AiArenaNavGrid::isTallBarrierBlock);
    }

    private static boolean isWallEmbeddedPost(ServerLevel level, Map<BlockState, Boolean> barriers,
                                               BlockPos.MutableBlockPos pos, int x, int y, int z) {
        int wallNeighbors = 0;
        for (int d = 0; d < 4; d++) {
            int nx = x + DX[d], nz = z + DZ[d];
            pos.set(nx, y, nz);
            // Only the center chunk is known loaded. Level.getBlockState would otherwise
            // load/generate the next chunk synchronously as the grid scan advances.
            if (((nx >> 4) != (x >> 4) || (nz >> 4) != (z >> 4)) && level.getChunkSource().getChunkNow(nx >> 4, nz >> 4) == null) continue;
            if (tall(level.getBlockState(pos), barriers) && ++wallNeighbors == 2) return true;
        }
        return false;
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
        return blockingBarrier(from, to, obs, pad) != null;
    }

    static AiObservation.BarrierView blockingBarrier(Vec3 from, Vec3 to, AiObservation obs, double pad) {
        if (from == null || to == null || obs == null || obs.visibleBarriers().isEmpty()) return null;
        for (var b : obs.visibleBarriers()) {
            if (b.friendly()) continue;
            Vec3 fwd = b.normal().multiply(1, 0, 1);
            double len = fwd.length();
            if (len < 1.0E-4) {
                double r = b.halfWidth() + pad;
                if (horizDistSqr(from.lerp(to, .5), b.center()) <= r * r || horizDistSqr(to, b.center()) <= r * r) return b;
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
            if (span != null) return b;
        }
        return null;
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

    /** Short trips use fine A*. Long trips can reuse a shared field, with a coarse
     * portal route while it builds. The follower still validates each local segment. */
    public List<Vec3> planMacroPath(Vec3 start, Vec3 goal, AiObservation obs, boolean avoidEnemyTowers) {
        return planMacroPath(start, goal, obs, avoidEnemyTowers, null, 0L);
    }

    public List<Vec3> planMacroPath(
            Vec3 start, Vec3 goal, AiObservation obs, boolean avoidEnemyTowers,
            Map<Integer, Long> tempBlocked, long now) {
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

        // 1. Short/medium range (<= 26b): exact 1-block Fine A* with full Ice Wall OBB, online blocked-tile
        // repair, and tower avoidance! Require TRUE 3D reach (both XZ AND Y!) — NEVER accept a cliff-base
        // dead-end directly below a 2-block-tall ledge!
        if (straightDist <= 26.0) {
            Vec3 goalCenter = fineCenter(goalIdx);
            List<Vec3> fine = planFinePathInternal(startIdx, goalIdx, goal, obs, avoidEnemyTowers, tempBlocked, now, 600);
            if (!fine.isEmpty()
                    && horizDistSqr(fine.getLast(), goalCenter) <= 2.25
                    && Math.abs(fine.getLast().y - goalCenter.y) <= 0.85) {
                return fine;
            }
        }

        // 2. Strategic landmark / long-range Flow Field (O(1) lookup, mathematically optimal around chasms!),
        // automatically splicing local Fine A* detours around hostile Ice Walls OR online blocked tiles!
        int landmarkIdx = resolveStaticLandmarkFineIdx(goal, obs, startComp);
        if (landmarkIdx >= 0) {
            List<Vec3> ffPath = extractFlowFieldPath(startIdx, landmarkIdx, obs, avoidEnemyTowers, tempBlocked, now, 260);
            if (!ffPath.isEmpty()) return ffPath;
        }

        // 3. Route through the coarse portals without waiting on a field miss.
        List<Vec3> coarse = planCoarsePath(startIdx, goalIdx, goal, obs, avoidEnemyTowers, tempBlocked, now);
        if (!coarse.isEmpty()) return coarse;

        // 4. A narrow entrance may have no coarse portal. Request the exact tile once.
        // An empty result lets the follower retain a useful route or run its bounded local
        // search immediately. A synthetic waypoint at our feet would stall until cooldown.
        if (goalIdx != landmarkIdx && fineComp[startIdx] != 0 && fineComp[startIdx] == fineComp[goalIdx]) {
            return extractFlowFieldPath(startIdx, goalIdx, obs, avoidEnemyTowers, tempBlocked, now, 260);
        }
        return List.of();
    }

    /**
     * Exact zero-BlockState 1-block Fine A* over pre-validated {@code fineDirMask}, honoring exact
     * hostile {@code IceBarriers} OBB obstacles, online blocked-tile repair, enemy tower rings, and flat roads.
     */
    public List<Vec3> planFinePath(Vec3 start, Vec3 goal, AiObservation obs, boolean avoidEnemyTowers, int maxNodes) {
        return planFinePath(start, goal, obs, avoidEnemyTowers, null, 0L, maxNodes);
    }

    public List<Vec3> planFinePath(
            Vec3 start, Vec3 goal, AiObservation obs, boolean avoidEnemyTowers,
            Map<Integer, Long> tempBlocked, long now, int maxNodes) {
        return planFinePath(start, goal, obs, avoidEnemyTowers, tempBlocked, now, maxNodes, true);
    }

    List<Vec3> planFinePath(
            Vec3 start, Vec3 goal, AiObservation obs, boolean avoidEnemyTowers,
            Map<Integer, Long> tempBlocked, long now, int maxNodes, boolean allowEscalation) {
        if (start == null || goal == null) return List.of();
        int startIdx = findNearestWalkableFine(start, 3, (short) 0);
        if (startIdx < 0) return List.of();
        short startComp = fineComp[startIdx];
        int goalIdx = findNearestWalkableFine(goal, 5, startComp);
        if (goalIdx < 0) return List.of();
        if (startIdx == goalIdx) {
            return List.of(reachableEndpoint(goalIdx, goal, obs, avoidEnemyTowers, tempBlocked, now));
        }
        List<Vec3> fine = planFinePathInternal(startIdx, goalIdx, goal, obs, avoidEnemyTowers, tempBlocked, now, maxNodes);
        // The macro planner may already have exhausted the portals for this destination.
        if (!allowEscalation) return fine;
        Vec3 goalCenter = fineCenter(goalIdx);
        boolean reached3D = !fine.isEmpty()
                && horizDistSqr(fine.getLast(), goalCenter) <= 2.25
                && Math.abs(fine.getLast().y - goalCenter.y) <= 0.85;
        if (reached3D) {
            return fine;
        }
        // Fine A* hit maxNodes on a wide wall/2-block cliff/chasm without reaching goalIdx -> NEVER return
        // a dead-end path pressed against the cliff wall! Escalate to unbounded Coarse A* / Flow Field!
        if (startComp != 0 && startComp == fineComp[goalIdx]) {
            List<Vec3> coarse = planCoarsePath(startIdx, goalIdx, goal, obs, avoidEnemyTowers, tempBlocked, now);
            if (!coarse.isEmpty()) {
                // A coarse edge may wind behind a wall. Hand only its verified prefix to
                // the follower, then ask for a fresh local route at the next turn.
                Vec3 from = start;
                int clear = 0;
                for (var waypoint : coarse) {
                    if (!hasSweptClearLine(from, waypoint, obs, avoidEnemyTowers, tempBlocked, now)) break;
                    from = waypoint;
                    if (++clear == 3) break;
                }
                return clear == 0 ? fine : coarse.subList(0, clear);
            }
            List<Vec3> ff = extractFlowFieldPath(startIdx, goalIdx, obs, avoidEnemyTowers, tempBlocked, now, 260);
            if (!ff.isEmpty()) return ff;
        }
        return fine;
    }

    private List<Vec3> planFinePathInternal(
            int startIdx, int goalIdx, Vec3 rawGoal, AiObservation obs, boolean avoidEnemyTowers,
            Map<Integer, Long> tempBlocked, long now, int maxNodes) {
        boolean hasHostileBarriers = obs != null && !obs.visibleBarriers().isEmpty();
        boolean checkTerritory = obs != null && obs.arena() != null;
        boolean hasTempBlocked = tempBlocked != null && !tempBlocked.isEmpty();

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
            // Weight vertical elevation error into bestIdx heuristic so truncated searches never prefer
            // a cliff-base tile directly underneath a 2-block-high ledge!
            float hCur = octile1(cx, cz, gx, gz) + Math.abs(fineSurf16[cur] - fineSurf16[goalIdx]) * 0.125f;
            if (hCur < bestH) {
                bestH = hCur;
                bestIdx = cur;
            }
            if (cur == goalIdx) {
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

                Vec3 nextPt = hasHostileBarriers ? fineCenter(next) : null;
                if (hasHostileBarriers && (isBlockedByHostileBarrier(nextPt, obs, 0.55)
                        || segmentHitsHostileBarrier(curPt, nextPt, obs, 0.50))) {
                    continue;
                }

                float cost = FINE_BASE_COST[d] + tileTraversalPenalty(curSurf, fineSurf16[next], fineClearance[next] & 0xFF);
                if (hasTempBlocked && isTempBlocked(next, tempBlocked, now)) {
                    cost += 35.0f;
                }
                if (checkTerritory) {
                    cost += AiTerritorySafety.navigationPenalty(
                            obs, minX + nx + 0.5, minZ + nz + 0.5, avoidEnemyTowers, false);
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

        List<Vec3> path = smoothFineSequence(startIdx, rev, obs, avoidEnemyTowers, tempBlocked, now);
        if (bestIdx == goalIdx && !path.isEmpty()) {
            path.set(path.size() - 1, reachableEndpoint(goalIdx, rawGoal, obs, avoidEnemyTowers, tempBlocked, now));
        }
        return path;
    }

    /**
     * Extracts waypoints from the cached O(1) full-map Dijkstra Flow Field for {@code targetIdx}.
     * Automatically splices a local 1-block Fine A* repair detour around hostile Ice Walls or
     * online-discovered collision tiles (D*-Lite style local repair)!
     */
    private List<Vec3> extractFlowFieldPath(
            int startIdx, int targetIdx, AiObservation obs, boolean rejectEnemyTowers,
            Map<Integer, Long> tempBlocked, long now, int maxSteps) {
        FlowField ff = requestFlowField(targetIdx, now);
        if (ff == null || ff.distSteps[startIdx] == Short.MAX_VALUE) return List.of();

        boolean hasBarriers = obs != null && !obs.visibleBarriers().isEmpty();
        boolean hasTempBlocked = tempBlocked != null && !tempBlocked.isEmpty();
        Vec3 startPt = fineCenter(startIdx);
        boolean startSafe = obs == null || !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, startPt);
        double startDepth = obs == null ? Double.NEGATIVE_INFINITY
                : AiTerritorySafety.depthBehindFrontEnemyTower(obs, startPt);
        List<Integer> seq = new ArrayList<>(Math.min(maxSteps, 64));
        int cur = startIdx;
        for (int step = 0; step < maxSteps && cur != targetIdx; step++) {
            int dir = ff.nextDir[cur];
            if (dir < 0 || dir >= 8) break;
            int nx = (cur % fineW) + DX[dir];
            int nz = (cur / fineW) + DZ[dir];
            if (nx < 0 || nx >= fineW || nz < 0 || nz >= fineH) break;
            int next = nz * fineW + nx;
            if (step < 14 && ((hasTempBlocked && isTempBlocked(next, tempBlocked, now))
                    || (hasBarriers && (isBlockedByHostileBarrier(fineCenter(next), obs, 0.55)
                        || segmentHitsHostileBarrier(fineCenter(cur), fineCenter(next), obs, 0.50))))) {
                // A new wall may seal this entire bridge. A partial repair that only
                // reaches its near face must not outrank a route over the other bridge.
                int detourTarget = advanceFlow(ff, next, 10);
                Vec3 end = fineCenter(detourTarget);
                var repair = planFinePathInternal(startIdx, detourTarget, end,
                        obs, rejectEnemyTowers, tempBlocked, now, 500);
                if (hasBarriers && (repair.isEmpty() || repair.getLast().distanceToSqr(end) > 2.25))
                    return List.of();
                return repair;
            }
            if (obs != null && step < 64 && (step < 16 || (step & 1) == 0)) {
                Vec3 nextPt = fineCenter(next);
                // Reject static flow fields that route through enemy fountain, behind alive enemy towers,
                // deeper behind enemy towers when escaping, or through hostile defense rings!
                if (AiTerritorySafety.isInEnemyFountainZone(obs, nextPt, 0.0)) return List.of();
                if (startSafe && AiTerritorySafety.isBehindFrontEnemyTower(obs, nextPt, 2.5)) return List.of();
                if (!startSafe && AiTerritorySafety.depthBehindFrontEnemyTower(obs, nextPt) > startDepth + 2.0) {
                    return List.of();
                }
                if (rejectEnemyTowers && AiTerritorySafety.isInsideEnemyDefenseRange(obs, nextPt, 1.2)) {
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
        return smoothFineSequence(startIdx, rev, obs, rejectEnemyTowers, tempBlocked, now);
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

    private static ThreadPoolExecutor worker() {
        if (flowWorker == null) {
            flowWorker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(MAX_PENDING_FIELDS),
                    Thread.ofPlatform().name("MYRIAD AI flow").daemon()
                            .inheritInheritableThreadLocals(false).factory());
            flowWorker.allowCoreThreadTimeOut(true);
        }
        return flowWorker;
    }

    private void retireFields() {
        // Only one published graph may submit jobs. Cancel the in-flight search and
        // release all queued terrain references, including on same-dimension refresh.
        for (var job : flowJobs.values()) job.cancel(true);
        if (flowWorker != null) flowWorker.getQueue().clear();
        flowJobs.clear();
        waitingFields.clear();
        flowFields.clear();
        flowSearch = null;
    }

    private void collectFlowFields(long now) {
        if (flowJobs.isEmpty()) return;
        var jobs = flowJobs.values().iterator();
        while (jobs.hasNext()) {
            var job = jobs.next();
            switch (job.state()) {
                case RUNNING -> { continue; }
                case SUCCESS -> {
                    FlowField field = job.resultNow();
                    if (field != null) flowFields.put(field.targetIdx, field);
                }
                case FAILED -> com.myriad.Myriad.LOGGER.warn("[ai] flow search failed", job.exceptionNow());
                case CANCELLED -> { }
            }
            jobs.remove();
        }
        if (!waitingFields.isEmpty()) dispatchFields(now);
    }

    private FlowField requestFlowField(int targetIdx, long now) {
        if (this != active || targetIdx < 0 || targetIdx >= fineSurf16.length
                || fineSurf16[targetIdx] == UNWALKABLE) return null;
        collectFlowFields(now);
        FlowField ready = flowFields.get(targetIdx);
        if (ready != null || flowJobs.containsKey(targetIdx) || flowJobs.size() >= MAX_PENDING_FIELDS) return ready;
        // The sole producer caps running + queued jobs at the queue capacity. A saturated
        // planner keeps its normal local fallback and may retry on the next route request.
        queueField(targetIdx, new int[] {targetIdx}, now);
        return null;
    }

    // Warm public, fixed terrain only. Give ordinary navigation priority over estimates.
    // A reverse field from the lane accounts for winding exits and one-way drops:
    // the cheapest walk OUT of a camp need not match the way into it.
    private void warmObjectives(List<Vec3> lane, long now) {
        if (now < warmAfter || !flowJobs.isEmpty() || AiSchedulerBudget.pressureLevel() != 0) return;
        if (sites == null) {
            var fixed = new ArrayList<>(MonsterManager.spawnPointInfos());
            fixed.removeIf(MonsterManager.SpawnPointInfo::largeRandom);
            fixed.sort(java.util.Comparator.comparing(MonsterManager.SpawnPointInfo::boss).reversed());
            sites = fixed;
        }
        if (!laneQueued && lane.size() >= 2) {
            laneQueued = true;
            warmAfter = now + 10;
            int[] sources = new int[192];
            int n = 0;
            for (int i = 1; i < lane.size() && n < sources.length; i++) {
                Vec3 a = lane.get(i - 1), b = lane.get(i);
                int steps = Math.clamp((int) Math.ceil(a.distanceTo(b) / 3), 1, 128);
                for (int j = 0; j <= steps && n < sources.length; j++) {
                    int idx = findNearestWalkableFine(a.lerp(b, (double) j / steps), 1, (short) 0);
                    if (idx >= 0 && (n == 0 || idx != sources[n - 1])) sources[n++] = idx;
                }
            }
            if (n != 0) queueField(LANE_RETURN, Arrays.copyOf(sources, n), now);
            return;
        }
        if (nextSite < sites.size() && nextSite < MAX_CACHED_FLOW_FIELDS - 1) {
            warmAfter = now + 10;
            var point = Vec3.atBottomCenterOf(sites.get(nextSite++).pos());
            int idx = findNearestWalkableFine(point, 2, (short) 0);
            if (idx >= 0) requestFlowField(idx, now);
        }
    }

    public double returnDistance(Vec3 from, double projection) {
        FlowField lane = flowFields.get(LANE_RETURN);
        if (lane == null) return projection;
        int idx = findNearestWalkableFine(from, 2, (short) 0);
        if (idx < 0) return projection;
        return lane.distSteps[idx] == Short.MAX_VALUE ? Double.POSITIVE_INFINITY
                : Math.max(projection, lane.distSteps[idx]);
    }

    private void queueField(int targetIdx, int[] sources, long now) {
        FlowSearch search = flowSearch;
        var task = new FutureTask<>(() -> search.compute(targetIdx, sources));
        flowJobs.put(targetIdx, task);
        waitingFields.addLast(task);
        dispatchFields(now);
    }

    private void dispatchFields(long now) {
        int pressure = AiSchedulerBudget.pressureLevel();
        if (pressure > 0) {
            // Busy: one new job per tick, at most two submitted. Critical: one every
            // other tick and no extra queued job on the worker. Never wait for it.
            int submitted = flowJobs.size() - waitingFields.size();
            if (now < nextFieldTick || submitted >= 3 - pressure) return;
            nextFieldTick = now + pressure;
        }
        do {
            worker().execute(waitingFields.removeFirst());
        } while (pressure == 0 && !waitingFields.isEmpty());
    }

    /** Reverse Dijkstra on completed static terrain only. The single worker owns all
     * search scratch. No grid, observation, world, entity or A* state crosses threads. */
    private static final class FlowSearch {
        private final int width;
        private final short[] surface;
        private final byte[] edges;
        private final byte[] clearance;
        private float[] best;
        private int[] nodes;
        private float[] costs;

        FlowSearch(int width, short[] surface, byte[] edges, byte[] clearance) {
            this.width = width;
            this.surface = surface;
            this.edges = edges;
            this.clearance = clearance;
        }

        FlowField compute(int targetIdx, int[] sources) {
            if (best == null) {
                best = new float[surface.length];
                nodes = new int[Math.min(512, surface.length)];
                costs = new float[nodes.length];
            }
            Arrays.fill(best, Float.POSITIVE_INFINITY);
            FlowField field = new FlowField(targetIdx, surface.length);
            int size = 0;
            for (int index : sources) {
                if (best[index] == 0f) continue;
                field.distSteps[index] = 0;
                best[index] = 0f;
                size = heapPush(nodes, costs, size, index, 0f);
            }
            int popped = 0;
            while (size > 0) {
                if ((popped++ & 255) == 0 && Thread.currentThread().isInterrupted()) return null;
                int cur = nodes[0];
                float cost = costs[0];
                size = heapPop(nodes, costs, size);
                if (cost > best[cur]) continue;
                int x = cur % width;
                for (int d = 0; d < 8; d++) {
                    int px = x - DX[d];
                    int prev = cur - DZ[d] * width - DX[d];
                    if (px < 0 || px >= width || prev < 0 || prev >= surface.length
                            || (edges[prev] & (1 << d)) == 0) continue;
                    // Reverse the edge, not its cost: a legal drop may be too high to climb.
                    float step = FINE_BASE_COST[d]
                            + tileTraversalPenalty(surface[prev], surface[cur], clearance[cur] & 0xFF);
                    float next = cost + step;
                    if (next >= best[prev]) continue;
                    best[prev] = next;
                    field.nextDir[prev] = (byte) d;
                    field.distSteps[prev] = (short) Math.min(Short.MAX_VALUE - 1, Math.round(next));
                    // An improvement can leave a stale heap entry for the same cell.
                    // Grow on the worker, bounded by one relaxation per directed edge.
                    if (size == nodes.length) {
                        nodes = Arrays.copyOf(nodes, size * 2);
                        costs = Arrays.copyOf(costs, nodes.length);
                    }
                    size = heapPush(nodes, costs, size, prev, next);
                }
            }
            return field;
        }
    }

    /** Unbounded 4x4 coarse A* (~4500 cells total across entire 340x280 map -> ALWAYS finds bridges around chasms!). */
    private List<Vec3> planCoarsePath(
            int startFineIdx, int goalFineIdx, Vec3 rawGoal, AiObservation obs, boolean avoidEnemyTowers,
            Map<Integer, Long> tempBlocked, long now) {
        int startC = findReachableCoarseCell(startFineIdx);
        int goalC = findReachableCoarseCell(goalFineIdx);
        if (startC < 0 || goalC < 0) return List.of();
        if (startC == goalC) {
            return planFinePathInternal(startFineIdx, goalFineIdx, rawGoal, obs, avoidEnemyTowers, tempBlocked, now, 500);
        }

        boolean checkTerritory = obs != null && obs.arena() != null;
        boolean walls = obs != null && !obs.visibleBarriers().isEmpty();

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
                    if (walls && segmentHitsHostileBarrier(fineCenter(curAnchor), fineCenter(nextAnchor), obs, .5))
                        continue;
                    int rise16 = fineSurf16[nextAnchor] - fineSurf16[curAnchor];
                    if (rise16 > 9) cost += (rise16 / 16.0f) * JUMP_COST;
                }
                if (checkTerritory && nextAnchor >= 0) {
                    int nfx = nextAnchor % fineW;
                    int nfz = nextAnchor / fineW;
                    cost += AiTerritorySafety.navigationPenalty(
                            obs, minX + nfx + 0.5, minZ + nfz + 0.5, avoidEnemyTowers, true);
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
        if (bestC == goalC) {
            wps.set(wps.size() - 1, reachableEndpoint(goalFineIdx, rawGoal, obs, avoidEnemyTowers, tempBlocked, now));
        }
        return wps;
    }

    /** A point on another island can itself be walkable. Never put it back after
     * projection to a different reachable tile, or steer a shoulder off the edge. */
    private Vec3 reachableEndpoint(int idx, Vec3 raw, AiObservation obs, boolean avoidTowers,
            Map<Integer, Long> tempBlocked, long now) {
        Vec3 center = fineCenter(idx);
        if (fineIndexAt(raw) != idx || horizDistSqr(center, raw) < 1.0e-6) return center;
        if (!hasSweptClearLine(center, raw, obs, avoidTowers, tempBlocked, now)) return center;
        return new Vec3(raw.x, center.y, raw.z);
    }

    /** Charge the jump separately from clearance so a wide ramp remains traversable. */
    private static float tileTraversalPenalty(short fromSurf16, short toSurf16, int toClearance) {
        float pen = 0f;
        int rise = toSurf16 - fromSurf16;
        if (rise > 9) pen += JUMP_COST;
        else if (rise > 0) pen += 0.05f;  // smooth <= 0.5b slab/stair step-up
        else if (rise < -32) pen += 0.15f; // slight preference against unnecessary > 2.0b drops

        if (toClearance <= 3) pen += 4.2f;       // 1-block dead-end alcove / narrow niche
        else if (toClearance == 4) pen += 2.2f;  // tight fountain pocket like (130, -40)
        else if (toClearance == 5) pen += 0.85f; // wall-hugging edge
        else if (toClearance == 6) pen += 0.15f;
        return pen;
    }

    /**
     * Swept-AABB string-pulling smoother (Theta*-style): collapses straight segments ONLY when the
     * player's full inflated {@code ±0.34b} footprint stays strictly clear of pillars, lanterns,
     * overhangs, walls, and raised step corners!
     */
    private List<Vec3> smoothFineSequence(
            int startIdx, List<Integer> revFineIndices, AiObservation obs, boolean avoidTowers,
            Map<Integer, Long> tempBlocked, long now) {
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
            Vec3 anchorPt = fineCenter(seq[anchor]);
            for (int probe = maxLook; probe > anchor + 1; probe--) {
                if (hasSweptClearLine(anchorPt, fineCenter(seq[probe]), obs, avoidTowers, tempBlocked, now, 0.34)) {
                    furthest = probe;
                    break;
                }
            }
            out.add(fineCenter(seq[furthest]));
            anchor = furthest;
        }
        return out;
    }

    /**
     * Minkowski-swept / Fat-Ray continuous corridor check (zero BlockState queries, O(len) array reads):
     * verifies that a player of half-width {@code halfWidth} walking straight from {@code from} to
     * {@code to} never touches an unwalkable pillar/lantern/wall, a taller step lip, a drop cliff,
     * a low overhang, an active hostile Ice Wall, forbidden territory, or an online-blocked tile!
     */
    public boolean hasSweptClearLine(
            Vec3 from,
            Vec3 to,
            AiObservation obs,
            boolean avoidTowers,
            Map<Integer, Long> tempBlocked,
            long now) {
        return hasSweptClearLine(from, to, obs, avoidTowers, tempBlocked, now, SWEPT_CORRIDOR_HALF_WIDTH);
    }

    public boolean hasSweptClearLine(
            Vec3 from,
            Vec3 to,
            AiObservation obs,
            boolean avoidTowers,
            Map<Integer, Long> tempBlocked,
            long now,
            double halfWidth) {
        if (from == null || to == null) return false;
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double len = Math.hypot(dx, dz);
        if (len < 0.05) return true;
        if (segmentHitsHostileBarrier(from, to, obs, 0.55) || isBlockedByHostileBarrier(to, obs, 0.50)) {
            return false;
        }
        int sfx = Mth.floor(from.x) - minX;
        int sfz = Mth.floor(from.z) - minZ;
        if (sfx < 0 || sfx >= fineW || sfz < 0 || sfz >= fineH) return false;
        int startIdx = sfz * fineW + sfx;
        short runSurf = fineSurf16[startIdx];
        if (runSurf == UNWALKABLE) return false;
        int runHead = fineHead16[startIdx] & 0xFF;

        boolean hasTempBlocked = tempBlocked != null && !tempBlocked.isEmpty();
        boolean checkBehind = obs != null && !AiTerritorySafety.isBehindFrontEnemyTower(obs, from, 2.5);
        int steps = Math.max(2, (int) Math.ceil(len / 0.30));
        int prevCfx = sfx, prevCfz = sfz;

        for (int s = 1; s <= steps; s++) {
            double t = (double) s / steps;
            double sx = from.x + dx * t;
            double sz = from.z + dz * t;
            int cfx = Mth.floor(sx) - minX;
            int cfz = Mth.floor(sz) - minZ;
            if (cfx < 0 || cfx >= fineW || cfz < 0 || cfz >= fineH) return false;
            int cIdx = cfz * fineW + cfx;
            short cSurf = fineSurf16[cIdx];
            if (cSurf == UNWALKABLE) return false;
            if (hasTempBlocked && cIdx != startIdx && isTempBlocked(cIdx, tempBlocked, now)) return false;
            int cHead = fineHead16[cIdx] & 0xFF;
            if (!canStepCardinal(runSurf, runHead, cSurf, cHead)) return false;

            // Sweep full inflated horizontal footprint [sx-halfWidth, sx+halfWidth] x [sz-halfWidth, sz+halfWidth]!
            int loFx = Mth.floor(sx - halfWidth) - minX;
            int hiFx = Mth.floor(sx + halfWidth) - minX;
            int loFz = Mth.floor(sz - halfWidth) - minZ;
            int hiFz = Mth.floor(sz + halfWidth) - minZ;
            if (loFx < 0 || hiFx >= fineW || loFz < 0 || hiFz >= fineH) return false;

            short maxStepSurf = (short) Math.max(runSurf, cSurf);
            for (int fz = loFz; fz <= hiFz; fz++) {
                int row = fz * fineW;
                for (int fx = loFx; fx <= hiFx; fx++) {
                    int tIdx = row + fx;
                    short tSurf = fineSurf16[tIdx];
                    if (tSurf == UNWALKABLE) return false;
                    if (hasTempBlocked && tIdx != startIdx && isTempBlocked(tIdx, tempBlocked, now)) return false;
                    // Shoulders must NEVER graze a taller block (>0.56b above current step) or a cliff edge!
                    if (tSurf > maxStepSurf + 9) return false;
                    if (runSurf - tSurf > MAX_STEP_DOWN_16) return false;
                    int tHead = fineHead16[tIdx] & 0xFF;
                    if (tSurf + tHead < maxStepSurf + PLAYER_HEADROOM_16) return false;
                }
            }

            if (obs != null && (cfx != prevCfx || cfz != prevCfz)) {
                Vec3 cPt = fineCenter(cIdx);
                if (AiTerritorySafety.isInEnemyFountainZone(obs, cPt, 0.0)) return false;
                if (checkBehind && AiTerritorySafety.isBehindFrontEnemyTower(obs, cPt, 2.5)) return false;
                if (avoidTowers && insideEnemyTower(cPt, obs)) return false;
                prevCfx = cfx;
                prevCfz = cfz;
            }
            runSurf = cSurf;
            runHead = cHead;
        }
        return true;
    }

    public int fineIndexAt(Vec3 pos) {
        if (pos == null) return -1;
        int fx = Mth.floor(pos.x) - minX;
        int fz = Mth.floor(pos.z) - minZ;
        if (fx < 0 || fx >= fineW || fz < 0 || fz >= fineH) return -1;
        return fz * fineW + fx;
    }

    public int tileClearanceAt(Vec3 pos) {
        int idx = fineIndexAt(pos);
        if (idx < 0 || fineSurf16[idx] == UNWALKABLE) return 0;
        return fineClearance[idx] & 0xFF;
    }

    public Vec3 snapToWalkableInComp(Vec3 pos, Vec3 refPos) {
        if (pos == null) return null;
        short comp = 0;
        if (refPos != null) {
            int refIdx = findNearestWalkableFine(refPos, 3, (short) 0);
            if (refIdx >= 0) comp = fineComp[refIdx];
        }
        int idx = findNearestWalkableFine(pos, 6, comp);
        if (idx < 0) idx = findNearestWalkableFine(pos, 6, (short) 0);
        return idx < 0 ? pos : fineCenter(idx);
    }

    private static boolean isTempBlocked(int fineIdx, Map<Integer, Long> tempBlocked, long now) {
        if (tempBlocked == null || tempBlocked.isEmpty()) return false;
        Long until = tempBlocked.get(fineIdx);
        return until != null && until > now;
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

    /** Read-only ETA for comparing candidates. Build a field only for an actual route, not
     * once per possible camp on the same planning tick. */
    public double estimateWalkDistance(Vec3 from, Vec3 to, AiObservation obs) {
        if (from == null || to == null) return 9999.0;
        int sIdx = findNearestWalkableFine(from, 4, (short) 0);
        if (sIdx < 0) return from.distanceTo(to) * 2.0;
        int tIdx = resolveStaticLandmarkFineIdx(to, obs, fineComp[sIdx]);
        if (tIdx >= 0) {
            FlowField ff = flowFields.get(tIdx);
            if (ff != null && ff.distSteps[sIdx] < Short.MAX_VALUE) {
                return ff.distSteps[sIdx];
            }
        }
        return from.distanceTo(to);
    }

    public Vec3 snapToWalkable(Vec3 pos) {
        int idx = findNearestWalkableFine(pos, 6, (short) 0);
        return idx < 0 ? pos : fineCenter(idx);
    }

    public Vec3 findLocalOpenEscape(Vec3 pos) {
        return findLocalOpenEscape(pos, 0);
    }

    /**
     * Cycles through open, straight-line-clear nearby tiles (never behind a pillar/wall!) so an AI
     * bumped into an alcove or corner always exits cleanly into open space.
     */
    public Vec3 findLocalOpenEscape(Vec3 pos, int attemptIndex) {
        return findVerifiedAdjacentEscape(null, pos, null, null, false, null, 0L, attemptIndex);
    }

    /**
     * Physics-verified 1-step escape out of a wall/pillar/lantern corner:
     * - Restricts candidates to local {@code 1.0..2.83b} neighbors so it NEVER targets behind a pillar!
     * - Requires BOTH swept C-space corridor clearance AND real {@code level.noBlockCollision} 3D sweep!
     * - Strongly prefers flat/open tiles moving perpendicular or away from {@code blockedDir}.
     */
    public Vec3 findVerifiedAdjacentEscape(
            ServerLevel level,
            Vec3 pos,
            Vec3 blockedDir,
            AiObservation obs,
            boolean avoidTowers,
            Map<Integer, Long> tempBlocked,
            long now,
            int attemptIndex) {
        if (pos == null) return null;
        int startIdx = findNearestWalkableFine(pos, 2, (short) 0);
        if (startIdx < 0) return null;
        int sx = startIdx % fineW;
        int sz = startIdx / fineW;
        short comp = fineComp[startIdx];
        short curSurf = fineSurf16[startIdx];
        Vec3 normBlocked = (blockedDir != null && blockedDir.multiply(1, 0, 1).lengthSqr() > 1.0E-4)
                ? blockedDir.multiply(1, 0, 1).normalize()
                : null;

        List<int[]> candidates = new ArrayList<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int dist2 = dx * dx + dz * dz;
                if (dist2 < 1 || dist2 > 8) continue;
                int nx = sx + dx, nz = sz + dz;
                if (nx < 0 || nx >= fineW || nz < 0 || nz >= fineH) continue;
                int nidx = nz * fineW + nx;
                if (fineSurf16[nidx] == UNWALKABLE || (comp != 0 && fineComp[nidx] != comp)) continue;
                if (isTempBlocked(nidx, tempBlocked, now)) continue;
                int rise = fineSurf16[nidx] - curSurf;
                if (rise > 9 || -rise > MAX_STEP_DOWN_16) continue;

                Vec3 candCenter = fineCenter(nidx);
                if (horizDistSqr(pos, candCenter) < 0.49) continue;
                if (!hasSweptClearLine(pos, candCenter, obs, avoidTowers, tempBlocked, now, 0.305)) continue;
                if (level != null && !isPhysicsSweepClear(level, pos, candCenter)) continue;

                int clr = fineClearance[nidx] & 0xFF;
                int flatBonus = Math.abs(rise) <= 4 ? 20 : 0;
                int dirBonus = 0;
                if (normBlocked != null) {
                    Vec3 stepDir = candCenter.subtract(pos).multiply(1, 0, 1).normalize();
                    double dot = stepDir.dot(normBlocked);
                    if (dot > 0.45) dirBonus = -40;      // don't push straight back into the wall we just hit!
                    else if (dot <= 0.10) dirBonus = 22; // peel perpendicularly or back out of the corner!
                }
                int score = clr * 24 + flatBonus + dirBonus + dist2 * 2;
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
        return AiTerritorySafety.isInsideEnemyDefenseRange(obs, pt, 1.2)
                || AiTerritorySafety.isInEnemyFountainZone(obs, pt, 0.0);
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
