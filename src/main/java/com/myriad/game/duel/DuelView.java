package com.myriad.game.duel;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** A point-in-time, recipient-specific projection. Never put an opponent's draft in this record. */
public record DuelView(String phase, long revision, int ticks, int round, int bout, int elapsed,
        double radius, boolean replay, boolean ai, int difficulty, int damage, int durability,
        boolean spectating, boolean open, boolean canSurrender, String build, Side self, Side rival,
        String status, String other, boolean consent, String camera) implements CustomPacketPayload {
    public static final Type<DuelView> TYPE = new Type<>(Identifier.parse("myriad:duel_view"));
    public static final StreamCodec<FriendlyByteBuf, DuelView> CODEC =
            StreamCodec.ofMember(DuelView::write, DuelView::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public record Side(String name, String hero, int score, boolean blue, boolean ready, boolean visible,
            float hp, float maxHp, float shield, float resource, float maxResource, UUID id) {
        public static final Side EMPTY = new Side("", "", 0, false, false, false, 0, 0, 0, 0, 0, new UUID(0,0));
        private Side(FriendlyByteBuf b) {
            this(b.readUtf(128), b.readUtf(32), b.readVarInt(), b.readBoolean(), b.readBoolean(),
                    b.readBoolean(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readUUID());
        }
        private void write(FriendlyByteBuf b) {
            b.writeUtf(name,128); b.writeUtf(hero,32); b.writeVarInt(score); b.writeBoolean(blue);
            b.writeBoolean(ready); b.writeBoolean(visible); b.writeFloat(hp); b.writeFloat(maxHp);
            b.writeFloat(shield); b.writeFloat(resource); b.writeFloat(maxResource); b.writeUUID(id);
        }
    }

    private DuelView(FriendlyByteBuf b) {
        this(b.readUtf(16), b.readLong(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                b.readDouble(), b.readBoolean(), b.readBoolean(), b.readVarInt(), b.readVarInt(), b.readVarInt(),
                b.readBoolean(), b.readBoolean(), b.readBoolean(), b.readUtf(256), new Side(b), new Side(b),
                b.readUtf(32), b.readUtf(128), b.readBoolean(), b.readUtf(16));
    }
    private void write(FriendlyByteBuf b) {
        b.writeUtf(phase,16); b.writeLong(revision); b.writeVarInt(ticks); b.writeVarInt(round);
        b.writeVarInt(bout); b.writeVarInt(elapsed); b.writeDouble(radius); b.writeBoolean(replay);
        b.writeBoolean(ai); b.writeVarInt(difficulty); b.writeVarInt(damage); b.writeVarInt(durability);
        b.writeBoolean(spectating); b.writeBoolean(open); b.writeBoolean(canSurrender); b.writeUtf(build,256);
        self.write(b); rival.write(b); b.writeUtf(status,32); b.writeUtf(other,128);
        b.writeBoolean(consent); b.writeUtf(camera,16);
    }
}
