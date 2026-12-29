package com.myriad.network.payload;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Private, on-demand result. No target or opponent identities. */
public record PracticeReport(long request,long session,int ticks,int hits,int critical,int controlled,
        double health,double shield,double overflow,double largest,double peak,double incoming,double healing,
        double mana,String conditions,boolean mixed,List<Part> sources,int chapter,int progress,boolean complete)
        implements CustomPacketPayload {
    public record Part(String skill,int type,double total){}
    public static final Type<PracticeReport> TYPE=new Type<>(Identifier.parse("myriad:practice_report"));
    public static final StreamCodec<FriendlyByteBuf,PracticeReport> CODEC=StreamCodec.ofMember(PracticeReport::write,PracticeReport::read);
    private void write(FriendlyByteBuf b){
        b.writeLong(request);b.writeLong(session);b.writeVarInt(ticks);b.writeVarInt(hits);
        b.writeVarInt(critical);b.writeVarInt(controlled);
        for(double value:new double[]{health,shield,overflow,largest,peak,incoming,healing,mana})b.writeDouble(value);
        b.writeUtf(conditions,2048);b.writeBoolean(mixed);b.writeVarInt(sources.size());
        for(var part:sources){b.writeUtf(part.skill,96);b.writeInt(part.type);b.writeDouble(part.total);}
        b.writeVarInt(chapter);b.writeVarInt(progress);b.writeBoolean(complete);
    }
    private static PracticeReport read(FriendlyByteBuf b){
        long request=b.readLong(),session=b.readLong();
        int ticks=b.readVarInt(),hits=b.readVarInt(),crit=b.readVarInt(),controlled=b.readVarInt();
        double health=b.readDouble(),shield=b.readDouble(),overflow=b.readDouble(),largest=b.readDouble(),
                peak=b.readDouble(),incoming=b.readDouble(),heal=b.readDouble(),mana=b.readDouble();
        String conditions=b.readUtf(2048);
        boolean mixed=b.readBoolean();
        int count=b.readVarInt();
        if(count<0||count>64)throw new IllegalArgumentException("Invalid practice report");
        var parts=new ArrayList<Part>(count);
        for(int i=0;i<count;i++)parts.add(new Part(b.readUtf(96),b.readInt(),b.readDouble()));
        return new PracticeReport(request,session,ticks,hits,crit,controlled,health,shield,overflow,largest,
                peak,incoming,heal,mana,conditions,mixed,List.copyOf(parts),b.readVarInt(),b.readVarInt(),b.readBoolean());
    }
    @Override public Type<PracticeReport> type(){return TYPE;}
}
