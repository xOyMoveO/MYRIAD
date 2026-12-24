package com.myriad.game.lobby;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.Team;
import net.minecraft.world.scores.TeamColor;
public final class MatchTeams {
    public static void sync(MinecraftServer server) {
        if (!ModState.isEnabled()) return;
        var scoreboard = server.getScoreboard();
        var targets = new java.util.ArrayList<ServerPlayer>(server.getPlayerList().getPlayers());
        targets.addAll(com.myriad.game.ai.AiMatchRuntime.aiPlayers());
        for (var player : targets) {
            if (!ModState.isActiveFor(player)) continue;
            var faction = GameManager.get() != null ? GameManager.get().factionOf(player) : null;
            var old = scoreboard.getPlayersTeam(player.getScoreboardName());
            if (faction == null) {
                if (old != null && old.getName().startsWith("myriad_team_")) scoreboard.removePlayerFromTeam(player.getScoreboardName());
                continue;
            }
            String id = "myriad_team_" + faction.getName();
            var team = scoreboard.getPlayerTeam(id);
            if (team == null) {
                team = scoreboard.addPlayerTeam(id);
                team.setNameTagVisibility(Team.Visibility.HIDE_FOR_OTHER_TEAMS);
            }
            team.setColor(java.util.Optional.of(faction == Faction.GUARDIAN ? TeamColor.BLUE : TeamColor.RED));
            team.setDisplayName(faction.displayName());
            if (old != team) scoreboard.addPlayerToTeam(player.getScoreboardName(), team);
        }
    }

    public static void removePlayer(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) return;
        var scoreboard = server.getScoreboard();
        var old = scoreboard.getPlayersTeam(player.getScoreboardName());
        if (old != null && old.getName().startsWith("myriad_team_")) {
            scoreboard.removePlayerFromTeam(player.getScoreboardName());
        }
    }
}
