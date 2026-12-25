package com.myriad.network.payload;

import com.myriad.Myriad;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Server-to-client signal to display either the onboarding choice prompt or the illustrated tutorial directly. */
public record TutorialPromptPayload(int mode, boolean isNewPlayer) implements CustomPacketPayload {
    public static final int MODE_PROMPT = 0;
    public static final int MODE_DIRECT = 1;

    public static final Type<TutorialPromptPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "tutorial_prompt"));
    public static final StreamCodec<FriendlyByteBuf, TutorialPromptPayload> CODEC = StreamCodec.ofMember(
            (payload, buf) -> {
                buf.writeVarInt(payload.mode);
                buf.writeBoolean(payload.isNewPlayer);
            },
            buf -> new TutorialPromptPayload(buf.readVarInt(), buf.readBoolean()));

    @Override
    public Type<TutorialPromptPayload> type() {
        return TYPE;
    }
}
