package com.myriad.network;

import com.google.common.collect.MapMaker;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.training.TrainingGround;
import com.myriad.integration.RealmSession;
import java.util.Map;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.MinecraftServer;

/** Optional public totals on the ordinary status ping. Never used for login or gameplay authorization. */
public record ServerPresence(String mode, int lobby, int matches) {
    private static final String KEY = "myriad:presence";
    // Vanilla transfers this exact Players instance to ServerData. Equal counts on two different
    // servers must never share a badge. Weak identity keys also release discarded refresh results.
    private static final Map<ServerStatus.Players, ServerPresence> SNAPSHOTS = new MapMaker().weakKeys().makeMap();

    public static ServerPresence get(ServerStatus.Players players) {
        return players == null ? null : SNAPSHOTS.get(players);
    }

    public static void forget(ServerStatus.Players players) {
        if (players != null) SNAPSHOTS.remove(players);
    }

    /** Called once per native status rebuild on the server thread, never on a Netty request. */
    public static void capture(MinecraftServer server, ServerStatus status) {
        if (!server.repliesToStatus() || server.hidesOnlinePlayers() || !ModState.isEnabled()
                || RealmSession.isManaged() || status.players().isEmpty()) return;
        GameManager manager = GameManager.get();
        if (manager == null) return;
        int lobby = 0, waitingInOverworld = 0;
        for (var player : server.getPlayerList().getPlayers()) {
            if (player instanceof AiHeroPlayer || !player.allowsListing() || player.isSpectator()
                    || manager.isParticipant(player.getUUID()) || TrainingGround.isTraining(player)) continue;
            if (LobbySystem.isInBuiltinLobby(player)) lobby++;
            else if (player.level() == server.overworld() && !player.isCreative()) waitingInOverworld++;
        }
        // A map override defines an overworld spawn, without a separate lobby boundary.
        if (waitingInOverworld > 0 && LobbySystem.hasCustomLobbyOverride(server)) lobby += waitingInOverworld;
        boolean playing = switch (manager.getPhase()) {
            case PICKING, PLAYING -> true;
            case WAITING, ENDED -> false;
        };
        String mode = QueueLobby.isArenaReadyCached() ? MatchArena.active().id : "unavailable";
        new ServerPresence(mode, lobby, playing ? 1 : 0).attach(status.players().get());
    }

    void attach(ServerStatus.Players players) {
        if (lobby >= 0 && lobby <= players.online() && (matches == 0 || matches == 1)
                && ("3v3".equals(mode) || "5v5".equals(mode) || "unavailable".equals(mode))) {
            SNAPSHOTS.put(players, this);
        }
    }

    private static int number(JsonElement value) {
        if (!(value instanceof JsonPrimitive n) || !n.isNumber()) return -1;
        String text = n.getAsString();
        if (text.isEmpty() || text.length() > 9) return -1;
        int result = 0;
        for (int i = 0; i < text.length(); i++) {
            int digit = text.charAt(i) - '0';
            if (digit < 0 || digit > 9) return -1;
            result = result * 10 + digit;
        }
        return result;
    }

    /** Augment only the packet's JSON codec, preserving vanilla's complete success and error results. */
    public static final class Extension implements Codec.ResultFunction<ServerStatus> {
        @Override public <T> DataResult<Pair<ServerStatus, T>> apply(DynamicOps<T> ops, T input,
                DataResult<Pair<ServerStatus, T>> result) {
            if (input instanceof JsonObject root && root.get(KEY) instanceof JsonObject data
                    && number(data.get("protocol")) == NetworkProtocol.VERSION
                    && data.get("mode") instanceof JsonPrimitive mode && mode.isString()) {
                result.result().flatMap(pair -> pair.getFirst().players()).ifPresent(players ->
                        new ServerPresence(mode.getAsString(), number(data.get("lobby")),
                                number(data.get("matches"))).attach(players));
            }
            return result;
        }

        @Override public <T> DataResult<T> coApply(DynamicOps<T> ops, ServerStatus status, DataResult<T> result) {
            ServerPresence presence = get(status.players().orElse(null));
            if (presence == null || !(result.result().orElse(null) instanceof JsonObject root) || root.has(KEY)) {
                return result;
            }
            var data = new JsonObject();
            data.addProperty("protocol", NetworkProtocol.VERSION);
            data.addProperty("mode", presence.mode());
            data.addProperty("lobby", presence.lobby());
            data.addProperty("matches", presence.matches());
            root.add(KEY, data);
            // ByteBufCodecs.lenientJson(32767) limits the entire status, including the server icon.
            if (root.toString().length() > 32767) root.remove(KEY);
            return result;
        }
    }
}
