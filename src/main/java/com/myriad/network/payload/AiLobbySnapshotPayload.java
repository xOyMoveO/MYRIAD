package com.myriad.network.payload;

import com.myriad.Myriad;
import com.myriad.network.PayloadBuffers;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Authoritative server-to-client snapshot for singleplayer AI entry, multiplayer AI-fill invitations,
 * slot difficulty/stat-assist transparency, and live arena occupancy summary.
 */
public record AiLobbySnapshotPayload(
        boolean soloMode,
        boolean aiAvailable,
        String aiUnavailableReason,
        int cancelCooldownSeconds,
        boolean inviteActive,
        long inviteToken,
        String hostId,
        String hostName,
        String splitMode,
        int remainingSeconds,
        int hardCapRemainingSeconds,
        boolean switchLocked,
        int switchCooldownSeconds,
        boolean opposingHumansAlert,
        boolean inInvite,
        boolean isHost,
        boolean canJoinInvite,
        boolean queueFullRedirect,
        String configJson,
        List<SlotView> slots,
        int activeMatchHumans,
        int activeMatchAis,
        String activeMatchPhase,
        String activeMatchAiSummary,
        String lastFeedback) implements CustomPacketPayload {

    public static final Type<AiLobbySnapshotPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "ai_lobby_state"));
    public static final StreamCodec<FriendlyByteBuf, AiLobbySnapshotPayload> CODEC =
            StreamCodec.ofMember(AiLobbySnapshotPayload::write, AiLobbySnapshotPayload::read);

    public record SlotView(
            int index,
            String team,
            boolean human,
            String playerId,
            String playerName,
            String effectiveDifficulty,
            int damagePercent,
            int durabilityPercent,
            int economyPercent,
            boolean hasSlotOverride,
            String pinnedRole) {

        public boolean hasNonDefaultAssist() {
            return !human && (damagePercent != 100 || durabilityPercent != 100 || economyPercent != 100);
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(index);
            buf.writeUtf(team, 8);
            buf.writeBoolean(human);
            buf.writeUtf(playerId, 36);
            buf.writeUtf(playerName, 64);
            buf.writeUtf(effectiveDifficulty, 16);
            buf.writeVarInt(damagePercent);
            buf.writeVarInt(durabilityPercent);
            buf.writeVarInt(economyPercent);
            buf.writeBoolean(hasSlotOverride);
            buf.writeUtf(pinnedRole, 32);
        }

        private static SlotView read(FriendlyByteBuf buf) {
            return new SlotView(
                    buf.readVarInt(),
                    buf.readUtf(8),
                    buf.readBoolean(),
                    buf.readUtf(36),
                    buf.readUtf(64),
                    buf.readUtf(16),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readBoolean(),
                    buf.readUtf(32));
        }
    }

    public static AiLobbySnapshotPayload empty() {
        return new AiLobbySnapshotPayload(
                false, false, "disabled", 0,
                false, 0L, "", "", "manual", -1, -1,
                false, 0, false, false, false, false, false,
                "", List.of(), 0, 0, "WAITING", "", "");
    }

    private void write(FriendlyByteBuf buf) {
        buf.writeBoolean(soloMode);
        buf.writeBoolean(aiAvailable);
        buf.writeUtf(aiUnavailableReason == null ? "" : aiUnavailableReason, 32);
        buf.writeVarInt(cancelCooldownSeconds);
        buf.writeBoolean(inviteActive);
        buf.writeLong(inviteToken);
        buf.writeUtf(hostId == null ? "" : hostId, 36);
        buf.writeUtf(hostName == null ? "" : hostName, 64);
        buf.writeUtf(splitMode == null ? "manual" : splitMode, 16);
        buf.writeVarInt(remainingSeconds);
        buf.writeVarInt(hardCapRemainingSeconds);
        buf.writeBoolean(switchLocked);
        buf.writeVarInt(switchCooldownSeconds);
        buf.writeBoolean(opposingHumansAlert);
        buf.writeBoolean(inInvite);
        buf.writeBoolean(isHost);
        buf.writeBoolean(canJoinInvite);
        buf.writeBoolean(queueFullRedirect);
        buf.writeUtf(configJson == null ? "" : configJson, 4096);
        PayloadBuffers.writeCollection(buf, slots, (b, slot) -> slot.write(b));
        buf.writeVarInt(activeMatchHumans);
        buf.writeVarInt(activeMatchAis);
        buf.writeUtf(activeMatchPhase == null ? "WAITING" : activeMatchPhase, 24);
        buf.writeUtf(activeMatchAiSummary == null ? "" : activeMatchAiSummary, 256);
        buf.writeUtf(lastFeedback == null ? "" : lastFeedback, 128);
    }

    private static AiLobbySnapshotPayload read(FriendlyByteBuf buf) {
        boolean soloMode = buf.readBoolean();
        boolean aiAvailable = buf.readBoolean();
        String aiUnavailableReason = buf.readUtf(32);
        int cancelCooldownSeconds = buf.readVarInt();
        boolean inviteActive = buf.readBoolean();
        long inviteToken = buf.readLong();
        String hostId = buf.readUtf(36);
        String hostName = buf.readUtf(64);
        String splitMode = buf.readUtf(16);
        int remainingSeconds = buf.readVarInt();
        int hardCapRemainingSeconds = buf.readVarInt();
        boolean switchLocked = buf.readBoolean();
        int switchCooldownSeconds = buf.readVarInt();
        boolean opposingHumansAlert = buf.readBoolean();
        boolean inInvite = buf.readBoolean();
        boolean isHost = buf.readBoolean();
        boolean canJoinInvite = buf.readBoolean();
        boolean queueFullRedirect = buf.readBoolean();
        String configJson = buf.readUtf(4096);
        int count = buf.readVarInt();
        if (count < 0 || count > 6) throw new IllegalArgumentException("Invalid AI lobby slot count: " + count);
        List<SlotView> slots = new ArrayList<>(count);
        for (int i = 0; i < count; i++) slots.add(SlotView.read(buf));
        int activeMatchHumans = buf.readVarInt();
        int activeMatchAis = buf.readVarInt();
        String activeMatchPhase = buf.readUtf(24);
        String activeMatchAiSummary = buf.readUtf(256);
        String lastFeedback = buf.readUtf(128);
        return new AiLobbySnapshotPayload(
                soloMode, aiAvailable, aiUnavailableReason, cancelCooldownSeconds,
                inviteActive, inviteToken, hostId, hostName, splitMode,
                remainingSeconds, hardCapRemainingSeconds, switchLocked, switchCooldownSeconds,
                opposingHumansAlert, inInvite, isHost, canJoinInvite, queueFullRedirect,
                configJson, List.copyOf(slots), activeMatchHumans, activeMatchAis,
                activeMatchPhase, activeMatchAiSummary, lastFeedback);
    }

    @Override
    public Type<AiLobbySnapshotPayload> type() {
        return TYPE;
    }
}
