package com.myriad.game.lane;

import com.myriad.character.skills.huzuo.ActorEntity;
import com.myriad.character.skills.huzuo.TwinState;
import com.myriad.character.skills.jie.JieState;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.DuelClock;
import com.myriad.game.duel.Duels;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.arena.ArenaConfigFile;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.training.TrainingGround;
import com.myriad.game.training.TrainingMode;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.myriad.combat.SkillTargets;
import com.myriad.combat.effect.ControlStatusSystem;
import com.myriad.character.FirstGroupSkills;
import com.myriad.network.payload.EnemyHealthPayload.Controls;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.network.NetworkSetup;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import com.myriad.network.Packets;

/** 服务端战争迷雾与草丛判定：每名玩家拥有独立视野结果。 */
public final class VisionSystem {
    private VisionSystem() {}

    public static final double PLAYER_VISION_RADIUS = 40.0;
    public static final int COMBAT_REVEAL_TICKS = 60;
    private static final int SYNC_INTERVAL_TICKS = 1;

    public record BrushInfo(String id, BlockPos min, BlockPos max) {}
    public record BrushDraftInfo(String id, BlockPos pos1, BlockPos pos2) {}

    public static final class BrushDraft {
        final BlockPos pos1;
        final BlockPos pos2;
        private final BlockPos min;
        private final BlockPos max;

        BrushDraft(BlockPos pos1, BlockPos pos2) {
            this.pos1 = pos1;
            this.pos2 = pos2;
            min = complete() ? new BlockPos(Math.min(pos1.getX(), pos2.getX()), Math.min(pos1.getY(), pos2.getY()),
                    Math.min(pos1.getZ(), pos2.getZ())) : null;
            max = complete() ? new BlockPos(Math.max(pos1.getX(), pos2.getX()), Math.max(pos1.getY(), pos2.getY()),
                    Math.max(pos1.getZ(), pos2.getZ())) : null;
        }
        public boolean complete() { return pos1 != null && pos2 != null; }
        BrushInfo info(String id) { return new BrushInfo(id, min, max); }
    }

    private static final Map<String, BrushDraft> BRUSHES = new LinkedHashMap<>();
    /** Bodies reveal independently, but the owner's duel clock pauses for all of them. */
    private record Reveal(UUID seat, long until) {
        boolean live(long time) { return until > DuelClock.at(seat, time); }
    }
    private static final Map<UUID, Reveal> REVEALED_UNTIL = new HashMap<>();
    private record Frame(int observer, ServerLevel level, Set<Integer> visible, Set<Integer> detected, int brushState,
                         List<NetworkSetup.FogVisibilityPayload.Brush> zones) {}
    private static final Map<UUID, Frame> LAST_VISIBLE = new HashMap<>();
    private static List<NetworkSetup.FogVisibilityPayload.Brush> bounds = List.of();
    private static MinecraftServer server;
    private static ServerLevel tacticalArena;
    private static long tacticalStart;
    private static final Set<UUID> HEALTH_VIEWERS = new HashSet<>();

    // A reconnect starts a fresh stream. Respawn and dimension transfer keep the same connection.
    private static final Map<net.minecraft.server.network.ServerGamePacketListenerImpl, Long> HEALTH_SEQUENCES =
            new java.util.WeakHashMap<>();

    public static void initialize(MinecraftServer minecraftServer) {
        server = minecraftServer;
        ArenaConfigFile.readOptional(configPath(), VisionSystem::decodeBrushes).ifPresent(VisionSystem::activateBrushes);
        clearTracking();
    }

    public static void clearTracking() {
        tacticalArena = null;
        REVEALED_UNTIL.clear();
        // The next arena tick may take place in another dimension after a mode change.
        if (server != null) for (UUID id : LAST_VISIBLE.keySet()) {
            ServerPlayer viewer = server.getPlayerList().getPlayer(id);
            if (viewer != null && viewer.connection != null && !viewer.hasDisconnected()) disable(viewer);
        }
        LAST_VISIBLE.clear();
        HEALTH_VIEWERS.clear();
    }

    public static void clearDuelSight(ServerPlayer player) {
        var seat = player.getUUID();
        REVEALED_UNTIL.values().removeIf(reveal -> reveal.seat().equals(seat));
        if (player.connection != null && !player.hasDisconnected()) clearPlayer(player);
        else {
            LAST_VISIBLE.remove(seat);
            HEALTH_VIEWERS.remove(seat);
        }
        LAST_VISIBLE.keySet().removeIf(Duels::spectator);
    }

    public static void clearPlayer(ServerPlayer player) {
        if (player == null) return;
        REVEALED_UNTIL.remove(player.getUUID());
        if (LAST_VISIBLE.remove(player.getUUID()) != null) {
            disable(player);
        }
        if (HEALTH_VIEWERS.remove(player.getUUID())) {
            Packets.sendToPlayer(player, healthSample(player, List.of()));
        }
    }

    public static void shutdown() {
        server = null;
        BRUSHES.clear();
        bounds = List.of();
        clearTracking();
    }

    public static void tick(ServerLevel level) {
        if (level == null || level.getGameTime() % SYNC_INTERVAL_TICKS != 0) return;
        GameManager manager = GameManager.get();
        boolean match = manager != null && manager.getPhase() == GameManager.Phase.PLAYING && ModState.isEnabled();
        long now = level.getGameTime();
        REVEALED_UNTIL.values().removeIf(reveal -> !reveal.live(now));
        boolean shifted = level.players().stream().anyMatch(com.myriad.character.skills.jie.JieState::isolated);
        boolean previewBrushes = !bounds.isEmpty() && ModState.isEnabled() && manager != null
                && manager.getPhase() == GameManager.Phase.WAITING && MatchArena.active() == MatchArena.Mode.DUEL
                && !com.myriad.game.intro.Trial.active(level.getServer()) && MatchArena.isArenaLevel(level);
        for (ServerPlayer viewer : level.players()) {
            if (viewer instanceof com.myriad.game.ai.AiHeroPlayer) continue;
            boolean active = ModState.isActiveFor(viewer);
            boolean duel = duelViewer(viewer);
            boolean participant = active && (duel || com.myriad.game.intro.Trial.owns(viewer)
                    || match && manager.isParticipant(viewer.getUUID()) && !TrainingMode.isEnabled(viewer));
            if (active && (participant || TrainingMode.isEnabled(viewer))) {
                publishHealth(viewer, healthSnapshot(viewer));
            } else if (ModState.isEnabled() && LaneSystem.previewActive() && level == level.getServer().overworld()) {
                var preview = new ArrayList<EnemyHealthPayload.Entry>();
                OverheadSamples.nearby(viewer, preview);
                publishHealth(viewer, healthSample(viewer, preview));
            } else if (HEALTH_VIEWERS.remove(viewer.getUUID())) {
                Packets.sendToPlayer(viewer, healthSample(viewer, List.of()));
            }
            if (!participant && !shifted) {
                if (previewBrushes && active) {
                    Frame preview = new Frame(viewer.getId(), level, Set.of(), Set.of(), 0, bounds);
                    if (!preview.equals(LAST_VISIBLE.put(viewer.getUUID(), preview)))
                        Packets.sendToPlayer(viewer, new NetworkSetup.FogVisibilityPayload(
                                false, List.of(), List.of(), 0, bounds));
                } else if (LAST_VISIBLE.remove(viewer.getUUID()) != null) disable(viewer);
                continue;
            }
            publishFrame(viewer, tactical(viewer), previewBrushes && active);
        }
        var players = level.getServer().getPlayerList();
        LAST_VISIBLE.entrySet().removeIf(entry -> {
            var current = players.getPlayer(entry.getKey());
            return current == null || current.level() != entry.getValue().level();
        });
        HEALTH_VIEWERS.removeIf(id -> players.getPlayer(id) == null);
    }

    /** Called after the current line-of-sight and skill-specific filters, before their first visual packet. */
    public static boolean prepareVisibleEffect(ServerPlayer viewer, ServerPlayer owner) {
        if (viewer == owner || viewer instanceof com.myriad.game.ai.AiHeroPlayer) return true;
        if (duelViewer(viewer)) {
            if (!canSee(viewer, owner)) return false;
        } else if (bounds.isEmpty()) return true;
        if (HeroRespawnSystem.isWaiting(viewer) && tactical(viewer)) {
            var eye = HeroRespawnSystem.followedAlly(viewer);
            if (eye == null ? !SkillTargets.sameTeam(viewer, owner) : !canSee(eye, owner)) return false;
        }
        Frame sent = LAST_VISIBLE.get(viewer.getUUID());
        int id = owner.getId();
        if (sent != null && sent.level() == viewer.level() && sent.observer() == viewer.getId()
                && sent.visible().contains(id) && (sent.detected().contains(id) || !BrushSight.hidden(owner)
                || SkillTargets.sameTeam(viewer, owner))) return true;
        if (!tactical(viewer)) return true;
        // A strike may reveal its owner before the end-of-tick fog update. Reuse that exact
        // observer policy (including death cameras), never add an id to an older frame by hand.
        return publishFrame(viewer, true, false).visible().contains(id);
    }

    private static Frame publishFrame(ServerPlayer viewer, boolean tactical, boolean preview) {
        ServerLevel level = viewer.level();
        var manager = GameManager.get();
        Set<Integer> visible = new HashSet<>();
        Set<Integer> detected = new HashSet<>();
        visible.add(viewer.getId());
        ServerPlayer eye = HeroRespawnSystem.isWaiting(viewer) ? HeroRespawnSystem.followedAlly(viewer) : viewer;
        for (ServerPlayer target : level.players()) {
            if (tactical && eye == null && manager.factionOf(target) != manager.factionOf(viewer)) continue;
            var source = tactical && eye != null ? eye : viewer;
            if (target != viewer) include(source, target, visible, detected, tactical);
            // The other body can be in a different patch even when its owner is hidden.
            if (tactical) for (ActorEntity actor : TwinState.actors(target))
                include(source, actor, visible, detected, true);
        }
        int state = tactical && eye == viewer ? brushState(viewer) : 0;
        Frame next = new Frame(viewer.getId(), level, visible, detected, state,
                duelViewer(viewer) ? DuelArena.brushes() : tactical || preview ? bounds : List.of());
        if (!next.equals(LAST_VISIBLE.get(viewer.getUUID()))) {
            Packets.sendToPlayer(viewer, new NetworkSetup.FogVisibilityPayload(true, List.copyOf(visible),
                    List.copyOf(detected), state, next.zones()));
            LAST_VISIBLE.put(viewer.getUUID(), next);
        }
        return next;
    }

    private static void include(ServerPlayer source, Entity target, Set<Integer> visible,
                                Set<Integer> detected, boolean tactical) {
        if (!canSee(source, target)) return;
        visible.add(target.getId());
        if (tactical && BrushSight.hidden(target) && teamTrueSight(source, target)) detected.add(target.getId());
    }

    private static void publishHealth(ServerPlayer viewer, EnemyHealthPayload sample) {
        boolean first = HEALTH_VIEWERS.add(viewer.getUUID());
        if (com.myriad.network.BattleSnapshots.of(viewer).sendHealth(sample, viewer.tickCount, first))
            Packets.sendToPlayer(viewer, sample);
    }

    public static EnemyHealthPayload healthSnapshot(ServerPlayer viewer) {
        var team = com.myriad.player.PlayerDataProvider.get(viewer).getFaction();
        boolean inTraining = TrainingGround.isTraining(viewer);
        var bars = new ArrayList<EnemyHealthPayload.Entry>();
        if (team != null && viewer.isAlive() && (!viewer.isSpectator() || HeroRespawnSystem.isWaiting(viewer))) {
            for (ServerPlayer target : viewer.level().players()) {
                var targetData = com.myriad.player.PlayerDataProvider.get(target);
                if (target == viewer) {
                    if (!viewer.isSpectator() && FirstGroupSkills.active(targetData.getCharacterId()))
                        bars.add(OverheadSamples.hero(viewer, target, true, ControlStatusSystem.controls(target)));
                    continue;
                }
                if (!com.myriad.character.skills.jie.JieState.together(viewer,target)) continue;
                if (!EnemyHealthPayload.Kind.HERO.visible(viewer.distanceToSqr(target)) || targetData.getFaction() == null || !TrainingGround.canFight(target)
                        || !target.isAlive() || target.isSpectator()
                        || invisibleTo(viewer, target) || !viewer.hasLineOfSight(target)) continue;
                boolean ally = inTraining ? !SkillTargets.hostile(viewer, target) : team == targetData.getFaction();
                // Sparring opponents can share a vanilla scoreboard team with friendly invisibility enabled.
                if (inTraining && !ally && target.isInvisible() && !target.isCurrentlyGlowing()) continue;
                if (!ally && (!canSee(viewer, target) || !maySeeControls(viewer, target, false))) continue;
                Controls controls = Controls.NONE;
                if (FirstGroupSkills.active(targetData.getCharacterId())
                        && EnemyHealthPayload.inRange(viewer.distanceToSqr(target))
                        && maySeeControls(viewer, target, ally)) {
                    controls = ControlStatusSystem.controls(target);
                }
                bars.add(OverheadSamples.hero(viewer, target, ally, controls));
            }
        }
        if (!com.myriad.character.skills.jie.JieState.isolated(viewer)) OverheadSamples.nearby(viewer, bars);
        return healthSample(viewer, bars);
    }

    private static boolean maySeeControls(ServerPlayer viewer, ServerPlayer target, boolean ally) {
        if (ally || !HeroRespawnSystem.isWaiting(viewer)) return true;
        var teammate = HeroRespawnSystem.followedAlly(viewer);
        return teammate != null
                && !invisibleTo(teammate, target) && teammate.hasLineOfSight(target) && canSee(teammate, target);
    }

    private static EnemyHealthPayload healthSample(ServerPlayer viewer, List<EnemyHealthPayload.Entry> bars) {
        long sequence = HEALTH_SEQUENCES.merge(viewer.connection, 1L, Long::sum);
        return new EnemyHealthPayload(viewer.level().dimension().identifier(), sequence, bars);
    }

    private static void disable(ServerPlayer viewer) {
        Packets.sendToPlayer(viewer, new NetworkSetup.FogVisibilityPayload(false, List.of()));
    }

    private static boolean duelViewer(ServerPlayer player) {
        return Duels.active() && (Duels.participant(player.getUUID()) || Duels.spectator(player.getUUID()))
                && player.level() == DuelArena.level(player.level().getServer());
    }

    /** Minimal bridge to the package-private vanilla tracker. */
    public interface DuelTracker {
        void myriad$refresh(ServerPlayer viewer);
    }

    /** A spectator has no sight source. A body is public only where the opposing seat can see it. */
    private static boolean duelPublic(ServerPlayer viewer, Entity target) {
        ServerPlayer owner = target instanceof ServerPlayer p ? p : TwinState.owner(target);
        if (owner == null || !Duels.participant(owner.getUUID()) || viewer.level() != target.level()) return false;
        for (var opponent : Duels.players()) {
            if (opponent != owner && activeObserver(opponent) && BrushSight.shared(opponent, target)
                    && BrushSight.personal(opponent, target) && opponent.hasLineOfSight(target)) return true;
        }
        return false;
    }

    /** The duel overlay does not replace the selected 3v3 map's brush configuration. */
    public static boolean tactical(ServerLevel level) {
        if (Duels.active()) return level != null && level == DuelArena.level(level.getServer());
        var manager = GameManager.get();
        if (bounds.isEmpty() || MatchArena.active() != MatchArena.Mode.DUEL || level == null
                || manager == null || manager.getPhase() != GameManager.Phase.PLAYING || !ModState.isEnabled())
            return false;
        // Resolving an implicit arena can inspect terrain. Bind once per round, never per sight ray.
        if (tacticalArena == null || tacticalStart != manager.getMatchStartTime()) {
            tacticalArena = MatchArena.arenaLevel(level.getServer());
            tacticalStart = manager.getMatchStartTime();
        }
        return tacticalArena == level;
    }

    public static boolean tactical(ServerPlayer viewer) {
        if (Duels.active()) return viewer != null && duelViewer(viewer) && ModState.isActiveFor(viewer);
        return viewer != null && tactical(viewer.level()) && ModState.isActiveFor(viewer)
                && !TrainingMode.isEnabled(viewer) && GameManager.get().isParticipant(viewer.getUUID());
    }

    public static boolean activeObserver(ServerPlayer viewer) {
        if (!tactical(viewer) || !viewer.isAlive() || viewer.isSpectator() || viewer.isRemoved()
                || HeroRespawnSystem.isWaiting(viewer)) return false;
        if (Duels.active()) return Duels.participant(viewer.getUUID());
        var manager = GameManager.get();
        return manager.isQueuedMatch() ? manager.hasCurrentQueueSeat(viewer)
                : com.myriad.game.ai.AiMatchRuntime.isAuthoritativeInstance(viewer.level().getServer(), viewer);
    }

    /** Detection is a temporary observation permission. It never strips skill invisibility. */
    public static boolean teamTrueSight(ServerPlayer viewer, Entity target) {
        if (viewer != null && Duels.spectator(viewer.getUUID()))
            return target != null && BrushSight.hidden(target) && duelPublic(viewer, target);
        return tactical(viewer) && target != null && BrushSight.trueSight(viewer, target);
    }

    public static boolean invisibleTo(ServerPlayer viewer, Entity target) {
        if (com.myriad.character.skills.keheng.KehengState.hidden(target)) return true;
        if (tactical(viewer) && (target instanceof ServerPlayer || target instanceof ActorEntity)
                && BrushSight.hidden(target) && !SkillTargets.sameTeam(viewer, target))
            return !teamTrueSight(viewer, target);
        return target.isInvisibleTo(viewer);
    }

    /** The caller still checks hostility, attack range and skill-specific eligibility. */
    public static boolean canLock(ServerPlayer viewer, Entity target) {
        return target != null && target.isAlive() && !target.isSpectator() && viewer.level() == target.level()
                && (!tactical(viewer) || activeObserver(viewer)) && !JieState.hiddenFromLock(target) && canSee(viewer, target)
                && !invisibleTo(viewer, target) && viewer.hasLineOfSight(target);
    }

    /** Only the warning already given to the owner. No identity or position of a spotter. */
    public static boolean exposedInBrush(ServerPlayer viewer) {
        return tactical(viewer) && brushAt(viewer.position()) != null && brushState(viewer) == 2;
    }

    private static int brushState(ServerPlayer viewer) {
        if (!activeObserver(viewer) || JieState.isolated(viewer)) return 0;
        String brush = brushAt(viewer.position());
        if (brush == null && !BrushSight.hidden(viewer)) return 0;
        for (var other : viewer.level().players()) {
            if (GameManager.get().factionOf(other) != GameManager.get().factionOf(viewer)
                    && activeObserver(other) && canSee(other, viewer)) return 2;
        }
        if (BrushSight.hidden(viewer)) return 3;
        return revealed(viewer) ? 2 : 1;
    }

    /** 直接目标类攻击的服务端可见性校验。盲放范围技能仍可命中迷雾中的单位。 */
    public static boolean canSee(ServerPlayer viewer, Entity target) {
        var trial = GameManager.realmTrial();
        if (trial != null && !trial.allowsBody(viewer,target)) return false;
        if (!com.myriad.character.skills.jie.JieState.together(viewer, target)) return false;
        if (viewer != target && Duels.spectator(viewer.getUUID())
                && (target instanceof ServerPlayer || target instanceof ActorEntity)) return duelPublic(viewer, target);
        if (viewer != target && tactical(viewer) && (target instanceof ServerPlayer || target instanceof ActorEntity))
            return BrushSight.shared(viewer, target);
        if (!(target instanceof ServerPlayer targetPlayer) || viewer == targetPlayer) return true;
        if (viewer.level() != targetPlayer.level()) return false;
        GameManager manager = GameManager.get();
        if (com.myriad.game.intro.Trial.fighter(viewer)) {
            return manager.factionOf(viewer)==manager.factionOf(targetPlayer) || personalCanSee(viewer,targetPlayer);
        }
        if (TrainingMode.isEnabled(viewer) || manager == null || manager.getPhase() != GameManager.Phase.PLAYING
                || !ModState.isActiveFor(viewer) || !manager.isParticipant(viewer.getUUID())) return true;
        if (!manager.isParticipant(targetPlayer.getUUID())) return false;
        if (HeroRespawnSystem.isWaiting(viewer)) {
            Faction team = manager.factionOf(viewer);
            if (team != null && team == manager.factionOf(targetPlayer)) return true;
            if (targetPlayer.isCurrentlyGlowing()) return true;
            for (ServerPlayer source : viewer.level().players()) {
                if (team == null || team != manager.factionOf(source)) continue;
                if (source.isAlive() && !source.isSpectator() && personalCanSee(source, targetPlayer)) return true;
            }
            return false;
        }
        if (viewer.isSpectator()) return true;
        Faction team = manager.factionOf(viewer);
        if (team != null && team == manager.factionOf(targetPlayer)) return true;
        if (targetPlayer.isCurrentlyGlowing()) return true;
        if (viewer.isAlive() && !viewer.isSpectator() && personalCanSee(viewer, targetPlayer)) return true;
        for (ServerPlayer source : viewer.level().players()) {
            if (source == viewer || team == null || team != manager.factionOf(source)) continue;
            if (source.isAlive() && !source.isSpectator() && personalCanSee(source, targetPlayer)) return true;
        }
        return false;
    }

    /** Incoming bearings never borrow an ally's sight or the spectator camera. Call before revealCombatant. */
    public static boolean personallySeesHero(ServerPlayer viewer, ServerPlayer hero) {
        return viewer.level() == hero.level() && viewer.distanceToSqr(hero) <= PLAYER_VISION_RADIUS * PLAYER_VISION_RADIUS
                && canSee(viewer, hero) && personalCanSee(viewer, hero);
    }

    public static boolean personallySeesPoint(ServerPlayer viewer, Vec3 point) {
        return viewer.position().distanceToSqr(point) <= PLAYER_VISION_RADIUS * PLAYER_VISION_RADIUS
                && personalCanSeePosition(viewer, point);
    }

    private static boolean personalCanSee(ServerPlayer viewer, ServerPlayer targetPlayer) {
        if (!com.myriad.character.skills.jie.JieState.together(viewer,targetPlayer)) return false;
        if (tactical(viewer)) return BrushSight.personal(viewer, targetPlayer);
        return withinVision(viewer, targetPlayer.position(), viewer.distanceToSqr(targetPlayer), targetPlayer);
    }

    /** 非实体战场特效的可见性判定；用于节点、边线等，避免全局粒子泄露迷雾外坐标。 */
    public static boolean canSeePosition(ServerPlayer viewer, Vec3 position) {
        return canSeePoint(viewer, position, false);
    }

    /** A firing emplacement reveals its own position, never the remote operator. */
    public static boolean canSeeRevealedPosition(ServerPlayer viewer, Vec3 position) {
        return canSeePoint(viewer, position, true);
    }

    private static boolean canSeePoint(ServerPlayer viewer, Vec3 position, boolean revealed) {
        if (viewer == null || position == null || JieState.isolated(viewer)) return false;
        if (Duels.spectator(viewer.getUUID())) {
            int count = 0;
            for (var hero : Duels.players()) {
                if (hero.level() != viewer.level() || !activeObserver(hero)
                        || !BrushSight.point(hero, position, position.add(0, .01, 0), revealed, null)) return false;
                count++;
            }
            return count == 2;
        }
        if (tactical(viewer)) return BrushSight.point(viewer, position, position.add(0, .01, 0), revealed, null);
        GameManager manager = GameManager.get();
        if (TrainingMode.isEnabled(viewer) || manager == null || manager.getPhase() != GameManager.Phase.PLAYING
                || !ModState.isActiveFor(viewer) || !manager.isParticipant(viewer.getUUID())) return true;
        if (viewer.isSpectator()) return true;
        Faction team = manager.factionOf(viewer);
        if (viewer.isAlive() && !viewer.isSpectator() && personalCanSeePosition(viewer, position)) return true;
        for (ServerPlayer source : viewer.level().players()) {
            if (source == viewer || team == null || team != manager.factionOf(source)) continue;
            if (source.isAlive() && !source.isSpectator() && personalCanSeePosition(source, position)) return true;
        }
        return false;
    }

    private static boolean personalCanSeePosition(ServerPlayer viewer, Vec3 position) {
        if (com.myriad.character.skills.jie.JieState.isolated(viewer)) return false;
        if (tactical(viewer)) return BrushSight.sees(viewer, position, position.add(0, .01, 0), brushAt(position));
        return withinVision(viewer, position, viewer.position().distanceToSqr(position), null);
    }

    // Keep a ward snapshot local to this source and target. Nearby open ground needs no ward lookup.
    private static boolean withinVision(ServerPlayer viewer, Vec3 position, double distanceSquared, ServerPlayer combatant) {
        boolean personal = distanceSquared <= PLAYER_VISION_RADIUS * PLAYER_VISION_RADIUS;
        List<Vec3> wards = List.of();
        if (!personal) {
            wards = TacticalSupplySystem.wardPositions(viewer.level(), GameManager.get().factionOf(viewer));
            if (!wardReaches(wards, position, null)) return false;
        }
        String brush = brushAt(position);
        if (brush == null) return true;
        if (combatant != null && revealed(combatant)) return true;
        if (brush.equals(brushAt(viewer.position()))) return true;
        if (distanceSquared <= TacticalSupplySystem.trueSightRadiusSqr()
                && TacticalSupplySystem.hasActiveTrueSight(viewer)) return true;
        if (GameManager.get() == null) return false;
        if (personal) wards = TacticalSupplySystem.wardPositions(viewer.level(), GameManager.get().factionOf(viewer));
        return wardReaches(wards, position, brush);
    }

    private static boolean wardReaches(List<Vec3> wards, Vec3 position, String brush) {
        for (Vec3 ward : wards) {
            if (ward.distanceToSqr(position) <= TacticalSupplySystem.wardVisionRadiusSqr()
                    && (brush == null || brush.equals(brushAt(ward)))) return true;
        }
        return false;
    }

    /** Only a living teammate or a ward that can actually see the objective may establish team knowledge. */
    public static boolean seesObjective(ServerLevel level, Faction team, Vec3 position) {
        var manager = GameManager.get();
        if (manager == null || manager.getPhase() != GameManager.Phase.PLAYING || team == null) return false;
        String brush = brushAt(position);
        boolean tactical = tactical(level);
        for (ServerPlayer source : level.players()) {
            double distance = source.distanceToSqr(position);
            if (distance > PLAYER_VISION_RADIUS * PLAYER_VISION_RADIUS) continue;
            if (manager.factionOf(source) != team || tactical && !activeObserver(source)) continue;
            if (com.myriad.character.skills.jie.JieState.isolated(source) || !source.isAlive() || source.isSpectator() || TrainingMode.isEnabled(source)
                    || !manager.isParticipant(source.getUUID())) continue;
            if (brush != null && !brush.equals(brushAt(source.position()))
                    && !(TacticalSupplySystem.hasActiveTrueSight(source)
                    && distance <= TacticalSupplySystem.trueSightRadiusSqr(level))) continue;
            if (clearSight(level, source.getEyePosition(), position)) return true;
        }
        for (Vec3 ward : TacticalSupplySystem.wardPositions(level, team)) {
            if (ward.distanceToSqr(position) <= TacticalSupplySystem.wardVisionRadiusSqr()
                    && (brush == null || brush.equals(brushAt(ward)))
                    && clearSight(level, ward.add(0, 0.5, 0), position)) return true;
        }
        return false;
    }

    /** Map rays may cross a chunk boundary but must never cause a terrain load. */
    public static boolean clearSight(ServerLevel level, Vec3 from, Vec3 to) {
        if (!level.hasChunksAt(net.minecraft.core.BlockPos.containing(from), net.minecraft.core.BlockPos.containing(to))) return false;
        return level.clip(new net.minecraft.world.level.ClipContext(from, to,
                net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                net.minecraft.world.phys.shapes.CollisionContext.empty())).getType()
                == net.minecraft.world.phys.HitResult.Type.MISS;
    }

    /** 攻击出手或目标实际损失血盾时，暂时失去草丛隐蔽。独立技能隐身另判。 */
    public static void revealCombatant(Entity entity) {
        revealCombatant(entity, COMBAT_REVEAL_TICKS);
    }

    public static void revealCombatant(Entity entity, int ticks) {
        if (!(entity instanceof ServerPlayer || entity instanceof ActorEntity) || entity.level().isClientSide()) return;
        var owner = TwinState.owner(entity);
        UUID seat = owner == null ? entity.getUUID() : owner.getUUID();
        var next = new Reveal(seat, DuelClock.now(entity) + ticks);
        REVEALED_UNTIL.merge(entity.getUUID(), next, (a, b) -> a.until() >= b.until() ? a : b);
    }

    public static boolean revealed(Entity entity) {
        var reveal = REVEALED_UNTIL.get(entity.getUUID());
        return reveal != null && reveal.live(entity.level().getGameTime());
    }

    /** 小兵没有队友共享视野：隐身或进入另一片草丛就会立即失去其仇恨。 */
    public static boolean concealedFromNpc(Entity observer, ServerPlayer target) {
        if (!com.myriad.character.skills.jie.JieState.together(observer,target)) return true;
        if (tactical(target)) {
            if (BrushSight.hidden(target)) return true;
            if (revealed(target)) return false;
        } else {
            if (target.isCurrentlyGlowing()) return false;
            if (target.isInvisible()) return true;
        }
        String brush = brushAt(target.position());
        return brush != null && !brush.equals(brushAt(observer.position()));
    }

    public static boolean visibleToTower(Entity tower, Faction defenders, ServerPlayer target) {
        if (!com.myriad.character.skills.jie.JieState.together(tower, target)) return false;
        if (!concealedFromNpc(tower, target)) return true;
        if (tactical(target)) {
            for (var ally : target.level().players()) {
                if (GameManager.get().factionOf(ally) == defenders && activeObserver(ally)
                        && canSee(ally, target)) return true;
            }
            return false;
        }
        if (target.isInvisible()) return false;
        var manager = GameManager.get();
        return target.level().players().stream().anyMatch(ally -> manager.isParticipant(ally.getUUID())
                && manager.factionOf(ally) == defenders && ally.isAlive() && !ally.isSpectator()
                && !TrainingMode.isEnabled(ally) && personalCanSee(ally, target));
    }

    public static String brushAt(Vec3 position) {
        if (Duels.active()) {
            int id = DuelArena.brushId(position);
            if (id != 0) return id == 1 ? "duel_north" : "duel_south";
        }
        for (Map.Entry<String, BrushDraft> entry : BRUSHES.entrySet()) {
            BrushDraft brush = entry.getValue();
            if (!brush.complete()) continue;
            if (position.x >= brush.min.getX() && position.x < brush.max.getX() + 1.0
                    && position.y >= brush.min.getY() && position.y < brush.max.getY() + 1.0
                    && position.z >= brush.min.getZ() && position.z < brush.max.getZ() + 1.0) {
                return entry.getKey();
            }
        }
        return null;
    }

    public static boolean setBrushCorner(String id, int corner, BlockPos pos) {
        if (!canEdit() || !validId(id) || (corner != 1 && corner != 2) || pos == null) return false;
        String normalized = id.toLowerCase(java.util.Locale.ROOT);
        var next = brushEditBase();
        if (next == null) return false;
        var previous = next.getOrDefault(normalized, new BrushDraft(null, null));
        next.put(normalized, corner == 1 ? new BrushDraft(pos.immutable(), previous.pos2)
                : new BrushDraft(previous.pos1, pos.immutable()));
        return saveBrushes(next);
    }

    public static boolean removeBrush(String id) {
        if (!canEdit() || id == null) return false;
        var next = brushEditBase();
        if (next == null) return false;
        return next.remove(id.toLowerCase(java.util.Locale.ROOT)) != null && saveBrushes(next);
    }

    private static Map<String, BrushDraft> brushEditBase() {
        return ArenaConfigFile.readForEdit(configPath(), VisionSystem::decodeBrushes,
                () -> new LinkedHashMap<>(BRUSHES)).orElse(null);
    }

    public static List<BrushInfo> brushInfos() {
        List<BrushInfo> result = new ArrayList<>();
        for (Map.Entry<String, BrushDraft> entry : BRUSHES.entrySet()) {
            if (entry.getValue().complete()) result.add(entry.getValue().info(entry.getKey()));
        }
        return List.copyOf(result);
    }

    private static volatile java.util.function.BiPredicate<net.minecraft.world.level.Level, BlockPos> clientFoliage =
            (level, pos) -> false;

    public static void bindClientFoliage(java.util.function.BiPredicate<net.minecraft.world.level.Level, BlockPos> test) {
        clientFoliage = test;
    }

    /** Integrated servers still use their own arena and bounds, never the local camera's snapshot. */
    public static boolean tacticalFoliage(net.minecraft.world.level.Level level, BlockPos pos) {
        if (level.isClientSide()) return clientFoliage.test(level, pos);
        if (!(level instanceof ServerLevel serverLevel) || !tactical(serverLevel)) return false;
        for (var zone : Duels.active() ? DuelArena.brushes() : bounds) if (zone.baseContains(pos)) return true;
        return false;
    }

    /** 包含尚未放完两个角点的区域，供地图编辑器继续配置。 */
    public static List<BrushDraftInfo> brushDraftInfos() {
        List<BrushDraftInfo> result = new ArrayList<>();
        for (Map.Entry<String, BrushDraft> entry : BRUSHES.entrySet()) {
            BrushDraft draft = entry.getValue();
            result.add(new BrushDraftInfo(entry.getKey(), draft.pos1, draft.pos2));
        }
        return List.copyOf(result);
    }

    private static boolean canEdit() {
        GameManager manager = GameManager.get();
        return server != null && (manager == null || manager.getPhase() == GameManager.Phase.WAITING);
    }

    private static boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_-]{1,32}");
    }

    private static boolean saveBrushes(Map<String, BrushDraft> next) {
        JsonArray array = new JsonArray();
        for (Map.Entry<String, BrushDraft> entry : next.entrySet()) {
            JsonObject json = new JsonObject();
            json.addProperty("id", entry.getKey());
            if (entry.getValue().pos1 != null) {
                writePos(json, "x1", "y1", "z1", entry.getValue().pos1);
            }
            if (entry.getValue().pos2 != null) {
                writePos(json, "x2", "y2", "z2", entry.getValue().pos2);
            }
            array.add(json);
        }
        JsonObject root = new JsonObject();
        root.add("brushes", array);
        if (!ArenaConfigFile.save(configPath(), root)) return false;
        activateBrushes(next);
        return true;
    }

    public static void trialBrush(ServerLevel level,BlockPos a,BlockPos b) {
        if (com.myriad.game.intro.Trial.active(level.getServer())) activateBrushes(Map.of("practice",new BrushDraft(a,b)));
    }

    public static void activateBrushes(Map<String, BrushDraft> next) {
        BRUSHES.clear();
        BRUSHES.putAll(next);
        tacticalArena = null;
        bounds = brushInfos().stream().map(b -> new NetworkSetup.FogVisibilityPayload.Brush(b.min(), b.max())).toList();
    }

    public static Map<String, BrushDraft> decodeBrushes(JsonObject root) {
        var next = new LinkedHashMap<String, BrushDraft>();
        var array = ArenaConfigFile.array(root, "brushes");
        for (JsonElement element : array) {
            JsonObject json = element.getAsJsonObject();
            String id = json.get("id").getAsString();
            if (!validId(id)) continue;
            BlockPos pos1 = readOptionalPos(json, "x1", "y1", "z1");
            BlockPos pos2 = readOptionalPos(json, "x2", "y2", "z2");
            if (pos1 == null && pos2 == null) continue;
            next.put(id.toLowerCase(java.util.Locale.ROOT), new BrushDraft(pos1, pos2));
        }
        return next;
    }

    private static void writePos(JsonObject json, String x, String y, String z, BlockPos pos) {
        json.addProperty(x, pos.getX());
        json.addProperty(y, pos.getY());
        json.addProperty(z, pos.getZ());
    }

    private static BlockPos readOptionalPos(JsonObject json, String x, String y, String z) {
        if (!json.has(x) || !json.has(y) || !json.has(z)) return null;
        return new BlockPos(json.get(x).getAsInt(), json.get(y).getAsInt(), json.get(z).getAsInt());
    }

    private static Path configPath() {
        return MatchArena.configPath(server, "myriad_brush_zones.json");
    }
}
