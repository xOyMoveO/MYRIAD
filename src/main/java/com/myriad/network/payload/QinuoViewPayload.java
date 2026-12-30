package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** Private display state. No observer receives a body position through this payload. */
public record QinuoViewPayload(long sequence,int mode,Vec3 eye,int gun,int ammo,int energy,int capacity,
        int left,int right,int selected,int charges,int reload,int source,int timer,int boost,int core,int wall,
        int lesson,int recoil,int spread,int damage,int assembly,int q,int w,int alarm,boolean entering) implements CustomPacketPayload {
    public static final Type<QinuoViewPayload> TYPE=new Type<>(Identifier.parse("myriad:qinuo_view"));
    public static final StreamCodec<FriendlyByteBuf,QinuoViewPayload> CODEC=StreamCodec.ofMember(
            QinuoViewPayload::write,QinuoViewPayload::read);
    private void write(FriendlyByteBuf b) {
        b.writeVarLong(sequence);
        b.writeByte(mode);
        b.writeBoolean(entering);
        if (remote()) { b.writeDouble(eye.x); b.writeDouble(eye.y); b.writeDouble(eye.z); }
        for (int v:new int[]{gun,ammo,energy,capacity,left,right,selected,charges,reload,source,timer,boost,
                core,wall,lesson,recoil,spread,damage,assembly,q,w,alarm}) b.writeVarInt(v);
    }
    private static QinuoViewPayload read(FriendlyByteBuf b) {
        long id=b.readVarLong();
        int mode=b.readByte();
        boolean entering=b.readBoolean();
        Vec3 pos=mode==1||mode==2||mode==4?new Vec3(b.readDouble(),b.readDouble(),b.readDouble()):Vec3.ZERO;
        return new QinuoViewPayload(id,mode,pos,b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),
                b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),
                b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),
                b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),b.readVarInt(),entering);
    }
    public static QinuoViewPayload reset(long seq) {
        return new QinuoViewPayload(seq,-1,Vec3.ZERO,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,false);
    }
    public boolean remote(){return mode==1 || mode==2 || mode==4;}
    public boolean valid() {
        return (!entering || mode==0) && sequence>0 && mode>=-1 && mode<=4 && gun>=0 && gun<4 && source>=0 && source<4
                && lesson>=0 && lesson<=8 && eye.lengthSqr()<2e15;
    }
    @Override public Type<? extends CustomPacketPayload> type(){ return TYPE; }
}
