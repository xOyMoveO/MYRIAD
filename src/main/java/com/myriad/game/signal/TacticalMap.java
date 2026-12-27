package com.myriad.game.signal;

import com.myriad.character.FirstGroupSkills;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.intro.Trial;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.MinimapProjection;
import com.myriad.player.PlayerDataProvider;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Bound only from the existing authoritative minimap tick, never by an incoming request.
 * MatchArena.arenaLevel can inspect spawn terrain, so even that lookup stays out of the request path.
 */
public record TacticalMap(long version, MinimapProjection projection, ServerLevel level,
        GameManager match, long start, MatchArena.Mode mode, String session) {
    private static TacticalMap current;
    private static long sequence;

    public static boolean expanded() { return !Boolean.getBoolean("myriad.legacyTacticalMap"); }

    public static void invalidate() {
        current = null;
    }

    public static void bind(ServerLevel level, Supplier<MinimapProjection> calibration) {
        var game = GameManager.get();
        boolean authorized = game != null && (Trial.active(level.getServer())
                ? !game.isQueuedMatch() && level.players().stream().anyMatch(Trial::mapMember)
                : game.isQueuedMatch() && game.getPhase() == GameManager.Phase.PLAYING);
        if (!authorized || !ModState.isEnabled() || Boolean.getBoolean("myriad.disableTacticalMap")) {
            invalidate();
            return;
        }
        if (current != null && current.matches(level)) return;
        var projection = calibration.get();
        current = projection == null ? null : new TacticalMap(++sequence, projection, level, game,
                game.getMatchStartTime(), MatchArena.active(), ModState.session());
    }

    private boolean matches(ServerLevel arena) {
        return level == arena && match == GameManager.get() && start == match.getMatchStartTime()
                && mode == MatchArena.active() && session.equals(ModState.session());
    }

    private boolean eligible(ServerPlayer player) {
        var data = PlayerDataProvider.get(player);
        boolean seat = Trial.active(level.getServer()) ? Trial.mapMember(player) : match.hasCurrentQueueSeat(player);
        return seat && ModState.isActiveFor(player) && !TrainingMode.isEnabled(player)
                && match.factionOf(player) == data.getFaction() && FirstGroupSkills.active(data.getCharacterId());
    }

    /** A marker can persist while its author waits to respawn, but only valid viewpoints get input. */
    static boolean currentAuthor(ServerPlayer author, long version) {
        return author != null && current != null && version == current.version
                && current.matches(author.level()) && current.eligible(author);
    }

    public static TacticalMap forPlayer(ServerPlayer player) {
        if (current == null || !current.matches(player.level()) || !current.eligible(player)
                || Boolean.getBoolean("myriad.disableTacticalMap")) return null;
        var eye = TeamSignals.viewpoint(player);
        return eye instanceof ServerPlayer ally && (eye == player || current.eligible(ally)) ? current : null;
    }

    public static long versionFor(ServerPlayer player) {
        var map = forPlayer(player);
        return map == null ? 0 : map.version;
    }
}
