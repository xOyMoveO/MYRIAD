package com.myriad.client.state;

import com.myriad.client.LobbyClient;
import com.myriad.client.MatchBgm;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.hud.CombatHudState;
import com.myriad.MyriadClient;
import com.myriad.game.lobby.LobbyMap;
import com.myriad.game.arena.MatchArena;
import com.myriad.network.LobbyNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;

/**
 * Pure-state HUD visibility and banner resolution policy for myriad:lobby.
 *
 * Inside myriad:lobby:
 * - Combat HP/MP/skill HUD and vanilla status bars (health/food/armor/xp) are hidden.
 * - Queue status, short-handed start proposal 15s countdown, and early remake banners remain visible.
 * Outside myriad:lobby:
 * - Combat HUD and vanilla health/food/xp suppression remain controlled solely by CombatHudState.
 * - Vanilla armor bar is never suppressed by lobby HUD policy outside myriad:lobby.
 */
public final class LobbyHudPolicy {
    public record Visibility(
            boolean hideCombatHud,
            boolean suppressVanillaStatusBars,
            boolean suppressVanillaArmorBar,
            boolean showLobbyNoticeBanner) {}

    private LobbyHudPolicy() {}

    public static boolean isInLobby(Level level) {
        return LobbyMap.isLobby(level);
    }

    public static boolean isInLobby() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && isInLobby(mc.level);
    }

    public static Visibility evaluate(boolean inLobby, boolean combatHudEligible) {
        if (inLobby) {
            return new Visibility(true, true, true, true);
        }
        return new Visibility(false, combatHudEligible, false, true);
    }

    public static Visibility current() {
        return evaluate(isInLobby(), CombatHudState.suppressesVanillaStatus());
    }

    public static boolean suppressesVanillaStatus() {
        return current().suppressVanillaStatusBars();
    }

    public static boolean suppressesVanillaArmorBar() {
        return current().suppressVanillaArmorBar();
    }

    public static boolean hidesCombatHud() {
        return isInLobby();
    }

    /**
     * Resolves the top-center notice banner text.
     * Priority: match preparation countdown > short-handed 15s proposal > early remake notice > active lobby queue status.
     */
    public static Component resolveNotice(
            boolean inLobby,
            LobbyNetworking.Snapshot queue,
            int preparationSeconds,
            String characterId) {
        if (preparationSeconds > 0) {
            return Component.translatable(
                    "rivet".equals(characterId) ? "hud.myriad.rivet.preparation" : "hud.myriad.match.preparation",
                    preparationSeconds);
        }
        if (queue != null && queue.position() > 0 && queue.voteSeconds() >= 0) {
            return Component.translatable(
                    "lobby.myriad.proposal_hud",
                    queue.count() / 2,
                    queue.count() / 2,
                    queue.voteSeconds(),
                    MyriadClient.KEY_LOBBY.getTranslatedKeyMessage());
        }
        Component remake = LobbyClient.remakeNotice(queue);
        if (remake != null) {
            return remake;
        }
        if (queue != null && queue.position() > 0) {
            String arenaKey = queue.queuedArena() != null && !queue.queuedArena().isEmpty()
                    ? queue.queuedArena()
                    : queue.arena();
            Component arenaName = MatchArena.Mode.byId(arenaKey).displayName();
            return Component.translatable(
                    "lobby.myriad.queue_hud",
                    arenaName,
                    queue.count(),
                    queue.capacity(),
                    MyriadClient.KEY_LOBBY.getTranslatedKeyMessage(), queue.waitedSeconds());
        }
        return null;
    }

    /** Resolves the lobby now-playing BGM plaque text when a lobby track is actively playing. */
    public static Component resolveLobbyBgmBanner(MatchBgm.Track track) {
        if (track == null || !track.isLobby()) {
            return null;
        }
        Component wrappedTitle = Component.translatable("hud.myriad.lobby_bgm.title_wrap", track.displayName())
                .withStyle(style -> style.withColor(LobbyTheme.GOLD));
        return Component.translatable("hud.myriad.lobby_bgm.now_playing", wrappedTitle);
    }
}
