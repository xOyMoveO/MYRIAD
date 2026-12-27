package com.myriad.game.arena;

import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.integration.RealmSession;
import com.google.gson.JsonParser;
import com.myriad.Myriad;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Map;
import java.io.IOException;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

/** Two arenas in one world. The original root configs remain the legacy 5v5 arena. */
public final class MatchArena {
    private MatchArena() { }
    public enum Mode {
        RIFT("5v5", 5), DUEL("3v3", 3);
        public final String id;
        public final int teamSize;
        Mode(String id, int teamSize) { this.id = id; this.teamSize = teamSize; }
        public Component displayName() { return Component.translatable("arena.myriad." + id); }
        public static Mode byId(String id) {
            for (Mode mode : values()) if (mode.id.equals(id)) return mode;
            return null;
        }
    }
    public static final Identifier ARENA_3V3_ID = Identifier.fromNamespaceAndPath(Myriad.MODID, "arena_3v3");
    public static final ResourceKey<Level> ARENA_3V3_KEY = ResourceKey.create(Registries.DIMENSION, ARENA_3V3_ID);
    private static final Identifier LEGACY_LOBBY_ID = Identifier.withDefaultNamespace("myriad");
    private static final Identifier LEGACY_ARENA_3V3_REALM_ID = Identifier.fromNamespaceAndPath(Myriad.REALM_MODID, "arena_3v3");
    private static final Identifier LEGACY_ARENA_3V3_DEFAULT_ID = Identifier.withDefaultNamespace("arena_3v3");
    private static final Identifier LEGACY_TRAINING_REALM_ID = Identifier.fromNamespaceAndPath(Myriad.REALM_MODID, "training_ground");
    private static final Identifier LEGACY_TRAINING_DEFAULT_ID = Identifier.withDefaultNamespace("training_ground");

    /** Maps retired MYRIAD dimension IDs to their canonical myriad:* IDs; leaves all other IDs untouched. */
    public static Identifier canonicalDimensionId(Identifier id) {
        if (id == null) return null;
        if (LEGACY_LOBBY_ID.equals(id)) return LobbyMap.ID;
        if (LEGACY_ARENA_3V3_REALM_ID.equals(id) || LEGACY_ARENA_3V3_DEFAULT_ID.equals(id)) return ARENA_3V3_ID;
        if (LEGACY_TRAINING_REALM_ID.equals(id) || LEGACY_TRAINING_DEFAULT_ID.equals(id)) return TrainingGroundMap.ID;
        return id;
    }

    public static boolean isLegacyMyriadDimension(Identifier id) {
        return id != null && !canonicalDimensionId(id).equals(id);
    }
    private static final String SELECTION = "myriad_arena_selection.json";
    private static final String[] CONFIGS = {"myriad_lane_layout.json", "myriad_brush_zones.json",
            "myriad_monster_spawns.json", "myriad_vein_spawns.json", "myriad_minimap.json", "myriad_match_tempo.json"};
    private static MatchTempo selectedTempo = MatchTempo.CHERRY_V4;
    public static MatchTempo selectedTempo() { return active == Mode.DUEL ? selectedTempo : riftTempo(); }
    public static MatchTempo riftTempo() { return MatchTempo.RIFT_V1; }
    private static Mode active = Mode.RIFT;
    private static ResourceKey<Level> configuredDimension;
    public static Mode active() { return active; }
    public static void shutdown() { active = Mode.RIFT; configuredDimension = null; }

    /** Resolves the authoritative battleground level for the active arena and mode. */
    public static ServerLevel arenaLevel(MinecraftServer server) {
        if (server == null) return null;
        if (configuredDimension != null) {
            ServerLevel explicit = server.getLevel(configuredDimension);
            if (explicit != null) return explicit;
        }
        if (active == Mode.DUEL) {
            ServerLevel arena3v3 = server.getLevel(ARENA_3V3_KEY);
            if (RealmSession.isManaged()) {
                return arena3v3;
            }
            if (arena3v3 != null && !hasConfiguredTerrain(server.overworld()) && hasConfiguredTerrain(arena3v3)) {
                return arena3v3;
            }
        }
        return server.overworld();
    }

    public static boolean isArenaLevel(ServerLevel level) {
        return level != null && level == arenaLevel(level.getServer());
    }

    /** Strict validation for Zero Realm entry: requires myriad:arena_3v3, 3v3 configs, and solid base terrain. */
    public static String validateZeroRealmArena(MinecraftServer server) {
        if (server == null) return "server unavailable";
        ServerLevel arena = server.getLevel(ARENA_3V3_KEY);
        if (arena == null) return ARENA_3V3_ID.toString();
        Path world = server.getWorldPath(LevelResource.ROOT);
        Profile profile;
        try {
            profile = Profile.read(world, Mode.DUEL);
        } catch (IOException e) {
            return "myriad_arenas/3v3/" + e.getMessage();
        }
        for (Faction faction : Faction.values()) {
            BlockPos spawn = profile.lanes().fountains.getOrDefault(faction, profile.lanes().crystals.get(faction));
            if (spawn == null) {
                return "myriad_arenas/3v3/myriad_lane_layout.json (missing " + faction.getName() + " fountain/crystal)";
            }
            if (!hasSolidSupport(arena, spawn)) {
                return ARENA_3V3_ID + " (void at " + faction.getName() + " spawn "
                        + spawn.getX() + "," + spawn.getY() + "," + spawn.getZ() + ")";
            }
        }
        return null;
    }

    private static boolean hasConfiguredTerrain(ServerLevel level) {
        if (level == null) return false;
        BlockPos g = LaneSystem.respawnPoint(Faction.GUARDIAN);
        BlockPos d = LaneSystem.respawnPoint(Faction.DESTRUCTION);
        return g != null && d != null && hasSolidSupport(level, g) && hasSolidSupport(level, d);
    }

    public static boolean hasSolidSupport(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) return false;
        level.getChunk(pos);
        for (int dy = 1; dy <= 6; dy++) {
            if (!level.getBlockState(pos.below(dy)).isAir()) return true;
        }
        return false;
    }

    public static Path configuration(Path world, Mode mode, String file) {
        // Only enum values choose directories, never client-supplied paths. The shared lobby is not routed.
        return (mode == Mode.RIFT ? world : world.resolve("myriad_arenas").resolve(mode.id)).resolve(file);
    }
    public static Path configPath(MinecraftServer server, String file) {
        return configuration(server.getWorldPath(LevelResource.ROOT), active, file);
    }
    public static boolean available(MinecraftServer server, Mode mode) {
        return mode == Mode.RIFT || singleLaneReady(server.getWorldPath(LevelResource.ROOT));
    }
    public record ConfigStamp(FileTime modified, long bytes) {}

    /** A queued 3v3 arena can be repaired externally while the server is running. */
    public static List<ConfigStamp> configurationStamp(MinecraftServer server) {
        if (active != Mode.DUEL) return List.of();
        var world = server.getWorldPath(LevelResource.ROOT);
        var result = new ArrayList<ConfigStamp>(CONFIGS.length);
        for (String file : CONFIGS) {
            try {
                var stat = Files.readAttributes(configuration(world, active, file), BasicFileAttributes.class);
                result.add(new ConfigStamp(stat.lastModifiedTime(), stat.isRegularFile() ? stat.size() : -1));
            } catch (java.io.IOException error) {
                result.add(new ConfigStamp(null, -1));
            }
        }
        return List.copyOf(result);
    }

    private record Profile(LaneSystem.Layout lanes, Map<String, VisionSystem.BrushDraft> brushes,
            Map<String, MonsterManager.SpawnPoint> monsters, GameManager.VeinLayout veins, MapSystem.Layout map, MatchTempo tempo) {
        static Profile read(Path world, Mode mode) throws IOException {
            boolean required = mode == Mode.DUEL;
            return new Profile(
                    ArenaConfigFile.read(configuration(world, mode, CONFIGS[0]), required, root -> LaneSystem.decodeLayout(root, required)),
                    ArenaConfigFile.read(configuration(world, mode, CONFIGS[1]), required, VisionSystem::decodeBrushes),
                    ArenaConfigFile.read(configuration(world, mode, CONFIGS[2]), required, MonsterManager::decodeSpawns),
                    ArenaConfigFile.read(configuration(world, mode, CONFIGS[3]), required, GameManager::decodeVeins),
                    ArenaConfigFile.read(configuration(world, mode, CONFIGS[4]), required, root -> MapSystem.decodeLayout(root, required)),
                    required ? ArenaConfigFile.read(configuration(world, mode, CONFIGS[5]), false, MatchTempo::decode)
                            : riftTempo());
        }

        void activate(GameManager manager) {
            selectedTempo = tempo;
            LaneSystem.activateLayout(lanes);
            VisionSystem.activateBrushes(brushes);
            MonsterManager.activateSpawns(monsters);
            manager.activateVeins(veins);
            MapSystem.activate(map);
        }
    }

    public static boolean singleLaneReady(Path world) {
        try {
            Profile.read(world, Mode.DUEL);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Repaired configurations become live as a whole before allocating any player seat. */
    public static boolean refreshReadiness(MinecraftServer server) {
        // Launching without either faction's anchor would strand that team during preparation.
        // A fountain alone is sufficient on a timed map without crystals.
        if (active == Mode.RIFT) return LaneSystem.respawnPoint(Faction.GUARDIAN) != null
                && LaneSystem.respawnPoint(Faction.DESTRUCTION) != null;
        GameManager manager = GameManager.get();
        try {
            Profile profile = Profile.read(server.getWorldPath(LevelResource.ROOT), active);
            if (manager != null && manager.getPhase() == GameManager.Phase.WAITING) profile.activate(manager);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static void initialize(MinecraftServer server) {
        active = Mode.RIFT;
        configuredDimension = null;
        selectedTempo = MatchTempo.CHERRY_V4;
        var path = server.getWorldPath(LevelResource.ROOT).resolve(SELECTION);
        if (!Files.isRegularFile(path)) return;
        try {
            var root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            if (root.has("dimension") && root.get("dimension").isJsonPrimitive()) {
                Identifier dimId = Identifier.tryParse(root.get("dimension").getAsString());
                if (dimId != null) {
                    Identifier canonical = canonicalDimensionId(dimId);
                    configuredDimension = ResourceKey.create(Registries.DIMENSION, canonical);
                    if (!canonical.equals(dimId)) {
                        root.addProperty("dimension", canonical.toString());
                        ArenaConfigFile.save(path, root);
                    }
                }
            }
            Mode saved = Mode.byId(root.get("mode").getAsString());
            if (saved == Mode.DUEL) {
                selectedTempo = Profile.read(server.getWorldPath(LevelResource.ROOT), saved).tempo();
                active = saved;
            } else if (saved == null) {
                Myriad.LOGGER.warn("Saved arena unavailable; using original arena");
            }
        } catch (Exception error) { Myriad.LOGGER.warn("Cannot load arena selection", error); }
    }

    /** A failed administrative selection can report the file and field without changing the active map. */
    public static Component selectError(MinecraftServer server, String id) {
        Mode requested = Mode.byId(id);
        GameManager manager = GameManager.get();
        if (requested == null || manager == null || manager.getPhase() != GameManager.Phase.WAITING)
            return Component.translatable("message.myriad.arena_unavailable");
        Profile profile;
        try {
            profile = Profile.read(server.getWorldPath(LevelResource.ROOT), requested);
            if (active != requested) {
                Path target = server.getWorldPath(LevelResource.ROOT).resolve(SELECTION);
                var selection = new com.google.gson.JsonObject();
                selection.addProperty("mode", requested.id);
                if (!ArenaConfigFile.save(target, selection))
                    return Component.translatable("message.myriad.arena_unavailable").append(" · " + SELECTION);
            }
        } catch (IOException e) {
            Myriad.LOGGER.warn("Arena selection rejected: {}", e.getMessage());
            return Component.translatable("message.myriad.arena_unavailable").append(" · " + e.getMessage());
        }
        boolean switching = active != requested;
        active = requested;
        if (switching) {
            LaneSystem.resetArenaRuntime(server);
            MonsterManager.resetArenaRuntime(server);
            VisionSystem.clearTracking();
            manager.resetMatchObjectives();
            BaseRules.clear();
        }
        profile.activate(manager);
        MapSystem.tick(arenaLevel(server));
        MatchProgress.save(server);
        QueueLobby.arenaSelected(server);
        return null;
    }

    public static boolean select(MinecraftServer server, String id) {
        return selectError(server, id) == null;
    }
}
