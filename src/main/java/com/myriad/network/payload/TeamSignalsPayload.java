package com.myriad.network.payload;

import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.TeamSignalKind;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** Only world-wheel signals carry a 3D target. The map list must never feed world rendering or AI. */
public record TeamSignalsPayload(String dimension, int faction, List<Entry> entries,
        long mapVersion, List<MapEntry> mapEntries) implements CustomPacketPayload {
    public static final int LIMIT = 12, LIFE = 100;
    public static final Type<TeamSignalsPayload> TYPE = new Type<>(Identifier.parse("myriad:team_signals_v2"));
    public static final StreamCodec<FriendlyByteBuf, TeamSignalsPayload> CODEC =
            StreamCodec.ofMember(TeamSignalsPayload::write, TeamSignalsPayload::read);

    public record Entry(long serial, UUID sender, String name, int kind, Vec3 position, int remaining,
            int acknowledgements) {
        public Entry(long serial, UUID sender, String name, int kind, Vec3 position, int remaining) {
            this(serial, sender, name, kind, position, remaining, 0);
        }
    }

    public record MapEntry(long serial, UUID sender, String name, int kind, double x, double z, int remaining,
            int acknowledgements) {}

    public TeamSignalsPayload {
        entries = List.copyOf(entries);
        mapEntries = List.copyOf(mapEntries);
        if (faction < 0 || faction > 2 || entries.size() + mapEntries.size() > LIMIT
                || mapVersion < 0 || !mapEntries.isEmpty() && mapVersion == 0) {
            throw new IllegalArgumentException("Invalid signal snapshot");
        }
    }

    private void write(FriendlyByteBuf b) {
        b.writeUtf(dimension, 256);
        b.writeVarInt(faction);
        b.writeVarLong(mapVersion);
        b.writeVarInt(entries.size());
        for (var e : entries) {
            writeHeader(b, e.serial, e.sender, e.name, e.kind, e.remaining, e.acknowledgements);
            b.writeDouble(e.position.x);
            b.writeDouble(e.position.y);
            b.writeDouble(e.position.z);
        }
        b.writeVarInt(mapEntries.size());
        for (var e : mapEntries) {
            writeHeader(b, e.serial, e.sender, e.name, e.kind, e.remaining, e.acknowledgements);
            b.writeDouble(e.x);
            b.writeDouble(e.z);
        }
    }

    private static void writeHeader(FriendlyByteBuf b, long serial, UUID sender, String name, int kind,
            int remaining, int acknowledgements) {
        b.writeVarLong(serial);
        b.writeUUID(sender);
        b.writeUtf(name, 64);
        b.writeVarInt(kind);
        b.writeVarInt(remaining);
        b.writeVarInt(acknowledgements);
    }

    private static TeamSignalsPayload read(FriendlyByteBuf b) {
        String dim = b.readUtf(256);
        int team = b.readVarInt();
        long version = b.readVarLong();
        var entries = new ArrayList<Entry>();
        var mapEntries = new ArrayList<MapEntry>();
        for (int layer = 0; layer < 2; layer++) {
            int count = b.readVarInt();
            if (count < 0 || count > LIMIT - entries.size()) throw new IllegalArgumentException("Too many signals");
            for (int i = 0; i < count; i++) {
                long serial = b.readVarLong();
                UUID sender = b.readUUID();
                String name = b.readUtf(64);
                int kind = b.readVarInt(), remaining = b.readVarInt(), acks = b.readVarInt();
                boolean validKind = layer == 0 ? SignalChoice.valid(kind) : TeamSignalKind.valid(kind);
                if (serial <= 0 || !validKind || remaining < 1 || remaining > LIFE
                        || acks < 0 || acks > 4 || version == 0 && acks != 0) {
                    throw new IllegalArgumentException("Invalid signal entry");
                }
                if (layer == 0) {
                    var point = new Vec3(b.readDouble(), b.readDouble(), b.readDouble());
                    if (!TeamSignalRequest.finite(point)) throw new IllegalArgumentException("Invalid world point");
                    entries.add(new Entry(serial, sender, name, kind, point, remaining, acks));
                } else {
                    double x = b.readDouble(), z = b.readDouble();
                    if (!validPoint(x, z)) throw new IllegalArgumentException("Invalid map point");
                    mapEntries.add(new MapEntry(serial, sender, name, kind, x, z, remaining, acks));
                }
            }
        }
        return new TeamSignalsPayload(dim, team, entries, version, mapEntries);
    }

    public static boolean validPoint(double x, double z) {
        return Math.abs(x) <= 29_999_984 && Math.abs(z) <= 29_999_984;
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
