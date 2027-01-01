package com.myriad.game.match;

import com.myriad.character.FirstGroupGrowth;
import com.myriad.game.BaseRules;
import com.myriad.game.Faction;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.network.ProgressAction;
import com.myriad.game.GameManager;
import com.myriad.game.GlobalBalance;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.arena.MapFacilityEditor;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchBalance;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.ModState;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.lobby.MatchRooms;
import com.myriad.network.RoomProtocol.Op;
import com.myriad.game.training.TrainingGroundMap;
import com.myriad.game.lane.VisionSystem;
import com.myriad.game.battlefield.TrainingGroundCombatChecks;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.network.NetworkSetup;
import com.myriad.network.LobbyNetworking;
import com.myriad.player.PlayerDataProvider;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.phys.Vec3;

/** Synthetic maps only. Production commands/receivers run with in-process fixture players.
 * Dedicated restart checks are a separate process from GameTest, never claimed as real-client coverage.
 */
public final class ArenaFixtureChecks implements ModInitializer {
    private static final String[] CONFIGS = {"myriad_lane_layout.json", "myriad_monster_spawns.json",
            "myriad_brush_zones.json", "myriad_vein_spawns.json", "myriad_minimap.json"};
    private static final List<String> FILES = new ArrayList<>();
    static {
        for (String file : CONFIGS) { FILES.add(file); FILES.add("myriad_arenas/3v3/" + file); }
        FILES.add("myriad_lobby.json"); FILES.add("myriad_arena_selection.json");
    }
    private static MinecraftServer pendingDedicated;
    private static final java.util.Set<net.minecraft.world.level.ChunkPos> fixtureTickets=new java.util.HashSet<>();
    private static int mapWarmup;
    private static int trainingWarmupTicks;
    private static boolean trainingForcedChunk;
    private static int zeroRealmWarmupTicks;
    private static boolean zeroRealmForcedChunks;
    @Override public void onInitialize() {
        RealmDuoChecks.register();
        Registry.register(BuiltInRegistries.TEST_FUNCTION, Identifier.parse("myriad:arena_fixture"), ArenaFixtureChecks::run);
        Registry.register(BuiltInRegistries.TEST_FUNCTION, Identifier.parse("myriad:match_rooms"), MatchRoomChecks::run);
        Registry.register(BuiltInRegistries.TEST_FUNCTION, Identifier.parse("myriad:brush_sight"), BrushSightChecks::run);
        Registry.register(BuiltInRegistries.TEST_FUNCTION, Identifier.parse("myriad:match_spectators"), helper -> {
            var suite = new Suite(helper.getLevel().getServer());
            try {
                suite.install();
                suite.smallQueueGames();
                helper.succeed();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                suite.removePlayers();
            }
        });
        Registry.register(BuiltInRegistries.TEST_FUNCTION, Identifier.parse("myriad:early_remake"), EarlyRemakeChecks::run);
        Registry.register(BuiltInRegistries.TEST_FUNCTION, Identifier.parse("myriad:lane_rewards"), ArenaFixtureChecks::laneRewards);
        for(String mode:List.of("3v3","5v5")) Registry.register(BuiltInRegistries.TEST_FUNCTION,
                Identifier.parse("myriad:arena_tower_"+mode), helper -> towerProbe(helper,mode));
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (!System.getProperty("myriad.arenaFixtureStage", "").isEmpty()) pendingDedicated=server;
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if(pendingDedicated!=server)return;
            pendingDedicated=null;
            String stage=System.getProperty("myriad.arenaFixtureStage");
            if (!server.isDedicatedServer()) throw new IllegalStateException("Fixture restart runner requires dedicated server");
            var suite = new Suite(server);
            try {
                Path manifest=suite.world.toAbsolutePath().normalize().getParent().resolve("arena-fixture-manifest.json");
                if(!Files.isRegularFile(manifest) || !"synthetic-only".equals(JsonParser.parseString(
                        Files.readString(manifest)).getAsJsonObject().get("kind").getAsString()))
                    throw new IllegalStateException("Dedicated fixture stages require the generator's new synthetic instance");
                switch (stage) {
                    case "realm-write", "realm-recover", "realm-verify" -> RealmRecoveryChecks.restart(suite, stage);
                    case "training" -> {
                        var training = server.getLevel(TrainingGroundMap.KEY);
                        if (training == null) throw new IllegalStateException("Training dimension missing from dedicated server");
                        var spawnChunk = net.minecraft.world.level.ChunkPos.containing(TrainingGroundMap.SPAWN);
                        if (trainingWarmupTicks++ == 0)
                            trainingForcedChunk = training.setChunkForced(spawnChunk.x(), spawnChunk.z(), true);
                        if (!training.areEntitiesActuallyLoadedAndTicking(spawnChunk)) {
                            if (trainingWarmupTicks > 300) throw new IllegalStateException("Training spawn did not become entity ticking");
                            pendingDedicated = server;
                            return;
                        }
                        String mode = System.getProperty("myriad.arenaFixtureMode", "3v3");
                        suite.check(MatchArena.select(server, mode), "Configured synthetic arena available for concurrent training");
                        TrainingGroundCombatChecks.run(server, suite::check);
                        LobbyWorldChecks.run(server, suite::check);
                    }
                    case "lobby" -> {
                        LobbyWorldChecks.run(server, suite::check);
                        LobbySafetyChecks.run(server, suite::check);
                        LobbyInteractionChecks.run(server, suite::check);
                        LobbyStructureChecks.run(server, suite::check);
                    }
                    case "zero-realm" -> {
                        var coreChunk = net.minecraft.world.level.ChunkPos.containing(
                                net.minecraft.core.BlockPos.containing(com.myriad.integration.RealmSession.CORE_POS));
                        var overworld = server.overworld();
                        var lobby = server.getLevel(com.myriad.game.lobby.LobbyMap.KEY);
                        var lobbyExitChunk = net.minecraft.world.level.ChunkPos.containing(
                                net.minecraft.core.BlockPos.containing(com.myriad.game.lobby.LobbyMap.REALM_EXIT_ANCHOR));
                        var lobbyCenterChunk = net.minecraft.world.level.ChunkPos.containing(
                                net.minecraft.core.BlockPos.containing(com.myriad.game.lobby.LobbyMap.ASTROLABE_VISUAL_POS));
                        if (zeroRealmWarmupTicks++ == 0) {
                            zeroRealmForcedChunks = overworld.setChunkForced(coreChunk.x(), coreChunk.z(), true);
                            if (lobby != null) {
                                for (int cx = -1; cx <= 1; cx++) {
                                    for (int cz = -1; cz <= 1; cz++) {
                                        lobby.setChunkForced(cx, cz, true);
                                    }
                                }
                            }
                        }
                        boolean lobbyReady = lobby != null
                                && lobby.areEntitiesActuallyLoadedAndTicking(lobbyCenterChunk)
                                && lobby.areEntitiesActuallyLoadedAndTicking(lobbyExitChunk);
                        if (!overworld.areEntitiesActuallyLoadedAndTicking(coreChunk) || !lobbyReady) {
                            if (zeroRealmWarmupTicks > 300) {
                                throw new IllegalStateException("Zero Realm warmup chunks did not become entity ticking");
                            }
                            pendingDedicated = server;
                            return;
                        }
                        ZeroRealmChecks.run(server, suite::check);
                    }
                    case "room-write" -> {
                        suite.begin("3v3");
                        var next=suite.player(10);
                        MatchRoomChecks.action(suite,next,Op.CREATE,0,0,"1v1");
                        suite.check(MatchRooms.view(next).host(),"waiting and playing before restart");
                        server.getPlayerList().saveAll();
                        MatchProgress.save(server);
                        suite.verifyFailedLoadPreservesCheckpoint();
                    }
                    case "room-read" -> {
                        suite.check(GameManager.get().getPhase()==GameManager.Phase.PLAYING && !MatchRooms.waiting(),
                                "dedicated restart only restores active room match");
                        suite.check(com.myriad.game.ai.MatchControl.recovering(),"restored room clock is frozen");
                        for (int i=0;i<6;i++) {
                            var p=suite.player(i,true);
                            var v=MatchRooms.view(p);
                            suite.check(v.control().recovery()>0 && v.control().recovery()<=120,"rejoin gets recovery deadline");
                            suite.receive(p,new com.myriad.network.RoomProtocol.RoomRequest(0,0,v.control().epoch(),Op.LOADED,0,0,""));
                        }
                        suite.check(!com.myriad.game.ai.MatchControl.waitForPlayers(server)
                                && !com.myriad.game.ai.MatchControl.recovering(),"loaded players resume early");
                        suite.check(suite.players.stream().allMatch(p->GameManager.get().hasCurrentQueueSeat(p)),
                                "original round and players remain authoritative");
                        suite.command("myriad mod off");
                        suite.checkVanillaInventory();
                        MatchProgress.save(server);
                    }
                    case "write" -> {
                        // The fixture advances 20 virtual ticks synchronously. Cold entities cannot
                        // enter tracking during that loop. Wait for actual ticks on both test routes.
                        var level=server.overworld();
                        boolean ready=true;
                        for (int ox:new int[]{0,16}) for (int x=ox;x<=ox+10;x++)
                            for (int z:new int[]{1,4,6}) {
                                var chunk=new net.minecraft.world.level.ChunkPos(x,z);
                                if (mapWarmup==0 && level.setChunkForced(x,z,true)) fixtureTickets.add(chunk);
                                ready &= level.areEntitiesActuallyLoadedAndTicking(chunk);
                            }
                        if (!ready) {
                            if (++mapWarmup>400) throw new IllegalStateException("Fixture lanes did not enter tracking");
                            pendingDedicated=server;
                            return;
                        }
                        suite.scenarios();
                        suite.begin(System.getProperty("myriad.arenaFixtureMode","3v3"));
                        suite.facilities();
                        server.getPlayerList().saveAll();
                        MatchProgress.save(server);
                        suite.verifyFailedLoadPreservesCheckpoint();
                    }
                    case "read" -> suite.restored();
                    case "read-off" -> {
                        String mode=System.getProperty("myriad.arenaFixtureMode","3v3");
                        suite.check(!ModState.isEnabled() && GameManager.get().getPhase()==GameManager.Phase.WAITING && MatchArena.active().id.equals(mode),"saved disabled checkpoint reopens WAITING and disabled in its selected mode");
                        for(String configured:List.of("5v5","3v3")){suite.command("myriad arena "+configured);suite.verifyImportedCoordinates();}
                        suite.command("myriad arena "+mode);
                    }
                    default -> throw new IllegalArgumentException("Unknown fixture stage: " + stage);
                }
                suite.report(stage, null);
            } catch (Throwable error) {
                suite.report(stage, error);
                com.myriad.Myriad.LOGGER.error("ARENA_FIXTURE_FAILED", error);
                throw new IllegalStateException(error);
            } finally {
                if (pendingDedicated == null) {
                    if (trainingForcedChunk) {
                        var chunk = net.minecraft.world.level.ChunkPos.containing(TrainingGroundMap.SPAWN);
                        server.getLevel(TrainingGroundMap.KEY).setChunkForced(chunk.x(), chunk.z(), false);
                    }
                    if (zeroRealmForcedChunks) {
                        var coreChunk = net.minecraft.world.level.ChunkPos.containing(
                                net.minecraft.core.BlockPos.containing(com.myriad.integration.RealmSession.CORE_POS));
                        server.overworld().setChunkForced(coreChunk.x(), coreChunk.z(), false);
                        var lobby = server.getLevel(com.myriad.game.lobby.LobbyMap.KEY);
                        if (lobby != null) {
                            for (int cx = -1; cx <= 1; cx++) {
                                for (int cz = -1; cz <= 1; cz++) {
                                    lobby.setChunkForced(cx, cz, false);
                                }
                            }
                        }
                    }
                    for (var chunk:fixtureTickets) server.overworld().setChunkForced(chunk.x(),chunk.z(),false);
                    fixtureTickets.clear();
                    mapWarmup=0;
                    trainingWarmupTicks = 0;
                    trainingForcedChunk = false;
                    zeroRealmWarmupTicks = 0;
                    zeroRealmForcedChunks = false;
                    suite.removePlayers();
                    server.halt(false);
                }
            }
        });
    }
    private static void run(GameTestHelper helper) {
        Suite suite = new Suite(helper.getLevel().getServer());
        try {
            suite.install(); suite.scenarios();
            suite.smallQueueGames();
            suite.begin("3v3");
            MatchProgress.endHostSession(suite.server);
            suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING,
                    "production local/LAN stop handler ends its current match");
            MatchProgress.openHostSession(suite.server);
            suite.check(!ModState.isEnabled() && GameManager.get().getPhase() == GameManager.Phase.WAITING,
                    "production local/LAN open handler cannot resume even a new checkpoint");
            suite.report("gametest", null); helper.succeed();
        } catch (Throwable error) { suite.report("gametest", error); throw new IllegalStateException(error); }
        finally { suite.removePlayers(); }
    }
    private static void laneCatchUp(Suite suite) throws Exception {
        var file = MatchArena.configuration(suite.world, MatchArena.Mode.DUEL, "myriad_match_tempo.json");
        Files.writeString(file, "{\"profile\":\"cherry_v3\"}");
        try {
            suite.begin("3v3");
            var match = GameManager.get();
            suite.check(GameManager.combatTempo() == MatchTempo.CHERRY_V3, "V3 opening wave");
            suite.clock(match.getMatchStartTime() + 700);
            suite.tick();
            var team = suite.players.stream().filter(p -> match.factionOf(p) == Faction.GUARDIAN).toList();
            var center = new Vec3(345, 76, 80);
            team.getFirst().setPos(center.add(1, 0, 0));
            team.get(1).setPos(center.add(18, 0, 0));
            team.get(2).setPos(center.add(24, 0, 0));
            var melee = suite.units("MELEE", Faction.DESTRUCTION);
            var ranged = suite.units("RANGED", Faction.DESTRUCTION).getFirst();
            var soldier = suite.units("MELEE", Faction.GUARDIAN).getFirst();
            var tower = suite.units("TOWER", Faction.GUARDIAN).getFirst();

            // Each gap straddles a rounding boundary. Recomputing the bonus after
            // paying a teammate makes the last nearby recipient lose 1 or 2 gold.
            record Kill(String source, Mob victim, int rivalIncome, int sharedGold, int sharedXp, Runnable attack) {}
            for (var kill : List.of(
                    new Kill("hero", melee.get(0), 745, 6, 54, () ->
                            DamageCalc.dealBasicDamage(team.getFirst(), melee.get(0), 10_000_000, DamageCalc.Kind.TRUE)),
                    new Kill("minion", melee.get(1), 737, 6, 54, () ->
                            NpcCombat.hit(melee.get(1), soldier, 10_000_000, DamageCalc.Kind.TRUE)),
                    new Kill("tower", ranged, 697, 7, 72, () ->
                            NpcCombat.towerHit(ranged, tower, 10_000_000, 0, DamageCalc.Kind.TRUE)))) {
                kill.victim().setPos(center);
                for (var player : suite.players) {
                    var data = PlayerDataProvider.get(player);
                    int income = team.contains(player) ? 600 : kill.rivalIncome();
                    data.resetMatchGoldEarned(income);
                    data.setGold(income);
                    data.setXp(0);
                }
                kill.attack().run();
                suite.check(!kill.victim().isAlive(), kill.source() + " landed the last hit");
                for (var player : team) {
                    var data = PlayerDataProvider.get(player);
                    boolean last = kill.victim() == melee.getFirst() && player == team.getFirst();
                    int gold = 600 + (last ? 20 : kill.sharedGold());
                    suite.check(data.getGold() == gold && data.getMatchGoldEarned() == gold
                                    && data.getXp() == (last ? 68 : kill.sharedXp()),
                            kill.source() + " uses pre-kill income for " + player.getName().getString()
                                    + ", got " + data.getGold() + " gold and " + data.getXp() + " XP");
                }
            }
        } finally {
            Files.deleteIfExists(file);
        }
        suite.command("myriad mod off");
        suite.removePlayers();
    }

    private static void laneRewards(GameTestHelper helper) {
        var suite = new Suite(helper.getLevel().getServer());
        try {
            suite.install();
            laneCatchUp(suite);
            suite.begin("3v3");
            suite.check(GameManager.combatTempo() == MatchTempo.CHERRY_V4, "default V4 lane fixture");
            var match = GameManager.get();
            var finisher = suite.players.getFirst();
            var ally = suite.players.stream().filter(p -> p != finisher && match.factionOf(p) == match.factionOf(finisher)).findFirst().orElseThrow();
            var solo = suite.opponent(finisher);
            var waiting = suite.player(6);
            var own = PlayerDataProvider.get(finisher);
            var shared = PlayerDataProvider.get(ally);
            var alone = PlayerDataProvider.get(solo);
            var center = new Vec3(345, 76, 80);
            for (var player : suite.players) player.setPos(center.add(32, 0, 0));
            waiting.setPos(center);
            var excluded = PlayerDataProvider.get(waiting);
            var excludedXp = excluded.getXp();
            var enemyTeam = match.factionOf(solo);
            long start = match.getMatchStartTime();
            for (int wave = 1; wave <= 2; wave++) {
                suite.clock(start + 1400 + (wave - 1) * 800);
                suite.tick();
                int startingGold = shared.getGold();
                for (String kind : List.of("MELEE", "RANGED")) {
                    for (var minion : suite.units(kind, enemyTeam)) {
                        minion.setPos(center);
                        ally.setPos(center.add(24, 0, 0));
                        int goldBefore = own.getGold();
                        int expectedGold = GlobalBalance.goldIncome(MatchBalance.farmReward(finisher,
                                LaneSystem.minionReward(kind.equals("MELEE") ? 12 : 18, true), false));
                        DamageCalc.dealBasicDamage(finisher, minion, 10_000_000, DamageCalc.Kind.TRUE);
                        suite.check(!minion.isAlive() && own.getGold() == goldBefore + expectedGold,
                                "distant finisher collected full gold from the real player last hit");
                    }
                    ally.setPos(center.add(25, 0, 0));
                    for (var minion : suite.units(kind, match.factionOf(finisher))) {
                        minion.setPos(center);
                        DamageCalc.dealBasicDamage(solo, minion, 10_000_000, DamageCalc.Kind.TRUE);
                    }
                }
                suite.check(own.getLevel() == wave && alone.getLevel() == wave && shared.getLevel() == wave,
                        "solo last hitter, duo last hitter and nearby teammate reach level 2 on wave two");
                if (wave == 1) {
                    suite.check(own.getXp() == 246 && alone.getXp() == 246 && shared.getXp() == 182,
                            "V4 at tick 1400 gives 246 last-hit XP and 182 shared XP, got " + own.getXp() + "/" + alone.getXp() + "/" + shared.getXp());
                    suite.check(shared.getGold() > startingGold, "teammate gains gold from shared player kills");
                }
            }
            suite.check(excluded.getXp() == excludedXp, "unrostered bystander receives no experience");
            suite.clock(start + 3000);
            suite.tick();
            var minions = suite.units("MELEE", enemyTeam);
            var tower = suite.units("TOWER", match.factionOf(finisher)).getFirst();
            var corpse = minions.getFirst();
            corpse.setPos(center);
            ally.setPos(center.add(24, 0, 0));
            int nearXp = shared.getXp(), nearGold = shared.getGold(), farXp = own.getXp();
            int share = MatchBalance.farmReward(ally,
                    LaneSystem.minionReward(LaneSystem.minionBaseXp(LaneSystem.Kind.MELEE), false, true), true);
            NpcCombat.towerHit(corpse, tower, 10_000_000, 0, DamageCalc.Kind.TRUE);
            suite.check(!corpse.isAlive() && shared.getXp() == nearXp + share && shared.getGold() > nearGold
                    && own.getXp() == farXp, "tower last hit rewards only the nearby participant with gold and XP");
            var second = minions.get(1);
            second.setPos(center);
            ally.setPos(center.add(24.01, 0, 0));
            int outside = shared.getXp();
            String previousHero = own.getCharacterId();
            own.setCharacterId("qinuo");
            NpcCombat.towerHit(second, tower, LaneSystem.health(second) - 30, 0, DamageCalc.Kind.TRUE);
            suite.check(LaneSystem.canExecuteMinion(finisher, second), "low-health minion is marked for execution");
            DamageCalc.dealRapidBasic(finisher, second, 1, .1);
            suite.check(!second.isAlive(), "Qinuo rapid basic executes a low-health minion");
            own.setCharacterId(previousHero);
            suite.check(shared.getXp() == outside, "24.01 blocks is outside shared experience");
            suite.clock(start + 3800);
            suite.tick();
            var edgeCases = new ArrayList<>(suite.units("RANGED", enemyTeam));
            edgeCases.addAll(suite.units("MAGIC", enemyTeam));
            edgeCases.addAll(suite.units("MELEE", enemyTeam));
            ally.setPos(center);
            int excludedStart = shared.getXp();
            ally.setGameMode(GameType.SPECTATOR);
            var spectating = edgeCases.removeFirst();
            spectating.setPos(center);
            DamageCalc.dealBasicDamage(finisher, spectating, 100000, DamageCalc.Kind.TRUE);
            ally.setGameMode(GameType.SURVIVAL);
            suite.server.getPlayerList().getPlayersByUUID().remove(ally.getUUID());
            var offline = edgeCases.removeFirst();
            offline.setPos(center);
            DamageCalc.dealBasicDamage(finisher, offline, 100000, DamageCalc.Kind.TRUE);
            suite.server.getPlayerList().getPlayersByUUID().put(ally.getUUID(), ally);
            var nether = suite.server.getLevel(net.minecraft.world.level.Level.NETHER);
            suite.check(ally.teleportTo(nether, center.x, center.y, center.z, java.util.Set.of(), 0, 0, true),
                    "move locked participant to another dimension for the eligibility check");
            var abroad = edgeCases.removeFirst();
            abroad.setPos(center);
            DamageCalc.dealBasicDamage(finisher, abroad, 100000, DamageCalc.Kind.TRUE);
            suite.check(ally.teleportTo(suite.server.overworld(), center.x, center.y, center.z,
                    java.util.Set.of(), 0, 0, true), "return participant to battlefield");
            var removed = edgeCases.removeFirst();
            removed.setPos(center);
            LaneSystem.onDeath(removed, null, true);
            removed.discard();
            var friendlyFire = edgeCases.removeFirst();
            friendlyFire.setPos(center);
            LaneSystem.onDeath(friendlyFire, solo);
            friendlyFire.discard();
            ally.setHealth(0);
            var afterDeath = edgeCases.removeFirst();
            afterDeath.setPos(center);
            DamageCalc.dealBasicDamage(finisher, afterDeath, 100000, DamageCalc.Kind.TRUE);
            suite.check(shared.getXp() == excludedStart,
                    "spectating, offline, other dimension, administrator removal, friendly fire and death give no shared XP");
            suite.clock(start + 4600);
            suite.tick();
            var nearby = suite.players.stream().filter(p -> p != finisher && p != ally
                    && match.factionOf(p) == match.factionOf(finisher)).findFirst().orElseThrow();
            nearby.setPos(center);
            HeroRespawnSystem.begin(finisher);
            var staleProjectileTarget = suite.units("MELEE", enemyTeam).getFirst();
            staleProjectileTarget.setPos(center);
            int waitingGold = own.getGold();
            int nearbyGold = PlayerDataProvider.get(nearby).getGold();
            LaneSystem.onDeath(staleProjectileTarget, finisher);
            staleProjectileTarget.discard();
            suite.check(own.getGold() == waitingGold && PlayerDataProvider.get(nearby).getGold() > nearbyGold,
                    "stale last hit from a respawning hero becomes nearby non-player credit");
            suite.report("lane-rewards", null);
            helper.succeed();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        } finally {
            GameManager.get().resetToLobby(suite.server, false);
            suite.removePlayers();
        }
    }

    private static void towerProbe(GameTestHelper helper,String mode) {
        Suite suite=new Suite(helper.getLevel().getServer());
        try {
            suite.install();suite.begin(mode);
            var invader=suite.players.getFirst();var defender=suite.opponent(invader);
            var faction=GameManager.get().factionOf(defender);
            var tower=LaneSystem.towerPoint(faction,LaneSystem.Lane.MID,1);
            invader.setPos(Vec3.atBottomCenterOf(tower).add(-7,0,0));
            defender.setPos(Vec3.atBottomCenterOf(tower).add(7,0,0));
            float invaderHp=invader.getHealth(),defenderHp=defender.getHealth();
            helper.runAfterDelay(65,() -> {
                try {
                    suite.check(invader.getHealth()<invaderHp,"actual world ticks let the configured tower acquire and damage its enemy");
                    suite.check(defender.getHealth()==defenderHp,"the same configured tower does not damage its own faction");
                    suite.report("tower-"+mode,null);helper.succeed();
                }catch(Throwable error){suite.report("tower-"+mode,error);throw new IllegalStateException(error);}
                finally{GameManager.get().resetToLobby(suite.server,false);suite.removePlayers();}
            });
        }catch(Throwable error){suite.removePlayers();throw new IllegalStateException(error);}
    }
    public static final class Suite {
        public final MinecraftServer server;
        public final Path world;
        public final List<String> passed = new ArrayList<>();
        public final List<ServerPlayer> players = new ArrayList<>();
        public final List<EmbeddedChannel> channels = new ArrayList<>();
        public Suite(MinecraftServer server) { this.server = server; world = server.getWorldPath(LevelResource.ROOT); }
        public void check(boolean condition, String label) {
            if (!condition) throw new AssertionError(label);
            passed.add(MatchArena.active().id + ": " + label);
        }
        public void install() throws Exception {
            if(!Boolean.getBoolean("myriad.combatTests"))
                throw new IllegalStateException("Fixture import requires the isolated GameTest launch flag");
            for (String file : FILES) {
                Path path = world.resolve(file); Files.createDirectories(path.getParent());
                try (var stream = ArenaFixtureChecks.class.getResourceAsStream("/arena-fixture/" + file)) {
                    if (stream == null) throw new IllegalStateException("Missing fixture " + file);
                    Files.copy(stream, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.deleteIfExists(world.resolve("myriad_fabric_match.json"));
            Files.deleteIfExists(world.resolve("myriad-rooms.json"));
            MatchRooms.clear();
            Files.deleteIfExists(MatchArena.configuration(world, MatchArena.Mode.DUEL, "myriad_match_tempo.json"));
            PlayerDataProvider.onServerStopped(server); PlayerDataProvider.onServerStarting(server); PlayerDataProvider.onServerStarted(server);
            // Test world has no imported terrain. Place walking support, not an original-map reconstruction.
            for (int ox : new int[]{0,256}) for (int z=0; z<=128; z++)
                for (int x=0; x<=160; x++)
                    server.overworld().setBlockAndUpdate(new BlockPos(ox+x,63,z), Blocks.STONE.defaultBlockState());
        }
        public java.util.function.BiConsumer<ServerPlayer, Packet<?>> onSend = (player, packet) -> {};

        public ServerPlayer player(int index) {
            return player(index, false);
        }

        public ServerPlayer player(int index, boolean loadSaved) {
            var profile = new GameProfile(UUID.nameUUIDFromBytes(("myriad-arena-fixture-"+index).getBytes(java.nio.charset.StandardCharsets.UTF_8)), "ArenaFixture"+index);
            ServerPlayer player = new ServerPlayer(server, server.overworld(), profile, ClientInformation.createDefault());
            Connection connection = new Connection(PacketFlow.SERVERBOUND);
            channels.add(new EmbeddedChannel(connection));
            player.connection = new ServerGamePacketListenerImpl(server, connection, player,
                    CommonListenerCookie.createInitial(profile, false)) {
                @Override public void send(Packet<?> packet) { onSend.accept(player, packet); }
            };
            player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            player.setGameMode(GameType.SURVIVAL); player.setNoGravity(true);
            if (loadSaved) {
                var id = new net.minecraft.server.players.NameAndId(profile);
                var saved = server.getPlayerList().loadPlayerData(id).orElseThrow();
                player.load(net.minecraft.world.level.storage.TagValueInput.create(
                        net.minecraft.util.ProblemReporter.DISCARDING, player.registryAccess(), saved));
            }
            server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(profile));
            server.getPlayerList().getPlayers().add(player);
            server.getPlayerList().getPlayersByUUID().put(player.getUUID(), player);
            server.overworld().addNewPlayer(player);
            players.add(player);
            if (loadSaved) PlayerDataProvider.onPlayerLoggedIn(player);
            else GameManager.get().onPlayerJoin(player);
            return player;
        }
        public void removePlayers() {
            for (var player : players) {
                server.getPlayerList().getPlayers().remove(player);
                server.getPlayerList().getPlayersByUUID().remove(player.getUUID());
                server.overworld().players().remove(player); player.discard();
            }
            players.clear(); channels.forEach(EmbeddedChannel::finishAndReleaseAll); channels.clear();
        }
        public int command(String command) throws Exception { return server.getCommands().getDispatcher().execute(command, server.createCommandSourceStack()); }
        public void receive(ServerPlayer player, CustomPacketPayload payload) {
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
            try {
                ServerboundCustomPayloadPacket.STREAM_CODEC.encode(buf, new ServerboundCustomPayloadPacket(payload));
                player.connection.handleCustomPayload(ServerboundCustomPayloadPacket.STREAM_CODEC.decode(buf));
                check(!buf.isReadable(), "registered C2S codec consumes " + payload.type().id());
            } finally { buf.release(); }
        }
        public ServerPlayer opponent(ServerPlayer player) {
            var faction = GameManager.get().factionOf(player);
            return players.stream().filter(p -> GameManager.get().factionOf(p) != null && GameManager.get().factionOf(p) != faction).findFirst().orElseThrow();
        }
        public void lobby(ServerPlayer player, String action, String role) {
            var view = QueueLobby.snapshot(player);
            long token = switch (action) {
                case "propose" -> view.proposalToken();
                case "lock", "pass", "preselect", "show_pick" -> view.pickToken();
                case "accept_match", "decline_match" -> QueueLobby.partyState(player).offer();
                case "party_accept", "party_decline" -> QueueLobby.partyState(player).invitation();
                default -> view.queueToken();
            };
            receive(player, new LobbyNetworking.Action(action, role, token));
        }
        public void clock(long tick) { ((ServerLevelData)server.overworld().getLevelData()).setGameTime(tick); }
        public void tick() {
            // Long clock jumps in the map/economy fixture represent active play.
            for (var p:players) if (GameManager.get().isParticipant(p.getUUID()) && server.getPlayerList().getPlayer(p.getUUID())==p)
                com.myriad.game.ai.MatchControl.allowAction(p);
            PlayerDataProvider.onServerTick(server);
        }
        private boolean testPartyLifecycle;
        public void scenarios() throws Exception {
            testPartyLifecycle = true;
            check(!Files.exists(world.resolve("myriad_fabric_match.json")), "fixture imports map configuration, no new match checkpoint");
            Files.writeString(world.resolve("myriad_match.json"), "{\"enabled\":true,\"match\":{\"phase\":\"PLAYING\"}}");
            MatchProgress.load(server);
            check(!ModState.isEnabled() && GameManager.get().getPhase() == GameManager.Phase.WAITING, "legacy NeoForge checkpoint is not imported");
            for (String mode : List.of("5v5","3v3")) {
                begin(mode); facilities(); checkpointRoundTrip(); winAndRestart();
                command("myriad mod off");
                checkVanillaInventory();
                check(players.getFirst().getInventory().countItem(net.minecraft.world.item.Items.LAPIS_LAZULI) == 7,
                        "Vanilla session returns ingredients from the personal crafting grid");
                command("myriad mod off");
                checkVanillaInventory();
                check(!ModState.isEnabled() && GameManager.get().getPhase() == GameManager.Phase.WAITING, "normal off command disables gameplay and ends the new round");
                check(lanes().isEmpty() && MonsterManager.snapshot().getAsJsonArray("alive").isEmpty(), "off removes generated lane and monster runtime");
                check(players.stream().allMatch(p -> PlayerDataProvider.get(p).getCharacterId() == null), "off clears selected character and match progress");
                removePlayers();
            }
        }
        public void begin(String mode) throws Exception { begin(mode, true); }

        /** Economy checks must start before any optional purchase. The normal fixture still exercises it. */
        public void begin(String mode, boolean exercisePurchase) throws Exception {
            check(GameManager.get().getPhase()==GameManager.Phase.WAITING,"next normal flow starts from WAITING");
            check(command("myriad arena " + mode)==1 && MatchArena.active().id.equals(mode), "normal mode command selects available profile while WAITING");
            int count = MatchArena.active().teamSize*2;
            if (players.isEmpty()) for(int i=0;i<count;i++) player(i);
            check(players.size()==count, "full " + count + "-participant fixture");
            var low = players.getFirst().createCommandSourceStack().withPermission(PermissionSet.NO_PERMISSIONS);
            boolean denied = false;
            try { server.getCommands().getDispatcher().execute("myriad arena " + (mode.equals("5v5")?"3v3":"5v5"),low); }
            catch(com.mojang.brigadier.exceptions.CommandSyntaxException expected) { denied=true; }
            check(denied && MatchArena.active().id.equals(mode), "command dispatcher rejects non-admin mode selection");
            var before = MapFacilityEditor.snapshotEntries(server);
            receive(players.getFirst(),new NetworkSetup.MapFacilityActionPayload("crystal","destruction","","clear"));
            check(before.equals(MapFacilityEditor.snapshotEntries(server)), "non-admin facility payload cannot mutate map");
            if (!ModState.isEnabled()) {
                var owner = players.getFirst();
                owner.getInventory().setItem(5, originalTool(owner));
                owner.getInventory().setSelectedSlot(5);
                owner.experienceLevel = 11;
                owner.totalExperience = 194;
                owner.experienceProgress = .25f;
                owner.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WATER_BREATHING, 600));
                command("myriad mod off");
                checkVanillaInventory();
                // Empty cursor, but ordinary ingredients are still in the personal crafting grid.
                owner.inventoryMenu.getSlot(1).set(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LAPIS_LAZULI, 7));
            }
            command("myriad mod on");
            check(players.stream().allMatch(p -> p.position().distanceTo(new Vec3(-32.5,64,64.5))<.01), "both battlefields use the shared world lobby");
            check(LaneSystem.enabledLanes().size()==(mode.equals("5v5")?3:1), "profile restores its enabled lanes");
            if (MatchArena.active() == MatchArena.Mode.DUEL) checkArenaConfigFailures();
            configurationRoundTrip();
            var crystal=LaneSystem.crystalPoint(Faction.DESTRUCTION);
            String other=mode.equals("5v5")?"3v3":"5v5";
            byte[] otherLayout=Files.readAllBytes(MatchArena.configuration(world,MatchArena.Mode.byId(other),CONFIGS[0]));
            check(LaneSystem.setCrystalPoint(Faction.DESTRUCTION,crystal.offset(1,0,0)), "map edit is accepted before start");
            LaneSystem.initialize(server);
            check(LaneSystem.crystalPoint(Faction.DESTRUCTION).equals(crystal.offset(1,0,0)), "edited point reads back from the correct profile");
            LaneSystem.setCrystalPoint(Faction.DESTRUCTION,crystal);
            check(Arrays.equals(otherLayout,Files.readAllBytes(MatchArena.configuration(world,MatchArena.Mode.byId(other),CONFIGS[0]))), "editing one profile preserves the other profile bytes");
            MatchArena.shutdown(); MatchArena.initialize(server);
            check(MatchArena.active().id.equals(mode), "selected mode survives configuration lifecycle reload");
            boolean fivePerTeam = MatchArena.active() == MatchArena.Mode.RIFT;
            if (fivePerTeam) {
                check(GameManager.get().startQueuedMatch(server,players.reversed()),"test-only legacy map fixture");
            } else MatchRoomChecks.enter(this,players);
            check(players.stream().filter(p -> GameManager.get().factionOf(p)==Faction.GUARDIAN).count()==count/2, "queued teams are balanced at mode capacity");
            check(command("myriad team destruction ArenaFixture0")==0,"draft rejects administrator team-command changes");
            check(command("myriad arena " + other)==0 && !LaneSystem.setCrystalPoint(Faction.DESTRUCTION,crystal.offset(4,0,0)), "draft rejects mode switching and point edits");
            var order=pickOrder();
            if (fivePerTeam) {
                var manager = GameManager.get();
                for (Faction faction : Faction.values()) {
                    var byConnection = players.stream().filter(p -> manager.factionOf(p) == faction)
                            .map(ServerPlayer::getUUID).toList();
                    check(byConnection.equals(order.stream().filter(id -> manager.queueFaction(id) == faction).toList()),
                            "5v5 preserves connection order within each team when the queue order is reversed");
                }
            }
            String chosen="shuo";
            var wrong=players.stream().filter(p -> !p.getUUID().equals(order.getFirst())).findFirst().orElseThrow();
            lobby(wrong,"lock",chosen);
            check(PlayerDataProvider.get(wrong).getCharacterId()==null, "out-of-turn pick payload is rejected");
            var roles=new ArrayList<>(List.of(com.myriad.character.CharacterType.playableValues()));
            for(int i=0;i<order.size();i++) {
                ServerPlayer p=server.getPlayerList().getPlayer(order.get(i));
                if(i>0) { lobby(p,"lock",roles.getFirst().getId()); check(PlayerDataProvider.get(p).getCharacterId()==null,"already reserved character is rejected"); }
                lobby(p,"lock",roles.get(i).getId());
                check(roles.get(i).getId().equals(PlayerDataProvider.get(p).getCharacterId()),"current participant can pick a unique character");
            }
            check(GameManager.get().getPhase()==GameManager.Phase.PICKING && players.stream().allMatch(p -> p.distanceToSqr(Vec3.atBottomCenterOf(LaneSystem.fountainPoint(GameManager.get().factionOf(p))))<20), "complete draft enters the configured fountains while phase remains PICKING");
            long now = server.overworld().getGameTime();
            int duration = fivePerTeam ? 200 : 300;
            var manager = GameManager.get();
            var buyer = players.getFirst();
            check(manager.queuePreparationDeadline() == now + duration
                    && QueueLobby.snapshot(buyer).preparationSeconds() == duration / 20, "queue and start use the same deadline");
            clock(now + 99); tick();
            check(!manager.canPrepare(buyer), "camera locks purchases");
            clock(now + 100); tick();
            check(manager.canPrepare(buyer) && PlayerDataProvider.get(buyer).getGold() == 500, "fountain opens after five seconds");
            if (!fivePerTeam && exercisePurchase) {
                clock(now + 201); tick();
                var data = PlayerDataProvider.get(buyer);
                String role = data.getCharacterId();
                String passive = com.myriad.character.FirstGroupSkills.node(role, 0).getId();
                String active = com.myriad.character.FirstGroupSkills.node(role, 2).getId();
                receive(buyer, new ProgressAction(1, role, passive, 0, 0));
                receive(buyer, new ProgressAction(2, role, active, 0, 0));
                receive(buyer, new ProgressAction(3, role, ProgressAction.ATTRIBUTE + "strength", 0,
                        FirstGroupGrowth.price("strength", 0)));
                check(data.skillLevel(passive) == 1 && data.skillLevel(active) == 1 && data.getSkillPoints() == 0
                        && data.firstGroupAttribute("strength") == 1, "player can learn and buy after old deadline");
            }
            clock(now + duration - 1); tick();
            check(manager.canPrepare(buyer) && QueueLobby.snapshot(buyer).preparationSeconds() == 1,
                    "last preparation tick still allows progress");
            check(GameManager.get().getPhase()==GameManager.Phase.PICKING,"preparation lasts until the server deadline");
            clock(now + duration); tick();
            check(GameManager.get().getPhase()==GameManager.Phase.PLAYING,"normal match tick starts combat at the preparation deadline");
            check(command("myriad arena " + other)==0,"playing rejects mode selection");
        }
        public void smallQueueGames() throws Exception {
            command("myriad mod on");
            command("myriad arena 3v3");
            var manager = GameManager.get();
            for (int i = 0; i < 5; i++) player(i);
            var first = players.get(0);
            var second = players.get(1);
            var late = players.get(4);
            for (int size : List.of(2, 4)) {
                MatchRoomChecks.enter(this,players.subList(0,size));
                var order = pickOrder();
                check(manager.getPhase() == GameManager.Phase.PICKING && order.size() == size,
                        "room locks the configured roster");
                var expected = size == 2 ? List.of(Faction.GUARDIAN, Faction.DESTRUCTION)
                        : List.of(Faction.GUARDIAN, Faction.DESTRUCTION, Faction.DESTRUCTION, Faction.GUARDIAN);
                check(order.stream().map(server.getPlayerList()::getPlayer).map(manager::factionOf).toList().equals(expected),
                        "small game uses the right blue-first snake sequence");
                var unpicked = server.getPlayerList().getPlayer(order.getLast());
                var opening = server.getPlayerList().getPlayer(order.getFirst());
                lobby(unpicked, "preselect", "shuo");
                check("shuo".equals(QueueLobby.snapshot(unpicked).preselected()) && QueueLobby.snapshot(opening).preselected().isEmpty(),
                        "early intent is visible only to its owner");
                var oldPick = new LobbyNetworking.Action("lock", "shuo", QueueLobby.snapshot(unpicked).pickToken());
                var roles = List.of("tianxing", "chixiao", "qingluo");
                for (int i = 0; i < order.size() - 1; i++) {
                    var picker = server.getPlayerList().getPlayer(order.get(i));
                    lobby(picker, "lock", roles.get(i));
                }
                receive(unpicked, oldPick);
                check(manager.queuePickedRole(unpicked.getUUID()).isEmpty(), "stale turn token cannot lock even for the new current picker");
                manager.onPlayerQuit(unpicked);
                server.getPlayerList().getPlayers().remove(unpicked);
                server.getPlayerList().getPlayersByUUID().remove(unpicked.getUUID());
                manager.pickDisconnect(unpicked.getUUID());
                long deadline=server.overworld().getGameTime()+100;
                clock(deadline - 1); tick();
                check(manager.queuePickedRole(unpicked.getUUID()).isEmpty(), "offline player has the remaining five-second grace");
                clock(deadline); tick();
                check("shuo".equals(manager.queuePickedRole(unpicked.getUUID())), "offline timeout locks their private legal intent");
                MatchRoomChecks.action(this,late,Op.CREATE,-1,0,"3v3");
                check(MatchRooms.view(late).host() && "occupied".equals(QueueLobby.snapshot(late).reason()),
                        "late player creates the next room");
                lobby(late, "spectate", "");
                check(!late.isSpectator(), "cannot watch during preparation");
                var wallet = PlayerDataProvider.get(opening);
                long price = FirstGroupGrowth.price("strength", 0);
                long serial = 10L * size;
                var attribute = new ProgressAction(serial, "tianxing", ProgressAction.ATTRIBUTE + "strength", 0, price);
                Vec3 lock = opening.position();
                float yaw = opening.getYRot();
                opening.setPos(lock.add(2, 0, 1));
                opening.setYRot(yaw + 67);
                clock(deadline + 99); tick();
                check(opening.position().distanceToSqr(lock) < .01 && Math.abs(opening.getYRot() - yaw) < .01,
                        "first 99 ticks keep both position and facing locked");
                check(!manager.canPrepare(opening) && !BaseRules.canBuyAttributes(opening)
                                && !BaseRules.canBuySupplies(opening) && wallet.getGold() == 0,
                        "shop and opening purse are unavailable during the camera");
                receive(opening, attribute);
                clock(deadline + 100); tick();
                check(manager.canPrepare(opening) && BaseRules.canBuyAttributes(opening)
                                && BaseRules.canBuySupplies(opening) && wallet.getGold() == 500
                                && !manager.canPrepare(late), "only roster members can shop at the exact 5s boundary");
                receive(opening, attribute);
                check(wallet.getGold() == 500, "replaying a rejected request cannot spend after the phase opens");
                var fresh = new ProgressAction(serial + 1, "tianxing", ProgressAction.ATTRIBUTE + "strength", 0, price);
                receive(opening, fresh);
                check(wallet.firstGroupAttribute("strength") == 1 && wallet.getGold() == 500 - price,
                        "one authoritative attribute purchase uses the opening purse");
                Vec3 legal = lock.add(2, 0, 0);
                opening.setPos(legal);
                opening.setYRot(yaw + 20);
                clock(deadline + 101); tick();
                check(opening.position().distanceToSqr(legal) < .01 && Math.abs(opening.getYRot() - yaw - 20) < .01,
                        "the second half permits turning and local movement");
                Vec3 forbidden = lock.add(7, 0, 0); // Outside the six-block fountain, still inside the larger shop radius.
                opening.teleportTo(forbidden.x, forbidden.y, forbidden.z);
                check(opening.position().distanceToSqr(legal) < .01,
                        "teleports outside the fountain are intercepted before movement");
                opening.setPos(forbidden);
                check(!manager.canPrepare(opening) && !BaseRules.canBuyAttributes(opening)
                                && !BaseRules.canBuySupplies(opening), "forced escape rejects transactions immediately");
                clock(deadline + 102); tick();
                check(opening.position().distanceToSqr(legal) < .01, "external displacement returns to the last legal point");
                manager.onPlayerQuit(opening);
                manager.onPlayerJoin(opening);
                check(wallet == PlayerDataProvider.get(opening) && wallet.getGold() == 500 - price
                                && manager.queuePreparationDeadline() == deadline + 200,
                        "reconnect preserves spent purse, learned ranks and the original start tick");
                clock(deadline + 199); tick();
                var supply = new ProgressAction(serial + 2, "tianxing", "blood_pill", 0,
                        TacticalSupplySystem.supplyPrice("blood_pill"));
                receive(opening, supply);
                long balance = 500 - price - supply.quote();
                check(manager.getPhase() == GameManager.Phase.PICKING && wallet.getGold() == balance,
                        "supply purchase is available through the last preparation tick");
                clock(deadline + 200); tick();
                receive(opening, supply);
                check(manager.getPhase() == GameManager.Phase.PLAYING && !manager.canPrepare(opening)
                                && wallet.getGold() == balance && !manager.rejectsMovement(opening, forbidden),
                        "combat starts at tick 200 without replaying purchases or paying the purse twice");
                check(manager.factionOf(late) == null && PlayerDataProvider.get(late).getGold() == 0, "waiting player gets no faction or purse");
                lobby(opening, "spectate", "");
                check(!opening.isSpectator(), "a participant cannot obtain a free camera");
                var modeBefore = late.gameMode.getGameModeForPlayer();
                lobby(late, "spectate", "");
                check(late.isSpectator() && late.level() == MatchArena.arenaLevel(server)
                        && "watching".equals(QueueLobby.snapshot(late).reason())
                        && MatchRooms.view(late).host() && !manager.isParticipant(late.getUUID()),
                        "watching keeps room ownership without joining the roster");
                lobby(late, "stop_spectating", "");
                check(late.gameMode.getGameModeForPlayer() == modeBefore && MatchRooms.view(late).host(),
                        "leaving restores the previous mode and room membership");
                lobby(late, "spectate", "");
                check(late.isSpectator(), "viewer can return to the live match");
                server.getPlayerList().getPlayers().add(unpicked);
                server.getPlayerList().getPlayersByUUID().put(unpicked.getUUID(), unpicked);
                manager.onPlayerJoin(unpicked);
                check("shuo".equals(PlayerDataProvider.get(unpicked).getCharacterId())
                        && PlayerDataProvider.get(unpicked).getGold() == 500, "offline seat regains its character and one opening purse");
                PlayerDataProvider.get(unpicked).setGold(380);
                manager.onPlayerJoin(unpicked);
                check(PlayerDataProvider.get(unpicked).getGold() == 380, "a subsequent return never repays the opening purse");
                if (size == 2) {
                    var crystals = com.myriad.game.combat.CombatRegressionTests.laneFixtureLayout().crystals;
                    var original = Map.copyOf(crystals);
                    try {
                        crystals.clear();
                        manager.checkTimeout(manager.getMatchStartTime() + com.myriad.game.GameRules.matchDurationTicks());
                        check(manager.getPhase() == GameManager.Phase.ENDED && manager.getWinner() == null,
                                "a map without crystals uses the actual tied score at timeout");
                        manager.tick(server, server.overworld().getGameTime() + 100);
                    } finally {
                        crystals.putAll(original);
                    }
                } else manager.resetToLobby(server, true);
                check(MatchRooms.view(late).host() && late.gameMode.getGameModeForPlayer() == modeBefore, "round cleanup restores viewers and preserves the next room");
                MatchRoomChecks.action(this,late,Op.LEAVE,-1,0,"");
            }
            command("myriad mod off");
            removePlayers();
        }
        public void checkQueueReset(ServerPlayer first, ServerPlayer second, ServerPlayer late) throws Exception {
            command("myriad arena 5v5");
            var inactive = players.get(2);
            lobby(inactive, "join", "");
            command("myriad arena 3v3");
            check(QueueLobby.snapshot(inactive).position() == 1
                    && "inactive".equals(QueueLobby.snapshot(inactive).reason()), "alternate map retains its waiting line");
            var staleJoin = new LobbyNetworking.Action("join", "", QueueLobby.snapshot(late).queueToken());
            lobby(first, "join", "");
            lobby(second, "join", "");
            var view = QueueLobby.snapshot(first);
            check(view.canPropose() && view.proposalToken() != 0, "pre-reset proposal is valid for the waiting pair");
            var staleProposal = new LobbyNetworking.Action("propose", "", view.proposalToken());
            var staleLeave = new LobbyNetworking.Action("leave", "", view.queueToken());
            receive(first, staleProposal);
            check(QueueLobby.snapshot(second).voteSeconds() == 15, "administrator resets an active countdown");
            check(command("myriad reset") == 1, "administrator full reset succeeds");
            check(QueueLobby.snapshot(first).count() == 0 && QueueLobby.snapshot(first).voteSeconds() < 0
                    && QueueLobby.snapshot(inactive).position() == 0, "reset clears both queues and the live countdown");
            receive(late, staleJoin);
            check(QueueLobby.snapshot(late).position() == 0, "pre-reset join cannot re-enrol the player");
            lobby(first, "join", "");
            lobby(second, "join", "");
            receive(first, staleLeave);
            receive(first, staleProposal);
            var fresh = QueueLobby.snapshot(first);
            check(fresh.count() == 2 && fresh.position() == 1 && fresh.canPropose() && fresh.voteSeconds() < 0,
                    "pre-reset withdrawal and proposal cannot alter a freshly rejoined identical roster");
            lobby(first, "leave", "");
            lobby(second, "leave", "");
        }

        public void checkArenaConfigFailures() throws Exception {
            Path laneFile = MatchArena.configPath(server, CONFIGS[0]);
            Path mapFile = MatchArena.configPath(server, CONFIGS[4]);
            byte[] originalLanes = Files.readAllBytes(laneFile);
            byte[] originalMap = Files.readAllBytes(mapFile);
            BlockPos originalCorner = MapSystem.corner(1);
            ServerPlayer queued = players.getFirst();
            MatchRoomChecks.action(this,queued,Op.CREATE,-1,0,"3v3");
            try {
                var map = config(CONFIGS[4]);
                for (var value : map.getAsJsonArray("corners")) {
                    var row = value.getAsJsonObject();
                    row.addProperty("x", originalCorner.getX());
                    row.addProperty("z", originalCorner.getZ());
                }
                Files.writeString(mapFile, map.toString());
                var error = MatchArena.selectError(server, "3v3");
                check(error != null && error.getString().contains("corners") && MapSystem.configured(),
                        "degenerate corners reject reselection without losing the active map");

                map = JsonParser.parseString(new String(originalMap, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                var firstCorner = map.getAsJsonArray("corners").get(0).getAsJsonObject();
                int slot = firstCorner.get("slot").getAsInt();
                var before = MapSystem.corner(slot);
                firstCorner.addProperty("x", before.getX() + 1);
                Files.writeString(mapFile, map.toString());
                var layout = config(CONFIGS[0]);
                layout.add("manualPaths", new JsonObject());
                Files.writeString(laneFile, layout.toString());
                clock(server.overworld().getGameTime() + 201);
                QueueLobby.tick(server);
                check(QueueLobby.snapshot(queued).reason().equals("unready") && MapSystem.corner(slot).equals(before),
                        "one bad optional field blocks the queue and leaves the entire previous configuration live");
                error = MatchArena.selectError(server, "3v3");
                check(error != null && error.getString().contains("manualPaths")
                        && error.getString().contains(CONFIGS[0]), "administrator sees failed field and file");
                Files.write(laneFile, originalLanes);
                clock(server.overworld().getGameTime() + 201);
                QueueLobby.tick(server);
                check(MatchRooms.view(queued).host() && QueueLobby.snapshot(queued).reason().isEmpty()
                        && MapSystem.corner(slot).equals(before.offset(1, 0, 0)), "hot repair activates new coordinates and keeps queue position");
            } finally {
                Files.write(laneFile, originalLanes);
                Files.write(mapFile, originalMap);
                check(MatchArena.select(server, "3v3"), "restore the accepted fixture");
                MatchRoomChecks.action(this,queued,Op.LEAVE,-1,0,"");
            }
            var beforeEntries = MapFacilityEditor.snapshotEntries(server);
            List<java.util.function.BooleanSupplier> edit = List.of(
                    () -> LaneSystem.setCrystalPoint(Faction.GUARDIAN, originalCorner),
                    () -> MonsterManager.setSpawnPoint("write_probe", originalCorner, MonsterType.FROST_HARE, false),
                    () -> VisionSystem.setBrushCorner("write_probe", 1, originalCorner),
                    () -> GameManager.get().setSpiritVeinSpawn(false, 1, originalCorner),
                    () -> MapSystem.setCorner(1, originalCorner.above()));
            for (int i = 0; i < CONFIGS.length; i++) {
                Path target = MatchArena.configPath(server, CONFIGS[i]);
                Path backup = target.resolveSibling(CONFIGS[i] + ".test-backup");
                byte[] previous = Files.readAllBytes(target);
                Files.move(target, backup);
                try {
                    Files.createDirectory(target); // Replacing a directory with the new file must fail.
                    check(!edit.get(i).getAsBoolean(), "write failure reaches editor for " + CONFIGS[i]);
                } finally {
                    Files.deleteIfExists(target);
                    Files.move(backup, target);
                }
                check(Arrays.equals(previous, Files.readAllBytes(target)) && beforeEntries.equals(MapFacilityEditor.snapshotEntries(server)),
                        "failed edit preserves file and live facilities for " + CONFIGS[i]);
            }
        }

        public void configurationRoundTrip() throws Exception {
            verifyImportedCoordinates();
            var originals=new HashMap<String,byte[]>();
            for(String file:CONFIGS) originals.put(file,Files.readAllBytes(MatchArena.configPath(server,file)));
            var before=new HashSet<>(MapFacilityEditor.snapshotEntries(server));
            int ox=MatchArena.active()==MatchArena.Mode.RIFT?0:256;
            check(LaneSystem.setPathPoint(LaneSystem.Lane.MID,1,new BlockPos(ox+17,64,64)),"lane path edits save through the production map API");
            check(LaneSystem.setTowerPoint(Faction.GUARDIAN,LaneSystem.Lane.MID,1,new BlockPos(ox+65,64,64)),"owned tower edits save");
            check(LaneSystem.setFountainPoint(Faction.GUARDIAN,new BlockPos(ox+9,64,72)),"owned fountain edits save");
            if(ox==0) check(LaneSystem.setLaneCorner(LaneSystem.Lane.TOP,new BlockPos(81,64,24)),"configured lane corner edits save");
            var brush=VisionSystem.brushInfos().getFirst();
            check(VisionSystem.setBrushCorner(brush.id(),1,brush.min().offset(1,0,0)),"brush corner edits save");
            var point=MonsterManager.spawnPointInfos().getFirst();
            check(MonsterManager.setSpawnPoint(point.id(),point.pos().offset(1,0,0),MonsterType.byId(point.typeId()),point.largeRandom()),"typed camp edits save");
            check(MapSystem.setCorner(1,MapSystem.corner(1).above()),"server minimap corner edits save");
            if(ox==0) {
                check(GameManager.get().setSpiritVeinSpawn(false,1,new BlockPos(49,64,16)),"small vein edits save");
                check(GameManager.get().setSpiritVeinSpawn(true,1,new BlockPos(49,64,120)),"retained large-vein candidate edits save");
            } else check(GameManager.get().setSpiritVeinSpawn(false,1,null),"saving empty 3v3 veins preserves their disabled mode setting");
            var edited=new HashSet<>(MapFacilityEditor.snapshotEntries(server));
            reloadConfiguration();
            check(!before.equals(edited) && edited.equals(new HashSet<>(MapFacilityEditor.snapshotEntries(server))),"all five map files read back the edited coordinates, types and ownership");
            for(var entry:originals.entrySet())Files.write(MatchArena.configPath(server,entry.getKey()),entry.getValue());
            reloadConfiguration();
            check(before.equals(new HashSet<>(MapFacilityEditor.snapshotEntries(server))),"fixture import and reread restore every original configured point without drift");
        }
        public JsonObject config(String name) throws Exception {return JsonParser.parseString(Files.readString(MatchArena.configPath(server,name))).getAsJsonObject();}
        public BlockPos position(JsonObject row) {return new BlockPos(row.get("x").getAsInt(),row.get("y").getAsInt(),row.get("z").getAsInt());}
        public void verifyImportedCoordinates() throws Exception {
            var layout=config(CONFIGS[0]);
            for(var entry:layout.getAsJsonObject("paths").entrySet()) for(var value:entry.getValue().getAsJsonArray()) {
                var row=value.getAsJsonObject();
                check(position(row).equals(LaneSystem.pathPoint(LaneSystem.Lane.byId(entry.getKey()),row.get("slot").getAsInt())),"import preserves manual path lane, slot and coordinates");
            }
            for(var entry:layout.getAsJsonObject("laneCorners").entrySet())
                check(position(entry.getValue().getAsJsonObject()).equals(LaneSystem.laneCorner(LaneSystem.Lane.byId(entry.getKey()))),"import preserves lane-corner coordinates");
            for(var value:layout.getAsJsonArray("towers")) {
                var row=value.getAsJsonObject();
                check(position(row).equals(LaneSystem.towerPoint(Faction.byId(row.get("faction").getAsString()),LaneSystem.Lane.byId(row.get("lane").getAsString()),row.get("tier").getAsInt())),"import preserves tower faction, lane, tier and coordinates");
            }
            for(String category:List.of("fountains","crystals"))for(var value:layout.getAsJsonArray(category)) {
                var row=value.getAsJsonObject();var faction=Faction.byId(row.get("faction").getAsString());
                check(position(row).equals(category.equals("fountains")?LaneSystem.fountainPoint(faction):LaneSystem.crystalPoint(faction)),"import preserves owned " + category + " coordinates");
            }
            for(var value:config(CONFIGS[1]).getAsJsonArray("points")) {
                var row=value.getAsJsonObject();var point=MonsterManager.spawnPointInfos().stream().filter(p -> p.id().equals(row.get("id").getAsString())).findFirst().orElseThrow();
                check(point.pos().equals(position(row)) && (point.largeRandom()?"large_random":point.typeId()).equals(row.get("type").getAsString()),"import preserves camp id, type and coordinates");
            }
            for(var value:config(CONFIGS[2]).getAsJsonArray("brushes")) {
                var row=value.getAsJsonObject();var brush=VisionSystem.brushDraftInfos().stream().filter(p -> p.id().equals(row.get("id").getAsString())).findFirst().orElseThrow();
                check(brush.pos1().equals(new BlockPos(row.get("x1").getAsInt(),row.get("y1").getAsInt(),row.get("z1").getAsInt())) && brush.pos2().equals(new BlockPos(row.get("x2").getAsInt(),row.get("y2").getAsInt(),row.get("z2").getAsInt())),"import preserves both brush corners");
            }
            var veins=config(CONFIGS[3]);
            for(boolean large:new boolean[]{false,true})for(var entry:veins.getAsJsonObject(large?"large":"attribute").entrySet())
                check(position(entry.getValue().getAsJsonObject()).equals(GameManager.get().spiritVeinSpawnSnapshot(large).get(Integer.parseInt(entry.getKey()))),"import preserves resource size, slot and coordinates");
            for(var value:config(CONFIGS[4]).getAsJsonArray("corners")) {
                var row=value.getAsJsonObject();check(position(row).equals(MapSystem.corner(row.get("slot").getAsInt())),"import preserves server minimap corner and coordinates");
            }
            check(veins.get("enabled").getAsBoolean()==GameManager.get().spiritVeinsEnabled(),"import preserves the map resource enable setting");
        }
        public void reloadConfiguration() {
            LaneSystem.initialize(server); MonsterManager.initialize(server);VisionSystem.initialize(server);MapSystem.initialize(server);GameManager.get().reloadArenaObjectives();
        }
        @SuppressWarnings("unchecked") List<UUID> pickOrder() throws Exception { return List.copyOf((List<UUID>)field(GameManager.get(),"pickOrder")); }
        @SuppressWarnings("unchecked") Map<UUID,Object> lanes() throws Exception { return (Map<UUID,Object>)field(LaneSystem.class,"UNITS"); }
        public List<Mob> units(String kind, Faction faction) throws Exception {
            var result=new ArrayList<Mob>();
            for(var state:lanes().values()) if(field(state,"kind").toString().equals(kind) && (faction==null || field(state,"faction")==faction)) result.add((Mob)field(state,"entity"));
            return result;
        }
        private void checkMedium(long at) {
            clock(at - 1); tick();
            check(MonsterManager.snapshot().getAsJsonArray("alive").size() == 1, "medium camp is absent one tick before opening");
            clock(at); tick();
            check(MonsterManager.snapshot().getAsJsonArray("alive").size() == 2, "medium camp opens on schedule");
        }
        public void facilities() throws Exception {
            int expected=MatchArena.active()==MatchArena.Mode.RIFT?18:4;
            check(units("TOWER",null).size()==expected && units("CRYSTAL",null).size()==2,"configured owned towers and crystals materialize in the world");
            check(MapFacilityEditor.snapshotEntries(server).stream().filter(e -> e.category().equals("tower") && e.firstSet()).count()==expected,"editor snapshot exposes exactly the active profile towers");
            int ox=MatchArena.active()==MatchArena.Mode.RIFT?0:256;
            check(MapSystem.configured() && MapSystem.contains(ox+80,64) && !MapSystem.contains(ox+240,64),"server minimap bounds use this mode only");
            check(VisionSystem.brushInfos().size()==1 && VisionSystem.brushAt(new Vec3(ox+80,64,52))!=null && VisionSystem.brushAt(new Vec3((ox==0?256:0)+80,64,52))==null,"brush query uses this mode only");
            check(MonsterManager.spawnPointInfos().size()==3 && MapSystem.neutralCampMarkers().size()==3,"small, medium and random-boss camps route together");
            check(GameManager.get().spiritVeinSpawnSnapshot(false).size()==(ox==0?3:0) && GameManager.get().spiritVeinSpawnSnapshot(true).size()==(ox==0?2:0),"small vein and retained large candidate positions follow the baseline mode rules");
            var ally=players.getFirst(); var enemy=opponent(ally);
            ally.setPos(ox+75,64,52); enemy.setPos(ox+80,64,52);
            check(!VisionSystem.canSee(ally,enemy),"enemy in active brush is concealed outside the brush");
            ally.setPos(ox+79,64,52);check(VisionSystem.canSee(ally,enemy),"entering the same brush reveals the opponent");
            for(var p:players) p.setPos(Vec3.atBottomCenterOf(LaneSystem.fountainPoint(GameManager.get().factionOf(p))));
            var data=PlayerDataProvider.get(ally);ally.setHealth(data.getModMaxHealth()/2); data.setMana(0);
            long start=GameManager.get().getMatchStartTime(); clock((start/20+1)*20);tick();
            check(ally.getHealth()>data.getModMaxHealth()/2 && data.getMana()>0,"own fountain restores health and mana");
            ally.setPos(Vec3.atBottomCenterOf(LaneSystem.fountainPoint(GameManager.get().factionOf(enemy))));
            float hp=ally.getHealth(); ally.damageCooldownTime=0;clock((start/20+2)*20);tick();
            check(ally.getHealth()<hp,"opponent fountain deals its baseline true damage");
            ally.setPos(Vec3.atBottomCenterOf(LaneSystem.fountainPoint(GameManager.get().factionOf(ally))));
            // The fixture deliberately omits a tempo file. Duel defaults to V4, Rift keeps its own schedule.
            boolean duel = MatchArena.active() == MatchArena.Mode.DUEL;
            check(GameManager.combatTempo() == (duel ? MatchTempo.CHERRY_V4 : MatchTempo.RIFT_V1),
                    "the default match tempo is fixed at combat start");
            long smallAt = start + (duel ? 400 : 600);
            long mediumAt = start + (duel ? 700 : 1200);
            long waveAt = start + (duel ? 500 : 1400);
            clock(smallAt - 1); tick();
            check(MonsterManager.snapshot().getAsJsonArray("alive").isEmpty(), "no small camp before its opening tick");
            clock(smallAt); tick();
            check(MonsterManager.snapshot().getAsJsonArray("alive").size() == 1, "small camp opens on schedule");
            if (mediumAt < waveAt) checkMedium(mediumAt);
            clock(waveAt - 1); tick();
            check(units("MELEE", null).isEmpty(), "no minion before the mode's first wave");
            clock(waveAt); tick();
            int lanes=LaneSystem.enabledLanes().size();check(units("MELEE",null).size()==lanes*4 && units("RANGED",null).size()==lanes*4,"first wave creates four minions per team and lane");
            var minion=units("MELEE",Faction.GUARDIAN).getFirst();Vec3 before=minion.position();
            for(int i=1;i<=20;i++){clock(waveAt+i);tick();minion.move(MoverType.SELF,minion.getDeltaMovement());}
            check(minion.position().distanceTo(before)>.1,"spawned minion moves along its configured route with collision stepping");
            if (mediumAt > waveAt) checkMedium(mediumAt);
            clock(start+9600);tick();check(MonsterManager.snapshot().getAsJsonArray("alive").size()==3,"random large boss spawns at its configured pit at eight minutes");
            if(ox==0) {
                // The outer veins lie within the corresponding team's tower range. Use the
                // central vein so a randomly assigned capturer can survive all 120 ticks.
                BlockPos vein = GameManager.get().spiritVeinSpawnSnapshot(false).get(2);
                ally.setPos(Vec3.atBottomCenterOf(vein).add(0, 0, -4));
                check(ally.isAlive() && !ally.isSpectator()
                        && players.stream().filter(p -> p.distanceToSqr(Vec3.atCenterOf(vein)) <= 8 * 8).count() == 1,
                        "one living participant occupies the uncontested central vein");
                for(int i=1;i<=120;i++){clock(start+9600+i);tick();}
                check(GameManager.get().ownedVeinStatus(ally,8)==1,"active small resource point captures through normal match ticks");
                check(GameManager.snapshot().getAsJsonObject().getAsJsonObject("spiritVeins").size()==3,"large resource candidate coordinates do not reactivate the baseline paused large system");
                ally.setPos(Vec3.atBottomCenterOf(LaneSystem.fountainPoint(GameManager.get().factionOf(ally))));
            } else check(GameManager.snapshot().getAsJsonObject().getAsJsonObject("spiritVeins").isEmpty(),"3v3 has no active resource objectives");
        }
        public void checkpointRoundTrip() throws Exception {
            var manager=GameManager.snapshot();var lane=LaneSystem.snapshot();var monsters=MonsterManager.snapshot();
            GameManager.restore(manager,server);LaneSystem.restore(server.overworld(),lane);MonsterManager.restore(server.overworld(),monsters);
            check(GameManager.get().getPhase()==GameManager.Phase.PLAYING && LaneSystem.snapshot().getAsJsonArray("units").size()==lane.getAsJsonArray("units").size() && MonsterManager.snapshot().getAsJsonArray("alive").size()==monsters.getAsJsonArray("alive").size(),"new match snapshot restores phase, generated units and monster runtime without duplication");
            if(server.isDedicatedServer() && !Boolean.getBoolean("myriad.combatTests")) {MatchProgress.save(server);check(Files.isRegularFile(world.resolve("myriad_fabric_match.json")),"production checkpoint is written to the new Fabric filename");}
        }
        public void winAndRestart() throws Exception {
            var attacker=players.getFirst();Faction defending=GameManager.get().factionOf(opponent(attacker));
            Mob crystal=units("CRYSTAL",defending).getFirst();float hp=LaneSystem.health(crystal);
            DamageCalc.dealBasicDamage(attacker,crystal,10_000_000,DamageCalc.Kind.TRUE);
            check(LaneSystem.health(crystal)==hp,"crystal is invulnerable while its lane towers stand");
            for(var tower:units("TOWER",defending)) {
                if(!tower.isAlive())continue;
                // Progress an actual lane in tier order; larger fixture damage only speeds up the same damage/death path.
                if(!tower.blockPosition().equals(LaneSystem.towerPoint(defending,LaneSystem.Lane.MID,1)))continue;
                for(int tier:LaneSystem.enabledTowerTiers()) {
                    BlockPos pos=LaneSystem.towerPoint(defending,LaneSystem.Lane.MID,tier);
                    Mob current=units("TOWER",defending).stream().filter(t -> t.blockPosition().equals(pos)).findFirst().orElseThrow();
                    DamageCalc.dealBasicDamage(attacker,current,10_000_000,DamageCalc.Kind.TRUE);
                    check(!current.isAlive(),"legal basic damage destroys vulnerable mid tower tier " + tier);
                }
                break;
            }
            crystal.damageCooldownTime=0;DamageCalc.dealBasicDamage(attacker,crystal,10_000_000,DamageCalc.Kind.TRUE);
            check(GameManager.get().getPhase()==GameManager.Phase.ENDED && GameManager.get().getWinner()==GameManager.get().factionOf(attacker),"destroying the unlocked enemy crystal declares the correct winner");
            long end = server.overworld().getGameTime();
            long elapsed = GameManager.get().getMatchElapsedTicks(end);
            int gold = PlayerDataProvider.get(attacker).getGold();
            GameManager.get().endMatch(defending);
            clock(end + 99); tick();
            check(GameManager.get().getPhase() == GameManager.Phase.ENDED
                    && GameManager.get().getWinner() != defending && GameManager.get().getMatchElapsedTicks(end + 99) == elapsed
                    && PlayerDataProvider.get(attacker).getGold() == gold && !BaseRules.canBuyAttributes(attacker),
                    "99 ending ticks preserve frozen winner, duration and wallet");
            clock(end + 100); tick();
            check(GameManager.get().getPhase()==GameManager.Phase.WAITING && lanes().isEmpty(),
                    "tick 100 returns everyone to the lobby and clears generated lane entities");
            check(players.stream().allMatch(p -> p.position().distanceTo(new Vec3(-32.5,64,64.5))<.01),"ending the match uses the shared lobby rather than either battlefield");
            MatchRoomChecks.action(this,attacker,Op.CREATE,-1,0,"3v3");
            check(MatchRooms.view(attacker).host() && MatchRooms.occupied()==1,"post-result room contains only its owner");
            MatchRoomChecks.action(this,attacker,Op.LEAVE,-1,0,"");
            check(!MatchRooms.waiting() && GameManager.get().getPhase()==GameManager.Phase.WAITING,"disband releases room");
        }
        private void verifyFailedLoadPreservesCheckpoint() throws Exception {
            Path file = world.resolve("myriad_fabric_match.json");
            byte[] good = Files.readAllBytes(file);
            var mismatched = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            mismatched.addProperty("arena", MatchArena.active() == MatchArena.Mode.DUEL ? "5v5" : "3v3");
            try {
                Files.writeString(file, mismatched.toString());
                byte[] before = Files.readAllBytes(file);
                boolean rejected = false;
                try {
                    MatchProgress.load(server);
                } catch (IllegalStateException expected) {
                    rejected = true;
                }
                check(rejected, "Incompatible checkpoint fails to load");
                MatchProgress.onServerStopping(server);
                check(Arrays.equals(before, Files.readAllBytes(file)),
                        "Shutdown after a failed load preserves the entire original checkpoint");
            } finally {
                Files.write(file, good);
                MatchProgress.load(server);
            }
        }

        private static net.minecraft.world.item.ItemStack originalTool(ServerPlayer player) {
            var stack = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIAMOND_PICKAXE);
            stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Before the match"));
            stack.enchant(player.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
                    .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 2);
            return stack;
        }

        private void checkVanillaInventory() {
            var owner = players.getFirst();
            check(net.minecraft.world.item.ItemStack.matches(owner.getInventory().getItem(5), originalTool(owner))
                    && owner.getInventory().getSelectedSlot() == 5 && owner.experienceLevel == 11
                    && owner.totalExperience == 194 && owner.experienceProgress == .25f
                    && owner.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                    && owner.hasEffect(net.minecraft.world.effect.MobEffects.WATER_BREATHING),
                    "Off preserves the named enchanted item, hotbar selection, experience, effect and survival mode");
        }

        public void restored() throws Exception {
            String mode=System.getProperty("myriad.arenaFixtureMode","3v3");
            check(ModState.isEnabled() && MatchArena.active().id.equals(mode) && GameManager.get().getPhase()==GameManager.Phase.PLAYING,"actual dedicated restart restores selected arena, enabled flag and PLAYING checkpoint");
            check(units("TOWER",null).size()==(mode.equals("5v5")?18:4) && units("CRYSTAL",null).size()==2 && MonsterManager.snapshot().getAsJsonArray("alive").size()==3,"actual restart restores the active map facilities and monsters exactly once");
            for(int i=0;i<MatchArena.active().teamSize*2;i++)player(i, true);
            if (MatchArena.active()==MatchArena.Mode.DUEL) {
                check(com.myriad.game.ai.MatchControl.recovering(),"room resumes in recovery wait");
                for (var p:players) receive(p,new com.myriad.network.RoomProtocol.RoomRequest(0,0,
                        MatchRooms.view(p).control().epoch(),Op.LOADED,0,0,""));
                check(!com.myriad.game.ai.MatchControl.waitForPlayers(server)
                        && !com.myriad.game.ai.MatchControl.recovering(),"all loaded seats resume early");
            }
            check(players.stream().allMatch(p -> GameManager.get().factionOf(p)!=null),"reconnected fixture identities retain their new match factions");
            command("myriad mod off");check(lanes().isEmpty() && MonsterManager.snapshot().getAsJsonArray("alive").isEmpty(),"off after restart removes restored map runtime");
            checkVanillaInventory();
            var owner = players.getFirst();
            owner.getInventory().setItem(5, net.minecraft.world.item.ItemStack.EMPTY);
            PlayerDataProvider.onPlayerLoggedIn(owner);
            check(owner.getInventory().getItem(5).isEmpty(), "A second login cannot reclaim the restored item");
            MatchProgress.save(server);
        }
        public void report(String stage,Throwable failure) {
            try {
                var json=new JsonObject();json.addProperty("stage",stage);json.addProperty("arena",MatchArena.active().id);json.addProperty("dedicated",server.isDedicatedServer());
                json.addProperty("passed",failure==null);json.add("checks",MatchProgress.JSON.toJsonTree(passed));
                if(failure!=null)json.addProperty("failure",failure.toString());
                Files.writeString(world.resolve("arena-fixture-"+stage+".json"),MatchProgress.JSON.toJson(json));
                com.myriad.Myriad.LOGGER.info("ARENA_FIXTURE_{}: stage={} assertions={}",failure==null?"PASS":"FAIL",stage,passed.size());
            }catch(Exception error){throw new IllegalStateException(error);}
        }
    }
    static Object field(Object instance,String name) throws Exception {
        Class<?> type=instance instanceof Class<?> clazz?clazz:instance.getClass();
        var field=type.getDeclaredField(name);field.setAccessible(true);return field.get(instance instanceof Class<?>?null:instance);
    }
}
