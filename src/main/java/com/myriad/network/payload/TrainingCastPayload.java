package com.myriad.network.payload;

import com.myriad.Myriad;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Owner-only receipt for a learned active skill committed on the training ground. */
public record TrainingCastPayload(String skillId) implements CustomPacketPayload {
    public static final Type<TrainingCastPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "training_cast"));
    public static final StreamCodec<FriendlyByteBuf, TrainingCastPayload> CODEC = StreamCodec.ofMember(
            (p, b) -> b.writeUtf(p.skillId, 96), b -> new TrainingCastPayload(b.readUtf(96)));

    @Override public Type<TrainingCastPayload> type() { return TYPE; }
}
