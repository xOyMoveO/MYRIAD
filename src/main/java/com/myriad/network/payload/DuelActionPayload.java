package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** The sender is always the connection owner. Revision identifies an invitation or one exact phase. */
public record DuelActionPayload(long revision, String action) implements CustomPacketPayload {
    public static final Type<DuelActionPayload> TYPE = new Type<>(Identifier.parse("myriad:duel_action"));
    public static final StreamCodec<FriendlyByteBuf,DuelActionPayload> CODEC = StreamCodec.ofMember(
            (p,b) -> { b.writeLong(p.revision); b.writeUtf(p.action, 160); },
            b -> new DuelActionPayload(b.readLong(), b.readUtf(160)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
