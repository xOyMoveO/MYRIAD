package com.myriad.game.lobby;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.lane.LaneSystem;
import com.myriad.integration.RealmSession;
import com.myriad.network.Packets;
import com.myriad.network.payload.AiLobbyActionPayload;
import com.myriad.network.payload.AiLobbySnapshotPayload;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Server-thread coordinator for singleplayer AI 3v3 entry, dedicated/multiplayer 15s voluntary
 * AI-fill invitations, slot difficulty/stat-assist overrides, and single-arena fairness arbitration.
 */
public final class AiLobbyManager {
    public static final int INVITE_INITIAL_TICKS = 15 * 20;
    public static final int INVITE_EXTEND_TICKS = 5 * 20;
    public static final int INVITE_OPPOSING_ALERT_TICKS = 10 * 20;
    public static final int INVITE_HARD_CAP_TICKS = 30 * 20;
    public static final int INVITE_SWITCH_LOCK_WINDOW_TICKS = 5 * 20;
    public static final int SWITCH_COOLDOWN_TICKS = 2 * 20;
    public static final int HOST_CANCEL_COOLDOWN_TICKS = 15 * 20;
    public static final int MAX_INVITE_HUMANS = 5;

    private static final Map<UUID, AiLobbyConfig> SOLO_CONFIGS = new HashMap<>();
    private static final Map<UUID, AiLobbyConfig> SOLO_REMATCH_PREFS = new HashMap<>();
    private static final Map<UUID, MultiplayerPref> MULTIPLAYER_PREFS = new HashMap<>();
    private static final Map<UUID, Long> HOST_CANCEL_COOLDOWN_UNTIL = new HashMap<>();
    private static final Map<UUID, String> LAST_FEEDBACK = new HashMap<>();
    private static final Map<UUID, AiLobbySnapshotPayload> LAST_SENT = new HashMap<>();

    private static InviteSession activeInvite;
    private static long nextToken = 1000L;
    private static Random rng = new Random();
    private static Boolean soloModeOverrideForTest;
    private static Boolean routeReadyOverrideForTest;

    public record MultiplayerPref(AiLobbyConfig.TeamSplitMode splitMode, AiLobbyConfig config) {}

    private static final class InviteSession {
        final long token;
        final UUID hostId;
        final String hostName;
        final AiLobbyConfig.TeamSplitMode splitMode;
        final AiLobbyConfig config; // locked snapshot (slot overrides update only when a human vacates a slot)
        final UUID[] slots = new UUID[AiLobbyConfig.TOTAL_SLOTS];
        final Map<UUID, String> names = new HashMap<>();
        final Map<UUID, Long> switchCooldownUntil = new HashMap<>();
        final long createdTick;
        final long hardCapTick;
        long deadlineTick;
        boolean opposingHumansAlerted;

        InviteSession(long token, UUID hostId, String hostName,
                AiLobbyConfig.TeamSplitMode splitMode, AiLobbyConfig config, long now) {
            this.token = token;
            this.hostId = hostId;
            this.hostName = hostName;
            this.splitMode = splitMode;
            this.config = config.copy();
            this.createdTick = now;
            this.deadlineTick = now + INVITE_INITIAL_TICKS;
            this.hardCapTick = now + INVITE_HARD_CAP_TICKS;
        }

        int slotOf(UUID id) {
            if (id == null) return -1;
            for (int i = 0; i < slots.length; i++) {
                if (id.equals(slots[i])) return i;
            }
            return -1;
        }

        boolean contains(UUID id) {
            return slotOf(id) >= 0;
        }

        int humanCount() {
            int n = 0;
            for (UUID id : slots) if (id != null) n++;
            return n;
        }

        int alphaHumanCount() {
            int n = 0;
            for (int i = 0; i < AiLobbyConfig.TEAM_SLOTS; i++) if (slots[i] != null) n++;
            return n;
        }

        int betaHumanCount() {
            int n = 0;
            for (int i = AiLobbyConfig.TEAM_SLOTS; i < AiLobbyConfig.TOTAL_SLOTS; i++) if (slots[i] != null) n++;
            return n;
        }

        boolean hasOpposingHumans() {
            if (splitMode == AiLobbyConfig.TeamSplitMode.RANDOM_BALANCED) {
                return humanCount() >= 2;
            }
            return alphaHumanCount() > 0 && betaHumanCount() > 0;
        }

        List<UUID> memberIds() {
            List<UUID> out = new ArrayList<>();
            for (UUID id : slots) if (id != null) out.add(id);
            return out;
        }

        boolean[] occupiedMask() {
            boolean[] mask = new boolean[AiLobbyConfig.TOTAL_SLOTS];
            for (int i = 0; i < slots.length; i++) mask[i] = slots[i] != null;
            return mask;
        }

        /** Finds the best free slot on the requested team, preferring an un-customized slot to keep AI overrides. */
        int findFreeSlot(boolean alpha) {
            int start = alpha ? 0 : AiLobbyConfig.TEAM_SLOTS;
            int end = start + AiLobbyConfig.TEAM_SLOTS;
            int fallback = -1;
            for (int i = start; i < end; i++) {
                if (slots[i] == null) {
                    if (!config.hasSlotOverride(i)) return i;
                    if (fallback < 0) fallback = i;
                }
            }
            return fallback;
        }
    }

    private AiLobbyManager() {}

    public static void clear() {
        SOLO_CONFIGS.clear();
        SOLO_REMATCH_PREFS.clear();
        MULTIPLAYER_PREFS.clear();
        HOST_CANCEL_COOLDOWN_UNTIL.clear();
        LAST_FEEDBACK.clear();
        LAST_SENT.clear();
        activeInvite = null;
        soloModeOverrideForTest = null;
        routeReadyOverrideForTest = null;
    }

    public static void setSoloModeOverrideForTest(Boolean solo) {
        soloModeOverrideForTest = solo;
    }

    public static void setRouteReadyOverrideForTest(Boolean ready) {
        routeReadyOverrideForTest = ready;
    }

    public static void setRngForTest(Random custom) {
        rng = custom == null ? new Random() : custom;
    }

    public static boolean isSoloMode(MinecraftServer server) {
        if (soloModeOverrideForTest != null) return soloModeOverrideForTest;
        if (server == null) return false;
        return !server.isDedicatedServer()
                && !server.isPublished()
                && server.getPlayerList().getPlayerCount() <= 1;
    }

    public static boolean isInviteActive() {
        return activeInvite != null;
    }

    public static long activeInviteToken() {
        return activeInvite == null ? 0L : activeInvite.token;
    }

    public static boolean isInActiveInvite(UUID id) {
        return activeInvite != null && activeInvite.contains(id);
    }

    /** External queue fairness rule: blocked iff external >= 2 and external > inviteHumans (1v2 blocked, 1v1 & 2v2 ok). */
    public static boolean blockedByExternalQueue(int inviteHumanCount, int externalPureQueueCount) {
        return externalPureQueueCount >= 2 && externalPureQueueCount > inviteHumanCount;
    }

    /** AI-specific route readiness check (independent of pure human arena readiness). */
    public static boolean isAiRouteReady(MinecraftServer server) {
        if (routeReadyOverrideForTest != null) return routeReadyOverrideForTest;
        if (server == null || MatchArena.active() != MatchArena.Mode.DUEL) return false;
        BlockPos gFountain = LaneSystem.fountainPoint(Faction.GUARDIAN);
        BlockPos dFountain = LaneSystem.fountainPoint(Faction.DESTRUCTION);
        BlockPos gCrystal = LaneSystem.crystalPoint(Faction.GUARDIAN);
        BlockPos dCrystal = LaneSystem.crystalPoint(Faction.DESTRUCTION);
        if (gFountain == null || dFountain == null || gCrystal == null || dCrystal == null) return false;
        double dx = gFountain.getX() - dFountain.getX();
        double dz = gFountain.getZ() - dFountain.getZ();
        if (dx * dx + dz * dz < 16.0) return false;
        var gPath = LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.GUARDIAN);
        var dPath = LaneSystem.orderedPath(LaneSystem.Lane.MID, Faction.DESTRUCTION);
        return gPath.size() >= 2 && dPath.size() >= 2;
    }

    public static String availabilityReason(MinecraftServer server, UUID viewerId, boolean arenaReady) {
        if (server == null || !ModState.isEnabled()) return "disabled";
        if (MatchArena.active() != MatchArena.Mode.DUEL) return "mode_not_3v3";
        GameManager gm = GameManager.get();
        if (gm == null || gm.getPhase() != GameManager.Phase.WAITING) return "occupied";
        if (!arenaReady) return "unready";
        if (!isAiRouteReady(server)) return "ai_route_missing";
        if (QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) >= MatchArena.Mode.DUEL.teamSize * 2) return "queue_full";
        if (QueueLobby.isProposalActive(MatchArena.Mode.DUEL)) return "proposal_active";
        if (viewerId != null && activeInvite == null) {
            long now = server.overworld().getGameTime();
            long until = HOST_CANCEL_COOLDOWN_UNTIL.getOrDefault(viewerId, -1L);
            if (now < until) return "cancel_cooldown";
        }
        return "";
    }

    /** Called by QueueLobby BEFORE invite deadline lock whenever the pure 3v3 queue reaches 6 players. */
    public static void cancelInviteForFullPureQueue(MinecraftServer server) {
        if (activeInvite == null) return;
        cancelInvite(server, "message.myriad.ai_invite.cancelled_full_queue", false);
    }

    public static void onArenaModeOrReadinessChanged(MinecraftServer server) {
        if (activeInvite == null) return;
        if (MatchArena.active() != MatchArena.Mode.DUEL || !isAiRouteReady(server)) {
            cancelInvite(server, "message.myriad.ai_invite.cancelled_arena_invalid", false);
        }
    }

    public static void onDisconnect(MinecraftServer server, UUID playerId) {
        if (playerId == null) return;
        LAST_SENT.remove(playerId);
        LAST_FEEDBACK.remove(playerId);
        if (activeInvite != null && activeInvite.contains(playerId)) {
            cancelInvite(server, "message.myriad.ai_invite.cancelled_disconnect", false);
        }
    }

    public static void removeMember(MinecraftServer server, UUID playerId) {
        onDisconnect(server, playerId);
        SOLO_CONFIGS.remove(playerId);
        HOST_CANCEL_COOLDOWN_UNTIL.remove(playerId);
    }

    public static AiLobbyConfig soloConfigOf(UUID playerId) {
        return SOLO_CONFIGS.computeIfAbsent(playerId, k -> AiLobbyConfig.defaults());
    }

    public static AiLobbyConfig lastSoloRematchPref(UUID playerId) {
        AiLobbyConfig pref = SOLO_REMATCH_PREFS.get(playerId);
        return pref == null ? null : pref.copy();
    }

    public static MultiplayerPref lastMultiplayerPref(UUID playerId) {
        return MULTIPLAYER_PREFS.get(playerId);
    }

    /**
     * Ticks invite lifecycle after QueueLobby has already prioritized any full 6-human queue and
     * short-handed proposal checks.
     */
    public static void tick(MinecraftServer server, boolean arenaReady) {
        if (server == null) return;
        if (!HOST_CANCEL_COOLDOWN_UNTIL.isEmpty()) {
            long tick = server.overworld().getGameTime();
            var entries = HOST_CANCEL_COOLDOWN_UNTIL.entrySet().iterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                long remaining = entry.getValue() - tick;
                if (remaining > 0 && remaining % 20 != 0) continue;
                var player = server.getPlayerList().getPlayer(entry.getKey());
                if (remaining <= 0) entries.remove();
                if (player != null && ModState.isActiveFor(player)) sendChanged(player);
            }
        }
        if (activeInvite == null) return;
        GameManager gm = GameManager.get();
        if (!ModState.isEnabled() || MatchArena.active() != MatchArena.Mode.DUEL
                || gm == null || gm.getPhase() != GameManager.Phase.WAITING
                || !arenaReady || !isAiRouteReady(server)) {
            cancelInvite(server, "message.myriad.ai_invite.cancelled_arena_invalid", false);
            return;
        }
        // Verify all invite members are still online and authorized.
        for (UUID memberId : activeInvite.memberIds()) {
            ServerPlayer sp = server.getPlayerList().getPlayer(memberId);
            if (sp == null || (RealmSession.isManaged() && !RealmSession.isMember(memberId))) {
                cancelInvite(server, "message.myriad.ai_invite.cancelled_disconnect", false);
                return;
            }
        }
        long now = server.overworld().getGameTime();
        if (now >= activeInvite.deadlineTick) {
            tryLockInvite(server);
        }
    }

    /** Entry point for client C2S AiLobbyActionPayload packets (also callable from automated tests). */
    public static boolean handle(ServerPlayer player, AiLobbyActionPayload payload) {
        if (player == null || payload == null) return false;
        MinecraftServer server = player.level().getServer();
        if (server == null || !ModState.isActiveFor(player) || GameManager.get() == null) {
            sync(player);
            return false;
        }
        if (PartyLobby.grouped(player.getUUID()) && !"refresh".equals(payload.action())) {
            setFeedback(player.getUUID(), "grouped");
            sync(player);
            return false;
        }
        boolean arenaReady = MatchArena.refreshReadiness(server);
        // Always let full 6-human queue preempt before processing AI lobby actions.
        if (QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) >= MatchArena.Mode.DUEL.teamSize * 2) {
            QueueLobby.tick(server);
            if (GameManager.get().getPhase() != GameManager.Phase.WAITING) {
                setFeedback(player.getUUID(), "queue_full");
                sync(player);
                return false;
            }
        }
        // An input can arrive after the clock advances but before the next QueueLobby tick.
        // Never extend a completed invitation, or apply an old intent to the next invitation.
        if (activeInvite != null && payload.action().startsWith("invite_")
                && server.overworld().getGameTime() >= activeInvite.deadlineTick) {
            QueueLobby.tick(server);
            setFeedback(player.getUUID(), "stale_invite");
            sync(player);
            return false;
        }
        boolean ok = switch (payload.action()) {
            case "refresh" -> {
                sync(player);
                yield true;
            }
            case "solo_update" -> handleSoloUpdate(server, player, payload.configJson());
            case "solo_reset_auto" -> handleSoloResetAuto(player);
            case "solo_start" -> handleSoloStart(server, player, payload.configJson(), arenaReady);
            case "solo_rematch" -> handleSoloRematch(server, player, arenaReady);
            case "invite_create" -> handleInviteCreate(server, player, List.of(),
                    AiLobbyConfig.TeamSplitMode.byId(payload.splitMode()), payload.configJson(), arenaReady);
            case "invite_join" -> handleInviteJoin(server, player, payload.token());
            case "invite_switch" -> handleInviteSwitch(server, player, payload.token());
            case "invite_leave" -> handleInviteLeave(server, player, payload.token());
            default -> false;
        };
        QueueLobby.notifyLobbyChanged();
        broadcastSnapshots(server);
        return ok;
    }

    /**
     * Programmatic helper supporting group initiation (e.g. 2 friends initiating against 2 external waiters)
     * using the exact same arbitration and validation pipeline as {@link #handle}.
     */
    public static boolean createInviteWithCoMembers(
            MinecraftServer server,
            ServerPlayer host,
            List<ServerPlayer> coMembers,
            AiLobbyConfig.TeamSplitMode splitMode,
            AiLobbyConfig config) {
        if (server == null || host == null) return false;
        boolean arenaReady = MatchArena.refreshReadiness(server);
        boolean ok = handleInviteCreate(server, host, coMembers == null ? List.of() : coMembers,
                splitMode == null ? AiLobbyConfig.TeamSplitMode.MANUAL_SIDES : splitMode,
                config == null ? "" : config.toJsonString(), arenaReady);
        QueueLobby.notifyLobbyChanged();
        broadcastSnapshots(server);
        return ok;
    }

    private static boolean handleSoloUpdate(MinecraftServer server, ServerPlayer player, String configJson) {
        if (!isSoloMode(server)) {
            setFeedback(player.getUUID(), "not_solo_mode");
            return false;
        }
        AiLobbyConfig parsed = AiLobbyConfig.parseStrict(configJson);
        if (parsed == null) {
            setFeedback(player.getUUID(), "invalid_config");
            return false;
        }
        var check = parsed.validate(true);
        if (!check.valid()) {
            setFeedback(player.getUUID(), check.reason());
            return false;
        }
        SOLO_CONFIGS.put(player.getUUID(), parsed);
        setFeedback(player.getUUID(), "");
        return true;
    }

    private static boolean handleSoloResetAuto(ServerPlayer player) {
        AiLobbyConfig cfg = soloConfigOf(player.getUUID()).copy().resetAllAuto();
        SOLO_CONFIGS.put(player.getUUID(), cfg);
        setFeedback(player.getUUID(), "reset_auto_done");
        return true;
    }

    private static boolean handleSoloStart(MinecraftServer server, ServerPlayer player,
            String configJson, boolean arenaReady) {
        if (!isSoloMode(server)) {
            setFeedback(player.getUUID(), "not_solo_mode");
            return false;
        }
        String reason = availabilityReason(server, player.getUUID(), arenaReady);
        if (!reason.isEmpty()) {
            setFeedback(player.getUUID(), reason);
            return false;
        }
        AiLobbyConfig cfg;
        if (configJson != null && !configJson.isBlank()) {
            cfg = AiLobbyConfig.parseStrict(configJson);
            if (cfg == null) {
                setFeedback(player.getUUID(), "invalid_config");
                return false;
            }
        } else {
            cfg = soloConfigOf(player.getUUID()).copy();
        }
        var check = cfg.validate(true);
        if (!check.valid()) {
            setFeedback(player.getUUID(), check.reason());
            return false;
        }
        SOLO_CONFIGS.put(player.getUUID(), cfg.copy());
        return lockSoloMatch(server, player, cfg);
    }

    private static boolean handleSoloRematch(MinecraftServer server, ServerPlayer player, boolean arenaReady) {
        if (!isSoloMode(server)) {
            setFeedback(player.getUUID(), "not_solo_mode");
            return false;
        }
        String reason = availabilityReason(server, player.getUUID(), arenaReady);
        if (!reason.isEmpty()) {
            setFeedback(player.getUUID(), reason);
            return false;
        }
        AiLobbyConfig pref = SOLO_REMATCH_PREFS.get(player.getUUID());
        AiLobbyConfig cfg = pref == null ? soloConfigOf(player.getUUID()).copy() : pref.copy();
        var check = cfg.validate(true);
        if (!check.valid()) {
            setFeedback(player.getUUID(), check.reason());
            return false;
        }
        SOLO_CONFIGS.put(player.getUUID(), cfg.copy());
        return lockSoloMatch(server, player, cfg);
    }

    private static boolean lockSoloMatch(MinecraftServer server, ServerPlayer player, AiLobbyConfig cfg) {
        boolean alphaIsGuardian = rng.nextBoolean();
        Faction alphaFaction = alphaIsGuardian ? Faction.GUARDIAN : Faction.DESTRUCTION;
        Faction betaFaction = alphaIsGuardian ? Faction.DESTRUCTION : Faction.GUARDIAN;

        List<MatchSeat.Spec> specs = new ArrayList<>(AiLobbyConfig.TOTAL_SLOTS);
        // Slot 0: the solo human player
        specs.add(MatchSeat.Spec.human(player.getUUID(), player.getName().getString(), alphaFaction));
        // Slots 1..2: Alpha AI teammates; Slots 3..5: Beta AI enemies
        for (int i = 1; i < AiLobbyConfig.TOTAL_SLOTS; i++) {
            Faction faction = AiLobbyConfig.isAlpha(i) ? alphaFaction : betaFaction;
            specs.add(MatchSeat.Spec.ai(
                    faction,
                    cfg.effectiveDifficulty(i),
                    cfg.effectiveAssist(i),
                    cfg.slotPinnedRole(i)));
        }
        if (!GameManager.get().startSeatedMatch(server, List.of(player), specs)) {
            setFeedback(player.getUUID(), "lock_failed");
            return false;
        }
        // Only remove from pure queue AFTER atomic lock succeeds.
        QueueLobby.removeMatchedHumans(List.of(player.getUUID()));
        SOLO_REMATCH_PREFS.put(player.getUUID(), cfg.copy());
        setFeedback(player.getUUID(), "");
        return true;
    }

    private static boolean handleInviteCreate(
            MinecraftServer server,
            ServerPlayer host,
            List<ServerPlayer> coMembers,
            AiLobbyConfig.TeamSplitMode splitMode,
            String configJson,
            boolean arenaReady) {
        if (isSoloMode(server)) {
            setFeedback(host.getUUID(), "use_solo_entry");
            return false;
        }
        if (activeInvite != null) {
            setFeedback(host.getUUID(), "invite_already_active");
            return false;
        }
        String reason = availabilityReason(server, host.getUUID(), arenaReady);
        if (!reason.isEmpty()) {
            setFeedback(host.getUUID(), reason);
            return false;
        }
        GameManager gm = GameManager.get();
        if (gm.isParticipant(host.getUUID())) {
            setFeedback(host.getUUID(), "participant");
            return false;
        }
        AiLobbyConfig parsed = (configJson == null || configJson.isBlank())
                ? AiLobbyConfig.defaults()
                : AiLobbyConfig.parseStrict(configJson);
        if (parsed == null) {
            setFeedback(host.getUUID(), "invalid_config");
            return false;
        }
        var check = parsed.validate(false); // multiplayer strictly forbids pinned roles
        if (!check.valid()) {
            setFeedback(host.getUUID(), check.reason());
            return false;
        }

        List<ServerPlayer> initialMembers = new ArrayList<>();
        Set<UUID> initialIds = new HashSet<>();
        initialMembers.add(host);
        initialIds.add(host.getUUID());
        for (ServerPlayer co : coMembers) {
            if (co == null || server.getPlayerList().getPlayer(co.getUUID()) != co
                    || gm.isParticipant(co.getUUID())
                    || (RealmSession.isManaged() && !RealmSession.isMember(co.getUUID()))) {
                continue;
            }
            if (initialIds.add(co.getUUID()) && initialMembers.size() < MAX_INVITE_HUMANS) {
                initialMembers.add(co);
            }
        }

        // Note: external pure-queue fairness is adjudicated at lock time (tryLockInvite) rather than
        // at creation time, because multiplayer clients always initiate solo (1 human) and allow other
        // queued players (e.g. a 5-human pure queue) to join during the 15s voluntary invite window.
        long now = server.overworld().getGameTime();
        InviteSession session = new InviteSession(
                ++nextToken, host.getUUID(), host.getName().getString(), splitMode, parsed, now);
        for (ServerPlayer member : initialMembers) {
            int slot = session.findFreeSlot(true);
            if (slot < 0) slot = session.findFreeSlot(false);
            if (slot < 0) break;
            session.slots[slot] = member.getUUID();
            session.names.put(member.getUUID(), member.getName().getString());
        }
        if (session.hasOpposingHumans()) {
            session.opposingHumansAlerted = true;
        }
        activeInvite = session;
        MULTIPLAYER_PREFS.put(host.getUUID(), new MultiplayerPref(splitMode, parsed.copy()));
        setFeedback(host.getUUID(), "");
        // The eligible player's snapshot is the notification. A global message leaks the host name
        // to people who are not eligible and cannot honor a client's muted invitation preference.
        if (System.getProperty("myriad.sessionId") != null)
            com.myriad.Myriad.LOGGER.info("[ai-invite] created token={} humans={} deadline={}",
                    session.token, session.humanCount(), session.deadlineTick);
        return true;
    }

    /** Shared by notification and join. A waiting ticket is not a party or an admission. */
    private static boolean eligibleGuest(MinecraftServer server, ServerPlayer player) {
        if (player instanceof AiHeroPlayer || !ModState.isActiveFor(player)
                || server.getPlayerList().getPlayer(player.getUUID()) != player
                || PartyLobby.grouped(player.getUUID()) || GameManager.get() == null
                || GameManager.get().getPhase() != GameManager.Phase.WAITING
                || GameManager.get().isParticipant(player.getUUID()) || isSoloMode(server)
                || MatchSpectators.watching(player) || com.myriad.game.intro.Trial.owns(player)) return false;
        return LobbySystem.isInBuiltinLobby(player) || TrainingGround.isTraining(player)
                || (player.level() == server.overworld() && LobbySystem.hasCustomLobbyOverride(server));
    }

    private static boolean handleInviteJoin(MinecraftServer server, ServerPlayer player, long token) {
        if (activeInvite == null || token != activeInvite.token) {
            setFeedback(player.getUUID(), "stale_invite");
            return false;
        }
        if (!eligibleGuest(server, player)) {
            setFeedback(player.getUUID(), "ineligible");
            return false;
        }
        if (activeInvite.contains(player.getUUID())) {
            setFeedback(player.getUUID(), "already_in_invite");
            return false;
        }
        if (activeInvite.humanCount() >= MAX_INVITE_HUMANS) {
            setFeedback(player.getUUID(), "invite_full_use_queue");
            player.sendSystemMessage(Component.translatable("message.myriad.ai_invite.full_redirect"));
            return false;
        }

        // Default Alpha first, then Beta; prefer un-customized AI slot to preserve overrides.
        int slot = activeInvite.findFreeSlot(true);
        if (slot < 0) slot = activeInvite.findFreeSlot(false);
        if (slot < 0) {
            setFeedback(player.getUUID(), "invite_full_use_queue");
            return false;
        }
        boolean hadOpposingBefore = activeInvite.hasOpposingHumans();
        activeInvite.slots[slot] = player.getUUID();
        activeInvite.names.put(player.getUUID(), player.getName().getString());
        long now = server.overworld().getGameTime();
        applyDeadlineExtension(server, now, !hadOpposingBefore && activeInvite.hasOpposingHumans());
        if (System.getProperty("myriad.sessionId") != null)
            com.myriad.Myriad.LOGGER.info("[ai-invite] accepted token={} humans={} deadline={}",
                    token, activeInvite.humanCount(), activeInvite.deadlineTick);
        setFeedback(player.getUUID(), "");
        return true;
    }

    private static boolean handleInviteSwitch(MinecraftServer server, ServerPlayer player, long token) {
        if (activeInvite == null || token != activeInvite.token) {
            setFeedback(player.getUUID(), "stale_invite");
            return false;
        }
        if (activeInvite.splitMode == AiLobbyConfig.TeamSplitMode.RANDOM_BALANCED) {
            setFeedback(player.getUUID(), "switch_disabled_random");
            return false;
        }
        int currentSlot = activeInvite.slotOf(player.getUUID());
        if (currentSlot < 0) {
            setFeedback(player.getUUID(), "not_in_invite");
            return false;
        }
        long now = server.overworld().getGameTime();
        if (activeInvite.hardCapTick - now <= INVITE_SWITCH_LOCK_WINDOW_TICKS) {
            setFeedback(player.getUUID(), "switch_locked_cap_window");
            return false;
        }
        long cdUntil = activeInvite.switchCooldownUntil.getOrDefault(player.getUUID(), -1L);
        if (now < cdUntil) {
            setFeedback(player.getUUID(), "switch_cooldown");
            return false;
        }
        boolean targetAlpha = !AiLobbyConfig.isAlpha(currentSlot);
        int targetSlot = activeInvite.findFreeSlot(targetAlpha);
        if (targetSlot < 0) {
            setFeedback(player.getUUID(), "target_side_full");
            return false;
        }
        boolean hadOpposingBefore = activeInvite.hasOpposingHumans();
        activeInvite.slots[currentSlot] = null;
        // Newly vacated AI seat inherits its team's config rather than carrying stale per-slot overrides.
        activeInvite.config.clearSlotOverrides(currentSlot);
        activeInvite.slots[targetSlot] = player.getUUID();
        activeInvite.switchCooldownUntil.put(player.getUUID(), now + SWITCH_COOLDOWN_TICKS);
        applyDeadlineExtension(server, now, !hadOpposingBefore && activeInvite.hasOpposingHumans());
        setFeedback(player.getUUID(), "");
        return true;
    }

    private static boolean handleInviteLeave(MinecraftServer server, ServerPlayer player, long token) {
        if (activeInvite == null || token != activeInvite.token) {
            setFeedback(player.getUUID(), "stale_invite");
            return false;
        }
        if (!activeInvite.contains(player.getUUID())) {
            setFeedback(player.getUUID(), "not_in_invite");
            return false;
        }
        boolean isHost = player.getUUID().equals(activeInvite.hostId);
        if (isHost) {
            long now = server.overworld().getGameTime();
            HOST_CANCEL_COOLDOWN_UNTIL.put(player.getUUID(), now + HOST_CANCEL_COOLDOWN_TICKS);
        }
        cancelInvite(server, isHost
                ? "message.myriad.ai_invite.cancelled_host"
                : "message.myriad.ai_invite.cancelled_withdraw", true);
        return true;
    }

    private static void applyDeadlineExtension(MinecraftServer server, long now, boolean firstOpposingHumans) {
        if (activeInvite == null) return;
        long desired;
        if (firstOpposingHumans && !activeInvite.opposingHumansAlerted) {
            activeInvite.opposingHumansAlerted = true;
            desired = Math.max(activeInvite.deadlineTick, now + INVITE_OPPOSING_ALERT_TICKS);
            notifyParticipants(server, activeInvite.memberIds(),
                    Component.translatable("message.myriad.ai_invite.opposing_humans_alert"));
        } else {
            desired = Math.max(activeInvite.deadlineTick, now + INVITE_EXTEND_TICKS);
        }
        activeInvite.deadlineTick = Math.min(desired, activeInvite.hardCapTick);
    }

    private static void cancelInvite(MinecraftServer server, String messageKey, boolean notifyAll) {
        Component msg = (messageKey != null && !messageKey.isBlank())
                ? Component.translatable(messageKey)
                : null;
        cancelInvite(server, msg);
    }

    private static void cancelInvite(MinecraftServer server, Component msg) {
        if (activeInvite == null) return;
        List<UUID> participants = activeInvite.memberIds();
        activeInvite = null;
        if (server != null && msg != null) {
            notifyParticipants(server, participants, msg);
        }
        QueueLobby.notifyLobbyChanged();
    }

    private static boolean tryLockInvite(MinecraftServer server) {
        InviteSession session = activeInvite;
        if (session == null) return false;
        // Pure 6-human queue always preempts unlocked AI invite (including exact same tick).
        if (QueueLobby.pureQueueCount(MatchArena.Mode.DUEL) >= MatchArena.Mode.DUEL.teamSize * 2) {
            cancelInviteForFullPureQueue(server);
            return false;
        }
        if (!ModState.isEnabled() || MatchArena.active() != MatchArena.Mode.DUEL
                || !MatchArena.refreshReadiness(server) || !isAiRouteReady(server)) {
            cancelInvite(server, "message.myriad.ai_invite.cancelled_arena_invalid", false);
            return false;
        }
        List<UUID> memberIds = session.memberIds();
        if (memberIds.isEmpty() || memberIds.size() > MAX_INVITE_HUMANS) {
            cancelInvite(server, "message.myriad.ai_invite.cancelled_lock_failed", false);
            return false;
        }
        Map<UUID, ServerPlayer> online = new HashMap<>();
        List<ServerPlayer> humans = new ArrayList<>(memberIds.size());
        for (UUID id : memberIds) {
            ServerPlayer sp = server.getPlayerList().getPlayer(id);
            if (sp == null || (RealmSession.isManaged() && !RealmSession.isMember(id))) {
                cancelInvite(server, "message.myriad.ai_invite.cancelled_disconnect", false);
                return false;
            }
            online.put(id, sp);
            humans.add(sp);
        }

        // External pure queue fairness check at lock time: only count pure-queue players NOT in this invite.
        Set<UUID> memberIdSet = new HashSet<>(memberIds);
        int externalCount = 0;
        for (UUID qid : QueueLobby.pureQueueMembers(MatchArena.Mode.DUEL)) {
            if (!memberIdSet.contains(qid)) externalCount++;
        }
        if (blockedByExternalQueue(memberIds.size(), externalCount)) {
            long now = server.overworld().getGameTime();
            HOST_CANCEL_COOLDOWN_UNTIL.put(session.hostId, now + HOST_CANCEL_COOLDOWN_TICKS);
            setFeedback(session.hostId, "external_queue_priority");
            cancelInvite(server, Component.translatable("message.myriad.ai_invite.blocked_external_queue",
                    memberIds.size(), externalCount));
            return false;
        }

        UUID[] finalSlots = new UUID[AiLobbyConfig.TOTAL_SLOTS];
        if (session.splitMode == AiLobbyConfig.TeamSplitMode.RANDOM_BALANCED) {
            List<UUID> shuffled = new ArrayList<>(memberIds);
            Collections.shuffle(shuffled, rng);
            int alphaCount = (shuffled.size() + 1) / 2;
            for (int i = 0; i < alphaCount; i++) {
                finalSlots[i] = shuffled.get(i);
            }
            for (int i = alphaCount; i < shuffled.size(); i++) {
                finalSlots[AiLobbyConfig.TEAM_SLOTS + (i - alphaCount)] = shuffled.get(i);
            }
        } else {
            System.arraycopy(session.slots, 0, finalSlots, 0, AiLobbyConfig.TOTAL_SLOTS);
        }

        boolean alphaIsGuardian = rng.nextBoolean();
        Faction alphaFaction = alphaIsGuardian ? Faction.GUARDIAN : Faction.DESTRUCTION;
        Faction betaFaction = alphaIsGuardian ? Faction.DESTRUCTION : Faction.GUARDIAN;

        List<MatchSeat.Spec> specs = new ArrayList<>(AiLobbyConfig.TOTAL_SLOTS);
        for (int i = 0; i < AiLobbyConfig.TOTAL_SLOTS; i++) {
            Faction faction = AiLobbyConfig.isAlpha(i) ? alphaFaction : betaFaction;
            UUID hid = finalSlots[i];
            if (hid != null) {
                ServerPlayer sp = online.get(hid);
                specs.add(MatchSeat.Spec.human(hid, sp.getName().getString(), faction));
            } else {
                specs.add(MatchSeat.Spec.ai(
                        faction,
                        session.config.effectiveDifficulty(i),
                        session.config.effectiveAssist(i),
                        ""));
            }
        }

        if (!GameManager.get().startSeatedMatch(server, humans, specs)) {
            cancelInvite(server, "message.myriad.ai_invite.cancelled_lock_failed", false);
            return false;
        }
        // Atomic lock succeeded: clear invite and remove ONLY matched humans from pure queue.
        activeInvite = null;
        QueueLobby.removeMatchedHumans(memberIds);
        return true;
    }

    public static AiLobbySnapshotPayload snapshot(ServerPlayer player) {
        if (player == null) return AiLobbySnapshotPayload.empty();
        MinecraftServer server = player.level().getServer();
        if (server == null || !ModState.isActiveFor(player)) return AiLobbySnapshotPayload.empty();
        UUID viewerId = player.getUUID();
        boolean solo = isSoloMode(server);
        boolean arenaReady = QueueLobby.isArenaReadyCached();
        String reason = availabilityReason(server, viewerId, arenaReady);
        boolean available = reason.isEmpty() || (activeInvite != null && activeInvite.contains(viewerId));
        long now = server.overworld().getGameTime();
        long cancelUntil = HOST_CANCEL_COOLDOWN_UNTIL.getOrDefault(viewerId, -1L);
        int cancelSec = cancelUntil > now ? (int) ((cancelUntil - now + 19) / 20) : 0;

        GameManager gm = GameManager.get();
        GameManager.Phase phase = gm == null ? GameManager.Phase.WAITING : gm.getPhase();
        var roster = gm == null ? null : gm.rosterView();
        int matchHumans = roster == null ? 0 : roster.humans();
        int matchAis = roster == null ? 0 : roster.ais();
        String matchAiSummary = roster == null ? "" : roster.lobbySummary();

        String feedback = LAST_FEEDBACK.getOrDefault(viewerId, "");
        if (activeInvite != null) {
            InviteSession s = activeInvite;
            int remSec = secondsRemaining(s.deadlineTick, now);
            int capSec = secondsRemaining(s.hardCapTick, now);
            int swCd = secondsRemaining(s.switchCooldownUntil.getOrDefault(viewerId, -1L), now);
            if (swCd < 0) swCd = 0;
            boolean inInvite = s.contains(viewerId);
            boolean isHost = viewerId.equals(s.hostId);
            boolean capLock = s.hardCapTick - now <= INVITE_SWITCH_LOCK_WINDOW_TICKS;
            boolean switchLocked = s.splitMode == AiLobbyConfig.TeamSplitMode.RANDOM_BALANCED || capLock || swCd > 0;
            boolean guest = !inInvite && remSec > 0 && eligibleGuest(server, player);
            boolean fullRedirect = guest && s.humanCount() >= MAX_INVITE_HUMANS;
            boolean canJoin = guest && !fullRedirect;
            if (!inInvite && !canJoin) {
                // A full/void invitation has no public identity, deadline, roster or configuration.
                return new AiLobbySnapshotPayload(solo, false, fullRedirect ? "full" : "ineligible", cancelSec,
                        false, 0L, "", "", "", -1, -1, true, 0, false, false, false, false,
                        fullRedirect, "", List.of(), matchHumans, matchAis, phase.name(), matchAiSummary, feedback);
            }
            List<AiLobbySnapshotPayload.SlotView> slotViews = buildSlotViews(s.config, s.slots, s.names, false);
            return new AiLobbySnapshotPayload(
                    solo, available, reason, cancelSec,
                    true, s.token, s.hostId.toString(), s.hostName, s.splitMode.id,
                    remSec, capSec, switchLocked, swCd, s.opposingHumansAlerted,
                    inInvite, isHost, canJoin, fullRedirect,
                    s.config.toJsonString(), slotViews,
                    matchHumans, matchAis, phase.name(), matchAiSummary, feedback);
        }

        AiLobbyConfig cfg = solo ? soloConfigOf(viewerId)
                : MULTIPLAYER_PREFS.containsKey(viewerId)
                        ? MULTIPLAYER_PREFS.get(viewerId).config()
                        : AiLobbyConfig.defaults();
        String splitId = !solo && MULTIPLAYER_PREFS.containsKey(viewerId)
                ? MULTIPLAYER_PREFS.get(viewerId).splitMode().id
                : AiLobbyConfig.TeamSplitMode.MANUAL_SIDES.id;
        UUID[] previewSlots = new UUID[AiLobbyConfig.TOTAL_SLOTS];
        Map<UUID, String> previewNames = new HashMap<>();
        if (solo) {
            previewSlots[0] = viewerId;
            previewNames.put(viewerId, player.getName().getString());
        }
        List<AiLobbySnapshotPayload.SlotView> slotViews = buildSlotViews(cfg, previewSlots, previewNames, solo);
        return new AiLobbySnapshotPayload(
                solo, available, reason, cancelSec,
                false, 0L, "", "", splitId,
                -1, -1, false, 0, false,
                false, false, false, false,
                cfg.toJsonString(), slotViews,
                matchHumans, matchAis, phase.name(), matchAiSummary, feedback);
    }

    private static List<AiLobbySnapshotPayload.SlotView> buildSlotViews(
            AiLobbyConfig cfg, UUID[] slots, Map<UUID, String> names, boolean soloMode) {
        List<AiLobbySnapshotPayload.SlotView> out = new ArrayList<>(AiLobbyConfig.TOTAL_SLOTS);
        for (int i = 0; i < AiLobbyConfig.TOTAL_SLOTS; i++) {
            String team = AiLobbyConfig.isAlpha(i) ? "alpha" : "beta";
            UUID hid = slots[i];
            if (hid != null) {
                out.add(new AiLobbySnapshotPayload.SlotView(
                        i, team, true, hid.toString(), names.getOrDefault(hid, ""),
                        "", 100, 100, 100, false, ""));
            } else {
                AiDifficulty d = cfg.effectiveDifficulty(i);
                AiStatAssist a = cfg.effectiveAssist(i);
                out.add(new AiLobbySnapshotPayload.SlotView(
                        i, team, false, "", "",
                        d.id(), a.damagePercent(), a.tankinessPercent(), a.incomePercent(),
                        cfg.hasSlotOverride(i), soloMode ? cfg.slotPinnedRole(i) : ""));
            }
        }
        return List.copyOf(out);
    }

    /** Formats active match AI difficulty & stat-assist summary for HUD/Tab/Lobby/Results transparency. */
    public static String activeMatchAiSummary() {
        List<MatchSeat> aiSeats = AiMatchRuntime.aiSeats();
        if (aiSeats.isEmpty()) return "";
        AiDifficulty uniform = aiSeats.getFirst().difficulty();
        boolean mixed = false;
        boolean anyAssist = false;
        for (MatchSeat seat : aiSeats) {
            if (seat.difficulty() != uniform) mixed = true;
            if (!seat.statAssist().isDefault()) anyAssist = true;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(mixed ? "custom" : uniform.id());
        if (anyAssist) sb.append("|assist");
        return sb.toString();
    }

    public static void sync(ServerPlayer player) {
        if (player == null) return;
        AiLobbySnapshotPayload snap = snapshot(player);
        LAST_SENT.put(player.getUUID(), snap);
        Packets.sendToPlayer(player, snap);
    }

    public static void sendChanged(ServerPlayer player) {
        if (player == null) return;
        AiLobbySnapshotPayload snap = snapshot(player);
        if (!snap.equals(LAST_SENT.get(player.getUUID()))) {
            LAST_SENT.put(player.getUUID(), snap);
            Packets.sendToPlayer(player, snap);
        }
    }

    public static void broadcastSnapshots(MinecraftServer server) {
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!RealmSession.isManaged() || RealmSession.isMember(player.getUUID())) {
                sendChanged(player);
            }
        }
    }

    public static void clearClient(ServerPlayer player) {
        if (player == null) return;
        LAST_SENT.remove(player.getUUID());
        LAST_FEEDBACK.remove(player.getUUID());
        Packets.sendToPlayer(player, AiLobbySnapshotPayload.empty());
    }

    private static void setFeedback(UUID id, String feedback) {
        if (feedback == null || feedback.isEmpty()) LAST_FEEDBACK.remove(id);
        else LAST_FEEDBACK.put(id, feedback);
    }

    private static int secondsRemaining(long deadline, long now) {
        return deadline < 0 ? -1 : (int) Math.max(0, (deadline - now + 19) / 20);
    }

    private static void notifyParticipants(MinecraftServer server, Collection<UUID> ids, Component message) {
        for (UUID id : ids) {
            ServerPlayer sp = server.getPlayerList().getPlayer(id);
            if (sp != null) sp.sendSystemMessage(message);
        }
    }
}
