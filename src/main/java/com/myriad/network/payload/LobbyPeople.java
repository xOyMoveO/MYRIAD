package com.myriad.network.payload;

import com.myriad.network.PayloadBuffers;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Only same-session online humans. The server never receives the viewer's local contacts. */
public record LobbyPeople(long request, int page, int total, List<Row> players) implements CustomPacketPayload {
    public static final int SIZE = 32;
    public record Row(UUID id, String name, boolean grouped, boolean available) {}
    public static final Type<LobbyPeople> TYPE = new Type<>(Identifier.parse("myriad:lobby_people"));
    public static final StreamCodec<FriendlyByteBuf, LobbyPeople> CODEC = StreamCodec.ofMember(
            (value, buf) -> {
                buf.writeLong(value.request);
                buf.writeVarInt(value.page);
                buf.writeVarInt(value.total);
                PayloadBuffers.writeCollection(buf,value.players,(b,row) -> {
                    b.writeUUID(row.id());
                    b.writeUtf(row.name(),64);
                    b.writeBoolean(row.grouped());
                    b.writeBoolean(row.available());
                });
            },buf -> {
                long request=buf.readLong();
                int page=buf.readVarInt(), total=buf.readVarInt(), n=buf.readVarInt();
                if (page<0 || total<0 || n<0 || n>SIZE || n>total) throw new IllegalArgumentException("Bad lobby page");
                var rows=new ArrayList<Row>(n);
                for(int i=0;i<n;i++) rows.add(new Row(buf.readUUID(),buf.readUtf(64),buf.readBoolean(),buf.readBoolean()));
                return new LobbyPeople(request,page,total,List.copyOf(rows));
            });
    @Override public Type<LobbyPeople> type() { return TYPE; }
}
