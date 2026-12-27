package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Viewer-specific public costume only. No coordinates, commands or reserve health. */
public record TwinPosePayload(int entity,boolean wei,boolean friendlyPaper,boolean solo) implements CustomPacketPayload {
    public static final Type<TwinPosePayload> TYPE=new Type<>(Identifier.parse("myriad:twin_pose"));
    public static final StreamCodec<FriendlyByteBuf,TwinPosePayload> CODEC=StreamCodec.of(
            (b,p)->{b.writeVarInt(p.entity); b.writeBoolean(p.wei); b.writeBoolean(p.friendlyPaper); b.writeBoolean(p.solo);},
            b->new TwinPosePayload(b.readVarInt(),b.readBoolean(),b.readBoolean(),b.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type(){ return TYPE; }
}
