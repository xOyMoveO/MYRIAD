package com.myriad.game.match;

import com.google.gson.JsonParser;
import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.realm.*;
import com.myriad.game.realm.worlds.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.TerrainPatch.Result.*;

/** Optional harness for an actual imported six-AI match. The production mod has no selector.
 * No scripted positioning, damage, mastery, score, victory, world time or combat inputs here. */
public final class RealmMatchTrial {
    private final ArenaFixtureChecks.Suite suite;
    private final String key;
    private final boolean cherry, strong;
    private final long seed;
    private final ServerLevel level;
    private final UUID session = UUID.randomUUID();
    private final Set<UUID> elevated = new HashSet<>(), entered = new HashSet<>(), returned = new HashSet<>();
    private final net.minecraft.world.phys.Vec3[] lastFeet = new net.minecraft.world.phys.Vec3[6];
    private final long[] since = new long[6];
    private TrialGround ground;
    private SkyCity city;
    private SkyAwakening awakening;
    private RealmScene scene;
    private RealmTrial trial;
    private RealmTerrain garden;
    private SkyGarden.FerryHost gardenFerry;
    private SkyEncounter.Phase observed;
    private boolean installed;
    private int refused;
    private boolean declared;
    private Throwable failure;

    /** Starting points shared by the imported hero matrix and client checks only.
     * Natural matches never reposition a participant or offset the simulation clock. */
    public static Vec3 probeStart(String key,RealmScene.Site site,boolean guardian) {
        var c=site.center();
        return switch (key) {
            case "convergence" -> c.add(guardian?-4:4,0,0);
            case "whalesea" -> c.add(0,0,site.cherry()?3:-3);
            case "gatestation" -> c.add(-3,0,-7);
            case "machinecity" -> c.add(-4.76,0,0);
            case "ghostmarket" -> c.add(-7,0,-4);
            case "timeruins" -> c.add(0,0,-5);
            case "mothertree" -> c.add(-5,0,-3);
            case "starfall" -> c.add(-8,0,-4);
            case "inversion" -> c;
            case "colossus" -> c.add(-8,0,site.cherry()?-5:5);
            default -> throw new IllegalArgumentException(key);
        };
    }

    public static int probeTick(String key) {
        return switch (key) {
            case "convergence" -> 4200;
            case "gatestation" -> 7050;
            case "colossus" -> 3000;
            default -> 0;
        };
    }

    public static RealmScene scene(String key) {
        return switch (key) {
            case "whalesea" -> new WhaleSea();
            case "gatestation" -> new GateStation();
            case "machinecity" -> new MachineCity();
            case "ghostmarket" -> new GhostMarket();
            case "timeruins" -> new TimeRuins();
            case "mothertree" -> new MotherTree();
            case "starfall" -> new Starfall();
            case "inversion" -> new Inversion();
            case "colossus" -> new Colossus();
            case "convergence" -> new Convergence("1".equals(System.getenv("MYRIAD_REALMFALL_REDUCED")));
            default -> throw new IllegalArgumentException("Unknown isolated scene: " + key);
        };
    }

    static RealmMatchTrial requested(ArenaFixtureChecks.Suite suite, MatchTempo tempo, long seed) throws IOException {
        var name = System.getenv("MYRIAD_REALMFALL_MATCH");
        if (name == null || name.isBlank()) return null;
        suite.check(System.getProperty("myriad.aiMapRun") != null && Boolean.getBoolean("myriad.combatTests")
                && "myriad:ai_full_match".equals(System.getProperty("fabric-api.gametest.filter"))
                && System.getProperty("myriad.aiMirror") == null && System.getProperty("myriad.aiBudgetProfile") == null
                && Integer.getInteger("myriad.aiMixedSeats", 0) == 0, "isolated, non-mirror AI match required");
        boolean cherry = tempo == MatchTempo.CHERRY_V3;
        var map = JsonParser.parseString(Files.readString(Path.of("arena-map.json"))).getAsJsonObject();
        suite.check((cherry || tempo == MatchTempo.CLOUDFORGE_V1)
                && (cherry ? SkyGarden.FRONTLINE : SkyApproach.CF1).equals(map.get("mapSha256").getAsString()),
                "approved Realmfall terrain");
        return new RealmMatchTrial(suite, name, cherry, seed);
    }

    private RealmMatchTrial(ArenaFixtureChecks.Suite suite, String name, boolean cherry, long seed) {
        this.suite = suite;
        this.level = suite.server.overworld();
        this.key = name;
        this.cherry = cherry;
        this.seed = seed;
        this.strong = "1".equals(System.getenv("MYRIAD_REALMFALL_STRONG"));
        if (!key.equals("sky")) scene=scene(key);
        if (strong && Set.of("inversion", "colossus", "convergence").contains(key))
            throw new IllegalArgumentException("No separate strong layout for " + name);
    }

    private void prepare() {
        if (scene!=null) {
            var site = TrialGround.site(level, session, cherry, strong, seed);
            ground = new TrialGround(suite.world, site, scene);
            for (var c : ground.cells()) level.getChunkAt(c.pos());
        } else {
            if (cherry) {
                var cells = new SkyGarden().cells();
                for (var c : cells) level.getChunkAt(c.pos());
                garden = new RealmTerrain(suite.world.resolve("sky-garden.json"), level, session,
                        SkyGarden.FRONTLINE, cells, SkyGarden::authorized);
                gardenFerry = SkyGarden.createFerry(suite.world, level, session);
            } else {
                city = new SkyCity(suite.world, level, session);
                for (var c : city.cells()) level.getChunkAt(c.pos());
            }
            if (strong) awakening = new SkyAwakening(level,suite.world,session,cherry,(seed&1)==0);
        }
    }

    private boolean activate(GameManager gm, long elapsed) throws IOException {
        if (scene==null) {
            if (cherry ? garden.install()!=APPLIED : !city.install()) return false;
            installed = true;
            if (cherry && gardenFerry!=null && !gardenFerry.begin()) throw new IOException("Obstructed garden ferry");
            if (awakening!=null && !awakening.install(elapsed)) throw new IOException("Obstructed extra terrace");
            gm.startSkyCamps((seed & 1) == 0);
            var battle=gm.startSkyTrial(false);
            if (awakening!=null) battle.awaken(awakening);
        } else {
            if (!ground.install()) return false;
            installed = true;
            var site = TrialGround.site(level, session, cherry, strong, seed);
            trial=new RealmTrial(key, scene, site, key.equals("convergence") ? 0 : elapsed, gm.trialSeats());
            gm.attachRealmTrial(trial);
        }
        Myriad.LOGGER.info("[realm-match] scene={} strong={} cherry={} activation={} seed={}",key,strong,cherry,elapsed,seed);
        return true;
    }

    boolean observe(GameManager gm, long elapsed) {
        if (failure != null) return false;
        try {
            long arrive = key.equals("convergence") ? 0 : 4200;
            if (gm.getPhase() != GameManager.Phase.PLAYING) return true;
            if (elapsed >= arrive-600 && city==null && garden==null && ground==null) prepare();
            if (elapsed < arrive) return true;
            if (!installed && elapsed % 20 == 0 && !activate(gm,elapsed)) {
                if (++refused > 10) throw new IllegalStateException("Arrival stayed obstructed");
            }
            if (!installed) return true;
            var center = cherry ? SkyGarden.ALTAR : SkyEncounter.CENTER;
            for (var ai : AiMatchRuntime.aiPlayers()) {
                if (!ai.isAlive() || ai.isSpectator()) continue;
                var id = ai.getUUID();
                if (elapsed % 20 == 0) {
                    int i = ai.seatIndex();
                    if (lastFeet[i] == null || ai.position().distanceToSqr(lastFeet[i]) > .16) {
                        lastFeet[i] = ai.position();
                        since[i] = elapsed;
                    } else if (elapsed - since[i] == 400 || (elapsed - since[i]) % 2400 == 0) {
                        Myriad.LOGGER.info("[realm-match] stationary seat={} tick={} since={} feet={} supported={} prompt={}",
                                i, elapsed, since[i], ai.position(), ai.onGround(), trial == null ? null : trial.hint(id));
                    }
                }
                if (ai.getY() >= 94 && ai.onGround()) elevated.add(id);
                if (ai.position().distanceToSqr(center) <= 42.25 && entered.add(id))
                    Myriad.LOGGER.info("[realm-match] arrival seat={} tick={} team={}",ai.seatIndex(),elapsed,gm.factionOf(ai));
                if (entered.contains(id) && ai.getY() < 86 && ai.onGround()) returned.add(id);
            }
            if (!declared && scene instanceof Convergence fusion && fusion.winner()!=null) {
                declared = true;
                Myriad.LOGGER.info("[realm-match] fusion winner={} tick={} stage={}",
                        fusion.winner() ? "guardian" : "destruction",elapsed,fusion.stage());
            }
            var battle = GameManager.skyBattle();
            if (battle != null) {
                var s = battle.snapshot();
                if (observed != s.phase() || elapsed%1200 == 0) {
                    observed = s.phase();
                    Myriad.LOGGER.info("[realm-match] tick={} phase={} rings={} health={} team={}",
                            elapsed,observed,s.rings(),s.health(),s.team());
                }
            }
            return true;
        } catch (Exception | AssertionError e) {
            failure = e;
            Myriad.LOGGER.error("[realm-match] experiment failed", e);
            return false;
        }
    }

    void verify() throws IOException {
        if (failure != null) throw new AssertionError("Realm trial failed: " + failure, failure);
        if (!installed) {
            Myriad.LOGGER.info("[realm-match] natural end before arrival; no scene evidence");
            return;
        }
        suite.check(GameManager.realmTrial() == null && GameManager.skyBattle() == null, "stopped scene");
        if (awakening != null) suite.check(awakening.restore(), "extra terrace recovery");
        if (city != null) suite.check(city.cleanup(), "city recovery");
        if (gardenFerry != null) suite.check(gardenFerry.cleanup(), "garden ferry recovery");
        if (garden != null) suite.check(SkyFortress.recover(suite.world,level,session,true,false)
                && garden.restore() == CLEAN, "garden recovery");
        if (ground != null) suite.check(ground.restore() && ground.cells().stream()
                .allMatch(c -> level.getBlockState(c.pos()).is(Blocks.AIR)), "trial recovery");
        suite.check(suite.server.saveEverything(true,true,true), "persist restored arena");
        if (awakening != null) awakening.releaseAfterSave();
        if (city != null) city.releaseAfterSave();
        if (gardenFerry != null) gardenFerry.releaseAfterSave();
        if (garden != null) {
            SkyFortress.recover(suite.world,level,session,true,true);
            garden.releaseAfterSave();
        }
        if (ground != null) ground.releaseAfterSave();
        if (trial != null) Myriad.LOGGER.info("[realm-match] sceneIntents={} ticks={}",trial.intents(),trial.tick());
        Myriad.LOGGER.info("[realm-match] restored scene={} elevated={} court={} backOnGround={} lastPhase={}",
                key,elevated.size(),entered.size(),returned.size(),observed);
    }
}
