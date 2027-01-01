package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.ModState;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.VanillaSession;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.myriad.character.CharacterType;
import com.myriad.player.PlayerDataProvider;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

/** End-to-end dedicated server checks for myriad:lobby, routing, VanillaSession origin restore, and commands. */
public final class LobbyWorldChecks {
    private LobbyWorldChecks() {}

    public static void run(MinecraftServer server, BiConsumer<Boolean, String> check) throws Exception {
        Path world = server.getWorldPath(LevelResource.ROOT);
        Path overrideFile = world.resolve("myriad_lobby.json");
        byte[] overrideBackup = Files.isRegularFile(overrideFile) ? Files.readAllBytes(overrideFile) : null;

        boolean previousMod = ModState.isEnabled();
        if (GameManager.get() == null) GameManager.create();
        GameManager manager = GameManager.get();
        manager.setServer(server);
        if (previousMod) {
            manager.resetToLobby(server, false);
            ModState.setEnabled(false);
            QueueLobby.reset(server);
        }

        var players = new ArrayList<ServerPlayer>();
        var channels = new ArrayList<EmbeddedChannel>();
        try {
            // 1. Custom myriad_lobby.json override takes priority over built-in myriad:lobby
            var explorer = createPlayer(server, channels, players, 0, false);
            explorer.setPos(110.5, 64.0, 25.5);
            if (overrideBackup != null) {
                check.accept(LobbySystem.hasCustomLobbyOverride(server),
                        "myriad_lobby.json present activates custom lobby override");
                LobbySystem.teleportToLobby(explorer);
                check.accept(explorer.level() == server.overworld()
                                && explorer.position().distanceTo(new Vec3(-32.5, 64.0, 64.5)) < 0.05
                                && !LobbySystem.isInBuiltinLobby(explorer),
                        "myriad_lobby.json override takes priority over myriad:lobby");
            }

            // Remove override so built-in myriad:lobby becomes active
            Files.deleteIfExists(overrideFile);
            check.accept(!LobbySystem.hasCustomLobbyOverride(server),
                    "Removing myriad_lobby.json switches routing to built-in myriad:lobby");

            // 2. Dimension load, minimal structure placement, SavedData version, and /myriad lobby rebuild
            ServerLevel lobby = server.getLevel(LobbyMap.KEY);
            check.accept(lobby != null, "myriad:lobby dimension loads on dedicated server");
            check.accept(LobbyMap.prepare(lobby) && LobbyMap.placedVersion(lobby) == LobbyMap.STRUCTURE_VERSION,
                    "LobbyMap.prepare places initial structure and persists version marker");
            check.accept(!lobby.getBlockState(new BlockPos(0, LobbyMap.DECK_Y, 13)).isAir()
                            && !lobby.getBlockState(LobbyMap.ASTROLABE_BASE).isAir()
                            && !lobby.getBlockState(BlockPos.containing(LobbyMap.TRAINING_ANCHOR).below()).isAir()
                            && !lobby.getBlockState(BlockPos.containing(LobbyMap.COMPENDIUM_ANCHOR).below()).isAir()
                            && !lobby.getBlockState(BlockPos.containing(LobbyMap.NW_PLATFORM_ANCHOR).below()).isAir()
                            && !lobby.getBlockState(BlockPos.containing(LobbyMap.NE_PLATFORM_ANCHOR).below()).isAir(),
                    "Initial lobby structure provides walkable spawn, astrolabe base, and 4 diagonal anchor pads");

            AtomicInteger rebuildCallbacks = new AtomicInteger();
            LobbyMap.onRebuild(level -> {
                if (level == lobby) rebuildCallbacks.incrementAndGet();
            });
            BlockPos sentinelBlock = new BlockPos(1, LobbyMap.DECK_Y + 2, 1);
            lobby.setBlockAndUpdate(sentinelBlock, Blocks.OBSIDIAN.defaultBlockState());
            var generatedMarker = EntityTypes.INTERACTION.create(lobby, EntitySpawnReason.MOB_SUMMONED);
            check.accept(generatedMarker != null, "Can create generated entity marker inside myriad:lobby");
            ModEntityTracker.markGenerated(generatedMarker);
            generatedMarker.setPos(0.5, 66.0, 0.5);
            lobby.addFreshEntity(generatedMarker);

            int rebuildResult = server.getCommands().getDispatcher().execute("myriad lobby rebuild", server.createCommandSourceStack());
            check.accept(rebuildResult == 1
                            && lobby.getBlockState(sentinelBlock).isAir()
                            && !lobby.getBlockState(LobbyMap.ASTROLABE_BASE).isAir()
                            && generatedMarker.isRemoved()
                            && LobbyMap.placedVersion(lobby) == LobbyMap.STRUCTURE_VERSION
                            && rebuildCallbacks.get() >= 1,
                    "/myriad lobby rebuild clears stale blocks/entities, re-places structure, and triggers onRebuild hook");

            // 3. /myriad mod on routes survival player to myriad:lobby at spawn facing north, exempts creative admin
            var admin = createPlayer(server, channels, players, 1, true);
            admin.setGameMode(GameType.CREATIVE);
            admin.teleportTo(server.overworld(), 150.5, 64.0, 90.5, java.util.Set.of(), 45.0F, 5.0F, true);

            explorer.setGameMode(GameType.SURVIVAL);
            explorer.teleportTo(server.overworld(), 142.5, 64.0, 88.25, java.util.Set.of(), 75.0F, 12.0F, true);
            ItemStack keepsake = new ItemStack(Items.GOLDEN_APPLE, 3);
            explorer.getInventory().setItem(2, keepsake);
            explorer.experienceLevel = 7;

            server.getCommands().getDispatcher().execute("myriad mod on", server.createCommandSourceStack());
            check.accept(LobbySystem.isInBuiltinLobby(explorer)
                            && explorer.position().distanceTo(LobbyMap.SPAWN_POS) < 0.05
                            && Math.abs(explorer.getYRot() - LobbyMap.SPAWN_YAW) < 0.1F
                            && Math.abs(explorer.getXRot() - LobbyMap.SPAWN_PITCH) < 0.1F,
                    "/myriad mod on sends non-creative player to myriad:lobby spawn facing north (yaw=180)");
            check.accept(admin.level() == server.overworld()
                            && admin.position().distanceTo(new Vec3(150.5, 64.0, 90.5)) < 0.05
                            && !LobbySystem.isInBuiltinLobby(admin),
                    "/myriad mod on exempts creative-mode admin from forced lobby teleport");

            // 4. New non-participant login while ModState.isEnabled() enters myriad:lobby
            var newcomer = createPlayer(server, channels, players, 2, false);
            newcomer.setGameMode(GameType.SURVIVAL);
            newcomer.teleportTo(server.overworld(), 160.5, 64.0, 95.5, java.util.Set.of(), 90.0F, -5.0F, true);
            PlayerDataProvider.onPlayerLoggedIn(newcomer);
            check.accept(LobbySystem.isInBuiltinLobby(newcomer)
                            && newcomer.position().distanceTo(LobbyMap.SPAWN_POS) < 0.05,
                    "New non-participant login while mod enabled enters myriad:lobby");

            // 5. /myriad mod off restores players to original overworld dimension/coords/gamemode/inventory
            server.getCommands().getDispatcher().execute("myriad mod off", server.createCommandSourceStack());
            check.accept(explorer.level() == server.overworld()
                            && explorer.position().distanceTo(new Vec3(142.5, 64.0, 88.25)) < 0.05
                            && explorer.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                            && ItemStack.matches(explorer.getInventory().getItem(2), keepsake)
                            && explorer.experienceLevel == 7,
                    "/myriad mod off restores player to original overworld coordinates, gamemode, and inventory");
            check.accept(newcomer.level() == server.overworld()
                            && newcomer.position().distanceTo(new Vec3(160.5, 64.0, 95.5)) < 0.05,
                    "/myriad mod off restores later-joined player to their pre-mod overworld coordinates");

            // 6. Offline-in-lobby across /myriad mod off -> reconnect restores original overworld coords/state
            explorer.teleportTo(server.overworld(), 120.5, 64.0, 42.5, java.util.Set.of(), 15.0F, 0.0F, true);
            server.getCommands().getDispatcher().execute("myriad mod on", server.createCommandSourceStack());
            check.accept(LobbySystem.isInBuiltinLobby(explorer), "Player re-entered built-in lobby before offline test");
            disconnect(server, explorer);
            server.getCommands().getDispatcher().execute("myriad mod off", server.createCommandSourceStack());
            reconnect(server, explorer);
            check.accept(explorer.level() == server.overworld()
                            && explorer.position().distanceTo(new Vec3(120.5, 64.0, 42.5)) < 0.05
                            && ItemStack.matches(explorer.getInventory().getItem(2), keepsake)
                            && explorer.gameMode.getGameModeForPlayer() == GameType.SURVIVAL,
                    "Offline-in-lobby across /myriad mod off restores player to pre-mod coordinates and inventory on reconnect");

            // 7. Legacy snapshot without location fields safely falls back to overworld respawn when evicting from myriad:lobby
            server.getCommands().getDispatcher().execute("myriad mod on", server.createCommandSourceStack());
            check.accept(LobbySystem.isInBuiltinLobby(explorer), "Player in built-in lobby before legacy snapshot test");
            TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, explorer.registryAccess());
            explorer.saveWithoutId(output);
            CompoundTag nbt = output.buildResult();
            CompoundTag attachments = nbt.getCompound(AttachmentTarget.NBT_ATTACHMENT_KEY).orElseThrow();
            CompoundTag sessionTag = attachments.getCompound("myriad:vanilla_session").orElseThrow();
            sessionTag.remove("dimension");
            sessionTag.remove("x");
            sessionTag.remove("y");
            sessionTag.remove("z");
            sessionTag.remove("yaw");
            sessionTag.remove("pitch");
            explorer.load(TagValueInput.create(ProblemReporter.DISCARDING, explorer.registryAccess(), nbt));
            disconnect(server, explorer);
            server.getCommands().getDispatcher().execute("myriad mod off", server.createCommandSourceStack());
            reconnect(server, explorer);
            var respawnPos = server.overworld().getRespawnData().pos();
            check.accept(explorer.level() == server.overworld()
                            && explorer.position().distanceTo(new Vec3(respawnPos.getX() + 0.5, respawnPos.getY(), respawnPos.getZ() + 0.5)) < 0.5
                            && ItemStack.matches(explorer.getInventory().getItem(2), keepsake),
                    "Legacy snapshot without location fields safely evicts from myriad:lobby to overworld respawn");

            // 8. Commands: /myriad lobby, /myriad lobby leave, and non-admin restrictions
            boolean modOffDenied = server.getCommands().getDispatcher()
                    .execute("myriad lobby", explorer.createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS)) == 0;
            check.accept(modOffDenied, "Non-admin /myriad lobby fails cleanly when mod is disabled");

            boolean nonAdminLeaveDenied = false;
            try {
                server.getCommands().getDispatcher().execute("myriad lobby leave",
                        explorer.createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS));
            } catch (CommandSyntaxException expected) {
                nonAdminLeaveDenied = true;
            }
            boolean nonAdminRebuildDenied = false;
            try {
                server.getCommands().getDispatcher().execute("myriad lobby rebuild",
                        explorer.createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS));
            } catch (CommandSyntaxException expected) {
                nonAdminRebuildDenied = true;
            }
            check.accept(nonAdminLeaveDenied && nonAdminRebuildDenied,
                    "Non-admin cannot invoke /myriad lobby leave or /myriad lobby rebuild");

            // Moderator pre-lobby origin preserved across (a) mod-OFF /myriad lobby -> reconnect, and (b) /myriad lobby -> mod on -> mod off
            admin.teleportTo(server.overworld(), 155.5, 64.0, 92.5, java.util.Set.of(), 0.0F, 0.0F, true);
            check.accept(server.getCommands().getDispatcher().execute("myriad lobby", admin.createCommandSourceStack()) == 1
                            && LobbySystem.isInBuiltinLobby(admin),
                    "Moderator can enter myriad:lobby via /myriad lobby while mod is OFF");
            disconnect(server, admin);
            reconnect(server, admin);
            check.accept(admin.level() == server.overworld()
                            && admin.position().distanceTo(new Vec3(155.5, 64.0, 92.5)) < 0.05,
                    "Moderator entering myriad:lobby with mod OFF returns to BEFORE_LOBBY_KEY on reconnect");

            admin.teleportTo(server.overworld(), 158.5, 64.0, 94.5, java.util.Set.of(), 0.0F, 0.0F, true);
            check.accept(server.getCommands().getDispatcher().execute("myriad lobby", admin.createCommandSourceStack()) == 1
                            && LobbySystem.isInBuiltinLobby(admin),
                    "Moderator enters myriad:lobby before /myriad mod on");
            server.getCommands().getDispatcher().execute("myriad mod on", server.createCommandSourceStack());
            check.accept(LobbySystem.isInBuiltinLobby(admin),
                    "Moderator remains in myriad:lobby when /myriad mod on runs");
            server.getCommands().getDispatcher().execute("myriad mod off", server.createCommandSourceStack());
            check.accept(admin.level() == server.overworld()
                            && admin.position().distanceTo(new Vec3(158.5, 64.0, 94.5)) < 0.05,
                    "Moderator in myriad:lobby across /myriad mod on -> /myriad mod off returns to BEFORE_LOBBY_KEY");

            // Moderator round-trip: /myriad lobby -> /myriad lobby leave
            server.getCommands().getDispatcher().execute("myriad mod on", server.createCommandSourceStack());
            admin.teleportTo(server.overworld(), 155.5, 64.0, 92.5, java.util.Set.of(), 0.0F, 0.0F, true);
            check.accept(server.getCommands().getDispatcher().execute("myriad lobby", admin.createCommandSourceStack()) == 1
                            && LobbySystem.isInBuiltinLobby(admin),
                    "Moderator /myriad lobby enters built-in lobby even in creative mode");
            check.accept(server.getCommands().getDispatcher().execute("myriad lobby leave", admin.createCommandSourceStack()) == 1
                            && admin.level() == server.overworld()
                            && admin.position().distanceTo(new Vec3(155.5, 64.0, 92.5)) < 0.05,
                    "Moderator /myriad lobby leave returns from myriad:lobby to saved overworld origin");
            check.accept(server.getCommands().getDispatcher().execute("myriad lobby leave", admin.createCommandSourceStack()) == 0,
                    "/myriad lobby leave outside built-in lobby returns 0");

            // 9. Locked match participant reconnect stays in battlefield; training leave / match end / remake return to myriad:lobby
            server.getCommands().getDispatcher().execute("myriad arena 3v3", server.createCommandSourceStack());
            var p1 = explorer;
            var p2 = newcomer;
            var bystander = createPlayer(server, channels, players, 3, false);
            bystander.setGameMode(GameType.SURVIVAL);
            PlayerDataProvider.onPlayerLoggedIn(bystander);
            check.accept(LobbySystem.isInBuiltinLobby(bystander), "Bystander starts in myriad:lobby");

            check.accept(manager.startQueuedMatch(server, List.of(p1, p2)), "Queued 1v1 draft starts");
            var roles = CharacterType.playableValues();
            for (int i = 0; i < 2; i++) {
                var picker = server.getPlayerList().getPlayer(manager.queueCurrentPicker());
                check.accept(manager.queueLock(picker, roles[i].getId()), "Draft lock succeeds");
            }
            manager.tick(server, manager.queuePreparationDeadline());
            check.accept(manager.getPhase() == GameManager.Phase.PLAYING, "Match enters PLAYING phase");
            p1.teleportTo(server.overworld(), 300.5, 64.0, 40.5, java.util.Set.of(), 0.0F, 0.0F, true);

            disconnect(server, p1);
            reconnect(server, p1);
            check.accept(manager.getPhase() == GameManager.Phase.PLAYING
                            && p1.level() == server.overworld()
                            && p1.position().distanceTo(new Vec3(300.5, 64.0, 40.5)) < 0.05,
                    "Locked match participant reconnect keeps battlefield location and is never misrouted to lobby");

            // Non-participant bystander entering Training Ground and leaving returns to myriad:lobby
            var rooms=new ArenaFixtureChecks.Suite(server);
            MatchRoomChecks.action(rooms,bystander,com.myriad.network.RoomProtocol.Op.CREATE,-1,0,"3v3");
            check.accept(TrainingGround.enter(bystander) && TrainingGround.isTraining(bystander),
                    "Non-participant enters training ground during live match");
            check.accept(com.myriad.game.lobby.MatchRooms.view(bystander).host(),"training retains next room host");
            MatchRoomChecks.action(rooms,bystander,com.myriad.network.RoomProtocol.Op.LEAVE,-1,0,"");
            check.accept(TrainingGround.isTraining(bystander),"disband preserves training session");
            check.accept(TrainingGround.leave(bystander) && LobbySystem.isInBuiltinLobby(bystander),
                    "Leaving training ground routes back to myriad:lobby");

            // Match end returns participants to myriad:lobby
            manager.endMatch(Faction.GUARDIAN);
            manager.tick(server, server.overworld().getGameTime() + 99);
            check.accept(manager.getPhase() == GameManager.Phase.ENDED && !LobbySystem.isInBuiltinLobby(p1),
                    "The result is fixed before cleanup and players stay in the arena throughout the ending");
            manager.tick(server, server.overworld().getGameTime() + 100);
            check.accept(manager.getPhase() == GameManager.Phase.WAITING
                            && LobbySystem.isInBuiltinLobby(p1)
                            && LobbySystem.isInBuiltinLobby(p2),
                    "Match end returns participants to myriad:lobby");

            // Early remake returns participant to myriad:lobby
            check.accept(manager.startQueuedMatch(server, List.of(p1, p2)), "Second queued match starts for remake test");
            for (int i = 0; i < 2; i++) {
                var picker = server.getPlayerList().getPlayer(manager.queueCurrentPicker());
                manager.queueLock(picker, roles[i].getId());
            }
            manager.tick(server, manager.queuePreparationDeadline());
            long opening = manager.getMatchStartTime();
            disconnect(server, p2);
            manager.tick(server, opening + 401);
            check.accept(manager.getPhase() == GameManager.Phase.WAITING && LobbySystem.isInBuiltinLobby(p1),
                    "Early remake returns active participant to myriad:lobby");
            reconnect(server, p2);
            check.accept(LobbySystem.isInBuiltinLobby(p2),
                    "Disconnected remake participant enters myriad:lobby on reconnect");

            // Clean up via /myriad mod off
            server.getCommands().getDispatcher().execute("myriad mod off", server.createCommandSourceStack());
            check.accept(!ModState.isEnabled() && !LobbySystem.isInBuiltinLobby(p1) && !LobbySystem.isInBuiltinLobby(p2),
                    "Final /myriad mod off cleanly restores players out of myriad:lobby");
        } finally {
            if (GameManager.get() != null && GameManager.get().getPhase() != GameManager.Phase.WAITING) {
                GameManager.get().resetToLobby(server, false);
            }
            ModState.setEnabled(false);
            QueueLobby.reset(server);
            for (var player : players) {
                server.getPlayerList().getPlayers().remove(player);
                server.getPlayerList().getPlayersByUUID().remove(player.getUUID());
                for (ServerLevel lvl : server.getAllLevels()) {
                    lvl.players().remove(player);
                }
                player.discard();
            }
            channels.forEach(EmbeddedChannel::finishAndReleaseAll);
            if (overrideBackup != null) {
                Files.write(overrideFile, overrideBackup);
            } else {
                Files.deleteIfExists(overrideFile);
            }
        }
    }

    private static ServerPlayer createPlayer(MinecraftServer server, List<EmbeddedChannel> channels,
            List<ServerPlayer> players, int index, boolean op) {
        var profile = new GameProfile(
                UUID.nameUUIDFromBytes(("myriad-lobby-check-" + index).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "LobbyCheck" + index);
        var player = new ServerPlayer(server, server.overworld(), profile, ClientInformation.createDefault());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        channels.add(new EmbeddedChannel(connection));
        player.connection = new ServerGamePacketListenerImpl(server, connection, player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override
            public void send(Packet<?> packet) {}
        };
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        player.setGameMode(GameType.SURVIVAL);
        player.setNoGravity(true);
        var nameAndId = new net.minecraft.server.players.NameAndId(profile);
        if (op) server.getPlayerList().op(nameAndId);
        else server.getPlayerList().deop(nameAndId);
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        server.overworld().addNewPlayer(player);
        players.add(player);
        return player;
    }

    private static void disconnect(MinecraftServer server, ServerPlayer player) {
        PlayerDataProvider.onPlayerLoggedOut(player);
        server.getPlayerList().getPlayers().remove(player);
        server.getPlayerList().getPlayersByUUID().remove(player.getUUID());
    }

    private static void reconnect(MinecraftServer server, ServerPlayer player) {
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        PlayerDataProvider.onPlayerLoggedIn(player);
    }
}
