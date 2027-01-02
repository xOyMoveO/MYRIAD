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
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.TerrainPatch.Result.CLEAN;

/** Live-match controller for room-enabled Realmfall (Sky City).
 * Owns journaled terrain prepare/activate/restore on real singleplayer and multiplayer servers,
 * and persists a minimal recovery manifest so an abrupt JVM crash cleans up on next startup.
 */
public final class SkyLiveSession {
    public static final long ARRIVE_TICKS = SkyAccess.FIRST_TICK;
    private static final long PREPARE_LEAD_TICKS = 600L;
    public static final long BUILD_LEAD_TICKS = 120L;
    private static final int MIN_CELLS_PER_TICK = 28;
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
    private boolean building;
    private SkyAccess batch;
    private SkyBattle battle;
    private boolean charged;
    private boolean ownsManifest;
    private long lastStep = Long.MIN_VALUE;
    private boolean installed;
    private boolean awakeningActive;
    private boolean closed;
    private boolean aborted;
    private int refused;
    private int buildTicks;
    private int cellsPerTick = MIN_CELLS_PER_TICK;
    private SkyCity city;
    private RealmTerrain garden;
    private SkyGarden.FerryHost gardenFerry;
    private SkyAwakening awakening;

    private SkyLiveSession(MinecraftServer server, ServerLevel level, UUID session, boolean cherry, Boolean fixedStrong) {
        this.server = server;
        this.level = level;
        this.root = server.getWorldPath(LevelResource.ROOT);
        this.session = session;
        this.cherry = cherry;
        long seed = session.getLeastSignificantBits();
        // When the host specifies standard or strong explicitly, lock that variant with zero RNG.
        // Random selection uses the normalized 70:24 standard:strong ratio from Q017.
        this.strong = fixedStrong != null ? fixedStrong : Math.floorMod(seed, 94) < 24;
        this.northFirst = (seed & 1L) == 0L;
    }

    public static SkyLiveSession open(GameManager gm, MinecraftServer server, ServerLevel level,
                                      UUID match, MatchTempo tempo) {
        return open(gm, server, level, match, tempo, "");
    }

    public static SkyLiveSession open(GameManager gm, MinecraftServer server, ServerLevel level,
                                      UUID match, MatchTempo tempo, String requestedWorld) {
        if (server == null || level == null || match == null) return null;
        if (tempo != MatchTempo.CLOUDFORGE_V1 && tempo != MatchTempo.CHERRY_V3) {
            gm.announceRealmfall(Component.translatable("realmfall.sky.live_unsupported"));
            return null;
        }
        var choice = RealmWorldChoice.fromWireOrRandom(requestedWorld);
        boolean cherry = tempo == MatchTempo.CHERRY_V3;
        var live = new SkyLiveSession(server, level, match, cherry, choice.fixedStrong());
        gm.announceRealmfall(Component.translatable(choice.lockMessageKey()));
        Myriad.LOGGER.info("[realmfall-live] armed Sky City match={} cherry={} strong={} choice={} dim={}",
                match, cherry, live.strong, choice.wireId().isEmpty() ? "random" : choice.wireId(), level.dimension().identifier());
        return live;
    }

    public boolean installed() { return installed; }
    public boolean building() { return building; }
    public boolean strong() { return strong; }
    public UUID session() { return session; }

    public void tick(GameManager gm, ServerLevel activeLevel, long elapsed) {
        if (closed || aborted || activeLevel != level || elapsed <= lastStep
                || gm.getPhase() != GameManager.Phase.PLAYING) return;
        lastStep = elapsed;
        if (elapsed >= ARRIVE_TICKS - PREPARE_LEAD_TICKS && !prepared) {
            prepare(gm);
        }
        long buildStart = ARRIVE_TICKS - BUILD_LEAD_TICKS;
        if (elapsed < buildStart) return;
        if (installed && !building) {
            if (batch == SkyAccess.TEMPLE) {
                if (!charged && elapsed >= SkyAccess.CHARGE_TICK) {
                    charged = true;
                    if (elapsed < SkyEncounter.AWAKEN)
                        gm.announceRealmfall(Component.translatable("realmfall.sky.live_charging"));
                }
                return;
            }
            var next = batch.outer() ? SkyAccess.TEMPLE : SkyAccess.OUTER;
            if (elapsed < (next == SkyAccess.OUTER ? SkyAccess.OUTER_TICK : SkyAccess.TEMPLE_TICK)) return;
            batch = next;
            terrain().stage(this::inBatch);
            building = true;
            buildTicks = 0;
        }
        if (building) {
            stepMaterializing(gm, elapsed);
            return;
        }
        if (elapsed % 20 == 0 && !beginMaterializing(gm) && !aborted && ++refused > 10) abort(gm);
    }

    private void abort(GameManager gm) {
        aborted = true;
        if (battle != null && GameManager.skyBattle() == battle) {
            gm.stopSkyTrial();
            gm.stopSkyCamps();
        }
        if (ownsManifest) restoreOwned(server);
        gm.announceRealmfall(Component.translatable("realmfall.sky.live_obstructed"));
        Myriad.LOGGER.warn("[realmfall-live] Sky City arrival aborted; continuing classic match");
    }

    private RealmTerrain terrain() { return cherry ? garden : city.terrain(); }

    private boolean inBatch(RealmTerrain.Cell cell) {
        return SkyAccess.batch(cell, cherry, northFirst) == batch;
    }

    private void prepare(GameManager gm) {
        prepared = true;
        if (cherry) {
            var cells = new SkyGarden().cells();
            for (var c : cells) level.getChunkAt(c.pos());
            garden = new RealmTerrain(root.resolve("sky-garden.json"), level, session,
                    SkyGarden.FRONTLINE, cells, SkyGarden::authorized);
            gardenFerry = SkyGarden.createFerry(root, level, session);
            cellsPerTick = Math.max(MIN_CELLS_PER_TICK, Math.ceilDiv(cells.size(), 96));
        } else {
            city = new SkyCity(root, level, session);
            for (var c : city.cells()) level.getChunkAt(c.pos());
            cellsPerTick = Math.max(MIN_CELLS_PER_TICK, Math.ceilDiv(city.cells().size(), 96));
        }
        if (strong) {
            awakening = new SkyAwakening(level, root, session, cherry, northFirst);
            awakening.loadChunks();
        }
        gm.announceRealmfall(Component.translatable(strong ? "realmfall.sky.live_omen_strong" : "realmfall.sky.live_omen"));
    }

    /** Begin bottom-to-top progressive Sky City manifestation over ~5-6 seconds so the map never stutters. */
    private boolean beginMaterializing(GameManager gm) {
        // A previous failed restore must remain recoverable even if another room starts.
        if (!Files.notExists(root.resolve(MANIFEST))) return false;
        try {
            var manifest = new LiveManifest(1, session, level.dimension().identifier().toString(),
                    cherry, strong, northFirst);
            RealmFile.write(root.resolve(MANIFEST), manifest);
            ownsManifest = true;
            batch = cherry ? SkyAccess.GARDENS : northFirst ? SkyAccess.NORTH : SkyAccess.SOUTH;
            boolean started = cherry ? garden.beginProgressive(this::inBatch) : city.beginProgressive(this::inBatch);
            if (!started) {
                Files.deleteIfExists(root.resolve(MANIFEST));
                ownsManifest = false;
                return false;
            }
            building = true;
            buildTicks = 0;
            gm.announceRealmfall(Component.translatable("realmfall.sky.live_rising"));
            var center = SkyEncounter.layout(cherry).center();
            level.playSound(null, center.x, center.y, center.z, SoundEvents.BEACON_ACTIVATE, SoundSource.AMBIENT, 1.4f, 0.85f);
            Myriad.LOGGER.info("[realmfall-live] started bottom-to-top materialization match={} cherry={} strong={}",
                    session, cherry, strong);
            return true;
        } catch (IOException | RuntimeException e) {
            Myriad.LOGGER.error("[realmfall-live] failed to start Sky City materialization", e);
            abort(gm);
            return false;
        }
    }

    private void stepMaterializing(GameManager gm, long elapsed) {
        try {
            // Reserve and preview during the lead-in. No climbable stairs before first contact.
            if (elapsed < ARRIVE_TICKS) {
                if (elapsed%10==0) for (var pad : SkyEncounter.layout(cherry).stations()) {
                    if (cherry || batch.bank(pad.z<0))
                        level.sendParticles(ParticleTypes.END_ROD,pad.x,pad.y,pad.z,12,1.6,.35,1.6,.025);
                }
                return;
            }
            buildTicks++;
            var step = terrain().stepProgressive(cellsPerTick);
            if (step == RealmTerrain.Step.WORKING) {
                emitRisingFx();
                return;
            }
            if (step == RealmTerrain.Step.FAILED) {
                abort(gm);
                return;
            }
            if (batch == SkyAccess.OUTER && !(cherry ? gardenFerry.begin() : city.activate())) {
                abort(gm);
                return;
            }
            finishActivation(gm, elapsed);
            building = false;
            installed = true;
        } catch (IOException | RuntimeException e) {
            Myriad.LOGGER.error("[realmfall-live] failed during Sky City materialization", e);
            abort(gm);
        }
    }

    private void emitRisingFx() {
        BlockPos pos = terrain().lastPlacedPos();
        float progress = terrain().progress();
        if (pos != null && buildTicks % 4 == 0) {
            level.sendParticles(ParticleTypes.END_ROD, pos.getX() + .5, pos.getY() + .6, pos.getZ() + .5,
                    6, 2.6, .35, 2.6, .03);
            level.sendParticles(ParticleTypes.CLOUD, pos.getX() + .5, pos.getY() + .4, pos.getZ() + .5,
                    4, 2.2, .25, 2.2, .02);
        }
        if (buildTicks % 20 == 0) {
            var center = SkyEncounter.layout(cherry).center();
            float pitch = 0.85f + 0.60f * progress;
            level.playSound(null, center.x, center.y, center.z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 1.2f, pitch);
        }
    }

    private void finishActivation(GameManager gm, long elapsed) throws IOException {
        if (!installed) {
            var camps = new SkyCamps(MonsterManager.spawnPointInfos(),
                    cherry ? MatchTempo.CHERRY_V3 : MatchTempo.CLOUDFORGE_V1, northFirst, 0);
            battle = new SkyBattle(gm.liveSeats(), elapsed, cherry, false);
            gm.attachLiveSky(camps, battle);
        }
        if (batch == SkyAccess.TEMPLE && awakening != null) {
            awakeningActive = awakening.install(elapsed);
            if (awakeningActive) battle.awaken(awakening);
            else Myriad.LOGGER.warn("[realmfall-live] SkyAwakening terrace obstructed; continuing standard Sky City");
        }
        // The ordinary timetable adds the temple interchange only once the landing exists.
        // In the awakened variant the current island layout controls the stops instead.
        if (batch==SkyAccess.TEMPLE && !awakeningActive) {
            if (cherry) gardenFerry.ferry().setMidStopEnabled(true);
            else city.ferries().forEach(ship->ship.setMidStopEnabled(true));
        }
        battle.access(batch);
        com.myriad.game.ai.engine.AiArenaNavGrid.skyTerrainChanged(level);
        var center = SkyEncounter.layout(cherry).center();
        level.playSound(null, center.x, center.y, center.z, SoundEvents.BEACON_ACTIVATE, SoundSource.AMBIENT, 1.6f, 1.25f);
        String message = switch (batch) {
            case NORTH -> "live_north";
            case SOUTH -> "live_south";
            case GARDENS -> "live_gardens";
            case OUTER -> "live_outer";
            case TEMPLE -> awakeningActive ? "live_arrived_strong" : "live_arrived";
        };
        gm.announceRealmfall(Component.translatable("realmfall.sky." + message));
        Myriad.LOGGER.info("[realmfall-live] activated {} match={} cherry={} strong={} at={} buildTicks={}",
                batch, session, cherry, awakeningActive, elapsed, buildTicks);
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
        if (ownsManifest) restoreOwned(activeServer);
    }

    /** Share the same save barrier and quarantine rules for partial builds and completed matches. */
    private void restoreOwned(MinecraftServer activeServer) {
        evacuateElevatedPlayers();
        boolean allClean = true;
        try {
            if (awakeningActive && awakening != null) {
                allClean &= awakening.restore();
                awakeningActive = false;
            }
            if (city != null) allClean &= city.cleanup();
            boolean hasFerry = gardenFerry != null && Files.isRegularFile(root.resolve("garden-ferry.json"));
            if (hasFerry) allClean &= gardenFerry.cleanup();
            if (garden != null) {
                allClean &= SkyFortress.recover(root, level, session, true, false);
                allClean &= garden.restore() == CLEAN;
                com.myriad.game.ai.engine.AiArenaNavGrid.skyTerrainChanged(level);
            }
            if (allClean) {
                boolean saved = activeServer.saveEverything(true, true, true);
                if (saved) {
                    if (awakening != null && Files.isRegularFile(root.resolve("sky-awakening.json"))) awakening.releaseAfterSave();
                    if (city != null) city.releaseAfterSave();
                    if (hasFerry) gardenFerry.releaseAfterSave();
                    if (garden != null) {
                        SkyFortress.recover(root, level, session, true, true);
                        garden.releaseAfterSave();
                    }
                    Files.deleteIfExists(root.resolve(MANIFEST));
                    ownsManifest = false;
                    Myriad.LOGGER.info("[realmfall-live] cleanly restored and released Sky City match={}", session);
                } else {
                    Myriad.LOGGER.error("[realmfall-live] world save returned false; keeping journals for recovery");
                }
            } else {
                Myriad.LOGGER.error("[realmfall-live] Sky City restoration incomplete; keeping journals for recovery");
            }
        } catch (IOException | RuntimeException e) {
            Myriad.LOGGER.error("[realmfall-live] Sky City cleanup failed; keeping journals for recovery", e);
        } finally {
            building = false;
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
                extra.loadChunks();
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
