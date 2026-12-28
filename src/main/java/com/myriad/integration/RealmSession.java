package com.myriad.integration;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.Myriad;
import com.myriad.game.BaseRules;
import com.myriad.game.FullGameReset;
import com.myriad.game.GameManager;
import com.myriad.game.GuideBook;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.ModState;
import com.myriad.game.VanillaSession;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.MatchTeams;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.BattleSnapshots;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.network.payload.SpectatorTargetPayload;
import com.myriad.player.PlayerLifecycleSystem;
import com.myriad.player.PlayerNames;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ReadOnlyScoreInfo;

/**
 * Coordinates Zero Realm (次元之界) multi-player session isolation, core ownership (mode 6),
 * precondition validation, reconnect handoff, and safe return to the Zero Realm main hall.
 */
public final class RealmSession {
    public static final int MYRIAD_GAME_ID = 6;
    public static final Vec3 CORE_POS = new Vec3(80.5, 68.5, 16.5);
    public static final String CORE_TAG = "game_core";
    public static final String CORE_OBJECTIVE = "you_xi";
    public static final Identifier LAUNCH_HALL_FUNCTION = Identifier.parse("game_realm:hall/launch_hall");
    public static final Vec3 HALL_SPAWN_POS = new Vec3(80.5, 65.0, 31.5);
    public static final float HALL_SPAWN_YAW = 180.0F;
    public static final float HALL_SPAWN_PITCH = 0.0F;

    private static final String STATE_FILE = "myriad_realm_session.json";
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();

    private static boolean managed;
    private static String sessionId = "";
    private static final Set<UUID> MEMBERS = new LinkedHashSet<>();
    private static final Set<UUID> PENDING_RESTORE = new LinkedHashSet<>();
    private static MinecraftServer writableServer;
    private static boolean coreChunkForced;

    private RealmSession() {}

    public static boolean isManaged() {
        return managed;
    }

    public static boolean isMember(UUID id) {
        return id != null && MEMBERS.contains(id);
    }

    public static Set<UUID> members() {
        return Set.copyOf(MEMBERS);
    }

    /** Scope administrative operations even while the global switch is being changed. */
    public static List<ServerPlayer> onlineParticipants(MinecraftServer server) {
        return managed ? onlineMembers(server) : List.copyOf(server.getPlayerList().getPlayers());
    }

    public static List<ServerPlayer> onlineMembers(MinecraftServer server) {
        if (server == null) return List.of();
        List<ServerPlayer> result = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (MEMBERS.contains(player.getUUID())) result.add(player);
        }
        return List.copyOf(result);
    }

    public static boolean isPendingRestore(UUID id) {
        return id != null && PENDING_RESTORE.contains(id);
    }

    public static boolean consumePendingRestore(MinecraftServer server, UUID id) {
        if (id == null || !PENDING_RESTORE.remove(id)) return false;
        save(server);
        return true;
    }

    public static boolean isRealmHost(MinecraftServer server) {
        if (server == null) return false;
        return managed || RealmGameCore.available() || server.getFunctions().get(LAUNCH_HALL_FUNCTION).isPresent();
    }

    public static boolean isInMyriadDimension(Entity entity) {
        if (entity == null) return false;
        var dim = entity.level().dimension();
        return LobbyMap.KEY.equals(dim)
                || TrainingGroundMap.KEY.equals(dim)
                || MatchArena.ARENA_3V3_KEY.equals(dim);
    }

    public static void clearRuntime() {
        managed = false;
        sessionId = "";
        MEMBERS.clear();
        PENDING_RESTORE.clear();
        writableServer = null;
        coreChunkForced = false;
    }

    public static void load(MinecraftServer server) {
        writableServer = null;
        clearRuntime();
        if (server == null || Boolean.getBoolean("myriad.combatTests")) {
            writableServer = server;
            return;
        }
        Path file = statePath(server);
        if (Files.isRegularFile(file)) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                managed = root.has("managed") && root.get("managed").getAsBoolean();
                sessionId = root.has("sessionId") ? root.get("sessionId").getAsString() : "";
                if (root.has("members") && root.get("members").isJsonArray()) {
                    for (JsonElement element : root.getAsJsonArray("members")) {
                        UUID id = parseUuid(element);
                        if (id != null) MEMBERS.add(id);
                    }
                }
                if (root.has("pendingRestore") && root.get("pendingRestore").isJsonArray()) {
                    for (JsonElement element : root.getAsJsonArray("pendingRestore")) {
                        UUID id = parseUuid(element);
                        if (id != null) PENDING_RESTORE.add(id);
                    }
                }
            } catch (Exception e) {
                Myriad.LOGGER.error("Failed to load Zero Realm session state {}", file, e);
            }
        }
        writableServer = server;
        if (managed) {
            setCoreChunkForced(server, true);
        }
    }

    /** Reconciles loaded session state after MatchProgress loads (including host session resets). */
    public static void reconcileAfterCheckpoint(MinecraftServer server) {
        if (server == null || !managed) return;
        if (!ModState.isEnabled()) {
            PENDING_RESTORE.addAll(MEMBERS);
            MEMBERS.clear();
            managed = false;
            sessionId = "";
            releaseCore(server);
            setCoreChunkForced(server, false);
            save(server);
        }
    }

    public static void save(MinecraftServer server) {
        if (server == null || server != writableServer || Boolean.getBoolean("myriad.combatTests")) return;
        try {
            JsonObject root = new JsonObject();
            root.addProperty("managed", managed);
            root.addProperty("sessionId", sessionId);
            JsonArray memberArray = new JsonArray();
            for (UUID id : MEMBERS) memberArray.add(id.toString());
            root.add("members", memberArray);
            JsonArray pendingArray = new JsonArray();
            for (UUID id : PENDING_RESTORE) pendingArray.add(id.toString());
            root.add("pendingRestore", pendingArray);

            Path target = statePath(server);
            Path temp = Files.createTempFile(target.getParent(), "myriad-realm-", ".tmp");
            try {
                Files.writeString(temp, JSON.toJson(root));
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (Exception e) {
            Myriad.LOGGER.error("Unable to save Zero Realm session state", e);
        }
    }

    private static Path statePath(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve(STATE_FILE);
    }

    private static UUID parseUuid(JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) return null;
        try {
            return UUID.fromString(element.getAsString());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static Entity findCoreEntity(MinecraftServer server) {
        if (server == null) return null;
        ServerLevel overworld = server.overworld();
        overworld.getChunk(BlockPos.containing(CORE_POS));
        List<Entity> candidates = overworld.getEntities((Entity) null, AABB.ofSize(CORE_POS, 4.0, 4.0, 4.0),
                e -> !e.isRemoved() && e.entityTags().contains(CORE_TAG));
        if (candidates.isEmpty()) {
            candidates = overworld.getEntities((Entity) null, AABB.ofSize(CORE_POS, 12.0, 8.0, 12.0),
                    e -> !e.isRemoved() && e.entityTags().contains(CORE_TAG));
        }
        return candidates.stream()
                .min(Comparator.comparingDouble(e -> e.position().distanceToSqr(CORE_POS)))
                .orElse(null);
    }

    public static int readCoreGameId(MinecraftServer server, Entity core) {
        if (server != null && RealmGameCore.available()) return RealmGameCore.mode(server);
        if (server == null || core == null) return -1;
        Objective obj = server.getScoreboard().getObjective(CORE_OBJECTIVE);
        if (obj == null) return -1;
        ReadOnlyScoreInfo info = server.getScoreboard().getPlayerScoreInfo(core, obj);
        return info == null ? 0 : info.value();
    }

    public static void setCoreGameId(MinecraftServer server, Entity core, int gameId) {
        if (server != null && RealmGameCore.available()) {
            RealmGameCore.setMode(server, gameId);
            return;
        }
        if (server == null || core == null) return;
        Objective obj = server.getScoreboard().getObjective(CORE_OBJECTIVE);
        if (obj == null) return;
        server.getScoreboard().getOrCreatePlayerScore(core, obj).set(gameId);
    }

    public static void releaseCore(MinecraftServer server) {
        if (server == null) return;
        if (RealmGameCore.available()) {
            if (RealmGameCore.mode(server) == MYRIAD_GAME_ID) RealmGameCore.setMode(server, 0);
            return;
        }
        Entity core = findCoreEntity(server);
        if (core == null) {
            Myriad.LOGGER.warn("Cannot release Zero Realm core: missing {} at {}", CORE_TAG, CORE_POS);
            return;
        }
        if (readCoreGameId(server, core) != MYRIAD_GAME_ID) {
            return;
        }
        var fn = server.getFunctions().get(LAUNCH_HALL_FUNCTION);
        if (fn.isEmpty()) {
            Myriad.LOGGER.warn("Missing Zero Realm return function {}", LAUNCH_HALL_FUNCTION);
            return;
        }
        var source = server.getFunctions().getGameLoopSender()
                .withEntity(core)
                .withLevel(server.overworld())
                .withPosition(core.position())
                .withSuppressedOutput();
        server.getFunctions().execute(fn.get(), source);
    }

    private static void setCoreChunkForced(MinecraftServer server, boolean forced) {
        if (server == null || RealmGameCore.available()) return;
        ChunkPos chunk = ChunkPos.containing(BlockPos.containing(CORE_POS));
        if (forced) {
            if (!coreChunkForced) {
                coreChunkForced = server.overworld().setChunkForced(chunk.x(), chunk.z(), true);
            }
        } else if (coreChunkForced) {
            server.overworld().setChunkForced(chunk.x(), chunk.z(), false);
            coreChunkForced = false;
        }
    }

    public static void connect(ServerPlayer player) {
        if (player == null) return;
        MinecraftServer server = player.level().getServer();
        if (server == null) return;

        // Keep the legacy checks in connect for older maps and the 0_realm 1.0.37 mixin targets.
        // A Java host needs neither an overworld entity nor a datapack.
        Entity core = null;
        if (!RealmGameCore.available()) {
            core = findCoreEntity(server);
            if (core == null) {
                reject(player, "minecraft:overworld (80.5, 68.5, 16.5) [tag=" + CORE_TAG + "]");
                return;
            }
            Objective obj = server.getScoreboard().getObjective(CORE_OBJECTIVE);
            if (obj == null) {
                reject(player, "scoreboard objective '" + CORE_OBJECTIVE + "'");
                return;
            }
            if (server.getFunctions().get(LAUNCH_HALL_FUNCTION).isEmpty()) {
                reject(player, "function " + LAUNCH_HALL_FUNCTION);
                return;
            }
        }
        int coreGameId = readCoreGameId(server, core);
        if (coreGameId != 0 && coreGameId != MYRIAD_GAME_ID) {
            player.sendSystemMessage(Component.translatable("message.myriad.realm_core_occupied", coreGameId));
            return;
        }
        ServerLevel lobbyLevel = server.getLevel(LobbyMap.KEY);
        if (lobbyLevel == null || !LobbyMap.prepare(lobbyLevel)) {
            reject(player, LobbyMap.ID + " / data/myriad/structure/lobby.nbt");
            return;
        }
        ServerLevel trainingLevel = server.getLevel(TrainingGroundMap.KEY);
        if (trainingLevel == null || !TrainingGroundMap.prepare(trainingLevel)) {
            reject(player, TrainingGroundMap.ID + " / data/myriad/structure/training_ground.nbt");
            return;
        }
        String arenaError = MatchArena.validateZeroRealmArena(server);
        if (arenaError != null) {
            reject(player, arenaError);
            return;
        }

        // If player is already an active member, route cleanly without recapturing snapshot.
        if (managed && ModState.isEnabled() && MEMBERS.contains(player.getUUID())) {
            routeActiveMember(player);
            return;
        }

        // 2. Open managed session if needed (transactional with rollback).
        boolean openingSession = !managed || !ModState.isEnabled();
        boolean prevManaged = managed;
        String prevSessionId = sessionId;
        boolean prevModEnabled = ModState.isEnabled();
        String prevModSession = ModState.session();

        if (openingSession) {
            GameManager manager = GameManager.get();
            if (manager == null) {
                GameManager.create();
                manager = GameManager.get();
                manager.setServer(server);
            }
            if (manager.getPhase() == GameManager.Phase.WAITING) {
                if (MatchArena.active() != MatchArena.Mode.DUEL) {
                    Component err = MatchArena.selectError(server, MatchArena.Mode.DUEL.id);
                    if (err != null) {
                        player.sendSystemMessage(err);
                        return;
                    }
                } else {
                    MatchArena.refreshReadiness(server);
                }
            }
            managed = true;
            ModState.openManagedSession(server);
            sessionId = ModState.session();
            MEMBERS.clear();
            setCoreGameId(server, core, MYRIAD_GAME_ID);
            setCoreChunkForced(server, true);
        }

        // 3. Join player into Myriad.
        UUID id = player.getUUID();
        boolean hadPending = PENDING_RESTORE.remove(id);
        if (VanillaSession.hasSnapshot(player)) {
            VanillaSession.restoreWithoutTeleport(player);
        }
        VanillaSession.capture(player);
        MEMBERS.add(id);
        PlayerLifecycleSystem.clearMatchPlayerState(player);
        PlayerLifecycleSystem.resetForHostSession(player);
        player.setGameMode(GameType.ADVENTURE);

        if (!LobbySystem.teleportToLobby(player)) {
            MEMBERS.remove(id);
            VanillaSession.restoreWithoutTeleport(player);
            if (hadPending) PENDING_RESTORE.add(id);
            if (openingSession) {
                managed = prevManaged;
                sessionId = prevSessionId;
                ModState.resume(prevModEnabled, prevModSession);
                if (coreGameId == 0) {
                    releaseCore(server);
                    setCoreChunkForced(server, false);
                } else {
                    setCoreGameId(server, core, coreGameId);
                }
            }
            reject(player, LobbyMap.ID.toString());
            return;
        }

        // Each host-selected player has already been initialized for this reset generation.
        FullGameReset.markSynced(player);
        GuideBook.give(player);
        MatchTeams.sync(server);
        QueueLobby.sync(player);
        BattleSnapshots.syncPlayerHud(player, true);
        PlayerNames.refresh(player);
        save(server);
        MatchProgress.save(server);
    }

    private static void routeActiveMember(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        GameManager manager = GameManager.get();
        if (HeroRespawnSystem.isWaiting(player)) {
            HeroRespawnSystem.onReconnect(player);
        } else if (manager != null && manager.isParticipant(player.getUUID())
                && manager.getPhase() != GameManager.Phase.WAITING) {
            ServerLevel arena = MatchArena.arenaLevel(server);
            if (arena != null && player.level() != arena) {
                LaneSystem.teleportPlayersToBases(arena, List.of(player));
            }
            player.setGameMode(GameType.ADVENTURE);
        } else if (!LobbyMap.isLobby(player.level()) && !TrainingGround.isTraining(player)) {
            LobbySystem.teleportToLobby(player);
        }
        GuideBook.give(player);
        MatchTeams.sync(server);
        QueueLobby.sync(player);
        BattleSnapshots.syncPlayerHud(player, true);
        PlayerNames.refresh(player);
    }

    private static void reject(ServerPlayer player, String missingTarget) {
        Myriad.LOGGER.warn("[zero_realm] rejected {} entry; missing or unready: {}",
                player.getName().getString(), missingTarget);
        player.sendSystemMessage(Component.translatable("message.myriad.realm_entry_missing", missingTarget));
    }

    /** Player-initiated return to the Zero Realm main hall (`/myriad exit`, UI button, or 3D anchor). */
    public static boolean exitPlayer(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) return false;
        MinecraftServer server = player.level().getServer();
        if (!managed || !MEMBERS.contains(player.getUUID())) {
            player.sendSystemMessage(Component.translatable("message.myriad.exit_realm_only"));
            return false;
        }
        GameManager manager = GameManager.get();
        // The seat is released only when the ending has finished and the player is back in the lobby.
        if (manager != null && manager.isParticipant(player.getUUID())) {
            player.sendSystemMessage(Component.translatable("message.myriad.exit_match_running"));
            return false;
        }

        UUID id = player.getUUID();
        cleanupExitingMember(server, player);
        MEMBERS.remove(id);
        PENDING_RESTORE.remove(id);

        boolean noMembersLeft = MEMBERS.isEmpty();
        boolean waitingAllOffline = (manager == null || manager.getPhase() == GameManager.Phase.WAITING
                || manager.getPhase() == GameManager.Phase.ENDED)
                && onlineMembers(server).isEmpty();
        if (noMembersLeft || waitingAllOffline) {
            closeSessionAndReleaseCore(server);
        }

        restoreHallPlayer(player);
        save(server);
        MatchProgress.save(server);
        return true;
    }

    private static void cleanupExitingMember(MinecraftServer server, ServerPlayer player) {
        if (TrainingGround.isTraining(player)) {
            TrainingGround.leaveWithoutTeleport(player);
        }
        TrainingGround.discardSnapshot(player);
        QueueLobby.removeMember(player.getUUID());
        HeroRespawnSystem.reset(server, List.of(player.getUUID()));
        PlayerLifecycleSystem.clearMatchPlayerState(player);
        BaseRules.logout(player);
        TacticalSupplySystem.clearPlayer(player);
        VisionSystem.clearPlayer(player);
        MatchTeams.removePlayer(server, player);
        player.closeContainer();
        player.setCamera(player);
        Packets.sendToPlayer(player, new SpectatorTargetPayload(false, ""));
        Packets.sendToPlayer(player, new NetworkSetup.DashPayload(0, 0, 0, 0));
        Packets.sendToPlayer(player, new NetworkSetup.PickStatePayload(1, "", "", "", -1, -1, Map.of(), Map.of()));
    }

    public static void onPlayerDisconnect(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) return;
        MinecraftServer server = player.level().getServer();
        if (!managed || !MEMBERS.contains(player.getUUID())) return;
        GameManager manager = GameManager.get();
        if (manager != null && (manager.getPhase() == GameManager.Phase.PICKING
                || manager.getPhase() == GameManager.Phase.PLAYING)) {
            // Keep mode 6 for reconnect during draft/match.
            return;
        }
        // WAITING / ENDED: if no other member remains online, release the core and defer offline snapshots.
        boolean anyOtherOnline = false;
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            if (!online.getUUID().equals(player.getUUID()) && MEMBERS.contains(online.getUUID())) {
                anyOtherOnline = true;
                break;
            }
        }
        if (!anyOtherOnline) {
            closeSessionAndReleaseCore(server);
        }
    }

    /** Closes the active Zero Realm session, queues offline members for one-time restore, and releases core. */
    public static void closeSessionAndReleaseCore(MinecraftServer server) {
        if (server == null) return;
        PENDING_RESTORE.addAll(MEMBERS);
        MEMBERS.clear();
        managed = false;
        sessionId = "";
        TrainingGround.closeAll(server);
        ModState.setEnabled(false);
        ServerLevel arena = MatchArena.arenaLevel(server);
        if (arena != null) LaneSystem.clearPreview(arena);
        if (GameManager.get() != null) GameManager.get().resetAllForRealmClose(server);
        QueueLobby.reset(server);
        TrainingMode.setEnabled(false);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoGoldCost(false);
        TrainingMode.setNoMana(false);
        ModEntityTracker.clearMyriadDimensions(server);
        releaseCore(server);
        setCoreChunkForced(server, false);
        save(server);
        MatchProgress.save(server);
    }

    /** Administrative `/myriad mod off` during a Zero Realm session: returns all online members cleanly. */
    public static void closeAllByAdmin(MinecraftServer server) {
        if (server == null) return;
        List<ServerPlayer> activeOnline = onlineMembers(server);
        for (ServerPlayer member : activeOnline) {
            cleanupExitingMember(server, member);
        }
        PENDING_RESTORE.addAll(MEMBERS);
        for (ServerPlayer member : activeOnline) {
            PENDING_RESTORE.remove(member.getUUID());
        }
        MEMBERS.clear();
        managed = false;
        sessionId = "";
        ModState.setEnabled(false);
        ServerLevel arena = MatchArena.arenaLevel(server);
        if (arena != null) LaneSystem.clearPreview(arena);
        if (GameManager.get() != null) GameManager.get().resetAllForRealmClose(server);
        QueueLobby.reset(server);
        TrainingMode.setEnabled(false);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoGoldCost(false);
        TrainingMode.setNoMana(false);
        ModEntityTracker.clearMyriadDimensions(server);
        releaseCore(server);
        setCoreChunkForced(server, false);
        for (ServerPlayer member : activeOnline) restoreHallPlayer(member);
        save(server);
        MatchProgress.save(server);
    }

    /**
     * Handles Zero Realm reconnect check (`zero_realm:server_game_reconnect`).
     * Returns true only if Myriad takes ownership of this login; otherwise performs idempotent
     * one-time cleanup/restore if the player has stale snapshots from a closed session.
     */
    public static boolean handleReconnect(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) return false;
        MinecraftServer server = player.level().getServer();
        UUID id = player.getUUID();
        if (managed && ModState.isEnabled() && MEMBERS.contains(id)) {
            if (TrainingGround.hasSnapshot(player) || TrainingGround.isTraining(player.level())) {
                TrainingGround.onLogin(player);
            }
            routeActiveMember(player);
            return true;
        }
        if (consumePendingRestore(server, id)
                || VanillaSession.hasSnapshot(player)
                || TrainingGround.hasSnapshot(player)
                || isInMyriadDimension(player)) {
            completePendingExit(player);
        }
        return false;
    }

    /** One-time idempotent restore back to the Zero Realm hall for players whose session closed offline. */
    public static void completePendingExit(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) return;
        MinecraftServer server = player.level().getServer();
        PENDING_RESTORE.remove(player.getUUID());
        MEMBERS.remove(player.getUUID());
        TrainingGround.discardSnapshot(player);
        QueueLobby.removeMember(player.getUUID());
        HeroRespawnSystem.reset(server, List.of(player.getUUID()));
        PlayerLifecycleSystem.clearMatchPlayerState(player);
        BaseRules.logout(player);
        TacticalSupplySystem.clearPlayer(player);
        VisionSystem.clearPlayer(player);
        MatchTeams.removePlayer(server, player);
        restoreHallPlayer(player);
        save(server);
    }

    private static void restoreHallPlayer(ServerPlayer player) {
        VanillaSession.restoreWithoutTeleport(player);
        teleportToZeroRealmHall(player);
        FullGameReset.markSynced(player);
        BattleSnapshots.syncPlayerHud(player, true);
        QueueLobby.clearClient(player);
        PlayerNames.refresh(player);
    }

    public static void teleportToZeroRealmHall(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) return;
        ServerLevel overworld = player.level().getServer().overworld();
        player.setCamera(player);
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        player.clearFire();
        player.setRespawnPosition(new ServerPlayer.RespawnConfig(
                LevelData.RespawnData.of(overworld.dimension(), BlockPos.containing(HALL_SPAWN_POS),
                        HALL_SPAWN_YAW, HALL_SPAWN_PITCH), true), false);
        player.teleportTo(overworld, HALL_SPAWN_POS.x, HALL_SPAWN_POS.y, HALL_SPAWN_POS.z,
                Set.of(), HALL_SPAWN_YAW, HALL_SPAWN_PITCH, true);
        player.setYRot(HALL_SPAWN_YAW);
        player.setXRot(HALL_SPAWN_PITCH);
    }
}
