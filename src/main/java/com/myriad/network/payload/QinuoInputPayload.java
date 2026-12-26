package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Only the button and camera generation cross the trust boundary. */
public record QinuoInputPayload(long sequence,int key) implements CustomPacketPayload {
    public static final Type<QinuoInputPayload> TYPE=new Type<>(Identifier.parse("myriad:qinuo_input"));
    public static final StreamCodec<FriendlyByteBuf,QinuoInputPayload> CODEC=StreamCodec.of(
            (b,p)->{ b.writeVarLong(p.sequence); b.writeByte(p.key); },
            b->new QinuoInputPayload(b.readVarLong(),b.readByte()));
    @Override public Type<? extends CustomPacketPayload> type(){ return TYPE; }
}
