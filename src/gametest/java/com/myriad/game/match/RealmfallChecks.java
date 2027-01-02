package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.realm.IslandRoute;
import com.myriad.game.realm.RealmClock;
import com.myriad.game.realm.RealmPlan;
import com.myriad.game.realm.SkyGlide;
import com.myriad.game.realm.SkyAccess;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.SkyLiveSession;
import com.myriad.game.realm.TerrainPatch;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.realm.TerrainPatch.Result.*;

/** Never registers an arena or grants a live player abilities. */
public final class RealmfallChecks {
    private RealmfallChecks() {}
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }
    public static void run(GameTestHelper h) {
        try {
            if (RealmRecoveryChecks.restartOnly(h.getLevel().getServer())) {
                h.succeed();
                return;
            }
            plans();
            RealmRunChecks.run();
            RealmJournalChecks.run();
            RealmWireChecks.run();
            travel();
            failurePaths();
            RealmSpaceChecks.gates();
            RealmControlChecks.run();
            RealmTransitChecks.run();
            RealmRecoveryChecks.run();
            SkyEncounterChecks.run();
            int distinct=0;
            for (String hero:com.myriad.character.CharacterType.ids()) {
                for (var cue:com.myriad.game.realm.SkyStory.Cue.values()) {
                    String line=com.myriad.game.realm.SkyStory.key(hero,cue,SkyAccess.FIRST_TICK);
                    if (line.endsWith("_"+hero)) distinct++;
                }
            }
            check(distinct==5 && com.myriad.game.realm.SkyStory.key("tianxing",
                    com.myriad.game.realm.SkyStory.Cue.ARCHIVE,36000).equals("night"),"five hero dialogues and late story");
            String run=System.getProperty("myriad.aiMapRun");
            if (run!=null) island(h,run);
            Myriad.LOGGER.info("[realmfall] plans, restore, movement math, failure paths passed. import={}",run);
            h.succeed();
        } catch (Exception | AssertionError failure) {
            Myriad.LOGGER.error("Realmfall fixture failed", failure);
            h.fail(failure.toString());
        }
    }

    private static void plans() {
        var rng=new Random(427);
        var recent=new ArrayList<RealmPlan.Previous>();
        int[] counts=new int[4];
        var match=new UUID(1,2);
        RealmPlan end=null;
        for(int i=0;i<100000;i++) {
            long seed=rng.nextLong();
            var plan=RealmPlan.draw(seed,recent);
            if(i<1000) check(plan.equals(RealmPlan.draw(seed,recent)),"fixed seed "+seed);
            counts[plan.tier().ordinal()]++;
            if(!recent.isEmpty()) {
                check(recent.getFirst().opening()!=plan.worlds().getFirst(),"repeat");
                check(plan.tier()!=RealmPlan.Tier.FINAL || recent.getFirst().tier()!=plan.tier(),"double final");
            }
            if(plan.tier()==RealmPlan.Tier.FINAL) end=plan;
            recent.addFirst(new RealmPlan.Previous(plan));
            if(recent.size()>3) recent.removeLast();
        }
        Myriad.LOGGER.info("[realmfall] 100000 draws {}",Arrays.toString(counts));
        int[] target={70000,24000,5000,1000};
        for(int i=0;i<4;i++) check(Math.abs(counts[i]-target[i])<6*Math.sqrt(target[i]),"distribution "+i);
        var clock=new RealmClock(match,"map",end);
        check(clock.view().visible().isEmpty() && !clock.view().finale(),"draft secrecy");
        for(var stage:RealmClock.Stage.values()) {
            if(stage==RealmClock.Stage.DRAFT) continue;
            long tick=switch(stage) {
                case OPEN -> 0;
                case SIGN -> 1800;
                case WARNING -> 3600;
                case ARRIVAL -> 4200;
                case ANOMALY -> 7200;
                case DEEP -> 9600;
                case FULL -> 14400;
                default -> throw new AssertionError();
            };
            clock.advance(tick-1);
            if(tick<=7200) check(!clock.view().finale(),"early reveal");
            check(clock.advance(tick).orElseThrow()==stage && clock.advance(tick).isEmpty(),"stage "+stage);
            var v=clock.view();
            check(v.visible().size()==(tick<1800?0:tick<7200?1:tick<9600?2:3),"visible");
            var json=MatchProgress.JSON.toJson(clock.snapshot());
            var snapshot=MatchProgress.JSON.fromJson(json,RealmClock.Snapshot.class);
            check(snapshot.equals(clock.snapshot()),"snapshot round trip");
            clock=RealmClock.restore(snapshot,match,"map");
            check(clock.advance(tick-1).isEmpty() && clock.view().equals(v),"no replay");
        }
        try {
            RealmClock.restore(clock.snapshot(),match,"foreign");
            throw new AssertionError("foreign map");
        } catch (IllegalArgumentException expected) { /* rejected */ }
        clock.freeze();
        check(clock.advance(15000).isEmpty(),"after finish");
        clock.finishCleanup(false);
        check(clock.snapshot().state()==RealmClock.State.QUARANTINED,"dirty arena");
        clock.finishCleanup(true);
        check(clock.snapshot().state()==RealmClock.State.RESTORED,"retry");
        var jumped=new RealmClock(match,"map",end);
        check(jumped.advance(14401).orElseThrow()==RealmClock.Stage.FULL
                && jumped.advance(14402).isEmpty(),"skip expired effects");
    }

    private static void travel() {
        var route=new IslandRoute(new Vec3(-20,95,-30),new Vec3(20,95,-30),200,160);
        Vec3 feet=new Vec3(1,1,2);
        for(int t=0;t<1440;t++)
            check(route.localPoint(t,route.worldPoint(t,feet)).distanceToSqr(feet)<1e-10,"relative pose");
        check(route.at(160).equals(route.west()) && route.at(360).equals(route.east()),"dock");
        check(Math.abs(route.onDetach(200,Vec3.ZERO).x-.2)<1e-8,"takeoff");
        var charge=SkyGlide.EMPTY.wind(0);
        check(charge.launch(1,false).equals(charge),"no grounded launch");
        var wing=charge.launch(10,true);
        Vec3 pos=Vec3.ZERO;
        for(int t=10;t<70;t++) pos=pos.add(wing.steer(t,new Vec3(1,1,0),Vec3.ZERO));
        check(Math.abs(pos.x-24)<1e-8 && !wing.active(70) && !wing.cancel().active(20),"glide");
    }

    private static void failurePaths() {
        class Surface implements TerrainPatch.Surface<Integer,Integer> {
            final int[] data=new int[3];
            boolean fail=true;
            public Integer read(Integer p) { return data[p]; }
            public void set(Integer p,Integer v) { if(!fail || p!=1) data[p]=v; }
        }
        var map=new Surface();
        var cells=List.of(0,1,2);
        var patch=new TerrainPatch<>(cells,0,1,map,p->true);
        check(patch.install()==CLEAN && map.data[0]==0,"partial write rollback");
        map.fail=false;
        check(new TerrainPatch<>(cells,0,1,map,p->p!=2).install()==REJECTED && map.data[0]==0,"protected");
        check(patch.install()==APPLIED && patch.install()==REJECTED,"installed once");
        map.data[1]=2;
        check(patch.restore()==QUARANTINED && Arrays.equals(map.data,new int[]{0,2,0}),"foreign block");
        map.data[1]=0;
        check(patch.restore()==CLEAN,"manual repair");
    }

    private static void island(GameTestHelper h,String run) throws Exception {
        var s=new ArenaFixtureChecks.Suite(h.getLevel().getServer());
        s.command("myriad mod on");
        s.command("myriad arena 3v3");
        var tempo=AiMapFixture.verify(s,run,System.getProperty("myriad.aiScenario"));
        var hash=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(
                java.nio.file.Path.of("arena-map.json"))).getAsJsonObject().get("mapSha256").getAsString();
        var scope = System.getenv().getOrDefault("MYRIAD_REALMFALL_ONLY", "all");
        Myriad.LOGGER.info("[realmfall] imported test scope={}", scope);
        boolean all = scope.equals("all");
        boolean cherry = tempo == MatchTempo.CHERRY_V3;
        if (cherry) {
            check(hash.equals(com.myriad.game.realm.SkyGarden.FRONTLINE),"Cherry fingerprint");
        } else {
            check(tempo==MatchTempo.CLOUDFORGE_V1 && hash.equals(com.myriad.game.realm.SkyApproach.CF1),
                    "CF-1 fingerprint");
        }
        if (!all) {
            switch (scope) {
                case "recovery" -> {
                    check(!cherry, "recovery requires CF-1");
                    cloudforge(s, true);
                }
                case "sky" -> {
                    if (cherry) SkyGardenChecks.run(s);
                    else {
                        try {
                            CherryMinionRouteChecks.openMatch(s, false);
                            for (int x=-9;x<=8;x++) for (int z=-5;z<=3;z++) s.server.overworld().getChunk(x,z);
                            SkyCityChecks.run(s);
                        } finally {
                            GameManager.get().resetToLobby(s.server, false);
                            s.removePlayers();
                        }
                    }
                }
                case "crossing" -> RealmCrossingChecks.run(s,cherry);
                case "gravity" -> RealmSeatChecks.gravity(s,cherry);
                case "passage" -> RealmSeatChecks.passage(s,cherry);
                case "crew" -> RealmSeatChecks.run(s,cherry);
                case "fall" -> SkyDropChecks.run(s,cherry);
                case "lifecycle" -> RealmLifecycleChecks.run(s,cherry);
                case "retreat" -> TrialRetreatChecks.run(s, cherry);
                case "pilot" -> { if (cherry) SkyPilotChecks.garden(s); else SkyPilotChecks.run(s); }
                default -> worlds(s, cherry, scope);
            }
            return;
        }
        if (cherry) {
            SkyGardenChecks.run(s);
            SkyPilotChecks.garden(s);
        } else {
            cloudforge(s, false);
            SkyPilotChecks.run(s);
        }
        TrialRetreatChecks.run(s, cherry);
        RealmLifecycleChecks.run(s, cherry);
        worlds(s, cherry, "worlds");
        SkyDropChecks.run(s,cherry);
        RealmSeatChecks.run(s,cherry);
        RealmSeatChecks.passage(s,cherry);
        RealmSeatChecks.gravity(s,cherry);
        RealmCrossingChecks.run(s,cherry);
        verifyLiveRoomSession(s,cherry);
    }

    private static void interruptedArrival(ArenaFixtureChecks.Suite s, boolean cherry, BlockPos altar) throws Exception {
        var gm = GameManager.get();
        var level = s.server.overworld();
        var tempo = cherry ? MatchTempo.CHERRY_V3 : MatchTempo.CLOUDFORGE_V1;
        var manifest = s.world.resolve("realmfall-live.json");
        var journal = s.world.resolve(cherry ? "sky-garden.json" : "sky-stone.json");
        long start = SkyLiveSession.ARRIVE_TICKS - SkyLiveSession.BUILD_LEAD_TICKS;
        var live = SkyLiveSession.open(gm, s.server, level, new UUID(427, 50), tempo, "sky_strong");
        live.tick(gm, level, start);
        live.tick(gm, level, start + 1);
        check(live.building() && level.isEmptyBlock(altar), "partial build before obstruction");
        level.setBlockAndUpdate(altar, Blocks.STONE.defaultBlockState());
        try {
            for (long tick = start + 2; tick <= SkyLiveSession.ARRIVE_TICKS+100 && live.building(); tick++)
                live.tick(gm, level, tick);
            check(!live.building() && !live.installed(), "reject a foreign change during construction");
            live.close(s.server);
            var next = SkyLiveSession.open(gm, s.server, level, new UUID(427, 51), tempo);
            next.tick(gm, level, start);
            next.close(s.server);
            check(level.getBlockState(altar).is(Blocks.STONE) && java.nio.file.Files.isRegularFile(journal)
                    && java.nio.file.Files.readString(manifest).contains(live.session().toString()),
                    "preserve foreign block and original recovery owner across a second room");
        } finally {
            level.setBlockAndUpdate(altar, Blocks.AIR.defaultBlockState());
        }
        SkyLiveSession.recoverOrphaned(s.server);
        check(java.nio.file.Files.notExists(manifest) && java.nio.file.Files.notExists(journal),
                "replay interrupted construction after obstruction clears");
    }

    /** Verify room Realmfall world choices (random / sky_normal / sky_strong without variant RNG),
     * live SkyLiveSession bottom-to-top arrival for Awakened Sky City, clean lobby reset, and crash recovery. */
    private static void verifyLiveRoomSession(ArenaFixtureChecks.Suite s, boolean cherry) throws Exception {
        var gm = GameManager.get();
        var level = s.server.overworld();
        var tempo = cherry ? MatchTempo.CHERRY_V3 : MatchTempo.CLOUDFORGE_V1;
        var host = s.player(0);
        var rival = s.player(1);
        var altarFloor = BlockPos.containing(com.myriad.game.realm.SkyEncounter.layout(cherry).center()).below();
        var manifest = s.world.resolve("realmfall-live.json");
        var awakeningJournal = s.world.resolve("sky-awakening.json");
        try {
            // 1. Fixed variant locks must never roll variant RNG across arbitrary match UUID seeds.
            for (int i = 0; i < 16; i++) {
                var id = new UUID(427, 1000 + i);
                var normal = SkyLiveSession.open(gm, s.server, level, id, tempo, "sky_normal");
                var strong = SkyLiveSession.open(gm, s.server, level, id, tempo, "sky_strong");
                check(normal != null && !normal.strong() && strong != null && strong.strong(),
                        "specified sky_normal/sky_strong must deterministically lock variant seed=" + i);
            }

            // 2. Live room match with host explicitly picking "sky_strong" (Awakened Sky City)
            s.command("myriad mod on");
            s.command("myriad arena 3v3");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.CREATE, -1, 0, "3v3");
            check(!com.myriad.game.lobby.MatchRooms.view(host).realmfall(), "new room defaults realmfall OFF");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.SIZE, 1, 1, "");
            MatchRoomChecks.action(s, rival, com.myriad.network.RoomProtocol.Op.JOIN, -1, 0, "");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.REALMFALL, 1, -1, "");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.REALMFALL, 2, -1, "sky_strong");
            check(com.myriad.game.lobby.MatchRooms.view(host).realmfall()
                    && "sky_strong".equals(com.myriad.game.lobby.MatchRooms.view(host).realmfallWorld())
                    && "sky_strong".equals(com.myriad.game.lobby.MatchRooms.view(rival).realmfallWorld()),
                    "host locked sky_strong visible to all members");
            MatchRoomChecks.action(s, rival, com.myriad.network.RoomProtocol.Op.READY, 1, 0, "");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.START, 0, 0, "");
            check(gm.getPhase() == GameManager.Phase.PICKING && gm.isRealmfallRequested()
                    && "sky_strong".equals(gm.realmfallWorldRequested()),
                    "room start carries locked sky_strong into picking");
            for (int i = 0; i < 2; i++) {
                var picker = s.server.getPlayerList().getPlayer(gm.queueCurrentPicker());
                s.lobby(picker, "lock", com.myriad.character.CharacterType.playableValues()[i].getId());
            }
            s.clock(gm.queuePreparationDeadline());
            gm.tick(s.server, level.getGameTime());
            check(gm.getPhase() == GameManager.Phase.PLAYING && GameManager.isLiveRealmfall()
                    && GameManager.skyBattle() == null && level.isEmptyBlock(altarFloor),
                    "live realmfall armed on PLAYING before arrival");
            interruptedArrival(s, cherry, altarFloor);
            long start = gm.getMatchStartTime();
            s.clock(start + 5400);
            gm.settleCloudforge(level);
            check(GameManager.skyBattle() == null && level.isEmptyBlock(altarFloor),
                    "live realmfall prepares at 5400t without early install");
            long buildStart = start + SkyLiveSession.ARRIVE_TICKS
                    - SkyLiveSession.BUILD_LEAD_TICKS;
            for (int t = 0; t < 10; t++) {
                s.clock(buildStart + t);
                gm.settleCloudforge(level);
            }
            check(GameManager.skyBattle() == null && level.isEmptyBlock(altarFloor)
                    && java.nio.file.Files.isRegularFile(manifest),
                    "reserve terrain without opening stairs early");
            for (int t = 10; t < SkyLiveSession.BUILD_LEAD_TICKS; t++) {
                s.clock(buildStart + t);
                gm.settleCloudforge(level);
                check(GameManager.skyBattle() == null && GameManager.skyCamps() == null,
                        "Sky City activated before 6000t at " + (level.getGameTime() - start));
            }
            check(level.isEmptyBlock(altarFloor) && com.myriad.game.realm.SkyCity.active(level) == null
                    && com.myriad.game.realm.SkyGarden.activeFerry(level) == null,
                    "no early temple or ferries");
            for (var p:SkyEncounter.layout(cherry).stations())
                check(level.isEmptyBlock(BlockPos.containing(p).below()),"no early landings");
            for (int t=0;t<=100;t++) {
                s.clock(start+SkyAccess.FIRST_TICK+t);
                gm.settleCloudforge(level);
            }
            var liveBattle = GameManager.skyBattle();
            check(liveBattle != null && GameManager.skyCamps() != null
                    && level.isEmptyBlock(altarFloor) && java.nio.file.Files.isRegularFile(manifest)
                    && java.nio.file.Files.notExists(awakeningJournal), "first landings only at 5:00");
            var first=liveBattle.frame(host.getUUID()).access();
            check(cherry ? first==SkyAccess.GARDENS : first==SkyAccess.NORTH || first==SkyAccess.SOUTH,
                    "public first bank");
            for (var p:SkyEncounter.layout(cherry).stations()) {
                check(RealmTerrain.supports(level,BlockPos.containing(p).below())==(cherry || first.bank(p.z<0)),
                        "only advertised pads exist "+p);
            }
            var dock=cherry ? new BlockPos(-8,102,34) : new BlockPos(30,102,0);
            for (int gate:new int[]{SkyAccess.OUTER_TICK,SkyAccess.TEMPLE_TICK}) {
                s.clock(start+gate-1);
                gm.settleCloudforge(level);
                check(RealmTerrain.supports(level,dock)==(gate==SkyAccess.TEMPLE_TICK)
                        && level.isEmptyBlock(altarFloor), "no early connections at "+gate);
                for (int t=0;t<=100;t++) {
                    s.clock(start+gate+t);
                    gm.settleCloudforge(level);
                }
                var frame=liveBattle.frame(host.getUUID());
                boolean full=gate==SkyAccess.TEMPLE_TICK;
                check(RealmTerrain.supports(level,dock) && RealmTerrain.supports(level,altarFloor)==full
                        && frame.access()==(full?SkyAccess.TEMPLE:SkyAccess.OUTER)
                        && java.nio.file.Files.isRegularFile(awakeningJournal)==full
                        && com.myriad.game.realm.SkyAwakening.unpackEnabled(frame.awakening())==full
                        && (cherry ? com.myriad.game.realm.SkyGarden.activeFerry(level)!=null
                                   : com.myriad.game.realm.SkyCity.active(level)!=null),"route and ship commit "+gate);
            }
            for (long t:new long[]{SkyAccess.CHARGE_TICK,SkyEncounter.AWAKEN-1,SkyEncounter.AWAKEN}) {
                s.clock(start+t);
                gm.settleCloudforge(level);
                check(liveBattle.snapshot().phase()==(t<SkyEncounter.AWAKEN ? SkyEncounter.Phase.SEALED
                        : SkyEncounter.Phase.RINGS),"objective clock "+t);
            }
            gm.resetToLobby(s.server, false);
            check(!GameManager.isLiveRealmfall() && !gm.isRealmfallRequested()
                    && GameManager.skyBattle() == null && GameManager.skyCamps() == null
                    && level.isEmptyBlock(altarFloor)
                    && java.nio.file.Files.notExists(manifest)
                    && java.nio.file.Files.notExists(awakeningJournal),
                    "lobby reset cleanly restores live Awakened Sky City blocks and removes all journals");

            // 3. Crash-orphan recovery of a fully activated live Awakened Sky City (without close())
            check(java.nio.file.Files.notExists(manifest) && java.nio.file.Files.notExists(awakeningJournal),
                    "clean slate before crash-orphan test");
            // Verify sky_normal room flow locks standard variant (no sky-awakening.json created on arrival)
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.CREATE, -1, 0, "3v3");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.SIZE, 1, 1, "");
            MatchRoomChecks.action(s, rival, com.myriad.network.RoomProtocol.Op.JOIN, -1, 0, "");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.REALMFALL, 1, -1, "");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.REALMFALL, 2, -1, "sky_normal");
            MatchRoomChecks.action(s, rival, com.myriad.network.RoomProtocol.Op.READY, 1, 0, "");
            MatchRoomChecks.action(s, host, com.myriad.network.RoomProtocol.Op.START, 0, 0, "");
            for (int i = 0; i < 2; i++) {
                var picker = s.server.getPlayerList().getPlayer(gm.queueCurrentPicker());
                s.lobby(picker, "lock", com.myriad.character.CharacterType.playableValues()[i].getId());
            }
            s.clock(gm.queuePreparationDeadline());
            gm.tick(s.server, level.getGameTime());
            // First exercise a standalone strong orphan session while PLAYING, leave it unclosed (crash), and recover it!
            var orphan = SkyLiveSession.open(gm, s.server, level, new UUID(427, 999), tempo, "sky_strong");
            orphan.tick(gm, level, 5400);
            for (long t = SkyLiveSession.ARRIVE_TICKS - SkyLiveSession.BUILD_LEAD_TICKS; t <= SkyLiveSession.ARRIVE_TICKS+100; t++) {
                orphan.tick(gm, level, t);
            }
            for (int gate:new int[]{SkyAccess.OUTER_TICK,SkyAccess.TEMPLE_TICK})
                for (int t=0;t<=100;t++) orphan.tick(gm,level,gate+t);
            check(orphan.installed() && !level.isEmptyBlock(altarFloor)
                    && java.nio.file.Files.isRegularFile(manifest)
                    && java.nio.file.Files.isRegularFile(awakeningJournal),
                    "orphan strong session installed full terrain and awakening journal before simulated crash");
            gm.stopSkyTrial();
            gm.stopSkyCamps();
            SkyLiveSession.recoverOrphaned(s.server);
            check(level.isEmptyBlock(altarFloor)
                    && java.nio.file.Files.notExists(manifest)
                    && java.nio.file.Files.notExists(awakeningJournal),
                    "startup crash recovery cleanly restored live Awakened Sky City and removed all journals");
            // Now let the room's sky_normal session arrive and verify zero awakening journal is written
            long start2 = gm.getMatchStartTime();
            s.clock(start2 + 5400);
            gm.settleCloudforge(level);
            long buildStart2 = start2 + SkyLiveSession.ARRIVE_TICKS - SkyLiveSession.BUILD_LEAD_TICKS;
            for (int t = 0; t <= SkyLiveSession.BUILD_LEAD_TICKS+100; t++) {
                s.clock(buildStart2 + t);
                gm.settleCloudforge(level);
            }
            var normalBattle = GameManager.skyBattle();
            check(level.isEmptyBlock(altarFloor), "standard variant also waits for temple");
            for (int gate:new int[]{SkyAccess.OUTER_TICK,SkyAccess.TEMPLE_TICK})
                for (int t=0;t<=100;t++) {
                    s.clock(start2+gate+t);
                    gm.settleCloudforge(level);
                }
            check(normalBattle != null && !level.isEmptyBlock(altarFloor)
                    && java.nio.file.Files.isRegularFile(manifest)
                    && java.nio.file.Files.notExists(awakeningJournal),
                    "locked sky_normal arrives as standard Sky City without awakening journal");
            gm.resetToLobby(s.server, false);
            check(level.isEmptyBlock(altarFloor) && java.nio.file.Files.notExists(manifest),
                    "locked sky_normal lobby reset cleans up completely");
            Myriad.LOGGER.info("[realmfall-live] room sky_strong + crash recovery + sky_normal verified (cherry={})", cherry);
        } finally {
            gm.resetToLobby(s.server, false);
            com.myriad.game.lobby.QueueLobby.reset(s.server);
            s.removePlayers();
        }
    }

    private static void cloudforge(ArenaFixtureChecks.Suite s, boolean recoveryOnly) throws Exception {
        var level=s.server.overworld();
        var cells=new ArrayList<BlockPos>();
        for (BlockPos p : BlockPos.betweenClosed(-33,94,-33,-27,94,-27)) cells.add(p.immutable());
        var surface=new TerrainPatch.Surface<BlockPos,BlockState>() {
            public BlockState read(BlockPos p) { return level.getBlockState(p); }
            public void set(BlockPos p,BlockState state) { level.setBlockAndUpdate(p,state); }
        };
        var patch=new TerrainPatch<>(cells,Blocks.AIR.defaultBlockState(),Blocks.QUARTZ_BLOCK.defaultBlockState(),
                surface,p->p.getY()==94 && Math.abs(p.getX()+30)<=3 && Math.abs(p.getZ()+30)<=3);
        for(int i=0;i<100;i++) {
            try {
                check(patch.install()==APPLIED,"install "+i);
                check(cells.stream().allMatch(p->surface.read(p).is(Blocks.QUARTZ_BLOCK)),"platform");
            } finally {
                check(patch.restore()==CLEAN,"rollback");
            }
            check(cells.stream().allMatch(p->surface.read(p).is(Blocks.AIR)),"residue");
        }
        Myriad.LOGGER.info("[realmfall] 100 cycles x 49 cells verified in imported Cloudforge");
        try {
            CherryMinionRouteChecks.openMatch(s,false);
            for (int x=-9;x<=8;x++) for(int z=-5;z<=3;z++) level.getChunk(x,z);
            RealmTerrainChecks.run(s,cells);
            if (recoveryOnly) return;
            SkyApproachChecks.run(s);
            SkyShuttleChecks.run(s);
            SkyWindChecks.run(s);
            RealmSpaceChecks.gravity(s);
            SkyCityChecks.run(s);
            for (int first : new int[]{1,2}) {
                // Restore a known gate order rather than waiting for two independent random openings.
                var state=MatchProgress.JSON.toJsonTree(GameManager.cloudforgeEvents()).getAsJsonObject();
                state.addProperty("first",first);
                state.addProperty("gates",0);
                var gates=MatchProgress.JSON.fromJson(state,CloudforgeEvents.class);
                gates.resume(level);
                AiArenaNavGrid.clear();
                long start=GameManager.get().getMatchStartTime();
                CloudforgeChecks.checkRoutes(s,0,start);
                check(gates.advance(level,3100),"open first");
                CloudforgeChecks.checkRoutes(s,first,start+3100);
                var sky=new RealmPlan(427,RealmPlan.Tier.NORMAL,List.of(RealmPlan.World.SKY),
                        List.of(RealmPlan.World.SKY,RealmPlan.World.WHALE),RealmPlan.Anomaly.NIGHT,first==1);
                var clock=new RealmClock(new UUID(0,first),"CF-1",sky);
                clock.advance(4199);
                check(clock.advance(4200).orElseThrow()==RealmClock.Stage.ARRIVAL
                        && patch.install()==APPLIED,"arrival");
                Vec3 west=new Vec3(-32.5,95,-29.5), east=west.add(6,0,0);
                for (int x=0;x<6;x++) {
                    Vec3 a=west.add(x,0,0), b=a.add(1,0,0);
                    check(AiArenaNavGrid.isPhysicsSweepClear(level,a,b)
                            && AiArenaNavGrid.isPhysicsSweepClear(level,b,a),"both directions");
                }
                var rider=s.players.getFirst();
                rider.setPos(east.x,east.y,east.z);
                check(level.noBlockCollision(null,rider.getBoundingBox(),true)
                        && !level.noBlockCollision(null,rider.getBoundingBox().move(0,-.05,0),true),"foot contact");
                rider.setPos(0,180,0);
                check(gates.advance(level,8700),"open remaining gates");
                CloudforgeChecks.checkRoutes(s,3,start+8700);
                clock.freeze();
                clock.finishCleanup(patch.restore()==CLEAN);
                check(clock.snapshot().state()==RealmClock.State.RESTORED,"verified before return");
                CloudforgeEvents.close(level);
            }
            Myriad.LOGGER.info("[realmfall] both CF-1 gate orders, ground graph, sky deck sweeps and mock feet verified");
        } finally {
            patch.restore();
            CloudforgeEvents.close(level);
            AiArenaNavGrid.clear();
            if (!s.players.isEmpty()) {
                GameManager.get().resetToLobby(s.server,false);
                s.removePlayers();
            }
        }

    }




    private static void worlds(ArenaFixtureChecks.Suite s, boolean cherry, String scope) throws Exception {
        var available = List.of(
                new TrialGroundChecks.World("whalesea", com.myriad.game.realm.worlds.WhaleSea::new, WhaleSeaChecks::run),
                new TrialGroundChecks.World("gatestation", com.myriad.game.realm.worlds.GateStation::new, GateStationChecks::run),
                new TrialGroundChecks.World("machinecity", com.myriad.game.realm.worlds.MachineCity::new, MachineCityChecks::run),
                new TrialGroundChecks.World("ghostmarket", com.myriad.game.realm.worlds.GhostMarket::new, GhostMarketChecks::run),
                new TrialGroundChecks.World("timeruins", com.myriad.game.realm.worlds.TimeRuins::new, TimeRuinsChecks::run),
                new TrialGroundChecks.World("mothertree", com.myriad.game.realm.worlds.MotherTree::new, MotherTreeChecks::run),
                new TrialGroundChecks.World("starfall", com.myriad.game.realm.worlds.Starfall::new, StarfallChecks::run),
                new TrialGroundChecks.World("inversion", com.myriad.game.realm.worlds.Inversion::new, InversionChecks::run),
                new TrialGroundChecks.World("colossus", com.myriad.game.realm.worlds.Colossus::new, ColossusChecks::run),
                new TrialGroundChecks.World("convergence", com.myriad.game.realm.worlds.Convergence::new, ConvergenceChecks::run));
        var selected = available.stream().filter(w -> scope.equals("worlds") || scope.equals(w.key())).toList();
        check(!selected.isEmpty(), "unknown scene " + scope);
        TrialGroundChecks.run(s, cherry, selected);
    }
}
