package com.myriad.game;

import com.myriad.game.duel.Duels;
import com.myriad.game.arena.ArenaConfigFile;
import com.myriad.game.arena.JiarenManager;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.arena.MatchBalance;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.LobbySystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.signal.MatchMessages;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.level.GameType;

import com.myriad.network.Packets;
import com.myriad.network.payload.MatchScenePayload;
import com.myriad.network.payload.MatchScenePayload.Stage;
import com.myriad.character.CharacterType;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;

/**
 * 单局对战管理器：阵营分配、角色选择、地图目标与胜负判定。
 * 随服务器生命周期创建/销毁（ServerStartingEvent / ServerStoppedEvent）。
 */
public class GameManager {
    private static GameManager instance;

    public static GameManager get() {
        return instance;
    }

    public static void create() {
        instance = new GameManager();
    }

    public static void destroy() {
        instance = null;
    }

    public enum Phase {
        /** 等待开局 */
        WAITING,
        /** 含轮流选角与全员锁定后的开场和泉水备战。 */
        PICKING,
        /** 对局进行中 */
        PLAYING,
        /** 对局已结束 */
        ENDED
    }

    private final Map<UUID, Faction> factions = new HashMap<>();
    private final java.util.Set<UUID> pendingRoundReset = new java.util.HashSet<>();
    /** Participants who were offline when preparation moved the match to its bases. */
    private final java.util.Set<UUID> pendingPreparationBase = new java.util.HashSet<>();
    private Phase phase = Phase.WAITING;
    private Faction winner = null;
    @com.google.gson.annotations.SerializedName(value="guardianScore",alternate={"xuanxiaoScore"})
    private int guardianScore = 0;
    @com.google.gson.annotations.SerializedName(value="destructionScore",alternate={"youmingScore"})
    private int destructionScore = 0;
    private CloudforgeEvents cloudforge;
    private boolean realmfallRequested = false;
    private String realmfallWorldRequested = "";
    private transient com.myriad.game.realm.SkyLiveSession skyLive;
    private transient com.myriad.game.realm.SkyBattle sky;
    private transient com.myriad.game.realm.SkyCamps skyCamps;

    public static boolean isLiveRealmfall() {
        return instance != null && instance.phase == Phase.PLAYING && instance.skyLive != null;
    }

    public boolean isRealmfallRequested() {
        return realmfallRequested;
    }

    public String realmfallWorldRequested() {
        return realmfallWorldRequested == null ? "" : realmfallWorldRequested;
    }

    public void announceRealmfall(Component message) {
        broadcast(MatchMessages.Tone.OBJECTIVE, message);
    }

    public List<com.myriad.game.realm.SkyEncounter.Seat> liveSeats() {
        return queueRoster.stream()
                .map(id -> new com.myriad.game.realm.SkyEncounter.Seat(id, factions.get(id))).toList();
    }

    public void attachLiveSky(com.myriad.game.realm.SkyCamps camps, com.myriad.game.realm.SkyBattle battle) {
        if (phase != Phase.PLAYING || skyLive == null || sky != null || skyCamps != null || trial != null)
            throw new IllegalStateException("Cannot attach live Sky City runtime");
        this.skyCamps = camps;
        this.sky = battle;
    }

    public void closeLiveRealmfall(MinecraftServer activeServer) {
        stopSkyCamps();
        stopSkyTrial();
        if (skyLive != null) {
            var live = skyLive;
            skyLive = null;
            live.close(activeServer != null ? activeServer : server);
        }
    }

    public static com.myriad.game.realm.SkyCamps skyCamps() {
        return instance != null && instance.phase == Phase.PLAYING ? instance.skyCamps : null;
    }

    public void startSkyCamps(boolean northFirst) {
        startSkyCamps(northFirst, 0);
    }

    public void startSkyCamps(boolean northFirst, long advance) {
        if (!trialArena() || skyCamps != null || trial != null)
            throw new IllegalStateException("No free sky camp trial");
        skyCamps = new com.myriad.game.realm.SkyCamps(MonsterManager.spawnPointInfos(), tempo, northFirst, advance);
    }

    public void stopSkyCamps() {
        if (skyCamps != null) skyCamps.close();
        skyCamps = null;
    }

    private transient RealmTrial trial;

    private boolean trialArena() {
        return Boolean.getBoolean("myriad.combatTests") && phase == Phase.PLAYING
                && (tempo == MatchTempo.CLOUDFORGE_V1 || tempo == MatchTempo.CHERRY_V3)
                && server != null && server.isSameThread();
    }

    public static RealmTrial realmTrial() {
        return instance != null && instance.phase == Phase.PLAYING ? instance.trial : null;
    }

    /** The isolated harness owns the terrain transaction. Normal queues cannot attach a scene. */
    public void attachRealmTrial(RealmTrial next) {
        if (next != null && (!trialArena() || trial != null || sky != null || skyCamps != null
                || next.site().level() != MatchArena.arenaLevel(server)
                || next.site().cherry() != (tempo == MatchTempo.CHERRY_V3)))
            throw new IllegalStateException("No matching free trial arena");
        if (trial != null) trial.close();
        trial = next;
    }

    public List<com.myriad.game.realm.SkyEncounter.Seat> trialSeats() {
        if (!trialArena()) throw new IllegalStateException("Not a test match");
        return queueRoster.stream()
                .map(id -> new com.myriad.game.realm.SkyEncounter.Seat(id, factions.get(id))).toList();
    }

    public static com.myriad.game.realm.SkyBattle skyBattle() {
        return instance!=null && instance.phase==Phase.PLAYING ? instance.sky : null;
    }

    /** Exercise the same staged room controller in an isolated, seeded AI replay. */
    public void startSkyRoomTrial(long seed, boolean strong) {
        if (!trialArena() || skyLive != null || sky != null || skyCamps != null || trial != null)
            throw new IllegalStateException("No free sky room trial");
        skyLive = com.myriad.game.realm.SkyLiveSession.open(this, server, MatchArena.arenaLevel(server),
                new UUID(UUID.randomUUID().getMostSignificantBits(), seed), tempo, strong ? "sky_strong" : "sky_normal");
    }

    /** Only armed by the isolated map fixture after committing its physical layout. */
    public com.myriad.game.realm.SkyBattle startSkyTrial() {
        return startSkyTrial(true);
    }

    public com.myriad.game.realm.SkyBattle startSkyTrial(boolean accelerated) {
        if (!trialArena() || sky != null || trial != null) throw new IllegalStateException("No free sky trial");
        sky = new com.myriad.game.realm.SkyBattle(trialSeats(),
                getMatchElapsedTicks(MatchArena.arenaLevel(server).getGameTime()),
                tempo == MatchTempo.CHERRY_V3, accelerated);
        return sky;
    }

    public void stopSkyTrial() {
        if (sky!=null) sky.close();
        sky=null;
    }

    public static CloudforgeEvents cloudforgeEvents() {
        return instance != null && instance.phase == Phase.PLAYING ? instance.cloudforge : null;
    }

    public void settleCloudforge(net.minecraft.server.level.ServerLevel level) {
        long elapsed = getMatchElapsedTicks(level.getGameTime());
        if (cloudforgeEvents()!=null) cloudforge.settle(level,elapsed,queueRoster);
        if (phase == Phase.PLAYING && realmfallRequested && skyLive == null && sky == null && trial == null && server != null) {
            skyLive = com.myriad.game.realm.SkyLiveSession.open(this, server, level,
                    queueRound != null ? queueRound : UUID.randomUUID(), tempo, realmfallWorldRequested);
            if (skyLive == null) realmfallRequested = false;
        }
        if (skyLive != null) skyLive.tick(this, level, elapsed);
        if (skyBattle()!=null) sky.tick(level,elapsed);
        if (realmTrial() != null) trial.tick(level, elapsed);
    }

    private long matchStartTime = -1;
    private MatchTempo tempo = MatchTempo.CHERRY_V4;

    public static MatchTempo combatTempo() {
        return instance != null && instance.phase == Phase.PLAYING && instance.tempo != null
                ? instance.tempo : MatchTempo.CHERRY_V4;
    }
    public static final int ATTRIBUTE_VEIN_COUNT = 3;
    public static final int LARGE_VEIN_CANDIDATE_COUNT = 2;
    /** 地图固定刷新点：月、火、木三座属性灵脉，以及 2 个大型候选点。 */
    private final Map<Integer, BlockPos> attributeVeinSpawns = new HashMap<>();
    private boolean spiritVeinsEnabled = true;
    private final Map<Integer, BlockPos> largeVeinSpawns = new HashMap<>();
    /** 本局实际启用的月、火、木三座属性灵脉与随机 1 座大型灵脉。 */
    private final Map<Integer, SpiritVein> spiritVeins = new HashMap<>();
    private long spiritVeinAvailableAt = -1;
    /** 英雄连杀仅在本局有效，用于击杀赏金。 */
    private final Map<UUID, Integer> killStreaks = new HashMap<>();
    /** Opaque presentation ID. Do not expose queueRound or the pick token. */
    private UUID announcementRound = UUID.randomUUID();
    /** 十秒连续击杀窗口，与经济系统的连杀赏金独立。 */
    private record MultiKill(int count, long lastKillTick) { }
    private final Map<UUID, MultiKill> multiKills = new HashMap<>();
    /** 当局 K/D/A，按锁定席位保存。 */
    private final Map<UUID, Integer> matchKills = new HashMap<>();
    private final Map<UUID, Integer> matchDeaths = new HashMap<>();
    private MatchAssists assists = new MatchAssists();
    static final int SMALL_VEIN_CAPTURE_TICKS = 120;
    private static final int LARGE_VEIN_CAPTURE_TICKS = 200;
    private static final int SMALL_VEIN_RADIUS = 8;
    private static final int LARGE_VEIN_RADIUS = 12;
    private static final int SMALL_VEIN_EFFECT_RADIUS = 5;
    private static final int LARGE_VEIN_EFFECT_RADIUS = 10;

    private static final net.minecraft.resources.Identifier MOON_VEIN_BONUS =
            net.minecraft.resources.Identifier.parse("myriad:moon_vein_bonus");
    private static final net.minecraft.resources.Identifier FIRE_VEIN_BONUS =
            net.minecraft.resources.Identifier.parse("myriad:fire_vein_bonus");
    private static final net.minecraft.resources.Identifier WOOD_VEIN_PHYSICAL_BONUS =
            net.minecraft.resources.Identifier.parse("myriad:wood_vein_physical_bonus");
    private static final net.minecraft.resources.Identifier WOOD_VEIN_MAGIC_BONUS =
            net.minecraft.resources.Identifier.parse("myriad:wood_vein_magic_bonus");

    public enum SpiritAffinity {
        MOON(1, "moon"), FIRE(2, "fire"), WOOD(3, "wood");
        private final int slot;
        private final String id;
        SpiritAffinity(int slot, String id) { this.slot = slot; this.id = id; }
        public int slot() { return slot; }
        public String id() { return id; }
        public static SpiritAffinity bySlot(int slot) {
            for (SpiritAffinity affinity : values()) if (affinity.slot == slot) return affinity;
            return null;
        }
        public static SpiritAffinity byId(String id) {
            if (id == null) return null;
            for (SpiritAffinity affinity : values()) if (affinity.id.equalsIgnoreCase(id)) return affinity;
            return null;
        }
    }
    /** 已锁定的蛇形选角顺序，掉线时保留席位。 */
    private final List<UUID> pickOrder = new ArrayList<>();
    /** Admission order is retained even when draft order is shuffled or players disconnect. */
    private final List<UUID> queueRoster = new ArrayList<>();
    private final Map<UUID, String> queueNames = new HashMap<>();
    private final Map<UUID, String> preselected = new HashMap<>();
    private final Set<UUID> invalidatedPreselection = new HashSet<>();
    private UUID queueRound;
    private EarlyRemake earlyRemake = new EarlyRemake();
    private record OfflineStats(int level, int gold, long purchases) {}
    private record EconomySample(int minute, int players, double meanLevel, double meanEarnedGold, double meanPurchases) {}
    private final List<EconomySample> economySamples = new ArrayList<>();
    private final List<Long> crabKillTicks = new ArrayList<>();
    private long firstTowerTick = -1;
    private long crystalTick = -1;

    private void sampleEconomy(long now) {
        if (!tempo.isCherry()) return;
        long elapsed = now - matchStartTime;
        if (elapsed != 6000 && elapsed != 12000 && elapsed != 18000) return;
        int minute = (int) (elapsed / 1200);
        if (economySamples.stream().anyMatch(sample -> sample.minute() == minute)) return;
        for (ServerPlayer player : matchPlayers()) rememberPlayerStats(player);
        var roster = isQueuedMatch() ? queueRoster : factions.keySet();
        if (roster.isEmpty()) return;
        double levels = 0, gold = 0, purchases = 0;
        for (var id : roster) {
            OfflineStats stats = offlineStats.getOrDefault(id, new OfflineStats(1, 500, 0));
            levels += stats.level();
            gold += Math.max(500, stats.gold());
            purchases += stats.purchases();
        }
        int count = roster.size();
        var sample = new EconomySample(minute, count, levels/count, gold/count, purchases/count);
        economySamples.add(sample);
        com.myriad.Myriad.LOGGER.info("[cherry-tempo] round={} {}", queueRound, sample);
    }

    public void recordTowerFall(long time) {
        if (combatTempo().isCherry() && firstTowerTick < 0) firstTowerTick = time - matchStartTime;
        if (server!=null && com.myriad.game.ai.MatchControl.active()) MatchProgress.save(server);
    }

    public void recordCrabKill(long time) {
        if (combatTempo().isCherry()) crabKillTicks.add(time - matchStartTime);
    }

    public void crystalDestroyed(Faction winningSide, long time) {
        if (phase != Phase.PLAYING) return;
        if (combatTempo().isCherry()) crystalTick = time - matchStartTime;
        endMatch(winningSide);
    }

    private void logTempoResult(String outcome, long time) {
        if (tempo.isCherry()) com.myriad.Myriad.LOGGER.info(
                "[cherry-tempo] profile={} round={} players={} outcome={} ticks={} firstTower={} crabKills={} crystal={} samples={}",
                tempo, queueRound, factions.size(), outcome, time - matchStartTime, firstTowerTick, crabKillTicks, crystalTick, economySamples);
    }
    private final Map<UUID, OfflineStats> offlineStats = new HashMap<>();
    private List<UUID> legacyEconomySeats;
    private record PendingHeroReward(UUID receipt, int gold, int xp) {}
    @com.google.gson.annotations.SerializedName("pendingAssistRewards")
    private final Map<UUID, List<PendingHeroReward>> pendingHeroRewards = new HashMap<>();
    private long pickToken;
    private transient boolean checkDraftPool = true;
    private int pickIndex = 0;
    /** 当前选角名额的服务端绝对截止刻。 */
    private long pickDeadlineTick = -1;
    /** 全部选完后的开局倒计时截止游戏刻（-1 = 未开始倒计时） */
    private long pickCountdownEndTick = -1;
    /** 已被选择的角色（角色 id -> 玩家 UUID） */
    private final Map<String, UUID> charPicks = new HashMap<>();
    private static final int PICK_TICKS = 30 * 20;
    private static final int SCENE_TICKS = MatchScenePayload.SCENE_TICKS;
    private transient final MatchSequence sequence = new MatchSequence();
    private transient boolean shopOpened;
    private MatchReport report = new MatchReport();
    public MatchReport report() { return report; }
    private transient MinecraftServer server;
    private long matchEndTime = -1;
    private final Map<UUID, Double> heroDamage = new HashMap<>();
    /** 整局最终承伤（减伤后，包含模组护盾实际吸收）与实际受到治疗。 */
    private final Map<UUID, Double> damageTaken = new HashMap<>();
    private final Map<UUID, Double> healingReceived = new HashMap<>();
    private com.myriad.network.NetworkSetup.MatchResultsPayload pendingResults;
    // Keep the machine-readable difficulty separately from the localized Tab banner.
    private String endingAiSummary;

    public record RosterView(int humans, int ais, String lobbySummary, String banner,
            Map<UUID, com.myriad.network.NetworkSetup.MatchResultEntry> frozen) {}

    /** Result rows follow the original seat order. The alternating draft order is unrelated. */
    public RosterView rosterView() {
        if (phase == Phase.ENDED && pendingResults != null && !queueRoster.isEmpty()
                && queueRoster.size() == pendingResults.entries().size()) {
            var rows = new HashMap<UUID, com.myriad.network.NetworkSetup.MatchResultEntry>();
            int ais = 0;
            for (int i = 0; i < queueRoster.size(); i++) {
                var row = pendingResults.entries().get(i);
                rows.put(queueRoster.get(i), row);
                if (row.ai()) ais++;
            }
            String summary = ais == 0 ? "" : endingAiSummary == null ? "custom" : endingAiSummary;
            return new RosterView(rows.size() - ais, ais, summary, pendingResults.aiSummary(), Map.copyOf(rows));
        }
        if (phase != Phase.WAITING && com.myriad.game.ai.AiMatchRuntime.hasSeats()) {
            return new RosterView(com.myriad.game.ai.AiMatchRuntime.humanSeats().size(),
                    com.myriad.game.ai.AiMatchRuntime.aiSeats().size(),
                    com.myriad.game.lobby.AiLobbyManager.activeMatchAiSummary(), formatMatchAiBanner(), Map.of());
        }
        return new RosterView(participantCount(), 0, "", "", Map.of());
    }
    private boolean aiMatch = false;
    private final List<UUID> lockedHumanIds = new ArrayList<>();
    private final Set<UUID> pendingAiRestartReturn = new HashSet<>();
    private transient final Map<UUID, String> shownPicks = new HashMap<>();
    private transient final Set<UUID> coopEndVotes = new HashSet<>();
    private transient long aiPickReadyTick = -1L;
    private transient long allHumansOfflineSinceTick = -1L;
    private static final int ALL_HUMANS_OFFLINE_ABORT_TICKS = 60 * 20;

    public boolean isAiMatch() {
        return aiMatch || com.myriad.game.ai.AiMatchRuntime.hasAiSeats();
    }

    public static void abortRestoredAiMatch(com.google.gson.JsonElement value, MinecraftServer server) {
        GameManager fresh = new GameManager();
        fresh.setServer(server);
        if (value != null && value.isJsonObject()) {
            try {
                GameManager saved = MatchProgress.JSON.fromJson(value, GameManager.class);
                if (saved != null && saved.phase != Phase.WAITING) {
                    if (saved.lockedHumanIds != null && !saved.lockedHumanIds.isEmpty()) {
                        fresh.pendingAiRestartReturn.addAll(saved.lockedHumanIds);
                    } else if (saved.queueRoster != null) {
                        fresh.pendingAiRestartReturn.addAll(saved.queueRoster);
                    }
                    fresh.pendingRoundReset.addAll(fresh.pendingAiRestartReturn);
                }
            } catch (Exception ignored) {
            }
        }
        com.myriad.game.ai.AiMatchRuntime.cleanup(server);
        instance = fresh;
    }
    public void recordDamage(ServerPlayer attacker, net.minecraft.world.entity.LivingEntity target, float amount) {
        recordDamage(attacker,target,amount,null);
    }

    public void recordDamage(ServerPlayer attacker, net.minecraft.world.entity.LivingEntity target, float amount,
                             net.minecraft.world.entity.Entity direct) {
        if (phase == Phase.PLAYING && target instanceof ServerPlayer victim && amount > 0
                && countsForMatch(attacker) && countsForMatch(victim)) {
            report.hit(attacker,victim,amount,direct);
            heroDamage.merge(attacker.getUUID(), (double) amount, Double::sum);
            com.myriad.game.ai.AiMatchTelemetry.recordHeroHit(attacker, victim, amount);
        }
    }

    public void recordDamageTaken(ServerPlayer target, float amount) {
        if (phase == Phase.PLAYING && amount > 0 && countsForMatch(target)) {
            damageTaken.merge(target.getUUID(), (double) amount, Double::sum);
            report.taken(target.getUUID(),amount);
            if (trial != null) trial.interrupt(target);
        }
    }

    public void recordHealingReceived(ServerPlayer target, float amount) {
        if (phase == Phase.PLAYING && amount > 0 && countsForMatch(target))
            healingReceived.merge(target.getUUID(), (double) amount, Double::sum);
    }

    public static com.google.gson.JsonElement snapshot() {
        // A process restart aborts an unfinished duel. Persist the return obligation, never a fake lane game.
        if (Duels.active()) {
            var idle = new GameManager();
            idle.pendingRoundReset.addAll(instance.pendingRoundReset);
            for (var p : Duels.players()) if (!(p instanceof com.myriad.game.ai.AiHeroPlayer))
                idle.pendingRoundReset.add(p.getUUID());
            return MatchProgress.JSON.toJsonTree(idle);
        }
        if (instance != null && instance.server != null
                && (instance.phase == Phase.PLAYING || instance.phase == Phase.ENDED)) {
            for (ServerPlayer player : instance.matchPlayers()) {
                if (instance.factionOf(player) != null) instance.rememberPlayerStats(player);
            }
        }
        return MatchProgress.JSON.toJsonTree(instance);
    }
    public static void restore(com.google.gson.JsonElement value, MinecraftServer server) {
        var restored = MatchProgress.JSON.fromJson(value, GameManager.class);
        var object = value.getAsJsonObject();
        if (!object.has("tempo")) {
            restored.tempo = MatchTempo.STANDARD;
        } else if (restored.tempo == null) {
            throw new IllegalArgumentException("Unknown checkpoint match tempo");
        }
        if (restored.phase==Phase.PLAYING && (restored.tempo==MatchTempo.CLOUDFORGE_V1 || MatchArena.cloudforge())) {
            if (restored.tempo!=MatchTempo.CLOUDFORGE_V1 || !MatchArena.cloudforge() || restored.cloudforge==null
                    || !object.getAsJsonObject("cloudforge").has("terrain"))
                throw new IllegalStateException("Missing or mismatched Cloudforge round");
            restored.cloudforge.resume(MatchArena.arenaLevel(server));
        }
        // Active objectives and their opening deadline already belong to the saved round.
        // In particular, an edited vein layout must not clear occupied veins on restart.
        if (restored.phase == Phase.PLAYING) restored.server = server;
        else restored.setServer(server);
        instance = restored;
        if (restored.phase == Phase.PLAYING) restored.economyRoster();
    }

    public MinecraftServer serverForCheckpoint() { return server; }

    public boolean sameRoster(UUID match,List<com.myriad.game.ai.MatchSeat> seats) {
        return match!=null && match.equals(queueRound) && seats.size()==queueRoster.size()
                && seats.stream().map(com.myriad.game.ai.MatchSeat::playerId).toList().equals(queueRoster)
                && seats.stream().allMatch(s->s.matchId().equals(match) && s.faction()==factions.get(s.playerId())
                    && s.isHuman()==lockedHumanIds.contains(s.playerId()));
    }

    public void resumeAfterWait(long delta) {
        if (matchStartTime>=0) matchStartTime+=delta;
        if (pickDeadlineTick>=0) pickDeadlineTick+=delta;
        if (pickCountdownEndTick>=0) pickCountdownEndTick+=delta;
        if (spiritVeinAvailableAt>=0) spiritVeinAvailableAt+=delta;
        pickToken++;
        QueueLobby.notifyLobbyChanged();
    }

    public Phase getPhase() {
        return phase;
    }

    public Faction getWinner() {
        return winner;
    }

    public int getGuardianScore() {
        return guardianScore;
    }

    public int getDestructionScore() {
        return destructionScore;
    }

    /** 当前对局已经进行的 tick；不在对局中返回 -1。 */
    public long getMatchElapsedTicks(long gameTime) {
        return matchStartTime >= 0 && (phase == Phase.PLAYING || phase == Phase.ENDED)
                ? Math.max(0, (phase == Phase.ENDED && matchEndTime >= 0 ? matchEndTime : gameTime) - matchStartTime) : -1;
    }

    public long getMatchStartTime() {
        return phase == Phase.PLAYING ? matchStartTime : -1;
    }

    public Faction factionOf(ServerPlayer player) {
        if (com.myriad.game.intro.Trial.fighter(player) || TrainingMode.isEnabled(player)) {
            PlayerData data = PlayerDataProvider.get(player);
            if (data != null) return data.getFaction();
        }
        return factions.get(player.getUUID());
    }

    public boolean isParticipant(UUID id) {
        return phase != Phase.WAITING && factions.containsKey(id);
    }

    public int participantCount() {
        return phase == Phase.WAITING ? 0 : factions.size();
    }

    public boolean isQueuedMatch() { return !queueRoster.isEmpty(); }

    /** Roster and round identity only. Does not resolve arena terrain or read any chunks. */
    public boolean hasCurrentQueueSeat(ServerPlayer player) {
        return phase == Phase.PLAYING && queueRound != null && queueRoster.contains(player.getUUID())
                && factions.containsKey(player.getUUID()) && PlayerDataProvider.get(player).belongsToQueueRound(queueRound)
                && com.myriad.game.ai.AiMatchRuntime.isAuthoritativeInstance(server, player);
    }

    public long queuePickToken() { return pickToken; }
    public String queuePreselected(UUID id) { return preselected.getOrDefault(id, ""); }
    public String queueShownPick(UUID id) { return shownPicks.getOrDefault(id, ""); }

    /** Viewer-filtered team highlight: visible only to same-faction participants prior to lock. */
    public String queueShownPickForViewer(UUID seatId, UUID viewerId) {
        if (seatId == null || viewerId == null || !isQueuedMatch() || phase != Phase.PICKING) return "";
        if (!isParticipant(viewerId) || !queuePickedRole(seatId).isEmpty()) return "";
        Faction seatFaction = factions.get(seatId);
        Faction viewerFaction = factions.get(viewerId);
        if (seatFaction == null || seatFaction != viewerFaction) return "";
        return shownPicks.getOrDefault(seatId, "");
    }

    /** Active team-only highlight for both queued modes; empty role withdraws highlight. */
    public boolean queueShowPick(ServerPlayer player, String role) {
        if (player == null || !isQueuedMatch() || phase != Phase.PICKING || currentPicker() == null
                || !isParticipant(player.getUUID())
                || charPicks.containsValue(player.getUUID())) {
            return false;
        }
        UUID id = player.getUUID();
        if (role == null || role.isBlank()) {
            shownPicks.remove(id);
            QueueLobby.notifyLobbyChanged();
            return true;
        }
        CharacterType type = CharacterType.byId(role);
        if (type == null || charPicks.containsKey(type.getId())) return false;
        shownPicks.put(id, type.getId());
        QueueLobby.notifyLobbyChanged();
        return true;
    }

    /** True iff locked humans are all on one side and opponents are 100% AI (temporary DC never converts PvP to coop). */
    public boolean isCoopAiMatch() {
        if (Duels.active()) return false;
        if (!isAiMatch() || (phase != Phase.PICKING && phase != Phase.PLAYING)) return false;
        var humans = com.myriad.game.ai.AiMatchRuntime.humanSeats();
        if (humans.isEmpty()) return false;
        Faction first = humans.getFirst().faction();
        for (var seat : humans) {
            if (seat.faction() != first) return false;
        }
        return true;
    }

    public int coopEndVoteCount() {
        return coopEndVotes.size();
    }

    public int coopEndOnlineHumanCount() {
        if (server == null || !isCoopAiMatch()) return 0;
        int n = 0;
        for (var seat : com.myriad.game.ai.AiMatchRuntime.humanSeats()) {
            if (server.getPlayerList().getPlayer(seat.playerId()) != null) n++;
        }
        return n;
    }

    public boolean requestCoopEnd(ServerPlayer player) {
        if (player == null || server == null || !isCoopAiMatch()
                || player instanceof com.myriad.game.ai.AiHeroPlayer
                || server.getPlayerList().getPlayer(player.getUUID()) != player
                || !isParticipant(player.getUUID())) {
            return false;
        }
        coopEndVotes.add(player.getUUID());
        QueueLobby.notifyLobbyChanged();
        checkCoopUnanimousEnd();
        return true;
    }

    private void checkCoopUnanimousEnd() {
        if (server == null || !isCoopAiMatch()) return;
        List<UUID> onlineHumans = new ArrayList<>();
        for (var seat : com.myriad.game.ai.AiMatchRuntime.humanSeats()) {
            if (server.getPlayerList().getPlayer(seat.playerId()) != null) {
                onlineHumans.add(seat.playerId());
            }
        }
        if (onlineHumans.isEmpty()) return;
        for (UUID id : onlineHumans) {
            if (!coopEndVotes.contains(id)) return;
        }
        finishNoFaultEnd("message.myriad.coop_early_end");
    }

    public void finishNoFaultEnd(String reasonKey) {
        if (server == null || phase == Phase.WAITING) return;
        logTempoResult("no_fault_end", server.overworld().getGameTime());
        List<ServerPlayer> humans = humanMatchPlayers();
        broadcast(Component.translatable(reasonKey));
        resetToLobby(server, true);
        for (var player : humans) {
            QueueLobby.sync(player);
            com.myriad.network.Packets.sendToPlayer(player, new com.myriad.network.payload.RemadePayload());
        }
    }

    private boolean checkAllHumansOfflineTimeout(long now) {
        if (server == null || !isAiMatch() || (phase != Phase.PICKING && phase != Phase.PLAYING)) {
            allHumansOfflineSinceTick = -1L;
            return false;
        }
        var humanSeats = com.myriad.game.ai.AiMatchRuntime.humanSeats();
        if (humanSeats.isEmpty()) {
            // 6-AI spectator/exhibition match: keep running while any viewer is online.
            if (!com.myriad.integration.RealmSession.onlineParticipants(server).isEmpty()) {
                allHumansOfflineSinceTick = -1L;
                return false;
            }
        }
        boolean anyOnline = false;
        for (var seat : humanSeats) {
            if (server.getPlayerList().getPlayer(seat.playerId()) != null) {
                anyOnline = true;
                break;
            }
        }
        if (anyOnline) {
            allHumansOfflineSinceTick = -1L;
            return false;
        }
        if (allHumansOfflineSinceTick < 0L) {
            allHumansOfflineSinceTick = now;
            return false;
        }
        if (now - allHumansOfflineSinceTick > ALL_HUMANS_OFFLINE_ABORT_TICKS) {
            finishNoFaultEnd("message.myriad.ai_match.all_offline_abort");
            return true;
        }
        return false;
    }
    public int assistsOf(UUID id) { return assists.total(id); }
    public int heroDamageOf(UUID id) { return (int) Math.round(heroDamage.getOrDefault(id, 0.0)); }
    public int damageTakenOf(UUID id) { return (int) Math.round(damageTaken.getOrDefault(id, 0.0)); }
    public int healingReceivedOf(UUID id) { return (int) Math.round(healingReceived.getOrDefault(id, 0.0)); }
    public long firstTowerTick() { return firstTowerTick; }
    public long crystalTick() { return crystalTick; }
    public int crabKillCount() { return crabKillTicks.size(); }

    public UUID queueCurrentPicker() { return currentPicker(); }
    public List<UUID> queuePickOrder() { return List.copyOf(pickOrder); }
    public String queuePickedRole(UUID id) {
        for (var pick : charPicks.entrySet()) if (pick.getValue().equals(id)) return pick.getKey();
        return "";
    }
    public String queueName(UUID id) { return queueNames.getOrDefault(id, ""); }
    public Faction queueFaction(UUID id) { return factions.get(id); }
    public long queueDeadline() { return currentPicker() == null ? -1 : pickDeadlineTick; }
    public long queuePreparationDeadline() { return pickCountdownEndTick; }

    // The locked roster includes disconnected players. Rejoining cannot move either boundary.
    public long preparationOpensAt() {
        return pickCountdownEndTick - MatchScenePayload.shopTicks(factions.size());
    }

    public EarlyRemake.View remakeView() {
        return phase == Phase.PLAYING && isQueuedMatch() ? earlyRemake.view() : EarlyRemake.View.NONE;
    }

    public boolean hasAiParticipants() {
        return com.myriad.game.ai.AiMatchRuntime.hasAiSeats();
    }

    public com.myriad.game.ai.MatchSeat seat(UUID id) {
        return com.myriad.game.ai.AiMatchRuntime.seat(id);
    }

    public List<com.myriad.game.ai.MatchSeat> seats() {
        return com.myriad.game.ai.AiMatchRuntime.seats();
    }

    public ServerPlayer participantPlayer(UUID id) {
        return com.myriad.game.ai.AiMatchRuntime.resolveHero(server, id);
    }

    private Map<UUID, Faction> humanFactionsForRemake() {
        if (!com.myriad.game.ai.AiMatchRuntime.hasAiSeats()) {
            return factions;
        }
        Map<UUID, Faction> humans = new HashMap<>();
        for (var entry : factions.entrySet()) {
            var seat = com.myriad.game.ai.AiMatchRuntime.seat(entry.getKey());
            if (seat == null || seat.isHuman()) {
                humans.put(entry.getKey(), entry.getValue());
            }
        }
        return humans;
    }

    /** Rebuild the online snapshot on the server thread, including immediately before accepting a request. */
    public void idleSince(UUID id,long tick) { earlyRemake.disconnect(id,tick,matchStartTime); }
    private boolean refreshRemake(long now) {
        if (!isQueuedMatch() || phase != Phase.PLAYING) return false;
        var previous = earlyRemake.view();
        var current = earlyRemake.evaluate(queueRound, now, matchStartTime, humanFactionsForRemake(),
                id -> server.getPlayerList().getPlayer(id) != null && !com.myriad.game.ai.MatchControl.absent(id),
                !matchKills.isEmpty() || LaneSystem.hasDestroyedTower(matchStartTime));
        if (current.automatic()) {
            finishRemake();
            return true;
        }
        if (!previous.equals(current)) {
            QueueLobby.remakeChanged();
            if (previous.active() && (!current.active() || !previous.offerId().isEmpty()
                    && !previous.offerId().equals(current.offerId())))
                broadcast(Component.translatable("lobby.myriad.remake.cancelled"));
        }
        return false;
    }

    public void requestRemake(ServerPlayer player, String offerId, long queueToken) {
        if (phase != Phase.PLAYING || !isQueuedMatch() || !isParticipant(player.getUUID())
                || player instanceof com.myriad.game.ai.AiHeroPlayer
                || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        if (com.myriad.game.ai.MatchControl.absent(player.getUUID()) || com.myriad.game.ai.MatchControl.allAbsent() || refreshRemake(server.overworld().getGameTime())) return;
        var view = earlyRemake.view();
        if (!offerId.isEmpty() && offerId.equals(view.offerId()) && queueFaction(player.getUUID()) == view.side()
                && QueueLobby.snapshot(player).queueToken() == queueToken) finishRemake();
    }

    private void finishRemake() {
        logTempoResult("remake", server.overworld().getGameTime());
        List<ServerPlayer> humans = humanMatchPlayers();
        broadcast(Component.translatable("lobby.myriad.remake.passed"));
        resetToLobby(server, true);
        for (var player : humans) {
            QueueLobby.sync(player);
            com.myriad.network.Packets.sendToPlayer(player, new com.myriad.network.payload.RemadePayload());
        }
    }

    /** Aborts a match with no win/loss/penalty when an AI seat remains stalled past the recovery window. */
    public void abortAiMatchDueToFault(MinecraftServer server, com.myriad.game.ai.MatchSeat faultSeat, String reason) {
        if (server == null || phase == Phase.WAITING) return;
        this.server = server;
        logTempoResult("ai_fault_abort:" + reason, server.overworld().getGameTime());
        List<ServerPlayer> humans = humanMatchPlayers();
        Component notice = Component.translatable("message.myriad.ai_fault_abort",
                faultSeat == null ? "AI" : faultSeat.displayName());
        for (ServerPlayer human : humans) {
            MatchMessages.send(human, MatchMessages.Tone.WARNING, notice);
        }
        pendingResults = null;
        resetToLobby(server, true);
        for (ServerPlayer human : humans) {
            QueueLobby.sync(human);
            com.myriad.network.Packets.sendToPlayer(human, new com.myriad.network.payload.RemadePayload());
        }
    }

    public boolean isMatchHero(ServerPlayer player) {
        return ModState.isActiveFor(player) && phase == Phase.PLAYING
                && MatchArena.isArenaLevel(player.level())
                && isParticipant(player.getUUID()) && !TrainingMode.isEnabled(player)
                && com.myriad.game.ai.AiMatchRuntime.isAuthoritativeInstance(server, player)
                && com.myriad.character.FirstGroupSkills.active(PlayerDataProvider.get(player).getCharacterId());
    }

    private boolean countsForMatch(ServerPlayer player) {
        if (player == null) return false;
        if (Duels.active()) return Duels.fighting() && Duels.participant(player.getUUID());
        if (player instanceof com.myriad.game.ai.AiHeroPlayer ai) {
            // The outro still owns the actor's pose, but no longer accepts its actions.
            return factions.containsKey(ai.getUUID()) && (phase == Phase.ENDED
                    ? com.myriad.game.ai.AiMatchRuntime.isRegisteredAi(ai) && ai.matchId().equals(queueRound)
                    : com.myriad.game.ai.AiMatchRuntime.isRegisteredAiForCurrentMatch(ai));
        }
        if (com.myriad.integration.RealmSession.isManaged()
                && !com.myriad.integration.RealmSession.isMember(player.getUUID())) {
            return false;
        }
        return isQueuedMatch() ? factions.containsKey(player.getUUID()) : !TrainingGround.isTraining(player);
    }

    private List<ServerPlayer> humanMatchPlayers() {
        if (server == null) return List.of();
        return server.getPlayerList().getPlayers().stream().filter(this::countsForMatch).toList();
    }

    private List<ServerPlayer> matchPlayers() {
        if (server == null) return List.of();
        List<ServerPlayer> result = new ArrayList<>(humanMatchPlayers());
        for (var ai : com.myriad.game.ai.AiMatchRuntime.aiPlayers()) {
            if (!ai.isRemoved() && !ai.hasDisconnected() && countsForMatch(ai)) {
                result.add(ai);
            }
        }
        return result;
    }

    private List<UUID> economyRoster() {
        if (isQueuedMatch()) return queueRoster;
        // Older world checkpoints did not have a queue roster.
        if (legacyEconomySeats == null) legacyEconomySeats = factions.keySet().stream().sorted().toList();
        return legacyEconomySeats;
    }

    public double farmBonus(ServerPlayer player, boolean xp) {
        Faction side = factions.get(player.getUUID());
        if (side == null || server == null) return 0;
        var roster = economyRoster();
        if (!roster.contains(player.getUUID())) return 0;
        int ownSeats = 0, enemySeats = 0;
        double ownIncome = 0, enemyIncome = 0, enemyLevels = 0;
        for (UUID id : roster) {
            Faction team = factions.get(id);
            if (team == null) continue;
            ServerPlayer online = participantPlayer(id);
            PlayerData data = online == null ? null : PlayerDataProvider.get(online);
            OfflineStats saved = offlineStats.get(id);
            int income = data != null && data.getCharacterId() != null ? data.getMatchGoldEarned()
                    : saved == null ? PlayerData.OPENING_PURSE_GOLD : saved.gold();
            int level = data != null && data.getCharacterId() != null ? data.getLevel() : saved == null ? 1 : saved.level();
            if (team == side) {
                ownSeats++;
                ownIncome += income;
            } else {
                enemySeats++;
                enemyIncome += income;
                enemyLevels += level;
            }
        }
        if (ownSeats == 0 || enemySeats == 0) return 0;
        return xp ? MatchBalance.xpCatchUp(PlayerDataProvider.get(player).getLevel(), enemyLevels / enemySeats)
                : MatchBalance.goldCatchUp(ownIncome / ownSeats, enemyIncome / enemySeats);
    }

    public MatchAssists assists() { return assists; }
    public int killsOf(UUID id) { return matchKills.getOrDefault(id, 0); }
    public int killsOf(ServerPlayer player) { return killsOf(player.getUUID()); }
    public int deathsOf(UUID id) { return matchDeaths.getOrDefault(id, 0); }
    public int deathsOf(ServerPlayer player) { return deathsOf(player.getUUID()); }

    /** 记录服务器引用，供广播使用 */
    public void setServer(MinecraftServer server) {
        this.server = server;
        loadSpiritVeinSpawns();
    }

    public void reloadArenaObjectives() {
        resetMatchObjectives();
        loadSpiritVeinSpawns();
    }

    /** The duel owns all transitions and deadlines, but uses the normal team and combat lookups. */
    public void beginDuel(MinecraftServer server) {
        if (phase != Phase.WAITING || !Duels.active()) throw new IllegalStateException("Match slot occupied");
        this.server = server;
        factions.clear();
        heroDamage.clear(); damageTaken.clear(); healingReceived.clear();
        phase = Phase.PLAYING;
        matchStartTime = server.overworld().getGameTime();
    }

    public void duelFaction(ServerPlayer player, Faction faction) {
        if (!Duels.participant(player.getUUID())) throw new IllegalStateException("No duel seat");
        factions.put(player.getUUID(), faction);
        pendingRoundReset.remove(player.getUUID());
        PlayerDataProvider.get(player).setFaction(faction);
        com.myriad.player.PlayerNames.refresh(player);
    }

    public void deferDuelReset(UUID id) { pendingRoundReset.add(id); }

    public void finishDuel() {
        factions.clear();
        heroDamage.clear(); damageTaken.clear(); healingReceived.clear();
        matchStartTime = -1;
        phase = Phase.WAITING;
    }

    public void onPlayerJoin(ServerPlayer player) {
        if (phase == Phase.PLAYING && isQueuedMatch() && isParticipant(player.getUUID())
                && !com.myriad.game.ai.MatchControl.absent(player.getUUID()))
            earlyRemake.reconnect(player.getUUID());
        if (pendingAiRestartReturn.remove(player.getUUID())) {
            pendingRoundReset.remove(player.getUUID());
            if (ModState.isActiveFor(player)) {
                com.myriad.player.PlayerLifecycleSystem.resetForHostSession(player);
                player.setGameMode(GameType.ADVENTURE);
                LobbySystem.teleportToLobby(player);
            } else {
                PlayerDataProvider.set(player, new PlayerData());
            }
            player.sendSystemMessage(Component.translatable("message.myriad.ai_match.aborted_restart"));
            return;
        }
        if (pendingRoundReset.remove(player.getUUID())) {
            if (ModState.isActiveFor(player)) {
                com.myriad.player.PlayerLifecycleSystem.resetForHostSession(player);
                player.setGameMode(GameType.ADVENTURE);
                LobbySystem.teleportToLobby(player);
            } else {
                // VanillaSession has already restored the vanilla inventory and game mode.
                PlayerDataProvider.set(player, new PlayerData());
            }
        }
        if (Duels.active()) return;
        if (ModState.isActiveFor(player) && phase == Phase.WAITING) GuideBook.removeLegacy(player);
        Faction faction = factions.get(player.getUUID());
        if (TrainingGround.isTraining(player)
                || (com.myriad.integration.RealmSession.isManaged()
                    && !com.myriad.integration.RealmSession.isMember(player.getUUID()))
                || (isQueuedMatch() && faction == null)) return;
        if (faction == null && phase == Phase.PLAYING) {
            // 对局中途加入：补人数较少的阵营。
            long guardianCount = factions.values().stream().filter(f -> f == Faction.GUARDIAN).count();
            long destructionCount = factions.values().stream().filter(f -> f == Faction.DESTRUCTION).count();
            if (Math.min(guardianCount, destructionCount) >= MatchArena.active().teamSize) {
                PlayerDataProvider.get(player).setFaction(null);
                player.setGameMode(GameType.SPECTATOR);
                LobbySystem.teleportToLobby(player);
                player.sendSystemMessage(Component.translatable("message.myriad.arena_full"));
                return;
            }
            faction = guardianCount <= destructionCount ? Faction.GUARDIAN : Faction.DESTRUCTION;
            assign(player, faction);
            PlayerDataProvider.get(player).grantOpeningPurse();
            player.setGameMode(GameType.ADVENTURE);
            // 中途加入：清空背包其余物品，仅保留初始武器
            com.myriad.player.InitialLoadout.resetInitialInventory(player);
        }
        PlayerData data = PlayerDataProvider.get(player);
        if (data != null && faction != null) {
            if (isQueuedMatch()) {
                // A world checkpoint and the separate player save can come from adjacent autosaves.
                // Reconcile the authoritative reservation and keep the purse receipt beside the wallet.
                String locked = queuePickedRole(player.getUUID());
                String savedRole = data.getCharacterId();
                boolean wrongRole = savedRole != null && !savedRole.equals(locked);
                if (!data.belongsToQueueRound(queueRound) || wrongRole
                        || phase == Phase.PICKING && pickCountdownEndTick < 0 && data.openingPurseClaimed()) {
                    data = resetQueuePlayer(player, faction);
                    pendingPreparationBase.add(player.getUUID());
                }
                data.setFaction(faction);
                if (!locked.isEmpty() && !locked.equals(data.getCharacterId())) applyPick(player, CharacterType.byId(locked));
                if (phase == Phase.PLAYING) {
                    data.grantOpeningPurse();
                    if (ModState.isActiveFor(player)) claimOfflineHeroRewards(player, data);
                }
            }
            data.setFaction(faction);
            com.myriad.player.PlayerNames.refresh(player);
            if (invalidatedPreselection.remove(player.getUUID())) notifyPreselectionTaken(player);
            if ((phase == Phase.PLAYING || phase == Phase.PICKING && pickCountdownEndTick >= 0)
                    && pendingPreparationBase.remove(player.getUUID())) {
                LaneSystem.teleportPlayersToBases(MatchArena.arenaLevel(server), List.of(player));
                player.setGameMode(GameType.ADVENTURE);
                // An offline participant also missed finishPicking's starting purse.
                if (phase == Phase.PLAYING && !isQueuedMatch()) data.grantOpeningPurse();
            }
        }
        if (faction != null && restrictsCombat(player)) {
            long now = server.overworld().getGameTime();
            sequence.enter(player, faction, phase == Phase.ENDED);
            sequence.enforce(player, MatchArena.arenaLevel(server), shoppingAt(now), phase == Phase.ENDED);
            if (shoppingAt(now)) MatchSequence.openShop(player);
            syncScene(player, now);
        }
        // Connection-local pick state is empty after reconnect; resend without restarting the countdown.
        if (phase == Phase.PICKING) broadcastPickState();
        if (phase == Phase.PLAYING && faction != null && ModState.isActiveFor(player)) {
            com.myriad.network.Packets.sendToPlayer(player, matchStarted(true));
        }
    }

    private void rememberPlayerStats(ServerPlayer player) {
        PlayerData data = PlayerDataProvider.get(player);
        offlineStats.put(player.getUUID(), new OfflineStats(data.getLevel(), data.getMatchGoldEarned(),
                com.myriad.character.FirstGroupGrowth.ATTRIBUTES.stream().mapToLong(data::firstGroupAttribute).sum()));
    }

    public static String formatAiSeatTag(com.myriad.game.ai.MatchSeat seat) {
        if (seat == null || !seat.isAi()) return "";
        String diff = Component.translatable("lobby.myriad.ai.diff." + seat.difficulty().id()).getString();
        var a = seat.statAssist();
        if (a != null && !a.isDefault()) {
            return diff + " " + a.damagePercent() + "/" + a.tankinessPercent() + "/" + a.incomePercent() + "/" + a.xpPercent() + "%";
        }
        return diff;
    }

    public static String formatMatchAiBanner() {
        var aiSeats = com.myriad.game.ai.AiMatchRuntime.aiSeats();
        if (aiSeats.isEmpty()) return "";
        var firstDiff = aiSeats.getFirst().difficulty();
        boolean mixed = false;
        boolean hasAssist = false;
        for (var seat : aiSeats) {
            if (seat.difficulty() != firstDiff) mixed = true;
            if (!seat.statAssist().isDefault()) hasAssist = true;
        }
        String diffText = mixed
                ? Component.translatable("lobby.myriad.ai.diff.custom").getString()
                : Component.translatable("lobby.myriad.ai.diff." + firstDiff.id()).getString();
        String base = Component.translatable("lobby.myriad.ai.match_banner", diffText).getString();
        if (hasAssist) {
            base = base + " · " + Component.translatable("lobby.myriad.ai.match_banner_assist").getString();
        }
        return base;
    }

    public void onPlayerQuit(ServerPlayer player) {
        // Invalidate offered frames before any reconnect, even if both hooks run in one tick.
        com.myriad.network.RealmWire.disconnect(player);
        if (trial!=null) trial.disconnect(player);
        if (sky!=null && participantPlayer(player.getUUID())==player) sky.disconnect(player);
        coopEndVotes.remove(player.getUUID());
        if (phase == Phase.PLAYING && isParticipant(player.getUUID())) {
            rememberPlayerStats(player);
            if (isQueuedMatch())
                earlyRemake.disconnect(player.getUUID(), server.overworld().getGameTime(), matchStartTime);
        }
        // Keep the player's faction, character reservation and K/D for reconnecting.
        if (phase == Phase.WAITING) factions.remove(player.getUUID());
    }

    /** Lock exactly the admitted players. All validation precedes leaving training or resetting a player. */
    public boolean startQueuedMatch(MinecraftServer server, List<ServerPlayer> players) {
        MatchArena.Mode mode = MatchArena.active();
        int count = players.size();
        if (phase != Phase.WAITING || !ModState.isEnabled()
                || count < 2 || count % 2 != 0 || count > mode.teamSize * 2
                || mode == MatchArena.Mode.RIFT && count != mode.teamSize * 2) return false;
        Set<UUID> ids = new HashSet<>();
        for (ServerPlayer player : players) {
            if (player == null || server.getPlayerList().getPlayer(player.getUUID()) != player
                    || !ids.add(player.getUUID())) return false;
        }
        if (CharacterType.playableValues().length < count) {
            for (ServerPlayer player : players) player.sendSystemMessage(Component.translatable("message.myriad.queue_role_pool"));
            return false;
        }

        var shuffled = com.myriad.game.lobby.PartyLobby.shuffledTeams(players);
        if (shuffled.size() != count || !MatchArena.refreshReadiness(server)) return false;
        this.server = server;
        queueRound = UUID.randomUUID();
        aiMatch = false;
        lockedHumanIds.clear();
        for (ServerPlayer sp : players) lockedHumanIds.add(sp.getUUID());
        if (mode == MatchArena.Mode.DUEL) MonsterManager.resetArenaRuntime(server);
        else MonsterManager.reloadArena(server);
        var arena = MatchArena.arenaLevel(server);
        if (arena != null) JiarenManager.clearGenerated(arena);
        for (ServerPlayer player : players) {
            TrainingGround.leaveForMatch(player);
            queueRoster.add(player.getUUID());
            queueNames.put(player.getUUID(), player.getName().getString());
        }
        factions.clear();
        List<com.myriad.game.ai.MatchSeat> registeredSeats = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ServerPlayer sp = shuffled.get(i);
            Faction side = i < count / 2 ? Faction.GUARDIAN : Faction.DESTRUCTION;
            assign(sp, side);
            registeredSeats.add(new com.myriad.game.ai.MatchSeat(
                    queueRound, i, com.myriad.game.ai.ParticipantType.HUMAN,
                    sp.getUUID(), sp.getGameProfile().name(), sp.getName().getString(),
                    side, "", null, com.myriad.game.ai.AiStatAssist.NONE));
        }
        com.myriad.game.ai.AiMatchRuntime.registerSeats(queueRound, registeredSeats);
        guardianScore = 0;
        destructionScore = 0;
        winner = null;
        realmfallRequested = false;
        resetMatchObjectives();
        beginPicking(server);
        return true;
    }

    /**
     * Authoritative entry point for admitting a 3v3 Cherry Rift match containing clientless AI seats.
     * Validates arena mode, seat count, faction balance, human online identity, UUID uniqueness,
     * and server-bounded AI stat assists before mutating any state or leaving training.
     */
    public boolean startSeatedMatch(MinecraftServer server, List<ServerPlayer> humans,
            List<com.myriad.game.ai.MatchSeat.Spec> seatSpecs) {
        return startSeatedMatch(server, humans, seatSpecs, false, "");
    }

    public boolean startSeatedMatch(MinecraftServer server, List<ServerPlayer> humans,
            List<com.myriad.game.ai.MatchSeat.Spec> seatSpecs, boolean realmfall) {
        return startSeatedMatch(server, humans, seatSpecs, realmfall, "");
    }

    public boolean startSeatedMatch(MinecraftServer server, List<ServerPlayer> humans,
            List<com.myriad.game.ai.MatchSeat.Spec> seatSpecs, boolean realmfall, String realmfallWorld) {
        if (server == null || humans == null || seatSpecs == null) return false;
        MatchArena.Mode mode = MatchArena.active();
        if (phase != Phase.WAITING || !ModState.isEnabled() || mode != MatchArena.Mode.DUEL) return false;
        int total = seatSpecs.size();
        if (total<2 || total>mode.teamSize*2 || total%2!=0) return false;

        Map<UUID, ServerPlayer> onlineHumans = new HashMap<>();
        for (ServerPlayer human : humans) {
            if (human == null || human instanceof com.myriad.game.ai.AiHeroPlayer
                    || server.getPlayerList().getPlayer(human.getUUID()) != human
                    || onlineHumans.put(human.getUUID(), human) != null) {
                return false;
            }
            if (com.myriad.integration.RealmSession.isManaged()
                    && !com.myriad.integration.RealmSession.isMember(human.getUUID())) {
                return false;
            }
        }

        int guardianCount = 0;
        int destructionCount = 0;
        int humanSeatCount = 0;
        int aiSeatCount = 0;
        Set<UUID> reservedIds = new HashSet<>();
        for (var spec : seatSpecs) {
            if (spec == null || spec.type() == null || spec.faction() == null) return false;
            var assistCheck = com.myriad.game.ai.AiStatAssist.validateForSeat(spec.type(), spec.statAssist());
            if (!assistCheck.valid()) return false;
            if (spec.faction() == Faction.GUARDIAN) guardianCount++;
            else destructionCount++;
            if (spec.type() == com.myriad.game.ai.ParticipantType.HUMAN) {
                if (spec.playerId() == null || !onlineHumans.containsKey(spec.playerId())
                        || !reservedIds.add(spec.playerId())) {
                    return false;
                }
                humanSeatCount++;
            } else {
                if (spec.playerId() != null
                        && (com.myriad.game.ai.AiMatchRuntime.isUuidOccupied(server, spec.playerId(), reservedIds)
                            || !reservedIds.add(spec.playerId()))) {
                    return false;
                }
                aiSeatCount++;
            }
        }
        if (guardianCount != total/2 || destructionCount != total/2
                || humanSeatCount != onlineHumans.size()) {
            return false;
        }
        if (CharacterType.playableValues().length < total) {
            for (ServerPlayer human : humans) {
                human.sendSystemMessage(Component.translatable("message.myriad.queue_role_pool"));
            }
            return false;
        }
        if (!MatchArena.refreshReadiness(server)) return false;

        UUID roundId = UUID.randomUUID();
        List<com.myriad.game.ai.MatchSeat> builtSeats = new ArrayList<>(total);
        int aiOrder = 0;
        for (int i = 0; i < total; i++) {
            var spec = seatSpecs.get(i);
            if (spec.type() == com.myriad.game.ai.ParticipantType.HUMAN) {
                ServerPlayer human = onlineHumans.get(spec.playerId());
                builtSeats.add(new com.myriad.game.ai.MatchSeat(
                        roundId, i, com.myriad.game.ai.ParticipantType.HUMAN,
                        human.getUUID(), human.getGameProfile().name(), human.getName().getString(),
                        spec.faction(), "", null, com.myriad.game.ai.AiStatAssist.NONE));
            } else {
                aiOrder++;
                UUID aiId = spec.playerId() != null
                        ? spec.playerId()
                        : com.myriad.game.ai.AiMatchRuntime.generateUniqueAiUuid(server, reservedIds);
                reservedIds.add(aiId);
                String profileName = com.myriad.game.ai.AiMatchRuntime.uniqueAiProfileName(roundId, i);
                String displayName = spec.displayName() == null || spec.displayName().isBlank()
                        ? com.myriad.game.ai.AiMatchRuntime.unlockedAiDisplayName(aiOrder)
                        : spec.displayName();
                builtSeats.add(new com.myriad.game.ai.MatchSeat(
                        roundId, i, com.myriad.game.ai.ParticipantType.AI,
                        aiId, profileName, displayName, spec.faction(), "",
                        spec.difficulty() == null ? com.myriad.game.ai.AiDifficulty.DEFAULT : spec.difficulty(),
                        spec.statAssist() == null ? com.myriad.game.ai.AiStatAssist.NONE : spec.statAssist(),
                        spec.pinnedCharacterId()));
            }
        }

        // All validation passed; commit atomically.
        this.server = server;
        queueRound = roundId;
        aiMatch = aiSeatCount>0;
        lockedHumanIds.clear();
        for (ServerPlayer sp : humans) lockedHumanIds.add(sp.getUUID());
        MonsterManager.resetArenaRuntime(server);
        var arena = MatchArena.arenaLevel(server);
        if (arena != null) JiarenManager.clearGenerated(arena);
        for (ServerPlayer human : humans) {
            TrainingGround.leaveForMatch(human);
        }
        factions.clear();
        queueRoster.clear();
        queueNames.clear();
        com.myriad.game.ai.AiMatchRuntime.registerSeats(roundId, builtSeats);
        for (var seat : builtSeats) {
            queueRoster.add(seat.playerId());
            queueNames.put(seat.playerId(), seat.displayName());
            if (seat.isHuman()) {
                assign(onlineHumans.get(seat.playerId()), seat.faction());
            } else {
                factions.put(seat.playerId(), seat.faction());
            }
        }
        guardianScore = 0;
        destructionScore = 0;
        winner = null;
        realmfallRequested = realmfall;
        realmfallWorldRequested = realmfall && realmfallWorld != null ? realmfallWorld : "";
        resetMatchObjectives();
        beginPicking(server);
        return true;
    }

    /** Locks a character for the active AI seat whose turn it currently is during PICKING. */
    public boolean lockAiPick(UUID seatId, CharacterType type) {
        if (phase != Phase.PICKING || seatId == null || type == null) return false;
        var seat = com.myriad.game.ai.AiMatchRuntime.seat(seatId);
        if (seat == null || !seat.isAi() || !seatId.equals(currentPicker())) return false;
        if (factions.get(seatId) == null || charPicks.containsKey(type.getId())) return false;
        completePick(seatId, null, type, false);
        return true;
    }

    private void assign(ServerPlayer player, Faction faction) {
        factions.put(player.getUUID(), faction);
        PlayerData data = PlayerDataProvider.get(player);
        com.myriad.Myriad.LOGGER.info("[match] assign {}@{} -> {} (cap={})",
                player.getName().getString(), System.identityHashCode(player), faction, data != null);
        if (data != null) {
            data.setFaction(faction);
            com.myriad.Myriad.LOGGER.info("[match] assign done, readback={}", data.getFaction());
        }
        player.sendSystemMessage(Component.translatable("message.myriad.team_assigned", faction.displayName()));
        com.myriad.player.PlayerNames.refresh(player);
    }

    private void beginPicking(MinecraftServer server) {
        this.server = server;
        TrainingMode.setEnabled(false);
        for (ServerPlayer player : matchPlayers()) resetQueuePlayer(player, factions.get(player.getUUID()));
        pickOrder.clear();
        pendingPreparationBase.clear();
        boolean guardianFirst = MatchArena.active() == MatchArena.Mode.DUEL;
        List<UUID> first = new ArrayList<>();
        List<UUID> second = new ArrayList<>();
        Faction openingSide = guardianFirst ? Faction.GUARDIAN : Faction.DESTRUCTION;
        // All seats are online at admission. For 5v5, retain their connection order within
        // each faction. The resulting pickOrder then owns the seats across disconnects and saves.
        List<UUID> teamOrder = guardianFirst ? queueRoster : matchPlayers().stream().map(ServerPlayer::getUUID).toList();
        for (UUID id : teamOrder) {
            Faction faction = factions.get(id);
            if (faction == openingSide) first.add(id);
            else if (faction != null) second.add(id);
        }
        if (guardianFirst) {
            Collections.shuffle(first);
            Collections.shuffle(second);
            // Stable partition preserves the independently shuffled order within each group.
            var humans = new HashSet<>(lockedHumanIds);
            first.sort(java.util.Comparator.comparing(id -> !humans.contains(id)));
            second.sort(java.util.Comparator.comparing(id -> !humans.contains(id)));
        }
        passed.clear();
        shownPicks.clear();
        coopEndVotes.clear();
        aiPickReadyTick = -1L;
        allHumansOfflineSinceTick = -1L;
        pickToken = queueRound.getMostSignificantBits() & Long.MAX_VALUE;
        checkDraftPool = true;
        if (!first.isEmpty()) pickOrder.add(first.removeFirst());
        while (!second.isEmpty() || !first.isEmpty()) {
            for (int i = 0; i < 2 && !second.isEmpty(); i++) pickOrder.add(second.removeFirst());
            for (int i = 0; i < 2 && !first.isEmpty(); i++) pickOrder.add(first.removeFirst());
        }
        pickIndex = 0;
        charPicks.clear();
        pickCountdownEndTick = -1;
        if (pickOrder.isEmpty()) {
            // 无有效玩家（极端情况）：直接开局
            finishPicking(server);
            return;
        }
        phase = Phase.PICKING;
        pickDeadlineTick = server.overworld().getGameTime() + pickTicks();
        broadcast(Component.translatable("message.myriad.pick_start"));
        broadcastPickState();
    }

    private PlayerData resetQueuePlayer(ServerPlayer player, Faction faction) {
        com.myriad.player.PlayerLifecycleSystem.clearMatchPlayerState(player);
        com.myriad.player.PlayerLifecycleSystem.resetForHostSession(player);
        PlayerData data = PlayerDataProvider.get(player);
        if (isQueuedMatch()) data.beginQueueRound(queueRound);
        data.setFaction(faction);
        return data;
    }

    private final Set<UUID> passed = new HashSet<>();

    public boolean passedOnce(UUID id) { return phase==Phase.PICKING && passed.contains(id); }
    public boolean canPass(UUID id) {
        if (phase!=Phase.PICKING || !isQueuedMatch() || MatchArena.active()!=MatchArena.Mode.DUEL
                || !id.equals(currentPicker()) || passed.contains(id) || !lockedHumanIds.contains(id)) return false;
        for (int i=pickIndex+1;i<pickOrder.size();i++)
            if (factions.get(pickOrder.get(i))==factions.get(id)) return true;
        return false;
    }

    public void pass(ServerPlayer player) {
        if (!com.myriad.game.ai.MatchControl.recovering() && server.overworld().getGameTime()<pickDeadlineTick && canPass(player.getUUID())) rotateTurn();
    }

    private void rotateTurn() {
        UUID current=currentPicker();
        passed.add(current);
        int last=pickIndex;
        for (int i=pickIndex+1;i<pickOrder.size();i++) {
            if (factions.get(pickOrder.get(i))!=factions.get(current)) continue;
            pickOrder.set(last,pickOrder.get(i));
            last=i;
        }
        pickOrder.set(last,current);
        aiPickReadyTick=-1;
        pickToken++;
        checkDraftPool=true;
        pickDeadlineTick=server.overworld().getGameTime()+pickTicks();
        QueueLobby.notifyLobbyChanged();
        broadcastPickState();
    }

    public void pickDisconnect(UUID id) {
        if (phase==Phase.PICKING && id.equals(currentPicker()) && isQueuedMatch())
            pickDeadlineTick=Math.min(pickDeadlineTick,server.overworld().getGameTime()+100);
    }

    private int pickTicks() {
        if (isQueuedMatch() && currentPicker()!=null && lockedHumanIds.contains(currentPicker())) {
            if (server.getPlayerList().getPlayer(currentPicker())==null) return 100;
            if (passed.contains(currentPicker())) return 200;
        }
        return isQueuedMatch() && MatchArena.active() == MatchArena.Mode.DUEL ? 20 * 20 : PICK_TICKS;
    }

    /** 当前轮到谁选择（null = 无） */
    private UUID currentPicker() {
        return pickIndex >= 0 && pickIndex < pickOrder.size() ? pickOrder.get(pickIndex) : null;
    }

    /** 对称阵营选人：双方共享全部角色池，仍保持角色唯一。 */
    public boolean onPick(ServerPlayer player, com.myriad.character.CharacterType type) {
        if (phase != Phase.PICKING || type == null || !player.getUUID().equals(currentPicker())) {
            return false;
        }
        if (factions.get(player.getUUID()) == null) {
            return false;
        }
        if (charPicks.containsKey(type.getId())) {
            return false;
        }
        completePick(player.getUUID(), player, type, false);
        return true;
    }

    public boolean queuePreselect(ServerPlayer player, String role) {
        UUID id = player.getUUID();
        CharacterType type = CharacterType.byId(role);
        if (!isQueuedMatch() || phase != Phase.PICKING || currentPicker() == null || !isParticipant(id)
                || id.equals(currentPicker()) && server.overworld().getGameTime() >= pickDeadlineTick
                || charPicks.containsValue(id) || type == null || charPicks.containsKey(type.getId())) return false;
        preselected.put(id, type.getId());
        invalidatedPreselection.remove(id);
        return true;
    }

    public boolean queueLock(ServerPlayer player, String role) {
        return !com.myriad.game.ai.MatchControl.recovering() && isQueuedMatch() && server.overworld().getGameTime() < pickDeadlineTick
                && onPick(player, CharacterType.byId(role));
    }

    private static void applyPick(ServerPlayer player, CharacterType type) {
        PlayerData data = PlayerDataProvider.get(player);
        data.setCharacterId(type.getId());
        data.setSkillPoints(Math.max(1, data.getSkillPoints()));
        com.myriad.character.CharacterActions.applyChosenCharacter(player, data);
        PlayerDataProvider.syncToClient(player);
    }

    private static void notifyPreselectionTaken(ServerPlayer player) {
        player.sendSystemMessage(Component.translatable("message.myriad.queue_preselection_taken"));
    }

    private void completePick(UUID id, ServerPlayer player, CharacterType type, boolean automatic) {
        String role = type.getId();
        charPicks.put(role, id);
        preselected.remove(id);
        invalidatedPreselection.remove(id);
        preselected.entrySet().removeIf(entry -> {
            if (!entry.getValue().equals(role)) return false;
            ServerPlayer owner = server.getPlayerList().getPlayer(entry.getKey());
            if (owner == null) invalidatedPreselection.add(entry.getKey());
            else notifyPreselectionTaken(owner);
            return true;
        });
        shownPicks.remove(id);
        shownPicks.entrySet().removeIf(entry -> entry.getValue().equals(role));
        aiPickReadyTick = -1L;
        if (player != null) applyPick(player, type);
        com.myriad.game.ai.AiMatchRuntime.onSeatLocked(id, type);
        var seat = com.myriad.game.ai.AiMatchRuntime.seat(id);
        if (seat != null && seat.isAi()) {
            queueNames.put(id, seat.displayName());
        }
        broadcast(Component.translatable(automatic ? "message.myriad.pick_auto" : "message.myriad.pick_chosen",
                player == null ? queueName(id) : player.getName().getString(), Component.translatable(type.nameKey())));
        advancePick(server);
        if (com.myriad.game.ai.MatchControl.active()) MatchProgress.save(server);
        broadcastPickState();
    }

    private void advancePick(MinecraftServer server) {
        pickIndex++;
        if (isQueuedMatch()) {
            pickToken++;
            checkDraftPool = true;
        }
        if (pickIndex >= pickOrder.size()) {
            int countdown = SCENE_TICKS + MatchScenePayload.shopTicks(factions.size());
            pickCountdownEndTick = server.overworld().getGameTime() + countdown;
            preparePlayers(server);
            broadcast(Component.translatable("message.myriad.pick_all_done", countdown / 20));
        } else {
            pickDeadlineTick = server.overworld().getGameTime() + pickTicks();
        }
    }

    private boolean shoppingAt(long now) {
        return phase == Phase.PICKING && pickCountdownEndTick >= 0
                && now >= preparationOpensAt() && now < pickCountdownEndTick;
    }

    /** A learning/purchase request needs both the server's fountain window and a legal current position. */
    public boolean canPrepare(ServerPlayer player) {
        return server != null && phase == Phase.PICKING && shoppingAt(server.overworld().getGameTime())
                && isParticipant(player.getUUID()) && ModState.isActiveFor(player)
                && !player.isSpectator() && player.isAlive() && !HeroRespawnSystem.isWaiting(player)
                && com.myriad.game.ai.AiMatchRuntime.isAuthoritativeInstance(server, player)
                && sequence.inFountain(player, player.position());
    }

    /** Keep these gates scoped to roster members, including on a shared Zero Realm server. */
    public static boolean restrictsCombat(net.minecraft.world.entity.Entity entity) {
        if (entity instanceof ServerPlayer p && (Duels.frozen(p.getUUID()) || Duels.spectator(p.getUUID()))) return true;
        GameManager gm = instance;
        return gm != null && (gm.phase == Phase.ENDED || gm.phase == Phase.PICKING && gm.pickCountdownEndTick >= 0)
                && entity instanceof ServerPlayer player && gm.isParticipant(player.getUUID())
                && ModState.isActiveFor(player);
    }

    public boolean rejectsMovement(ServerPlayer player, net.minecraft.world.phys.Vec3 target) {
        if (Duels.spectator(player.getUUID())) return false;
        if (Duels.participant(player.getUUID())) return Duels.frozen(player.getUUID()) && !Duels.transferring();
        if (!restrictsCombat(player)) return false;
        return !shopOpened || sequence.reject(player, target, true);
    }

    public boolean rejectsTeleport(ServerPlayer player, net.minecraft.server.level.ServerLevel destination,
                                   net.minecraft.world.phys.Vec3 target) {
        if (Duels.spectator(player.getUUID())) return false;
        if (Duels.participant(player.getUUID())) return Duels.frozen(player.getUUID()) && !Duels.transferring()
                && (player.level() != destination || target.distanceToSqr(player.position()) > 1.0e-6);
        return restrictsCombat(player) && (destination != MatchArena.arenaLevel(server)
                || sequence.reject(player, target, shopOpened));
    }

    private void syncScene(ServerPlayer player, long now) {
        Faction side = factions.get(player.getUUID());
        if (side == null) return;
        if (phase == Phase.ENDED) {
            Stage stage = winner == null ? Stage.DRAW : winner == side ? Stage.VICTORY : Stage.DEFEAT;
            sequence.sync(player, side, stage, now, (int) Math.clamp(matchEndTime + SCENE_TICKS - now, 0L, SCENE_TICKS));
        } else if (phase == Phase.PICKING && pickCountdownEndTick >= 0) {
            long remaining = pickCountdownEndTick - now;
            boolean mobile = now >= preparationOpensAt();
            sequence.sync(player, side, mobile ? Stage.PREPARATION : Stage.OPENING, now,
                    (int) Math.max(0, mobile ? remaining : preparationOpensAt() - now));
        }
    }

    private void preparePlayers(MinecraftServer server) {
        sequence.clear();
        shopOpened = false;
        var arena = MatchArena.arenaLevel(server);
        com.myriad.game.ai.AiMatchRuntime.spawnAiHeroes(server, arena, charPicks);
        List<ServerPlayer> players = matchPlayers();
        pendingPreparationBase.addAll(factions.keySet());
        // Publish the final lock before the dimension change opens LevelLoadingScreen.
        if (isQueuedMatch() && factions.size() == 6 && "3v3".equals(MatchArena.active().id))
            for (var player : players) QueueLobby.sync(player);
        LaneSystem.teleportPlayersToBases(arena, players);
        for(ServerPlayer player:players){
            pendingPreparationBase.remove(player.getUUID());
            if(player.gameMode.getGameModeForPlayer()!=GameType.ADVENTURE)player.setGameMode(GameType.ADVENTURE);
            sequence.enter(player, factions.get(player.getUUID()), false);
            syncScene(player, server.overworld().getGameTime());
        }
    }

    /** 选人阶段每 tick：全部选完后的倒计时结束即开局；否则处理超时自动选 / 掉线跳过 / 无可用角色跳过 */
    public void tick(MinecraftServer server, long gameTime) {
        if (Duels.active()) return;
        if (phase == Phase.ENDED) {
            if (matchEndTime < 0 || gameTime >= matchEndTime + SCENE_TICKS) {
                resetToLobby(server, true);
            } else {
                var arena = MatchArena.arenaLevel(server);
                for (ServerPlayer p : matchPlayers()) {
                    sequence.enforce(p, arena, false, true);
                    if ((gameTime - matchEndTime) % 20 == 0) syncScene(p, gameTime);
                }
            }
            return;
        }
        if (phase == Phase.PLAYING) {
            if (com.myriad.game.ai.MatchControl.active()) {
                if (com.myriad.game.ai.MatchControl.tick(server,gameTime)) return;
                if (!com.myriad.game.ai.MatchControl.allAbsent() && refreshRemake(gameTime)) return;
            } else if (refreshRemake(gameTime) || checkAllHumansOfflineTimeout(gameTime)) return;
            if (cloudforge!=null && !cloudforge.advance(MatchArena.arenaLevel(server), gameTime-matchStartTime)) {
                finishNoFaultEnd("message.myriad.arena_unavailable");
                return;
            }
            enforcePlayingModes(server);
            tickSpiritVein(server, gameTime);
            tickPassiveGold(server, gameTime);
            sampleEconomy(gameTime);
            if ((gameTime - matchStartTime) % 20 == 0) report.sample(gameTime, matchPlayers());
            return;
        }
        if (phase != Phase.PICKING) {
            return;
        }
        if (com.myriad.game.ai.MatchControl.active() ? com.myriad.game.ai.MatchControl.draft(server)
                : checkAllHumansOfflineTimeout(gameTime)) return;
        if (gameTime % 20 == 0) {
            com.myriad.Myriad.LOGGER.info("[gm-tick] phase=PICKING gt={} dl={} cd={} cur={}",
                    gameTime, pickDeadlineTick, pickCountdownEndTick, currentPicker());
        }
        if (pickCountdownEndTick >= 0) {
            var arena = MatchArena.arenaLevel(server);
            boolean openingShop = !shopOpened && shoppingAt(gameTime);
            // Correct the last forced displacement before granting either transition.
            List<ServerPlayer> roster = matchPlayers();
            for (ServerPlayer p : roster) sequence.enforce(p, arena, shopOpened, false);
            if (gameTime >= pickCountdownEndTick) {
                finishPicking(server);
                return;
            }
            if (openingShop) {
                shopOpened = true;
                for (ServerPlayer p : roster) MatchSequence.openShop(p);
            }
            if (openingShop || (pickCountdownEndTick - gameTime) % 20 == 0)
                for (ServerPlayer p : roster) syncScene(p, gameTime);
            return;
        }
        UUID cur = currentPicker();
        if (cur == null) {
            finishPicking(server);
            return;
        }
        ServerPlayer cp = participantPlayer(cur);
        if (isQueuedMatch()) {
            var curSeat = com.myriad.game.ai.AiMatchRuntime.seat(cur);
            if (curSeat != null && curSeat.isAi()) {
                if (aiPickReadyTick < 0L) {
                    aiPickReadyTick = gameTime + com.myriad.game.ai.AiDraftSelector.pickDelayTicks(queueRound, curSeat.seatIndex());
                }
                if (gameTime >= aiPickReadyTick) {
                    aiPickReadyTick = -1L;
                    Map<UUID, String> allyShown = new HashMap<>();
                    for (var entry : shownPicks.entrySet()) {
                        if (factions.get(entry.getKey()) == curSeat.faction()) {
                            allyShown.put(entry.getKey(), entry.getValue());
                        }
                    }
                    Map<UUID, String> lockedBySeat = new HashMap<>();
                    for (var entry : charPicks.entrySet()) {
                        lockedBySeat.put(entry.getValue(), entry.getKey());
                    }
                    long seed = (queueRound == null ? 0L : queueRound.getMostSignificantBits()) ^ (curSeat.seatIndex() * 31L);
                    var decision = com.myriad.game.ai.AiDraftSelector.choose(
                            curSeat,
                            com.myriad.game.ai.AiMatchRuntime.seats(),
                            charPicks.keySet(),
                            allyShown,
                            lockedBySeat,
                            new java.util.Random(seed));
                    if (decision.substituted() && decision.substitutedFrom() != null) {
                        broadcast(Component.translatable("message.myriad.ai_draft.pin_substituted",
                                curSeat.displayName(),
                                Component.translatable(decision.substitutedFrom().nameKey()),
                                Component.translatable(decision.chosen().nameKey())));
                    }
                    completePick(cur, null, decision.chosen(), false);
                }
                return;
            }
            if (!checkDraftPool && gameTime < pickDeadlineTick) return;
            List<CharacterType> available = availableForFaction(factions.get(cur));
            checkDraftPool = false;
            if (available.isEmpty()) {
                List<UUID> roster = List.copyOf(queueRoster);
                broadcast(Component.translatable("message.myriad.queue_role_pool"));
                resetToLobby(server, true);

            } else if (gameTime >= pickDeadlineTick) {
                if (canPass(cur)) { rotateTurn(); return; }
                CharacterType selected = CharacterType.byId(preselected.get(cur));
                if (!available.contains(selected)) selected = available.get(server.overworld().getRandom().nextInt(available.size()));
                completePick(cur, cp, selected, true);
            }
            return;
        }
        if (cp == null || !cp.isAlive()) {
            advancePick(server);
            broadcastPickState();
            return;
        }
        if (availableForFaction(factions.get(cur)).isEmpty()) {
            broadcast(Component.translatable("message.myriad.pick_skip_no_option",
                    cp.getName().getString()));
            advancePick(server);
            broadcastPickState();
            return;
        }
        if (gameTime >= pickDeadlineTick) {
            autoPick(server, cp);
        }
    }

    private void enforcePlayingModes(MinecraftServer server) {
        for (ServerPlayer player : matchPlayers()) {
            if (!factions.containsKey(player.getUUID())) continue;
            if (HeroRespawnSystem.isWaiting(player)) continue;
            if (player.gameMode.getGameModeForPlayer() == GameType.SPECTATOR) player.setCamera(player);
            if (player.gameMode.getGameModeForPlayer() != GameType.ADVENTURE) {
                player.setGameMode(GameType.ADVENTURE);
            }
        }
    }

    public static final int PASSIVE_GOLD_INTERVAL_TICKS = 100;
    public static final int PASSIVE_GOLD_BASE = 10;

    /** 对局中所有参赛玩家每 5 秒获得经全局收益倍率调整后的金币，死亡等待期间也不会中断。 */
    private void tickPassiveGold(MinecraftServer server, long gameTime) {
        if (matchStartTime < 0) return;
        long elapsed = gameTime - matchStartTime;
        if (elapsed <= 0 || elapsed % PASSIVE_GOLD_INTERVAL_TICKS != 0) return;
        var awards = new java.util.LinkedHashMap<ServerPlayer, Integer>();
        for (ServerPlayer player : matchPlayers()) {
            if (factionOf(player) == null) continue;
            if (PlayerDataProvider.get(player) == null) continue;
            awards.put(player, MatchBalance.passiveGoldReward(player));
        }
        for (var award : awards.entrySet()) {
            ServerPlayer player = award.getKey();
            PlayerDataProvider.grantMatchGold(player, PlayerDataProvider.get(player), award.getValue());
            PlayerDataProvider.syncToClient(player);
        }
        com.myriad.network.payload.MatchTabPayload.sync(server);
    }

    /** 超时自动选择：取本阵营第一个未选角色；无则跳过 */
    private void autoPick(MinecraftServer server, ServerPlayer player) {
        com.myriad.Myriad.LOGGER.info("[pick] autoPick fired for {} (gt={} dl={})",
                player.getName().getString(), server.overworld().getGameTime(), pickDeadlineTick);
        List<com.myriad.character.CharacterType> avail = availableForFaction(factions.get(player.getUUID()));
        if (avail.isEmpty()) {
            broadcast(Component.translatable("message.myriad.pick_skip_no_option",
                    player.getName().getString()));
            advancePick(server);
            broadcastPickState();
            return;
        }
        completePick(player.getUUID(), player, avail.getFirst(), true);
    }

    /** 对称模式下双方共享的未选择角色池。 */
    public List<com.myriad.character.CharacterType> availableForFaction(Faction faction) {
        List<com.myriad.character.CharacterType> result = new ArrayList<>();
        if (faction == null) {
            return result;
        }
        for (com.myriad.character.CharacterType type : com.myriad.character.CharacterType.playableValues()) {
            if (!charPicks.containsKey(type.getId())) {
                result.add(type);
            }
        }
        return result;
    }

    private void finishPicking(MinecraftServer server) {
        phase = Phase.PLAYING;
        pickCountdownEndTick = -1;
        tempo = MatchArena.selectedTempo();
        cloudforge = tempo == MatchTempo.CLOUDFORGE_V1 ? new CloudforgeEvents() : null;
        if (realmfallRequested && skyLive == null && sky == null && trial == null) {
            skyLive = com.myriad.game.realm.SkyLiveSession.open(this, server, MatchArena.arenaLevel(server),
                    queueRound != null ? queueRound : UUID.randomUUID(), tempo, realmfallWorldRequested);
            if (skyLive == null) realmfallRequested = false;
        }
        economySamples.clear();
        crabKillTicks.clear();
        firstTowerTick = -1;
        crystalTick = -1;
        matchStartTime = server.overworld().getGameTime();
        com.myriad.game.ai.engine.AiArenaNavGrid.finishWarmup(MatchArena.arenaLevel(server), matchStartTime);
        report = new MatchReport();
        report.begin(matchStartTime);
        sequence.clear();
        shopOpened = false;
        matchEndTime = -1;
        if (!rollSpiritVeins()) {
            broadcast(Component.translatable("message.myriad.vein_config_incomplete",
                    attributeVeinSpawns.size(), largeVeinSpawns.size()));
        } else if (!spiritVeins.isEmpty()) {
            spiritVeinAvailableAt = matchStartTime + tempo.veinOpensAfterTicks();
            broadcast(Component.translatable("message.myriad.vein_will_open", tempo.veinOpensAfterTicks() / 20));
        }
        List<ServerPlayer> players = matchPlayers();
        // 正常选角已在准备期开始时传送，开战保留泉水内的站位和已确认的消费。
        // 无选角顺序的极端开局仍沿用直接就位。
        if (pickOrder.isEmpty()) LaneSystem.teleportPlayersToBases(MatchArena.arenaLevel(server), players);
        for (ServerPlayer player : players) PlayerDataProvider.get(player).grantOpeningPurse();
        economyRoster();
        // 地图编辑和训练时玩家可能处于创造/旁观模式；正式对局统一使用冒险模式，
        // 既允许战斗与物品交互，又避免玩家破坏战场方块。
        for (ServerPlayer player : players) {
            if (player.gameMode.getGameModeForPlayer() != GameType.ADVENTURE) {
                player.setGameMode(GameType.ADVENTURE);
            }
        }
        broadcastLineups(players);
        broadcastMatchStarted();
        com.myriad.game.ai.MatchControl.seatOrganizer(server);
        refreshRemake(matchStartTime);
        if (com.myriad.game.ai.MatchControl.active()) MatchProgress.save(server);
        // 通知客户端关闭选人界面
        for (ServerPlayer p : players) {
            if (!(p instanceof com.myriad.game.ai.AiHeroPlayer))
                Packets.sendToPlayer(p, MatchScenePayload.transition(Stage.LIVE, matchStartTime));
            com.myriad.network.Packets.sendToPlayer(p,
                    new com.myriad.network.NetworkSetup.PickStatePayload(
                            1, "", "", "", -1, -1, java.util.Map.of(), java.util.Map.of()));
        }
        syncAll();
    }

    /** 广播当前选人状态给所有玩家 */
    private void broadcastPickState() {
        if (server == null) {
            return;
        }
        com.myriad.network.payload.MatchTabPayload.sync(server);
        if (isQueuedMatch()) return;
        UUID cur = currentPicker();
        String curName = "";
        String curFaction = "";
        long deadline = -1;
        if (cur != null) {
            ServerPlayer cp = participantPlayer(cur);
            if (cp != null) {
                curName = cp.getName().getString();
                Faction cf = factions.get(cur);
                curFaction = cf == null ? "" : cf.getName();
                deadline = pickDeadlineTick;
            }
        }
        java.util.Map<String, String> taken = new java.util.LinkedHashMap<>();
        java.util.Map<String, String> takenUuids = new java.util.LinkedHashMap<>();
        for (com.myriad.character.CharacterType type :
                com.myriad.character.CharacterType.playableValues()) {
            UUID uid = charPicks.get(type.getId());
            if (uid != null) {
                ServerPlayer sp = participantPlayer(uid);
                taken.put(type.getId(), sp == null ? queueName(uid) : sp.getName().getString());
                takenUuids.put(type.getId(), uid.toString());
            }
        }
        for (ServerPlayer p : humanMatchPlayers()) {
            Faction myF = factions.get(p.getUUID());
            com.myriad.network.Packets.sendToPlayer(p,
                    new com.myriad.network.NetworkSetup.PickStatePayload(
                            pickCountdownEndTick >= 0 ? 1 : 0,
                            myF == null ? "" : myF.getName(),
                            curName,
                            curFaction,
                            deadline,
                            pickCountdownEndTick,
                            taken,
                            takenUuids));
        }
    }

    /** 本局第 index 次三选一的品质（全员一致） */

    /** 天道威压：记录一次阵营伤害增益（30 秒，可叠加） */

    /** 该阵营当前伤害增益层数（% = 层数 × 5） */

    /** 赛前配置固定刷新点；属性灵脉 1=月、2=火、3=木，大型候选编号 1~2。 */
    public boolean setSpiritVeinSpawn(boolean large, int slot, BlockPos pos) {
        int maxSlot = large ? LARGE_VEIN_CANDIDATE_COUNT : ATTRIBUTE_VEIN_COUNT;
        if (phase != Phase.WAITING || slot < 1 || slot > maxSlot) return false;
        if (server == null) return false;
        var next = ArenaConfigFile.readForEdit(spiritVeinConfigPath(), GameManager::decodeVeins,
                () -> new VeinLayout(spiritVeinsEnabled, new HashMap<>(attributeVeinSpawns), new HashMap<>(largeVeinSpawns))).orElse(null);
        if (next == null) return false;
        Map<Integer, BlockPos> targets = large ? next.large : next.attributes;
        if (pos == null) targets.remove(slot);
        else targets.put(slot, pos.immutable());
        if (!ArenaConfigFile.save(spiritVeinConfigPath(), next.json())) return false;
        activateVeins(next);
        return true;
    }

    /** 地图编辑器只读快照；返回副本，避免客户端编辑链路绕过统一保存入口。 */
    public Map<Integer, BlockPos> spiritVeinSpawnSnapshot(boolean large) {
        return Map.copyOf(large ? largeVeinSpawns : attributeVeinSpawns);
    }

    public boolean spiritVeinsEnabled() { return spiritVeinsEnabled; }

    /** 固定刷新点属于地图配置，写入世界存档并跨服务器重启保留。 */
    public record VeinLayout(boolean enabled, Map<Integer, BlockPos> attributes, Map<Integer, BlockPos> large) {
        com.google.gson.JsonObject json() {
            var root = new com.google.gson.JsonObject();
            root.addProperty("enabled", enabled);
            root.add("attribute", veinPositionsToJson(attributes));
            root.add("large", veinPositionsToJson(large));
            return root;
        }
    }

    public static VeinLayout decodeVeins(com.google.gson.JsonObject root) {
        var layout = new VeinLayout(!root.has("enabled") || root.get("enabled").getAsBoolean(),
                new HashMap<>(), new HashMap<>());
        var attributes = ArenaConfigFile.object(root, root.has("attribute") ? "attribute" : "small");
        veinPositionsFromJson(attributes, layout.attributes, ATTRIBUTE_VEIN_COUNT);
        veinPositionsFromJson(ArenaConfigFile.object(root, "large"), layout.large, LARGE_VEIN_CANDIDATE_COUNT);
        return layout;
    }

    public void activateVeins(VeinLayout next) {
        spiritVeinsEnabled = next.enabled;
        attributeVeinSpawns.clear();
        attributeVeinSpawns.putAll(next.attributes);
        largeVeinSpawns.clear();
        largeVeinSpawns.putAll(next.large);
        if (!spiritVeinsEnabled) {
            spiritVeins.clear();
            spiritVeinAvailableAt = -1;
            clearSpiritVeinBonuses();
        }
    }

    private void loadSpiritVeinSpawns() {
        ArenaConfigFile.readOptional(spiritVeinConfigPath(), GameManager::decodeVeins).ifPresent(this::activateVeins);
    }

    private java.nio.file.Path spiritVeinConfigPath() {
        return MatchArena.configPath(server, "myriad_vein_spawns.json");
    }

    private static com.google.gson.JsonObject veinPositionsToJson(Map<Integer, BlockPos> positions) {
        com.google.gson.JsonObject result = new com.google.gson.JsonObject();
        for (Map.Entry<Integer, BlockPos> entry : positions.entrySet()) {
            BlockPos pos = entry.getValue();
            com.google.gson.JsonObject value = new com.google.gson.JsonObject();
            value.addProperty("x", pos.getX());
            value.addProperty("y", pos.getY());
            value.addProperty("z", pos.getZ());
            result.add(String.valueOf(entry.getKey()), value);
        }
        return result;
    }

    private static void veinPositionsFromJson(com.google.gson.JsonObject json,
            Map<Integer, BlockPos> output, int maxSlot) {
        if (json == null) return;
        for (Map.Entry<String, com.google.gson.JsonElement> entry : json.entrySet()) {
            int slot = Integer.parseInt(entry.getKey());
            if (slot < 1 || slot > maxSlot) continue;
            com.google.gson.JsonObject value = entry.getValue().getAsJsonObject();
            output.put(slot, new BlockPos(value.get("x").getAsInt(), value.get("y").getAsInt(),
                    value.get("z").getAsInt()));
        }
    }

    /** 三属性灵脉固定开放；大型灵脉暂停，保留候选点存档。 */
    private boolean rollSpiritVeins() {
        spiritVeins.clear();
        if (!spiritVeinsEnabled) return true;
        if (attributeVeinSpawns.size() != ATTRIBUTE_VEIN_COUNT) return false;
        for (SpiritAffinity affinity : SpiritAffinity.values()) {
            spiritVeins.put(affinity.slot(), new SpiritVein(
                    attributeVeinSpawns.get(affinity.slot()), false, affinity));
        }
        return true;
    }

    private final Map<UUID,Integer> twinAdvances=new HashMap<>();
    public boolean advanceTwinReward(ServerPlayer victim,ServerPlayer killer) {
        if (!countsForMatch(victim) || !countsForMatch(killer) || factionOf(victim)==factionOf(killer)
                || twinAdvances.containsKey(victim.getUUID())) return false;
        int base=GlobalBalance.goldIncome(MatchBalance.killReward(false,MatchBalance.elapsed(killer),0,
                com.myriad.player.EntityState.data(victim).getIntOr("myriad_deaths_without_kill",0),
                PlayerDataProvider.get(victim).getLevel()-PlayerDataProvider.get(killer).getLevel()));
        int advance=base/5;
        twinAdvances.put(victim.getUUID(),advance);
        payHeroReward(killer.getUUID(),killer,advance,0);
        return true;
    }

    /** 同一轮生命只结算一次击杀、经验与连杀赏金，扣除已付首倒金币。 */
    private void settleHeroKill(MatchAssists.HeroContact credit, ServerPlayer killer, ServerPlayer victim) {
        UUID killerId = credit.id();
        long now = victim.level().getGameTime();
        int victimStreak = killStreaks.getOrDefault(victim.getUUID(), 0);
        int priorDeaths=com.myriad.player.EntityState.data(victim).getIntOr("myriad_deaths_without_kill",0);
        int killerLevel = killer == null ? offlineStats.getOrDefault(killerId, new OfflineStats(credit.level(), 0, 0)).level()
                : PlayerDataProvider.get(killer).getLevel();
        int gap = PlayerDataProvider.get(victim).getLevel() - killerLevel;
        long elapsed = killer == null ? getMatchElapsedTicks(now) : MatchBalance.elapsed(killer);
        int gold = GlobalBalance.goldIncome(MatchBalance.killReward(false, elapsed, victimStreak, priorDeaths, gap));
        int xp = MatchBalance.killReward(true, elapsed, victimStreak, priorDeaths, gap);
        gold=Math.max(0,gold-twinAdvances.getOrDefault(victim.getUUID(),0));
        payHeroReward(killerId, killer, gold, xp);
        killStreaks.merge(killerId, 1, Integer::sum);
        killStreaks.remove(victim.getUUID());
        if (killer != null) com.myriad.player.EntityState.data(killer).putInt("myriad_deaths_without_kill", 0);
        MultiKill prior = multiKills.get(killerId);
        int multiKill = prior != null && now - prior.lastKillTick <= 200
                ? Math.min(5, prior.count + 1) : 1;
        multiKills.put(killerId, new MultiKill(multiKill, now));
        multiKills.remove(victim.getUUID());
        if (server != null) {
            long settlement = completedKills();
            int killerFaction = factionOf(victim) == Faction.GUARDIAN ? 2 : 1;
            var team = factions.entrySet().stream().filter(e -> e.getValue() == factionOf(victim))
                    .map(Map.Entry::getKey).toList();
            // The victim's respawn entry may be created after kill settlement. Never count a disconnect as a death.
            boolean wipe = team.size() > 1 && team.stream().allMatch(id ->
                    id.equals(victim.getUUID()) || HeroRespawnSystem.deadline(id) > now);
            var announcement = new com.myriad.network.payload.KillAnnouncementPayload(
                    announcementRound, settlement,
                    com.myriad.network.payload.KillAnnouncementPayload.flags(settlement == 1, victimStreak, wipe),
                    killerId, credit.name(), killerFaction, victim.getUUID(), victim.getName().getString(), multiKill);
            for (ServerPlayer viewer : matchPlayers()) {
                com.myriad.network.Packets.sendToPlayer(viewer, announcement);
            }
        }
    }

    /** Records and pays a single hero death from the same qualifying assist list. */
    public void recordHeroDeath(ServerPlayer victim, net.minecraft.world.entity.Entity killerEntity) {
        if (phase != Phase.PLAYING || !countsForMatch(victim) || factionOf(victim) == null) return;
        ServerPlayer killer = killerEntity instanceof ServerPlayer hero && hero != victim && countsForMatch(hero)
                && factionOf(hero) != null && factionOf(hero) != factionOf(victim) ? hero : null;
        var credit = killer == null ? null : new MatchAssists.HeroContact(killer.getUUID(),
                killer.getName().getString(), PlayerDataProvider.get(killer).getLevel(), victim.level().getGameTime());
        settleHeroDeath(victim, credit, killer);
    }

    public String recordVoidDeath(ServerPlayer victim) {
        if (!isMatchHero(victim)) return "";
        var credit = assists.lastHealthContact(victim.getUUID(), victim.level().getGameTime());
        ServerPlayer killer = credit == null || server == null ? null : participantPlayer(credit.id());
        settleHeroDeath(victim, credit, killer);
        return credit == null ? "" : credit.name();
    }

    private void settleHeroDeath(ServerPlayer victim, MatchAssists.HeroContact credit, ServerPlayer killer) {
        UUID killerId = credit == null ? null : credit.id();
        List<UUID> eligible = List.of();
        if (isQueuedMatch()) {
            List<UUID> team = killerId == null ? List.of()
                    : queueRoster.stream().filter(id -> factions.get(id) == factions.get(killerId)).toList();
            eligible = assists.death(victim.getUUID(), killerId, victim.getMaxHealth(), victim.level().getGameTime(), team);
        } else {
            assists.newLife(victim.getUUID());
        }
        matchDeaths.merge(victim.getUUID(), 1, Integer::sum);
        multiKills.remove(victim.getUUID());
        com.myriad.player.PlayerNames.refresh(victim);
        if (credit != null) {
            matchKills.merge(killerId, 1, Integer::sum);
            if (killer != null) com.myriad.player.PlayerNames.refresh(killer);
            settleHeroKill(credit, killer, victim);
            settleAssists(eligible);
        }
        report.death(victim, killerId, eligible);
        twinAdvances.remove(victim.getUUID());
    }

    private void settleAssists(List<UUID> eligible) {
        for (int i = 0; i < eligible.size(); i++) {
            UUID id = eligible.get(i);
            int gold = MatchBalance.assistShare(MatchBalance.ASSIST_GOLD_POOL, eligible.size(), i);
            int xp = MatchBalance.assistShare(MatchBalance.ASSIST_XP_POOL, eligible.size(), i);
            if (gold == 0 && xp == 0) continue;
            ServerPlayer online = participantPlayer(id);
            com.myriad.character.skills.yinzhe.GuState.takedown(online);
            if (online!=null) com.myriad.character.skills.huzuo.Solo.takedown(online);
            if (online!=null) com.myriad.character.skills.qinuo.QinuoState.takedown(online);
            payHeroReward(id, online, gold, xp);
        }
    }

    private void payHeroReward(UUID id, ServerPlayer player, int gold, int xp) {
        if (player == null) {
            pendingHeroRewards.computeIfAbsent(id, ignored -> new ArrayList<>())
                    .add(new PendingHeroReward(UUID.randomUUID(), gold, xp));
        } else {
            giveHeroReward(player, PlayerDataProvider.get(player), gold, xp);
        }
    }

    private void claimOfflineHeroRewards(ServerPlayer player, PlayerData data) {
        for (var reward : pendingHeroRewards.getOrDefault(player.getUUID(), List.of())) {
            // The player save and match checkpoint are separate. Retain the entitlement
            // for the round, and store its receipt together with the credited wallet and XP.
            if (data.claimOfflineAssist(reward.receipt()))
                giveHeroReward(player, data, reward.gold(), reward.xp());
        }
    }

    private static void giveHeroReward(ServerPlayer player, PlayerData data, int gold, int xp) {
        if (gold > 0) PlayerDataProvider.grantMatchGold(player, data, gold);
        if (xp > 0) LevelSystem.addXp(player, data, xp);
        else if (gold > 0) PlayerDataProvider.syncToClient(player);
    }

    public void resetMatchObjectives() {
        if (server != null) {
            HeroRespawnSystem.reset(server, factions.keySet());
        }
        spiritVeins.clear();
        clearSpiritVeinBonuses();
        spiritVeinAvailableAt = -1;
        com.myriad.character.skills.huzuo.TwinReconnect.clear();
        twinAdvances.clear();
        killStreaks.clear();
        multiKills.clear();
        announcementRound = UUID.randomUUID();
        matchKills.clear();
        matchDeaths.clear();
        assists = new MatchAssists();
        heroDamage.clear();
        damageTaken.clear();
        healingReceived.clear();
    }

    /** 三座属性灵脉与一座大型灵脉：占领后允许轮换，敌方需连续施压才会夺取。 */
    private void tickSpiritVein(MinecraftServer server, long gameTime) {
        if (spiritVeins.isEmpty() || spiritVeinAvailableAt < 0 || gameTime < spiritVeinAvailableAt) {
            syncSpiritVeinHud(server, false);
            return;
        }
        var arena = MatchArena.arenaLevel(server);
        for (Map.Entry<Integer, SpiritVein> entry : spiritVeins.entrySet()) {
            SpiritVein vein = entry.getValue();
            int guardian = 0, destruction = 0;
            for (ServerPlayer player : matchPlayers()) {
                if (!player.isAlive() || player.isSpectator() || player.level() != arena
                        || player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(vein.pos))
                                > vein.radius() * vein.radius()) continue;
                Faction faction = factionOf(player);
                if (faction == Faction.GUARDIAN) guardian++;
                if (faction == Faction.DESTRUCTION) destruction++;
            }
            vein.guardianPlayers = guardian;
            vein.destructionPlayers = destruction;
            if (vein.owner == null) {
                if (guardian > destruction) {
                    int step = destruction > 0 ? (gameTime % 2 == 0 ? 1 : 0) : 1;
                    vein.progress = Math.min(vein.captureTicks(), vein.progress + step);
                } else if (destruction > guardian) {
                    int step = guardian > 0 ? (gameTime % 2 == 0 ? 1 : 0) : 1;
                    vein.progress = Math.max(-vein.captureTicks(), vein.progress - step);
                }
            } else {
                int ownerPlayers = vein.owner == Faction.GUARDIAN ? guardian : destruction;
                int enemyPlayers = vein.owner == Faction.GUARDIAN ? destruction : guardian;
                if (enemyPlayers > 0 && ownerPlayers == 0) {
                    vein.contestedTicks++;
                    if (vein.contestedTicks <= GameRules.VEIN_CONTEST_GRACE_TICKS) {
                        vein.progress = vein.owner == Faction.GUARDIAN ? vein.captureTicks() : -vein.captureTicks();
                    } else if (vein.contestedTicks == GameRules.VEIN_CONTEST_GRACE_TICKS + 1) {
                        vein.progress = 0;
                    } else {
                        vein.progress = vein.owner == Faction.GUARDIAN
                                ? Math.max(-vein.captureTicks(), vein.progress - 1)
                                : Math.min(vein.captureTicks(), vein.progress + 1);
                    }
                } else if (enemyPlayers > 0) {
                    vein.contestedTicks = Math.max(0, vein.contestedTicks - 1);
                } else {
                    vein.contestedTicks = 0;
                    vein.progress = vein.owner == Faction.GUARDIAN ? vein.captureTicks() : -vein.captureTicks();
                }
            }
            if (gameTime % 10 == 0 && arena != null) spawnSpiritVeinCircle(arena, vein, gameTime);
            Faction newOwner = vein.progress >= vein.captureTicks() ? Faction.GUARDIAN
                    : vein.progress <= -vein.captureTicks() ? Faction.DESTRUCTION : null;
            if (newOwner != null && newOwner != vein.owner) {
                vein.owner = newOwner;
                refreshSpiritVeinBonuses();
                Component veinName = vein.displayName();
                broadcast(MatchMessages.Tone.OBJECTIVE,
                        Component.translatable("message.myriad.vein_captured", veinName,
                        newOwner.displayName(), spiritVeinPulseGold(vein), spiritVeinPulseXp(vein)));
            }
            int enemyPlayers = vein.owner == Faction.GUARDIAN ? destruction : guardian;
            if (vein.owner != null && Math.abs(vein.progress) == vein.captureTicks()
                    && enemyPlayers == 0 && gameTime % tempo.veinPulseIntervalTicks() == 0) {
                rewardSpiritVeinPulse(vein.owner, vein);
            }
        }
        if (gameTime % 20 == 0) refreshSpiritVeinBonuses();
        syncSpiritVeinHud(server, true);
    }

    /** 0=附近没有己方灵脉，1=己方灵脉，2=己方灵脉且有敌方玩家争夺。 */
    public int ownedVeinStatus(ServerPlayer player, double range) {
        Faction faction = factionOf(player);
        if (faction == null) return 0;
        double rangeSqr = range * range;
        for (SpiritVein vein : spiritVeins.values()) {
            if (vein.owner != faction || player.distanceToSqr(
                    net.minecraft.world.phys.Vec3.atCenterOf(vein.pos)) > rangeSqr) continue;
            int enemies = faction == Faction.GUARDIAN ? vein.destructionPlayers : vein.guardianPlayers;
            return enemies > 0 ? 2 : 1;
        }
        return 0;
    }

    /** 小型半径 5、大型半径 10 的双层地面圆环；颜色随占领方变化。 */
    private static void spawnSpiritVeinCircle(net.minecraft.server.level.ServerLevel level,
            SpiritVein vein, long gameTime) {
        double radius = vein.large ? LARGE_VEIN_EFFECT_RADIUS : SMALL_VEIN_EFFECT_RADIUS;
        int points = vein.large ? 64 : 40;
        int color = vein.owner == null ? 0xFFD85A : vein.owner.rgb();
        DustParticleOptions primary = new DustParticleOptions(color, vein.large ? 1.5F : 1.2F);
        DustParticleOptions accent = new DustParticleOptions(0xF4FFFF, vein.large ? .9F : .7F);
        double phase = (gameTime % 80) * Math.PI / 40.0;
        for (int i = 0; i < points; i++) {
            double angle = Math.PI * 2.0 * i / points;
            double x = vein.pos.getX() + 0.5 + Math.cos(angle) * radius;
            double z = vein.pos.getZ() + 0.5 + Math.sin(angle) * radius;
            level.sendParticles(primary, x, vein.pos.getY() + .18, z, 1, 0, 0, 0, 0);
            if (i % 4 == 0) {
                double inner = radius - .35;
                level.sendParticles(accent,
                        vein.pos.getX() + 0.5 + Math.cos(angle + phase) * inner,
                        vein.pos.getY() + .28,
                        vein.pos.getZ() + 0.5 + Math.sin(angle + phase) * inner,
                        1, 0, 0, 0, 0);
            }
        }
    }

    /** 向每名玩家同步其当前所在灵脉；范围外发送隐藏状态，避免 HUD 残留。 */
    private void syncSpiritVeinHud(MinecraftServer server, boolean available) {
        var arena = MatchArena.arenaLevel(server);
        for (ServerPlayer player : matchPlayers()) {
            Map.Entry<Integer, SpiritVein> current = null;
            double nearest = Double.MAX_VALUE;
            if (available && player.isAlive() && player.level() == arena) {
                for (Map.Entry<Integer, SpiritVein> entry : spiritVeins.entrySet()) {
                    SpiritVein vein = entry.getValue();
                    double distance = player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(vein.pos));
                    if (distance <= vein.radius() * vein.radius() && distance < nearest) {
                        current = entry;
                        nearest = distance;
                    }
                }
            }
            if (current == null) {
                com.myriad.network.Packets.sendToPlayer(player,
                        new com.myriad.network.NetworkSetup.VeinStatusPayload(false, 0, false, 0, 0, 0, 1));
            } else {
                SpiritVein vein = current.getValue();
                com.myriad.network.Packets.sendToPlayer(player,
                        new com.myriad.network.NetworkSetup.VeinStatusPayload(true, current.getKey(), vein.large,
                                vein.guardianPlayers, vein.destructionPlayers, vein.progress, vein.captureTicks()));
            }
        }
    }

    /** 持续控制收益：每 5 秒发给全队，死亡成员同样获得团队目标收益。 */
    private void rewardSpiritVeinPulse(Faction faction, SpiritVein vein) {
        int gold = spiritVeinPulseGold(vein);
        int xp = spiritVeinPulseXp(vein);
        for (ServerPlayer player : matchPlayers()) {
            if (factionOf(player) == faction) {
                com.myriad.player.PlayerData data = PlayerDataProvider.get(player);
                if (data != null) {
                    PlayerDataProvider.grantMatchGold(player, data, gold);
                    com.myriad.player.LevelSystem.addXp(player, data, xp);
                    PlayerDataProvider.syncToClient(player);
                }
            }
        }
    }

    private int spiritVeinPulseGold(SpiritVein vein) {
        return GlobalBalance.goldIncome(vein.large ? 30 : tempo.supply().attributeVeinGold());
    }

    private int spiritVeinPulseXp(SpiritVein vein) {
        return vein.large ? 20 : tempo.supply().attributeVeinXp();
    }

    /** 月=法强、火=物攻、木=物防与法防；控制权转移时移除旧阵营并赋予新阵营。 */
    private void refreshSpiritVeinBonuses() {
        if (server == null) return;
        for (ServerPlayer player : matchPlayers()) {
            clearSpiritVeinBonuses(player);
            Faction faction = factionOf(player);
            if (faction == null || phase != Phase.PLAYING) continue;
            for (SpiritVein vein : spiritVeins.values()) {
                if (vein.owner != faction || vein.affinity == null) continue;
                switch (vein.affinity) {
                    case MOON -> addVeinBonus(player, com.myriad.registry.ModAttributes.SPELL_POWER,
                            MOON_VEIN_BONUS, tempo.attributeVeinBonus());
                    case FIRE -> addVeinBonus(player, com.myriad.registry.ModAttributes.PHYSICAL_ATTACK,
                            FIRE_VEIN_BONUS, tempo.attributeVeinBonus());
                    case WOOD -> {
                        addVeinBonus(player, com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE,
                                WOOD_VEIN_PHYSICAL_BONUS, tempo.attributeVeinBonus());
                        addVeinBonus(player, com.myriad.registry.ModAttributes.MAGIC_RESISTANCE,
                                WOOD_VEIN_MAGIC_BONUS, tempo.attributeVeinBonus());
                    }
                }
            }
        }
    }

    private void clearSpiritVeinBonuses() {
        if (server == null) return;
        for (ServerPlayer player : matchPlayers()) clearSpiritVeinBonuses(player);
    }

    private static void clearSpiritVeinBonuses(ServerPlayer player) {
        removeVeinBonus(player, com.myriad.registry.ModAttributes.SPELL_POWER, MOON_VEIN_BONUS);
        removeVeinBonus(player, com.myriad.registry.ModAttributes.PHYSICAL_ATTACK, FIRE_VEIN_BONUS);
        removeVeinBonus(player, com.myriad.registry.ModAttributes.PHYSICAL_DEFENSE, WOOD_VEIN_PHYSICAL_BONUS);
        removeVeinBonus(player, com.myriad.registry.ModAttributes.MAGIC_RESISTANCE, WOOD_VEIN_MAGIC_BONUS);
    }

    private static void addVeinBonus(ServerPlayer player,
            net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
            net.minecraft.resources.Identifier id, double bonus) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance != null) instance.addTransientModifier(new AttributeModifier(
                id, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    private static void removeVeinBonus(ServerPlayer player,
            net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
            net.minecraft.resources.Identifier id) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance != null) instance.removeModifier(id);
    }

    private void addTeamScore(Faction faction, int amount) {
        if (phase != Phase.PLAYING) return;
        if (faction == Faction.GUARDIAN) guardianScore += amount;
        else destructionScore += amount;
        syncAll(); // The crystal, not legacy objective score, decides victory.
    }

    /** 到时按双方灵脉积分结算；同分则平局。 */
    public void checkTimeout(long gameTime) {
        if (Duels.active()) return;
        if (getRemainingTicks(gameTime) == 0) {
            endMatch(guardianScore == destructionScore ? null
                    : guardianScore > destructionScore ? Faction.GUARDIAN : Faction.DESTRUCTION);
        }
    }

    /** 无水晶地图的对局倒计时；没有运行中的倒计时返回 -1。 */
    public long getRemainingTicks(long gameTime) {
        if (phase != Phase.PLAYING || matchStartTime < 0 || LaneSystem.hasCrystals()) {
            return -1;
        }
        return Math.max(0, GameRules.matchDurationTicks() - (gameTime - matchStartTime));
    }

    public void endMatch(Faction winner) { endMatch(winner,false); }
    public void interrupted(MinecraftServer server) {
        if (phase!=Phase.PLAYING) { finishNoFaultEnd("room.myriad.end"); return; }
        endMatch(null,true);
        resetToLobby(server,true);
    }
    private void endMatch(Faction winner,boolean interrupted) {
        if (Duels.active()) { Duels.abort(server); return; }
        if (phase != Phase.PLAYING) return;
        this.winner = winner;
        stopSkyCamps();
        stopSkyTrial();
        attachRealmTrial(null);
        this.phase = Phase.ENDED;
        this.matchEndTime = server == null ? matchStartTime : server.overworld().getGameTime();
        clearSpiritVeinBonuses();
        if (interrupted) broadcast(Component.translatable("screen.myriad.report.interrupted"));
        else if (winner == null) broadcast(MatchMessages.Tone.NEUTRAL,
                Component.translatable("message.myriad.match_draw", guardianScore));
        else broadcast(MatchMessages.Tone.SUCCESS,
                Component.translatable("message.myriad.match_end", winner.displayName()));
        logTempoResult(crystalTick >= 0 ? "crystal" : "other_end", matchEndTime);
        long seconds = Math.max(0, matchEndTime - matchStartTime) / 20;
        broadcast(MatchMessages.Tone.OBJECTIVE,
                Component.translatable("message.myriad.results_header", seconds / 60, seconds % 60));
        List<com.myriad.network.NetworkSetup.MatchResultEntry> resultEntries = new ArrayList<>();
        List<UUID> roster = isQueuedMatch() ? queueRoster : matchPlayers().stream().map(ServerPlayer::getUUID).toList();
        for (UUID id : roster) {
            ServerPlayer player = participantPlayer(id);
            PlayerData data = player == null ? null : PlayerDataProvider.get(player);
            OfflineStats last = offlineStats.getOrDefault(id, new OfflineStats(1, 0, 0));
            Faction faction = player == null ? queueFaction(id) : factionOf(player);
            String character = data == null ? queuePickedRole(id) : data.getCharacterId();
            if (winner != null && faction == winner && "shuo".equals(character) && player != null && player.isAlive() && !player.isSpectator()){
                com.myriad.character.skills.shuo.ShuoVisuals.body(player,7,com.myriad.character.skills.shuo.ShuoSkillVfx.RISE,42);
                com.myriad.network.payload.WeaponPosePayload.play(player,
                        com.myriad.network.payload.WeaponPosePayload.Move.IAI_WIN, 48);
            }
            var seatInfo = com.myriad.game.ai.AiMatchRuntime.seat(id);
            boolean isAiSeat = seatInfo != null && seatInfo.isAi();
            String aiSeatTag = isAiSeat ? formatAiSeatTag(seatInfo) : com.myriad.game.ai.MatchControl.tag(id,true);
            resultEntries.add(new com.myriad.network.NetworkSetup.MatchResultEntry(
                    player == null ? queueName(id) : player.getName().getString(),
                    faction == null ? "" : faction.getName(), character == null ? "" : character,
                    data == null ? last.level() : data.getLevel(), matchKills.getOrDefault(id, 0),
                    matchDeaths.getOrDefault(id, 0), assists.total(id), data == null ? Math.max(500, last.gold()) : data.getMatchGoldEarned(),
                    (int)Math.round(heroDamage.getOrDefault(id, 0.0)), (int)Math.round(damageTaken.getOrDefault(id, 0.0)),
                    (int)Math.round(healingReceived.getOrDefault(id, 0.0)), isAiSeat, aiSeatTag));
        }
        boolean hasAiMatch = com.myriad.game.ai.AiMatchRuntime.hasAiSeats();
        boolean soloRematch = hasAiMatch && lockedHumanIds.size()==1;
        pendingResults = new com.myriad.network.NetworkSetup.MatchResultsPayload(
                winner == null ? "" : winner.getName(), (int)seconds, List.copyOf(resultEntries),
                hasAiMatch, interrupted?"interrupted":hasAiMatch ? formatMatchAiBanner() : "", soloRematch);
        endingAiSummary = com.myriad.game.lobby.AiLobbyManager.activeMatchAiSummary();
        report.freeze(tempo, MatchArena.active(), roster, pendingResults);
        sequence.clear();
        for (ServerPlayer p : matchPlayers()) {
            sequence.enter(p, factions.get(p.getUUID()), true);
            syncScene(p, matchEndTime);
        }
        if (hasAiMatch) {
            com.myriad.game.ai.AiMatchTelemetry.finishMatch(
                    server, this, winner, crystalTick >= 0 ? "crystal" : "other_end", matchEndTime);
        }
        try {
            java.nio.file.Files.writeString(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                    .resolve("myriad_last_match.json"), MatchProgress.JSON.toJson(snapshot()));
        } catch (Exception ex) { com.myriad.Myriad.LOGGER.warn("Could not save last match results", ex); }
        // Persist ENDED before returning from the death event. The server releases the arena after the fixed outro.
        MatchProgress.save(server);
        syncAll();
        com.myriad.network.payload.MatchTabPayload.sync(server);
    }

    private static final class SpiritVein {
        private final BlockPos pos;
        private final boolean large;
        private final SpiritAffinity affinity;
        private Faction owner;
        private int progress;
        private int contestedTicks;
        @com.google.gson.annotations.SerializedName(value="guardianPlayers",alternate={"xuanxiaoPlayers"})
        private int guardianPlayers;
        @com.google.gson.annotations.SerializedName(value="destructionPlayers",alternate={"youmingPlayers"})
        private int destructionPlayers;

        private SpiritVein(BlockPos pos, boolean large, SpiritAffinity affinity) {
            this.pos = pos;
            this.large = large;
            this.affinity = affinity;
        }

        private int captureTicks() { return large ? LARGE_VEIN_CAPTURE_TICKS : SMALL_VEIN_CAPTURE_TICKS; }
        private int radius() { return large ? LARGE_VEIN_RADIUS : SMALL_VEIN_RADIUS; }
        private Component displayName() {
            return large ? Component.translatable("message.myriad.vein_large")
                    : Component.translatable("message.myriad.vein_" + affinity.id());
        }

        private void reset() {
            owner = null;
            progress = 0;
            contestedTicks = 0;
            guardianPlayers = 0;
            destructionPlayers = 0;
        }
    }

    public void resetToLobby(MinecraftServer server, boolean teleport) {
        this.server = server;
        resetToLobby(server, teleport, humanMatchPlayers());
    }

    /** Administrative reset includes online visitors and waiting players, even during a locked round. */
    void resetAllToLobby(MinecraftServer server) {
        // Administrative reset also covers unrelated lobby and training players.
        if (Duels.active()) Duels.abort(server);
        pendingResults = null;
        var targets = com.myriad.integration.RealmSession.onlineParticipants(server);
        resetToLobby(server, true, targets);
    }

    /** Resets match objectives and arena runtime when closing a Zero Realm session without teleporting to Myriad lobby. */
    public void resetAllForRealmClose(MinecraftServer server) {
        pendingResults = null;
        resetToLobby(server, false, List.of());
    }

    private void resetToLobby(MinecraftServer server, boolean teleport, List<ServerPlayer> participants) {
        if (Duels.active()) { Duels.abort(server); return; }
        this.server = server;
        sequence.clear();
        shopOpened = false;
        var results = pendingResults;
        endingAiSummary = null;
        Set<UUID> finishedRoster = results == null ? Set.of() : Set.copyOf(factions.keySet());
        if (results!=null && teleport && ModState.isEnabled())
            for (var id:finishedRoster) ReportOutbox.enqueue(server,id,report.forPlayer(id),results);
        pendingResults = null;
        resetMatchObjectives();
        phase = Phase.WAITING;
        com.myriad.integration.RealmSession.onlineParticipants(server).forEach(com.myriad.game.lobby.MatchSpectators::leave);
        loadSpiritVeinSpawns();
        winner = null;
        List<ServerPlayer> humanParticipants = participants.stream()
                .filter(p -> !(p instanceof com.myriad.game.ai.AiHeroPlayer))
                .toList();
        for (ServerPlayer player : humanParticipants) {
            Packets.sendToPlayer(player, MatchScenePayload.transition(Stage.CLEAR, server.overworld().getGameTime()));
            com.myriad.player.PlayerLifecycleSystem.clearMatchPlayerState(player);
            BaseRules.logout(player);
        }
        TacticalSupplySystem.clearFor(isQueuedMatch() ? queueRoster : factions.keySet());
        Set<UUID> humanSeatsToReset = new HashSet<>();
        for (UUID id : isQueuedMatch() ? queueRoster : factions.keySet()) {
            var seat = com.myriad.game.ai.AiMatchRuntime.seat(id);
            // A frozen AI result can survive a server restart without any live AI seat objects.
            if (seat != null ? seat.isHuman() : !aiMatch || lockedHumanIds.contains(id)) {
                humanSeatsToReset.add(id);
            }
        }
        // Thoroughly stop AI controllers, clear cast ownership, entities, PlayerInfo, teams, and connection caches.
        com.myriad.game.ai.AiMatchRuntime.cleanup(server);
        MonsterManager.reloadArena(server);
        var arena = MatchArena.arenaLevel(server);
        if (arena != null) {
            JiarenManager.clearGenerated(arena);
            ModEntityTracker.clearGenerated(arena);
            LaneSystem.tick(arena);
        }
        pickOrder.clear(); pendingPreparationBase.clear(); charPicks.clear(); heroDamage.clear(); damageTaken.clear(); healingReceived.clear();
        pickIndex = 0; pickDeadlineTick = -1; pickCountdownEndTick = -1;
        matchStartTime = -1; matchEndTime = -1; guardianScore = 0; destructionScore = 0;
        pendingRoundReset.addAll(humanSeatsToReset);
        factions.clear();
        queueRoster.clear();
        queueNames.clear();
        preselected.clear();
        shownPicks.clear();
        coopEndVotes.clear();
        invalidatedPreselection.clear();
        aiMatch = false;
        lockedHumanIds.clear();
        aiPickReadyTick = -1L;
        allHumansOfflineSinceTick = -1L;
        queueRound = null;
        earlyRemake = new EarlyRemake();
        offlineStats.clear();
        legacyEconomySeats = null;
        pendingHeroRewards.clear();
        pickToken = 0;
        for (ServerPlayer player : humanParticipants) {
            pendingRoundReset.remove(player.getUUID());
            player.setCamera(player);
            com.myriad.player.PlayerLifecycleSystem.resetForHostSession(player);
            player.closeContainer();
            player.setGameMode(GameType.ADVENTURE);
            com.myriad.network.Packets.sendToPlayer(player,
                    new com.myriad.network.NetworkSetup.DashPayload(0, 0, 0, 0));
            com.myriad.network.Packets.sendToPlayer(player,
                    new com.myriad.network.NetworkSetup.PickStatePayload(
                            1, "", "", "", -1, -1, java.util.Map.of(), java.util.Map.of()));
            if (teleport) LobbySystem.teleportToLobby(player);
        }
        if (cloudforge != null && arena != null) CloudforgeEvents.close(arena);
        closeLiveRealmfall(server);
        realmfallRequested = false;
        realmfallWorldRequested = "";
        attachRealmTrial(null);
        cloudforge = null;
        if (arena != null) VisionSystem.tick(arena);
        syncAll();
        com.myriad.network.payload.MatchTabPayload.sync(server);
        MatchProgress.save(server);
        if (results != null && teleport && ModState.isEnabled()) {
            // Intersect the frozen roster with the actual returning players. A former realm member
            // may still be online on the host server, and the UUID alone is not a delivery address.
            for (ServerPlayer player : humanParticipants) {
                if (!finishedRoster.contains(player.getUUID()) || !ModState.isActiveFor(player)
                        || server.getPlayerList().getPlayer(player.getUUID()) != player) continue;
                // Give the buttons the post-cleanup queue token even before the next lobby tick.
                QueueLobby.sync(player);
                report.send(player);
                com.myriad.network.Packets.sendToPlayer(player, results);
                player.sendSystemMessage(Component.translatable("message.myriad.results_click")
                        .withStyle(net.minecraft.network.chat.Style.EMPTY
                                .withColor(net.minecraft.ChatFormatting.AQUA)
                                .withUnderlined(true)
                                .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/myriad results"))
                                .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
                                        Component.translatable("message.myriad.results_click_hover")))));
            }
        }
    }

    private void broadcast(Component message) {
        broadcast(MatchMessages.Tone.INFO, message);
    }

    private void broadcast(MatchMessages.Tone tone, Component message) {
        if (server != null) {
            for (ServerPlayer player : matchPlayers()) MatchMessages.send(player, tone, message);
        }
    }

    private void syncAll() {
        if (server == null) {
            return;
        }
        for (ServerPlayer player : matchPlayers()) {
            PlayerDataProvider.syncToClient(player);
        }
    }

    /** 开局广播：阵容信息（换行多行） */
    private void broadcastLineups(List<ServerPlayer> players) {
        StringBuilder guardian = new StringBuilder();
        StringBuilder destruction = new StringBuilder();
        for (ServerPlayer p : players) {
            Faction f = factions.get(p.getUUID());
            if (f == Faction.GUARDIAN) {
                guardian.append("\n- ").append(p.getName().getString());
            } else {
                destruction.append("\n- ").append(p.getName().getString());
            }
        }
        Component body = Component.translatable("message.myriad.match_start")
                .copy()
                .append(Component.literal("\n\n")).append(Faction.GUARDIAN.displayName()).append(Component.literal("："))
                .append(Component.literal(guardian.toString()))
                .append(Component.literal("\n\n")).append(Faction.DESTRUCTION.displayName()).append(Component.literal("："))
                .append(Component.literal(destruction.toString()));
        broadcast(body);
    }

    // The ledger includes offline seats and survives checkpoints, including those predating the feed.
    private long completedKills() {
        long total = 0;
        for (int kills : matchKills.values()) total += kills;
        return total;
    }

    private com.myriad.network.NetworkSetup.MatchStartedPayload matchStarted(boolean resume) {
        return new com.myriad.network.NetworkSetup.MatchStartedPayload(announcementRound, completedKills(), resume);
    }

    private void broadcastMatchStarted() {
        if (server == null) return;
        var packet = matchStarted(false);
        for (ServerPlayer p : matchPlayers()) com.myriad.network.Packets.sendToPlayer(p, packet);
    }
}
