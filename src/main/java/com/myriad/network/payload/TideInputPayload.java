package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** One press and its release or cancellation share a sequence. Timing, selection and distance belong to the server. */
public record TideInputPayload(int gesture, Edge edge) implements CustomPacketPayload {
    public enum Edge { PRESS, RELEASE, CANCEL }
    public static final Type<TideInputPayload> TYPE = new Type<>(Identifier.parse("myriad:tide_input"));
    public static final StreamCodec<FriendlyByteBuf, TideInputPayload> CODEC = StreamCodec.of(
            (buf, input) -> { buf.writeVarInt(input.gesture()); buf.writeEnum(input.edge()); },
            buf -> new TideInputPayload(buf.readVarInt(), buf.readEnum(Edge.class)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
