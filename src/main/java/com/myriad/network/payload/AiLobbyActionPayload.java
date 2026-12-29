package com.myriad.network.payload;

import com.myriad.Myriad;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Client-to-server intent for singleplayer AI start and multiplayer AI-fill invitation workflows. */
public record AiLobbyActionPayload(String action, long token, String splitMode, String configJson, long requestId)
        implements CustomPacketPayload {
    public AiLobbyActionPayload(String action, long token, String splitMode, String configJson) {
        this(action, token, splitMode, configJson, 0L);
    }

    public static final Type<AiLobbyActionPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "ai_lobby_action"));
    public static final StreamCodec<FriendlyByteBuf, AiLobbyActionPayload> CODEC = StreamCodec.ofMember(
            (payload, buf) -> {
                buf.writeUtf(payload.action == null ? "" : payload.action, 32);
                buf.writeLong(payload.token);
                buf.writeUtf(payload.splitMode == null ? "" : payload.splitMode, 16);
                buf.writeUtf(payload.configJson == null ? "" : payload.configJson, 4096);
                buf.writeVarLong(payload.requestId);
            },
            buf -> new AiLobbyActionPayload(
                    buf.readUtf(32),
                    buf.readLong(),
                    buf.readUtf(16),
                    buf.readUtf(4096), buf.readVarLong()));

    @Override
    public Type<AiLobbyActionPayload> type() {
        return TYPE;
    }
}
