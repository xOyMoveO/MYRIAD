package com.myriad.network.payload;

import com.myriad.game.signal.SignalChoice;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Only normalized image coordinates are accepted. There is no world height or entity target. */
public record MapSignalRequest(long mapVersion, double u, double v, int kind, long sightSession, long observed) implements CustomPacketPayload {
    public MapSignalRequest(long version, double u, double v, int kind) {
        this(version, u, v, kind, 0, 0);
    }

    public static final Type<MapSignalRequest> TYPE = new Type<>(Identifier.parse("myriad:map_signal_request_v2"));
    public static final StreamCodec<FriendlyByteBuf, MapSignalRequest> CODEC = StreamCodec.ofMember(
            (p, b) -> {
                b.writeVarLong(p.mapVersion);
                b.writeDouble(p.u);
                b.writeDouble(p.v);
                b.writeVarInt(p.kind);
                b.writeVarLong(p.sightSession);
                b.writeVarLong(p.observed);
            },
            b -> new MapSignalRequest(b.readVarLong(), b.readDouble(), b.readDouble(), b.readVarInt(), b.readVarLong(), b.readVarLong()));

    public boolean valid() {
        return mapVersion > 0 && u >= 0 && u <= 1 && v >= 0 && v <= 1 && SignalChoice.validMap(kind)
                && (sightSession == 0 && observed == 0 || sightSession > 0 && observed >= 0);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
