package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record SignalAckRequest(long mapVersion, long serial) implements CustomPacketPayload {
    public static final Type<SignalAckRequest> TYPE = new Type<>(Identifier.parse("myriad:signal_ack_request"));
    public static final StreamCodec<FriendlyByteBuf, SignalAckRequest> CODEC = StreamCodec.ofMember(
            (p, b) -> {
                b.writeVarLong(p.mapVersion);
                b.writeVarLong(p.serial);
            },
            b -> new SignalAckRequest(b.readVarLong(), b.readVarLong()));

    public boolean valid() {
        return mapVersion > 0 && serial > 0;
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
