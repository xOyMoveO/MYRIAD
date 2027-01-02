package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.realm.RealmTerrain;
import com.myriad.game.realm.SkyBattle;
import com.myriad.game.realm.SkyCity;
import com.myriad.game.realm.SkyEncounter;
import com.myriad.game.realm.SkyEncounter.Phase;
import com.myriad.game.realm.SkyFortress;
import com.myriad.game.realm.SkyGarden;
import com.myriad.game.realm.TerrainPatch;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Real AI seats and input validation, with only the sky controller enabled. The two lane
 * reserves idle when released. This is an isolated objective regression, not a full match. */
final class SkyPilotChecks {
    private SkyPilotChecks() {}

    static void run(ArenaFixtureChecks.Suite s) throws Exception { exercise(s,false); }
    static void garden(ArenaFixtureChecks.Suite s) throws Exception { exercise(s,true); }

    private static MatchSeat.Spec bot(Faction team,String id) {
        return MatchSeat.Spec.ai(team,AiDifficulty.HARD,AiStatAssist.NONE,id);
    }

    static long draft(ArenaFixtureChecks.Suite s) {
        var gm=GameManager.get();
        var level=s.server.overworld();
        var west=Faction.GUARDIAN;
        var east=Faction.DESTRUCTION;
        s.check(gm.startSeatedMatch(s.server,List.of(),List.of(
                bot(west,"qingluo"),bot(west,"chixiao"),bot(west,"hanze"),
                bot(east,"fenjue"),bot(east,"luoxia"),bot(east,"tianxing"))),"sky AI draft");
        long now=level.getGameTime();
        for (int i=0;i<800 && gm.getPhase()!=GameManager.Phase.PLAYING;i++) {
            s.clock(++now);
            gm.tick(s.server,now);
            AiMatchRuntime.tickServer(s.server,now);
        }
        s.check(gm.getPhase()==GameManager.Phase.PLAYING,"sky AI live roster");
        return now;
    }

    private static void exercise(ArenaFixtureChecks.Suite s,boolean cherry) throws Exception {
        var gm=GameManager.get();
        var level=s.server.overworld();
        var session=new UUID(578,cherry?2:1);
        var city=cherry ? null : new SkyCity(s.world,level,session);
        var cells=cherry ? new SkyGarden().cells() : city.cells();
        var garden=cherry ? new RealmTerrain(s.world.resolve("sky-garden.json"),level,session,
                SkyGarden.FRONTLINE,cells,SkyGarden::authorized) : null;
        boolean installed=false;
        try {
            var west=Faction.GUARDIAN;
            long now=draft(s);
            for (var cell:cells) level.getChunkAt(cell.pos());
            installed=cherry ? garden.install()==TerrainPatch.Result.APPLIED : city.install();
            s.check(installed,"pilot terrain install");
            AiArenaNavGrid.clear();
            for (int i=0;i<500 && AiArenaNavGrid.active()==null;i++) AiArenaNavGrid.prewarm(level,now+i);
            s.check(AiArenaNavGrid.active()!=null,"pilot ground mesh");
            var pilots=AiMatchRuntime.aiPlayers().stream().sorted(Comparator.comparingInt(AiHeroPlayer::seatIndex)).toList();
            s.check(pilots.size()==6,"six pilots");
            for (var team:Faction.values()) {
                var members=pilots.stream().filter(a->gm.factionOf(a)==team).toList();
                int side=team==west ? -1 : 1;
                for (int i=0;i<2;i++) {
                    var hero=members.get(i);
                    Vec3 start=cherry ? SkyGarden.route(side).getFirst()
                            : new Vec3(.5+side*9,i==0?81:80,i==0?-29.5:31.5);
                    hero.setPos(start);
                    hero.setOnGround(true);
                    hero.setDeltaMovement(Vec3.ZERO);
                }
            }
            var battle=gm.startSkyTrial();
            s.check(battle.snapshot().cherry()==cherry,"pilot map");
            play(s,battle,pilots,now,cherry);
        } finally {
            gm.stopSkyTrial();
            AiMatchRuntime.cleanup(s.server);
            gm.resetToLobby(s.server,false);
            QueueLobby.reset(s.server);
            AiArenaNavGrid.clear();
            if (installed) {
                if (cherry) s.check(SkyFortress.recover(s.world,level,session,true,false),"pilot fortress restore");
                s.check(cherry ? garden.restore()==TerrainPatch.Result.CLEAN : city.cleanup(),"pilot restore");
                s.check(s.server.saveEverything(true,true,true),"pilot terrain save");
                if (cherry) {
                    s.check(SkyFortress.recover(s.world,level,session,true,true),"pilot fortress release");
                    garden.releaseAfterSave();
                }
                else city.releaseAfterSave();
            }
        }
    }

    private static void play(ArenaFixtureChecks.Suite s,SkyBattle battle,List<AiHeroPlayer> bots,long start,boolean cherry) {
        var gm=GameManager.get();
        var level=s.server.overworld();
        var map=SkyEncounter.layout(cherry);
        var reached=new HashSet<UUID>();
        var returned=new HashSet<UUID>();
        var guides=new HashSet<UUID>();
        var gap=new BlockPos(-18,86,-28);
        var saved=level.getBlockState(gap);
        boolean cut=false, outer=false, held=false, deployed=false, injured=false, usedWell=false, skyJumped=false, glided=false;
        double[] prevY=new double[bots.size()];
        for (int i=0;i<bots.size();i++) prevY[i]=bots.get(i).getY();
        try {
            for (int step=1;step<=4000;step++) {
                long now=start+step;
                s.clock(now);
                battle.tick(level,gm.getMatchElapsedTicks(now));
                for (int i=0;i<bots.size();i++) {
                    double curY=bots.get(i).getY();
                    if (prevY[i]<85.0 && curY>=93.0) usedWell=true;
                    prevY[i]=curY;
                    var f=battle.frame(bots.get(i).getUUID());
                    if (f!=null && f.action()==com.myriad.network.payload.SkyBattlePayload.Action.FOLD) glided=true;
                }
                var state=battle.snapshot();
                if (state.phase()==Phase.HELD) held=true;
                if (state.phase()==Phase.WARNING) deployed=true;
                if (state.phase()==Phase.SPENT) break;
                if (reached.size()==4 && !injured) {
                    // Force a legal retreat choice on the east side. Leave the contested
                    // objective and all movement, claiming and deployment inputs to the bots.
                    injured=true;
                    if (!cherry) {
                        s.check(saved.is(Blocks.QUARTZ_STAIRS),"planned retreat gap");
                        level.setBlockAndUpdate(gap,Blocks.AIR.defaultBlockState());
                        cut=true;
                    }
                }
                for (int i=0;i<bots.size();i++) {
                    var hero=bots.get((step+i)%bots.size());
                    var id=hero.getUUID();
                    if (injured && gm.factionOf(hero)==Faction.DESTRUCTION) {
                        if (!deployed) hero.setHealth(hero.getMaxHealth()*.24f);
                        else if (state.phase()==Phase.WARNING) hero.setHealth(hero.getMaxHealth());
                    }
                    if (battle.guide(hero,now)) guides.add(id);
                    hero.tickAuthoritative(now);
                    if (hero.getY()>=102.0 && !hero.onGround() && hero.getDeltaMovement().y>0.2) skyJumped=true;
                    if (hero.position().distanceToSqr(map.center())<=42.25 && reached.add(id))
                        Myriad.LOGGER.info("[sky-pilot] {} reached court at {} from {}",hero.seatIndex(),step,gm.factionOf(hero));
                    if (reached.contains(id) && hero.onGround() && hero.getY()<84 && returned.add(id))
                        Myriad.LOGGER.info("[sky-pilot] {} returned at {} to {}",hero.seatIndex(),step,hero.position());
                    if (cut && hero.getX()<-44 && hero.getZ()<-25 && hero.getY()<85) outer=true;
                }
                for (int i=0;i<bots.size();i++) prevY[i]=bots.get(i).getY();
                if (step%500==0) Myriad.LOGGER.info("[sky-pilot] {} {} lit={} stones={} {} {}",
                        step,state.phase(),Integer.bitCount(state.lit()),state.stones(),state.rings(),
                        bots.stream().map(a->a.seatIndex()+" "+a.position()).toList());
            }
            var state=battle.snapshot();
            String detail=state.phase()+" lit="+Integer.bitCount(state.lit())+" opened="+state.opened()
                    +" well="+usedWell+" jump="+skyJumped+" glide="+glided+" outer="+outer
                    +" "+bots.stream().map(a->a.seatIndex()+" "+a.position()).toList();
            s.check(guides.size()==4 && reached.equals(guides),"two climb and one released per team "+detail);
            s.check(usedWell,"AI used ascent well "+detail);
            s.check(skyJumped,"AI sprint-jumped on sky bridges "+detail);
            s.check(glided,"AI used Wind-Wing glide "+detail);
            s.check(Integer.bitCount(state.lit())>=3 && state.opened(),"AI lit 3/4 Star Stones and opened Seventh Court "+detail);
            s.check(held && deployed && state.team()==Faction.GUARDIAN,"AI broke rings, claimed and deployed "+detail);
            s.check(returned.equals(reached) && (cherry || outer || glided),"all returned, bypassed missing stair "+detail);
            s.check(state.phase()==Phase.SPENT && state.power()==0,"AI countered before timeout "+detail);
            Myriad.LOGGER.info("[sky-pilot] cherry={} six seats, four climbers, lit={}/4 opened={} well={} jump={} glide={} site={}",
                    cherry,Integer.bitCount(state.lit()),state.opened(),usedWell,skyJumped,glided,state.site());
        } finally {
            if (cut) level.setBlockAndUpdate(gap,saved);
        }
    }
}
