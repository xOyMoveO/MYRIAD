package com.myriad.network.payload;

import com.myriad.Myriad;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Client-to-server input gestures for Rivet W rotation/reclaim and Q charge. */
public record RivetInputPayload(Action action, float yawOffsetDeg) implements CustomPacketPayload {
    public enum Action {
        DEPLOY_W,
        RECLAIM_W,
        Q_CHARGE_START,
        Q_CHARGE_RELEASE,
        BASIC_FOLLOWUP
    }

    public static final Type<RivetInputPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("myriad", "rivet_input"));

    public static final StreamCodec<FriendlyByteBuf, RivetInputPayload> CODEC =
            new StreamCodec<>() {
                @Override
                public RivetInputPayload decode(FriendlyByteBuf buf) {
                    int ordinal = buf.readVarInt();
                    Action[] values = Action.values();
                    Action act = ordinal >= 0 && ordinal < values.length ? values[ordinal] : Action.DEPLOY_W;
                    float yaw = buf.readFloat();
                    if (!Float.isFinite(yaw)) yaw = 0f;
                    return new RivetInputPayload(act, yaw);
                }

                @Override
                public void encode(FriendlyByteBuf buf, RivetInputPayload payload) {
                    buf.writeVarInt(payload.action().ordinal());
                    buf.writeFloat(Float.isFinite(payload.yawOffsetDeg()) ? payload.yawOffsetDeg() : 0f);
                }
            };

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
