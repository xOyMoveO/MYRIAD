package com.myriad.network.payload;

import com.myriad.Myriad;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 战术腰带快捷键与轮盘触发补给（客户端 -> 服务端），无需切换主手武器槽位。 */
public record UseSupplyPayload(int slot) implements CustomPacketPayload {
    public static final int SLOT_POTION = 0;
    public static final int SLOT_VISION = 1;
    public static final int SLOT_TRAP = 2;
    public static final int ITEM_BLOOD_PILL = 10;
    public static final int ITEM_MANA_PILL = 11;
    public static final int ITEM_SCOUT_TOTEM = 12;
    public static final int ITEM_TRUE_SIGHT_CHARM = 13;
    public static final int ITEM_SPIRIT_SNARE = 14;

    public static final Type<UseSupplyPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "use_supply"));

    public static final StreamCodec<FriendlyByteBuf, UseSupplyPayload> CODEC = StreamCodec.ofMember(
            (payload, buf) -> buf.writeVarInt(payload.slot()),
            buf -> new UseSupplyPayload(buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
