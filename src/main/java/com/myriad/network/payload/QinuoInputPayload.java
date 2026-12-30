package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** The server chooses the muzzle, reach, targets and costs. Angles apply only to a remote camera. */
public record QinuoInputPayload(long sequence, int key, float yaw, float pitch) implements CustomPacketPayload {
    public static final int AIM = 7;

    public QinuoInputPayload(long sequence, int key) {
        this(sequence, key, 0, 0);
    }

    public boolean valid() {
        return key >= 0 && key <= AIM && Float.isFinite(yaw) && Math.abs(yaw) <= 180
                && Float.isFinite(pitch) && Math.abs(pitch) <= 90;
    }
    public static final Type<QinuoInputPayload> TYPE=new Type<>(Identifier.parse("myriad:qinuo_input"));
    public static final StreamCodec<FriendlyByteBuf,QinuoInputPayload> CODEC=StreamCodec.of(
            (b,p)->{ b.writeVarLong(p.sequence); b.writeByte(p.key); b.writeFloat(p.yaw); b.writeFloat(p.pitch); },
            b->new QinuoInputPayload(b.readVarLong(),b.readByte(),b.readFloat(),b.readFloat()));
    @Override public Type<? extends CustomPacketPayload> type(){ return TYPE; }
}
