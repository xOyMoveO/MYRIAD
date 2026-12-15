package com.myriad.network.payload;

import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/**
 * Server-to-client Wind Eye snapshot. Owner views carry exact remaining ticks and reserved Q/lock state;
 * non-owner views only include eyes visible through VisionSystem.canSeePosition with coarse remaining ticks.
 */
public record SulanEyesPayload(int ownerId, long seq, boolean ownerView, List<EyeEntry> eyes,
                               int lastRemovalReason, int lastRemovedId, int qWindowTicks, int qStage,
                               int lockedFirstEyeId) implements CustomPacketPayload {
    public static final int MAX_EYES = 3;
    public static final int MAX_LIFETIME_TICKS = 160;
    public static final int COARSE_NEAR_TICKS = 40;
    public static final int COARSE_FAR_TICKS = 160;
    public static final int REMOVAL_REASON_MAX = 4;
    public static final int Q_WINDOW_MAX = 240;
    public static final int Q_STAGE_MAX = 3;
    private static final double MAX_COORD = 3.0E7;

    public record EyeEntry(int id, double x, double y, double z, int remainingTicks) {
        public Vec3 pos() {
            return new Vec3(x, y, z);
        }
    }

    public SulanEyesPayload {
        eyes = eyes == null ? List.of() : List.copyOf(eyes);
    }

    public static final Type<SulanEyesPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("myriad", "sulan_eyes"));

    public static final StreamCodec<FriendlyByteBuf, SulanEyesPayload> CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.ownerId);
                buf.writeVarLong(payload.seq);
                buf.writeBoolean(payload.ownerView);
                buf.writeVarInt(payload.eyes.size());
                for (EyeEntry entry : payload.eyes) {
                    buf.writeVarInt(entry.id);
                    buf.writeDouble(entry.x);
                    buf.writeDouble(entry.y);
                    buf.writeDouble(entry.z);
                    buf.writeVarInt(entry.remainingTicks);
                }
                buf.writeVarInt(payload.lastRemovalReason);
                buf.writeVarInt(payload.lastRemovedId);
                buf.writeVarInt(payload.qWindowTicks);
                buf.writeVarInt(payload.qStage);
                buf.writeVarInt(payload.lockedFirstEyeId);
            },
            buf -> {
                int ownerId = buf.readVarInt();
                long seq = buf.readVarLong();
                boolean ownerView = buf.readBoolean();
                int count = buf.readVarInt();
                if (count < 0 || count > MAX_EYES) {
                    throw new DecoderException("Invalid Sulan eye count: " + count);
                }
                List<EyeEntry> eyes = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    eyes.add(new EyeEntry(buf.readVarInt(), buf.readDouble(), buf.readDouble(),
                            buf.readDouble(), buf.readVarInt()));
                }
                return new SulanEyesPayload(ownerId, seq, ownerView, eyes,
                        buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
            });

    public boolean valid() {
        if (ownerId < 0 || seq < 0 || eyes.size() > MAX_EYES) return false;
        if (lastRemovalReason < 0 || lastRemovalReason > REMOVAL_REASON_MAX || lastRemovedId < 0) return false;
        if (qWindowTicks < 0 || qWindowTicks > Q_WINDOW_MAX || qStage < 0 || qStage > Q_STAGE_MAX
                || lockedFirstEyeId < 0) return false;
        if (!ownerView && (qWindowTicks != 0 || qStage != 0 || lockedFirstEyeId != 0)) return false;
        for (EyeEntry entry : eyes) {
            if (entry == null || entry.id() <= 0
                    || entry.remainingTicks() < 0 || entry.remainingTicks() > MAX_LIFETIME_TICKS) return false;
            if (!Double.isFinite(entry.x()) || !Double.isFinite(entry.y()) || !Double.isFinite(entry.z())
                    || Math.abs(entry.x()) > MAX_COORD || Math.abs(entry.y()) > MAX_COORD
                    || Math.abs(entry.z()) > MAX_COORD) return false;
            if (!ownerView && entry.remainingTicks() != COARSE_NEAR_TICKS
                    && entry.remainingTicks() != COARSE_FAR_TICKS) return false;
        }
        return true;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
