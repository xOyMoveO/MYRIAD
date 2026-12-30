package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** duration is the total length of the active timer (transition first, then swap cooldown). */
public record TwinViewPayload(long sequence,int body,int hp,int max,int reserve,int distance,int bearing,int yaw,int q1,int w1,int e1,int q2,int w2,int e2,int r,int swap,int progress,int duration,int mode,int alert,int solo,int channel,int fatigue,int lesson,int mark,int finish,int recast,int uses,int attack,int orderMask) implements CustomPacketPayload {
    /** Bit indices follow Partner.order. Server rechecks the destination on confirmation. */
    public boolean canOrder(int order) { return order>=0 && order<=4 && (orderMask & (1<<order))!=0; }

    public static final Type<TwinViewPayload> TYPE=new Type<>(Identifier.parse("myriad:twin_view"));
    public static final StreamCodec<FriendlyByteBuf,TwinViewPayload> CODEC=StreamCodec.of(
            (b,p)->{ b.writeVarLong(p.sequence);
                for (int value:new int[]{p.body,p.hp,p.max,p.reserve,p.distance,p.bearing,p.yaw,p.q1,p.w1,p.e1,p.q2,p.w2,p.e2,p.r,p.swap,p.progress,p.duration,p.mode,p.alert,p.solo,p.channel,p.fatigue,p.lesson,p.mark,p.finish,p.recast,p.uses,p.attack,p.orderMask}) b.writeVarInt(value); },
            b->new TwinViewPayload(b.readVarLong(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt()));
    public static TwinViewPayload reset(long sequence) { return new TwinViewPayload(sequence,-1,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0); }
    @Override public Type<? extends CustomPacketPayload> type(){ return TYPE; }
}
