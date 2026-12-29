package com.myriad.network;

import com.myriad.character.FirstGroupSkills;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.HeroSkinPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.Map;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/** Track actual human bodies, independently of teams, weapon slots and skill state. */
public final class HeroSkinSync {
    private static final Map<ServerGamePacketListenerImpl, Boolean> CHOICES = new WeakHashMap<>();
    private static final Map<ServerPlayer, Map<ServerPlayer, String>> WATCHERS = new WeakHashMap<>();

    private HeroSkinSync() {}

    public static void choose(ServerPlayer player, boolean hero) {
        if (!(player instanceof AiHeroPlayer)) CHOICES.put(player.connection, hero);
    }

    static void register() {
        EntityTrackingEvents.START_TRACKING.register((entity, viewer) -> {
            if (entity instanceof ServerPlayer actor && !(actor instanceof AiHeroPlayer)
                    && !(viewer instanceof AiHeroPlayer) && actor != viewer)
                WATCHERS.computeIfAbsent(actor, k -> new WeakHashMap<>()).put(viewer, "");
        });
        EntityTrackingEvents.STOP_TRACKING.register((entity, viewer) -> {
            if (entity instanceof ServerPlayer actor) {
                var peers = WATCHERS.get(actor);
                if (peers != null) peers.remove(viewer);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> WATCHERS.forEach((actor, peers) -> {
            if (peers.isEmpty() || actor.isRemoved() || actor.level().getServer() != server) return;
            String role = publicRole(actor);
            for (var peer : peers.entrySet()) {
                var viewer = peer.getKey();
                if (viewer.isRemoved() || viewer.level() != actor.level()) continue;
                String next = ModState.isActiveFor(viewer) ? role : "";
                if (next.equals(peer.getValue())) continue;
                if (!next.isEmpty() && !VisionSystem.canSee(viewer, actor)) continue;
                Packets.sendToPlayer(viewer, new HeroSkinPayload(actor.getUUID(), actor.getId(), next));
                peer.setValue(next);
            }
        }));
    }

    private static String publicRole(ServerPlayer actor) {
        if (!ModState.isActiveFor(actor) || !CHOICES.getOrDefault(actor.connection, true)) return "";
        var manager = GameManager.get();
        if (manager.getPhase() == GameManager.Phase.PICKING && manager.isParticipant(actor.getUUID())) return "";
        String role = PlayerDataProvider.get(actor).getCharacterId();
        return role != null && FirstGroupSkills.active(role) ? role : "";
    }
}
