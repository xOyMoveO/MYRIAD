package com.myriad.game;

import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.integration.RealmSession;
import com.myriad.network.BattleSnapshots;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerLifecycleSystem;

/** World-local reset generation also invalidates attachments belonging to offline players. */
public final class FullGameReset {
    private static final String KEY = "myriad_full_reset_generation";
    private FullGameReset() { }
    private static Path path(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("myriad_fabric_reset_generation.txt");
    }
    public static void execute(MinecraftServer server) throws IOException {
        String generation = UUID.randomUUID().toString();
        Path target = path(server);
        Path temp = Files.createTempFile(target.getParent(), "myriad-reset-", ".tmp");
        try {
            Files.writeString(temp, generation);
            try { Files.move(temp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temp); }
        TrainingGround.closeAll(server);
        TrainingMode.setEnabled(false);
        TrainingMode.setNoCooldown(false);
        TrainingMode.setNoGoldCost(false);
        TrainingMode.setNoMana(false);
        TacticalSupplySystem.clear();
        GameManager.get().resetAllToLobby(server);
        QueueLobby.reset(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (ModState.isActiveFor(player)) {
                com.myriad.player.EntityState.data(player).putString(KEY, generation);
                // The host forwards /reset to /myriad reset. Keep membership and publish the final lobby state.
                if (RealmSession.isManaged() && RealmSession.isMember(player.getUUID())) {
                    BattleSnapshots.syncPlayerHud(player, true);
                }
            }
        }
        server.getPlayerList().saveAll();
        MatchProgress.save(server);
    }
    public static boolean stale(String generation, String applied) {
        return !generation.isBlank() && !generation.equals(applied);
    }
    public static void markSynced(ServerPlayer player) {
        if (player == null || player.level().getServer() == null) return;
        Path file = path(player.level().getServer());
        if (!Files.isRegularFile(file)) return;
        try {
            String generation = Files.readString(file).trim();
            if (!generation.isBlank()) {
                com.myriad.player.EntityState.data(player).putString(KEY, generation);
            }
        } catch (IOException ignored) { }
    }
    public static void onLogin(ServerPlayer player) {
        if (com.myriad.integration.RealmSession.isManaged()
                && !com.myriad.integration.RealmSession.isMember(player.getUUID())) {
            markSynced(player);
            return;
        }
        Path file = path(player.level().getServer());
        if (!Files.isRegularFile(file)) return;
        try {
            String generation = Files.readString(file).trim();
            if (!stale(generation, com.myriad.player.EntityState.data(player).getStringOr(KEY, ""))) return;
            if (ModState.isActiveFor(player)) {
                PlayerLifecycleSystem.resetForHostSession(player);
                player.setGameMode(net.minecraft.world.level.GameType.ADVENTURE);
                LobbySystem.teleportToLobby(player);
            } else {
                // Never erase restored vanilla inventory while the mod is off.
                PlayerDataProvider.set(player, new PlayerData());
            }
            com.myriad.player.EntityState.data(player).putString(KEY, generation);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read world reset generation", e);
        }
    }
}
