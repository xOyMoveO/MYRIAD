package com.myriad.game.battlefield;

import com.myriad.game.arena.CherryRiftMonsterEntity;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.mojang.authlib.GameProfile;
import com.myriad.combat.DamageCalc;
import com.myriad.network.MinimapProjection;
import com.myriad.network.NetworkSetup.MinimapBackdropPayload;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.NetworkSetup.MinimapSnapshotPayload;
import com.myriad.network.RiftCrabMarker;
import com.myriad.network.RiftCrabMarker.Status;
import com.myriad.player.PlayerDataProvider;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class RiftCrabMinimapChecks {
    private record Viewer(ServerPlayer player, List<MinimapSnapshotPayload> snapshots, List<MinimapBackdropPayload> backdrops) {
        List<RiftCrabMarker> crabs() { return snapshots.getLast().crabs(); }
        RiftCrabMarker crab() { return crabs().getFirst(); }
        MinimapMarker mark(Viewer target) {
            return snapshots.getLast().markers().stream().filter(row -> row.playerId().equals(target.player.getUUID()))
                    .findFirst().orElse(null);
        }
    }

    public static void run(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var server = level.getServer();
        var clock = (ServerLevelData) level.getLevelData();
        long savedTime = level.getGameTime();
        boolean savedEnabled = ModState.isEnabled();
        var savedManager = GameManager.snapshot();
        var savedMonsters = MonsterManager.snapshot();
        Path campFile = MatchArena.configPath(server, "myriad_monster_spawns.json");
        Path mapFile = MatchArena.configPath(server, "myriad_minimap.json");
        var viewers = new ArrayList<Viewer>();
        try {
            byte[] campBackup = read(campFile), mapBackup = read(mapFile);
            try {
                Files.writeString(campFile, "{\"points\":[]}");
                Files.writeString(mapFile, "{\"corners\":[]}");
                MonsterManager.reloadArena(server);
                MapSystem.initialize(server);
                GameManager.create();
                GameManager.get().setServer(server);
                ModState.setEnabled(true);
                BlockPos camp = h.absolutePos(new BlockPos(3, 8, 3));
                for (int i = 0; i < 4; i++) {
                    int dx = i == 1 || i == 2 ? 45 : -45;
                    MapSystem.setCorner(i + 1, camp.offset(dx, 0, i < 2 ? -45 : 45));
                }
                var map = com.google.gson.JsonParser.parseString(Files.readString(mapFile)).getAsJsonObject();
                Identifier backdrop = Identifier.parse("myriad:minimap/maps/cherry_rift_frontline_3v3_v2");
                map.addProperty("backdrop", backdrop.toString());
                Files.writeString(mapFile, map.toString());
                MapSystem.initialize(server);
                MonsterManager.setSpawnPoint("crab", camp, MonsterType.CHERRY_RIFT_CRAB, false);
                MonsterManager.setSpawnPoint("hare", camp.offset(18, 0, 0), MonsterType.CHERRY_FROST_HARE, false);
                MonsterManager.setSpawnPoint("medium", camp.offset(-12, 0, 0), MonsterType.CHERRY_JADE_BEAST, false);
                MonsterManager.setSpawnPoint("random", camp.offset(26, 0, 0), null, true);
                Vec3 near = Vec3.atBottomCenterOf(camp).add(0, 0, 5), far = near.add(0, 0, 65);
                var blue = viewer(level, new GameProfile(UUID.randomUUID(), "CrabBlue"), near, Faction.GUARDIAN);
                var red = viewer(level, new GameProfile(UUID.randomUUID(), "CrabRed"), far, Faction.DESTRUCTION);
                var ally = viewer(level, new GameProfile(UUID.randomUUID(), "MapAlly"),
                        near.add(12, 0, 0), Faction.GUARDIAN);
                viewers.add(blue);
                viewers.add(red);
                viewers.add(ally);
                long start = 20L * (savedTime / 20 + 1);
                var match = GameManager.snapshot().getAsJsonObject();
                match.addProperty("phase", "PLAYING");
                match.addProperty("tempo", "CHERRY_V1");
                match.addProperty("matchStartTime", start);
                var factions = match.getAsJsonObject("factions");
                factions.addProperty(blue.player.getUUID().toString(), "guardian");
                factions.addProperty(red.player.getUUID().toString(), "destruction");
                factions.addProperty(ally.player.getUUID().toString(), "guardian");
                GameManager.restore(match, server);
                clock.setGameTime(start);
                update(level);
                checkHeadings(h, level, blue, ally, red, near, far, backdrop);
                h.assertTrue(blue.crabs().size() == 1 && blue.crab().campId().equals("crab")
                        && blue.crab().status() == Status.WAITING && blue.crab().equals(red.crab()),
                        "Only the fixed crab has a public first spawn");
                long first = blue.crab().spawnAt();
                h.assertTrue(first == start + 4800, "Cherry profile schedules first crab four minutes from combat");
                checkNormalCamps(h, clock, start, camp, blue.player());
                clock.setGameTime(first - 1);
                update(level);
                h.assertTrue(blue.crab().secondsLeft(first - 1) == 1
                        && level.getEntitiesOfClass(CherryRiftMonsterEntity.class, new AABB(camp).inflate(4)).isEmpty(),
                        "Last tick is rounded up and the camp is still empty");
                clock.setGameTime(first);
                update(level);
                h.assertTrue(blue.crab().status() == Status.ALIVE && red.crab().status() == Status.UNKNOWN,
                        "Actual spawn is alive in sight and unknown out of sight");
                var hidden = red.crab();
                var crab = level.getEntitiesOfClass(CherryRiftMonsterEntity.class, new AABB(camp).inflate(4)).getFirst();
                DamageCalc.dealDamage(blue.player, crab, 100_000, DamageCalc.Kind.TRUE);
                MapSystem.tick(level);
                var pending = MonsterManager.snapshot().getAsJsonArray("respawns").get(0).getAsJsonObject();
                long deadline = pending.get("at").getAsLong();
                h.assertTrue(deadline == first + 4800, "Crab respawn is four minutes after actual death");
                h.assertTrue(!crab.isAlive() && blue.crab().status() == Status.WAITING && blue.crab().spawnAt() == deadline
                        && red.crab().equals(hidden) && hidden.spawnAt() == 0,
                        "Killer receives scheduler time; hidden team's whole marker stays identical");
                var stand = level.getEntitiesOfClass(ArmorStand.class, new AABB(camp).inflate(4)).getFirst();
                h.assertTrue(stand.broadcastToPlayer(blue.player) && !stand.broadcastToPlayer(red.player),
                        "Vanilla tracking also withholds the exact world countdown");
                var saved = MonsterManager.snapshot();
                MonsterManager.restore(level, saved);
                var profile = blue.player.getGameProfile();
                disconnect(level, blue.player);
                viewers.remove(blue);
                blue = viewer(level, profile, far, Faction.GUARDIAN);
                viewers.add(blue);
                MapSystem.tick(level);
                h.assertTrue(blue.crab().spawnAt() == deadline && red.crab().equals(hidden),
                        "Reconnected teammate retains knowledge after checkpoint load");
                var legacy = saved.deepCopy();
                legacy.getAsJsonArray("respawns").get(0).getAsJsonObject().remove("seenBy");
                MonsterManager.restore(level, legacy);
                MapSystem.tick(level);
                h.assertTrue(blue.crab().equals(hidden) && red.crab().equals(hidden),
                        "Legacy checkpoint grants no unobserved respawn");
                red.player.setPos(near);
                clock.setGameTime(first + 20);
                update(level);
                h.assertTrue(red.crab().spawnAt() == deadline && blue.crab().equals(hidden),
                        "Scouting the camp's timer reveals it to the scouting team");
                clock.setGameTime(deadline);
                update(level);
                h.assertTrue(red.crab().status() == Status.ALIVE && blue.crab().equals(hidden)
                        && hidden.secondsLeft(deadline + 99) == 0,
                        "Respawn is confirmed by the live entity and time never becomes negative");
                long nextStart = deadline + 100;
                match.addProperty("matchStartTime", nextStart);
                GameManager.restore(match, server);
                clock.setGameTime(nextStart);
                update(level);
                h.assertTrue(blue.crab().status() == Status.WAITING && blue.crab().equals(red.crab())
                        && blue.crab().spawnAt() == nextStart + first - start, "New match starts a fresh public timer");
                match.remove("tempo");
                match.addProperty("matchStartTime", nextStart + 1);
                GameManager.restore(match, server);
                clock.setGameTime(nextStart + 1 + 5400);
                update(level);
                h.assertTrue(blue.crab().status() == Status.WAITING && blue.crab().spawnAt() == nextStart + 1 + 7200,
                        "Legacy 4:30 checkpoint keeps its six-minute unopened camp");
                MonsterManager.removeSpawnPoint("crab");
                MapSystem.tick(level);
                h.assertTrue(blue.crabs().isEmpty() && red.crabs().isEmpty(), "Maps without a fixed crab send no crab state");
            } finally {
                for (Viewer viewer : viewers) disconnect(level, viewer.player);
                clock.setGameTime(savedTime);
                restore(campFile, campBackup);
                restore(mapFile, mapBackup);
                MapSystem.initialize(server);
                MonsterManager.reloadArena(server);
                GameManager.restore(savedManager, server);
                MonsterManager.restore(level, savedMonsters);
                ModState.setEnabled(savedEnabled);
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        System.out.println("[MYRIAD-RIFT-CRAB-MINIMAP] PASS: fixed camp, real schedule and kill, fog-safe packets and world label, scouting, reconnect, old/new checkpoints and match reset");
        h.succeed();
    }

    private static void checkHeadings(GameTestHelper h, ServerLevel level, Viewer blue, Viewer ally, Viewer red,
            Vec3 near, Vec3 far, Identifier backdrop) throws java.io.IOException {
        h.assertTrue(blue.mark(blue) != null && blue.mark(blue).heading() == MinimapMarker.NO_HEADING,
                "Self heading stays client-local");
        ally.player.setYRot(-90);
        blue.player.setYRot(180);
        red.player.setPos(near.add(3, 0, 0));
        red.player.setYRot(45);
        MapSystem.tick(level);
        h.assertTrue(blue.mark(ally).heading() == 192 && ally.mark(blue).heading() == 128,
                "Authorized teammate headings follow yaw, not movement");
        h.assertTrue(blue.mark(red) == null && red.mark(blue) == null && red.mark(ally) == null,
                "Neither team receives enemy hero position or heading even at close range");
        int count = blue.snapshots().size();
        blue.player.setYRot(90);
        MapSystem.tick(level);
        h.assertTrue(blue.snapshots().size() == count && ally.mark(blue).heading() == 64,
                "A local turn updates the teammate only");
        MapSystem.tick(level);
        h.assertTrue(blue.snapshots().size() == count && blue.backdrops().equals(List.of(new MinimapBackdropPayload(backdrop))),
                "Unchanged payload and map art are deduplicated");
        var payload = blue.snapshots().getLast();
        ally.player.setPos(far);
        MapSystem.tick(level);
        h.assertTrue(blue.mark(ally) == null, "An out-of-bounds hero is removed, not clamped to the edge");
        ally.player.setPos(near.add(72, 0, 0));
        red.player.setPos(far);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MinimapSnapshotPayload.STREAM_CODEC.encode(buffer, payload);
            MinimapBackdropPayload.STREAM_CODEC.encode(buffer, new MinimapBackdropPayload(backdrop));
            MinimapBackdropPayload.STREAM_CODEC.encode(buffer, new MinimapBackdropPayload(null));
            h.assertTrue(MinimapSnapshotPayload.STREAM_CODEC.decode(buffer).equals(payload)
                    && MinimapBackdropPayload.STREAM_CODEC.decode(buffer).texture().equals(backdrop)
                    && MinimapBackdropPayload.STREAM_CODEC.decode(buffer).texture() == null
                    && !buffer.isReadable(), "Production codecs round-trip both map art states and the snapshot");
        } finally {
            buffer.release();
        }
        var projected = MinimapProjection.of(new MinimapSnapshotPayload(true,
                0, 0, 0, 80, -40, 80, -40, 0, List.of(), List.of(), List.of()));
        assertHeading(h, projected, 0, 1, 0);
        assertHeading(h, projected, 90, 0, 1);
        assertHeading(h, projected, 180, -1, 0);
        assertHeading(h, projected, -90, 0, -1);
        double diagonalLength = Math.hypot(1, 4);
        assertHeading(h, projected, 45, 1 / diagonalLength, 4 / diagonalLength);
        h.assertTrue(MinimapMarker.encodeHeading(179.9F) == MinimapMarker.encodeHeading(-179.9F),
                "Adjacent yaw across the wrap boundary quantizes to the same direction");
        BlockPos first = MapSystem.corner(1);
        var root = com.google.gson.JsonParser.parseString(Files.readString(
                MatchArena.configPath(level.getServer(), "myriad_minimap.json"))).getAsJsonObject();
        var layout = MapSystem.decodeLayout(root, false);
        h.assertTrue(layout.edit(1, first.above()).backdrop().equals(backdrop),
                "An elevation-only edit keeps the calibrated image");
        MapSystem.activate(layout.edit(1, first.offset(1, 0, 0)));
        MapSystem.tick(level);
        h.assertTrue(blue.backdrops().getLast().texture() == null, "Corner changes clear art before reprojecting the map");
        root.remove("backdrop");
        MapSystem.activate(MapSystem.decodeLayout(root, false));
        System.out.println("[MYRIAD-MINIMAP-HEADING] PASS: projection, codecs, snapshot audience, heading deltas, and backdrop reset");
    }

    private static void assertHeading(GameTestHelper h, MinimapProjection projection, float yaw, double x, double z) {
        var vector = projection.heading(0, 0, yaw, 101, 201);
        h.assertTrue(Math.abs(vector[0] - x) < .0001 && Math.abs(vector[1] - z) < .0001,
                "Unclamped projected screen direction for yaw " + yaw);
    }

    private static void checkNormalCamps(GameTestHelper h, ServerLevelData clock, long start, BlockPos camp,
            ServerPlayer killer) {
        var level = h.getLevel();
        var area = new AABB(camp).inflate(30);
        clock.setGameTime(start + 819);
        update(level);
        var camps = level.getEntitiesOfClass(CherryRiftMonsterEntity.class, area, Entity::isAlive);
        h.assertTrue(camps.size() == 2, "Only small and medium camps are present at 0:40.95");
        for (var mob : camps) DamageCalc.dealDamage(killer, mob, 100000, DamageCalc.Kind.TRUE);
        var pending = MonsterManager.snapshot().getAsJsonArray("respawns");
        var deadlines = new java.util.HashSet<Long>();
        pending.forEach(row -> deadlines.add(row.getAsJsonObject().get("at").getAsLong() - start));
        h.assertTrue(deadlines.equals(java.util.Set.of(2319L, 2819L)),
                "Both timers start at the actual off-second death tick");
        for (long[] step : new long[][]{{2318,0},{2319,0},{2320,1},{2818,1},{2819,1},{2820,2},{2840,2}}) {
            clock.setGameTime(start + step[0]);
            update(level);
            var living = level.getEntitiesOfClass(CherryRiftMonsterEntity.class, area, Entity::isAlive);
            h.assertTrue(living.size() == step[1], "Small/medium return on first whole-second check at " + step[0]);
            if (step[1] == 1) h.assertTrue(living.getFirst().variant() == MonsterType.CHERRY_FROST_HARE,
                    "Small camp returns before medium camp");
        }
    }

    private static void update(ServerLevel level) {
        MonsterManager.tick(level);
        MapSystem.tick(level);
    }

    private static Viewer viewer(ServerLevel level, GameProfile profile, Vec3 position, Faction team) {
        var server = level.getServer();
        var player = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
        var snapshots = new ArrayList<MinimapSnapshotPayload>();
        var backdrops = new ArrayList<MinimapBackdropPayload>();
        player.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), player,
                CommonListenerCookie.createInitial(profile, false)) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket p && p.payload() instanceof MinimapSnapshotPayload map) {
                    snapshots.add(map);
                }
                if (packet instanceof ClientboundCustomPayloadPacket p && p.payload() instanceof MinimapBackdropPayload art) {
                    backdrops.add(art);
                }
            }
        };
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        player.setPos(position);
        PlayerDataProvider.get(player).setFaction(team);
        PlayerDataProvider.get(player).setCharacterId("shuo");
        // A sight source must be the live connection for this UUID, including after reconnect.
        server.getPlayerList().getPlayers().add(player);
        server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
        level.addNewPlayer(player);
        return new Viewer(player, snapshots, backdrops);
    }

    private static void disconnect(ServerLevel level, ServerPlayer player) {
        var online = level.getServer().getPlayerList();
        online.getPlayers().remove(player);
        online.getPlayersByUUID().remove(player.getUUID(), player);
        level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
    }

    private static byte[] read(Path path) throws java.io.IOException {
        return Files.exists(path) ? Files.readAllBytes(path) : null;
    }

    private static void restore(Path path, byte[] data) throws java.io.IOException {
        if (data == null) Files.deleteIfExists(path);
        else Files.write(path, data);
    }
}
