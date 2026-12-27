package com.myriad.game.signal;

import com.myriad.character.FirstGroupSkills;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.intro.Trial;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.network.payload.MapSignalRequest;
import com.myriad.network.payload.SignalAckRequest;
import com.myriad.network.payload.SignalAckRequest.Reply;
import com.myriad.network.payload.SignalStatusRequest;
import com.myriad.network.payload.TeamSignalsPayload.Replies;
import com.myriad.network.payload.TeamSignalsPayload.StatusEntry;
import com.myriad.network.payload.TeamSignalRequest;
import com.myriad.network.payload.TeamSignalsPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** All admission, position, audience and lifecycle decisions are server-owned. */
public final class TeamSignals {
    private sealed interface Target permits WorldPoint, MapPoint, SharedStatus {}
    private record WorldPoint(Vec3 position) implements Target {}
    private record MapPoint(long version, double x, double z) implements Target {}
    private record SharedStatus(long version, SignalStatus status, long readyAt) implements Target {}
    private record Active(long serial, UUID sender, String name, String role, Faction team, ServerLevel level,
            boolean personalTraining, int kind, Target target, long until, Map<UUID, Reply> replies) {
        boolean visibleTo(Faction faction, ServerLevel arena) {
            return team == faction && level == arena && until > level.getGameTime();
        }

        boolean valid() {
            var p = resolve(level.getServer(), sender);
            return p != null && p.level() == level && until > level.getGameTime()
                    && until - level.getGameTime() <= TeamSignalsPayload.LIFE
                    && playing(p) && teamOf(p) == team && PlayerDataProvider.get(p).getFaction() == team
                    && role.equals(PlayerDataProvider.get(p).getCharacterId())
                    && switch (target) {
                        case MapPoint map -> TacticalMap.currentAuthor(p, map.version)
                                && (TacticalMap.expanded() || TeamSignalKind.valid(kind));
                        case SharedStatus share -> TacticalMap.currentAuthor(p, share.version) && TacticalMap.expanded()
                                && share.status.sample(p) >= 0;
                        case WorldPoint ignored -> true;
                    };
        }

        int remaining() { return (int) (until - level.getGameTime()); }

        Replies summary(UUID viewer) {
            if (replies.isEmpty()) return Replies.NONE;
            int seen = 0, coming = 0, unavailable = 0;
            for (var reply : replies.values()) {
                switch (reply) {
                    case SEEN -> seen++;
                    case COMING -> coming++;
                    case UNAVAILABLE -> unavailable++;
                }
            }
            return new Replies(seen, coming, unavailable, replies.get(viewer));
        }

        TeamSignalsPayload.Entry worldEntry(WorldPoint point, Replies acknowledgements) {
            return new TeamSignalsPayload.Entry(serial, sender, name, kind, point.position, remaining(), acknowledgements);
        }
    }

    private static final class Rate {
        private final ArrayDeque<Long> attempts = new ArrayDeque<>();
        private final ArrayDeque<Long> sends = new ArrayDeque<>();
        private final ArrayDeque<Long> replies = new ArrayDeque<>();

        boolean attempt(long now) {
            attempts.removeIf(t -> t <= now - 20 || t > now);
            if (attempts.size() >= 8) return false;
            attempts.add(now);
            sends.removeIf(t -> t <= now - 100 || t > now);
            return sends.size() < 3 && (sends.isEmpty() || now - sends.getLast() >= 20);
        }

        boolean reply(long now) {
            replies.removeIf(t -> t <= now - 20 || t > now);
            if (replies.size() >= 2) return false;
            replies.add(now);
            return true;
        }
    }

    private static final List<Active> ACTIVE = new ArrayList<>();
    private static final Map<UUID, Rate> RATES = new HashMap<>();
    private static final Set<UUID> SENT = new HashSet<>();
    private static final Map<UUID, Long> FEEDBACK = new HashMap<>();
    private static GameManager match;
    private static boolean trainingSession;
    private static long serial, matchStart, revision;
    private static String session;

    private TeamSignals() {}

    public static void clear() {
        ACTIVE.clear();
        RATES.clear();
        SENT.clear();
        FEEDBACK.clear();
        TacticalMap.invalidate();
        match = null;
        session = null;
    }

    public static void rejected(ServerPlayer player, boolean map) {
        long now = player.level().getGameTime();
        Long previous = FEEDBACK.get(player.getUUID());
        if (previous == null || now < previous || now - previous >= 20) {
            FEEDBACK.put(player.getUUID(), now);
            player.sendSystemMessage(Component.translatable(map ? "signal.myriad.map_rejected" : "signal.myriad.rejected"), true);
        }
    }

    private static ServerPlayer resolve(MinecraftServer server, UUID id) {
        if (Trial.active(server)) {
            var student = server.getPlayerList().getPlayer(id);
            return student != null ? student : Trial.signalPartner(server, id);
        }
        return AiMatchRuntime.resolveHero(server, id);
    }

    private static boolean playing(ServerPlayer player) {
        return ModState.isActiveFor(player) && TrainingGround.canFight(player);
    }

    private static Faction teamOf(ServerPlayer p) {
        if (TrainingMode.isEnabled(p)) return PlayerDataProvider.get(p).getFaction();
        return GameManager.get() == null ? null : GameManager.get().factionOf(p);
    }

    private static void ensureContext(MinecraftServer server) {
        var game = GameManager.get();
        long start = game == null ? -1 : game.getMatchStartTime();
        boolean sameSession = ModState.session().equals(session);
        if (game == match && start == matchStart && trainingSession == TrainingMode.isEnabled() && sameSession) return;
        match = game;
        matchStart = start;
        session = ModState.session();
        trainingSession = TrainingMode.isEnabled();
        ACTIVE.removeIf(signal -> !sameSession || !signal.personalTraining);
        for (var player : server.getPlayerList().getPlayers()) {
            if (sameSession && TrainingGround.isTraining(player)) continue;
            UUID id = player.getUUID();
            RATES.remove(id);
            FEEDBACK.remove(id);
            if (SENT.contains(id)) send(player, List.of(), 0, List.of(), List.of());
        }
    }

    public static Entity viewpoint(ServerPlayer p) {
        if (!p.isSpectator()) return p.isAlive() ? p : null;
        return HeroRespawnSystem.followedAlly(p);
    }

    private static boolean beginSend(ServerPlayer p) {
        if (!playing(p)) return false;
        ensureContext(p.level().getServer());
        var data = PlayerDataProvider.get(p);
        return data.getFaction() != null && teamOf(p) == data.getFaction() && FirstGroupSkills.active(data.getCharacterId())
                && RATES.computeIfAbsent(p.getUUID(), id -> new Rate()).attempt(p.level().getGameTime());
    }

    /** The existing wheel still requires a visible, loaded target and an unobstructed path within 18 blocks. */
    public static boolean request(ServerPlayer p, TeamSignalRequest request) {
        if (!beginSend(p) || !request.valid() || !(viewpoint(p) instanceof ServerPlayer eye)) return false;
        Vec3 point = request.position(), origin = eye.getEyePosition();
        var level = p.level();
        if (!TeamSignalRules.inRange(origin, point) || !level.hasChunkAt(BlockPos.containing(point))
                || !level.getWorldBorder().isWithinBounds(BlockPos.containing(point))
                || !VisionSystem.canSeePosition(eye, point)) return false;
        int steps = Math.max(1, (int) Math.ceil(origin.distanceTo(point) / 4));
        for (int i = 0; i <= steps; i++) {
            if (!level.hasChunkAt(BlockPos.containing(origin.lerp(point, i / (double) steps)))) return false;
        }
        var hit = level.clip(new ClipContext(origin, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, eye));
        if (hit.getType() != HitResult.Type.MISS && hit.getLocation().distanceToSqr(point) > .36) return false;
        return add(p, request.kind(), new WorldPoint(point));
    }

    /** Static X/Z only. No terrain, fog, entities, or chunk availability are consulted for this target. */
    public static boolean request(ServerPlayer p, MapSignalRequest request) {
        if (!beginSend(p) || !request.valid()) return false;
        if (!TacticalMap.expanded() && !TeamSignalKind.valid(request.kind())) return false;
        var map = TacticalMap.forPlayer(p);
        if (map == null || map.version() != request.mapVersion()) return false;
        if (request.sightSession() != 0 && !com.myriad.network.BattleSnapshots.of(p).sight()
                .accepts(p, request, map.projection())) return false;
        var point = map.projection().unproject(request.u(), request.v());
        if (point == null || !TeamSignalsPayload.validPoint(point[0], point[1])) return false;
        return add(p, request.kind(), new MapPoint(map.version(), point[0], point[1]));
    }

    public static boolean request(ServerPlayer p, SignalStatusRequest request) {
        if (!beginSend(p) || !TacticalMap.expanded() || request.status() == null
                || request.mapVersion() <= 0 || TacticalMap.versionFor(p) != request.mapVersion()) return false;
        int ticks = request.status().sample(p);
        if (ticks < 0) return false;
        long readyAt = ticks > 0 ? p.level().getGameTime() + ticks : 0;
        return add(p, -1, new SharedStatus(request.mapVersion(), request.status(), readyAt));
    }

    private static boolean add(ServerPlayer p, int kind, Target target) {
        var level = p.level();
        var team = teamOf(p);
        var sender = p.getUUID();
        ACTIVE.removeIf(a -> !a.valid());
        if (target instanceof SharedStatus)
            ACTIVE.removeIf(a -> a.sender.equals(sender) && a.target instanceof SharedStatus);
        if (target instanceof WorldPoint) {
            // Preserve the original two wheel points per sender independently of map clicks.
            var own = ACTIVE.stream().filter(a -> a.sender.equals(sender) && a.target instanceof WorldPoint).toList();
            if (own.size() >= 2) ACTIVE.remove(own.getFirst());
        }
        var visible = ACTIVE.stream().filter(a -> a.visibleTo(team, level)).toList();
        if (visible.size() >= TeamSignalsPayload.LIMIT) {
            // A remote point must never evict a live AI order.
            var oldestMap = visible.stream().filter(a -> !(a.target instanceof WorldPoint)).findFirst();
            if (oldestMap.isEmpty() && !(target instanceof WorldPoint)) return false;
            ACTIVE.remove(oldestMap.orElse(visible.getFirst()));
        }
        long now = level.getGameTime();
        RATES.get(sender).sends.add(now);
        String name = p.getName().getString();
        long until = now + TeamSignalsPayload.LIFE;
        if (target instanceof SharedStatus share && share.readyAt > 0) until = Math.min(until, share.readyAt);
        ACTIVE.add(new Active(++serial, sender, name.substring(0, Math.min(64, name.length())),
                PlayerDataProvider.get(p).getCharacterId(), team, level, TrainingGround.isTraining(p),
                kind, target, until, new HashMap<>()));
        if (target instanceof MapPoint map && Trial.active(level.getServer()))
            Trial.mapSent(p, serial, kind, map.x, map.z);
        publish(level.getServer(), team, level);
        return true;
    }

    public static boolean acknowledge(ServerPlayer player, SignalAckRequest request) {
        if (!request.valid() || !playing(player)) return false;
        var level = player.level();
        ensureContext(level.getServer());
        if (TacticalMap.versionFor(player) != request.mapVersion()
                || !TacticalMap.expanded() && request.reply() != Reply.SEEN) return false;
        UUID id = player.getUUID();
        var team = teamOf(player);
        for (var signal : ACTIVE) {
            if (signal.serial != request.serial()) continue;
            if (!signal.visibleTo(team, level) || !signal.valid() || signal.sender.equals(id)
                    || !TacticalMap.currentAuthor(resolve(level.getServer(), signal.sender), request.mapVersion())
                    || signal.target instanceof SharedStatus) return false;
            var previous = signal.replies.get(id);
            if (previous == request.reply()) return true; // Idempotent, with no feedback, budget or new snapshot.
            if ((previous == null && signal.replies.size() >= 4)
                    || !RATES.computeIfAbsent(id, ignored -> new Rate()).reply(level.getGameTime())) return false;
            signal.replies.put(id, request.reply());
            publish(level.getServer(), team, level);
            return true;
        }
        return false;
    }

    /** Query the live, server-accepted reply, never a client counter or a predicted action. */
    public static boolean answered(ServerPlayer author, long serial, ServerPlayer responder) {
        var map = TacticalMap.forPlayer(responder);
        if (map == null || TacticalMap.forPlayer(author) != map || teamOf(author) != teamOf(responder)) return false;
        for (var a : ACTIVE) if (a.serial == serial && a.sender.equals(author.getUUID())
                && a.visibleTo(teamOf(author), author.level()) && a.valid())
            return a.replies.containsKey(responder.getUUID());
        return false;
    }

    public static void tick(MinecraftServer server) {
        ensureContext(server);
        boolean changed = ACTIVE.removeIf(a -> !a.valid());
        for (var signal : ACTIVE) {
            changed |= signal.replies.keySet().removeIf(id -> {
                var player = resolve(server, id);
                return player == null || player.level() != signal.level || teamOf(player) != signal.team
                        || PlayerDataProvider.get(player).getFaction() != signal.team;
            });
        }
        RATES.keySet().removeIf(id -> resolve(server, id) == null);
        FEEDBACK.keySet().removeIf(id -> resolve(server, id) == null);
        SENT.removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        if (changed || server.getTickCount() % 5 == 0 && (!ACTIVE.isEmpty() || !SENT.isEmpty())) {
            publish(server, null, null);
        }
    }

    public record MapOrder(long version, long serial, UUID sender, int kind, double x, double z, long until) {}

    /** A separate human-intent channel, never a world point, aim target, reply or status. */
    public static List<MapOrder> ordersFor(com.myriad.game.ai.AiHeroPlayer player) {
        if (ACTIVE.isEmpty() || !com.myriad.game.arena.MapSight.enabled() || Boolean.getBoolean("myriad.disableMapAI")
                || com.myriad.character.skills.jie.JieState.isolated(player)) return List.of();
        long version = TacticalMap.versionFor(player);
        if (version <= 0) return List.of();
        Faction team = teamOf(player);
        var out = new ArrayList<MapOrder>();
        for (var a : ACTIVE) {
            if (!(a.target instanceof MapPoint point) || point.version != version
                    || !a.visibleTo(team, player.level()) || !a.valid()) continue;
            var author = AiMatchRuntime.seat(a.sender);
            boolean human = Trial.active(player.level().getServer())
                    ? Trial.owns(resolve(player.level().getServer(), a.sender))
                    : author != null && author.isHuman() && author.faction() == team;
            if (human)
                out.add(new MapOrder(version, a.serial, a.sender, a.kind, point.x, point.z, a.until));
        }
        return List.copyOf(out);
    }

    /** The existing AI wheel channel remains world-only. */
    public static List<TeamSignalsPayload.Entry> activeSignalsFor(Faction team, ServerLevel level) {
        if (team == null || level == null) return List.of();
        var out = new ArrayList<TeamSignalsPayload.Entry>();
        for (Active a : ACTIVE) {
            if (a.target instanceof WorldPoint world && TeamSignalKind.valid(a.kind) && a.visibleTo(team, level)) {
                out.add(a.worldEntry(world, Replies.NONE));
            }
        }
        return List.copyOf(out);
    }

    private static void publish(MinecraftServer server, Faction changedTeam, ServerLevel changedLevel) {
        for (var p : server.getPlayerList().getPlayers()) {
            Faction team = teamOf(p);
            if (changedTeam != null && (changedTeam != team || changedLevel != p.level())) continue;
            var world = new ArrayList<TeamSignalsPayload.Entry>();
            var remote = new ArrayList<TeamSignalsPayload.MapEntry>();
            var statuses = new ArrayList<StatusEntry>();
            long version = TacticalMap.versionFor(p);
            if (playing(p) && team != null && team == PlayerDataProvider.get(p).getFaction() && viewpoint(p) != null) {
                for (var a : ACTIVE) {
                    if (!a.visibleTo(team, p.level())) continue;
                    var replies = version > 0 ? a.summary(p.getUUID()) : Replies.NONE;
                    if (a.target instanceof WorldPoint point) {
                        world.add(a.worldEntry(point, replies));
                    } else if (a.target instanceof MapPoint point && point.version == version) {
                        remote.add(new TeamSignalsPayload.MapEntry(a.serial, a.sender, a.name, a.kind,
                                point.x, point.z, a.remaining(), replies,
                                TacticalMap.expanded() && localCue(p, point)));
                    } else if (a.target instanceof SharedStatus share && share.version == version) {
                        var author = resolve(server, a.sender);
                        int current = author == null ? -1 : share.status.sample(author);
                        if (current < 0) continue;
                        int ticks = (int) Math.min(current, Math.max(0, share.readyAt - p.level().getGameTime()));
                        statuses.add(new StatusEntry(a.serial, a.sender, a.name, share.status, ticks, a.remaining()));
                    }
                }
            }
            if (!world.isEmpty() || !remote.isEmpty() || !statuses.isEmpty() || SENT.contains(p.getUUID()))
                send(p, world, version, remote, statuses);
        }
    }

    private static boolean localCue(ServerPlayer viewer, MapPoint point) {
        if (!(viewpoint(viewer) instanceof ServerPlayer eye)) return false;
        var floor = TeamSignalRules.localFloor(eye, point.x, point.z);
        return floor != null && VisionSystem.personallySeesPoint(eye, floor);
    }

    private static void send(ServerPlayer p, List<TeamSignalsPayload.Entry> world, long version,
            List<TeamSignalsPayload.MapEntry> remote, List<StatusEntry> statuses) {
        int faction = NetworkSetup.factionId(PlayerDataProvider.get(p).getFaction());
        if (p.connection != null && ServerPlayNetworking.canSend(p, TeamSignalsPayload.TYPE)) {
            Packets.sendToPlayer(p, new TeamSignalsPayload(p.level().dimension().identifier().toString(),
                    faction, world, version, remote, statuses, ++revision));
        }
        if (world.isEmpty() && remote.isEmpty() && statuses.isEmpty()) SENT.remove(p.getUUID());
        else SENT.add(p.getUUID());
    }
}
