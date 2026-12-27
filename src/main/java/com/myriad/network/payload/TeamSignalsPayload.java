package com.myriad.network.payload;

import com.myriad.game.signal.SignalChoice;
import com.myriad.game.signal.SignalStatus;
import com.myriad.network.payload.SignalAckRequest.Reply;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** Only wheel entries have world coordinates. Replies are personalized counts, never a roster. */
public record TeamSignalsPayload(String dimension, int faction, List<Entry> entries,
        long mapVersion, List<MapEntry> mapEntries, List<StatusEntry> statuses, long revision) implements CustomPacketPayload {
    public static final int LIMIT = 12, LIFE = 100;
    public static final Type<TeamSignalsPayload> TYPE = new Type<>(Identifier.parse("myriad:team_signals_v3"));
    public static final StreamCodec<FriendlyByteBuf, TeamSignalsPayload> CODEC =
            StreamCodec.ofMember(TeamSignalsPayload::write, TeamSignalsPayload::read);

    public record Replies(int seen, int coming, int unavailable, Reply mine) {
        public static final Replies NONE = new Replies(0, 0, 0, null);

        public Replies {
            if (seen < 0 || coming < 0 || unavailable < 0 || (long) seen + coming + unavailable > 4
                    || mine == Reply.SEEN && seen == 0 || mine == Reply.COMING && coming == 0
                    || mine == Reply.UNAVAILABLE && unavailable == 0) throw new IllegalArgumentException("Invalid replies");
        }

        public int total() { return seen + coming + unavailable; }
    }

    public record Entry(long serial, UUID sender, String name, int kind, Vec3 position, int remaining,
            Replies replies) {
        public Entry(long serial, UUID sender, String name, int kind, Vec3 position, int remaining) {
            this(serial, sender, name, kind, position, remaining, Replies.NONE);
        }
        public int acknowledgements() { return replies.total(); }
    }

    public record MapEntry(long serial, UUID sender, String name, int kind, double x, double z, int remaining,
            Replies replies, boolean localCue) {
        public int acknowledgements() { return replies.total(); }
    }

    public record StatusEntry(long serial, UUID sender, String name, SignalStatus status, int ticks, int remaining) {
        public StatusEntry {
            if (serial <= 0 || remaining < 1 || remaining > LIFE || ticks < 0
                    || (status == SignalStatus.COOLDOWN) != (ticks > 0))
                throw new IllegalArgumentException("Invalid status");
        }
    }

    public TeamSignalsPayload {
        entries = List.copyOf(entries);
        mapEntries = List.copyOf(mapEntries);
        statuses = List.copyOf(statuses);
        if (faction < 0 || faction > 2 || entries.size() + mapEntries.size() + statuses.size() > LIMIT
                || mapVersion < 0 || revision <= 0 || mapVersion == 0 && (!mapEntries.isEmpty() || !statuses.isEmpty()))
            throw new IllegalArgumentException("Invalid signal snapshot");
    }

    private void write(FriendlyByteBuf b) {
        b.writeUtf(dimension, 256);
        b.writeVarInt(faction);
        b.writeVarLong(mapVersion);
        b.writeVarLong(revision);
        b.writeVarInt(entries.size());
        for (var e : entries) {
            writeHeader(b, e.serial, e.sender, e.name, e.kind, e.remaining, e.replies);
            b.writeDouble(e.position.x);
            b.writeDouble(e.position.y);
            b.writeDouble(e.position.z);
        }
        b.writeVarInt(mapEntries.size());
        for (var e : mapEntries) {
            writeHeader(b, e.serial, e.sender, e.name, e.kind, e.remaining, e.replies);
            b.writeDouble(e.x);
            b.writeDouble(e.z);
            b.writeBoolean(e.localCue);
        }
        b.writeVarInt(statuses.size());
        for (var e : statuses) {
            b.writeVarLong(e.serial);
            b.writeUUID(e.sender);
            b.writeUtf(e.name, 64);
            b.writeEnum(e.status);
            b.writeVarInt(e.ticks);
            b.writeVarInt(e.remaining);
        }
    }

    private static void writeHeader(FriendlyByteBuf b, long serial, UUID sender, String name, int kind,
            int remaining, Replies replies) {
        b.writeVarLong(serial);
        b.writeUUID(sender);
        b.writeUtf(name, 64);
        b.writeVarInt(kind);
        b.writeVarInt(remaining);
        b.writeByte(replies.seen);
        b.writeByte(replies.coming);
        b.writeByte(replies.unavailable);
        b.writeNullable(replies.mine, FriendlyByteBuf::writeEnum);
    }

    private static int count(FriendlyByteBuf b, int available) {
        int count = b.readVarInt();
        if (count < 0 || count > available) throw new IllegalArgumentException("Too many signals");
        return count;
    }

    private static TeamSignalsPayload read(FriendlyByteBuf b) {
        String dim = b.readUtf(256);
        int team = b.readVarInt();
        long version = b.readVarLong(), revision = b.readVarLong();
        var entries = new ArrayList<Entry>();
        var mapEntries = new ArrayList<MapEntry>();
        var statuses = new ArrayList<StatusEntry>();
        for (int layer = 0; layer < 2; layer++) {
            int count = count(b, LIMIT - entries.size());
            for (int i = 0; i < count; i++) {
                long serial = b.readVarLong();
                UUID sender = b.readUUID();
                String name = b.readUtf(64);
                int kind = b.readVarInt(), remaining = b.readVarInt();
                var replies = new Replies(b.readUnsignedByte(), b.readUnsignedByte(), b.readUnsignedByte(),
                        b.readNullable(buf -> buf.readEnum(Reply.class)));
                boolean validKind = layer == 0 ? SignalChoice.valid(kind) : SignalChoice.validMap(kind);
                if (serial <= 0 || !validKind || remaining < 1 || remaining > LIFE || version == 0 && replies.total() != 0)
                    throw new IllegalArgumentException("Invalid signal entry");
                if (layer == 0) {
                    var point = new Vec3(b.readDouble(), b.readDouble(), b.readDouble());
                    if (!TeamSignalRequest.finite(point)) throw new IllegalArgumentException("Invalid world point");
                    entries.add(new Entry(serial, sender, name, kind, point, remaining, replies));
                } else {
                    double x = b.readDouble(), z = b.readDouble();
                    if (!validPoint(x, z)) throw new IllegalArgumentException("Invalid map point");
                    mapEntries.add(new MapEntry(serial, sender, name, kind, x, z, remaining, replies, b.readBoolean()));
                }
            }
        }
        int count = count(b, LIMIT - entries.size() - mapEntries.size());
        for (int i = 0; i < count; i++)
            statuses.add(new StatusEntry(b.readVarLong(), b.readUUID(), b.readUtf(64), b.readEnum(SignalStatus.class),
                    b.readVarInt(), b.readVarInt()));
        return new TeamSignalsPayload(dim, team, entries, version, mapEntries, statuses, revision);
    }

    public static boolean validPoint(double x, double z) {
        return Math.abs(x) <= 29_999_984 && Math.abs(z) <= 29_999_984;
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
