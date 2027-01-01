package com.myriad.network.payload;

import com.myriad.network.BattleSnapshots;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.network.PayloadBuffers;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.player.PlayerDataProvider;

public record MatchTabPayload(long elapsedTicks, long serverTick, List<Entry> players, String aiBanner) implements CustomPacketPayload {
    public MatchTabPayload(long elapsedTicks, long serverTick, List<Entry> players) {
        this(elapsedTicks, serverTick, players, "");
    }

    public record Entry(UUID id, String name, String character, int faction, int level, int kills,
                        int deaths, int assists, int gold, long respawnTick, boolean ai, String aiTag) {
        public Entry(UUID id, String name, String character, int faction, int level, int kills,
                     int deaths, int assists, int gold, long respawnTick) {
            this(id, name, character, faction, level, kills, deaths, assists, gold, respawnTick, false, "");
        }

        public long respawnSeconds(long serverTick) {
            return respawnTick < 0 ? 0 : 1 + (Math.max(1, respawnTick - serverTick) - 1) / 20;
        }
    }
    public static final Type<MatchTabPayload> TYPE = new Type<>(Identifier.parse("myriad:match_tab"));
    public static final StreamCodec<FriendlyByteBuf, MatchTabPayload> CODEC = StreamCodec.ofMember(
            MatchTabPayload::write, b -> new MatchTabPayload(b.readLong(), b.readLong(), PayloadBuffers.readList(b, v -> new Entry(
                    v.readUUID(), v.readUtf(), v.readUtf(), v.readVarInt(), v.readVarInt(), v.readVarInt(),
                    v.readVarInt(), v.readVarInt(), v.readVarInt(), v.readLong(), v.readBoolean(), v.readUtf(64))),
                    b.readUtf(160)));
    private static void write(MatchTabPayload p, FriendlyByteBuf b) {
        b.writeLong(p.elapsedTicks);
        b.writeLong(p.serverTick);
        PayloadBuffers.writeCollection(b, p.players, (v,e) -> { v.writeUUID(e.id); v.writeUtf(e.name); v.writeUtf(e.character);
            v.writeVarInt(e.faction); v.writeVarInt(e.level); v.writeVarInt(e.kills); v.writeVarInt(e.deaths); v.writeVarInt(e.assists);
            v.writeVarInt(e.gold); v.writeLong(e.respawnTick); v.writeBoolean(e.ai); v.writeUtf(e.aiTag == null ? "" : e.aiTag, 64); });
        b.writeUtf(p.aiBanner == null ? "" : p.aiBanner, 160);
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    public static void sync(MinecraftServer server) {
        GameManager gm = GameManager.get();
        long now = server.overworld().getGameTime();
        var roster = gm == null ? null : gm.rosterView();
        List<Entry> entries;
        if (gm != null && gm.isQueuedMatch()) {
            entries = gm.queuePickOrder().stream().map(id -> {
                var row = roster.frozen().get(id);
                if (row != null) return new Entry(id, row.name(), row.character(),
                        NetworkSetup.factionId(com.myriad.game.Faction.byId(row.faction())), row.level(),
                        row.kills(), row.deaths(), row.assists(), row.gold(), -1, row.ai(), row.aiTag());
                var online = com.myriad.game.ai.AiMatchRuntime.resolveHero(server, id);
                if (online != null) return entry(online, gm);
                var seat = com.myriad.game.ai.AiMatchRuntime.seat(id);
                boolean isAi = seat != null && seat.isAi();
                return new Entry(id, gm.queueName(id), gm.queuePickedRole(id),
                        NetworkSetup.factionId(gm.queueFaction(id)), 0, gm.killsOf(id), gm.deathsOf(id), gm.assists().total(id), 0,
                        offlineRespawnTick(gm, id, now), isAi, isAi ? GameManager.formatAiSeatTag(seat) : com.myriad.game.ai.MatchControl.tag(id,false));
            }).toList();
        } else {
            entries = server.getPlayerList().getPlayers().stream()
                    .filter(com.myriad.game.ModState::isActiveFor)
                    .map(p -> entry(p, gm)).toList();
        }
        String banner = roster == null ? "" : roster.banner();
        var packet = new MatchTabPayload(gm == null ? -1 : gm.getMatchElapsedTicks(now), now, entries, banner);
        for (var player : server.getPlayerList().getPlayers()) {
            if (com.myriad.integration.RealmSession.isManaged()
                    && !com.myriad.integration.RealmSession.isMember(player.getUUID())) continue;
            if (gm != null && gm.isQueuedMatch() && !gm.isParticipant(player.getUUID())) continue;
            if (BattleSnapshots.of(player).sendTab(packet)) Packets.sendToPlayer(player, packet);
        }
    }
    private static Entry entry(net.minecraft.server.level.ServerPlayer player, GameManager gm) {
        var d = PlayerDataProvider.get(player);
        var seat = com.myriad.game.ai.AiMatchRuntime.seat(player.getUUID());
        boolean isAi = seat != null && seat.isAi();
        return new Entry(player.getUUID(), player.getName().getString(), d == null || d.getCharacterId() == null ? "" : d.getCharacterId(),
                NetworkSetup.factionId(gm == null ? null : gm.factionOf(player)), d == null ? 1 : d.getLevel(),
                gm == null ? 0 : gm.killsOf(player), gm == null ? 0 : gm.deathsOf(player), gm == null ? 0 : gm.assists().total(player.getUUID()),
                d == null ? 0 : d.getMatchGoldEarned(), respawnTick(gm, player.getUUID()),
                isAi, isAi ? GameManager.formatAiSeatTag(seat) : com.myriad.game.ai.MatchControl.tag(player.getUUID(),false));
    }

    private static long offlineRespawnTick(GameManager gm, UUID id, long now) {
        long deadline = respawnTick(gm, id);
        return deadline > now ? deadline : -1;
    }

    private static long respawnTick(GameManager gm, UUID id) {
        return gm != null && gm.getPhase() == GameManager.Phase.PLAYING && gm.isParticipant(id)
                ? HeroRespawnSystem.deadline(id) : -1;
    }

}
