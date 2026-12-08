package com.myriad.game.match;

import com.myriad.game.GameManager;
import com.myriad.game.lobby.LobbyEntities;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.ModState;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingGroundMap;
import com.mojang.authlib.GameProfile;
import com.myriad.network.LobbyNetworking;
import com.myriad.player.PlayerDataProvider;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.EntityHitResult;

/** End-to-end dedicated server checks for myriad:lobby entity interactions, holograms, aura, and isolation. */
public final class LobbyInteractionChecks {
    private LobbyInteractionChecks() {}

    public static void run(MinecraftServer server, BiConsumer<Boolean, String> check) throws Exception {
        Path world = server.getWorldPath(LevelResource.ROOT);
        Path overrideFile = world.resolve("myriad_lobby.json");
        byte[] overrideBackup = Files.isRegularFile(overrideFile) ? Files.readAllBytes(overrideFile) : null;

        if (GameManager.get() == null) GameManager.create();
        GameManager manager = GameManager.get();
        manager.setServer(server);
        if (ModState.isEnabled()) {
            manager.resetToLobby(server, false);
            ModState.setEnabled(false);
            QueueLobby.reset(server);
        }

        var players = new ArrayList<ServerPlayer>();
        var channels = new ArrayList<EmbeddedChannel>();
        try {
            // 1. Overworld isolation when myriad_lobby.json override is active
            if (overrideBackup == null) {
                Files.writeString(overrideFile, "{\"x\":-32.5,\"y\":64.0,\"z\":64.5,\"yaw\":0.0}\n");
            }
            check.accept(LobbySystem.hasCustomLobbyOverride(server),
                    "Custom override active for isolation check");
            PlayerDataProvider.onServerTick(server);
            check.accept(countLobbyEntities(server.overworld()) == 0,
                    "Overworld has zero lobby interaction/hologram entities when myriad_lobby.json override is active");

            // Remove override so built-in myriad:lobby is active
            Files.deleteIfExists(overrideFile);
            ServerLevel lobby = server.getLevel(LobbyMap.KEY);
            check.accept(lobby != null && LobbyMap.prepare(lobby),
                    "Built-in myriad:lobby prepared for interaction checks");
            PlayerDataProvider.onServerTick(server);

            List<Entity> initialEntities = lobbyEntities(lobby);
            long villagers = countVillagers(lobby);
            long interactions = initialEntities.stream().filter(e -> e instanceof Interaction).count();
            long holograms = initialEntities.stream().filter(e -> e instanceof Display.TextDisplay).count();
            long visuals = initialEntities.stream()
                    .filter(e -> e.entityTags().contains(LobbyEntities.TAG_ASTROLABE_VISUAL))
                    .count();
            boolean allMarked = !initialEntities.isEmpty() && initialEntities.stream()
                    .allMatch(e -> e.entityTags().contains(ModEntityTracker.GENERATED_TAG)
                            && e.entityTags().contains(LobbyEntities.LOBBY_ENTITY_TAG));
            check.accept(villagers == 0 && interactions == 3 && holograms == 5 && visuals == 1 && allMarked,
                    "myriad:lobby spawns exact non-villager Interaction/TextDisplay/visual entities with tracking tags");
            Display.ItemDisplay astrolabeDisplay = findByTag(lobby, LobbyEntities.TAG_ASTROLABE_VISUAL, Display.ItemDisplay.class);
            check.accept(astrolabeDisplay != null
                            && astrolabeDisplay.getSlot(0).get().is(com.myriad.registry.ModItems.LOBBY_ASTROLABE.get()),
                    "Central astrolabe ItemDisplay renders custom myriad:lobby_astrolabe model");
            check.accept(countLobbyEntities(server.overworld()) == 0,
                    "Overworld has zero lobby entities when built-in lobby is active");

            // Rebuild leaves exact counts with zero duplicates and removes old entities
            server.getCommands().getDispatcher().execute("myriad lobby rebuild", server.createCommandSourceStack());
            server.getCommands().getDispatcher().execute("myriad lobby rebuild", server.createCommandSourceStack());
            PlayerDataProvider.onServerTick(server);
            List<Entity> rebuiltEntities = lobbyEntities(lobby);
            long rebuiltInteractions = rebuiltEntities.stream().filter(e -> e instanceof Interaction).count();
            long rebuiltHolograms = rebuiltEntities.stream().filter(e -> e instanceof Display.TextDisplay).count();
            long rebuiltVisuals = rebuiltEntities.stream()
                    .filter(e -> e.entityTags().contains(LobbyEntities.TAG_ASTROLABE_VISUAL))
                    .count();
            boolean oldRemoved = initialEntities.stream().allMatch(Entity::isRemoved);
            check.accept(oldRemoved && rebuiltInteractions == 3 && rebuiltHolograms == 5 && rebuiltVisuals == 1,
                    "/myriad lobby rebuild removes old entities and respawns exact counts without duplicates");

            // Empty lobby server ticks do not scan/spawn duplicate entities or spawn into an empty lobby
            var rebuiltIds = rebuiltEntities.stream().map(Entity::getUUID).collect(java.util.stream.Collectors.toSet());
            for (int t = 0; t < 5; t++) {
                PlayerDataProvider.onServerTick(server);
            }
            var afterIdleIds = lobbyEntities(lobby).stream().map(Entity::getUUID).collect(java.util.stream.Collectors.toSet());
            check.accept(afterIdleIds.equals(rebuiltIds),
                    "Server ticks with empty lobby players do not spawn or duplicate lobby entities");

            rebuiltEntities.forEach(Entity::discard);
            LobbyEntities.clear();
            for (int t = 0; t < 3; t++) {
                PlayerDataProvider.onServerTick(server);
            }
            check.accept(countLobbyEntities(lobby) == 0,
                    "LobbyEntities.tick does not spawn entities while lobby.players() is empty");
            server.getCommands().getDispatcher().execute("myriad lobby rebuild", server.createCommandSourceStack());

            // 2. Central Astrolabe live hologram updates with queue count, countdown, phase, and mode
            server.getCommands().getDispatcher().execute("myriad mod on", server.createCommandSourceStack());
            server.getCommands().getDispatcher().execute("myriad arena 3v3", server.createCommandSourceStack());
            var p1Sent = new ArrayList<CustomPacketPayload>();
            var p2Sent = new ArrayList<CustomPacketPayload>();
            var p1 = createPlayer(server, channels, players, 0, p1Sent);
            var p2 = createPlayer(server, channels, players, 1, p2Sent);
            LobbySystem.teleportToLobby(p1);
            LobbySystem.teleportToLobby(p2);
            PlayerDataProvider.onServerTick(server);

            Display.TextDisplay astrolabeHolo = findByTag(lobby, LobbyEntities.TAG_ASTROLABE_HOLOGRAM, Display.TextDisplay.class);
            check.accept(astrolabeHolo != null, "Astrolabe TextDisplay hologram present");
            String initialText = astrolabeHolo.getText().getString();
            check.accept(initialText.contains("3v3") && initialText.contains("0 / 6") && initialText.contains("Waiting"),
                    "Astrolabe hologram shows 3v3 map, 0/6 queue count, and waiting status");

            sendLobbyAction(server, p1, "join", "");
            sendLobbyAction(server, p2, "join", "");
            PlayerDataProvider.onServerTick(server);
            String queuedText = astrolabeHolo.getText().getString();
            check.accept(queuedText.contains("2 / 6"),
                    "Astrolabe hologram updates live to 2 / 6 when players join queue");

            sendLobbyAction(server, p1, "propose", "");
            PlayerDataProvider.onServerTick(server);
            String proposeText = astrolabeHolo.getText().getString();
            check.accept(proposeText.contains("15"),
                    "Astrolabe hologram shows 15s short-handed countdown when proposal starts");

            long baseTick = server.overworld().getGameTime();
            ((ServerLevelData) server.overworld().getLevelData()).setGameTime(baseTick + 100);
            QueueLobby.tick(server);
            String midCountdownText = astrolabeHolo.getText().getString();
            check.accept(midCountdownText.contains("10"),
                    "Astrolabe hologram counts down live to 10s as server ticks advance");

            ((ServerLevelData) server.overworld().getLevelData()).setGameTime(baseTick + 300);
            QueueLobby.tick(server);
            String draftText = astrolabeHolo.getText().getString();
            check.accept(manager.getPhase() == GameManager.Phase.PICKING && draftText.contains("Draft"),
                    "Astrolabe hologram reflects Champion Draft phase once queued match locks");

            manager.resetToLobby(server, true);
            server.getCommands().getDispatcher().execute("myriad arena 5v5", server.createCommandSourceStack());
            PlayerDataProvider.onServerTick(server);
            String riftText = astrolabeHolo.getText().getString();
            check.accept(riftText.contains("5v5") && riftText.contains("0 / 10"),
                    "Astrolabe hologram updates to 5v5 map and 0 / 10 capacity after reset and mode change");

            // 3. Right-click Astrolabe opens Lobby Panel; right-click SE Compendium opens Compendium browse mode
            Interaction astrolabeHitbox = findByTag(lobby, LobbyEntities.TAG_ASTROLABE_INTERACTION, Interaction.class);
            Interaction compendiumHitbox = findByTag(lobby, LobbyEntities.TAG_COMPENDIUM_INTERACTION, Interaction.class);
            check.accept(astrolabeHitbox != null && compendiumHitbox != null,
                    "Astrolabe and Compendium Interaction hitboxes exist");

            p1Sent.clear();
            InteractionResult astrolabeResult = UseEntityCallback.EVENT.invoker().interact(
                    p1, lobby, InteractionHand.MAIN_HAND, astrolabeHitbox, new EntityHitResult(astrolabeHitbox));
            boolean openedPanel = p1Sent.stream().anyMatch(p -> p instanceof LobbyNetworking.OpenUiPayload open
                    && open.mode() == LobbyNetworking.OpenUiPayload.MODE_LOBBY_PANEL);
            check.accept(astrolabeResult == InteractionResult.FAIL && openedPanel,
                    "Right-clicking Astrolabe Interaction sends S2C OpenUiPayload for Lobby Panel");

            ((ServerLevelData) server.overworld().getLevelData()).setGameTime(server.overworld().getGameTime() + 10);
            p1Sent.clear();
            InteractionResult compendiumResult = UseEntityCallback.EVENT.invoker().interact(
                    p1, lobby, InteractionHand.MAIN_HAND, compendiumHitbox, new EntityHitResult(compendiumHitbox));
            boolean openedCompendium = p1Sent.stream().anyMatch(p -> p instanceof LobbyNetworking.OpenUiPayload open
                    && open.mode() == LobbyNetworking.OpenUiPayload.MODE_COMPENDIUM);
            check.accept(compendiumResult == InteractionResult.FAIL && openedCompendium,
                    "Right-clicking SE Compendium Interaction sends S2C OpenUiPayload for browse-mode Compendium");

            // 4. SW Training Ground right-click + ground aura step-in + debounce + NW/NE viewing balconies
            Interaction trainingHitbox = findByTag(lobby, LobbyEntities.TAG_TRAINING_INTERACTION, Interaction.class);
            check.accept(trainingHitbox != null, "SW Training Ground Interaction hitbox exists");

            ((ServerLevelData) server.overworld().getLevelData()).setGameTime(server.overworld().getGameTime() + 10);
            InteractionResult trainingClick = UseEntityCallback.EVENT.invoker().interact(
                    p1, lobby, InteractionHand.MAIN_HAND, trainingHitbox, new EntityHitResult(trainingHitbox));
            check.accept(trainingClick == InteractionResult.FAIL
                            && TrainingGround.isTraining(p1)
                            && p1.level().dimension().equals(TrainingGroundMap.KEY),
                    "Right-clicking SW Training Ground Interaction enters myriad:training_ground");

            check.accept(TrainingGround.leave(p1) && LobbySystem.isInBuiltinLobby(p1),
                    "Leaving training ground returns player to myriad:lobby");

            ((ServerLevelData) server.overworld().getLevelData()).setGameTime(server.overworld().getGameTime() + 45);
            p1.teleportTo(lobby, LobbyMap.TRAINING_ANCHOR.x, LobbyMap.TRAINING_ANCHOR.y, LobbyMap.TRAINING_ANCHOR.z,
                    Set.of(), 0.0F, 0.0F, true);
            PlayerDataProvider.onServerTick(server);
            check.accept(TrainingGround.isTraining(p1) && p1.level().dimension().equals(TrainingGroundMap.KEY),
                    "Stepping into SW ground aura enters myriad:training_ground");

            check.accept(TrainingGround.leave(p1) && LobbySystem.isInBuiltinLobby(p1),
                    "Leaving training ground after aura entry returns to myriad:lobby");
            ((ServerLevelData) server.overworld().getLevelData()).setGameTime(server.overworld().getGameTime() + 10);
            p1.teleportTo(lobby, LobbyMap.TRAINING_ANCHOR.x, LobbyMap.TRAINING_ANCHOR.y, LobbyMap.TRAINING_ANCHOR.z,
                    Set.of(), 0.0F, 0.0F, true);
            PlayerDataProvider.onServerTick(server);
            check.accept(!TrainingGround.isTraining(p1) && LobbySystem.isInBuiltinLobby(p1),
                    "SW ground aura debounce prevents rapid double-trigger within cooldown");

            ((ServerLevelData) server.overworld().getLevelData()).setGameTime(server.overworld().getGameTime() + 40);
            PlayerDataProvider.onServerTick(server);
            check.accept(TrainingGround.isTraining(p1) && p1.level().dimension().equals(TrainingGroundMap.KEY),
                    "SW ground aura triggers again once debounce cooldown expires");
            TrainingGround.leave(p1);

            var creativeAdmin = createPlayer(server, channels, players, 2, null);
            server.getPlayerList().op(new net.minecraft.server.players.NameAndId(creativeAdmin.getGameProfile()));
            creativeAdmin.setGameMode(GameType.CREATIVE);
            LobbySystem.teleportToLobby(creativeAdmin);
            creativeAdmin.teleportTo(lobby, LobbyMap.TRAINING_ANCHOR.x, LobbyMap.TRAINING_ANCHOR.y, LobbyMap.TRAINING_ANCHOR.z,
                    Set.of(), 0.0F, 0.0F, true);
            ((ServerLevelData) server.overworld().getLevelData()).setGameTime(server.overworld().getGameTime() + 45);
            PlayerDataProvider.onServerTick(server);
            check.accept(!TrainingGround.isTraining(creativeAdmin)
                            && LobbySystem.isInBuiltinLobby(creativeAdmin)
                            && creativeAdmin.gameMode.getGameModeForPlayer() == GameType.CREATIVE,
                    "Creative admin standing on SW training aura is not warped into myriad:training_ground");

            check.accept(LobbyEntities.VIEWING_BALCONIES.size() == 2
                            && findByTag(lobby, LobbyEntities.TAG_NW_PLAQUE, Display.TextDisplay.class) != null
                            && findByTag(lobby, LobbyEntities.TAG_NE_PLAQUE, Display.TextDisplay.class) != null,
                    "NW and NE viewing balconies retain plaques and reserved extension metadata");

            // Verify OpenUiPayload codec round-trip
            var codecBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
            try {
                LobbyNetworking.OpenUiPayload.CODEC.encode(codecBuf,
                        new LobbyNetworking.OpenUiPayload(LobbyNetworking.OpenUiPayload.MODE_COMPENDIUM));
                var decoded = LobbyNetworking.OpenUiPayload.CODEC.decode(codecBuf);
                check.accept(decoded.mode() == LobbyNetworking.OpenUiPayload.MODE_COMPENDIUM && !codecBuf.isReadable(),
                        "OpenUiPayload codec round-trips cleanly");
            } finally {
                codecBuf.release();
            }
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

    private static <T extends Entity> T findByTag(ServerLevel level, String tag, Class<T> type) {
        for (Entity entity : level.getAllEntities()) {
            if (!entity.isRemoved() && entity.entityTags().contains(tag) && type.isInstance(entity)) {
                return type.cast(entity);
            }
        }
        return null;
    }

    private static void sendLobbyAction(MinecraftServer server, ServerPlayer player, String action, String value) {
        var view = QueueLobby.snapshot(player);
        long token = switch (action) {
            case "propose" -> view.proposalToken();
            case "lock", "preselect" -> view.pickToken();
            default -> view.queueToken();
        };
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
        try {
            ServerboundCustomPayloadPacket.STREAM_CODEC.encode(buf,
                    new ServerboundCustomPayloadPacket(new LobbyNetworking.Action(action, value, token)));
            player.connection.handleCustomPayload(ServerboundCustomPayloadPacket.STREAM_CODEC.decode(buf));
        } finally {
            buf.release();
        }
    }

    private static List<Entity> lobbyEntities(ServerLevel level) {
        List<Entity> found = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (!entity.isRemoved() && entity.entityTags().contains(LobbyEntities.LOBBY_ENTITY_TAG)) {
                found.add(entity);
            }
        }
        return found;
    }

    private static long countLobbyEntities(ServerLevel level) {
        return lobbyEntities(level).size();
    }

    private static long countVillagers(ServerLevel level) {
        long count = 0;
        for (Entity entity : level.getAllEntities()) {
            if (!entity.isRemoved() && entity instanceof Villager) count++;
        }
        return count;
    }

    private static ServerPlayer createPlayer(MinecraftServer server, List<EmbeddedChannel> channels,
            List<ServerPlayer> players, int index, List<CustomPacketPayload> sentPayloads) {
        var profile = new GameProfile(
                UUID.nameUUIDFromBytes(("myriad-lobby-interact-" + index).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "LobbyInteract" + index);
        var player = new ServerPlayer(server, server.overworld(), profile, ClientInformation.createDefault());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        channels.add(new EmbeddedChannel(connection));
        player.connection = new ServerGamePacketListenerImpl(server, connection, player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override
            public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom && sentPayloads != null) {
                    sentPayloads.add(custom.payload());
                }
            }
        };
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        player.setGameMode(GameType.SURVIVAL);
        player.setNoGravity(true);
        server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(profile));
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        server.overworld().addNewPlayer(player);
        players.add(player);
        return player;
    }
}
