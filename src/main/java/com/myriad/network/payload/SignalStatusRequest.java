package com.myriad.network.payload;

import com.myriad.game.signal.SignalStatus;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record SignalStatusRequest(long mapVersion, SignalStatus status) implements CustomPacketPayload {
    public static final Type<SignalStatusRequest> TYPE = new Type<>(Identifier.parse("myriad:signal_status"));
    public static final StreamCodec<FriendlyByteBuf, SignalStatusRequest> CODEC = StreamCodec.ofMember(
            (p, b) -> {
                b.writeVarLong(p.mapVersion);
                b.writeEnum(p.status);
            },
            b -> new SignalStatusRequest(b.readVarLong(), b.readEnum(SignalStatus.class)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
