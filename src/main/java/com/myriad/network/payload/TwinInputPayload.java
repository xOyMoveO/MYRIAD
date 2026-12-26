package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record TwinInputPayload(long sequence,long serial,int key,boolean inherit) implements CustomPacketPayload {
    public static final Type<TwinInputPayload> TYPE=new Type<>(Identifier.parse("myriad:twin_input"));
    public static final StreamCodec<FriendlyByteBuf,TwinInputPayload> CODEC=StreamCodec.of(
            (b,p)->{ b.writeVarLong(p.sequence); b.writeVarLong(p.serial); b.writeByte(p.key); b.writeBoolean(p.inherit); },
            b->new TwinInputPayload(b.readVarLong(),b.readVarLong(),b.readByte(),b.readBoolean()));

    @Override public Type<? extends CustomPacketPayload> type(){ return TYPE; }
}
