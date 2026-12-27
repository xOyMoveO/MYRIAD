package com.myriad.network.payload;

import com.myriad.network.PayloadBuffers;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** A complete health and public control sample for one observer. */
public record EnemyHealthPayload(Identifier dimension, long sequence, List<Entry> entries) implements CustomPacketPayload {
    public static final double DISPLAY_DISTANCE = 20.0;
    public static boolean inRange(double distanceSquared) { return distanceSquared <= DISPLAY_DISTANCE * DISPLAY_DISTANCE; }

    public record Controls(int stun, int silence, int root) {
        public static final Controls NONE = new Controls(0, 0, 0);
        public boolean active() { return stun > 0 || silence > 0 || root > 0; }
    }

    public enum Kind {
        HERO(12,40), BOSS(20,40), DUMMY(12,40), MONSTER(12,24), MINION(12,24), TOWER(16,40), CRYSTAL(18,40);
        public final int full, limit;
        Kind(int full, int limit) { this.full = full; this.limit = limit; }
        public boolean building() { return this == TOWER || this == CRYSTAL; }
        public boolean visible(double squared) { return squared <= limit * limit; }
    }

    public enum Resource { NONE, MANA, HEAT, OVERHEAT }
    public static final int IMMUNE = 1, UNTARGETABLE = 2, LAST_HIT = 4, PROTECTED = 8, LOCKED_RED = 16;

    // The upper three bits carry visible blade inlays, never exact Valor or private timers.
    public static int inlayFlags(int segments) { return Math.clamp(segments, 0, 4) << 5; }

    public record Entry(int entityId, UUID playerId, float health, float maximum, boolean ally, float shield,
                        Controls controls, Kind kind, int level, Resource resource, int percent, int flags) {
        public Entry(int id, UUID uuid, float hp, float max, boolean ally, float shield, Controls controls) {
            this(id, uuid, hp, max, ally, shield, controls, Kind.HERO, 0, Resource.NONE, 0, 0);
        }
        public int inlays() { return (flags >>> 5) & 7; }
        public boolean has(int flag) { return (flags & flag) != 0; }
        public float capacity() { return Math.max(1, Math.max(maximum, health + shield)); }

        private static Entry read(FriendlyByteBuf buf) {
            int id = buf.readVarInt();
            UUID player = buf.readUUID();
            float health = buf.readFloat(), maximum = buf.readFloat();
            boolean ally = buf.readBoolean();
            float shield = buf.readFloat();
            Controls controls = buf.readBoolean() ? new Controls(ControlStatusPayload.readTicks(buf),
                    ControlStatusPayload.readTicks(buf), ControlStatusPayload.readTicks(buf)) : Controls.NONE;
            return new Entry(id, player, health, maximum, ally, shield, controls,
                    buf.readEnum(Kind.class), buf.readUnsignedByte(), buf.readEnum(Resource.class),
                    buf.readUnsignedByte(), buf.readUnsignedByte());
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(entityId);
            buf.writeUUID(playerId);
            buf.writeFloat(health);
            buf.writeFloat(maximum);
            buf.writeBoolean(ally);
            buf.writeFloat(shield);
            buf.writeBoolean(controls.active());
            if (controls.active()) {
                buf.writeVarInt(controls.stun);
                buf.writeVarInt(controls.silence);
                buf.writeVarInt(controls.root);
            }
            buf.writeEnum(kind);
            buf.writeByte(level);
            buf.writeEnum(resource);
            buf.writeByte(percent);
            buf.writeByte(flags);
        }
    }

    public static int shieldPixels(float shield, float maximum, int width) {
        return shield > 0 && width > 0 ? Math.clamp(Math.round(width * Math.min(1, shield / Math.max(1, maximum))), 1, width) : 0;
    }

    public static final Type<EnemyHealthPayload> TYPE = new Type<>(Identifier.parse("myriad:enemy_health"));
    public static final StreamCodec<FriendlyByteBuf, EnemyHealthPayload> CODEC = StreamCodec.of((buf, sample) -> {
        buf.writeIdentifier(sample.dimension);
        buf.writeVarLong(sample.sequence);
        PayloadBuffers.writeCollection(buf, sample.entries, (out, entry) -> entry.write(out));
    }, buf -> new EnemyHealthPayload(buf.readIdentifier(), buf.readVarLong(), PayloadBuffers.readList(buf, Entry::read)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
