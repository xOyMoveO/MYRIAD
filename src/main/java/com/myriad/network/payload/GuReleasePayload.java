package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Key-up only. Timing, target, rank and cost remain server-owned. */
public record GuReleasePayload() implements CustomPacketPayload {
    public static final Type<GuReleasePayload> TYPE = new Type<>(Identifier.parse("myriad:gu_release"));
    public static final StreamCodec<FriendlyByteBuf,GuReleasePayload> CODEC = StreamCodec.unit(new GuReleasePayload());
    @Override public Type<GuReleasePayload> type() { return TYPE; }
}
