package com.myriad.game.lobby;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.duel.Duels;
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
        if (Duels.active()) return Duels.watch(player);
        if (!com.myriad.game.ai.MatchControl.canWatch(player)) return false;
        if (GameManager.get()!=null && GameManager.get().getPhase()==GameManager.Phase.PICKING
                && (MatchRooms.admin(player) || com.myriad.game.ai.MatchControl.recovering()))
            return enter(player,GameManager.get(),true);
        var manager = GameManager.get();
        return manager != null && manager.getPhase() == GameManager.Phase.PLAYING && enter(player, manager, false);
    }

    /** The exhibition command admits viewers during the all-AI draft, before crystals may be loaded. */
    public static boolean enterExhibition(ServerPlayer player) {
        var manager = GameManager.get();
        return manager != null && manager.getPhase() == GameManager.Phase.PICKING && manager.isAiMatch()
                && AiMatchRuntime.humanSeats().isEmpty() && enter(player, manager, true);
    }

    private static boolean eligible(ServerPlayer player, GameManager manager) {
        return ModState.isActiveFor(player) && !(player instanceof com.myriad.game.ai.AiHeroPlayer)
                && !manager.isParticipant(player.getUUID()) && !TrainingGround.isTraining(player)
                && !com.myriad.game.intro.Trial.owns(player)
                && player.isAlive() && !watching(player);
    }

    public static boolean canObserve(ServerPlayer player) {
        if (Duels.active()) return canObserveDuel(player);
        if (!com.myriad.game.ai.MatchControl.canWatch(player)) return false;
        var manager = GameManager.get();
        return manager != null && (manager.getPhase()==GameManager.Phase.PLAYING
                || manager.getPhase()==GameManager.Phase.PICKING && (MatchRooms.admin(player) || com.myriad.game.ai.MatchControl.recovering()))
                && eligible(player,manager)
                && MatchArena.arenaLevel(player.level().getServer()) != null
                && LaneSystem.crystalPoint(Faction.GUARDIAN) != null && LaneSystem.crystalPoint(Faction.DESTRUCTION) != null;
    }

    public static boolean canObserveDuel(ServerPlayer player) {
        var manager = GameManager.get();
        return manager != null && Duels.active() && (Duels.open() || MatchRooms.admin(player)) && eligible(player, manager)
                && !Duels.participant(player.getUUID())
                && com.myriad.game.duel.DuelArena.level(player.level().getServer()) != null;
    }

    public static boolean enterDuel(ServerPlayer player) {
        if (!canObserveDuel(player)) return false;
        return enterAt(player, com.myriad.game.duel.DuelArena.level(player.level().getServer()),
                com.myriad.game.duel.DuelArena.stands(), 180);
    }

    private static boolean enter(ServerPlayer player, GameManager manager, boolean exhibition) {
        if (!eligible(player, manager)) return false;
        var arena = MatchArena.arenaLevel(player.level().getServer());
        var blue = LaneSystem.crystalPoint(Faction.GUARDIAN);
        var red = LaneSystem.crystalPoint(Faction.DESTRUCTION);
        if (arena == null || (!exhibition && (blue == null || red == null))) return false;
        var destination = blue == null || red == null ? new Vec3(0, 76, 0) : new Vec3(
                (blue.getX() + red.getX()) * .5, Math.max(blue.getY(), red.getY()) + 12,
                (blue.getZ() + red.getZ()) * .5);

        return enterAt(player, arena, destination, 0);
    }

    private static boolean enterAt(ServerPlayer player, net.minecraft.server.level.ServerLevel arena,
                                   Vec3 destination, float yaw) {
        if (arena == null) return false;
        player.closeContainer();
        player.setCamera(player);
        EntityState.data(player).putInt(PREVIOUS_MODE, player.gameMode.getGameModeForPlayer().getId());
        boolean moved = false;
        try {
            player.setGameMode(GameType.SPECTATOR);
            moved = player.isSpectator() && player.teleportTo(arena, destination.x, destination.y, destination.z,
                    Set.of(), yaw, 35, false);
            if (!moved) return false;
        } finally {
            if (!moved) restoreMode(player);
        }
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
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
