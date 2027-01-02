package com.myriad.game.match;

import com.myriad.Myriad;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.arena.CloudforgeLayout;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.realm.SkyRouteAI;
import com.myriad.game.realm.worlds.RealmTrial;
import com.myriad.game.realm.worlds.TrialGround;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Reproduce the perches observed in real matches. Stage an injury and a supported start only.
 * Each seat must choose its own inputs, use the normal exit and finish on the arena floor. */
final class TrialRetreatChecks {
    private TrialRetreatChecks() {}

    static void run(ArenaFixtureChecks.Suite s, boolean cherry) throws Exception {
        var gm = GameManager.get();
        var level = s.server.overworld();
        try {
            long now = SkyPilotChecks.draft(s);
            var bots = AiMatchRuntime.aiPlayers().stream().sorted(Comparator.comparingInt(AiHeroPlayer::seatIndex)).toList();
            s.check(bots.size() == 6, "retreat seats");
            var spawns = bots.stream().map(AiHeroPlayer::position).toList();
            if (!cherry) now = gates(s, bots, now);
            for (var key : List.of("mothertree", "starfall", "convergence")) {
                var scene = RealmMatchTrial.scene(key);
                var site = TrialGround.site(level, UUID.randomUUID(), cherry, key.equals("starfall"), 433);
                var ground = new TrialGround(s.world,site,scene);
                for (var c : ground.cells()) level.getChunkAt(c.pos());
                s.check(ground.install(), "install retreat " + key);
                try {
                    AiArenaNavGrid.clear();
                    for (int i=0;i<500 && AiArenaNavGrid.active()==null;i++) AiArenaNavGrid.prewarm(level,now+i);
                    if (cherry && key.equals("mothertree")) {
                        for (int side : new int[]{-1,1}) {
                            var hero=bots.get(side<0 ? 0 : 3);
                            var start=new Vec3(.5+side*14.81,81,.5+side*12);
                            hero.setPos(start);
                            hero.setOnGround(true);
                            hero.setDeltaMovement(Vec3.ZERO);
                            s.check(level.noBlockCollision(hero,hero.getBoundingBox(),true)
                                    && !level.noBlockCollision(hero,hero.getBoundingBox().move(-side*.1,0,0),true),
                                    "under-stair regression origin " + start);
                            var route=new SkyRouteAI();
                            for (int i=0;i<90;i++) {
                                s.clock(++now);
                                route.clearStairFoot(hero,now);
                                hero.tickAuthoritative(now);
                                if (Math.abs(hero.getZ()-start.z)>2.1) break;
                            }
                            s.check(hero.onGround() && Math.abs(hero.getZ()-start.z)>2.1,
                                    "under-stair escape " + start + " -> " + hero.position());
                            Myriad.LOGGER.info("[realm-stair] {} -> {}",start,hero.position());
                        }
                    }
                    var trial = new RealmTrial(key,scene,site,0,gm.trialSeats());
                    gm.attachRealmTrial(trial);
                    long elapsed = 10400;
                    trial.tick(level,elapsed);
                    for (int side : new int[]{-1,1}) {
                        var hero = bots.get(side<0 ? 0 : 3);
                        var start = switch (key) {
                            case "mothertree" -> site.center().add(4*side,10,-6);
                            case "starfall" -> site.center().add((cherry?4:3)*side,0,(cherry?6:7)*side);
                            default -> site.center().add(2*side,4,6*side);
                        };
                        hero.setPos(start);
                        hero.setOnGround(true);
                        hero.setDeltaMovement(Vec3.ZERO);
                        s.check(level.noBlockCollision(hero,hero.getBoundingBox(),true)
                                && !level.noBlockCollision(hero,hero.getBoundingBox().move(0,-.05,0),true),"unsupported " + start);
                        var exit = TrialGround.route(cherry,side<0,true).getFirst();
                        var other = TrialGround.route(cherry,side<0,false).getFirst();
                        int ticks=0;
                        while (++ticks<=1100) {
                            s.clock(++now);
                            hero.setHealth(hero.getMaxHealth()*.24f);
                            trial.tick(level,++elapsed);
                            trial.guide(hero,now);
                            hero.tickAuthoritative(now);
                            if (hero.onGround() && Math.min(hero.position().distanceToSqr(exit),
                                    hero.position().distanceToSqr(other))<1) break;
                        }
                        s.check(ticks<=1100 && hero.isAlive(), "retreat " + key + " " + side + " "
                                + hero.position() + " hint=" + trial.hint(hero.getUUID()) + " steps=" + ticks);
                        Myriad.LOGGER.info("[realm-retreat] {} side={} from={} to={} ticks={}",key,side,start,hero.position(),ticks);
                    }
                } finally {
                    gm.attachRealmTrial(null);
                    // Move the test actors out of the transaction only after the arrival assertion.
                    for (int i : new int[]{0,3}) {
                        bots.get(i).setPos(spawns.get(i));
                        bots.get(i).setDeltaMovement(Vec3.ZERO);
                    }
                    s.check(ground.restore() && s.server.saveEverything(true,true,true),"retreat cleanup " + key);
                    ground.releaseAfterSave();
                }
            }
        } finally {
            AiMatchRuntime.cleanup(s.server);
            gm.resetToLobby(s.server,false);
            QueueLobby.reset(s.server);
            AiArenaNavGrid.clear();
        }
    }

    /** Keep the destination fixed across closures. Moving the editor's camera or a graph probe to
     * the far side cannot satisfy this test. The bot has to traverse the valley and walk back. */
    private static long gates(ArenaFixtureChecks.Suite s, List<AiHeroPlayer> bots, long now) {
        var level = s.server.overworld();
        for (int x=-9;x<=8;x++) for (int z=-5;z<=3;z++) level.getChunk(x,z);
        var original = MatchProgress.JSON.toJsonTree(GameManager.cloudforgeEvents()).getAsJsonObject();
        try {
            for (int first : new int[]{1,2}) {
                var state = original.deepCopy();
                state.addProperty("first",first);
                state.addProperty("gates",0);
                var gates = MatchProgress.JSON.fromJson(state, CloudforgeEvents.class);
                gates.resume(level);
                AiArenaNavGrid.clear();
                for (int mask : new int[]{0,first,3}) {
                    if (mask!=0) s.check(gates.advance(level,mask==3 ? 8700 : 3100),"open mask " + mask);
                    CloudforgeChecks.checkRoutes(s,mask,now);
                    for (int i=0;i<4;i++) {
                        var center=Vec3.atBottomCenterOf(CloudforgeLayout.GATES.get(i));
                        int dir=i<2 ? -1 : 1;
                        var bot=bots.get(i%2==0 ? 0 : 3);
                        var route=new SkyRouteAI();
                        var start=center.add(0,0,-7*dir);
                        bot.setPos(start);
                        bot.setDeltaMovement(Vec3.ZERO);
                        bot.setOnGround(true);
                        boolean open=(mask & (1<<(i/2)))!=0;
                        for (int leg : new int[]{1,-1}) {
                            var goal=center.add(0,0,dir*leg*7);
                            boolean through=false, bypass=false;
                            Vec3 crossing=null;
                            int steps=0;
                            while (++steps<=500) {
                                s.clock(++now);
                                var view=AiPerceptionBuilder.observe(level,bot,AiMatchRuntime.seat(bot.getUUID()),now);
                                route.ground(bot,view,goal,now);
                                bot.tickAuthoritative(now);
                                var d=bot.position().subtract(center);
                                if (Math.abs(d.z)<.65) {
                                    if (crossing==null || Math.abs(d.z)<Math.abs(crossing.z)) crossing=d;
                                    if (Math.abs(d.x)<2.5 && d.y>=-.05 && d.y<=1.5) through=true;
                                    if (Math.abs(d.x)>4.5) bypass=true;
                                }
                                if (bot.onGround() && bot.position().distanceToSqr(goal)<1) break;
                            }
                            String info="first="+first+" mask="+mask+" gate="+i+" leg="+leg
                                    +" steps="+steps+" crossing="+crossing+" through="+through+" bypass="+bypass+" end="+bot.position();
                            s.check(steps<=500 && bot.isAlive() && (open ? through : bypass && !through), info);
                            Myriad.LOGGER.info("[realm-route] {}",info);
                        }
                    }
                }
                CloudforgeEvents.close(level);
            }
        } finally {
            GameManager.cloudforgeEvents().resume(level);
            AiArenaNavGrid.clear();
        }
        return now;
    }
}
