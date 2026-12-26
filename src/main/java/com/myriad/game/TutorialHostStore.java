package com.myriad.game;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.Myriad;
import com.myriad.network.Packets;
import com.myriad.network.payload.TutorialActionPayload;
import com.myriad.network.payload.TutorialPromptPayload;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * Host-local persistent registry tracking which players have skipped or completed the MYRIAD
 * onboarding tutorial. Stored on the host machine under {@code config/myriad-tutorial-players.json}
 * so any player who skips or finishes is remembered locally by the host as a non-new player.
 */
public final class TutorialHostStore {
    public static final String STATUS_NEW = "new";
    public static final String STATUS_SKIPPED = "skipped";
    public static final String STATUS_COMPLETED = "completed";

    private static final String FILE_NAME = "myriad-tutorial-players.json";
    private static final int FORMAT_VERSION = 1;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    public record PlayerRecord(String name, boolean newPlayer, String status, String updatedAt) {}

    private static final Map<UUID, PlayerRecord> RECORDS = new LinkedHashMap<>();
    private static boolean loaded;
    private static Path customPathForTest;

    private TutorialHostStore() {}

    /** Resolves the host-local JSON file path (null when running isolated combatTests without override). */
    public static synchronized Path storagePath() {
        if (customPathForTest != null) {
            return customPathForTest;
        }
        if (Boolean.getBoolean("myriad.combatTests")) {
            return null;
        }
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    /** Test hook to verify real disk persistence and reload in an isolated temporary path. */
    public static synchronized void useTestStoragePath(Path path) {
        customPathForTest = path;
        RECORDS.clear();
        loaded = false;
        load();
    }

    /** Restores default storage resolution after a test. */
    public static synchronized void resetTestStorage() {
        customPathForTest = null;
        RECORDS.clear();
        loaded = false;
    }

    public static synchronized void load() {
        RECORDS.clear();
        loaded = true;
        Path path = storagePath();
        if (path == null || !Files.isRegularFile(path)) {
            return;
        }
        try {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                return;
            }
            JsonObject root = parsed.getAsJsonObject();
            if (!root.has("players") || !root.get("players").isJsonObject()) {
                return;
            }
            JsonObject players = root.getAsJsonObject("players");
            for (var entry : players.entrySet()) {
                UUID id = parseUuid(entry.getKey());
                if (id == null || !entry.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject obj = entry.getValue().getAsJsonObject();
                String name = obj.has("name") && obj.get("name").isJsonPrimitive()
                        ? obj.get("name").getAsString() : "";
                boolean isNew = obj.has("newPlayer") && obj.get("newPlayer").isJsonPrimitive()
                        && obj.get("newPlayer").getAsBoolean();
                String status = obj.has("status") && obj.get("status").isJsonPrimitive()
                        ? obj.get("status").getAsString()
                        : (isNew ? STATUS_NEW : STATUS_SKIPPED);
                String updatedAt = obj.has("updatedAt") && obj.get("updatedAt").isJsonPrimitive()
                        ? obj.get("updatedAt").getAsString() : "";
                RECORDS.put(id, new PlayerRecord(name, isNew, status, updatedAt));
            }
        } catch (IOException | RuntimeException e) {
            Myriad.LOGGER.error("Failed to load host-local tutorial player registry {}", path, e);
        }
    }

    private static synchronized void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    public static synchronized boolean isNewPlayer(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        ensureLoaded();
        PlayerRecord record = RECORDS.get(playerId);
        return record == null || record.newPlayer();
    }

    public static synchronized PlayerRecord recordOf(UUID playerId) {
        if (playerId == null) {
            return null;
        }
        ensureLoaded();
        return RECORDS.get(playerId);
    }

    public static synchronized String statusOf(UUID playerId) {
        PlayerRecord record = recordOf(playerId);
        if (record == null || record.newPlayer()) {
            return STATUS_NEW;
        }
        return record.status() == null || record.status().isBlank() ? STATUS_SKIPPED : record.status();
    }

    public static synchronized void markNonNewPlayer(ServerPlayer player, String status) {
        if (player == null) {
            return;
        }
        markNonNewPlayer(player.getUUID(), player.getName().getString(), status);
    }

    public static synchronized void markNonNewPlayer(UUID playerId, String playerName, String status) {
        if (playerId == null) {
            return;
        }
        ensureLoaded();
        String safeStatus = STATUS_COMPLETED.equals(status) ? STATUS_COMPLETED : STATUS_SKIPPED;
        RECORDS.put(playerId, new PlayerRecord(
                playerName == null ? "" : playerName,
                false,
                safeStatus,
                Instant.now().toString()));
        save();
    }

    public static synchronized boolean resetPlayer(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        ensureLoaded();
        boolean removed = RECORDS.remove(playerId) != null;
        if (removed) {
            save();
        }
        return removed;
    }

    /** Sends the tutorial choice prompt to a player only if they are still marked as a new player on the host. */
    public static void offerIfNew(ServerPlayer player) {
        if (player == null || !ModState.isActiveFor(player)) {
            return;
        }
        if (isNewPlayer(player.getUUID())) {
            Packets.sendToPlayer(player, new TutorialPromptPayload(TutorialPromptPayload.MODE_PROMPT, true));
        }
    }

    /** Opens the illustrated tutorial directly (e.g., via `/myriad tutorial`). */
    public static void openFor(ServerPlayer player) {
        if (player == null) {
            return;
        }
        Packets.sendToPlayer(player, new TutorialPromptPayload(
                TutorialPromptPayload.MODE_DIRECT, isNewPlayer(player.getUUID())));
    }

    /** Forces the onboarding choice dialog (e.g., via `/myriad tutorial prompt`). */
    public static void promptFor(ServerPlayer player) {
        if (player == null) {
            return;
        }
        Packets.sendToPlayer(player, new TutorialPromptPayload(
                TutorialPromptPayload.MODE_PROMPT, isNewPlayer(player.getUUID())));
    }

    /** Handles C2S tutorial skip / completion packets authoritatively on the host server. */
    public static void handleAction(ServerPlayer player, int action) {
        if (player == null) {
            return;
        }
        if (action == TutorialActionPayload.ACTION_SKIP) {
            markNonNewPlayer(player, STATUS_SKIPPED);
            player.sendSystemMessage(Component.translatable("message.myriad.tutorial_skipped"));
        } else if (action == TutorialActionPayload.ACTION_COMPLETE) {
            markNonNewPlayer(player, STATUS_COMPLETED);
            player.sendSystemMessage(Component.translatable("message.myriad.tutorial_completed"));
        }
    }

    private static synchronized void save() {
        Path path = storagePath();
        if (path == null) {
            return;
        }
        JsonObject root = new JsonObject();
        root.addProperty("version", FORMAT_VERSION);
        JsonObject players = new JsonObject();
        for (var entry : RECORDS.entrySet()) {
            PlayerRecord r = entry.getValue();
            JsonObject obj = new JsonObject();
            obj.addProperty("name", r.name());
            obj.addProperty("newPlayer", r.newPlayer());
            obj.addProperty("status", r.status());
            obj.addProperty("updatedAt", r.updatedAt());
            players.add(entry.getKey().toString(), obj);
        }
        root.add("players", players);
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(tmp, JSON.toJson(root) + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            Myriad.LOGGER.error("Failed to save host-local tutorial player registry {}", path, e);
        }
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
