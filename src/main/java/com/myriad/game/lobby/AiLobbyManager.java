package com.myriad.game.lobby;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lane.LaneSystem;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

/** Read-only lane validation and frozen roster summary. No alternate AI lobby. */
public final class AiLobbyManager {
    private AiLobbyManager() {}
    public static boolean isAiRouteReady(MinecraftServer server) {
        if (server == null || MatchArena.active() != MatchArena.Mode.DUEL) return false;
        BlockPos gFountain = LaneSystem.fountainPoint(Faction.GUARDIAN);
        BlockPos dFountain = LaneSystem.fountainPoint(Faction.DESTRUCTION);
        BlockPos gCrystal = LaneSystem.crystalPoint(Faction.GUARDIAN);
        BlockPos dCrystal = LaneSystem.crystalPoint(Faction.DESTRUCTION);
        if (gFountain == null || dFountain == null || gCrystal == null || dCrystal == null) return false;
        double dx = gFountain.getX() - dFountain.getX();
        double dz = gFountain.getZ() - dFountain.getZ();
        if (dx * dx + dz * dz < 16.0) return false;
        var gPath = LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.GUARDIAN);
        var dPath = LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.DESTRUCTION);
        return gPath.size() >= 2 && dPath.size() >= 2;
    }

    public static String activeMatchAiSummary() {
        List<MatchSeat> aiSeats = AiMatchRuntime.aiSeats();
        if (aiSeats.isEmpty()) return "";
        AiDifficulty uniform = aiSeats.getFirst().difficulty();
        boolean mixed = false;
        boolean anyAssist = false;
        for (MatchSeat seat : aiSeats) {
            if (seat.difficulty() != uniform) mixed = true;
            if (!seat.statAssist().isDefault()) anyAssist = true;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(mixed ? "custom" : uniform.id());
        if (anyAssist) sb.append("|assist");
        return sb.toString();
    }

}
