package com.myriad.game;

import com.myriad.Myriad;
import com.myriad.game.arena.ArenaConfigFile;
import com.myriad.game.arena.MatchProgress;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.Packets;
import com.myriad.network.payload.MatchReportPayload;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.util.*;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

/** Durable, recipient-specific reports. Replay does not authorize any live result action. */
public final class ReportOutbox {
    private ReportOutbox() {}
    private static final long MAX_AGE=30L*86400000;
    public record ReportDelivery(long ended,MatchReportPayload report,MatchResultsPayload results) implements CustomPacketPayload {
        public static final Type<ReportDelivery> TYPE=new Type<>(Identifier.parse("myriad:archived_result"));
        static final StreamCodec<FriendlyByteBuf,ReportDelivery> CODEC=StreamCodec.ofMember((d,b)->{
            b.writeLong(d.ended);
            MatchReportPayload.CODEC.encode(b,d.report);
            MatchResultsPayload.STREAM_CODEC.encode(b,d.results);
        },b->new ReportDelivery(b.readLong(),MatchReportPayload.CODEC.decode(b),MatchResultsPayload.STREAM_CODEC.decode(b)));
        @Override public Type<ReportDelivery> type(){return TYPE;}
    }
    public record ReportReceipt(UUID round) implements CustomPacketPayload {
        static final Type<ReportReceipt> TYPE=new Type<>(Identifier.parse("myriad:result_saved"));
        static final StreamCodec<FriendlyByteBuf,ReportReceipt> CODEC=StreamCodec.ofMember(
                (r,b)->b.writeUUID(r.round),b->new ReportReceipt(b.readUUID()));
        @Override public Type<ReportReceipt> type(){return TYPE;}
    }
    static void register() {
        PayloadTypeRegistry.clientboundPlay().register(ReportDelivery.TYPE,ReportDelivery.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ReportReceipt.TYPE,ReportReceipt.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ReportReceipt.TYPE,(ack,ctx)->{
            var p=ctx.player();
            var server=p.level().getServer();
            if (server.getPlayerList().getPlayer(p.getUUID())!=p) return;
            try {Files.deleteIfExists(folder(server,p.getUUID()).resolve(ack.round+".json"));}
            catch (IOException e) {Myriad.LOGGER.warn("Cannot confirm match report {}",ack.round,e);}
        });
    }
    private static Path folder(MinecraftServer server,UUID player) {
        return server.getWorldPath(LevelResource.ROOT).resolve("myriad_reports").resolve(player.toString());
    }
    private static List<Path> retained(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        long cutoff=System.currentTimeMillis()-MAX_AGE;
        try (var files=Files.list(dir)) {
            var list=files.filter(p->p.getFileName().toString().matches("[0-9a-f-]{36}\\.json"))
                    .sorted(Comparator.comparingLong((Path p)->p.toFile().lastModified()).reversed()).toList();
            List<Path> keep=new ArrayList<>();
            for (Path p:list) {
                if (keep.size()>=50 || Files.getLastModifiedTime(p).toMillis()<cutoff) Files.deleteIfExists(p);
                else keep.add(p);
            }
            return keep;
        }
    }
    static void enqueue(MinecraftServer server,UUID player,MatchReportPayload detail,MatchResultsPayload results) {
        if (detail==null || !detail.matches(results) || !detail.seats().get(detail.self()).id().equals(player)) return;
        var dir=folder(server,player);
        var file=dir.resolve(detail.round()+".json");
        if (Files.exists(file)) return;
        try {
            Files.createDirectories(dir);
            var delivery=new ReportDelivery(System.currentTimeMillis(),detail,results);
            if (ArenaConfigFile.save(file,MatchProgress.JSON.toJsonTree(delivery).getAsJsonObject())) retained(dir);
        } catch (IOException | RuntimeException e) {Myriad.LOGGER.error("Could not queue result for {}",player,e);}
    }
    public static void deliver(ServerPlayer p) {
        if (!ModState.isActiveFor(p) || p instanceof com.myriad.game.ai.AiHeroPlayer) return;
        try {
            for (var file:retained(folder(p.level().getServer(),p.getUUID()))) {
                try {
                    if (Files.size(file)>1048576) continue;
                    var d=MatchProgress.JSON.fromJson(Files.readString(file),ReportDelivery.class);
                    if (d.report.matches(d.results) && d.report.seats().get(d.report.self()).id().equals(p.getUUID()))
                        Packets.sendToPlayer(p,d);
                } catch (IOException | RuntimeException e) {Myriad.LOGGER.warn("Invalid stored report {}",file,e);}
            }
        } catch (IOException e) {Myriad.LOGGER.warn("Cannot read match history for {}",p.getUUID(),e);}
    }
}
