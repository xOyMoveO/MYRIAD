package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record SignalAckRequest(long mapVersion, long serial, Reply reply) implements CustomPacketPayload {
    public enum Reply { SEEN, COMING, UNAVAILABLE }

    public SignalAckRequest(long version, long serial) { this(version, serial, Reply.SEEN); }

    public static final Type<SignalAckRequest> TYPE = new Type<>(Identifier.parse("myriad:signal_ack_request_v2"));
    public static final StreamCodec<FriendlyByteBuf, SignalAckRequest> CODEC = StreamCodec.ofMember(
            (p, b) -> {
                b.writeVarLong(p.mapVersion);
                b.writeVarLong(p.serial);
                b.writeEnum(p.reply);
            },
            b -> new SignalAckRequest(b.readVarLong(), b.readVarLong(), b.readEnum(Reply.class)));

    public boolean valid() {
        return mapVersion > 0 && serial > 0 && reply != null;
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
