package com.myriad.network.payload;

import com.myriad.Myriad;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Client-to-server intent when a player skips or completes the MYRIAD onboarding tutorial. */
public record TutorialActionPayload(int action) implements CustomPacketPayload {
    public static final int ACTION_SKIP = 0;
    public static final int ACTION_COMPLETE = 1;

    public static final Type<TutorialActionPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "tutorial_action"));
    public static final StreamCodec<FriendlyByteBuf, TutorialActionPayload> CODEC = StreamCodec.ofMember(
            (payload, buf) -> buf.writeVarInt(payload.action),
            buf -> new TutorialActionPayload(buf.readVarInt()));

    @Override
    public Type<TutorialActionPayload> type() {
        return TYPE;
    }
}
