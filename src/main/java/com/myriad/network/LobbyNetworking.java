package com.myriad.network;

import com.myriad.Myriad;
import com.myriad.game.lobby.AiLobbyManager;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.network.payload.AiLobbySnapshotPayload;
import com.myriad.network.payload.RemadePayload;
import com.myriad.network.payload.PartyStatePayload;
import com.myriad.network.payload.LobbyPeople;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** The server owns queue membership, proposal deadlines and private draft choices. */
public final class LobbyNetworking {
    private LobbyNetworking() {}

    /** Unicast after the authoritative snapshot. Only echoes the sender's own operation. */
    public record JoinResult(long token, long requestId, boolean joined, String reason) implements CustomPacketPayload {
        public static final Type<JoinResult> TYPE = new Type<>(Identifier.parse("myriad:ai_join_result"));
        public static final StreamCodec<FriendlyByteBuf, JoinResult> CODEC = StreamCodec.ofMember(
                (reply, buf) -> {
                    buf.writeLong(reply.token);
                    buf.writeVarLong(reply.requestId);
                    buf.writeBoolean(reply.joined);
                    buf.writeUtf(reply.reason, 64);
                },
                buf -> new JoinResult(buf.readLong(), buf.readVarLong(), buf.readBoolean(), buf.readUtf(64)));

        @Override public Type<JoinResult> type() { return TYPE; }
    }

    public record Action(String action, String value, long token) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "lobby_action"));
        public static final StreamCodec<FriendlyByteBuf, Action> CODEC = StreamCodec.ofMember(
                (action, buf) -> {
                    buf.writeUtf(action.action, 16);
                    buf.writeUtf(action.value, 64);
                    buf.writeLong(action.token);
                },
                buf -> new Action(buf.readUtf(16), buf.readUtf(64), buf.readLong()));

        @Override public Type<Action> type() { return TYPE; }
    }

    public record Seat(UUID id, String name, String faction, String role,
                       String shownRole, boolean ai, String aiTag) {
        public Seat(UUID id, String name, String faction, String role) {
            this(id, name, faction, role, "", false, "");
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeUUID(id);
            buf.writeUtf(name, 64);
            buf.writeUtf(faction, 16);
            buf.writeUtf(role, 64);
            buf.writeUtf(shownRole == null ? "" : shownRole, 64);
            buf.writeBoolean(ai);
            buf.writeUtf(aiTag == null ? "" : aiTag, 64);
        }

        private static Seat read(FriendlyByteBuf buf) {
            return new Seat(buf.readUUID(), buf.readUtf(64), buf.readUtf(16), buf.readUtf(64),
                    buf.readUtf(64), buf.readBoolean(), buf.readUtf(64));
        }
    }

    /** Times are whole seconds. Position is one-based, and -1 means there is no proposal. */
    public record Snapshot(String arena, String queuedArena, int count, int capacity, int position,
                           int waitedSeconds, int voteSeconds, String reason, boolean canPropose,
                           boolean participant, boolean training, long queueToken, long pickToken,
                           String preselected, boolean queuedMatch, boolean sparring, long proposalToken,
                           List<Seat> seats, String picker, int pickSeconds, int preparationSeconds,
                           int remakeWaitSeconds, int remakeOfferSeconds, String remakeOfferId,
                           boolean realmManaged, boolean cloudforge, boolean switchable)
            implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "lobby_state_v2"));
        public static final StreamCodec<FriendlyByteBuf, Snapshot> CODEC =
                StreamCodec.ofMember(Snapshot::write, Snapshot::read);

        private void write(FriendlyByteBuf buf) {
            buf.writeUtf(arena, 8);
            buf.writeUtf(queuedArena, 8);
            buf.writeVarInt(count);
            buf.writeVarInt(capacity);
            buf.writeVarInt(position);
            buf.writeVarInt(waitedSeconds);
            buf.writeVarInt(voteSeconds);
            buf.writeUtf(reason, 24);
            buf.writeBoolean(canPropose);
            buf.writeBoolean(participant);
            buf.writeBoolean(training);
            buf.writeLong(queueToken);
            buf.writeLong(pickToken);
            buf.writeUtf(preselected, 64);
            buf.writeBoolean(queuedMatch);
            buf.writeBoolean(sparring);
            buf.writeLong(proposalToken);
            PayloadBuffers.writeCollection(buf, seats, (buffer, seat) -> seat.write(buffer));
            buf.writeUtf(picker, 36);
            buf.writeVarInt(pickSeconds);
            buf.writeVarInt(preparationSeconds);
            buf.writeVarInt(remakeWaitSeconds);
            buf.writeVarInt(remakeOfferSeconds);
            buf.writeUtf(remakeOfferId, 64);
            buf.writeBoolean(realmManaged);
            buf.writeBoolean(cloudforge);
            buf.writeBoolean(switchable);
        }

        private static Snapshot read(FriendlyByteBuf buf) {
            return new Snapshot(buf.readUtf(8), buf.readUtf(8), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(24),
                    buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readLong(),
                    buf.readLong(), buf.readUtf(64), buf.readBoolean(), buf.readBoolean(), buf.readLong(),
                    readSeats(buf), buf.readUtf(36), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readVarInt(), buf.readUtf(64), buf.readBoolean(), buf.readBoolean(), buf.readBoolean());
        }

        private static List<Seat> readSeats(FriendlyByteBuf buf) {
            int count = buf.readVarInt();
            if (count < 0 || count > 10) throw new IllegalArgumentException("Invalid draft size");
            List<Seat> roster = new ArrayList<>(count);
            for (int i = 0; i < count; i++) roster.add(Seat.read(buf));
            return List.copyOf(roster);
        }

        @Override public Type<Snapshot> type() { return TYPE; }
    }

    /** No positions, player identities, private choices or status effects. Only locked roles. */
    public record WatchInfo(long request, int seconds, List<String> roles) implements CustomPacketPayload {
        public static final Type<WatchInfo> TYPE = new Type<>(Identifier.parse("myriad:watch_info"));
        public static final StreamCodec<FriendlyByteBuf, WatchInfo> CODEC = StreamCodec.ofMember(
                (p,b) -> {
                    b.writeLong(p.request);
                    b.writeVarInt(p.seconds);
                    PayloadBuffers.writeCollection(b,p.roles,(out,role) -> out.writeUtf(role,64));
                }, b -> {
                    long request=b.readLong();
                    int seconds=b.readVarInt(), size=b.readVarInt();
                    if (size<0 || size>10) throw new IllegalArgumentException("Spectator roster");
                    List<String> roles=new ArrayList<>(size);
                    for(int i=0;i<size;i++) roles.add(b.readUtf(64));
                    return new WatchInfo(request,seconds,List.copyOf(roles));
                });
        @Override public Type<WatchInfo> type() { return TYPE; }
    }

    public record OpenUiPayload(int mode) implements CustomPacketPayload {
        public static final int MODE_LOBBY_PANEL = 0;
        public static final int MODE_COMPENDIUM = 1;
        public static final Type<OpenUiPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Myriad.MODID, "open_lobby_ui"));
        public static final StreamCodec<FriendlyByteBuf, OpenUiPayload> CODEC = StreamCodec.ofMember(
                (payload, buf) -> buf.writeVarInt(payload.mode),
                buf -> new OpenUiPayload(buf.readVarInt()));

        @Override public Type<OpenUiPayload> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Action.TYPE, Action.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(LobbyPeople.TYPE, LobbyPeople.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PartyStatePayload.TYPE, PartyStatePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Snapshot.TYPE, Snapshot.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(WatchInfo.TYPE, WatchInfo.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(com.myriad.network.payload.PracticeReport.TYPE,
                com.myriad.network.payload.PracticeReport.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(JoinResult.TYPE, JoinResult.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(AiLobbyActionPayload.TYPE, AiLobbyActionPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(AiLobbySnapshotPayload.TYPE, AiLobbySnapshotPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RemadePayload.TYPE, RemadePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(OpenUiPayload.TYPE, OpenUiPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Action.TYPE,
                (action, context) -> QueueLobby.handle(context.player(), action));
        ServerPlayNetworking.registerGlobalReceiver(AiLobbyActionPayload.TYPE,
                (action, context) -> {
                    var player = context.player();
                    boolean accepted = AiLobbyManager.handle(player, action);
                    if ("invite_join".equals(action.action())) {
                        var response = new JoinResult(action.token(), action.requestId(), accepted,
                                accepted ? "" : AiLobbyManager.snapshot(player).lastFeedback());
                        Packets.sendToPlayer(player, response);
                        if (System.getProperty("myriad.sessionId") != null)
                            Myriad.LOGGER.info("[ai-invite] receipt {}", response);
                    }
                });
    }
}
