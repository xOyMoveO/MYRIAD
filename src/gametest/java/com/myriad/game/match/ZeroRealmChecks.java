package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.game.GameManager;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.network.RoomProtocol.*;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.VanillaSession;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lobby.LobbyEntities;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.integration.RealmConnector;
import com.myriad.integration.RealmParticipation;
import com.myriad.integration.RealmReconnect;
import com.myriad.integration.RealmSession;
import com.myriad.player.PlayerDataProvider;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.payload.MatchReportPayload;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;

/** Dedicated-server end-to-end checks for Zero Realm (次元之界) integration, isolation, and lifecycle. */
public final class ZeroRealmChecks {
    private ZeroRealmChecks() {}

    public static void run(MinecraftServer server, BiConsumer<Boolean, String> check) throws Exception {
        Path world = server.getWorldPath(LevelResource.ROOT);
        Path packRoot = world.resolve("datapacks/zero_realm_test");
        Path fnFile = packRoot.resolve("data/game_realm/function/hall/launch_hall.mcfunction");
        Files.createDirectories(fnFile.getParent());
        Files.writeString(packRoot.resolve("pack.mcmeta"),
                "{\"pack\":{\"description\":\"zero realm test\",\"min_format\":[121,0],\"max_format\":[121,0]}}\n");
        Files.writeString(fnFile, "scoreboard players set @s you_xi 0\n");
        server.getPackRepository().reload();
        var selectedPacks = new ArrayList<>(server.getPackRepository().getSelectedIds());
        if (!selectedPacks.contains("file/zero_realm_test")) {
            selectedPacks.add("file/zero_realm_test");
        }
        var reloadFuture = server.reloadResources(selectedPacks);
        server.managedBlock(reloadFuture::isDone);
        reloadFuture.join();
        check.accept(server.getFunctions().get(
                        net.minecraft.resources.Identifier.parse("game_realm:hall/launch_hall")).isPresent(),
                "zero_realm_test launch_hall function loaded");

        var scoreboard = server.getScoreboard();
        Objective obj = scoreboard.getObjective(RealmSession.CORE_OBJECTIVE);
        if (obj == null) {
            obj = scoreboard.addObjective(RealmSession.CORE_OBJECTIVE, ObjectiveCriteria.DUMMY,
                    net.minecraft.network.chat.Component.literal("you_xi"),
                    ObjectiveCriteria.RenderType.INTEGER, true, null);
        }

        ServerLevel overworld = server.overworld();
        overworld.getChunk(BlockPos.containing(RealmSession.CORE_POS));
        ArmorStand core = EntityTypes.ARMOR_STAND.create(overworld, EntitySpawnReason.COMMAND);
        core.setPos(RealmSession.CORE_POS.x, RealmSession.CORE_POS.y, RealmSession.CORE_POS.z);
        core.addTag(RealmSession.CORE_TAG);
        overworld.addFreshEntity(core);
        RealmSession.setCoreGameId(server, core, 0);

        // Verify all three migrated dimensions are registered under myriad:* and runnable via /execute in.
        check.accept("myriad:lobby".equals(LobbyMap.ID.toString())
                        && "myriad:arena_3v3".equals(MatchArena.ARENA_3V3_ID.toString())
                        && "myriad:training_ground".equals(TrainingGroundMap.ID.toString()),
                "Canonical dimension IDs use myriad:lobby, myriad:arena_3v3, myriad:training_ground");
        for (String dim : List.of("myriad:lobby", "myriad:arena_3v3", "myriad:training_ground")) {
            int queried = server.getCommands().getDispatcher().execute(
                    "execute in " + dim + " run time query gametime", server.createCommandSourceStack());
            check.accept(queried >= 0, "Command execute in " + dim + " run time query gametime succeeds");
        }

        // Verify MatchArena legacy dimension compatibility and rewrite.
        Path selectionFile = world.resolve("myriad_arena_selection.json");
        byte[] selectionBackup = Files.isRegularFile(selectionFile) ? Files.readAllBytes(selectionFile) : null;
        try {
            for (String legacyDim : List.of("six_myriad:arena_3v3", "minecraft:arena_3v3")) {
                Files.writeString(selectionFile, "{\"mode\":\"3v3\",\"dimension\":\"" + legacyDim + "\"}\n");
                MatchArena.initialize(server);
                check.accept(MatchArena.arenaLevel(server) == server.getLevel(MatchArena.ARENA_3V3_KEY),
                        "MatchArena.initialize resolves legacy dimension " + legacyDim + " to myriad:arena_3v3");
                String rewritten = Files.readString(selectionFile);
                check.accept(rewritten.contains("\"myriad:arena_3v3\"") && !rewritten.contains(legacyDim),
                        "MatchArena.initialize rewrites legacy dimension " + legacyDim + " back as myriad:arena_3v3");
            }
        } finally {
            if (selectionBackup != null) Files.write(selectionFile, selectionBackup);
            else Files.deleteIfExists(selectionFile);
            MatchArena.initialize(server);
        }

        // Prepare 3v3 arena configs + solid fountain terrain in myriad:arena_3v3.
        Path arenaDir = world.resolve("myriad_arenas/3v3");
        Files.createDirectories(arenaDir);
        for (String name : List.of("myriad_lane_layout.json", "myriad_brush_zones.json",
                "myriad_monster_spawns.json", "myriad_vein_spawns.json", "myriad_minimap.json")) {
            try (var fixture = ZeroRealmChecks.class.getResourceAsStream("/arena-fixture/myriad_arenas/3v3/" + name)) {
                if (fixture == null) throw new IllegalStateException("Missing arena fixture " + name);
                Files.copy(fixture, arenaDir.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }

        var connector = new RealmConnector();
        var active = new RealmParticipation();
        var reconnect = new RealmReconnect();
        var players = new ArrayList<ServerPlayer>();
        var channels = new ArrayList<EmbeddedChannel>();
        try {
            var deliveries = new ArrayList<Delivery>();
            var playerA = createPlayer(server, channels, players, 101, deliveries);
            ServerPlayer playerB = createPlayer(server, channels, players, 102, deliveries);
            ServerPlayer playerC = createPlayer(server, channels, players, 103, deliveries);

            ItemStack aSword = new ItemStack(Items.DIAMOND_SWORD);
            ItemStack bBread = new ItemStack(Items.BREAD, 7);
            playerA.getInventory().setItem(0, aSword.copy());
            playerB.getInventory().setItem(2, bBread.copy());

            // 1. Precondition failure: arena_3v3 has void terrain -> reject cleanly.
            connector.accept(playerA);
            check.accept(!RealmSession.isManaged() && !ModState.isEnabled()
                            && RealmSession.readCoreGameId(server, core) == 0
                            && playerA.level() == overworld && !active.test(playerA),
                    "Missing terrain in myriad:arena_3v3 rejects entry cleanly without mutating core or player");

            // Place solid support blocks at fixture 3v3 guardian (264, 64, 72) & destruction (408, 64, 72) fountains.
            ServerLevel arena3v3 = server.getLevel(MatchArena.ARENA_3V3_KEY);
            check.accept(arena3v3 != null, "myriad:arena_3v3 dimension is loaded");
            placePlatform(arena3v3, 264, 64, 72);
            placePlatform(arena3v3, 408, 64, 72);

            // 2. Occupied by Dream (you_xi = 7) -> reject cleanly.
            RealmSession.setCoreGameId(server, core, 7);
            connector.accept(playerA);
            check.accept(!RealmSession.isManaged() && RealmSession.readCoreGameId(server, core) == 7
                            && playerA.level() == overworld,
                    "Core occupied by game 7 rejects Myriad entry");
            RealmSession.setCoreGameId(server, core, 0);

            // 3. Player A enters Myriad, Player B stays in overworld -> full isolation.
            connector.accept(playerA);
            check.accept(RealmSession.isManaged() && ModState.isEnabled()
                            && RealmSession.readCoreGameId(server, core) == 6
                            && active.test(playerA) && !active.test(playerB)
                            && LobbyMap.isLobby(playerA.level()) && playerB.level() == overworld,
                    "Player A enters myriad:lobby (you_xi=6) while Player B stays isolated in overworld");
            var outside = playerB.position();
            var speed = playerB.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
            double original = speed.getBaseValue();
            speed.setBaseValue(.123);
            var dispatcher = server.getCommands().getDispatcher();
            var console = server.createCommandSourceStack();
            check.accept(dispatcher.execute("myriad mod on", console) == 1 && playerB.level() == overworld
                            && outside.equals(playerB.position()) && speed.getBaseValue() == .123,
                    "Repeated activation leaves unjoined players at their location with their attributes");
            var before = playerA.gameMode.getGameModeForPlayer();
            boolean retired=false;
            try { dispatcher.execute("myriad ai spectate",console); }
            catch (com.mojang.brigadier.exceptions.CommandSyntaxException expected) { retired=true; }
            check.accept(retired && !MatchRooms.waiting() && GameManager.get().getPhase()==GameManager.Phase.WAITING,
                    "retired command cannot reset or start an exhibition");
            MatchRooms.manage(server,"fixture","grant "+playerA.getUUID());
            playerA.rejectSpectatorTravel = true;
            check.accept(!exhibition(playerA)
                            && playerA.gameMode.getGameModeForPlayer() == before && LobbyMap.isLobby(playerA.level())
                            && !com.myriad.game.lobby.MatchSpectators.watching(playerA),
                    "Rejected spectator teleport rolls back mode and watcher marker");
            playerA.rejectSpectatorTravel = false;
            GameManager.get().resetToLobby(server, true);
            for (var source : List.of(console, console.withEntity(playerA))) {
                check.accept(exhibition(playerA)
                                && playerA.isSpectator() && com.myriad.game.lobby.MatchSpectators.watching(playerA)
                                && playerA.level() == arena3v3 && playerB.level() == overworld
                                && outside.equals(playerB.position()) && speed.getBaseValue() == .123,
                        "Exhibition admits members only and saves the previous mode");
                if (source.getEntity() == playerA) {
                    disconnectPlayer(server, playerA);
                    reconnectPlayer(server, playerA);
                    check.accept(reconnect.test(playerA) && !playerA.isSpectator()
                                    && !com.myriad.game.lobby.MatchSpectators.watching(playerA),
                            "A reconnecting viewer leaves spectating without losing membership");
                }
                GameManager.get().resetToLobby(server, true);
                check.accept(playerA.gameMode.getGameModeForPlayer() == before && LobbyMap.isLobby(playerA.level())
                                && !com.myriad.game.lobby.MatchSpectators.watching(playerA),
                        "Exhibition viewer returns to the lobby and original game mode");
            }
            speed.setBaseValue(original);
            check.accept(playerB.getInventory().getItem(2).getCount() == 7
                            && playerB.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                            && !VanillaSession.hasSnapshot(playerB),
                    "Player B inventory, gamemode, and session remain untouched");
            check.accept(!ServerLivingEntityEvents.ALLOW_DAMAGE.invoker().allowDamage(
                            playerB, overworld.damageSources().playerAttack(playerA), 5.0F),
                    "Cross-mode PvP between Myriad player A and hall player B is blocked");

            PlayerDataProvider.onServerTick(server);
            ServerLevel lobby = server.getLevel(LobbyMap.KEY);
            Interaction exitInteraction = lobby.getEntitiesOfClass(Interaction.class,
                    new net.minecraft.world.phys.AABB(LobbyMap.REALM_EXIT_ANCHOR, LobbyMap.REALM_EXIT_ANCHOR).inflate(2.0),
                    e -> e.entityTags().contains(LobbyEntities.TAG_REALM_EXIT_INTERACTION))
                    .stream().findFirst().orElse(null);
            check.accept(exitInteraction != null,
                    "Zero Realm exit Interaction entity spawns at (0.5, 65.0, 16.5) in myriad:lobby");

            // Verify LobbyWorldData persists under data/minecraft/myriad.dat without touching data/myriad/lobby.dat.
            Path lobbyDimDir = world.resolve("dimensions/myriad/lobby");
            Path siblingLobbyDat = lobbyDimDir.resolve("data/myriad/lobby.dat");
            Files.createDirectories(siblingLobbyDat.getParent());
            byte[] sentinelBytes = new byte[]{1, 2, 3, 4};
            Files.write(siblingLobbyDat, sentinelBytes);
            lobby.getDataStorage().saveAndJoin();
            Path myriadSavedDat = lobbyDimDir.resolve("data/minecraft/myriad.dat");
            check.accept(Files.isRegularFile(myriadSavedDat)
                            && java.util.Arrays.equals(Files.readAllBytes(siblingLobbyDat), sentinelBytes),
                    "LobbyWorldData saves to dimensions/myriad/lobby/data/minecraft/myriad.dat and preserves data/myriad/lobby.dat");
            check.accept(LobbyMap.placedVersion(lobby) == LobbyMap.STRUCTURE_VERSION && LobbyMap.prepare(lobby),
                    "LobbyMap.prepare recognizes existing minecraft:myriad SavedData without re-initializing");
            Files.deleteIfExists(siblingLobbyDat);

            // 4. Player B joins, Player A exits via 3D anchor -> B remains in Myriad, you_xi remains 6.
            connector.accept(playerB);
            check.accept(active.test(playerB) && LobbyMap.isLobby(playerB.level()),
                    "Player B joins active Myriad session");
            connector.accept(playerB);
            check.accept(RealmSession.members().size() == 2 && active.test(playerA) && active.test(playerB),
                    "Repeated admission preserves both independent player sessions");
            com.myriad.game.FullGameReset.execute(server);
            check.accept(active.test(playerA) && active.test(playerB)
                            && LobbyMap.isLobby(playerA.level()) && LobbyMap.isLobby(playerB.level())
                            && RealmSession.readCoreGameId(server, core) == RealmSession.MYRIAD_GAME_ID
                            && VanillaSession.hasSnapshot(playerA) && VanillaSession.hasSnapshot(playerB),
                    "Reset returns both members to the lobby without releasing their core or inventory snapshots");
            InteractionResult exitClick = UseEntityCallback.EVENT.invoker().interact(
                    playerA, lobby, InteractionHand.MAIN_HAND, exitInteraction, new EntityHitResult(exitInteraction));
            check.accept(exitClick == InteractionResult.FAIL && !active.test(playerA) && active.test(playerB)
                            && RealmSession.readCoreGameId(server, core) == 6
                            && playerA.level() == overworld
                            && playerA.position().distanceTo(RealmSession.HALL_SPAWN_POS) < 0.2
                            && playerA.getInventory().getItem(0).is(Items.DIAMOND_SWORD),
                    "Player A exits via 3D anchor to Zero Realm hall with vanilla loadout restored while B remains");

            // 5. Player B enters training ground and disconnects while WAITING (last online member) -> releases core (0).
            check.accept(TrainingGround.enter(playerB) && TrainingGround.isTraining(playerB)
                            && playerB.level().dimension().equals(TrainingGroundMap.KEY),
                    "Player B enters myriad:training_ground");
            disconnectPlayer(server, playerB);
            check.accept(!RealmSession.isManaged() && !ModState.isEnabled()
                            && RealmSession.readCoreGameId(server, core) == 0,
                    "Last WAITING member disconnecting closes session and releases core (you_xi=0)");

            // 6. Player B reconnects -> restored ONCE to hall, returns false, idempotent on second check.
            reconnectPlayer(server, playerB);
            boolean claimedB = reconnect.test(playerB);
            check.accept(!claimedB && playerB.level() == overworld
                            && playerB.position().distanceTo(RealmSession.HALL_SPAWN_POS) < 0.2
                            && playerB.getInventory().getItem(2).getCount() == 7,
                    "Disconnected WAITING member reconnects to hall once with vanilla loadout restored");
            playerB.getInventory().setItem(3, new ItemStack(Items.APPLE, 3));
            check.accept(!reconnect.test(playerB) && playerB.getInventory().getItem(3).getCount() == 3,
                    "Second reconnect check does not double-restore inventory");

            // 7. Re-enter (0 -> 6), start 3v3 match, test mid-match joiner C, blocked exit, respawn disconnect/reconnect.
            connector.accept(playerA);
            connector.accept(playerB);
            check.accept(RealmSession.readCoreGameId(server, core) == 6, "Re-entry sets you_xi=6 (0 -> 6 -> 0 -> 6)");
            var gm = GameManager.get();
            check.accept(gm.startQueuedMatch(server, List.of(playerA, playerB)),
                    "3v3 match starts inside Zero Realm session");
            while (gm.getPhase() == GameManager.Phase.PICKING) {
                if (gm.queueCurrentPicker() != null) {
                    ServerPlayer picker = server.getPlayerList().getPlayer(gm.queueCurrentPicker());
                    var avail = gm.availableForFaction(gm.factionOf(picker));
                    gm.onPick(picker, avail.getFirst());
                } else {
                    gm.tick(server, overworld.getGameTime() + 400);
                }
            }
            check.accept(gm.getPhase() == GameManager.Phase.PLAYING
                            && playerA.level() == arena3v3 && playerB.level() == arena3v3,
                    "Active match places participants inside myriad:arena_3v3");

            // Mid-match joiner C allowed in lobby; active participant A blocked from /myriad exit.
            connector.accept(playerC);
            check.accept(active.test(playerC) && LobbyMap.isLobby(playerC.level())
                            && gm.getPhase() == GameManager.Phase.PLAYING,
                    "Mid-match joiner C enters myriad:lobby without disturbing ongoing match");
            check.accept(!RealmSession.exitPlayer(playerA) && active.test(playerA),
                    "Active match participant A cannot exit during PLAYING");
            check.accept(RealmSession.exitPlayer(playerC) && !active.test(playerC),
                    "Non-participant C can exit back to Zero Realm while match continues");

            // Respawn wait + disconnect + reconnect keeps session & returns true.
            HeroRespawnSystem.begin(playerA, false);
            check.accept(HeroRespawnSystem.isWaiting(playerA), "Player A enters HeroRespawnSystem waiting state");
            disconnectPlayer(server, playerA);
            check.accept(RealmSession.isManaged() && RealmSession.readCoreGameId(server, core) == 6,
                    "Participant disconnecting during PLAYING respawn wait retains session and you_xi=6");
            reconnectPlayer(server, playerA);
            boolean claimedA = reconnect.test(playerA);
            check.accept(claimedA && active.test(playerA) && playerA.level() == arena3v3
                            && playerA.isSpectator() && HeroRespawnSystem.isWaiting(playerA),
                    "Reconnecting during respawn wait returns true and keeps spectator wait in myriad:arena_3v3");

            // During the fixed ending only the roster is locked. A bystander may still leave.
            connector.accept(playerC);
            long end = overworld.getGameTime();
            gm.endMatch(gm.factionOf(playerB));
            gm.tick(server, end + 99);
            check.accept(gm.getPhase() == GameManager.Phase.ENDED && deliveries.isEmpty()
                            && server.getCommands().getDispatcher().execute("myriad exit", playerA.createCommandSourceStack()) == 0
                            && active.test(playerA) && playerA.level() == arena3v3,
                    "The exit command cannot bypass the last tick of the forced ending");
            check.accept(HeroRespawnSystem.tick(playerA) && HeroRespawnSystem.isWaiting(playerA) && playerA.isSpectator(),
                    "The ending preserves the defeated player's spectator state until cleanup");
            check.accept(RealmSession.exitPlayer(playerC) && !active.test(playerC),
                    "A non-participant can still return to the main hall during the ending");

            // Simulate the host forcibly restoring one member while the immutable result still has their UUID.
            RealmSession.completePendingExit(playerB);
            gm.tick(server, end + 100);
            check.accept(LobbyMap.isLobby(playerA.level()) && !HeroRespawnSystem.isWaiting(playerA)
                            && !playerA.isSpectator() && !active.test(playerB) && playerB.level() == overworld,
                    "Cleanup releases the dead participant without reclaiming an already restored hall member");
            check.accept(deliveries.equals(List.of(new Delivery(101, MatchReportPayload.class),
                            new Delivery(101, MatchResultsPayload.class))),
                    "Only the remaining participant receives the report and result, once and in order");
            connector.accept(playerB);
            check.accept(RealmSession.exitPlayer(playerA) && RealmSession.exitPlayer(playerB)
                            && !RealmSession.isManaged() && RealmSession.readCoreGameId(server, core) == 0,
                    "Both members exiting releases core back to you_xi=0");

            // Verify retired dimension directories were not created.
            for (String retiredDir : List.of(
                    "dimensions/minecraft/myriad",
                    "dimensions/minecraft/arena_3v3",
                    "dimensions/minecraft/training_ground",
                    "dimensions/six_myriad/arena_3v3",
                    "dimensions/six_myriad/training_ground")) {
                check.accept(!Files.exists(world.resolve(retiredDir)),
                        "Retired dimension directory not created: " + retiredDir);
            }
        } finally {
            for (ServerPlayer p : players) {
                p.setGameMode(GameType.SURVIVAL);
            }
            if (RealmSession.isManaged()) {
                RealmSession.closeAllByAdmin(server);
            }
            core.discard();
            QueueLobby.reset(server);
            ModState.setEnabled(false);
        }
    }

    private static long roomId;
    private static boolean exhibition(ServerPlayer host) {
        if (!MatchRooms.waiting()) {
            MatchRooms.handle(host,new RoomRequest(++roomId,0,0,Op.HOST,0,0,"3v3"));
            var v=MatchRooms.view(host);
            MatchRooms.handle(host,new RoomRequest(++roomId,v.room(),v.revision(),Op.FILL,-1,0,"hard"));
        }
        var v=MatchRooms.view(host);
        return MatchRooms.handle(host,new RoomRequest(++roomId,v.room(),v.revision(),Op.START,0,0,"")).isEmpty();
    }

    private static void placePlatform(ServerLevel level, int x, int y, int z) {
        level.getChunk(new BlockPos(x, y, z));
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlockAndUpdate(new BlockPos(x + dx, y - 1, z + dz), Blocks.STONE.defaultBlockState());
            }
        }
    }

    private record Delivery(int player, Class<?> type) {}

    private static final class RealmPlayer extends ServerPlayer {
        boolean rejectSpectatorTravel;

        RealmPlayer(MinecraftServer server, GameProfile profile) {
            super(server, server.overworld(), profile, ClientInformation.createDefault());
        }

        @Override public boolean teleportTo(ServerLevel level, double x, double y, double z,
                java.util.Set<net.minecraft.world.entity.Relative> relatives, float yaw, float pitch, boolean resetCamera) {
            if (rejectSpectatorTravel && isSpectator()) return false;
            return super.teleportTo(level, x, y, z, relatives, yaw, pitch, resetCamera);
        }
    }

    private static RealmPlayer createPlayer(MinecraftServer server, List<EmbeddedChannel> channels,
            List<ServerPlayer> players, int index, List<Delivery> deliveries) {
        var channel = new EmbeddedChannel();
        channels.add(channel);
        var profile = new GameProfile(UUID.nameUUIDFromBytes(("zero-realm-" + index).getBytes()), "RealmBot" + index);
        var player = new RealmPlayer(server, profile);
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var conn = new Connection(PacketFlow.SERVERBOUND) {
            @Override public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
                if (packet instanceof ClientboundCustomPayloadPacket custom
                        && (custom.payload() instanceof MatchReportPayload || custom.payload() instanceof MatchResultsPayload))
                    deliveries.add(new Delivery(index, custom.payload().getClass()));
                super.send(packet, listener, flush);
            }
        };
        try {
            var f = Connection.class.getDeclaredField("channel");
            f.setAccessible(true);
            f.set(conn, channel);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        player.connection = new ServerGamePacketListenerImpl(server, conn, player, cookie);
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        server.getPlayerList().placeNewPlayer(conn, player, cookie);
        player.setGameMode(GameType.SURVIVAL);
        player.teleportTo(server.overworld(), 80.5, 65.0, 31.5, java.util.Set.of(), 180.0F, 0.0F, true);
        players.add(player);
        return player;
    }

    private static void disconnectPlayer(MinecraftServer server, ServerPlayer player) {
        com.myriad.player.PlayerLifecycleSystem.onPlayerLoggedOut(player);
        server.getPlayerList().getPlayers().remove(player);
        server.getPlayerList().getPlayersByUUID().remove(player.getUUID());
    }

    private static void reconnectPlayer(MinecraftServer server, ServerPlayer player) {
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        com.myriad.player.PlayerLifecycleSystem.onPlayerLoggedIn(player);
    }
}
