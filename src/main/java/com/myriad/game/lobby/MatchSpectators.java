package com.myriad.game.lobby;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.VanillaSession;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.player.EntityState;
import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Free camera for non-roster viewers. A saved mode also survives a disconnect. */
public final class MatchSpectators {
    private static final String PREVIOUS_MODE = "myriad_before_spectating";

    private MatchSpectators() {}

    public static boolean watching(ServerPlayer player) {
        return EntityState.data(player).contains(PREVIOUS_MODE);
    }

    public static boolean enter(ServerPlayer player) {
        var manager = GameManager.get();
        if (!ModState.isActiveFor(player) || manager == null || manager.getPhase() != GameManager.Phase.PLAYING
                || manager.isParticipant(player.getUUID()) || TrainingGround.isTraining(player)
                || !player.isAlive() || watching(player)) return false;
        var arena = MatchArena.arenaLevel(player.level().getServer());
        var blue = LaneSystem.crystalPoint(Faction.GUARDIAN);
        var red = LaneSystem.crystalPoint(Faction.DESTRUCTION);
        if (arena == null || blue == null || red == null) return false;

        player.closeContainer();
        player.setCamera(player);
        EntityState.data(player).putInt(PREVIOUS_MODE, player.gameMode.getGameModeForPlayer().getId());
        player.setGameMode(GameType.SPECTATOR);
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        if (!player.isSpectator() || !player.teleportTo(arena,
                (blue.getX() + red.getX()) * .5, Math.max(blue.getY(), red.getY()) + 12,
                (blue.getZ() + red.getZ()) * .5, Set.of(), 0, 35, false)) {
            restoreMode(player);
            return false;
        }
        AiMatchRuntime.syncProfilesToViewer(player);
        return true;
    }

    public static void restoreMode(ServerPlayer player) {
        var data = EntityState.data(player);
        if (!data.contains(PREVIOUS_MODE)) return;
        player.setCamera(player);
        player.setGameMode(GameType.byId(data.getIntOr(PREVIOUS_MODE, GameType.ADVENTURE.getId())));
        data.remove(PREVIOUS_MODE);
    }

    public static void leave(ServerPlayer player) {
        if (!watching(player)) return;
        if (!LobbySystem.teleportToLobby(player)) {
            VanillaSession.teleportToSavedOriginOrSpawn(player);
            restoreMode(player);
        }
    }
}
