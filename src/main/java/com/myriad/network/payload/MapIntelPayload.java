package com.myriad.network.payload;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** A scoped, ordered view. Only the fog rows are differential. All other lists replace their predecessor. */
public record MapIntelPayload(long version, long session, String dimension, int faction, int eye,
        long tick, long previous, int changedRows, List<Integer> rows,
        List<Contact> enemies, List<Building> buildings, List<Camp> camps) implements CustomPacketPayload {
    public static final int SIZE = 32, ALL = -1, INTERVAL = 5, STALE = 12, MEMORY = 40;
    public static final Type<MapIntelPayload> TYPE = new Type<>(Identifier.parse("myriad:map_intel"));
    public static final StreamCodec<FriendlyByteBuf, MapIntelPayload> CODEC =
            StreamCodec.ofMember(MapIntelPayload::write, MapIntelPayload::read);

    /** No health, heading, elevation, motion or hidden-hero placeholders. */
    public record Contact(UUID id, String role, double x, double z) {
        public Contact {
            if (role.isBlank() || !TeamSignalsPayload.validPoint(x, z)) throw new IllegalArgumentException("Invalid contact");
        }
    }

    /** Omitted for unknown buildings. Zero denotes a publicly destroyed tower. */
    public record Building(float x, float z, int percent, boolean attacked, boolean vulnerable) {
        public Building {
            if (!TeamSignalsPayload.validPoint(x, z) || percent < 0 || percent > 100
                    || percent == 0 && (attacked || vulnerable)) throw new IllegalArgumentException("Invalid building state");
        }
    }

    /** Fixed camp coordinates only. No deadline is sent without public or observed evidence. */
    public record Camp(float x, float z, long spawnAt) {
        public Camp {
            if (!TeamSignalsPayload.validPoint(x, z) || spawnAt < 0) throw new IllegalArgumentException("Invalid camp");
        }
        public boolean alive() { return spawnAt == 0; }
    }

    public MapIntelPayload {
        rows = List.copyOf(rows);
        enemies = List.copyOf(enemies);
        buildings = List.copyOf(buildings);
        camps = List.copyOf(camps);
        if (version <= 0 || session <= 0 || faction < 1 || faction > 2 || tick < 0 || previous >= tick
                || previous < -1 || previous == -1 && changedRows != ALL || Integer.bitCount(changedRows) != rows.size()
                || enemies.size() > 5 || buildings.size() > 128 || camps.size() > 512)
            throw new IllegalArgumentException("Invalid tactical view");
    }

    private void write(FriendlyByteBuf b) {
        b.writeVarLong(version);
        b.writeVarLong(session);
        b.writeUtf(dimension, 256);
        b.writeByte(faction);
        b.writeVarInt(eye);
        b.writeVarLong(tick);
        b.writeVarLong(previous + 1);
        b.writeInt(changedRows);
        for (int row : rows) b.writeInt(row);
        b.writeVarInt(enemies.size());
        for (var enemy : enemies) {
            b.writeUUID(enemy.id);
            b.writeUtf(enemy.role, 64);
            b.writeDouble(enemy.x);
            b.writeDouble(enemy.z);
        }
        b.writeVarInt(buildings.size());
        for (var site : buildings) {
            b.writeFloat(site.x);
            b.writeFloat(site.z);
            b.writeByte(site.percent);
            b.writeBoolean(site.attacked);
            b.writeBoolean(site.vulnerable);
        }
        b.writeVarInt(camps.size());
        for (var site : camps) {
            b.writeFloat(site.x);
            b.writeFloat(site.z);
            b.writeVarLong(site.spawnAt);
        }
    }

    private static int count(FriendlyByteBuf b, int limit) {
        int n = b.readVarInt();
        if (n < 0 || n > limit) throw new IllegalArgumentException("Invalid map list size");
        return n;
    }

    private static MapIntelPayload read(FriendlyByteBuf b) {
        long version = b.readVarLong(), session = b.readVarLong();
        String dimension = b.readUtf(256);
        int faction = b.readUnsignedByte(), eye = b.readVarInt();
        long tick = b.readVarLong(), previous = b.readVarLong() - 1;
        int changed = b.readInt();
        var rows = new ArrayList<Integer>();
        for (int n = Integer.bitCount(changed); n > 0; n--) rows.add(b.readInt());
        var enemies = new ArrayList<Contact>();
        for (int n = count(b, 5); n > 0; n--)
            enemies.add(new Contact(b.readUUID(), b.readUtf(64), b.readDouble(), b.readDouble()));
        var buildings = new ArrayList<Building>();
        for (int n = count(b, 128); n > 0; n--)
            buildings.add(new Building(b.readFloat(), b.readFloat(), b.readUnsignedByte(), b.readBoolean(), b.readBoolean()));
        var camps = new ArrayList<Camp>();
        for (int n = count(b, 512); n > 0; n--)
            camps.add(new Camp(b.readFloat(), b.readFloat(), b.readVarLong()));
        return new MapIntelPayload(version, session, dimension, faction, eye, tick, previous, changed, rows, enemies, buildings, camps);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
