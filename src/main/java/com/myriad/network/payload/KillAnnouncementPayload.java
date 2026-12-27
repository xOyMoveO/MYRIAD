package com.myriad.network.payload;

import java.util.UUID;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 英雄击杀顶栏播报。multiKill 为十秒窗口内的连续击杀数，最大显示五杀。 */
public record KillAnnouncementPayload(UUID killerId, String killerName, UUID victimId,
                                      String victimName, int multiKill, int flags) implements CustomPacketPayload {
    public static final int FIRST = 1, SHUTDOWN = 2, WIPE = 4;

    public KillAnnouncementPayload(UUID killerId, String killerName, UUID victimId, String victimName, int multiKill) {
        this(killerId, killerName, victimId, victimName, multiKill, 0);
    }

    public boolean firstBlood() { return (flags & FIRST) != 0; }

    public static int flags(boolean first, int streak, boolean wipe) {
        return (first ? FIRST : 0) | (streak >= 2 ? SHUTDOWN : 0) | (wipe ? WIPE : 0);
    }
    public static final Type<KillAnnouncementPayload> TYPE =
            new Type<>(Identifier.parse("myriad:kill_announcement"));
    public static final StreamCodec<FriendlyByteBuf, KillAnnouncementPayload> CODEC = StreamCodec.ofMember(
            KillAnnouncementPayload::write,
            buffer -> new KillAnnouncementPayload(buffer.readUUID(), buffer.readUtf(64),
                    buffer.readUUID(), buffer.readUtf(64), buffer.readVarInt(), buffer.readUnsignedByte()));

    private static void write(KillAnnouncementPayload payload, FriendlyByteBuf buffer) {
        buffer.writeUUID(payload.killerId());
        buffer.writeUtf(payload.killerName(), 64);
        buffer.writeUUID(payload.victimId());
        buffer.writeUtf(payload.victimName(), 64);
        buffer.writeVarInt(payload.multiKill());
        buffer.writeByte(payload.flags());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
