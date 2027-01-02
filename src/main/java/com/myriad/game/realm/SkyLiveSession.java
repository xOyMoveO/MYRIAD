package com.myriad.game.realm;

import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.lane.LaneSystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.TerrainPatch.Result.APPLIED;
import static com.myriad.game.realm.TerrainPatch.Result.CLEAN;

/** Live-match controller for room-enabled Realmfall (Sky City).
 * Owns journaled terrain prepare/activate/restore on real singleplayer and multiplayer servers,
 * and persists a minimal recovery manifest so an abrupt JVM crash cleans up on next startup.
 */
public final class SkyLiveSession {
    public static final long ARRIVE_TICKS = RealmClock.Stage.ARRIVAL.tick;
    private static final long PREPARE_LEAD_TICKS = 600L;
    private static final String MANIFEST = "realmfall-live.json";

    private record LiveManifest(int version, UUID match, String dimension, boolean cherry,
                                boolean strong, boolean northFirst) {}

    private final MinecraftServer server;
    private final ServerLevel level;
    private final Path root;
    private final UUID session;
    private final boolean cherry;
    private final boolean strong;
    private final boolean northFirst;
    private boolean prepared;
    private boolean installed;
    private boolean awakeningActive;
    private boolean closed;
    private boolean aborted;
    private int refused;
    private SkyCity city;
    private RealmTerrain garden;
    private SkyGarden.FerryHost gardenFerry;
    private SkyAwakening awakening;

    private SkyLiveSession(MinecraftServer server, ServerLevel level, UUID session, boolean cherry) {
        this.server = server;
        this.level = level;
        this.root = server.getWorldPath(LevelResource.ROOT);
        this.session = session;
        this.cherry = cherry;
        long seed = session.getLeastSignificantBits();
        this.strong = Math.floorMod(seed, 100) < 25;
        this.northFirst = (seed & 1L) == 0L;
    }

    public static SkyLiveSession open(GameManager gm, MinecraftServer server, ServerLevel level,
                                      UUID match, MatchTempo tempo) {
        if (server == null || level == null || match == null) return null;
        if (tempo != MatchTempo.CLOUDFORGE_V1 && tempo != MatchTempo.CHERRY_V3) {
            gm.announceRealmfall(Component.translatable("realmfall.sky.live_unsupported"));
            return null;
        }
        boolean cherry = tempo == MatchTempo.CHERRY_V3;
        var live = new SkyLiveSession(server, level, match, cherry);
        gm.announceRealmfall(Component.translatable("realmfall.sky.live_locked"));
        Myriad.LOGGER.info("[realmfall-live] armed Sky City match={} cherry={} strong={} dim={}",
                match, cherry, live.strong, level.dimension().identifier());
        return live;
    }

    public boolean installed() { return installed; }
    public boolean strong() { return strong; }
    public UUID session() { return session; }

    public void tick(GameManager gm, ServerLevel activeLevel, long elapsed) {
        if (closed || aborted || activeLevel != level || gm.getPhase() != GameManager.Phase.PLAYING) return;
        if (elapsed >= ARRIVE_TICKS - PREPARE_LEAD_TICKS && !prepared) {
            prepare(gm);
        }
        if (elapsed < ARRIVE_TICKS || installed) return;
        if (elapsed == ARRIVE_TICKS || elapsed % 20 == 0) {
            if (!activate(gm, elapsed) && ++refused > 10) {
                aborted = true;
                cleanupPartial();
                gm.announceRealmfall(Component.translatable("realmfall.sky.live_obstructed"));
                Myriad.LOGGER.warn("[realmfall-live] Sky City arrival obstructed after retries; continuing classic match");
            }
        }
    }

    private void prepare(GameManager gm) {
        prepared = true;
        if (cherry) {
            var cells = new SkyGarden().cells();
            for (var c : cells) level.getChunkAt(c.pos());
            garden = new RealmTerrain(root.resolve("sky-garden.json"), level, session,
                    SkyGarden.FRONTLINE, cells, SkyGarden::authorized);
            gardenFerry = SkyGarden.createFerry(root, level, session);
        } else {
            city = new SkyCity(root, level, session);
            for (var c : city.cells()) level.getChunkAt(c.pos());
        }
        if (strong) awakening = new SkyAwakening(level, root, session, cherry, northFirst);
        gm.announceRealmfall(Component.translatable("realmfall.sky.live_omen"));
    }

    private boolean activate(GameManager gm, long elapsed) {
        if (!prepared) prepare(gm);
        try {
            var manifest = new LiveManifest(1, session, level.dimension().identifier().toString(),
                    cherry, strong, northFirst);
            RealmFile.write(root.resolve(MANIFEST), manifest);
            boolean baseOk = cherry ? garden.install() == APPLIED : city.install();
            if (!baseOk) {
                Files.deleteIfExists(root.resolve(MANIFEST));
                return false;
            }
            installed = true;
            if (cherry && gardenFerry != null && !gardenFerry.begin()) {
                Myriad.LOGGER.warn("[realmfall-live] Cherry cross-span ferry obstructed; rolling back Sky City arrival");
                cleanupPartial();
                return false;
            }
            if (awakening != null) {
                awakeningActive = awakening.install(elapsed);
                if (!awakeningActive) {
                    Myriad.LOGGER.warn("[realmfall-live] SkyAwakening terrace obstructed; continuing standard Sky City");
                }
            }
            var camps = new SkyCamps(MonsterManager.spawnPointInfos(),
                    cherry ? MatchTempo.CHERRY_V3 : MatchTempo.CLOUDFORGE_V1, northFirst, 0);
            var battle = new SkyBattle(gm.liveSeats(), elapsed, cherry, false);
            if (awakeningActive) battle.awaken(awakening);
            gm.attachLiveSky(camps, battle);
            gm.announceRealmfall(Component.translatable("realmfall.sky.live_arrived"));
            Myriad.LOGGER.info("[realmfall-live] activated Sky City match={} cherry={} strong={} at={}",
                    session, cherry, awakeningActive, elapsed);
            return true;
        } catch (IOException | RuntimeException e) {
            Myriad.LOGGER.error("[realmfall-live] failed to activate Sky City", e);
            cleanupPartial();
            return false;
        }
    }

    private void cleanupPartial() {
        try {
            if (awakeningActive && awakening != null) {
                awakening.restore();
                awakeningActive = false;
            }
            if (gardenFerry != null) gardenFerry.cleanup();
            if (city != null) city.cleanup();
            if (garden != null) {
                SkyFortress.recover(root, level, session, true, false);
                garden.restore();
            }
            if (installed) {
                server.saveEverything(true, true, true);
                if (awakening != null && Files.isRegularFile(root.resolve("sky-awakening.json"))) awakening.releaseAfterSave();
                if (gardenFerry != null) gardenFerry.releaseAfterSave();
                if (city != null) city.releaseAfterSave();
                if (garden != null) {
                    SkyFortress.recover(root, level, session, true, true);
                    garden.releaseAfterSave();
                }
            }
            Files.deleteIfExists(root.resolve(MANIFEST));
        } catch (IOException ex) {
            Myriad.LOGGER.error("[realmfall-live] partial cleanup retained journals for startup recovery", ex);
        } finally {
            installed = false;
        }
    }

    /** Evacuate any remaining live participants from elevated sky terrain before restoring blocks. */
    private void evacuateElevatedPlayers() {
        var gm = GameManager.get();
        for (var p : level.players()) {
            if (!p.isAlive() || p.isSpectator() || p.getY() < 86.0) continue;
            var faction = gm != null ? gm.factionOf(p) : null;
            var safe = faction != null ? LaneSystem.fountainPoint(faction) : null;
            if (safe == null) safe = level.getRespawnData().pos();
            Vec3 dest = Vec3.atBottomCenterOf(safe);
            p.teleportTo(level, dest.x, dest.y, dest.z, java.util.Set.of(), p.getYRot(), p.getXRot(), true);
            p.setDeltaMovement(Vec3.ZERO);
            p.resetFallDistance();
        }
    }

    /** Safe idempotent teardown called after match lobby reset or on server stopping. */
    public void close(MinecraftServer activeServer) {
        if (closed) return;
        closed = true;
        if (!installed) {
            try { Files.deleteIfExists(root.resolve(MANIFEST)); } catch (IOException ignored) {}
            return;
        }
        evacuateElevatedPlayers();
        boolean allClean = true;
        try {
            if (awakeningActive && awakening != null) {
                allClean &= awakening.restore();
                awakeningActive = false;
            }
            if (city != null) allClean &= city.cleanup();
            if (gardenFerry != null) allClean &= gardenFerry.cleanup();
            if (garden != null) {
                allClean &= SkyFortress.recover(root, level, session, true, false);
                allClean &= garden.restore() == CLEAN;
            }
            if (allClean) {
                boolean saved = activeServer.saveEverything(true, true, true);
                if (saved) {
                    if (awakening != null && Files.isRegularFile(root.resolve("sky-awakening.json"))) awakening.releaseAfterSave();
                    if (city != null) city.releaseAfterSave();
                    if (gardenFerry != null) gardenFerry.releaseAfterSave();
                    if (garden != null) {
                        SkyFortress.recover(root, level, session, true, true);
                        garden.releaseAfterSave();
                    }
                    Files.deleteIfExists(root.resolve(MANIFEST));
                    Myriad.LOGGER.info("[realmfall-live] cleanly restored and released Sky City match={}", session);
                } else {
                    Myriad.LOGGER.error("[realmfall-live] world save returned false; keeping journals for recovery");
                }
            } else {
                Myriad.LOGGER.error("[realmfall-live] Sky City restoration incomplete; keeping journals for recovery");
            }
        } catch (IOException e) {
            Myriad.LOGGER.error("[realmfall-live] Sky City cleanup failed; keeping journals for recovery", e);
        } finally {
            installed = false;
        }
    }

    /** Crash-safe startup recovery: if an abrupt shutdown left Sky City blocks on disk, restore them now. */
    public static void recoverOrphaned(MinecraftServer server) {
        if (server == null) return;
        Path root = server.getWorldPath(LevelResource.ROOT);
        Path manifestPath = root.resolve(MANIFEST);
        if (!Files.isRegularFile(manifestPath)) return;
        try {
            var manifest = RealmFile.read(manifestPath, LiveManifest.class);
            if (manifest == null || manifest.match() == null || manifest.dimension() == null) return;
            Identifier dimId = Identifier.tryParse(manifest.dimension());
            if (dimId == null) return;
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimId));
            if (level == null) {
                Myriad.LOGGER.error("[realmfall-live] cannot recover orphaned Sky City: missing level {}", dimId);
                return;
            }
            boolean allClean = true;
            SkyAwakening extra = manifest.strong()
                    ? new SkyAwakening(level, root, manifest.match(), manifest.cherry(), manifest.northFirst()) : null;
            if (extra != null && Files.isRegularFile(root.resolve("sky-awakening.json"))) {
                allClean &= extra.restore();
            }
            if (manifest.cherry()) {
                var cells = new SkyGarden().cells();
                for (var c : cells) level.getChunkAt(c.pos());
                var ferry = SkyGarden.createFerry(root, level, manifest.match());
                if (Files.isRegularFile(root.resolve("garden-ferry.json"))) allClean &= ferry.cleanup();
                allClean &= SkyFortress.recover(root, level, manifest.match(), true, false);
                var garden = new RealmTerrain(root.resolve("sky-garden.json"), level, manifest.match(),
                        SkyGarden.FRONTLINE, cells, SkyGarden::authorized);
                if (Files.isRegularFile(root.resolve("sky-garden.json"))) allClean &= garden.restore() == CLEAN;
                if (allClean && server.saveEverything(true, true, true)) {
                    if (extra != null && Files.isRegularFile(root.resolve("sky-awakening.json"))) extra.releaseAfterSave();
                    if (Files.isRegularFile(root.resolve("garden-ferry.json"))) ferry.releaseAfterSave();
                    SkyFortress.recover(root, level, manifest.match(), true, true);
                    if (Files.isRegularFile(root.resolve("sky-garden.json"))) garden.releaseAfterSave();
                    Files.deleteIfExists(manifestPath);
                    Myriad.LOGGER.info("[realmfall-live] recovered orphaned Cherry Sky City match={}", manifest.match());
                }
            } else {
                var city = new SkyCity(root, level, manifest.match());
                for (var c : city.cells()) level.getChunkAt(c.pos());
                allClean &= city.cleanup();
                if (allClean && server.saveEverything(true, true, true)) {
                    if (extra != null && Files.isRegularFile(root.resolve("sky-awakening.json"))) extra.releaseAfterSave();
                    city.releaseAfterSave();
                    Files.deleteIfExists(manifestPath);
                    Myriad.LOGGER.info("[realmfall-live] recovered orphaned Cloudforge Sky City match={}", manifest.match());
                }
            }
        } catch (Exception e) {
            Myriad.LOGGER.error("[realmfall-live] failed to recover orphaned Sky City; preserving manifest", e);
        }
    }
}
