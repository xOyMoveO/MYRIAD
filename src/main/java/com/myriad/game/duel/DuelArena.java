package com.myriad.game.duel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.Myriad;
import com.myriad.game.arena.MatchArena;
import com.myriad.integration.RealmSession;
import com.myriad.network.NetworkSetup.FogVisibilityPayload.Brush;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

/** Fixed, versioned court shared by the distribution, operator fixture and server rules. */
public final class DuelArena {
    private DuelArena() {}

    private static final JsonObject SPEC = specification();
    private static final Vec3 CENTER = vector(SPEC.getAsJsonArray("center"));
    private static final BlockPos FLOOR = BlockPos.containing(CENTER);
    private static final Vec3 BLUE = CENTER.add(vector(SPEC.getAsJsonArray("spawns").get(0).getAsJsonArray()));
    private static final Vec3 RED = CENTER.add(vector(SPEC.getAsJsonArray("spawns").get(1).getAsJsonArray()));
    private static final Vec3 STANDS = CENTER.add(vector(SPEC.getAsJsonArray("stands")));
    public static final int RADIUS = SPEC.get("radius").getAsInt();
    private static final List<Brush> BRUSHES = volumes("brushes");
    private static final List<Brush> WALLS = volumes("walls");
    private static final List<Vec3> PILLARS = SPEC.getAsJsonArray("pillars").asList().stream()
            .map(point -> CENTER.add(vector(point.getAsJsonArray()))).toList();
    private static WeakReference<ServerLevel> lastLevel = new WeakReference<>(null);
    // A freshly placed court can have pending chunk writes even after getChunkNow stops returning it.
    private static WeakReference<ServerLevel> placedHere = new WeakReference<>(null);
    private static long checkedAt;
    private static String lastIssue;

    private static JsonObject specification() {
        try (var stream = DuelArena.class.getResourceAsStream("/data/myriad/duel/arena.json")) {
            if (stream == null) throw new IOException("Missing packaged duel arena definition");
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException error) {
            throw new ExceptionInInitializerError(error);
        }
    }

    private static Vec3 vector(JsonArray a) {
        return new Vec3(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
    }

    private static List<Brush> volumes(String key) {
        return SPEC.getAsJsonArray(key).asList().stream().map(element -> {
            var row = element.getAsJsonArray();
            return new Brush(FLOOR.offset(BlockPos.containing(vector(row.get(0).getAsJsonArray()))),
                    FLOOR.offset(BlockPos.containing(vector(row.get(1).getAsJsonArray()))));
        }).toList();
    }

    public static Vec3 center() { return CENTER; }
    public static Vec3 spawn(boolean blue) { return blue ? BLUE : RED; }
    public static Vec3 stands() { return STANDS; }
    public static List<Brush> brushes() { return BRUSHES; }

    public static ServerLevel level(MinecraftServer server) {
        if (server == null) return null;
        // A managed installation must never fall back to the hub's overworld.
        if (RealmSession.isManaged()) return server.getLevel(MatchArena.ARENA_3V3_KEY);
        return server.overworld();
    }

    private static Path config(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("myriad_arenas/duel/arena.json");
    }

    public static boolean available(MinecraftServer server) { return issue(server).isEmpty(); }

    /** Admission must re-read the profile even if a recent lobby snapshot showed it as ready. */
    public static boolean verify(MinecraftServer server) {
        lastLevel.clear();
        return available(server);
    }

    /** Lobby polling never builds terrain or switches the host's selected lane mode. */
    public static String issue(MinecraftServer server) {
        var level = level(server);
        if (level == null) return "dimension";
        long tick = server.getTickCount();
        if (lastLevel.get() != level || tick - checkedAt >= 100 || tick < checkedAt) {
            lastIssue = check(level);
            lastLevel = new WeakReference<>(level);
            checkedAt = tick;
        }
        return lastIssue;
    }

    private static String check(ServerLevel level) {
        Path path = config(level.getServer());
        if (!Files.isRegularFile(path)) return "missing";
        try {
            if (Files.size(path) > 16384 || !SPEC.equals(JsonParser.parseString(Files.readString(path)))) return "config";
        } catch (IOException | RuntimeException error) {
            return "config";
        }
        if (placedHere.get() == level) return ready(level) ? "" : "terrain";
        // A copied profile alone must not generate new chunks in a missing or wrong dimension.
        var world = level.getServer().getWorldPath(LevelResource.ROOT);
        var region = world.resolve(RealmSession.isManaged()
                ? "dimensions/myriad/arena_3v3/region" : "dimensions/minecraft/overworld/region");
        for (int x : new int[]{-1, 0}) for (int z : new int[]{63, 64}) {
            if (level.getChunkSource().getChunkNow(x, z) == null
                    && !Files.isRegularFile(region.resolve("r." + (x >> 5) + "." + (z >> 5) + ".mca")))
                return "terrain";
        }
        return ready(level) ? "" : "terrain";
    }

    private static boolean ready(ServerLevel level) {
        if (!level.getBlockState(FLOOR.below()).is(Blocks.SEA_LANTERN)) return false;
        for (Vec3 point : List.of(BLUE, RED, STANDS, CENTER)) {
            var feet = BlockPos.containing(point);
            if (level.isEmptyBlock(feet.below()) || !level.isEmptyBlock(feet) || !level.isEmptyBlock(feet.above())) return false;
        }
        for (Brush wall : WALLS) {
            for (BlockPos p : BlockPos.betweenClosed(wall.min(), wall.max()))
                if (!level.getBlockState(p).isCollisionShapeFullBlock(level, p)) return false;
        }
        for (var pillar : PILLARS) {
            if (!level.getBlockState(BlockPos.containing(pillar).above(4)).is(Blocks.SEA_LANTERN)) return false;
        }
        for (Brush brush : BRUSHES) {
            for (var p : BlockPos.betweenClosed(brush.min(), brush.max().atY(brush.min().getY())))
                if (!level.getBlockState(p.below()).is(Blocks.MOSS_BLOCK)) return false;
        }
        for (int x = -RADIUS - 1; x <= RADIUS + 1; x++) {
            for (int z = -RADIUS - 1; z <= RADIUS + 1; z++) {
                int d = x*x + z*z;
                var p = FLOOR.offset(x, 0, z);
                if (d <= RADIUS*RADIUS) {
                    if (level.isEmptyBlock(p.below())) return false;
                    if (d <= 64 && (!level.isEmptyBlock(p) || !level.isEmptyBlock(p.above()))) return false;
                } else if (d <= (RADIUS + 1)*(RADIUS + 1)
                        && !level.getBlockState(p).isCollisionShapeFullBlock(level, p)) return false;
            }
        }
        return true;
    }

    /** Explicit host/test action only. Reject existing configurations and any occupied construction volume. */
    public static boolean create(MinecraftServer server) {
        var level = level(server);
        if (level == null || !server.isSameThread() || Duels.active()) return false;
        var path = config(server);
        if (!Files.notExists(path)) return false;
        var id = Identifier.fromNamespaceAndPath(Myriad.MODID, "star_dome");
        var template = server.getStructureTemplateManager().get(id).orElse(null);
        var size = BlockPos.containing(vector(SPEC.getAsJsonArray("size")));
        if (template == null || !size.equals(template.getSize())) return false;
        var from = FLOOR.offset(BlockPos.containing(vector(SPEC.getAsJsonArray("origin"))));
        var to = from.offset(size).offset(-1,-1,-1);
        if (!level.getWorldBorder().isWithinBounds(from) || !level.getWorldBorder().isWithinBounds(to)) return false;
        for (var p : BlockPos.betweenClosed(from, to)) if (!level.isEmptyBlock(p)) return false;
        try {
            Files.createDirectories(path.getParent());
            var settings = new StructurePlaceSettings().setIgnoreEntities(true).setKnownShape(true);
            if (!template.placeInWorld(level, from, from, settings, level.getRandom(), Block.UPDATE_CLIENTS)
                    || !ready(level)) return false;
            Files.writeString(path, SPEC.toString(), StandardOpenOption.CREATE_NEW);
            placedHere = new WeakReference<>(level);
            lastLevel.clear();
            return available(server);
        } catch (IOException error) {
            Myriad.LOGGER.error("Cannot create duel arena at {}", path, error);
            return false;
        }
    }

    public static int brushId(Vec3 feet) {
        for (int i = 0; i < BRUSHES.size(); i++) {
            Brush brush = BRUSHES.get(i);
            if (feet.x >= brush.min().getX() && feet.x < brush.max().getX() + 1
                    && feet.y >= brush.min().getY() && feet.y < brush.max().getY() + 1
                    && feet.z >= brush.min().getZ() && feet.z < brush.max().getZ() + 1) return i + 1;
        }
        return 0;
    }

    public static boolean brush(Vec3 feet) { return brushId(feet) != 0; }

    public static boolean inside(Vec3 point) {
        double x = point.x - CENTER.x, z = point.z - CENTER.z;
        return x*x + z*z <= RADIUS*RADIUS;
    }

    public static boolean allowed(Vec3 feet) {
        if (!inside(feet) || !(feet.y >= CENTER.y - .1 && feet.y < CENTER.y + 17)) return false;
        // Allow airborne travel over the tip, but never a landing on the shoulder or the finial.
        for (var pillar : PILLARS)
            if (Math.abs(feet.x - pillar.x) < 1.8 && Math.abs(feet.z - pillar.z) < 1.8
                    && feet.y >= pillar.y + 3.9 && feet.y < pillar.y + 6.1) return false;
        return true;
    }

    public static boolean bound(ServerPlayer player) {
        return Duels.fighting() && !Duels.transferring() && Duels.participant(player.getUUID()) && player.level() == level(player.level().getServer());
    }

    /** Recover from forced movement or collision bypass, without granting a free trip to the centre. */
    public static void constrain(ServerPlayer player) {
        Vec3 feet = player.position();
        if (allowed(feet)) return;
        Vec3 toward = feet.subtract(CENTER).multiply(1, 0, 1);
        Vec3 anchor = CENTER.add(toward.normalize().scale(Math.min(RADIUS - 1, toward.length())));
        Vec3 best = null;
        double score = Double.POSITIVE_INFINITY;
        for (var p : BlockPos.betweenClosed(BlockPos.containing(anchor).offset(-4,0,-4),
                BlockPos.containing(anchor).offset(4,3,4))) {
            if (p.getY() == FLOOR.getY() + 2) continue;
            var support = p.below();
            var shape = player.level().getBlockState(support).getCollisionShape(player.level(), support);
            if (shape.isEmpty()) continue;
            Vec3 at = new Vec3(p.getX() + .5, support.getY() + shape.max(net.minecraft.core.Direction.Axis.Y), p.getZ() + .5);
            if (!allowed(at) || at.distanceToSqr(feet) >= score
                    || !player.level().noCollision(player, player.getBoundingBox().move(at.subtract(feet)))) continue;
            best = at;
            score = at.distanceToSqr(feet);
        }
        if (best == null) best = CENTER;
        player.teleportTo(best.x, best.y, best.z);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
        player.syncVelocity = true;
    }
}
