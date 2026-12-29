package com.myriad.game.arena;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.jie.JieState;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ModState;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.signal.TacticalMap;
import com.myriad.game.signal.TeamSignals;
import com.myriad.network.MinimapProjection;
import com.myriad.network.NetworkSetup;
import com.myriad.network.Packets;
import com.myriad.network.payload.MapIntelPayload;
import com.myriad.network.payload.MapIntelPayload.Building;
import com.myriad.network.payload.MapIntelPayload.Camp;
import com.myriad.network.payload.MapIntelPayload.Contact;
import com.myriad.network.payload.MapSignalRequest;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;

/** Per-recipient authority, stored with the connection's battle snapshots, never persisted. */
public final class MapSight {
    public static boolean enabled() {
        return TacticalMap.expanded() && !Boolean.getBoolean("myriad.disableMapIntel");
    }

    private static long nextSession;
    private long version, session, last = -1, full = -1;
    private int eyeId;
    private Faction faction;
    private int[] rows;
    private final ArrayDeque<Observation> history = new ArrayDeque<>();
    private record Observation(long tick, List<Contact> contacts) {}
    record Layer(int[] rows, List<Building> buildings, List<Camp> camps) {}

    private static ServerPlayer authorizedEye(ServerPlayer player) {
        if (!enabled() || player instanceof AiHeroPlayer || TacticalMap.forPlayer(player) == null
                || !(TeamSignals.viewpoint(player) instanceof ServerPlayer eye)
                || eye.isSpectator() || !eye.isAlive() || eye.level() != player.level()
                || JieState.isolated(player) || JieState.isolated(eye)
                || GameManager.get().factionOf(eye) != GameManager.get().factionOf(player)) return null;
        return eye;
    }

    long bind(ServerPlayer viewer, long mapVersion, Faction team) {
        var eye = mapVersion == 0 || team == null ? null : authorizedEye(viewer);
        if (eye == null || session == 0 || version != mapVersion || faction != team || eyeId != eye.getId()) {
            history.clear();
            rows = null;
            last = full = -1;
            version = mapVersion;
            faction = team;
            eyeId = eye == null ? 0 : eye.getId();
            session = eye == null ? 0 : ++nextSession;
        }
        return session;
    }

    boolean due(long now) {
        return session > 0 && (last < 0 || now - last >= MapIntelPayload.INTERVAL);
    }

    static Layer layer(ServerLevel level, Faction team, MinimapProjection projection, List<LaneSystem.MinimapUnit> units) {
        var camps = new ArrayList<Camp>();
        var sites = new java.util.HashMap<String, MonsterManager.SpawnPointInfo>();
        for (var site : MonsterManager.spawnPointInfos()) sites.put(site.id(), site);
        for (var info : MonsterManager.campSnapshotsFor(level, team)) {
            var site = sites.get(info.spawnPointId());
            if (site == null || site.largeRandom() || !info.alive() && info.respawnAtTick() <= level.getGameTime()) continue;
            float x = site.pos().getX() + .5f, z = site.pos().getZ() + .5f;
            if (!inside(projection, x, z)) continue;
            // Ordinary sites only reveal an observed monster or a visible respawn stand, never a first-spawn schedule.
            if (!site.boss() && !info.alive() && !MonsterManager.observedTimer(level, team, site.id())) continue;
            camps.add(new Camp(x, z, info.alive() ? 0 : info.respawnAtTick()));
        }
        var buildings = LaneSystem.mapBuildings(level, team).stream()
                .filter(b -> inside(projection, b.x(), b.z())).limit(128).toList();
        return new Layer(MapFog.rows(level, team, projection, units), buildings, camps.stream().limit(512).toList());
    }

    private static boolean inside(MinimapProjection projection, double x, double z) {
        var uv = projection.project(x, z);
        return uv[0] >= 0 && uv[0] <= 1 && uv[1] >= 0 && uv[1] <= 1;
    }

    /** A light fog cell, a glowing outline or a spectator's vanilla privileges cannot authorize a portrait. */
    private static boolean visible(ServerPlayer eye, ServerPlayer target, Faction team) {
        var manager = GameManager.get();
        return target != null && target.level() == eye.level() && target.isAlive() && !target.isSpectator()
                && !JieState.isolated(target) && !HeroRespawnSystem.isWaiting(target)
                && manager.hasCurrentQueueSeat(target) && ModState.isActiveFor(target)
                && manager.factionOf(target) != null && manager.factionOf(target) != team
                && manager.factionOf(target) == PlayerDataProvider.get(target).getFaction()
                && FirstGroupSkills.active(PlayerDataProvider.get(target).getCharacterId())
                && VisionSystem.canSee(eye, target)
                && (VisionSystem.tactical(eye) || !target.isInvisible() && !target.isInvisibleTo(eye)
                    && !target.hasEffect(MobEffects.INVISIBILITY)
                    && (VisionSystem.brushAt(target.position()) == null
                        || VisionSystem.seesObjective(eye.level(), team, target.position().add(0, .1, 0)))
                    && VisionSystem.seesObjective(eye.level(), team, target.getEyePosition()));
    }

    void publish(ServerPlayer viewer, Layer layer, MinimapProjection projection) {
        var eye = authorizedEye(viewer);
        if (eye == null || eye.getId() != eyeId) return;
        var level = viewer.level();
        long now = level.getGameTime();
        var enemies = new ArrayList<Contact>();
        for (var target : level.players()) {
            if (enemies.size() == 5) break;
            if (inside(projection, target.getX(), target.getZ()) && visible(eye, target, faction))
                enemies.add(new Contact(target.getUUID(), PlayerDataProvider.get(target).getCharacterId(),
                        target.getX(), target.getZ()));
        }
        boolean refresh = rows == null || now - full >= 40;
        var changed = new ArrayList<Integer>();
        int mask = 0;
        for (int i = 0; i < MapIntelPayload.SIZE; i++) {
            if (!refresh && rows[i] == layer.rows[i]) continue;
            mask |= 1 << i;
            changed.add(layer.rows[i]);
        }
        var packet = new MapIntelPayload(version, session, level.dimension().identifier().toString(),
                NetworkSetup.factionId(faction), eyeId, now, refresh ? -1 : last, mask,
                changed, enemies, layer.buildings, layer.camps);
        Packets.sendToPlayer(viewer, packet);
        rows = layer.rows;
        last = now;
        if (refresh) full = now;
        history.addLast(new Observation(now, packet.enemies()));
        while (now - history.getFirst().tick > MapIntelPayload.MEMORY) history.removeFirst();
    }

    /** Match a point we actually sent before looking at an entity. Never resolve an arbitrary client location. */
    public boolean accepts(ServerPlayer viewer, MapSignalRequest request, MinimapProjection projection) {
        var eye = authorizedEye(viewer);
        long now = viewer.level().getGameTime();
        if (eye == null || eyeId != eye.getId() || faction != GameManager.get().factionOf(viewer)
                || request.sightSession() != session || request.mapVersion() != version
                || now < last || now - last > MapIntelPayload.STALE || now - request.observed() > MapIntelPayload.MEMORY)
            return false;
        for (var observation : history) {
            if (observation.tick != request.observed()) continue;
            for (var contact : observation.contacts) {
                var uv = projection.project(contact.x(), contact.z());
                if (Math.abs(uv[0] - request.u()) > 1e-9 || Math.abs(uv[1] - request.v()) > 1e-9) continue;
                for (var frame : history) {
                    if (frame.tick > observation.tick && frame.contacts.stream().noneMatch(c -> c.id().equals(contact.id())))
                        return false;
                }
                var target = AiMatchRuntime.resolveHero(viewer.level().getServer(), contact.id());
                return visible(eye, target, faction) && inside(projection, target.getX(), target.getZ());
            }
        }
        return false;
    }
}
