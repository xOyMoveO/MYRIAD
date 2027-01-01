package com.myriad.network.payload;

import com.myriad.game.realm.SkyEncounter.Phase;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Public objective and the recipient's own interaction. No seats, carrier coordinates or future draw. */
public record SkyBattlePayload(UUID session, long tick, Phase phase, int west, int east, int north,
        int health, Action action, int progress, int attack, int impact, int site, int remaining, int power)
        implements CustomPacketPayload {
    public enum Action { NONE, WEST, EAST, NORTH, WARDEN, CLAIM, CANCEL, SPRING, FORGE, MID, COUNTER, RISE, GLIDE, FOLD }
    public static final Type<SkyBattlePayload> TYPE = new Type<>(Identifier.parse("myriad:sky_battle_v1"));
    public static final StreamCodec<FriendlyByteBuf,SkyBattlePayload> CODEC = StreamCodec.ofMember((s,b)->{
        b.writeUUID(s.session);
        b.writeVarLong(s.tick);
        b.writeEnum(s.phase);
        b.writeByte(s.west).writeByte(s.east).writeByte(s.north).writeByte(s.health);
        b.writeEnum(s.action);
        b.writeByte(s.progress).writeByte(s.attack).writeByte(s.impact).writeByte(s.site);
        b.writeVarInt(s.remaining);
        b.writeByte(s.power);
    }, b -> new SkyBattlePayload(b.readUUID(),b.readVarLong(),b.readEnum(Phase.class),
            b.readByte(),b.readByte(),b.readByte(),b.readByte(),b.readEnum(Action.class),
            b.readByte(),b.readByte(),b.readByte(),b.readByte(),b.readVarInt(),b.readByte()));
    @Override public Type<SkyBattlePayload> type() { return TYPE; }

    /** Echo the offered tick, never a client-selected time or world position. */
    public record SkyAction(UUID session, long tick, Action action) implements CustomPacketPayload {
        public static final Type<SkyAction> TYPE = new Type<>(Identifier.parse("myriad:sky_action_v1"));
        public static final StreamCodec<FriendlyByteBuf,SkyAction> CODEC = StreamCodec.ofMember((r,b)->{
            b.writeUUID(r.session);
            b.writeVarLong(r.tick);
            b.writeEnum(r.action);
        }, b -> new SkyAction(b.readUUID(),b.readVarLong(),b.readEnum(Action.class)));
        @Override public Type<SkyAction> type() { return TYPE; }
    }
}
