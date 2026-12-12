package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Opens a local sample board for the command issuer. */
public record HealthPreviewPayload() implements CustomPacketPayload {
    public static final Type<HealthPreviewPayload> TYPE = new Type<>(Identifier.parse("myriad:health_preview"));
    public static final StreamCodec<FriendlyByteBuf, HealthPreviewPayload> CODEC = StreamCodec.unit(new HealthPreviewPayload());
    @Override public Type<HealthPreviewPayload> type() { return TYPE; }
}
