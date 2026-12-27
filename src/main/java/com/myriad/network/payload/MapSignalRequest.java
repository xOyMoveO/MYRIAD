package com.myriad.network.payload;

import com.myriad.game.signal.TeamSignalKind;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Only normalized image coordinates are accepted. There is no world height or entity target. */
public record MapSignalRequest(long mapVersion, double u, double v, int kind) implements CustomPacketPayload {
    public static final Type<MapSignalRequest> TYPE = new Type<>(Identifier.parse("myriad:map_signal_request"));
    public static final StreamCodec<FriendlyByteBuf, MapSignalRequest> CODEC = StreamCodec.ofMember(
            (p, b) -> {
                b.writeVarLong(p.mapVersion);
                b.writeDouble(p.u);
                b.writeDouble(p.v);
                b.writeVarInt(p.kind);
            },
            b -> new MapSignalRequest(b.readVarLong(), b.readDouble(), b.readDouble(), b.readVarInt()));

    public boolean valid() {
        return mapVersion > 0 && u >= 0 && u <= 1 && v >= 0 && v <= 1 && TeamSignalKind.valid(kind);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
