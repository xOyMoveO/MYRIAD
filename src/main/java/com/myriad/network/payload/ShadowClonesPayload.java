package com.myriad.network.payload;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/**
 * Server-to-client snapshot of visible Yingxiao shadow clones for translucent player-entity rendering.
 * Non-owner views only include clones passing VisionSystem.canSeePosition so concealed clones never leak.
 */
public record ShadowClonesPayload(int ownerId, UUID ownerUuid, long seq, List<CloneEntry> clones)
        implements CustomPacketPayload {
    public static final int MAX_CLONES = 2;
    public static final int KIND_REGULAR = 0;
    public static final int KIND_ULTIMATE = 1;
    public static final int KIND_REMNANT = 2;
    public static final int MAX_LIFETIME_TICKS = 120;
    private static final double MAX_COORD = 3.0E7;

    public record CloneEntry(int id, double x, double y, double z, float yawDeg, int kind, int remainingTicks) {
        public Vec3 pos() {
            return new Vec3(x, y, z);
        }
    }

    public ShadowClonesPayload {
        clones = clones == null ? List.of() : List.copyOf(clones);
    }

    public static final Type<ShadowClonesPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("myriad", "shadow_clones"));

    public static final StreamCodec<FriendlyByteBuf, ShadowClonesPayload> CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.ownerId);
                buf.writeUUID(payload.ownerUuid);
                buf.writeVarLong(payload.seq);
                buf.writeVarInt(payload.clones.size());
                for (CloneEntry entry : payload.clones) {
                    buf.writeVarInt(entry.id);
                    buf.writeDouble(entry.x);
                    buf.writeDouble(entry.y);
                    buf.writeDouble(entry.z);
                    buf.writeFloat(entry.yawDeg);
                    buf.writeVarInt(entry.kind);
                    buf.writeVarInt(entry.remainingTicks);
                }
            },
            buf -> {
                int ownerId = buf.readVarInt();
                UUID ownerUuid = buf.readUUID();
                long seq = buf.readVarLong();
                int count = buf.readVarInt();
                if (count < 0 || count > MAX_CLONES) {
                    throw new DecoderException("Invalid shadow clone count: " + count);
                }
                List<CloneEntry> entries = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    entries.add(new CloneEntry(
                            buf.readVarInt(),
                            buf.readDouble(),
                            buf.readDouble(),
                            buf.readDouble(),
                            buf.readFloat(),
                            buf.readVarInt(),
                            buf.readVarInt()));
                }
                return new ShadowClonesPayload(ownerId, ownerUuid, seq, entries);
            });

    public boolean valid() {
        if (ownerId < 0 || ownerUuid == null || seq < 0 || clones.size() > MAX_CLONES) return false;
        for (CloneEntry entry : clones) {
            if (entry == null || entry.id() <= 0) return false;
            if (entry.kind() < KIND_REGULAR || entry.kind() > KIND_REMNANT) return false;
            if (entry.remainingTicks() < 0 || entry.remainingTicks() > MAX_LIFETIME_TICKS) return false;
            if (!Double.isFinite(entry.x()) || !Double.isFinite(entry.y()) || !Double.isFinite(entry.z())
                    || !Float.isFinite(entry.yawDeg())
                    || Math.abs(entry.x()) > MAX_COORD || Math.abs(entry.y()) > MAX_COORD
                    || Math.abs(entry.z()) > MAX_COORD) return false;
        }
        return true;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
