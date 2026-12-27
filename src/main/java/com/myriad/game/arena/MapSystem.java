package com.myriad.game.arena;

import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.signal.TacticalMap;
import com.myriad.network.MinimapProjection;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.myriad.network.NetworkSetup;
import com.myriad.network.RiftCrabMarker;
import java.util.EnumMap;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import com.myriad.network.Packets;

/**
 * 服务端权威小地图。四角按左上、右上、右下、左下设置，支持相对世界 X/Z 轴旋转的矩形。
 * 基础层不含敌方英雄。独立的 MapSight 只向合法视角发送当前获准的动态情报。
 */
public final class MapSystem {
    private MapSystem() {}

    public static final int CORNER_COUNT = 4;
    public static final int WARD = 11;
    public static final int RESPAWNING = 12;
    private static final String FILE_NAME = "myriad_minimap.json";
    private static final Map<Integer, BlockPos> CORNERS = new LinkedHashMap<>();
    private static Identifier backdrop;
    private static MinecraftServer server;

    public static void initialize(MinecraftServer minecraftServer) {
        server = minecraftServer;
        ArenaConfigFile.readOptional(configPath(), root -> decodeLayout(root, false)).ifPresent(MapSystem::activate);
    }

    public static void shutdown() {
        TacticalMap.invalidate();
        server = null;
        CORNERS.clear();
        backdrop = null;
    }

    public static boolean setCorner(int slot, BlockPos pos) {
        if (!canEdit() || slot < 1 || slot > CORNER_COUNT || pos == null) return false;
        var next = cornerEditBase();
        if (next == null) return false;
        return save(next.edit(slot, pos.immutable()));
    }

    public static boolean clearCorner(int slot) {
        if (!canEdit() || slot < 1 || slot > CORNER_COUNT) return false;
        var next = cornerEditBase();
        if (next == null) return false;
        return save(next.edit(slot, null));
    }

    private static Layout cornerEditBase() {
        return ArenaConfigFile.readForEdit(configPath(), root -> decodeLayout(root, false),
                () -> new Layout(new LinkedHashMap<>(CORNERS), backdrop)).orElse(null);
    }

    public static BlockPos corner(int slot) {
        return CORNERS.get(slot);
    }

    public static boolean configured() {
        return geometry() != null;
    }

    /** 技能落点等服务端逻辑使用的地图边界校验；未配置边界时不额外限制。 */
    public static boolean contains(double x, double z) {
        Geometry geometry = geometry();
        return geometry == null || geometry.contains(x, z);
    }

    /** HUD 要求逐 tick 刷新：每 tick 同步队友、兵线与建筑标记。 */
    public static void tick(ServerLevel level) {
        if (level.players().isEmpty()) return;
        Geometry geometry = geometry();
        if (geometry == null) {
            for (ServerPlayer player : level.players()) sendChanged(player, EMPTY, null);
            return;
        }
        GameManager manager = GameManager.get();
        if (manager == null) return;
        TacticalMap.bind(level, () -> MinimapProjection.of(snapshot(List.of(), List.of(), List.of(), 0, 0)));
        var units = LaneSystem.minimapUnits(level);
        var unitsByTeam = new EnumMap<Faction, List<NetworkSetup.MinimapMarker>>(Faction.class);
        List<NetworkSetup.MinimapMarker> camps = neutralCampMarkers();
        List<NetworkSetup.MinimapPathPoint> paths = LaneSystem.minimapPaths().stream()
                .map(point -> new NetworkSetup.MinimapPathPoint(point.lane(), point.order(),
                        (float) point.x(), (float) point.z()))
                .toList();
        var layers = new EnumMap<Faction, MapSight.Layer>(Faction.class);
        var crabsByTeam = new EnumMap<Faction, List<RiftCrabMarker>>(Faction.class);
        boolean trial = com.myriad.game.intro.Trial.active(level.getServer());
        for (ServerPlayer viewer : level.players()) {
            if (trial && !com.myriad.game.intro.Trial.owns(viewer)) continue;
            if (!ModState.isActiveFor(viewer) || manager.isQueuedMatch() && (!manager.isParticipant(viewer.getUUID())
                    || manager.getPhase() == GameManager.Phase.PLAYING && (!manager.hasCurrentQueueSeat(viewer)
                    || manager.factionOf(viewer) != com.myriad.player.PlayerDataProvider.get(viewer).getFaction()))) {
                sendChanged(viewer, EMPTY, null);
                continue;
            }
            Faction viewerFaction = manager.factionOf(viewer);
            long version = TacticalMap.versionFor(viewer);
            var sight = com.myriad.network.BattleSnapshots.of(viewer).sight();
            long session = sight.bind(viewer, version, viewerFaction);
            boolean restricted = manager.isQueuedMatch() && (version == 0 || MapSight.enabled() && session == 0);
            List<NetworkSetup.MinimapMarker> markers = new ArrayList<>();
            markers.addAll(camps);
            if (viewerFaction != null) {
                for (ServerPlayer candidate : level.players()) {
                    if (trial && !com.myriad.game.intro.Trial.mapMember(candidate)) continue;
                    if (!ModState.isActiveFor(candidate) || manager.factionOf(candidate) != viewerFaction) continue;
                    if (HeroRespawnSystem.isWaiting(candidate)) {
                        // Never publish the free camera or a followed ally as the dead player's location.
                        var fountain = LaneSystem.fountainPoint(viewerFaction);
                        if (fountain != null && geometry.contains(fountain.getX()+.5, fountain.getZ()+.5))
                            markers.add(new NetworkSetup.MinimapMarker(RESPAWNING, NetworkSetup.factionId(viewerFaction),
                                    fountain.getX()+.5f, fountain.getZ()+.5f, candidate.getUUID()));
                        continue;
                    }
                    if (!candidate.isAlive() || candidate.isSpectator()
                            || !geometry.contains(candidate.getX(), candidate.getZ())) continue;
                    markers.add(new NetworkSetup.MinimapMarker(candidate == viewer ? 1 : 0,
                            NetworkSetup.factionId(viewerFaction), (float) candidate.getX(),
                            (float) candidate.getZ(), candidate.getUUID(), candidate == viewer || candidate.isSpectator()
                                    ? NetworkSetup.MinimapMarker.NO_HEADING
                                    : NetworkSetup.MinimapMarker.encodeHeading(candidate.getYRot())));
                }
            }
            if (restricted) {
                markers.addAll(teamMarkers(level, geometry, units, null));
            } else if (viewerFaction != null) {
                markers.addAll(unitsByTeam.computeIfAbsent(viewerFaction,
                        team -> teamMarkers(level, geometry, units, team)));
            } else {
                markers.addAll(teamMarkers(level, geometry, units, null));
            }
            List<RiftCrabMarker> crabs = restricted || session > 0 || viewerFaction == null || !manager.isParticipant(viewer.getUUID())
                    || TrainingMode.isEnabled(viewer) ? List.of()
                    : crabsByTeam.computeIfAbsent(viewerFaction, team -> MonsterManager.crabMapMarkers(level, team));
            sendChanged(viewer, snapshot(paths, markers, crabs, version, session), backdrop);
            if (sight.due(level.getGameTime())) {
                var map = TacticalMap.forPlayer(viewer);
                if (map != null) {
                    var layer = layers.computeIfAbsent(viewerFaction, team -> MapSight.layer(level, team, map.projection(), units));
                    sight.publish(viewer, layer, map.projection());
                }
            }
        }
    }

    /** Public structures, friendly vision and only those enemy minions genuinely seen by a member or ward. */
    private static List<NetworkSetup.MinimapMarker> teamMarkers(ServerLevel level, Geometry geometry,
            List<LaneSystem.MinimapUnit> units, Faction side) {
        var result = new ArrayList<NetworkSetup.MinimapMarker>();
        for (var unit : units) {
            if (!geometry.contains(unit.x(), unit.z())) continue;
            if (unit.sightPoint() != null && (side == null || unit.faction() != side
                    && !VisionSystem.seesObjective(level, side, unit.sightPoint()))) continue;
            result.add(new NetworkSetup.MinimapMarker(unit.kind(), NetworkSetup.factionId(unit.faction()),
                    (float)unit.x(), (float)unit.z(), NetworkSetup.MinimapMarker.NO_PLAYER));
        }
        for (var point : TacticalSupplySystem.wardPositions(level, side)) {
            if (geometry.contains(point.x, point.z)) result.add(new NetworkSetup.MinimapMarker(WARD,
                    NetworkSetup.factionId(side), (float)point.x, (float)point.z, NetworkSetup.MinimapMarker.NO_PLAYER));
        }
        return result;
    }

    private static void sendChanged(ServerPlayer viewer, NetworkSetup.MinimapSnapshotPayload snapshot, Identifier texture) {
        var delivery = com.myriad.network.BattleSnapshots.of(viewer);
        if (!snapshot.configured()) delivery.sight().bind(viewer, 0, null);
        var art = new NetworkSetup.MinimapBackdropPayload(texture);
        if (delivery.sendMapBackdrop(art)) Packets.sendToPlayer(viewer, art);
        if (delivery.sendMap(snapshot)) Packets.sendToPlayer(viewer, snapshot);
    }

    /** Fixed configured locations only: no live entities, respawn timers or fog-hidden information. */
    public static List<NetworkSetup.MinimapMarker> neutralCampMarkers() {
        Geometry geometry = geometry();
        if (geometry == null) return List.of();
        List<NetworkSetup.MinimapMarker> result = new ArrayList<>();
        for (MonsterManager.SpawnPointInfo camp : MonsterManager.spawnPointInfos()) {
            float x = camp.pos().getX() + 0.5F;
            float z = camp.pos().getZ() + 0.5F;
            if (!geometry.contains(x, z)) continue;
            result.add(new NetworkSetup.MinimapMarker(camp.boss()
                    ? NetworkSetup.MinimapMarker.BOSS : NetworkSetup.MinimapMarker.CAMP,
                    0, x, z, NetworkSetup.MinimapMarker.NO_PLAYER));
        }
        return List.copyOf(result);
    }

    private static NetworkSetup.MinimapSnapshotPayload snapshot(List<NetworkSetup.MinimapPathPoint> paths,
            List<NetworkSetup.MinimapMarker> markers, List<RiftCrabMarker> crabs, long mapVersion, long session) {
        BlockPos p1 = CORNERS.get(1);
        BlockPos p2 = CORNERS.get(2);
        BlockPos p3 = CORNERS.get(3);
        BlockPos p4 = CORNERS.get(4);
        return new NetworkSetup.MinimapSnapshotPayload(true,
                p1.getX() + 0.5F, p1.getZ() + 0.5F,
                p2.getX() + 0.5F, p2.getZ() + 0.5F,
                p3.getX() + 0.5F, p3.getZ() + 0.5F,
                p4.getX() + 0.5F, p4.getZ() + 0.5F,
                paths,
                List.copyOf(markers), crabs, mapVersion, mapVersion > 0 && TacticalMap.expanded(), session);
    }

    private static final NetworkSetup.MinimapSnapshotPayload EMPTY = new NetworkSetup.MinimapSnapshotPayload(
            false, 0, 0, 0, 0, 0, 0, 0, 0, List.of(), List.of(), List.of());

    private static Geometry geometry() {
        return geometry(CORNERS);
    }

    private static Geometry geometry(Map<Integer, BlockPos> corners) {
        BlockPos p1 = corners.get(1);
        BlockPos p2 = corners.get(2);
        BlockPos p3 = corners.get(3);
        BlockPos p4 = corners.get(4);
        if (p1 == null || p2 == null || p3 == null || p4 == null) return null;

        // 对边取平均，四个设置点都会参与矩形坐标系计算，并容忍管理员落点的轻微误差。
        double ux = ((p2.getX() - p1.getX()) + (p3.getX() - p4.getX())) * 0.5;
        double uz = ((p2.getZ() - p1.getZ()) + (p3.getZ() - p4.getZ())) * 0.5;
        double vx = ((p4.getX() - p1.getX()) + (p3.getX() - p2.getX())) * 0.5;
        double vz = ((p4.getZ() - p1.getZ()) + (p3.getZ() - p2.getZ())) * 0.5;
        double det = ux * vz - uz * vx;
        if (ux * ux + uz * uz < 16.0 || vx * vx + vz * vz < 16.0 || Math.abs(det) < 1.0) return null;
        return new Geometry(p1.getX() + 0.5, p1.getZ() + 0.5, ux, uz, vx, vz, det);
    }

    private record Geometry(double originX, double originZ,
            double ux, double uz, double vx, double vz, double determinant) {
        boolean contains(double x, double z) {
            double rx = x - originX;
            double rz = z - originZ;
            double u = (rx * vz - rz * vx) / determinant;
            double v = (ux * rz - uz * rx) / determinant;
            return u >= 0.0 && u <= 1.0 && v >= 0.0 && v <= 1.0;
        }
    }

    private static boolean canEdit() {
        GameManager manager = GameManager.get();
        return server != null && (manager == null || manager.getPhase() == GameManager.Phase.WAITING);
    }

    private static boolean save(Layout layout) {
        var next = layout.corners();
        JsonArray array = new JsonArray();
        for (int slot = 1; slot <= CORNER_COUNT; slot++) {
            BlockPos pos = next.get(slot);
            if (pos == null) continue;
            JsonObject point = new JsonObject();
            point.addProperty("slot", slot);
            point.addProperty("x", pos.getX());
            point.addProperty("y", pos.getY());
            point.addProperty("z", pos.getZ());
            array.add(point);
        }
        JsonObject root = new JsonObject();
        root.add("corners", array);
        if (layout.backdrop() != null) root.addProperty("backdrop", layout.backdrop().toString());
        if (!ArenaConfigFile.save(configPath(), root)) return false;
        activate(layout);
        return true;
    }

    public static void activate(Layout next) {
        TacticalMap.invalidate();
        CORNERS.clear();
        CORNERS.putAll(next.corners());
        backdrop = next.backdrop();
    }

    public record Layout(Map<Integer, BlockPos> corners, Identifier backdrop) {
        public Layout edit(int slot, BlockPos pos) {
            var next = new LinkedHashMap<>(corners);
            BlockPos previous = pos == null ? next.remove(slot) : next.put(slot, pos);
            boolean sameProjection = previous == null ? pos == null : pos != null
                    && previous.getX() == pos.getX() && previous.getZ() == pos.getZ();
            return new Layout(next, sameProjection ? backdrop : null);
        }
    }

    public static Layout decodeLayout(JsonObject root, boolean duel) {
        var corners = new LinkedHashMap<Integer, BlockPos>();
        var rows = ArenaConfigFile.array(root, "corners");
        for (JsonElement element : rows) {
            JsonObject point = element.getAsJsonObject();
            int slot = point.get("slot").getAsInt();
            if (slot >= 1 && slot <= CORNER_COUNT) {
                corners.put(slot, new BlockPos(point.get("x").getAsInt(), point.get("y").getAsInt(),
                        point.get("z").getAsInt()));
            }
        }
        if (duel && (rows.size() != CORNER_COUNT || geometry(corners) == null))
            throw new IllegalArgumentException("corners must define four distinct slots and a usable map area");
        JsonElement entry = root.get("backdrop");
        Identifier texture = entry != null && entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()
                ? Identifier.tryParse(entry.getAsString()) : null;
        if (texture != null && (!texture.getPath().startsWith("minimap/maps/")
                || texture.getPath().contains("..") || texture.getPath().endsWith("/"))) texture = null;
        return new Layout(corners, texture);
    }

    private static Path configPath() {
        return MatchArena.configPath(server, FILE_NAME);
    }
}
