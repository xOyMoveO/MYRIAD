package com.myriad.network.payload;

import com.myriad.Myriad;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 服务端 -> 客户端的击中溅血特效包。
 * 单包携带命中表面坐标、受击冲击方向、伤害强度等级与标志位，避免大批量粒子发包。
 */
public record HitBloodPayload(
        double x,
        double y,
        double z,
        float dirX,
        float dirY,
        float dirZ,
        float intensity,
        int flags) implements CustomPacketPayload {

    public static final int FLAG_CRIT = 1;
    public static final int FLAG_FATAL = 2;
    public static final int FLAG_PERIODIC = 4;

    public static final Type<HitBloodPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "hit_blood"));

    public static final StreamCodec<FriendlyByteBuf, HitBloodPayload> CODEC =
            StreamCodec.ofMember(HitBloodPayload::write, HitBloodPayload::decode);

    private static void write(HitBloodPayload p, FriendlyByteBuf buf) {
        buf.writeDouble(p.x);
        buf.writeDouble(p.y);
        buf.writeDouble(p.z);
        buf.writeFloat(p.dirX);
        buf.writeFloat(p.dirY);
        buf.writeFloat(p.dirZ);
        buf.writeFloat(p.intensity);
        buf.writeVarInt(p.flags);
    }

    private static HitBloodPayload decode(FriendlyByteBuf buf) {
        return new HitBloodPayload(
                buf.readDouble(),
                buf.readDouble(),
                buf.readDouble(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readVarInt());
    }

    public boolean isCrit() {
        return (flags & FLAG_CRIT) != 0;
    }

    public boolean isFatal() {
        return (flags & FLAG_FATAL) != 0;
    }

    public boolean isPeriodic() {
        return (flags & FLAG_PERIODIC) != 0;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
