package com.myriad.network.payload;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Presentation for one archer. Work, required work, aim and every release come from the server. */
public record LuoxiaBowPosePayload(UUID owner, int token, int skill, Phase phase, float work,
        float minimum, float maximum, float yaw, float pitch, long tick, int flags) implements CustomPacketPayload {
    public static final int FLAG_SWEET_SPOT = 1;
    public static final int FLAG_INSTANT = 1 << 1;

    public LuoxiaBowPosePayload(UUID owner, int token, int skill, Phase phase, float work,
            float minimum, float maximum, float yaw, float pitch, long tick) {
        this(owner, token, skill, phase, work, minimum, maximum, yaw, pitch, tick, 0);
    }

    public boolean sweetSpot() { return (flags & FLAG_SWEET_SPOT) != 0; }
    public boolean instant() { return (flags & FLAG_INSTANT) != 0; }

    public enum Phase { DRAW, WINDUP, LOCK, RELOAD, RELEASE, CANCEL, EARLY, STEP, CHAIN, RESET }
    public static final Type<LuoxiaBowPosePayload> TYPE = new Type<>(Identifier.parse("myriad:luoxia_bow_pose_v2"));
    public static final StreamCodec<FriendlyByteBuf,LuoxiaBowPosePayload> CODEC = StreamCodec.of((b,p) -> {
        b.writeUUID(p.owner); b.writeVarInt(p.token); b.writeByte(p.skill); b.writeEnum(p.phase);
        b.writeFloat(p.work); b.writeFloat(p.minimum); b.writeFloat(p.maximum);
        b.writeFloat(p.yaw); b.writeFloat(p.pitch); b.writeLong(p.tick); b.writeVarInt(p.flags);
    }, b -> new LuoxiaBowPosePayload(b.readUUID(), b.readVarInt(), b.readByte(), b.readEnum(Phase.class),
            b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readLong(), b.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
