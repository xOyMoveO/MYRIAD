package com.myriad.network.payload;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** A credited hero death, ordered within this match. Never includes a position or a damage source. */
public record KillAnnouncementPayload(UUID round, long sequence, boolean firstBlood,
        UUID killerId, String killerName, int killerFaction, UUID victimId, String victimName, int multiKill)
        implements CustomPacketPayload {
    public KillAnnouncementPayload {
        if (sequence < 1 || firstBlood != (sequence == 1) || killerId.equals(victimId)
                || killerFaction < 1 || killerFaction > 2 || multiKill < 1 || multiKill > Math.min(5, sequence)) {
            throw new IllegalArgumentException("Invalid hero kill announcement");
        }
    }

    public static final Type<KillAnnouncementPayload> TYPE =
            new Type<>(Identifier.parse("myriad:kill_announcement"));
    public static final StreamCodec<FriendlyByteBuf, KillAnnouncementPayload> CODEC = StreamCodec.ofMember(
            KillAnnouncementPayload::write, b -> new KillAnnouncementPayload(
                    b.readUUID(), b.readVarLong(), b.readBoolean(), b.readUUID(), b.readUtf(64),
                    b.readVarInt(), b.readUUID(), b.readUtf(64), b.readVarInt()));

    private static void write(KillAnnouncementPayload p, FriendlyByteBuf b) {
        b.writeUUID(p.round());
        b.writeVarLong(p.sequence());
        b.writeBoolean(p.firstBlood());
        b.writeUUID(p.killerId());
        b.writeUtf(p.killerName(), 64);
        b.writeVarInt(p.killerFaction());
        b.writeUUID(p.victimId());
        b.writeUtf(p.victimName(), 64);
        b.writeVarInt(p.multiKill());
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
