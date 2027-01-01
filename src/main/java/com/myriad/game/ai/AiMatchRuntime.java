package com.myriad.game.ai;

import com.mojang.authlib.GameProfile;
import com.myriad.Myriad;
import com.myriad.character.CharacterActions;
import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.character.skills.rivet.RivetPush;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.combat.effect.DeathRecaps;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.lobby.MatchTeams;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.game.training.TrainingMode;
import com.myriad.integration.RealmSession;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.player.PlayerLifecycleSystem;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameType;

/**
 * Central runtime manager for match seats, clientless AI heroes, observer PlayerInfo profiles,
 * single-application AI stat assist, abnormal stall recovery, and idempotent cleanup.
 */
public final class AiMatchRuntime {
    /** Recovery window bounds mandated by spec: 10-15 seconds (200-300 ticks); default 12 seconds. */
    public static final int MIN_FAULT_RECOVERY_TICKS = 10 * 20;
    public static final int MAX_FAULT_RECOVERY_TICKS = 15 * 20;
    public static final int DEFAULT_FAULT_RECOVERY_TICKS = 12 * 20;
    public static final int RECOVERY_RETRY_INTERVAL_TICKS = 20;

    private static final EnumSet<ClientboundPlayerInfoUpdatePacket.Action> UNLISTED_PROFILE_ACTIONS = EnumSet.of(
            ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
            ClientboundPlayerInfoUpdatePacket.Action.UPDATE_HAT);

    private static final Map<UUID, MatchSeat> SEATS = new LinkedHashMap<>();
    private static final Map<UUID, AiHeroPlayer> AI_PLAYERS = new LinkedHashMap<>();
    private static final Map<UUID, AiSeatController> CONTROLLERS = new HashMap<>();
    private static final Map<UUID, FaultTracker> FAULTS = new HashMap<>();
    private static final Set<UUID> SYNCED_VIEWERS = new HashSet<>();

    private static UUID activeMatchId;
    private static ServerWorkTimer workTimer;
    private static int faultRecoveryTicks = DEFAULT_FAULT_RECOVERY_TICKS;
    private static Function<MatchSeat, AiSeatController> defaultControllerFactory =
            com.myriad.game.ai.tactics.AiBrainFactory::create;

    private static final class FaultTracker {
        long faultStartedTick = -1L;
        long lastRecoveryAttemptTick = -1L;
        int recoveryAttempts;
        String lastReason = "";

        void reset() {
            faultStartedTick = -1L;
            lastRecoveryAttemptTick = -1L;
            recoveryAttempts = 0;
            lastReason = "";
        }

        boolean active() {
            return faultStartedTick >= 0L;
        }
    }

    private AiMatchRuntime() {}

    public static void setDefaultControllerFactory(Function<MatchSeat, AiSeatController> factory) {
        defaultControllerFactory = factory == null ? com.myriad.game.ai.tactics.AiBrainFactory::create : factory;
    }

    public static void setFaultRecoveryTicks(int ticks) {
        if (ticks < MIN_FAULT_RECOVERY_TICKS || ticks > MAX_FAULT_RECOVERY_TICKS) {
            throw new IllegalArgumentException("Fault recovery window must be within [200, 300] ticks: " + ticks);
        }
        faultRecoveryTicks = ticks;
    }

    public static int faultRecoveryTicks() {
        return faultRecoveryTicks;
    }

    public static UUID activeMatchId() {
        return activeMatchId;
    }

    public static boolean hasSeats() {
        return !SEATS.isEmpty();
    }

    public static boolean hasAiSeats() {
        for (MatchSeat seat : SEATS.values()) {
            if (seat.isAi()) return true;
        }
        return false;
    }

    public static MatchSeat seat(UUID id) {
        return id == null ? null : SEATS.get(id);
    }

    public static List<MatchSeat> seats() {
        return List.copyOf(SEATS.values());
    }

    public static List<MatchSeat> aiSeats() {
        List<MatchSeat> out = new ArrayList<>();
        for (MatchSeat seat : SEATS.values()) {
            if (seat.isAi()) out.add(seat);
        }
        return List.copyOf(out);
    }

    public static List<MatchSeat> humanSeats() {
        List<MatchSeat> out = new ArrayList<>();
        for (MatchSeat seat : SEATS.values()) {
            if (seat.isHuman()) out.add(seat);
        }
        return List.copyOf(out);
    }

    public static List<AiHeroPlayer> aiPlayers() {
        return List.copyOf(AI_PLAYERS.values());
    }

    public static AiHeroPlayer aiPlayer(UUID id) {
        return id == null ? null : AI_PLAYERS.get(id);
    }

    /** True iff {@code entity} is a currently registered, live AI seat instance for the active match. */
    public static boolean isRegisteredAi(Entity entity) {
        if (!(entity instanceof AiHeroPlayer ai)) return false;
        AiHeroPlayer registered = AI_PLAYERS.get(ai.getUUID());
        return registered == ai && activeMatchId != null && activeMatchId.equals(ai.matchId());
    }

    /** Stricter check requiring match active phase (PICKING or PLAYING) and exact seat registration. */
    public static boolean isRegisteredAiForCurrentMatch(ServerPlayer player) {
        if (!isRegisteredAi(player)) return false;
        GameManager gm = GameManager.get();
        return gm != null
                && (gm.getPhase() == GameManager.Phase.PICKING || gm.getPhase() == GameManager.Phase.PLAYING)
                && SEATS.containsKey(player.getUUID());
    }

    /**
     * Resolves a hero UUID to either a registered active AI instance or a connected vanilla ServerPlayer.
     * Replaces direct {@code server.getPlayerList().getPlayer(id)} lookups across combat and match systems.
     */
    public static ServerPlayer resolveHero(MinecraftServer server, UUID id) {
        if (id == null) return null;
        AiHeroPlayer ai = AI_PLAYERS.get(id);
        if (ai != null && !ai.isRemoved() && !ai.hasDisconnected()) {
            return ai;
        }
        return server == null ? null : server.getPlayerList().getPlayer(id);
    }

    /** Verifies that {@code player} is the authoritative active hero instance for its UUID (human or AI). */
    public static boolean isAuthoritativeInstance(MinecraftServer server, ServerPlayer player) {
        if (player == null || server == null) return false;
        if (player instanceof AiHeroPlayer ai) {
            return isRegisteredAi(ai) && !ai.isRemoved() && !ai.hasDisconnected();
        }
        return server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    /**
     * Registers the authoritative immutable seat table for one round.
     * Pure human matches also register HUMAN seats with default assist for unified lookup.
     */
    public static void registerSeats(UUID matchId, List<MatchSeat> seats) {
        if (matchId == null || seats == null) {
            throw new IllegalArgumentException("matchId and seats are required");
        }
        SEATS.clear();
        AI_PLAYERS.clear();
        CONTROLLERS.clear();
        FAULTS.clear();
        SYNCED_VIEWERS.clear();
        activeMatchId = matchId;
        for (MatchSeat seat : seats) {
            if (!matchId.equals(seat.matchId())) {
                throw new IllegalArgumentException("Seat matchId mismatch for seat " + seat.seatIndex());
            }
            if (SEATS.put(seat.playerId(), seat) != null) {
                throw new IllegalArgumentException("Duplicate seat UUID: " + seat.playerId());
            }
        }
        workTimer = hasAiSeats() ? new ServerWorkTimer() : null;
        AiMatchTelemetry.beginMatch(matchId, seats);
    }

    /** Change only the physical sides. Identity, role, profile, and assists belong to the seat. */
    public static void swapDuelSides(AiHeroPlayer ai) {
        if (!isRegisteredAi(ai) || SEATS.size() != 2) throw new IllegalStateException("Invalid duel seats");
        SEATS.replaceAll((id, s) -> new MatchSeat(s.matchId(), s.seatIndex(), s.type(), id,
                s.profileName(), s.displayName(), s.faction() == Faction.GUARDIAN
                        ? Faction.DESTRUCTION : Faction.GUARDIAN,
                s.lockedCharacterId(), s.difficulty(), s.statAssist(), s.pinnedCharacterId()));
    }

    public static void onSeatLocked(UUID playerId, CharacterType type) {
        MatchSeat seat = SEATS.get(playerId);
        if (seat == null || type == null) return;
        String display = seat.isAi() ? lockedAiDisplayName(type) : seat.displayName();
        MatchSeat updated = seat.withLockedCharacter(type.getId(), display);
        SEATS.put(playerId, updated);
        AiHeroPlayer ai = AI_PLAYERS.get(playerId);
        if (ai != null) {
            ai.setAiDisplayName(updated.displayName());
            refreshAiDisplayName(ai);
        }
    }

    public static String lockedAiDisplayName(CharacterType type) {
        String name = Component.translatable(type.nameKey()).getString();
        int sep = name.indexOf('·');
        String shortName = sep >= 0 && sep + 1 < name.length() ? name.substring(sep + 1) : name;
        return "[AI] " + shortName;
    }

    public static String unlockedAiDisplayName(int aiNumber) {
        return "[AI] " + aiNumber + " 号";
    }

    /** Generates an ASCII GameProfile name <= 16 chars guaranteed unique within this match and isolated from real stats. */
    public static String uniqueAiProfileName(UUID matchId, int seatIndex) {
        long bits = matchId.getMostSignificantBits() ^ matchId.getLeastSignificantBits();
        String suffix = String.format(java.util.Locale.ROOT, "%04x", (int) (bits & 0xFFFFL));
        return "myriad_ai_" + seatIndex + "_" + suffix;
    }

    /** Generates a match-local UUID guaranteed not to collide with online players, world entities, or existing seats. */
    public static UUID generateUniqueAiUuid(MinecraftServer server, Set<UUID> reservedIds) {
        for (int attempt = 0; attempt < 64; attempt++) {
            UUID candidate = UUID.randomUUID();
            if (!isUuidOccupied(server, candidate, reservedIds)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to allocate collision-free AI UUID");
    }

    public static boolean isUuidOccupied(MinecraftServer server, UUID candidate, Set<UUID> reservedIds) {
        if (candidate == null) return true;
        if (reservedIds != null && reservedIds.contains(candidate)) return true;
        if (SEATS.containsKey(candidate) || AI_PLAYERS.containsKey(candidate)) return true;
        if (server == null) return false;
        if (server.getPlayerList().getPlayer(candidate) != null) return true;
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(candidate) != null) return true;
        }
        return false;
    }

    public static void setController(UUID seatId, AiSeatController controller) {
        if (seatId == null) return;
        CONTROLLERS.put(seatId, controller == null ? AiSeatController.IDLE : controller);
        FaultTracker tracker = FAULTS.get(seatId);
        if (tracker != null) tracker.reset();
    }

    public static AiSeatController controller(UUID seatId) {
        return CONTROLLERS.getOrDefault(seatId, AiSeatController.IDLE);
    }

    /**
     * Spawns all clientless AI entities into the match arena at the start of the 10-second preparation
     * phase, syncing unlisted PlayerInfo profiles to eligible human observers BEFORE adding entities
     * to the world so clients always resolve PlayerInfo prior to AddEntity tracking packets.
     */
    public static List<AiHeroPlayer> spawnAiHeroes(MinecraftServer server, ServerLevel arena,
            Map<String, UUID> charPicks) {
        return spawnAiHeroes(server, arena, charPicks, null);
    }

    /** A remote duel must enter entity tracking at the actual gate, never at world spawn. */
    public static List<AiHeroPlayer> spawnAiHeroes(MinecraftServer server, ServerLevel arena,
            Map<String, UUID> charPicks, net.minecraft.world.phys.Vec3 spawn) {
        if (server == null || arena == null || activeMatchId == null) return List.of();
        List<AiHeroPlayer> spawned = new ArrayList<>();
        for (MatchSeat seat : List.copyOf(SEATS.values())) {
            if (!seat.isAi()) continue;
            AiHeroPlayer existing = AI_PLAYERS.get(seat.playerId());
            if (existing != null && !existing.isRemoved()) {
                spawned.add(existing);
                continue;
            }
            String profileName = seat.profileName().isBlank()
                    ? uniqueAiProfileName(activeMatchId, seat.seatIndex())
                    : seat.profileName();
            if (profileName.length() > 16) {
                profileName = profileName.substring(0, 16);
            }
            GameProfile profile = new GameProfile(seat.playerId(), profileName);
            AiHeroPlayer ai = new AiHeroPlayer(server, arena, profile, activeMatchId, seat.seatIndex(), seat.displayName());

            PlayerLifecycleSystem.clearMatchPlayerState(ai);
            PlayerLifecycleSystem.resetForHostSession(ai);
            PlayerData data = PlayerDataProvider.get(ai);
            data.beginQueueRound(activeMatchId);
            data.setFaction(seat.faction());

            String lockedRole = seat.lockedCharacterId();
            if (lockedRole.isEmpty() && charPicks != null) {
                for (Map.Entry<String, UUID> pick : charPicks.entrySet()) {
                    if (seat.playerId().equals(pick.getValue())) {
                        lockedRole = pick.getKey();
                        break;
                    }
                }
            }
            CharacterType role = CharacterType.byId(lockedRole);
            if (role != null) {
                data.setCharacterId(role.getId());
                data.setSkillPoints(Math.max(1, data.getSkillPoints()));
                CharacterActions.applyChosenCharacter(ai, data);
                MatchSeat updated = seat.withLockedCharacter(role.getId(), lockedAiDisplayName(role));
                SEATS.put(seat.playerId(), updated);
                ai.setAiDisplayName(updated.displayName());
            }

            AI_PLAYERS.put(seat.playerId(), ai);
            FAULTS.put(seat.playerId(), new FaultTracker());
            CONTROLLERS.computeIfAbsent(seat.playerId(), ignored -> {
                AiSeatController created = defaultControllerFactory.apply(SEATS.get(seat.playerId()));
                return created == null ? AiSeatController.IDLE : created;
            });
            spawned.add(ai);
        }

        if (spawned.isEmpty()) return List.of();

        // 1. Send unlisted PlayerInfo (listed = false) to all eligible online human observers FIRST.
        // setGameMode broadcasts UPDATE_GAME_MODE, so defer it until the viewer knows this profile.
        syncProfilesToAllEligibleViewers(server, spawned);

        // 2. Register entities into the arena ServerLevel (adds to level.players() and ChunkMap tracking).
        for (AiHeroPlayer ai : spawned) {
            if (spawn != null) ai.setPos(spawn);
            arena.addNewPlayer(ai);
            ai.aiConnection().resetPosition();
            ai.setGameMode(GameType.ADVENTURE);
        }

        // 3. Sync scoreboard team colors/names for spawned AI heroes.
        MatchTeams.sync(server);

        // 4. Notify controllers of spawn.
        for (AiHeroPlayer ai : spawned) {
            MatchSeat seat = SEATS.get(ai.getUUID());
            AiSeatController ctrl = controller(ai.getUUID());
            try {
                ctrl.onSpawn(ai, seat);
            } catch (Exception ex) {
                Myriad.LOGGER.error("[ai] controller onSpawn failed for seat {}", ai.seatIndex(), ex);
            }
        }
        return List.copyOf(spawned);
    }

    /** Sends unlisted PlayerInfo profiles for all currently active AI players to a newly joined/reconnected human. */
    static void retain(AiHeroPlayer body) {
        AI_PLAYERS.put(body.getUUID(),body);
        syncProfilesToAllEligibleViewers(body.level().getServer(),List.of(body));
        body.level().addNewPlayer(body);
        body.aiConnection().resetPosition();
    }

    static void release(AiHeroPlayer body) {
        AI_PLAYERS.remove(body.getUUID(),body);
        body.discardEphemeralResources();
        if (!body.isRemoved()) body.level().removePlayerImmediately(body, Entity.RemovalReason.DISCARDED);
    }

    public static void syncProfilesToViewer(ServerPlayer viewer) {
        if (viewer == null || viewer instanceof AiHeroPlayer || viewer.connection == null || AI_PLAYERS.isEmpty()) {
            return;
        }
        if (!isEligibleObserver(viewer)) return;
        List<ServerPlayer> active = new ArrayList<>();
        for (AiHeroPlayer ai : AI_PLAYERS.values()) {
            if (!ai.isRemoved() && !ai.hasDisconnected()) {
                active.add(ai);
            }
        }
        if (active.isEmpty()) return;
        viewer.connection.send(createUnlistedPlayerInfoPacket(active));
        SYNCED_VIEWERS.add(viewer.getUUID());
    }

    private static void syncProfilesToAllEligibleViewers(MinecraftServer server, List<AiHeroPlayer> targets) {
        if (server == null || targets.isEmpty()) return;
        List<ServerPlayer> cast = new ArrayList<>(targets);
        ClientboundPlayerInfoUpdatePacket packet = createUnlistedPlayerInfoPacket(cast);
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (viewer instanceof AiHeroPlayer || viewer.connection == null || !isEligibleObserver(viewer)) continue;
            viewer.connection.send(packet);
            SYNCED_VIEWERS.add(viewer.getUUID());
        }
    }

    public static void refreshAiDisplayName(AiHeroPlayer ai) {
        if (ai == null || ai.isRemoved() || ai.level().getServer() == null) return;
        MinecraftServer server = ai.level().getServer();
        ClientboundPlayerInfoUpdatePacket packet = new ClientboundPlayerInfoUpdatePacket(
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME, ai);
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (viewer instanceof AiHeroPlayer || viewer.connection == null) continue;
            if (!SYNCED_VIEWERS.contains(viewer.getUUID())) continue;
            viewer.connection.send(packet);
        }
    }

    /** Creates a PlayerInfo packet without UPDATE_LISTED so clients keep listed=false (never in vanilla tab list). */
    public static ClientboundPlayerInfoUpdatePacket createUnlistedPlayerInfoPacket(Collection<ServerPlayer> players) {
        return new ClientboundPlayerInfoUpdatePacket(UNLISTED_PROFILE_ACTIONS, players);
    }

    private static boolean isEligibleObserver(ServerPlayer viewer) {
        if (RealmSession.isManaged() && !RealmSession.isMember(viewer.getUUID())) {
            return false;
        }
        return true;
    }

    /**
     * Single-application combat assist hook invoked once per incoming damage event before shield consumption.
     * Applies outgoing damage multiplier for configured AI attackers and divides incoming damage by tankiness
     * multiplier for configured AI victims. Never alters human seats, public baselines, or non-PLAYING states.
     */
    public static float applyCombatAssist(Entity rawAttacker, LivingEntity victim, float amount) {
        return applyCombatAssist(rawAttacker, rawAttacker, victim, amount);
    }

    public static float applyCombatAssist(Entity rawAttacker, Entity direct, LivingEntity victim, float amount) {
        if (!Float.isFinite(amount) || amount <= 0.0F) {
            return amount;
        }
        GameManager gm = GameManager.get();
        if (gm == null || gm.getPhase() != GameManager.Phase.PLAYING) {
            return amount;
        }
        float adjusted = amount;
        Entity resolvedAttacker = rawAttacker instanceof Projectile proj && proj.getOwner() != null
                ? proj.getOwner() : rawAttacker;
        if (resolvedAttacker instanceof ServerPlayer actor && MatchControl.origin(actor,direct))
            adjusted=MatchControl.offensiveAssist().scaleOutgoingDamage(adjusted);
        else if (resolvedAttacker instanceof AiHeroPlayer aiAttacker
                && isRegisteredAiForCurrentMatch(aiAttacker)
                && !TrainingMode.isEnabled(aiAttacker)) {
            MatchSeat seat = SEATS.get(aiAttacker.getUUID());
            if (seat != null && seat.isAi()) {
                adjusted = seat.statAssist().scaleOutgoingDamage(adjusted);
            }
        }
        // A surviving twin's real second body has the same duel seat. Paper actors
        // and the direct ring health loss have no combat mitigation transaction.
        if (com.myriad.game.duel.Duels.active() && com.myriad.character.skills.huzuo.TwinState.isPartner(victim)) {
            victim = com.myriad.character.skills.huzuo.TwinState.owner(victim);
        }
        if (victim instanceof ServerPlayer actor && MatchControl.driving(actor))
            adjusted=MatchControl.assist(actor).scaleIncomingDamage(adjusted);
        else if (victim instanceof AiHeroPlayer aiVictim
                && isRegisteredAiForCurrentMatch(aiVictim)
                && !TrainingMode.isEnabled(aiVictim)) {
            MatchSeat seat = SEATS.get(aiVictim.getUUID());
            if (seat != null && seat.isAi()) {
                adjusted = seat.statAssist().scaleIncomingDamage(adjusted);
            }
        }
        return adjusted;
    }

    /**
     * Single-application gold/XP income assist hook for this seat only.
     * Opening 500 gold (grantOpeningPurse) bypasses this hook and stays fixed at 500.
     */
    public static int scaleXp(ServerPlayer player, int amount) {
        if (MatchControl.driving(player)) return MatchControl.assist(player).scaleXp(amount);
        if (amount <= 0 || !(player instanceof AiHeroPlayer ai)) {
            return amount;
        }
        GameManager gm = GameManager.get();
        if (gm == null || gm.getPhase() != GameManager.Phase.PLAYING
                || TrainingMode.isEnabled(ai)
                || !isRegisteredAiForCurrentMatch(ai)) {
            return amount;
        }
        MatchSeat seat = SEATS.get(ai.getUUID());
        if (seat == null || !seat.isAi()) {
            return amount;
        }
        return seat.statAssist().scaleXp(amount);
    }

    public static int scaleIncome(ServerPlayer player, int amount) {
        if (MatchControl.driving(player)) return MatchControl.assist(player).scaleIncome(amount);
        if (amount <= 0 || !(player instanceof AiHeroPlayer ai)) {
            return amount;
        }
        GameManager gm = GameManager.get();
        if (gm == null || gm.getPhase() != GameManager.Phase.PLAYING
                || TrainingMode.isEnabled(ai)
                || !isRegisteredAiForCurrentMatch(ai)) {
            return amount;
        }
        MatchSeat seat = SEATS.get(ai.getUUID());
        if (seat == null || !seat.isAi()) {
            return amount;
        }
        return seat.statAssist().scaleIncome(amount);
    }

    /** Called immediately on hero death to clear AI targets, paths, and pending inputs for this life. */
    public static void onHeroDeath(ServerPlayer player) {
        if (!(player instanceof AiHeroPlayer ai) || !isRegisteredAi(ai)) return;
        ai.aiConnection().clearWorldEffects();
        ai.motion().clearLifeState();
        VanillaMeleeAttack.cancelBuffered(ai);
        ai.pollInputFailure();
        MatchSeat seat = SEATS.get(ai.getUUID());
        AiSeatController ctrl = CONTROLLERS.get(ai.getUUID());
        if (ctrl != null && seat != null) {
            try {
                ctrl.onDeath(ai, seat);
            } catch (Exception ex) {
                Myriad.LOGGER.error("[ai] controller onDeath failed for seat {}", seat.seatIndex(), ex);
            }
        }
    }

    /** Start the live lane's 60-tick tickets during the existing countdown. Never
     * synchronously load terrain or publish a path through an unverified chunk. */
    private static void prepareMidLane(MinecraftServer server, ServerLevel arena, long remaining) {
        if (remaining <= 0 || remaining % 20 != 0 || server.isPaused() || server.tickRateManager().isFrozen()) return;
        for (AiHeroPlayer ai : AI_PLAYERS.values()) {
            if (!isRegisteredAi(ai) || ai.level() != arena || ai.isRemoved() || ai.hasDisconnected()
                    || TrainingMode.isEnabled(ai)) continue;
            var lane = LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.GUARDIAN);
            if (lane.size() < 2 || lane.size() > LaneSystem.MAX_PATH_POINTS) return;
            // Even a misconfigured route must fit a single arena before requesting tickets.
            double length = 0;
            for (int i = 1; i < lane.size(); ++i) {
                var a = lane.get(i - 1);
                var b = lane.get(i);
                length += Math.hypot((double) b.getX() - a.getX(), (double) b.getZ() - a.getZ());
                if (length > 512) return;
            }
            CombatChunks.holdLaneRoute(arena, lane);
            return;
        }
    }

    /**
     * In 26.3 vanilla tallies tickTimesNanos before Fabric's END_SERVER_TICK, omitting the
     * match, AI, lanes and vision. Measure from before tickChildren through the default end
     * callbacks, excluding sleep. Consume only the previous, fully completed playing tick.
     */
    private static final class ServerWorkTimer {
        int tick;
        long targetNanos;
        long startedNanos;
        long completedNanos;
        long gameTime = Long.MIN_VALUE;
        boolean playing;

        static long target(MinecraftServer server) {
            var rate = server.tickRateManager();
            return server.isPaused() || rate.isFrozen() || rate.isSprinting() || !rate.runsNormally()
                    ? 0L : rate.nanosecondsPerTick();
        }

        void start(MinecraftServer server) {
            long target = target(server);
            if (server.getTickCount() != tick + 1 || targetNanos != target) completedNanos = 0L;
            tick = server.getTickCount();
            targetNanos = target;
            playing = false;
            if (target > 0) startedNanos = System.nanoTime();
        }

        boolean valid(MinecraftServer server) {
            return targetNanos > 0 && server.getTickCount() == tick && target(server) == targetNanos;
        }

        void observe(MinecraftServer server, long now) {
            boolean consecutive = gameTime == now - 1 && valid(server);
            AiSchedulerBudget.observeServerTick(now, consecutive ? completedNanos : 0L, targetNanos);
            completedNanos = 0L;
            gameTime = now;
            playing = true;
        }

        void finish(MinecraftServer server) {
            completedNanos = playing && valid(server) && server.overworld().getGameTime() == gameTime
                    ? System.nanoTime() - startedNanos : 0L;
            playing = false;
        }
    }

    public static void startServerWork(MinecraftServer server) {
        if (workTimer != null) workTimer.start(server);
    }

    public static void finishServerWork(MinecraftServer server) {
        if (workTimer != null) workTimer.finish(server);
    }

    /**
     * Main per-server-tick AI execution loop: runs controller decisions, single-tick authoritative
     * movement & player ticks, BaseRules, and abnormal stall detection/recovery/abort fallback.
     */
    public static void tickServer(MinecraftServer server, long gameTime) {
        if (server == null || AI_PLAYERS.isEmpty()) return;
        GameManager gm = GameManager.get();
        if (gm == null || !ModState.isEnabled()) {
            cleanup(server);
            return;
        }
        GameManager.Phase phase = gm.getPhase();
        if (phase != GameManager.Phase.PLAYING && phase != GameManager.Phase.PICKING) {
            return;
        }
        ServerLevel arena = MatchArena.arenaLevel(server);
        if (arena == null) return;
        if (phase == GameManager.Phase.PICKING) {
            prepareMidLane(server, arena, gm.queuePreparationDeadline() - gameTime);
            com.myriad.game.ai.engine.AiArenaNavGrid.prewarm(arena, gameTime);
        }

        // Include ticks spent waiting for respawn in the match-wide AI time distribution.
        if (phase == GameManager.Phase.PLAYING) {
            if (workTimer!=null) workTimer.observe(server, gameTime);
        }
        // Snapshot iteration list so an abort/cleanup inside the loop exits safely.
        List<UUID> ids = new ArrayList<>(AI_PLAYERS.keySet());
        for (UUID id : ids) {
            AiHeroPlayer ai = AI_PLAYERS.get(id);
            MatchSeat seat = SEATS.get(id);
            if (ai == null || seat == null || seat.isHuman()) continue;
            FaultTracker fault = FAULTS.computeIfAbsent(id, ignored -> new FaultTracker());
            AiSeatController ctrl = CONTROLLERS.getOrDefault(id, AiSeatController.IDLE);

            boolean entityBroken = ai.isRemoved() || ai.hasDisconnected() || ai.level() != arena;
            boolean threw = false;
            String faultReason = "";

            if (entityBroken) {
                faultReason = "entity_invalid";
            } else {
                if (phase == GameManager.Phase.PLAYING
                        && ai.isAlive()
                        && !ai.isSpectator()
                        && !HeroRespawnSystem.isWaiting(ai)) {
                    try {
                        var battle=GameManager.skyBattle();
                        var trial = GameManager.realmTrial();
                        if (battle != null && battle.guide(ai, gameTime)
                                || trial != null && trial.guide(ai, gameTime))
                            ctrl.tickProgressionOnly(ai,seat,AiActionGateway.INSTANCE,gameTime);
                        else ctrl.tick(ai, seat, ai.motion(), AiActionGateway.INSTANCE, gameTime);
                    } catch (Exception ex) {
                        threw = true;
                        faultReason = "controller_exception:" + ex.getClass().getSimpleName();
                        Myriad.LOGGER.error("[ai] controller tick threw for seat {} ({})",
                                seat.seatIndex(), seat.displayName(), ex);
                    }
                } else if (phase == GameManager.Phase.PLAYING || gm.canPrepare(ai)) {
                    try {
                        ctrl.tickProgressionOnly(ai, seat, AiActionGateway.INSTANCE, gameTime);
                    } catch (Exception ex) {
                        Myriad.LOGGER.debug("[ai] progression tick failed for seat {}: {}",
                                seat.seatIndex(), ex.getMessage());
                    }
                }
                ai.tickAuthoritative(gameTime);
                BaseRules.tick(ai);
            }

            if (phase != GameManager.Phase.PLAYING) {
                fault.reset();
                continue;
            }

            boolean legitimatePause = !entityBroken && isLegitimatelyPaused(ai, ctrl, gameTime);
            boolean stalled = entityBroken || threw || (!legitimatePause && ctrl.isFaulted());
            if (!stalled) {
                fault.reset();
                continue;
            }
            if (faultReason.isEmpty()) {
                faultReason = "controller_faulted";
            }
            if (!fault.active()) {
                fault.faultStartedTick = gameTime;
                fault.lastRecoveryAttemptTick = gameTime;
                fault.lastReason = faultReason;
                attemptSilentRecovery(ai, seat, ctrl, fault, gameTime);
            } else if (gameTime - fault.faultStartedTick >= faultRecoveryTicks) {
                Myriad.LOGGER.warn("[ai] seat {} ({}) unrecoverable after {} ticks ({}); aborting match with no penalty",
                        seat.seatIndex(), seat.displayName(), gameTime - fault.faultStartedTick, fault.lastReason);
                gm.abortAiMatchDueToFault(server, seat, fault.lastReason);
                return;
            } else if (gameTime - fault.lastRecoveryAttemptTick >= RECOVERY_RETRY_INTERVAL_TICKS) {
                fault.lastReason = faultReason;
                attemptSilentRecovery(ai, seat, ctrl, fault, gameTime);
            }
        }
        if (phase == GameManager.Phase.PLAYING) {
            AiMatchTelemetry.sampleTick(server, gm, gameTime);
        }
    }

    /** Distinguishes legitimate waiting, respawn, hard control, or channeling from abnormal stalls. */
    public static boolean isLegitimatelyPaused(AiHeroPlayer ai, AiSeatController controller, long gameTime) {
        if (ai == null || !ai.isAlive() || ai.isSpectator() || HeroRespawnSystem.isWaiting(ai)) {
            return true;
        }
        PlayerData data = PlayerDataProvider.get(ai);
        if (data != null && (data.getBuff("g1_stun") > 0
                || data.getBuff("g1_root") > 0
                || RivetPush.rootRemaining(ai) > 0)) {
            return true;
        }
        if (AbilityRuntime.channeling(ai)
                || AbilityRuntime.ownsLeapPosition(ai)
                || SkillChargeSystem.active(ai)
                || RecallSystem.isChanneling(ai)) {
            return true;
        }
        try {
            return controller != null && controller.isLegitimatelyWaiting(ai, gameTime);
        } catch (Exception ex) {
            return false;
        }
    }

    private static void attemptSilentRecovery(AiHeroPlayer ai, MatchSeat seat, AiSeatController controller,
            FaultTracker fault, long gameTime) {
        fault.lastRecoveryAttemptTick = gameTime;
        fault.recoveryAttempts++;
        ai.motion().clearLifeState();
        VanillaMeleeAttack.cancelBuffered(ai);
        ai.pollInputFailure();
        if (controller != null) {
            try {
                controller.onRecover(ai, seat);
            } catch (Exception ex) {
                Myriad.LOGGER.debug("[ai] silent recovery attempt {} failed for seat {}: {}",
                        fault.recoveryAttempts, seat.seatIndex(), ex.getMessage());
            }
        }
    }

    public static int recoveryAttemptsFor(UUID seatId) {
        FaultTracker tracker = FAULTS.get(seatId);
        return tracker == null ? 0 : tracker.recoveryAttempts;
    }

    public static boolean isFaulting(UUID seatId) {
        FaultTracker tracker = FAULTS.get(seatId);
        return tracker != null && tracker.active();
    }

    /**
     * Idempotent full cleanup: stops all AI controllers, clears cast ownership, entities, observer
     * PlayerInfo profiles, scoreboard team entries, and connection adapters. Safe to call repeatedly.
     */
    public static void cleanup(MinecraftServer server) {
        MatchControl.clear();
        List<AiHeroPlayer> players = new ArrayList<>(AI_PLAYERS.values());
        List<UUID> removedIds = new ArrayList<>();

        for (AiHeroPlayer ai : players) {
            UUID id = ai.getUUID();
            removedIds.add(id);
            MatchSeat seat = SEATS.get(id);
            AiSeatController ctrl = CONTROLLERS.remove(id);
            if (ctrl != null && seat != null) {
                try {
                    ctrl.onCleanup(ai, seat);
                } catch (Exception ex) {
                    Myriad.LOGGER.warn("[ai] controller cleanup threw for seat {}", seat.seatIndex(), ex);
                }
            }
            PlayerLifecycleSystem.clearMatchPlayerState(ai);
            BaseRules.logout(ai);
            TacticalSupplySystem.clearPlayer(ai);
            VisionSystem.clearPlayer(ai);
            SkillChargeSystem.clear(ai);
            KnockbackBuffer.clear(id);
            ControlStatusSystem.forget(id);
            DeathRecaps.forget(id);
            VanillaMeleeAttack.clear(id);
            if (server != null) {
                HeroRespawnSystem.reset(server, List.of(id));
                MatchTeams.removePlayer(server, ai);
            }
            ai.discardEphemeralResources();
            if (!ai.isRemoved()) {
                ai.level().removePlayerImmediately(ai, Entity.RemovalReason.DISCARDED);
            }
        }

        if (server != null && !removedIds.isEmpty()) {
            ClientboundPlayerInfoRemovePacket removePacket = new ClientboundPlayerInfoRemovePacket(removedIds);
            for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
                if (viewer instanceof AiHeroPlayer || viewer.connection == null) continue;
                if (SYNCED_VIEWERS.contains(viewer.getUUID())) {
                    viewer.connection.send(removePacket);
                }
            }
        }

        AI_PLAYERS.clear();
        CONTROLLERS.clear();
        FAULTS.clear();
        SEATS.clear();
        SYNCED_VIEWERS.clear();
        activeMatchId = null;
        workTimer = null;
        AiSchedulerBudget.clearPressure();
        com.myriad.game.ai.engine.AiArenaNavGrid.clear();
        com.myriad.game.ai.tactics.AiTeamCoordinator.clearGlobal();
        com.myriad.game.ai.tactics.AiTeamSignalCoordinator.clearGlobal();
    }

    public static Set<UUID> syncedViewersSnapshot() {
        return Collections.unmodifiableSet(new HashSet<>(SYNCED_VIEWERS));
    }
}
