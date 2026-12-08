package com.myriad.network.payload;

import com.myriad.network.Packets;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** Authoritative notification that the local player consumed or deployed a tactical supply. */
public record SupplyUsePayload(int kind, boolean offhand) implements CustomPacketPayload {
    public static final int BLOOD_PILL = 0;
    public static final int MANA_PILL = 1;
    public static final int SPIRIT_SNARE = 2;
    public static final int SCOUT_TOTEM = 3;
    public static final int TRUE_SIGHT_CHARM = 4;

    public static final Type<SupplyUsePayload> TYPE = new Type<>(Identifier.parse("myriad:supply_use"));
    public static final StreamCodec<FriendlyByteBuf, SupplyUsePayload> CODEC = StreamCodec.ofMember(
            (payload, buf) -> {
                buf.writeVarInt(payload.kind);
                buf.writeBoolean(payload.offhand);
            },
            buf -> new SupplyUsePayload(buf.readVarInt(), buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void send(ServerPlayer player, int kind, boolean offhand) {
        Packets.sendToPlayer(player, new SupplyUsePayload(kind, offhand));
    }
}
