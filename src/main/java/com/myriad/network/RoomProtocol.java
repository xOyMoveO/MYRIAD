package com.myriad.network;

import com.google.gson.Gson;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.lobby.MatchRooms;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** A room revision protects roster edits. Individual ready actions use the seat's consent token. */
public final class RoomProtocol {
    private RoomProtocol() {}
    private static final Gson JSON = new Gson();
    public enum Op {
        REFRESH, CREATE, CREATE_TEAM, HOST, JOIN, TEAM, LEAVE, READY, START, MAP, SIZE,
        AI, REMOVE, FILL, UNIFY, TAKEOVER, MOVE, REPLACE, ACCEPT, DECLINE, WITHDRAW, TRANSFER,
        INVITE, KICK, PREVIEW, SHUFFLE, WATCH, PRESET, REMATCH, ADMIN, INPUT, WAKE, LOADED, INVITE_ALL, REALMFALL, DUEL_REMATCH
    }
    public record RoomRequest(long id, long room, long revision, Op op, int from, int to, String value)
            implements CustomPacketPayload {
        public static final Type<RoomRequest> TYPE = new Type<>(Identifier.parse("myriad:room_action"));
        public static final StreamCodec<FriendlyByteBuf,RoomRequest> CODEC = StreamCodec.ofMember(
                (p,b) -> {
                    b.writeVarLong(p.id); b.writeLong(p.room); b.writeLong(p.revision);
                    b.writeEnum(p.op); b.writeVarInt(p.from); b.writeVarInt(p.to); b.writeUtf(p.value, 1024);
                }, b -> new RoomRequest(b.readVarLong(), b.readLong(), b.readLong(), b.readEnum(Op.class),
                        b.readVarInt(), b.readVarInt(), b.readUtf(1024)));
        @Override public Type<RoomRequest> type() { return TYPE; }
    }
    public record Bot(AiDifficulty difficulty, String hero, AiStatAssist assist) {
        public static final Bot NORMAL = new Bot(AiDifficulty.DEFAULT, "", AiStatAssist.NONE);
        public String encode() {
            return String.join(",", difficulty.id(), hero, ""+assist.damagePercent(), ""+assist.tankinessPercent(),
                    ""+assist.incomePercent(), ""+assist.xpPercent());
        }
        public Bot reset(AiDifficulty level) { return new Bot(level,hero,AiStatAssist.NONE); }
        public boolean differs(AiDifficulty level) { return difficulty != level || !assist.isDefault(); }
    }
    public record Seat(UUID id, String name, Bot bot, boolean ready, int offline, boolean away,
                       long consent, boolean watch) {
        public boolean empty() { return id == null && bot == null; }
        public boolean human() { return id != null; }
    }
    public record Prompt(long token, String kind, String name, int from, int to, int seconds, UUID inviter) {
        public Prompt(long token,String kind,String name,int from,int to,int seconds) { this(token,kind,name,from,to,seconds,null); }
        public boolean invitation() { return inviter!=null; }
        public boolean duelInvitation() { return invitation() && !kind.equals("INVITE"); }
    }
    public record Observed(UUID id, String name, String tag) {}
    public record Control(long epoch, boolean taken, boolean warn, int recovery) {
        public static final Control NONE = new Control(0,false,false,0);
    }
    public record View(long room, long revision, boolean duel, boolean cloud, boolean paired, UUID owner,
                       String hostName, boolean host, boolean member, boolean create, boolean organize,
                       boolean admin, boolean restricted, boolean open, boolean busy, String blocked, String event,
                       List<Seat> seats, List<Prompt> prompts, List<String> shuffle, Bot takeover,
                       int warning, int hostOffline, boolean skip, boolean passed, boolean rematch, Control control,
                       List<Observed> observed, boolean realmfall, String realmfallWorld, UUID duelRematch) {
        public boolean full() { return seats.stream().noneMatch(Seat::empty); }
        public Seat self(UUID id) { return seats.stream().filter(s -> id.equals(s.id)).findFirst().orElse(null); }
    }
    public record RoomState(long serial, long reply, String error, View view) implements CustomPacketPayload {
        public static final Type<RoomState> TYPE = new Type<>(Identifier.parse("myriad:room_view"));
        public static final StreamCodec<FriendlyByteBuf,RoomState> CODEC = StreamCodec.ofMember(
                (p,b) -> b.writeUtf(JSON.toJson(p),32767), b -> JSON.fromJson(b.readUtf(32767),RoomState.class));
        @Override public Type<RoomState> type() { return TYPE; }
    }
    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(RoomRequest.TYPE,RoomRequest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RoomState.TYPE,RoomState.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(RoomRequest.TYPE, (action,ctx) -> MatchRooms.handle(ctx.player(),action));
    }
}
