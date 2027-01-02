package com.myriad.game.realm;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.EndRodBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import static com.myriad.game.realm.TerrainPatch.Result.*;

/** P0 dry, air-only structures. One journal per arena, serialized on the level thread.
 * Rebuild the template from trusted map data, never execute coordinates supplied by a save.
 */
public final class RealmTerrain {
    public enum Tile {
        MARBLE(Blocks.QUARTZ_BLOCK), RIB(Blocks.QUARTZ_PILLAR), INLAY(Blocks.GOLD_BLOCK),
        LIGHT(Blocks.SEA_LANTERN), GLASS(Blocks.GLASS),
        LAPIS(Blocks.LAPIS_BLOCK), TEAL(Blocks.DARK_PRISMARINE), SAND(Blocks.CUT_SANDSTONE),
        CYAN(Blocks.CONCRETE.cyan()), INDIGO(Blocks.CONCRETE.blue()),
        TRIM(Blocks.SMOOTH_QUARTZ), CARVED(Blocks.CHISELED_QUARTZ_BLOCK),
        DECK(Blocks.BARRIER),
        NORTH(Blocks.QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH)),
        SOUTH(Blocks.QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH)),
        WEST(Blocks.QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST)),
        EAST(Blocks.QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST)),
        CALCITE(Blocks.CALCITE),
        BRICK(Blocks.QUARTZ_BRICKS),
        RIB_X(Blocks.QUARTZ_PILLAR.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X)),
        RIB_Z(Blocks.QUARTZ_PILLAR.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.Z)),
        PRISM_BRICK(Blocks.PRISMARINE_BRICKS),
        COPPER_OX(Blocks.CUT_COPPER.waxed().oxidized()),
        COPPER_CHISEL(Blocks.CHISELED_COPPER.waxed().oxidized()),
        COPPER_GOLD(Blocks.CHISELED_COPPER.waxed().unaffected()),
        COPPER_TRIM(Blocks.CUT_COPPER.waxed().unaffected()),
        GOLD_LIGHT(Blocks.OCHRE_FROGLIGHT),
        PEARL_LIGHT(Blocks.PEARLESCENT_FROGLIGHT),
        AMETHYST(Blocks.AMETHYST_BLOCK),
        CHERRY_STONE(Blocks.DYED_TERRACOTTA.pink()),
        SMOOTH_SAND(Blocks.SMOOTH_SANDSTONE),
        CARVED_SAND(Blocks.CHISELED_SANDSTONE),
        CORBEL_N(Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH).setValue(StairBlock.HALF, Half.TOP)),
        CORBEL_S(Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH).setValue(StairBlock.HALF, Half.TOP)),
        CORBEL_W(Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST).setValue(StairBlock.HALF, Half.TOP)),
        CORBEL_E(Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST).setValue(StairBlock.HALF, Half.TOP)),
        TEAL_CORBEL_N(Blocks.DARK_PRISMARINE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH).setValue(StairBlock.HALF, Half.TOP)),
        TEAL_CORBEL_S(Blocks.DARK_PRISMARINE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH).setValue(StairBlock.HALF, Half.TOP)),
        TEAL_CORBEL_W(Blocks.DARK_PRISMARINE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST).setValue(StairBlock.HALF, Half.TOP)),
        TEAL_CORBEL_E(Blocks.DARK_PRISMARINE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST).setValue(StairBlock.HALF, Half.TOP)),
        QUARTZ_CAP(Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM)),
        QUARTZ_SOFFIT(Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)),
        TEAL_CAP(Blocks.DARK_PRISMARINE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM)),
        TEAL_SOFFIT(Blocks.DARK_PRISMARINE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)),
        GOLD_CAP(Blocks.CUT_SANDSTONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM)),
        COPPER_CAP(Blocks.CUT_COPPER_SLAB.waxed().oxidized().defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM)),
        COPPER_SOFFIT(Blocks.CUT_COPPER_SLAB.waxed().oxidized().defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)),
        POST_TEAL(Blocks.PRISMARINE_WALL.defaultBlockState().setValue(WallBlock.UP, true)),
        POST_GOLD(Blocks.SANDSTONE_WALL.defaultBlockState().setValue(WallBlock.UP, true)),
        POST_WHITE(Blocks.DIORITE_WALL.defaultBlockState().setValue(WallBlock.UP, true)),
        SPIRE(Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, Direction.UP)),
        PENDANT(Blocks.END_ROD.defaultBlockState().setValue(EndRodBlock.FACING, Direction.DOWN));
        final BlockState state;
        Tile(Block block) { this(block.defaultBlockState()); }
        Tile(BlockState state) { this.state = state; }
    }

    public record Cell(int x, int y, int z, Tile tile) {
        public Cell { Objects.requireNonNull(tile); }
        public BlockPos pos() { return new BlockPos(x, y, z); }
    }

    private record Intent(int version, UUID match, String map, String dimension, String before, List<Cell> cells) {}
    private record Support(Path journal, UUID match, Tile tile, boolean hidden) {}

    // Keep level references out of the values so an abandoned test server cannot pin a world in memory.
    private static final Map<ServerLevel, Map<BlockPos, Support>> ACTIVE = new WeakHashMap<>();

    /** A reserved journal, an old saved block or a matching material alone never authorizes a landing. */
    public static boolean supports(ServerLevel level, BlockPos floor) {
        if (!level.getServer().isSameThread()) return false;
        var deck = ACTIVE.get(level);
        if (deck == null) return false;
        var owned = deck.get(floor);
        if (owned == null || owned.hidden || !level.isLoaded(floor)) return false;
        var state = level.getBlockState(floor);
        if (!state.equals(owned.tile.state)) {
            deck.remove(floor);
            return false;
        }
        return !state.getCollisionShape(level, floor).isEmpty();
    }

    /** A retractable bridge retains its journal while hidden. Only its original owner can
     * reinstate the exact recorded material. A queried gap is never a valid landing. */
    public static TerrainPatch.Surface<BlockPos, BlockState> retractable(ServerLevel level, UUID session) {
        return new TerrainPatch.Surface<>() {
            public BlockState read(BlockPos pos) { return level.getBlockState(pos); }

            public void set(BlockPos pos, BlockState next) {
                if (!level.getServer().isSameThread()) throw new IllegalStateException("Off-thread scene change");
                var deck = ACTIVE.get(level);
                var entry = deck == null ? null : deck.get(pos);
                if (entry == null || !entry.match.equals(session) || !level.isLoaded(pos)
                        || level.getBlockEntity(pos) != null) return;
                var air = Blocks.AIR.defaultBlockState();
                if (!read(pos).equals(entry.hidden ? air : entry.tile.state)
                        || !next.equals(entry.hidden ? entry.tile.state : air)) return;
                if (place(level, pos, next) && read(pos).equals(next))
                    deck.put(pos, new Support(entry.journal, session, entry.tile, !entry.hidden));
            }
        };
    }

    static UUID owner(ServerLevel level, BlockPos floor, Path journal) {
        if (!supports(level, floor)) return null;
        var support = ACTIVE.get(level).get(floor);
        return support.journal.equals(journal.toAbsolutePath().normalize()) ? support.match : null;
    }

    private void withdraw() {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Off-thread terrain change");
        var deck = ACTIVE.get(level);
        if (deck == null) return;
        deck.values().removeIf(owned -> owned.journal.equals(path) && owned.match.equals(expected.match));
        if (deck.isEmpty()) ACTIVE.remove(level);
    }

    private final Path path;
    private final ServerLevel level;
    private final Intent expected;
    private final Predicate<BlockPos> authorized;
    private final AABB bounds;

    public enum Step { WORKING, DONE, FAILED }

    private List<Cell> staged;
    private final java.util.ArrayDeque<Cell> deferred = new java.util.ArrayDeque<>();
    private int cursor;
    private int placedCount;
    private int stallTicks;
    private boolean staging;
    private BlockPos lastPlaced;

    public RealmTerrain(Path path, ServerLevel level, UUID match, String map, List<Cell> cells,
                        Predicate<BlockPos> authorized) {
        this.path = path.toAbsolutePath().normalize();
        this.level = Objects.requireNonNull(level);
        this.authorized = Objects.requireNonNull(authorized);
        if (cells.isEmpty() || map.isBlank()) throw new IllegalArgumentException("Empty template or fingerprint");
        expected = new Intent(2, Objects.requireNonNull(match), map, level.dimension().identifier().toString(),
                "minecraft:air", List.copyOf(cells));
        var unique = new HashSet<BlockPos>();
        var box = new AABB(cells.getFirst().pos());
        for (Cell cell : cells) {
            if (!unique.add(cell.pos())) throw new IllegalArgumentException("Duplicate terrain target");
            box = box.minmax(new AABB(cell.pos()));
        }
        bounds = box.expandTowards(0, .1, 0);
    }

    String binding(Path checkpoint, RealmClock.Snapshot owner, ServerLevel arena) throws IOException {
        Path file = checkpoint.toAbsolutePath().normalize();
        if (!path.getParent().equals(file.getParent()) || path.equals(file) || level != arena
                || !expected.match.equals(owner.match()) || !expected.map.equals(owner.terrain()))
            throw new IOException("Wrong realm terrain owner");
        return path.getFileName() + ":" + RealmFile.fingerprint(expected);
    }

    private boolean writable(BlockPos pos) {
        return authorized.test(pos) && level.isLoaded(pos) && level.getBlockEntity(pos) == null;
    }

    private boolean clear() {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Off-thread terrain change");
        for (Cell cell : expected.cells) {
            var pos = cell.pos();
            if (!writable(pos)) return false;
        }
        // Include actors standing on the surface during removal. Never evict or bury them.
        for (var actor : level.getEntitiesOfClass(Entity.class, bounds)) {
            for (Cell cell : expected.cells) {
                if (new AABB(cell.pos()).expandTowards(0, .1, 0).intersects(actor.getBoundingBox())) return false;
            }
        }
        return true;
    }

    // The template whitelist contains only inert, dry full blocks and pre-oriented stairs.
    // Their exact shape is part of the journal. Do not resolve neighbours for every internal
    // face during a multi-thousand-cell arrival or disturb adjacent map machinery.
    private static boolean place(ServerLevel level, BlockPos pos, BlockState state) {
        return level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private boolean original(Cell cell) {
        return level.getBlockState(cell.pos()).equals(Blocks.AIR.defaultBlockState());
    }

    private boolean placed(Cell cell) {
        return level.getBlockState(cell.pos()).equals(cell.tile.state);
    }

    /** Reserve all cells before writing. Pending intent also blocks a second match after interruption. */
    boolean available() {
        if (!Files.notExists(path) || !clear()) return false;
        var owned = ACTIVE.get(level);
        return expected.cells.stream().allMatch(cell ->
                (owned == null || !owned.containsKey(cell.pos())) && original(cell));
    }

    boolean reserve() throws IOException {
        if (!available()) return false;
        RealmFile.write(path, expected);
        return true;
    }

    /** Reserve a moving footprint with every column retracted. Only verified, published cells
     * become landing surfaces. Hidden cells still exclude writers until the owner restores. */
    boolean reserveMoving() throws IOException {
        if (!reserve()) return false;
        var deck=ACTIVE.computeIfAbsent(level, ignored -> new HashMap<>());
        for (var cell:expected.cells) deck.put(cell.pos(),new Support(path,expected.match,cell.tile,true));
        return true;
    }

    /** Reserve all cells and prepare bottom-to-top progressive installation to avoid single-tick map stutter. */
    boolean beginProgressive(Predicate<Cell> batch) throws IOException {
        if (staging || !reserveMoving()) return false;
        stage(batch);
        return true;
    }

    /** One durable intent covers all waves. Never re-reserve the earlier occupied bridges. */
    void stage(Predicate<Cell> batch) {
        if (staging) throw new IllegalStateException("Unfinished terrain batch");
        staged = expected.cells.stream().filter(batch)
                .sorted(java.util.Comparator.comparingInt(Cell::y)
                        .thenComparingInt(c -> c.x() * c.x() + c.z() * c.z()))
                .toList();
        deferred.clear();
        cursor = 0;
        placedCount = 0;
        stallTicks = 0;
        lastPlaced = null;
        staging = true;
    }

    public float progress() {
        return staged == null || staged.isEmpty() ? 1f : Math.clamp(placedCount / (float) staged.size(), 0f, 1f);
    }

    public BlockPos lastPlacedPos() { return lastPlaced; }

    /** Place up to {@code budget} cells in ascending Y order (bottom-to-top). Any cell momentarily occupied
     * by a live entity is deferred without burying the entity and retried on subsequent ticks. */
    public Step stepProgressive(int budget) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Off-thread terrain change");
        if (!staging) return Step.DONE;
        int limit = Math.max(1, budget);
        var deck = ACTIVE.computeIfAbsent(level, ignored -> new HashMap<>());
        int doneThisTick = 0;
        int retries = deferred.size();
        // Bound checks as well as writes, even if an entire row is occupied.
        for (int i = 0; i < limit && (retries > 0 || cursor < staged.size()); i++) {
            Cell cell = retries > 0 ? deferred.removeFirst() : staged.get(cursor++);
            if (retries > 0) retries--;
            var support = deck.get(cell.pos());
            if (support == null || !support.hidden || !support.journal.equals(path)
                    || !support.match.equals(expected.match) || !writable(cell.pos()) || !original(cell)) {
                return abortProgressive();
            }
            if (!level.getEntitiesOfClass(Entity.class, new AABB(cell.pos()).expandTowards(0, .1, 0)).isEmpty()) {
                deferred.addLast(cell);
                continue;
            }
            if (!place(level, cell.pos(), cell.tile.state) || !placed(cell)) return abortProgressive();
            deck.put(cell.pos(), new Support(path, expected.match, cell.tile, false));
            lastPlaced = cell.pos();
            placedCount++;
            doneThisTick++;
        }
        if (doneThisTick == 0 && !deferred.isEmpty()) {
            if (++stallTicks > 200) return abortProgressive();
        } else if (doneThisTick > 0) {
            stallTicks = 0;
        }
        if (cursor >= staged.size() && deferred.isEmpty()) {
            for (var cell : expected.cells) {
                var entry = deck.get(cell.pos());
                if (entry == null || !writable(cell.pos()) || (entry.hidden ? !original(cell) : !placed(cell)))
                    return abortProgressive();
            }
            staging = false;
            staged = null;
            return Step.DONE;
        }
        return Step.WORKING;
    }

    private Step abortProgressive() {
        staging = false;
        staged = null;
        deferred.clear();
        // The session owns rollback, verification and the save barrier.
        return Step.FAILED;
    }

    public TerrainPatch.Result install() throws IOException {
        if (!reserve()) return REJECTED;
        try {
            for (Cell cell : expected.cells) {
                if (!writable(cell.pos()) || !original(cell)
                        || !place(level, cell.pos(), cell.tile.state) || !placed(cell)) return restore();
            }
            if (!expected.cells.stream().allMatch(this::placed)) return restore();
            var deck = ACTIVE.computeIfAbsent(level, ignored -> new HashMap<>());
            for (Cell cell : expected.cells) deck.put(cell.pos(), new Support(path, expected.match, cell.tile, false));
            return APPLIED;
        } catch (RuntimeException failure) {
            try {
                if (restore() != CLEAN) failure.addSuppressed(new IOException("Terrain requires recovery"));
            } catch (IOException | RuntimeException recovery) {
                failure.addSuppressed(recovery);
            }
            throw failure;
        }
    }

    /** Protocol 101 used quartz for this exact shuttle footprint. Rebuild both templates from
     * trusted geometry. Restore/release still require full intent equality, including owner and map. */
    RealmTerrain forDeckRecovery() throws IOException {
        if (Files.notExists(path) || !expected.cells.stream().allMatch(c -> c.tile == Tile.DECK)) return this;
        var saved = RealmFile.read(path, Intent.class);
        if (expected.equals(saved)) return this;
        var quartz = expected.cells.stream().map(c -> new Cell(c.x, c.y, c.z, Tile.MARBLE)).toList();
        var previous = new RealmTerrain(path, level, expected.match, expected.map, quartz, authorized);
        return previous.expected.equals(saved) ? previous : this;
    }

    /** Idempotent even when chunk writes reached disk in a different order from the intent. */
    public TerrainPatch.Result restore() throws IOException {
        staging = false;
        staged = null;
        deferred.clear();
        withdraw();
        if (Files.notExists(path)) {
            return clear() && expected.cells.stream().allMatch(this::original) ? CLEAN : QUARANTINED;
        }
        if (!expected.equals(RealmFile.read(path, Intent.class)) || !clear()) return QUARANTINED;
        for (Cell cell : expected.cells.reversed()) {
            if (writable(cell.pos()) && placed(cell)) place(level, cell.pos(), Blocks.AIR.defaultBlockState());
        }
        if (!clear() || !expected.cells.stream().allMatch(this::original)) return QUARANTINED;
        // Retain intent until the owner confirms a save barrier. A process exit may replay older chunks.
        return CLEAN;
    }

    public void releaseAfterSave() throws IOException {
        // A process may have stopped after deletion but before the enclosing run was released.
        if (!clear() || !expected.cells.stream().allMatch(this::original))
            throw new IOException("Cannot release dirty terrain");
        withdraw();
        if (Files.notExists(path)) return;
        if (!expected.equals(RealmFile.read(path, Intent.class))) throw new IOException("Wrong terrain journal");
        Files.delete(path);
    }
}
