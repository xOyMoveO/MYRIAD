package com.myriad.client.state;

import com.myriad.client.MatchBgm;
import com.myriad.client.gui.MatchHistoryScreen;
import com.myriad.client.gui.MatchResultsScreen;
import com.myriad.network.NetworkSetup.MatchResultsPayload;
import com.myriad.network.Packets;
import com.myriad.network.payload.DeathRecapPayload;
import com.myriad.network.payload.MatchReportPayload;
import com.myriad.network.payload.MatchReportPayload.Praise;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;

/** Live actions are connection-scoped. The archive survives disconnects and is never used as authority. */
public final class MatchResultsStore {
    private static MatchResultsPayload latest;
    private static MatchReportPayload pending, report;
    private static DeathRecapPayload recap;
    private static java.util.List<DeathRecapPayload> lives=java.util.List.of();
    private static String lastBuild="",lastRole="";
    public static void rememberBuild(com.myriad.network.NetworkSetup.PlayerDataPayload data){
        if(!data.modEnabled()||data.training()||!data.combatActive()||data.characterId()==null||data.characterId().isBlank())return;
        lastRole=data.characterId();
        var text=new StringBuilder();
        for(var skill:com.myriad.character.FirstGroupSkills.candidates(lastRole)){
            int rank=data.skillLevels().getOrDefault(skill.getId(),0);
            if(rank>0)text.append("PpQWEeRr".charAt(skill.index())).append(rank).append(" ");
        }
        text.append("· ");
        for(var key:com.myriad.character.FirstGroupGrowth.ATTRIBUTES)text.append(data.buffs().getOrDefault("g1_attribute_"+key,0)).append("/");
        lastBuild=text.toString();
    }
    public static void resetBuild(){lastBuild=lastRole="";}
    private static final Set<UUID> praised = new HashSet<>();
    private static final java.util.Map<UUID,Long> voting = new java.util.HashMap<>();
    private MatchResultsStore() {}

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(com.myriad.game.ReportOutbox.ReportDelivery.TYPE,(d,context)->{
            var mc=context.client();
            var store=archive(mc);
            if (store==null || !d.report().matches(d.results()) || mc.player==null
                    || !mc.player.getUUID().equals(d.report().seats().get(d.report().self()).id())) return;
            var game=new MatchHistory.Game(d.ended(),d.results(),d.report(),null);
            save(mc,store,game);
        });
        ClientPlayNetworking.registerGlobalReceiver(MatchReportPayload.TYPE, (payload, context) -> pending = payload);
        ClientPlayNetworking.registerGlobalReceiver(Praise.TYPE, (payload, context) -> {
            if (report != null && payload.validKind() && report.round().equals(payload.round())) {
                voting.remove(payload.target());
                praised.add(payload.target());
            }
        });
    }

    public static void remember(DeathRecapPayload death) {
        recap=death;
        lives=DeathRecapStore.lives();
    }

    public static MatchHistory archive(Minecraft mc) {
        if (mc.player == null) return null;
        String scope;
        if (mc.getSingleplayerServer() != null)
            scope = "local/" + mc.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        else if (mc.getCurrentServer() != null && !mc.getCurrentServer().ip.isBlank())
            scope = "remote/" + mc.getCurrentServer().ip.strip().toLowerCase(java.util.Locale.ROOT);
        else return null;
        return new MatchHistory(mc.gameDirectory.toPath(), scope, mc.player.getUUID());
    }

    public static void receive(MatchResultsPayload payload) {
        Minecraft mc = Minecraft.getInstance();
        var detail = pending;
        pending = null;
        if (mc.player == null || payload.entries().isEmpty()
                || !com.myriad.client.integration.RealmClientParticipation.showOptions()) return;
        if (detail != null && (!detail.matches(payload)
                || !detail.seats().get(detail.self()).id().equals(mc.player.getUUID()))) return;
        if (detail == null && payload.equals(latest) || detail != null && report != null
                && detail.round().equals(report.round())) return;
        latest = payload;
        report = detail;
        praised.clear();
        voting.clear();
        var archive = archive(mc);
        if (detail != null && archive != null) {
            var game = new MatchHistory.Game(System.currentTimeMillis(), payload, detail, recap,
                    payload.entries().get(detail.self()).character().equals(lastRole)?lastBuild:"",lives);
            save(mc,archive,game);
        }
        MatchBgm.onMatchResults(payload);
        mc.setScreenAndShow(new MatchResultsScreen(payload, detail, recap, null, true).withLives(lives));
    }

    private static void save(Minecraft mc,MatchHistory archive,MatchHistory.Game game) {
        var connection=mc.getConnection();
        archive.save(game).thenCompose(saved->saved?java.util.concurrent.CompletableFuture.completedFuture(true):
                archive.containsRound(game)).whenComplete((stored,failure)->mc.execute(()->{
            if (failure!=null) com.myriad.Myriad.LOGGER.warn("Could not store result",failure);
            if (connection==null || mc.getConnection()!=connection || mc.player==null) return;
            if (Boolean.TRUE.equals(stored)) Packets.sendToServer(new com.myriad.game.ReportOutbox.ReportReceipt(game.report().round()));
            else mc.player.sendSystemMessage(Component.translatable("screen.myriad.report.io_error"));
        }));
    }

    public static void clear() {
        resetBuild();
        latest = null;
        pending = report = null;
        recap = null;
        lives=java.util.List.of();
        praised.clear();
        voting.clear();
        var mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof MatchResultsScreen || mc.gui.screen() instanceof MatchHistoryScreen
                || mc.gui.screen() instanceof com.myriad.client.gui.ShareStudio)
            mc.setScreenAndShow(null);
    }
    public static MatchResultsPayload latest() { return latest; }
    public static boolean praised(UUID id) { return praised.contains(id); }
    public static boolean voting(UUID id) {
        return voting.getOrDefault(id, 0L) > net.minecraft.util.Util.getMillis();
    }
    public static void praise(MatchReportPayload current, UUID id, int kind) {
        if (current != report || current == null || praised(id) || voting(id)) return;
        var intent = new Praise(current.round(), id, kind);
        if (!intent.validKind()) return;
        voting.put(id, net.minecraft.util.Util.getMillis() + 4000);
        Packets.sendToServer(intent);
    }

    public static void open() {
        if (!com.myriad.client.integration.RealmClientParticipation.showOptions()) return;
        if (latest == null) history();
        else Minecraft.getInstance().setScreenAndShow(new MatchResultsScreen(latest, report, recap, null, false).withLives(lives));
    }

    public static void history() {
        if (!com.myriad.client.integration.RealmClientParticipation.showOptions()) return;
        var mc = Minecraft.getInstance();
        var archive = archive(mc);
        if (archive == null) {
            if (mc.player != null) mc.player.sendSystemMessage(Component.translatable("message.myriad.results_unavailable"));
            return;
        }
        mc.setScreenAndShow(new MatchHistoryScreen(mc.gui.screen(), archive));
    }
}
