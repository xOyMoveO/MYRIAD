package com.myriad.network.payload;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Server transitions only. The counter is a visual sample, never permission to act. */
public record MatchScenePayload(Stage stage, long serverTick, int remainingTicks, String arena,
        BlockPos fountain, BlockPos tower, BlockPos crystal, BlockPos opposite) implements CustomPacketPayload {
    public enum Stage { CLEAR, OPENING, PREPARATION, LIVE, VICTORY, DEFEAT, DRAW }
    public static final int SCENE_TICKS = 100;
    /** Regular queue only. The separate duel series owns its round clock. */
    public static int shopTicks(int lockedSeats) {
        return lockedSeats == 6 ? 200 : 100;
    }

    public static final Type<MatchScenePayload> TYPE = new Type<>(Identifier.parse("myriad:match_scene"));
    public static final StreamCodec<FriendlyByteBuf, MatchScenePayload> STREAM_CODEC =
            StreamCodec.ofMember(MatchScenePayload::write, MatchScenePayload::read);

    public static MatchScenePayload transition(Stage stage, long now) {
        return new MatchScenePayload(stage, now, 0, "", null, null, null, null);
    }

    private void write(FriendlyByteBuf buf) {
        buf.writeEnum(stage);
        buf.writeVarLong(serverTick);
        buf.writeVarInt(remainingTicks);
        buf.writeUtf(arena, 16);
        writePosition(buf, fountain);
        writePosition(buf, tower);
        writePosition(buf, crystal);
        writePosition(buf, opposite);
    }

    private static void writePosition(FriendlyByteBuf buf, BlockPos pos) {
        buf.writeBoolean(pos != null);
        if (pos != null) buf.writeBlockPos(pos);
    }

    private static BlockPos readPosition(FriendlyByteBuf buf) {
        return buf.readBoolean() ? buf.readBlockPos() : null;
    }

    private static MatchScenePayload read(FriendlyByteBuf buf) {
        return new MatchScenePayload(buf.readEnum(Stage.class), buf.readVarLong(), buf.readVarInt(), buf.readUtf(16),
                readPosition(buf), readPosition(buf), readPosition(buf), readPosition(buf));
    }

    @Override public Type<MatchScenePayload> type() { return TYPE; }
}
