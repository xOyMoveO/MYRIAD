package com.myriad.network.payload;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** An owner-only sample taken after the server has moved and checked the hero's body. */
public record LeapStepPayload(int token, Vec3 position, boolean finished, Vec3 velocity) implements CustomPacketPayload {
    public static final Type<LeapStepPayload> TYPE = new Type<>(Identifier.parse("myriad:leap_step"));
    public static final StreamCodec<FriendlyByteBuf, LeapStepPayload> CODEC = StreamCodec.ofMember(
            LeapStepPayload::write, buf -> {
                int token = buf.readVarInt();
                var point = Vec3.STREAM_CODEC.decode(buf);
                boolean finished = buf.readBoolean();
                return new LeapStepPayload(token, point, finished, finished ? Vec3.STREAM_CODEC.decode(buf) : Vec3.ZERO);
            });

    private void write(FriendlyByteBuf buf) {
        buf.writeVarInt(token);
        Vec3.STREAM_CODEC.encode(buf, position);
        buf.writeBoolean(finished);
        if (finished) Vec3.STREAM_CODEC.encode(buf, velocity);
    }

    @Override public Type<LeapStepPayload> type() { return TYPE; }

    /** Acknowledges the stop without supplying a position or changing the server's landing. */
    public record Settled(int token, boolean reached) implements CustomPacketPayload {
        public static final Type<Settled> TYPE = new Type<>(Identifier.parse("myriad:leap_settled"));
        public static final StreamCodec<FriendlyByteBuf, Settled> CODEC = StreamCodec.of(
                (buf, ack) -> { buf.writeVarInt(ack.token); buf.writeBoolean(ack.reached); },
                buf -> new Settled(buf.readVarInt(), buf.readBoolean()));

        @Override public Type<Settled> type() { return TYPE; }
    }
}
