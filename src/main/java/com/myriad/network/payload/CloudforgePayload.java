package com.myriad.network.payload;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Public event clock, personal channel and anonymous fixed points. Never carries the RNG or a target ID. */
public record CloudforgePayload(UUID match, long tick, int first, int gates, int round, int card, int remaining,
        int near, int progress, boolean contested, int visible, int objectives, int forged, boolean scanned,
        List<Print> prints) implements CustomPacketPayload {
    public record Print(float x, float z, long until) {}
    public static final Type<CloudforgePayload> TYPE = new Type<>(Identifier.parse("myriad:cloudforge_v1"));
    public static final StreamCodec<FriendlyByteBuf,CloudforgePayload> CODEC = StreamCodec.ofMember(
            CloudforgePayload::write,CloudforgePayload::read);
    @Override public Type<CloudforgePayload> type() { return TYPE; }

    private void write(FriendlyByteBuf b) {
        b.writeUUID(match); b.writeVarLong(tick); b.writeByte(first); b.writeByte(gates);
        b.writeInt(round); b.writeByte(card); b.writeByte(remaining); b.writeByte(near); b.writeByte(progress);
        b.writeBoolean(contested); b.writeByte(visible); b.writeInt(objectives); b.writeByte(forged);
        b.writeBoolean(scanned); b.writeByte(prints.size());
        for (var p : prints) { b.writeFloat(p.x); b.writeFloat(p.z); b.writeVarLong(p.until); }
    }

    private static CloudforgePayload read(FriendlyByteBuf b) {
        var match = b.readUUID();
        long tick = b.readVarLong();
        int first=b.readByte(), gates=b.readByte(), round=b.readInt(), card=b.readByte(), remaining=b.readByte();
        int near=b.readByte(), progress=b.readByte();
        boolean contested=b.readBoolean();
        int visible=b.readByte(), objectives=b.readInt(), forged=b.readByte();
        boolean scanned=b.readBoolean();
        int size=b.readUnsignedByte();
        if (size>6) throw new IllegalArgumentException("Invalid lantern samples");
        var prints=new ArrayList<Print>();
        for(int i=0;i<size;i++) prints.add(new Print(b.readFloat(),b.readFloat(),b.readVarLong()));
        return new CloudforgePayload(match,tick,first,gates,round,card,remaining,near,progress,contested,
                visible,objectives,forged,scanned,List.copyOf(prints));
    }

    public record Request(UUID match, int round, int box, boolean start, long seq) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.parse("myriad:cloudforge_interact_v1"));
        public static final StreamCodec<FriendlyByteBuf,Request> CODEC = StreamCodec.ofMember((r,b)-> {
            b.writeUUID(r.match); b.writeInt(r.round); b.writeByte(r.box); b.writeBoolean(r.start); b.writeVarLong(r.seq);
        }, b -> new Request(b.readUUID(), b.readInt(), b.readByte(), b.readBoolean(), b.readVarLong()));
        @Override public Type<Request> type() { return TYPE; }
    }
}
