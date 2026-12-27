package com.myriad.network;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Physical-client implementation, never resolved by common initialization or server sends. */
@Environment(EnvType.CLIENT)
final class ClientPackets {
    private ClientPackets() {}

    static void sendToServer(CustomPacketPayload payload, CustomPacketPayload... additionalPayloads) {
        if (net.minecraft.client.Minecraft.getInstance().getConnection()==null
                || !ClientPlayNetworking.canSend(payload.type().id())) return;
        ClientPlayNetworking.send(payload);
        for (CustomPacketPayload additional : additionalPayloads) {
            if (ClientPlayNetworking.canSend(additional.type().id())) ClientPlayNetworking.send(additional);
        }
    }
}
