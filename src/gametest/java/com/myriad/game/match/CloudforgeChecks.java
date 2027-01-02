package com.myriad.game.match;

import com.google.gson.JsonObject;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.arena.CloudforgeLayout;
import com.myriad.game.arena.MapSystem;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.CloudforgePayload;
import com.myriad.player.PlayerDataProvider;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Run against a new read-only import. Exercise production clock, snapshots and interaction requests. */
public final class CloudforgeChecks {
    private CloudforgeChecks() {}

    private static int orders(int mask) {
        if (mask==0) return 1;
        int count=0, seen=0;
        for(int i=0;i<Integer.bitCount(mask);i++) {
            int bit=1<<CloudforgeEvents.pick(mask,i);
            if ((seen&bit)!=0 || (mask&bit)==0) throw new AssertionError("Deck");
            seen|=bit;
            count+=orders(mask^bit);
        }
        return count;
    }

    public static void run(GameTestHelper h) {
        var s=new ArenaFixtureChecks.Suite(h.getLevel().getServer());
        try {
            if (System.getProperty("myriad.aiMapRun")==null) {
                s.check(orders(15)==24,"deck permutations");
                arithmetic(s);
            } else {
                s.command("myriad mod on");
                s.command("myriad arena 3v3");
                var tempo=AiMapFixture.verify(s,System.getProperty("myriad.aiMapRun"),System.getProperty("myriad.aiScenario"));
                s.check(tempo==MatchTempo.CLOUDFORGE_V1 && VisionSystem.brushInfos().size()==8
                        && MapSystem.neutralCampMarkers().size()==15,"CF-1 registration");
                arithmetic(s);
                CherryMinionRouteChecks.openMatch(s,false);
                scenario(s);
            }
            com.myriad.Myriad.LOGGER.info("[cloudforge] {} checks, import={}",s.passed.size(),System.getProperty("myriad.aiMapRun"));
            h.succeed();
        } catch (Exception | AssertionError e) {
            com.myriad.Myriad.LOGGER.error("Cloudforge fixture failed",e);
            h.fail(e.toString());
        } finally {
            if (!s.players.isEmpty()) {
                GameManager.get().resetToLobby(s.server,false);
                s.removePlayers();
            }
        }
    }

    private static void arithmetic(ArenaFixtureChecks.Suite s) {
        var tempo=MatchTempo.CLOUDFORGE_V1;
        var crab=MonsterType.CHERRY_RIFT_CRAB;
        s.check(orders(15)==24 && CloudforgeEvents.start(4)==23300,"deck and clock");
        s.check(tempo.firstWaveTicks()==700 && tempo.waveIntervalTicks()==800,"V3 wave clock");
        s.check(LaneSystem.minionReward(19,true,true,700,tempo)==68
                && LaneSystem.minionReward(19,false,true,700,tempo)==54,"integer XP share before multiplier");
        s.check(tempo.supply().campXp(140)==448 && tempo.supply().campXp(crab.xpFor(tempo))==358
                && crab.goldFor(tempo)==160 && tempo.respawnSeconds(crab)==150,"camp income");
        s.check(MonsterManager.initialHealth(crab,1,tempo)==2800
                && MonsterManager.initialHealth(MonsterType.CLOUDFORGE_SPRING,3,tempo)==825,"generation health");
        for (int i=0;i<=4;i++) {
            var west=CloudforgeLayout.lamp(0,i*100);
            var east=CloudforgeLayout.lamp(1,i*100);
            s.check(Math.abs(east.x-(55.5-13.75*i))<1e-6 && Math.abs(west.x+east.x-1)<1e-6,"north arc "+i);
        }
        s.check(CloudforgeLayout.lamp(3,400).distanceTo(new Vec3(.5,80,38.5))<1e-6,"forge pulse");
    }

    private static JsonObject snapshot() {
        return MatchProgress.JSON.toJsonTree(GameManager.cloudforgeEvents()).getAsJsonObject();
    }

    private static void scenario(ArenaFixtureChecks.Suite s) {
        var level=s.server.overworld();
        var gm=GameManager.get();
        var events=GameManager.cloudforgeEvents();
        long origin=gm.getMatchStartTime();
        jumpSight(s);
        for (int x=-9;x<=8;x++) for (int z=-5;z<=3;z++) level.getChunk(x,z);
        AiArenaNavGrid.clear();
        checkRoutes(s,0,origin);
        for (int tick : new int[]{399,400,800,1999,2000,2799,2800,3099,3100,3300,4799,4800,5199,5200}) {
            s.clock(origin+tick);
            s.check(events.advance(level,tick),"gate integrity "+tick);
            MonsterManager.tick(level);
            int count=MonsterManager.snapshot().getAsJsonArray("alive").size();
            int want=tick<400?0:tick<800?8:tick<2000?12:tick>=3300&&tick<4800||tick>=5200?15:14;
            s.check(count==want,"camp count "+tick+" got "+count);
            var saved=snapshot();
            int side=saved.get("first").getAsInt();
            var available = MonsterManager.availabilityForPlanning(level);
            if (tick == 3300 || tick == 5200) {
                var crab = available.get("rift");
                var kind = tick == 3300 ? MonsterType.CLOUDFORGE_YOUNG_CRAB : MonsterType.CHERRY_RIFT_CRAB;
                s.check(crab != null && crab.ready() == 0 && crab.type().equals(kind.getId()), "phase-specific pit at " + tick + " was " + crab);
            }
            s.check(tick<2800?side==0:side==1||side==2,"reveal "+tick);
            verifyGates(s,tick<3100?0:side);
            if (tick==3100) checkRoutes(s,side,origin+tick);
            if (tick==3100) MatchProgress.JSON.fromJson(saved,CloudforgeEvents.class).resume(level);
        }
        var id=UUID.fromString(snapshot().get("match").getAsString());
        var p=s.players.getFirst();
        var enemy=s.opponent(p);
        var data=PlayerDataProvider.get(p);
        var order=gm.queuePickOrder();
        long seq=0;
        int seen=0;
        for (int i=0;i<4;i++) {
            long t=CloudforgeEvents.start(i);
            s.clock(origin+t-300);
            s.check(events.advance(level,t-300),"reveal event "+i);
            int card=snapshot().get("card").getAsInt();
            s.check((seen & 1<<card)==0,"draw once");
            seen|=1<<card;
            if (i>0) verifyGates(s,3);
            if (i==1) checkRoutes(s,3,origin+t-300);
            int index=2*(card&1);
            s.clock(origin+t);
            events.advance(level,t);
            if (card>=2) {
                var at=CloudforgeLayout.lamp(index,0);
                p.setPos(at.x,at.y,at.z);
                enemy.setPos(.5,81,.5);
                events.settle(level,t,order);
                var sample=snapshot().getAsJsonArray("samples");
                s.check(sample.size()==1,"exactly one eligible body");
                s.check(events.forPlanning(enemy,t,true).prints().size()==1
                        && events.forPlanning(enemy,t+40,true).prints().isEmpty(),"planning prints expire on time");
                p.setPos(.5,81,.5);
                events.settle(level,t+39,order);
                s.check(sample.equals(snapshot().getAsJsonArray("samples")),"frozen print");
                events.settle(level,t+40,order);
                s.check(snapshot().getAsJsonArray("samples").isEmpty(),"expire print");
            } else {
                var at=Vec3.atBottomCenterOf(CloudforgeLayout.SUPPLY.get(index));
                p.setPos(at.x,at.y,at.z);
                enemy.setPos(.5,81,.5);
                int gold=data.getGold();
                var start=new CloudforgePayload.Request(id,i,index,true,++seq);
                CloudforgeEvents.request(p,start);
                CloudforgeEvents.request(p,start);
                for (int step=0;step<=110;step++) {
                    s.clock(origin+t+step);
                    if (step==100) enemy.setPos(at.x+2,at.y,at.z);
                    if (step==110) enemy.setPos(at.x+2.01,at.y,at.z);
                    events.settle(level,t+step,order);
                    s.check(data.getGold()==gold,"no early award "+step);
                }
                events.settle(level,t+111,order);
                s.check(data.getGold()==gold+42,"supply reward after contest");
                var remaining = events.forPlanning(enemy, t+111, true);
                s.check(!remaining.offers(index) && remaining.offers(index+1)
                        && remaining.channel() == -1, "claimed box changes availability only");
                CloudforgeEvents.request(p,start);
                events.settle(level,t+112,order);
                s.check(data.getGold()==gold+42 && snapshot().getAsJsonObject("channels").size()==0,"no replay");
            }
        }
        s.check(seen==15 && snapshot().get("remaining").getAsInt()==0,"empty group");
        CloudforgeEvents.close(level);
        verifyGates(s,0);
        s.check(AiArenaNavGrid.active()==null,"no open-gate navigation after reset");
    }

    /** Exercise the shared, incremental graph without replacing it by a synchronous test bake. */
    static void checkRoutes(ArenaFixtureChecks.Suite s,int mask,long now) {
        var level=s.server.overworld();
        var before=AiArenaNavGrid.active();
        for (int i=0;i<360 && AiArenaNavGrid.active()==before;i++) AiArenaNavGrid.prewarm(level,now+i);
        var grid=AiArenaNavGrid.active();
        s.check(grid!=null && grid!=before,"publish graph for gate mask "+mask);
        for (int i=0;i<4;i++) {
            Vec3 gate=Vec3.atBottomCenterOf(CloudforgeLayout.GATES.get(i));
            boolean open=(mask & (1<<(i/2)))!=0;
            s.check(grid.isFineTileWalkable(gate)==open &&
                    grid.isPointFineConnected(gate.add(0,0,-2),gate.add(0,0,2))==open,"pass "+i+" mask "+mask);
        }
        s.check(!grid.isFineTileWalkable(new Vec3(7.5,85,15.5)),"never route onto high rock");
        for (var side:Faction.values()) {
            var start=Vec3.atBottomCenterOf(LaneSystem.fountainPoint(side));
            for (var p:LaneSystem.orderedPath(LaneSystem.Lane.MID,side))
                s.check(grid.isPointFineConnected(start,Vec3.atBottomCenterOf(p)),"lane from "+side+" to "+p);
            for (var site:MonsterManager.spawnPointInfos())
                s.check(grid.isPointFineConnected(start,Vec3.atBottomCenterOf(site.pos())),"camp "+site.id()+" from "+side);
        }
        for (var type:new MonsterType[]{MonsterType.CLOUDFORGE_FORGE,MonsterType.CLOUDFORGE_SPRING,
                MonsterType.CLOUDFORGE_YOUNG_CRAB})
            s.check(AiTeamCoordinator.isHeavyCamp(type.getId()),"separate from small camp pairs "+type);
    }

    private static void jumpSight(ArenaFixtureChecks.Suite s) {
        var level=s.server.overworld();
        var root=com.myriad.game.arena.ArenaConfigFile.readOptional(
                MatchArena.configPath(s.server,"myriad_match_tempo.json"),o->o).orElseThrow();
        var rows=root.getAsJsonObject("banks").getAsJsonArray("feet");
        int pairs=0, slopes=0;
        for (int z=0;z<125;z++) for (int x=0;x<281;x++) {
            char a=rows.get(z).getAsString().charAt(x);
            if (a=='.') continue;
            for (int dir=0;dir<2;dir++) {
                int dx=1-dir, dz=dir;
                for (int k=1;k<=35 && z+dz*k<125 && x+dx*k<281;k++) {
                    char b=rows.get(z+dz*k).getAsString().charAt(x+dx*k);
                    if (b=='.') continue;
                    if (k==1) break;
                    // 1.62 eye plus 1.26 jump apex, including different bank elevations.
                    var from=new Vec3(x-139.5,81.88+(a-'0')*.5,z-69.5);
                    var to=new Vec3(from.x+dx*k,81.88+(b-'0')*.5,from.z+dz*k);
                    level.getChunk(BlockPos.containing(from));
                    level.getChunk(BlockPos.containing(to));
                    if (!level.hasChunksAt(BlockPos.containing(from),BlockPos.containing(to))) {
                        for (int j=1;j<k;j++) level.getChunk(BlockPos.containing(from.add(dx*j,0,dz*j)));
                    }
                    if (!level.hasChunksAt(BlockPos.containing(from),BlockPos.containing(to))
                            || VisionSystem.clearSight(level,from,to) || VisionSystem.clearSight(level,to,from))
                        throw new AssertionError("jump ray "+from+" -> "+to);
                    pairs++;
                    if (a!=b) slopes++;
                    break;
                }
            }
        }
        s.check(pairs>100 && slopes>0 && VisionSystem.clearSight(level,new Vec3(.5,83.88,.5),
                new Vec3(.5,83.88,-12.5)),"jump ray controls");
        com.myriad.Myriad.LOGGER.info("[cloudforge] jump sight pairs={} slopes={} both directions blocked",pairs,slopes);
    }

    private static void verifyGates(ArenaFixtureChecks.Suite s,int mask) {
        int cells=0;
        for (int i=0;i<4;i++) {
            var c=CloudforgeLayout.GATES.get(i);
            for (var p : BlockPos.betweenClosed(c.offset(-2,0,-1),c.offset(2,2,1))) {
                var b=s.server.overworld().getBlockState(p);
                if ((mask & 1<<(i/2))==0 ? b.is(Blocks.CHISELED_TUFF_BRICKS) : b.isAir()) cells++;
            }
            s.check(!s.server.overworld().getBlockState(c.below()).isAir(),"threshold intact");
            Vec3 eye=Vec3.atBottomCenterOf(c).add(0,2.88,0);
            boolean open=(mask&1<<(i/2))!=0;
            var access=com.myriad.game.realm.SkyAccess.TEMPLE;
            var lift=access.gateWell(i,mask);
            s.check((lift!=null)==open && (!open || lift.foot().equals(Vec3.atBottomCenterOf(c))
                    && lift.landing().equals(access.wells(false).get(i).landing())), "gate lift "+i);
            var other=i<2?com.myriad.game.realm.SkyAccess.SOUTH:com.myriad.game.realm.SkyAccess.NORTH;
            s.check(other.gateWell(i,mask)==null,"unbuilt gate landing");
            s.check(VisionSystem.clearSight(s.server.overworld(),eye.add(0,0,-2),eye.add(0,0,2))==open
                    && VisionSystem.clearSight(s.server.overworld(),eye.add(0,0,2),eye.add(0,0,-2))==open,
                    "jump line across pass "+i);
        }
        s.check(cells==180,"both gates in each bank "+mask);
    }
}
