package com.myriad.network;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/** Shared send entry points; recipient selection remains at the authoritative gameplay caller. */
public final class Packets {
    private Packets() {}

    public static void sendToPlayer(ServerPlayer player, CustomPacketPayload payload,
            CustomPacketPayload... additionalPayloads) {
        if (player instanceof com.myriad.game.ai.AiHeroPlayer ai) {
            ai.aiConnection().consumeCustomPayload(payload);
            for (CustomPacketPayload additional : additionalPayloads) {
                ai.aiConnection().consumeCustomPayload(additional);
            }
            return;
        }
        com.myriad.game.ai.MatchControl.observe(player,payload);
        ServerPlayNetworking.send(player, payload);
        for (CustomPacketPayload additional : additionalPayloads) ServerPlayNetworking.send(player, additional);
    }

    @Environment(EnvType.CLIENT)
    public static void sendToServer(CustomPacketPayload payload, CustomPacketPayload... additionalPayloads) {
        ClientPackets.sendToServer(payload, additionalPayloads);
    }
}
