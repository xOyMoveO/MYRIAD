package com.myriad.network.payload;

import com.myriad.network.NetworkSetup.PlayerDataPayload;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** 服务端确认的死亡观战状态；相机实体仍由原版 setCamera 数据包权威同步。 */
public record SpectatorTargetPayload(boolean active, String targetName, PlayerDataPayload hud,
        ControlStatusPayload control, TwinViewPayload twin, QinuoViewPayload qinuo) implements CustomPacketPayload {
    public SpectatorTargetPayload(boolean active, String targetName) {
        this(active, targetName, null, ControlStatusPayload.empty(), null, null);
    }

    public static final Type<SpectatorTargetPayload> TYPE =
            new Type<>(Identifier.parse("myriad:spectator_target"));
    public static final StreamCodec<FriendlyByteBuf, SpectatorTargetPayload> CODEC = StreamCodec.ofMember(
            SpectatorTargetPayload::write,
            buffer -> {
                boolean active = buffer.readBoolean();
                String name = buffer.readUtf(64);
                if (!buffer.readBoolean()) return new SpectatorTargetPayload(active, name);
                return new SpectatorTargetPayload(active, name, PlayerDataPayload.STREAM_CODEC.decode(buffer),
                        ControlStatusPayload.CODEC.decode(buffer),
                        buffer.readBoolean() ? TwinViewPayload.CODEC.decode(buffer) : null,
                        buffer.readBoolean() ? QinuoViewPayload.CODEC.decode(buffer) : null);
            });

    private static void write(SpectatorTargetPayload payload, FriendlyByteBuf buffer) {
        buffer.writeBoolean(payload.active());
        buffer.writeUtf(payload.targetName() == null ? "" : payload.targetName(), 64);
        buffer.writeBoolean(payload.hud != null);
        if (payload.hud == null) return;
        PlayerDataPayload.STREAM_CODEC.encode(buffer, payload.hud);
        ControlStatusPayload.CODEC.encode(buffer, payload.control);
        buffer.writeBoolean(payload.twin != null);
        if (payload.twin != null) TwinViewPayload.CODEC.encode(buffer, payload.twin);
        buffer.writeBoolean(payload.qinuo != null);
        if (payload.qinuo != null) QinuoViewPayload.CODEC.encode(buffer, payload.qinuo);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
