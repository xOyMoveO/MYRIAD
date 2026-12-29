package com.myriad.network.payload;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** The server alone chooses the public character ID. An empty role restores vanilla lookup. */
public record HeroSkinPayload(UUID player, int entity, String role) implements CustomPacketPayload {
    public static final Type<HeroSkinPayload> TYPE = new Type<>(Identifier.parse("myriad:hero_skin"));
    public static final StreamCodec<FriendlyByteBuf, HeroSkinPayload> CODEC = StreamCodec.ofMember(
            (p, b) -> { b.writeUUID(p.player); b.writeVarInt(p.entity); b.writeUtf(p.role, 32); },
            b -> new HeroSkinPayload(b.readUUID(), b.readVarInt(), b.readUtf(32)));
    @Override public Type<HeroSkinPayload> type() { return TYPE; }

    public record Choice(boolean hero) implements CustomPacketPayload {
        public static final Type<Choice> TYPE = new Type<>(Identifier.parse("myriad:skin_choice"));
        public static final StreamCodec<FriendlyByteBuf, Choice> CODEC = StreamCodec.ofMember(
                (p, b) -> b.writeBoolean(p.hero), b -> new Choice(b.readBoolean()));
        @Override public Type<Choice> type() { return TYPE; }
    }
}
